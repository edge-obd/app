package com.edge.app

import android.os.SystemClock
import android.util.Log
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.DriveEngine
import com.edge.core.EngineSettings
import com.edge.core.LinkOpener
import com.edge.core.LiveState
import com.edge.core.Phase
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
    )

    private class Run(val demo: Boolean, val car: CarProfile, val onState: (LiveState) -> Unit, val onEnd: () -> Unit) {
        lateinit var engine: DriveEngine
        val model = DriveModel(Guides.of(car))
        val history = History(Guides.of(car).graphs)
        @Volatile var stopping = false
    }

    private val turn = Any() // Held by the running engine, so a new one waits until the old one has let go of the adapter.
    private var current: Run? = null
    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live.asStateFlow()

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
        run.engine = createEngine(folder, opener, settings) { publish(run, it) }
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

    private fun publish(run: Run, state: LiveState) {
        synchronized(this) {
            if (current !== run) return
            val now = SystemClock.elapsedRealtime()
            val drive = run.model.add(state, now / 1000.0)
            run.history.add(state, drive, now / 1000.0)
            _live.value = Live(true, run.demo, state, drive, now, run.stopping, run.car, run.history)
        }
        run.onState(state)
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
