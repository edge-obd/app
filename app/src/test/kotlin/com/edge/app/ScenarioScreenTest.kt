package com.edge.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import com.edge.core.Cars
import com.edge.core.DemoStage
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.Scenario
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The demo's scenarios on the Drive page: sliding up and down, and the warning each of them is there for. All values are SIMULATED. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScenarioScreenTest {
    private val looper get() = shadowOf(Looper.getMainLooper())
    private lateinit var screen: ActivityController<MainActivity>

    private fun open(size: String): View {
        RuntimeEnvironment.setQualifiers(size)
        screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        return screen.get().window.decorView
    }

    /** Also after a test that failed: the demo ends, and what Compose still has to do is let run out, or the next test would stand still. See SlidingTest. */
    @After fun close() {
        if (!::screen.isInitialized) return
        screen.get().stopDemo()
        waitFor(10) { !Runner.live.value.running }
        screen.pause().stop().destroy()
        repeat(5) {
            Thread.sleep(20)
            repeat(6) { looper.idleFor(Duration.ofMillis(16)) }
        }
    }

    private fun waitFor(seconds: Int, done: () -> Boolean): Boolean {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) {
            looper.idleFor(Duration.ofMillis(50))
            if (done()) return true
            Thread.sleep(50)
        }
        return false
    }

    /** A phone draws all the time, and only then is what has changed laid out. */
    private fun settle(view: View): Bitmap {
        repeat(6) {
            looper.idleFor(Duration.ofMillis(100))
            view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)))
        }
        return Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    private fun finger(view: View, dx: Float, dy: Float) {
        val began = SystemClock.uptimeMillis()
        val x = view.width / 2f
        val y = view.height / 2f
        fun send(what: Int, part: Float) {
            val event = MotionEvent.obtain(began, SystemClock.uptimeMillis(), what, x + dx * part, y + dy * part, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            looper.idleFor(Duration.ofMillis(16))
        }
        settle(view)
        send(MotionEvent.ACTION_DOWN, 0f)
        for (i in 1..12) send(MotionEvent.ACTION_MOVE, i / 12f)
        send(MotionEvent.ACTION_UP, 1f)
        settle(view)
    }

    @Test fun `a finger up brings the next one and down the one before`() {
        val view = open("w411dp-h891dp-xhdpi")
        waitFor(3) { false } // The logo goes first.
        finger(view, 0f, -500f)
        assertEquals("without the demo nothing happens", null, Runner.live.value.scenario)
        screen.get().startDemo()
        assertTrue(waitFor(30) { Runner.live.value.state.phase == Phase.RECORDING && Runner.live.value.state.rows > 3 })
        waitFor(1) { false }
        fun name() = Runner.live.value.scenario?.name
        assertEquals("it starts with the whole drive", null, name())
        assertEquals("the yellow line below says the rest", "Demo", statusText(Runner.live.value, false, AdapterStatus.NONE))
        // It warms by almost 3 degrees a second while this computer draws, and a busy one was once too late to see it cold. So all that comes is written down beside it.
        val seen = java.util.concurrent.ConcurrentLinkedQueue<Triple<Long, String?, Double>>()
        val began = System.nanoTime()
        val writer = kotlin.concurrent.thread(isDaemon = true) {
            while (!Thread.interrupted()) {
                Runner.live.value.let { live -> live.drive.coolant.value?.let { seen += Triple((System.nanoTime() - began) / 1_000_000, live.scenario?.name, it) } }
                try { Thread.sleep(20) } catch (e: InterruptedException) { break }
            }
        }
        fun wasCold() = seen.any { (_, during, degrees) -> during == "Cold start" && degrees < 40 }
        fun told() = seen.toList().let { all -> all.filterIndexed { i, one -> i == 0 || one.second != all[i - 1].second || one.third != all[i - 1].third } }.joinToString { "${it.first} ms ${it.second} ${it.third.toInt()}" }
        finger(view, 0f, -500f)
        assertEquals("Cold start", name())
        assertEquals("Cold start", sceneOf(Runner.live.value))
        fun coolant() = Runner.live.value.drive.coolant.value!!
        assertTrue("its own readings: ${told()}", waitFor(3) { wasCold() })
        finger(view, 0f, -30f)
        assertEquals("a touch is no slide", "Cold start", name())
        // The touch opened all about the gauge under it. A finger moves its words then, and not the scenario behind it. Back closes it.
        finger(view, 0f, -500f)
        assertEquals("the words lie over it", "Cold start", name())
        screen.get().onBackPressedDispatcher.onBackPressed()
        settle(view)
        finger(view, 0f, -500f)
        assertEquals("Healthy pull", name())
        assertTrue("warm: ${coolant()}", waitFor(3) { coolant() > 75 })
        seen.clear() // From here on it was warm, so a cold reading is one of the scenario before.
        finger(view, 0f, 500f)
        assertEquals("Cold start", name())
        assertTrue("and cold again: ${told()}", waitFor(3) { wasCold() })
        println("the coolant of the demo: ${told()}")
        writer.interrupt()
        finger(view, 0f, 500f)
        assertEquals("back in the whole drive", null, name())
        finger(view, 0f, 500f)
        assertEquals("before the first comes the last", "Not charging", name())
        screen.get().stopDemo()
        assertTrue("the demo ends", waitFor(10) { !Runner.live.value.running })
    }

    @Test fun `Health says what to look at`() {
        for (car in Cars.ALL) for (one in Scenario.of(car)) {
            assertTrue(one.name, hasWordsFor(one.name))
            val look = lookAt(one.name, car)
            assertEquals(one.name, one.name in listOf("Cold start", "Healthy pull"), look.steps.isEmpty())
            for (words in look.steps + look.sees) assertTrue("${one.name}: $words", words.length <= 125 && "\u2014" !in words && "predict" !in words)
        }
        val view = open("w360dp-h780dp-xhdpi")
        val shown = mutableStateOf(Runner.Live(true, true, LiveState(Phase.RECORDING)))
        screen.get().setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { HealthScreen(shown.value) } } }
        val seen = ArrayList<Bitmap>()
        for (one in listOf(null) + Scenario.of(Cars.EDGE)) {
            shown.value = shown.value.copy(scenario = one)
            val bitmap = settle(view)
            assertTrue("${one?.name} looks like the one before", seen.none { it.sameAs(bitmap) })
            seen += bitmap
            File(System.getProperty("edge.screens")!!, "scenario-health-%02d.png".format(seen.size - 1)).apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun `each scenario brings its warning and no other`() {
        val view = open("w360dp-h780dp-xhdpi")
        val shown = mutableStateOf(Runner.Live())
        screen.get().setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { DriveScreen(shown.value, false, AdapterStatus.NONE, screen.get()) } } }
        // Without the general boost reading: neither the car nor the demo answers it, and with it the dial would compare other readings.
        val sensors = Cars.EDGE.columnsByHeader.values.filter { !it.header.startsWith("BOOST_") }
        assertTrue(sensors.any { it.header == "TCBP_DSD (kPa)" })
        val stage = DemoStage(Cars.EDGE)
        val wrong = ArrayList<String>()
        for (n in 1 until stage.count) {
            stage.move(1)
            val one = stage.scenario!!
            val model = DriveModel(Guides.EDGE, Past.DEMO_SECONDS, MisfireRate.DEMO_STAYS)
            val worst = HashMap<String, Level>()
            var best: Pair<Int, DriveView>? = null
            var short = 0
            for (i in 0 until (one.seconds * 2).toInt()) {
                val now = 1000.0 * n + i / 2.0
                val state = stage.show(LiveState(Phase.RECORDING, sensors = sensors, tripId = "demo", rows = i + 1), now).first
                val d = model.add(state, now)
                val levels = mapOf("coolant" to d.coolantLevel, "trans" to d.transLevel, "slip" to d.slipLevel, "trim" to d.trimLevel, "volts" to d.voltsLevel, "misfires" to (d.misfireLevels.maxOrNull() ?: Level.NONE))
                for ((what, level) in levels) worst[what] = maxOf(worst[what] ?: Level.NONE, level)
                val falls = (d.boostTarget ?: 0.0) > 60 && d.boost!! < d.boostTarget!! * .6 || (d.railTarget.value ?: 0.0) > 6000 && d.rail.value!! < d.railTarget.value!! * .7
                if (falls) short++
                val weight = levels.values.sumOf { it.ordinal } * 10 + (if (d.slipLevel != Level.NONE && (d.slip.value ?: 0.0) > 200) 3 else 0) + (if (falls) 5 else 0) + (if ((d.boost ?: 0.0) > 60) 1 else 0)
                if (best == null || weight >= best.first) best = weight to d
            }
            val own = mapOf("Coolant loss" to "coolant", "Coolant leak inside" to "misfires", "Worn plug or coil" to "misfires", "Stuck purge valve" to "trim", "Transmission slips" to "slip", "Towing uphill" to "trans", "Not charging" to "volts")[one.name]
            for ((what, level) in worst) if ((level > Level.NONE) != (what == own)) wrong += "${one.name}: $what is $level"
            if ((short >= 8) != (one.name in listOf("Wastegate or leak", "Weak fuel pump"))) wrong += "${one.name}: a bar is short for ${short / 2.0} s"
            shown.value = Runner.Live(true, true, LiveState(Phase.RECORDING), best!!.second.copy(charge = 78), SystemClock.elapsedRealtime(), scenario = one, scene = n, scenes = stage.count)
            repeat(20) { looper.idleFor(Duration.ofMillis(100)); view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))) }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(System.getProperty("edge.screens")!!, "scenario-%02d.png".format(n)).apply { parentFile!!.mkdirs() }.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }
}
