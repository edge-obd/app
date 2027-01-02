package com.edge.app

import android.os.SystemClock
import android.util.Log
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.DEMO_SPEED
import com.edge.core.DemoStage
import com.edge.core.DriveEngine
import com.edge.core.EngineFactory
import com.edge.core.EngineSettings
import com.edge.core.LinkOpener
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.Scenario
import com.edge.core.createEngine
import com.edge.core.recoverTrips
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns the engine and its thread. One engine at a time, real or demo.
 * [RecordService] starts the real one, so it lives on with the screen off. The demo runs only while the app is open.
 */
object Runner {
    private const val TRIES = 5
    internal var retryMs = 10_000L // Tests make it shorter.
    internal var engines = EngineFactory { folder, opener, settings, onState -> createEngine(folder, opener, settings, onState) } // And this one tell what they need.

    data class Live(
        val running: Boolean = false,
        /** True means every value is SIMULATED. */
        val demo: Boolean = false,
        val state: LiveState = LiveState(),
        val drive: DriveView = DriveView(),
        /** Phone uptime in ms when [state] arrived. Old values must not stay on the screen. */
        val receivedAt: Long = 0,
        /** Told to stop, but still finishing. A new start may take its place. */
        val stopping: Boolean = false,
        val car: CarProfile = Cars.EDGE,
        /** The last minutes for the graphs. A real trip's stay until the next start, the demo's go with it. */
        val history: History? = null,
        /** Nothing runs, but the service waits for the car to move. */
        val resting: Boolean = false,
        /** The part of the demo the owner slid to. Null in the whole drive. */
        val scenario: Scenario? = null,
        /** Which one it is, and how many there are with the whole drive. */
        val scene: Int = 0,
        val scenes: Int = 0,
    )

    private class Run(val demo: Boolean, start: CarProfile, val onState: (LiveState) -> Unit, val onEnd: () -> Unit) {
        lateinit var engine: DriveEngine
        var car = start
            private set
        private fun modelOf(car: CarProfile) = if (demo) DriveModel(Guides.of(car), Past.DEMO_SECONDS, MisfireRate.DEMO_STAYS) else DriveModel(Guides.of(car))
        var model = modelOf(start)
            private set
        var history = History(Guides.of(start).graphs)
            private set
        @Volatile var stopping = false
        val stage = if (demo) DemoStage(start) else null
        var last: LiveState? = null

        /** Another part of the demo: nothing of the one before stays on the dials. */
        fun anew() {
            model = modelOf(car)
            history = History(Guides.of(car).graphs)
        }

        /** The car said what it is: its dials, limits and graphs begin anew. Only while the [Runner] is locked, as all use of these three. */
        fun follow(found: CarProfile) {
            if (found === car) return
            car = found
            model = modelOf(found)
            history = History(Guides.of(found).graphs)
        }
    }

    /** Made up, as everything in the demo. */
    private const val DEMO_CHARGE = 78

    private val turn = Any() // Held by the running engine, so a new one waits until the old one has let go of the adapter.
    private val aside = Any() // Held by a short look at the adapter. The demo has none, so it may go on.
    private var current: Run? = null
    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

    /** The gauges are in view and follow the car's dash. */
    @Volatile var dashWanted = false

    /** The owner pressed Stop. Do not start again by ourselves until the adapter is plugged in again. */
    @Volatile var stoppedByOwner = false

    /** False when something is already running. A real recording may replace the demo, never the other way round. */
    @Synchronized
    fun start(
        demo: Boolean, folder: File, opener: LinkOpener, settings: EngineSettings,
        onState: (LiveState) -> Unit = {}, onEnd: () -> Unit = {},
    ): Boolean {
        val old = current
        if (old != null) {
            if (demo || !(old.stopping || old.demo)) return false
            old.stopping = true
            old.engine.stop()
        }
        val run = Run(demo, settings.car, onState, onEnd)
        run.engine = engines.create(folder, opener, if (demo) settings.copy(readType = false, light = true) else settings.copy(dash = { dashWanted })) { publish(run, it) } // A demo is the car it was started with.
        current = run
        _live.value = Live(running = true, demo = demo, receivedAt = SystemClock.elapsedRealtime(), car = settings.car, history = run.history)
        Thread({ work(run, folder) }, "edge-engine").start()
        return true
    }

