package com.edge.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import com.edge.core.Cars
import com.edge.core.DemoStage
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.File
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Frames of the running demo for the animated pictures in the README. All values are SIMULATED: the README says so under the pictures, which show the pages as they look in the car.
 * Only runs when EDGE_FRAMES names a folder. tools/MakeGif.java joins the frames. The name of each says when it was drawn, in ms.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DemoFramesTest {
    /** The readings first, at the demo's own pace. Then the pictures, each at its own time, however long it takes to draw one. */
    @Test fun frames() {
        val out = System.getenv("EDGE_FRAMES")
        assumeTrue(out != null)
        val states = drive(50.0)
        println("SIMULATED: ${states.size} states in ${states.last().first} s")
        film(File(out!!, "drive-sideways"), "w891dp-h411dp-land-mdpi", states, 5.0..27.0) { live, screen -> DriveScreen(live, false, AdapterStatus.NONE, screen) }
        film(File(out, "drive-upright"), "w411dp-h891dp-mdpi", states, 5.0..23.0) { live, screen -> DriveScreen(live, false, AdapterStatus.NONE, screen) }
        film(File(out, "readings"), "w411dp-h891dp-mdpi", states, 24.0..46.0, 6) { live, _ -> ReadingsScreen(live) }
    }

    /** The Drive page upright in single scenarios of the demo, for the pictures of one gauge each. Sizes as on a phone of 720 by 1600 pixels. */
    @Test fun scenarios() {
        val wanted = mapOf("Healthy pull" to "boost", "Weak fuel pump" to "rail", "Coolant loss" to "coolant", "Stuck purge valve" to "trim", "Transmission slips" to "slip")
        for ((name, file) in wanted) scene(name, file, "w360dp-h752dp-xhdpi")
    }

    /** The first picture of the public page: a strong pull with the phone sideways. */
    @Test fun sideways() = scene("Healthy pull", "pull-sideways", "w800dp-h360dp-land-xhdpi")

    private fun scene(name: String, file: String, size: String) {
        val out = System.getenv("EDGE_FRAMES")
        assumeTrue(out != null)
        val sensors = Cars.EDGE.columnsByHeader.values.filter { !it.header.startsWith("BOOST_") } // As the car: it does not answer these.
        val stage = DemoStage(Cars.EDGE)
        do stage.move(1) while (stage.scenario?.name != name)
        val seconds = stage.scenario!!.seconds
        val model = DriveModel(Guides.EDGE, Past.DEMO_SECONDS, MisfireRate.DEMO_STAYS)
        val states = (0 until (seconds * 4).toInt()).map { i ->
            val state = stage.show(LiveState(Phase.RECORDING, sensors = sensors, tripId = "demo", rows = i + 1), 1000.0 + i / 4.0).first
            i / 4.0 to Runner.Live(true, true, state, model.add(state, 1000.0 + i / 4.0).copy(charge = 78))
        }
        film(File(out!!, file), size, states, 1.0..minOf(seconds - 1, 38.0), 6) { live, screen -> DriveScreen(live, false, AdapterStatus.NONE, screen) }
    }

    /** Every state of the demo with its second. */
    private fun drive(seconds: Double): List<Pair<Double, Runner.Live>> {
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val looper = shadowOf(Looper.getMainLooper())
        val seen = java.util.Collections.synchronizedList(ArrayList<Pair<Double, Runner.Live>>())
        screen.get().startDemo()
        val start = System.nanoTime()
        var last = start
        while (System.nanoTime() - start < seconds * 1e9) {
            val now = System.nanoTime()
            looper.idleFor(Duration.ofNanos(now - last))
            last = now
            val live = Runner.live.value
            if (seen.isEmpty() || seen.last().second.state !== live.state) seen.add((now - start) / 1e9 to live)
            Thread.sleep(15)
        }
        screen.pause().stop().destroy()
        val end = System.nanoTime()
        while (Runner.live.value.running && System.nanoTime() - end < 10e9) { looper.idleFor(Duration.ofMillis(50)); Thread.sleep(50) }
        assertTrue("the demo did not run", seen.count { it.second.state.phase == Phase.RECORDING } > 50)
        return seen
    }

    private fun film(folder: File, size: String, states: List<Pair<Double, Runner.Live>>, part: ClosedFloatingPointRange<Double>, perSecond: Int = 12, page: @Composable (Runner.Live, MainActivity) -> Unit) {
        folder.mkdirs()
        RuntimeEnvironment.setQualifiers(size)
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val looper = shadowOf(Looper.getMainLooper())
        val history = History(Guides.of(states.first().second.car).graphs)
        val shown = mutableStateOf(states.first().second.copy(demo = false))
        screen.get().setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { page(shown.value, screen.get()) } } }
        val view = screen.get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var next = 0
        var first: Bitmap? = null
        for (n in 0..(part.endInclusive * perSecond).toInt()) {
            val time = n.toDouble() / perSecond
            while (next < states.size && states[next].first <= time) {
                val (at, live) = states[next++]
                if (live.state.phase == Phase.RECORDING) history.add(live.state, live.drive, at)
                shown.value = live.copy(demo = false, receivedAt = SystemClock.elapsedRealtime(), history = history)
            }
            // In small steps, so that the needles are drawn as on a phone.
            repeat(4) { looper.idleFor(Duration.ofNanos(1_000_000_000L / perSecond / 4)) }
            if (time < part.start) continue
            bitmap.eraseColor(0)
            view.draw(Canvas(bitmap))
            if (first == null) first = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            File(folder, "%06d.png".format(((time - part.start) * 1000).toInt())).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertFalse("${folder.name}: nothing moved in this film", first!!.sameAs(bitmap))
        screen.pause().stop().destroy()
        repeat(20) { looper.idleFor(Duration.ofMillis(50)) } // Compose keeps its dispatcher: unfinished work would stop the next film.
    }
}
