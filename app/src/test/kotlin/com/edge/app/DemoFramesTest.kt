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
import org.robolectric.shadows.ShadowChoreographer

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

    /**
     * For a film: a recorded drive, and in three of the four scenes one fault laid over it. MEASURED: everything
     * but the readings named here. SIMULATED: these, taken from the demo's scenario at the same second. The drives are copies outside the project: EDGE_DRIVES names their folder.
     */
    @Test fun recorded() {
        recordedScene("pull.csv", 1599.0, "real-boost", null, emptySet())
        recordedScene("calm.csv", 240.0, "real-coolant", "Coolant loss", setOf("ECT", "CHT2"))
        recordedScene("calm.csv", 240.0, "real-slip", "Transmission slips", setOf("TC_SLIPACT", "SLIP_DSD"))
        recordedScene("calm.csv", 240.0, "real-trim", "Stuck purge valve", setOf("STFT1", "LTFT1"))
    }

    /**
     * The same for a film that has to run smoothly: real time, 30 pictures a second, one long drive. EDGE_SMOOTH names the scenes to draw, with commas between.
     * MEASURED: everything but the readings with a list of points. SIMULATED: these, a straight line from point to point (second of the scene to value).
     */
    @Test fun smooth() {
        val only = System.getenv("EDGE_SMOOTH")?.split(",")
        fun want(name: String) = only == null || name in only
        val coolant = listOf(-25.0 to 84.0, 0.0 to 109.2, 2.5 to 111.0, 6.5 to 113.6)
        val trim = listOf(-5.0 to 8.0, 0.0 to 14.0, 2.2 to 21.2, 4.0 to 25.2, 6.5 to 28.0)
        if (want("smooth-drive")) smoothScene("pull.csv", 1596.0, 17.0, "smooth-drive", emptyMap())
        if (want("smooth-coolant")) smoothScene("calm.csv", 1098.5, 6.5, "smooth-coolant", mapOf("ECT" to coolant, "CHT2" to coolant.map { it.first to it.second + 12 }))
        if (want("smooth-slip")) smoothScene("calm.csv", 1104.5, 6.5, "smooth-slip", mapOf("TC_SLIPACT" to listOf(-3.0 to 70.0, 0.0 to 100.0, .6 to 150.0, 3.2 to 330.0, 6.5 to 430.0), "SLIP_DSD" to listOf(-3.0 to 0.0, 6.5 to 0.0)))
        if (want("smooth-trim")) smoothScene("calm.csv", 1110.5, 6.5, "smooth-trim", mapOf("LTFT1" to listOf(-5.0 to 9.4, 6.5 to 9.4), "STFT1" to trim.map { it.first to it.second - 9.4 }))
    }

    /** Single pictures for a post in the US: °F, sharp, two a second. The same drives, readings and faults laid over as in [smooth]. */
    @Test fun stills() {
        val settings = AppSettings(RuntimeEnvironment.getApplication())
        settings.fahrenheit = true
        Units.fahrenheit = true
        try {
            val coolant = listOf(-25.0 to 84.0, 0.0 to 109.2, 2.5 to 111.0, 6.5 to 113.6)
            smoothScene("pull.csv", 1596.0, 16.0, "still-drive", emptyMap(), "w360dp-h752dp-xxhdpi", 2)
            smoothScene("pull.csv", 1596.0, 16.0, "still-sideways", emptyMap(), "w800dp-h360dp-land-xxhdpi", 2)
            smoothScene("calm.csv", 1098.5, 6.5, "still-coolant", mapOf("ECT" to coolant, "CHT2" to coolant.map { it.first to it.second + 12 }), "w360dp-h752dp-xxhdpi", 2)
        } finally {
            settings.fahrenheit = false
            Units.fahrenheit = false
        }
    }

    private fun smoothScene(drive: String, from: Double, long: Double, file: String, laidOver: Map<String, List<Pair<Double, Double>>>, size: String = "w360dp-h752dp-xhdpi", perSecond: Int = 30) {
        val out = System.getenv("EDGE_FRAMES")
        val drives = System.getenv("EDGE_DRIVES")
        assumeTrue(out != null && drives != null)
        val byHeader = Cars.EDGE.columnsByHeader
        val sensors = byHeader.values.filter { !it.header.startsWith("BOOST_") }
        val lines = File(drives!!, drive).readLines()
        val columns = lines.first().split(",").map { byHeader[it] }
        val time = lines.first().split(",").indexOf("Time (s)")
        val rows = lines.drop(1).map { it.split(",") }.filter { it.size > time && it[time].isNotEmpty() }.map { it[time].toDouble() to it }.filter { it.first >= from - 90 && it.first <= from + long + 1 }
        val over = laidOver.map { (name, points) -> sensors.single { it.header.substringBefore(" (") == name }.id to points }
        val known = sensors.map { it.id }.toSet()
        val steps = if (over.isEmpty()) emptyList() else generateSequence(over.minOf { it.second.first().first }) { it + .25 }.takeWhile { it <= long }.map { from + it }.toList()
        val model = DriveModel(Guides.EDGE)
        val states = (rows.map { it.first } + steps).distinct().sorted().mapNotNull { at ->
            val row = rows.lastOrNull { it.first <= at }?.second ?: return@mapNotNull null
            val real = row.indices.mapNotNull { i -> columns.getOrNull(i)?.let { sensor -> row[i].toDoubleOrNull()?.let { sensor.id to it } } }.toMap().filterKeys { it in known }
            val laid = over.filter { at - from >= it.second.first().first }.associate { (id, points) ->
                val t = at - from
                val next = points.indexOfFirst { it.first >= t }.let { if (it < 0) points.size - 1 else it }.coerceAtLeast(1)
                val (a, b) = points[next - 1] to points[next]
                id to a.second + (b.second - a.second) * ((t - a.first) / (b.first - a.first)).coerceIn(0.0, 1.0)
            }
            val state = LiveState(Phase.RECORDING, sensors = sensors, tripId = "drive", rows = 1 + rows.count { it.first <= at }, latest = real + laid, readAt = (real + laid).keys.associateWith { at }, seconds = at)
            at - from to Runner.Live(true, true, state, model.add(state, 1000.0 + at).copy(charge = 85))
        }
        assertTrue("$file: only ${states.size} states", states.size > 60)
        film(File(out!!, file), size, states, 0.0..long - 1.0 / perSecond, perSecond) { live, screen -> DriveScreen(live, false, AdapterStatus.NONE, screen) }
    }

    private fun recordedScene(drive: String, from: Double, file: String, fault: String?, laidOver: Set<String>) {
        val out = System.getenv("EDGE_FRAMES")
        val drives = System.getenv("EDGE_DRIVES")
        assumeTrue(out != null && drives != null)
        val byHeader = Cars.EDGE.columnsByHeader
        val sensors = byHeader.values.filter { !it.header.startsWith("BOOST_") }
        val lines = File(drives!!, drive).readLines()
        val columns = lines.first().split(",").map { byHeader[it] }
        val time = lines.first().split(",").indexOf("Time (s)")
        val rows = lines.drop(1).map { it.split(",") }.filter { it.size > time && it[time].isNotEmpty() }
        val stage = fault?.let { name -> DemoStage(Cars.EDGE).also { do it.move(1) while (it.scenario?.name != name) } }
        val overIds = sensors.filter { it.header.substringBefore(" (") in laidOver }.map { it.id }.toSet()
        assertTrue("$file: ${laidOver.size} readings to lay over, found ${overIds.size}", overIds.size == laidOver.size)
        val model = DriveModel(Guides.EDGE)
        val states = ArrayList<Pair<Double, Runner.Live>>()
        for ((n, row) in rows.withIndex()) {
            val at = row[time].toDouble()
            if (at < from - 90 || at > from + 40) continue // The minute and a half before fills the gauges' memory.
            val real = row.indices.mapNotNull { i -> columns.getOrNull(i)?.let { sensor -> row[i].toDoubleOrNull()?.let { sensor.id to it } } }.toMap().filterKeys { id -> sensors.any { it.id == id } }
            val base = LiveState(Phase.RECORDING, sensors = sensors, tripId = "drive", rows = n + 1)
            val over = if (stage != null && at >= from) stage.show(base, 1000.0 + at - from).first.latest.filterKeys { it in overIds } else emptyMap()
            val latest = real + over
            val state = base.copy(latest = latest, readAt = latest.keys.associateWith { at }, seconds = at)
            states.add(at - from to Runner.Live(true, true, state, model.add(state, 1000.0 + at).copy(charge = 85)))
        }
        assertTrue("$file: only ${states.size} rows", states.size > 60)
        film(File(out!!, file), "w360dp-h752dp-xhdpi", states, 1.0..36.0, 6) { live, screen -> DriveScreen(live, false, AdapterStatus.NONE, screen) }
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
        // A picture every 16 ms, and only when the clock is moved here. Otherwise the clock runs on by itself until every needle stands still, and the film jumps from reading to reading.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val looper = shadowOf(Looper.getMainLooper())
        val history = History(Guides.of(states.first().second.car).graphs)
        val shown = mutableStateOf(states.first().second.copy(demo = false))
        screen.get().setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { page(shown.value, screen.get()) } } }
        looper.idleFor(Duration.ofMillis(300)) // Without it the page has no size yet.
        val view = screen.get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var next = 0
        var first: Bitmap? = null
        var before: Bitmap? = null
        var moved = 0
        var drawn = 0
        val begin = SystemClock.uptimeMillis()
        // Three seconds before the first picture, so that no needle still comes from an old value.
        for (n in -3 * perSecond..(part.endInclusive * perSecond).toInt()) {
            val time = n.toDouble() / perSecond
            while (next < states.size && states[next].first <= time) {
                val (at, live) = states[next++]
                if (live.state.phase == Phase.RECORDING) history.add(live.state, live.drive, at)
                shown.value = live.copy(demo = false, receivedAt = SystemClock.elapsedRealtime(), history = history)
            }
            looper.idleFor(Duration.ofMillis(begin + ((n + 1 + 3 * perSecond) * 1000L / perSecond) - SystemClock.uptimeMillis()))
            if (time < part.start) continue
            bitmap.eraseColor(0)
            view.draw(Canvas(bitmap))
            if (first == null) first = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            drawn++
            if (before?.sameAs(bitmap) == false) moved++
            before = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            File(folder, "%06d.png".format(((time - part.start) * 1000).toInt())).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        println("${folder.name}: $moved of $drawn pictures differ from the one before")
        assertFalse("${folder.name}: nothing moved in this film", first!!.sameAs(bitmap))
        assertTrue("${folder.name}: the needles jump, only $moved of $drawn pictures are new", moved > drawn / 2)
        screen.pause().stop().destroy()
        repeat(20) { looper.idleFor(Duration.ofMillis(50)) } // Compose keeps its dispatcher: unfinished work would stop the next film.
    }
}