    @Synchronized
    fun stop() {
        val run = current ?: return
        run.stopping = true
        _live.value = _live.value.copy(stopping = true)
        run.engine.stop()
    }

    /** The demo's next part, or the one before. It is there at once. */
    @Synchronized
    fun slide(by: Int) {
        val run = current?.takeIf { it.demo && !it.stopping } ?: return
        run.stage?.move(by)
        run.last?.let { publish(run, it) }
    }

    private var resting = false

    /** Only for the screen: the service rests, or no longer does. */
    @Synchronized
    fun rest(on: Boolean) {
        resting = on
        _live.value = _live.value.copy(resting = on)
    }

    /** Asks the running engine for the trouble codes. False when nothing is running. The answer comes in [live]. */
    @Synchronized
    fun readCodes(): Boolean {
        val run = current ?: return false
        run.engine.readCodes()
        return true
    }

    /** A short talk with the adapter while nothing runs. An engine that starts meanwhile waits for its end. False when one is running. */
    @Synchronized
    fun aside(work: () -> Unit): Boolean {
        if (current?.demo == false) return false
        Thread({ synchronized(aside) { work() } }, "edge-aside").start() // [work] itself looks whether it is still wanted.
        return true
    }

    /** Finishes trips that were cut short, so they are listed at home without the adapter too. A running engine does this itself. */
    @Synchronized
    fun recover(folder: File) {
        if (current == null) Thread({ synchronized(turn) { recoverTrips(folder) }; TripStore(folder).study() }, "edge-recover").start()
    }

    private fun work(run: Run, folder: File) {
        var fault: String? = null
        synchronized(turn) {
            if (run.demo) folder.deleteRecursively() // Old demo files are worth nothing.
            for (attempt in 1..TRIES) {
                if (run.stopping) break
                try {
                    folder.mkdirs()
                    if (!run.demo) synchronized(aside) { } // The adapter can only talk to one.
                    run.engine.run()
                    fault = null
                    break
                } catch (e: Exception) {
                    // Nobody looks at the phone on a drive, so try to save the rest of it.
                    Log.e("EdgeRunner", "Engine failed", e)
                    fault = "Recording stopped by a fault (${e.javaClass.simpleName})."
                    if (attempt < TRIES) pauseUnlessStopped(run)
                }
            }
        }
        finish(run, fault)
    }

    private fun pauseUnlessStopped(run: Run) {
        val end = SystemClock.elapsedRealtime() + retryMs
        while (!run.stopping && SystemClock.elapsedRealtime() < end) Thread.sleep(100)
    }

    private fun publish(run: Run, told: LiveState) {
        synchronized(this) {
            if (current !== run) return
            told.car?.let(run::follow)
            val now = SystemClock.elapsedRealtime()
            val seconds = now / 1000.0 * (if (run.demo) DEMO_SPEED else 1.0) // The demo's clock, for its holds, rings and graphs too.
            run.last = told
            val (state, anew) = run.stage?.show(told, seconds) ?: (told to false)
            if (anew) run.anew()
            val drive = run.model.add(state, seconds).let { if (run.demo && it.charge == null && Guides.of(run.car).ownReadings) it.copy(charge = DEMO_CHARGE) else it }
            run.history.add(state, run.model.read, seconds) // Only what was really read.
            _live.value = Live(true, run.demo, state, drive, now, run.stopping, run.car, run.history, scenario = run.stage?.scenario, scene = run.stage?.at ?: 0, scenes = run.stage?.count ?: 0)
        }
        run.onState(told)
    }

    private fun finish(run: Run, fault: String?) {
        synchronized(this) {
            if (current !== run) return // Replaced by a newer run, which now owns the screen and the service.
            current = null
            val state = if (fault == null) LiveState() else LiveState(phase = Phase.ERROR, message = fault)
            _live.value = if (run.demo) Live(state = state, resting = resting) else Live(state = state, car = run.car, history = run.history)
        }
        run.onEnd()
    }
}
