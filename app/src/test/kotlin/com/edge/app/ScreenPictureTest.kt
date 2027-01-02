package com.edge.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import com.edge.core.Cars
import com.edge.core.CodeState
import com.edge.core.FreezeFrame
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.SelfTests
import com.edge.core.Sensor
import com.edge.core.TestResult
import com.edge.core.TroubleCodes
import java.io.File
import java.time.Duration
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import com.edge.core.simulatedTrip
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the real screens to the build folder, so they can be looked at without a phone. All values are SIMULATED. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenPictureTest {
    @After fun stop() {
        Runner.stop()
        waitFor(10) { !Runner.live.value.running }
        // Compose's dispatcher outlives a test. Work left in it here would keep the pages of the next test from ever moving.
        for (i in 0 until 60) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun waitFor(seconds: Int, done: () -> Boolean): Boolean {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (done()) return true
            Thread.sleep(50)
        }
        return false
    }

    private fun picture(view: View, name: String): Bitmap {
        // A phone draws all the time, and what is measured while drawing shows in the pictures after it. Here nothing was drawn yet.
        repeat(3) {
            view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File(System.getProperty("edge.screens")!!, "$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    /** A made-up half hour, or its first [parts]: standing at lights, faster later on, warm after two thirds. */
    private fun madeUp(parts: Int, low: Boolean = false) = List(parts) { i ->
        if (i in 40..41) null else RingPart(if (i % 13 < 3) 0.0 else 30.0 + i + 15 * sin(i / 3.0), (.2 + i / 70.0).coerceAtMost(1.0), if (i == 30 || i == 33) 2 else if (i > 60 && i % 9 == 0) 8 else 0, if (low && i > 70) 12.1 else 14.1 + .4 * sin(i / 5.0), low && i > 70)
    }

    /** Made-up values in every zone. */
    @Test fun gaugesInEveryZone() {
        val hot = DriveView(
            coolant = Reading(108.0), coolantPerMinute = 3.1, coolantLevel = Level.OVER, warmth = 1.0, past = madeUp(90, low = true), charge = 86, misfiresBy = listOf(6, 14, 5, 3),
            trans = Reading(98.0), transPerMinute = 1.2, oil = Reading(118.0, unproven = true), oilEstimated = true,
            boost = 96.0, boostAtTurbo = true, boostTarget = 121.0, boostSeconds = 1.4,
            trimShort = 8.0, trimLong = 14.1, trimLongRange = -7.0..14.8, trimLevel = Level.OVER, volts = 12.1, voltsLevel = Level.WATCH, engineRunning = true,
            rail = Reading(17900.0), railTarget = Reading(20000.0, unproven = true), load = 88.0, misfires = Reading(28.0, unproven = true), slip = Reading(17.0), slipTarget = 10.0,
            coolantUsual = 82.0..98.0, transUsual = 80.0..100.0,
        )
        val calm = hot.copy(
            coolant = Reading(92.0), coolantPerMinute = .4, coolantLevel = Level.NONE, trans = Reading(78.0), transPerMinute = .9, oil = Reading(),
            boost = 55.0, boostTarget = 60.0, trimShort = -1.6, trimLong = -1.5, trimLongRange = -4.7..2.3, trimLevel = Level.NONE, volts = 14.2, voltsLevel = Level.NONE,
            rail = Reading(11000.0), railTarget = Reading(12400.0), misfires = Reading(0.0), misfiresBy = listOf(0, 0, 0, 0), warmth = .55, load = 42.0, past = madeUp(24), charge = 62,
        )
        for ((name, size, drive) in listOf(
            Triple("upright-zones", "w411dp-h891dp-xxhdpi", hot), Triple("sideways-zones", "w800dp-h360dp-land-xhdpi", hot), Triple("small-zones", "w360dp-h640dp-xhdpi", hot),
            Triple("upright-calm", "w360dp-h800dp-xhdpi", calm), Triple("sideways-calm", "w800dp-h360dp-land-xhdpi", calm),
            // For the Guide: every part it explains can be seen.
            Triple("guide-drive", "w360dp-h800dp-xhdpi", calm.copy(oil = Reading(84.0, unproven = true), oilEstimated = true, boostMost = 118.0, misfires = Reading(3.0), misfiresBy = listOf(0, 3, 0, 0), slip = Reading(45.0))),
            Triple("sideways-same", "w800dp-h360dp-land-xhdpi", calm.copy(oil = Reading(79.0, unproven = true), oilEstimated = true)),
        )) {
            RuntimeEnvironment.setQualifiers(size)
            val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
            screen.get().setContent {
                val live = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING, seconds = 4354.0), drive = drive)
                EdgeTheme {
                    Surface(color = Ink.back, contentColor = Ink.text) { DriveScreen(live, false, AdapterStatus.NONE, screen.get()) }
                }
            }
            waitFor(1) { false }
            picture(screen.get().window.decorView, name)
            if (name == "sideways-zones") assertTrue("the battery warning is ${sizeOf(screen.get().window.decorView, "Batt LOW")} sp", (sizeOf(screen.get().window.decorView, "Batt LOW") ?: 0f) >= 11)
            screen.pause().stop().destroy()
        }
    }

    /** The whole app with the phone turned to each side: the names of the pages stand on the other side, and every number is there in full. */
    @Test fun turnedToEitherSide() {
        val few = DriveView(
            coolant = Reading(92.0), trans = Reading(84.0), oil = Reading(95.0, unproven = true), intake = 24.0, warmth = 1.0, engineRunning = true, boostAtTurbo = true, boost = 62.0, boostTarget = 78.0, boostMost = 96.0,
            slip = Reading(14.0), rail = Reading(11000.0), railTarget = Reading(12400.0), trimShort = -1.6, trimLong = -1.5, volts = 14.2, charge = 62, load = 42.0, misfires = Reading(14.0), misfiresBy = listOf(1, 3, 0, 10),
            misfireLevels = List(4) { Level.NONE }, past = List(90) { i -> RingPart(listOf(0.0, 4.0, 5.0, 6.0, 9.0, 14.0, 22.0, 35.0, 60.0, 95.0)[i / 4 % 10], (i / 25.0).coerceAtMost(1.0), if (i % 20 == 7) 3 else 0, 14.1) },
        )
        val live = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING, seconds = 754.0), drive = few, receivedAt = android.os.SystemClock.elapsedRealtime())
        val drawn = listOf("turned-left" to 1, "turned-right" to 3, "turned-upright" to 0, "turned-over" to 2).map { (name, turn) ->
            page(name, if (turn % 2 == 0) "w360dp-h752dp-xhdpi" else "w752dp-h360dp-land-xhdpi") {
                androidx.compose.runtime.CompositionLocalProvider(LocalTurn provides turn) { Pages(live, live, false, false, AdapterStatus.READY, LocalContext.current as MainActivity) }
            }.also { assertTrue("$name $said", listOf("Load", "Misfires", "14", "Battery", "Settings").all { one -> said.keys.any { one in it } }) }
        }
        assertFalse("the same either way", drawn[0].sameAs(drawn[1]))
        assertFalse("the same upside down", drawn[2].sameAs(drawn[3]))
    }

    /** What the stop took from the battery, and that the car is off, over the Drive page both ways round. SIMULATED. */
    @Test fun newsOverTheDrivePage() {
        val drive = DriveView(coolant = Reading(64.0), trans = Reading(41.0), oil = Reading(58.0, unproven = true), warmth = .4, engineRunning = true, volts = 14.2, charge = 86, load = 12.0)
        val live = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING, seconds = 24.0), drive = drive, receivedAt = android.os.SystemClock.elapsedRealtime())
        val drain = newsOf(com.edge.core.drainOf(0, 14 * 3_600_000L, 90, 86, emptyList())!!)
        try {
            for ((name, news) in listOf("news-drain" to drain, "news-off" to Notice.CAR_OFF)) for ((way, size) in listOf("upright" to "w360dp-h752dp-xhdpi", "sideways" to "w752dp-h360dp-land-xhdpi", "turned" to "w752dp-h360dp-land-xhdpi")) {
                Notice.say(news)
                page("$name-$way", size) { CompositionLocalProvider(LocalTurn provides (if (way == "turned") 3 else if (way == "upright") 0 else 1)) { Pages(live, live, false, false, AdapterStatus.READY, LocalContext.current as MainActivity) } }
                assertTrue("$name $said", said.keys.any { news.title in it } && said.keys.any { news.text in it })
            }
        } finally {
            Notice.clear()
        }
    }

    /** Until the car told how full its battery is, a faint pulse says that it is being asked. SIMULATED. */
    @Test fun batteryStillAsked() {
        val none = DriveView(coolant = Reading(64.0), trans = Reading(41.0), oil = Reading(58.0, unproven = true), warmth = .4, engineRunning = true, volts = 14.2, load = 12.0)
        fun live(drive: DriveView, phase: Phase = Phase.RECORDING) = Runner.Live(running = true, state = LiveState(phase = phase, seconds = 24.0), drive = drive, receivedAt = android.os.SystemClock.elapsedRealtime())
        for ((way, size) in listOf("upright" to "w360dp-h752dp-xhdpi", "sideways" to "w752dp-h360dp-land-xhdpi")) {
            val drawn = listOf("asked" to live(none), "before" to live(none.copy(charge = 82, old = setOf(Part.CHARGE))), "told" to live(none.copy(charge = 82)), "nobody" to live(none, Phase.WAITING)).associate { (name, one) ->
                name to page("battery-$name-$way", size) { Pages(one, one, false, false, AdapterStatus.READY, LocalContext.current as MainActivity) }.also {
                    assertEquals("$name-$way $said", name == "before" || name == "told", said.keys.any { "82 %" in it })
                }
            }
            assertFalse("the pulse is seen", drawn["asked"]!!.sameAs(drawn["nobody"]!!))
            assertFalse("a charge of before looks weaker", drawn["before"]!!.sameAs(drawn["told"]!!))
        }
    }

    /** The battery of the parked car on Health, with the demo's made-up values. */
    @Test fun vampireDrain() {
        val now = 1_800_000_000_000
        page("health-drain", "w360dp-h760dp-xhdpi") { Page { BatteryCard(demoTrips(Cars.EDGE, now), demoPlug(now)) } }
        assertTrue("$said", said.keys.any { "Vampire drain" in it } && said.keys.any { "At the plug with the car off: 12.9 V, then 12.5 V 14 h later. 15 readings." in it } && said.keys.any { "(82 % to 77 %)" in it })
    }

    /** One line at the end of Trips, and what is behind it. */
    @Test fun archivedDrives() {
        page("archive", "w360dp-h560dp-xhdpi") {
            Page {
                ArchiveLine(23, false) {}; ArchiveLine(1, true) {}
                ArchivedCard(madeUp(754.0).copy(archived = true), true, true, {}) {}; ArchivedCard(madeUp(40_354.0).copy(archived = true), false, false, {}) {}
            }
        }
        assertTrue("cut off: $said", said.none { it.value })
    }

    /** The owner saw the message run into the small dial on 2026-12-27. */
    @Test fun messagesStandClearOfTheTrip() {
        for ((name, size, state) in listOf(
            Triple("asking-upright", "w360dp-h800dp-xhdpi", LiveState(phase = Phase.CONNECTING, message = "Asking the car which sensors it has.")),
            Triple("asking-small", "w360dp-h640dp-xhdpi", LiveState(phase = Phase.CONNECTING, message = "Asking the car which sensors it has.")),
        )) page(name, size) { DriveScreen(Runner.Live(running = true, state = state), false, AdapterStatus.READY, LocalContext.current as MainActivity) }
        page("stale-upright", "w360dp-h800dp-xhdpi") {
            DriveScreen(Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING, seconds = 60.0)), true, AdapterStatus.READY, LocalContext.current as MainActivity)
        }
    }

    /** Everything that can be off, off and on, and the pages in °F and miles. */
    @Test fun unitsAndWhatIsOff() {
        try {
            page("off", "w360dp-h330dp-xhdpi") { Page { DashcamSoon(); Card { Heading(Signs.CAMERA, "Dashcam", "Off. Films the road while the car drives", Ink.good, off = true); Heading(Signs.CAMERA, "Dashcam", "Films when the car drives.", Ink.good) } } }
            val csv = simulatedTrip(File(System.getProperty("java.io.tmpdir"), "units-picture"), Cars.EDGE)
            val graphs = Graphs.ofTrip(Guides.EDGE)
            val samples = samplesOf(csv, Cars.EDGE, graphs)
            val drive = DriveView(coolant = Reading(92.0), trans = Reading(78.0), oil = Reading(84.0, unproven = true), boost = 55.0, boostAtTurbo = true, boostTarget = 60.0, slip = Reading(17.0), rail = Reading(11000.0), railTarget = Reading(12400.0), volts = 14.2, engineRunning = true)
            page("fahrenheit-drive", "w800dp-h360dp-land-xhdpi") {
                Units.fahrenheit = true; Units.miles = true
                DriveScreen(Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING, seconds = 60.0), drive = drive), false, AdapterStatus.NONE, LocalContext.current as MainActivity)
            }
            page("fahrenheit-report", "w360dp-h2400dp-xhdpi") { Units.fahrenheit = true; Units.miles = true; ReportView(remember { reportOf(csv) }, graphs, samples) }
            csv.parentFile!!.deleteRecursively()
        } finally { Units.fahrenheit = false; Units.miles = null }
    }

    /** The other cars have four dials. */
    @Test fun otherCarsShowTheirDemo() {
        for ((car, size) in listOf(Cars.SEBRING to "w360dp-h640dp-xhdpi", Cars.RAV4 to "w891dp-h411dp-land-xxhdpi", Cars.SAAB to "w360dp-h640dp-xhdpi")) {
            RuntimeEnvironment.setQualifiers(size)
            val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
            AppSettings(screen.get()).car = car
            screen.get().startDemo()
            // One wire carries about two rows a second.
            assertTrue(car.name, waitFor(30) { Runner.live.value.state.phase == Phase.RECORDING && Runner.live.value.state.rows > 25 })
            assertTrue(Runner.live.value.car === car && Runner.live.value.drive.volts != null)
            screen.get().readCodes()
            assertTrue(car.name, waitFor(10) { Runner.live.value.state.codes.codes?.stored == listOf("P0456") })
            // Reading codes stops the readings for a while, longest on one wire. Then they come back.
            val rows0 = Runner.live.value.state.rows
            assertTrue(car.name, waitFor(20) { Runner.live.value.state.rows > rows0 + 8 && Runner.live.value.drive.coolant.value != null && Runner.live.value.drive.rpm != null })
            waitFor(1) { false }
            val seen = picture(screen.get().window.decorView, car.id)
            // Every dial is there, also those the car before did not have: the unit or the scale is drawn in each tile.
            val sideways = seen.width > seen.height
            val rows = if (sideways) 2 else Guides.of(car).dials.size / 2
            val columns = Guides.of(car).dials.size / rows
            // Sideways the dials have the whole height, and the strip with everything else is beside them.
            val width = seen.width - if (sideways) (SIDE.value * screen.get().resources.displayMetrics.density).toInt() else 0
            val above = if (sideways) 0 else 18
            val high = if (sideways) 100 else 50
            for (n in 0 until columns * rows) {
                val left = width * (n % columns) / columns
                val top = seen.height * (above + high * (n / columns) / rows) / 100
                val spots = HashSet<Int>()
                for (x in left until left + width / columns step 4) for (y in top until top + seen.height * high / rows / 100 step 4) spots += seen.getPixel(x, y)
                assertTrue("${car.name}: dial ${n + 1} is empty", spots.size > 100)
            }
            screen.pause().stop().destroy()
            assertTrue(waitFor(10) { !Runner.live.value.running })
            AppSettings(screen.get()).car = Cars.EDGE
        }
    }

    /** Made-up codes: with parts, unknown, and a list the car did not give. */
    @Test fun codesScreen() {
        val state = LiveState(
            phase = Phase.RECORDING,
            codes = CodeState(false, TroubleCodes(true, 3, listOf("P0456", "P0217", "P1FFF"), listOf("P0171"), null, 1234, 87, 41, mapOf("Misfire" to true, "Catalyst" to true, "Fuel vapor leaks" to false, "O2 sensors" to false),
                FreezeFrame("P0456", mapOf("010C" to 1700.0, "010D" to 80.0, "0105" to 91.0, "0103" to 2.0, "011F" to 1260.0), listOf("0133")),
                SelfTests(listOf(TestResult(0x21, 0x81, 0x20, 74, 0, 256), TestResult(0x3C, 0x83, 0x20, 271, 0, 256), TestResult(0x42, 0x81, 0x0E, 0, 0, 0)) +
                    (0xA2..0xA5).flatMap { listOf(TestResult(it, 0x0B, 0x24, 6 * (it % 2), 0, 65535), TestResult(it, 0x0C, 0x24, 14 * (it % 2), 0, 65535)) }, listOf(1))), 1_800_000_000_000),
        )
        RuntimeEnvironment.setQualifiers("w360dp-h2600dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { CodesScreen(Runner.Live(running = true, state = state), screen.get()) } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "codes")
        // The demo's made-up history: every way a code can end.
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { CodesScreen(Runner.Live(running = true, demo = true, state = state.copy(codes = state.codes.copy(utcMillis = System.currentTimeMillis()))), screen.get()) } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "codes-history")
        screen.pause().stop().destroy()
    }

    /** Made-up trips with a trend, a service log and codes. */
    @Test fun healthScreen() {
        val folder = File.createTempFile("log", "").apply { delete(); mkdirs() }
        val now = 1_800_000_000_000
        val log = ServiceLog(File(folder, "service.json"))
        log.save(
            listOf(
                Service("Engine oil", 124_000.0, now - 200L * 86_400_000, 5000.0, 6), Service("Transmission fluid", 40_000.0, null, 90_000.0, null),
                Service("Spark plugs", null, null, 60_000.0, null),
            ),
            Odometer(128_000.0, now - 40L * 86_400_000),
        )
        val trips = HealthTest.trips(now)
        RuntimeEnvironment.setQualifiers("w360dp-h2900dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { HealthView(Cars.EDGE, trips, log, CodeBook(screen.get()), now) } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "health")
        screen.pause().stop().destroy()
        folder.deleteRecursively()
    }

    /** Made-up numbers of a drive of twelve minutes, with a reading that stops arriving for a while. */
    @Test fun readingsScreen() {
        for ((car, size) in listOf(Cars.EDGE to "w360dp-h1900dp-xhdpi", Cars.RAV4 to "w360dp-h1600dp-xhdpi", Cars.SAAB to "w891dp-h1900dp-xhdpi")) {
            val history = History(Guides.of(car).graphs)
            for (i in 0 until 1440) {
                val t = i / 2.0
                val push = maxOf(0.0, sin(t / 23) * sin(t / 7)) // Now and then the owner accelerates.
                history.add(
                    LiveState(Phase.RECORDING, sensors = listOf(Sensor("0111", "TP (%)", "Throttle", 0.0, false), Sensor("01F7", "NT (rpm)", "Input", 0.0, false)), latest = mapOf("0111" to 14 + 50 * push, "01F7" to 1100 + 1900 * push)),
                    DriveView(
                        coolant = Reading(60 + 30 * minOf(1.0, t / 300)), trans = Reading(40 + 42 * minOf(1.0, t / 600)), boost = 110 * push - 40, boostTarget = 118 * push - 40,
                        rail = Reading(if (t in 500.0..530.0) null else 5000 + 14000 * push), railTarget = Reading(5100 + 14300 * push), trimShort = 2.5 * sin(t), trimLong = 1.5 + push,
                        rpm = 1250 + 2000 * push, speed = 45 + 30 * sin(t / 60), spark = 26 - 18 * push, intake = 24 + 9 * push, load = 25 + 60 * push,
                        gear = Reading((2 + (t / 90).toInt() % 3).toDouble()), gearAsked = 2 + ((t + 4) / 90).toInt() % 3,
                    ),
                    t,
                )
            }
            RuntimeEnvironment.setQualifiers(size)
            val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
            screen.get().setContent {
                EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { ReadingsScreen(Runner.Live(running = true, car = car, history = history)) } }
            }
            waitFor(1) { false }
            picture(screen.get().window.decorView, "readings-${car.id}")
            screen.pause().stop().destroy()
        }
    }

    /** SIMULATED counts: one cylinder far ahead, the next to watch, all quiet, and nothing counted yet. */
    @Test fun theEngineCutOpen() {
        fun check(vararg trips: List<Int>, hard: List<Int>? = null) = cylindersOf(trips.mapIndexed { i, one -> TripSummary("Edge_USB_%02d".format(i), null, 20.0, null, emptyMap(), null, null, TurboNotes(false, one, null, hard, hard?.map { it * 2 / 3 })) })
        val few = listOf(1, 1, 1, 0)
        for ((name, car, found) in listOf(
            Triple("look", Cars.EDGE, check(few, listOf(0, 1, 9, 0), few, listOf(0, 1, 7, 0), few, listOf(0, 0, 20, 2), hard = listOf(0, 0, 6, 0))),
            Triple("watch", Cars.ECO15T3, check(listOf(1, 0, 1), listOf(0, 14, 1))),
            Triple("calm", Cars.EDGE, check(*Array(8) { few })), Triple("none", Cars.EDGE, null),
            Triple("six", Cars.ALL.first { it.ecoBoost && it.cylinders == 6 }, check(*Array(6) { listOf(0, 1, 0, 1, 4, 0) })),
        )) page("engine-$name", "w360dp-h760dp-xhdpi") { Page { EngineCard(car, found, if (name == "look" || name == "six") .28f else null) } }
        // SIMULATED chances. They belong to cylinder 2, so they may not show up on a car whose cylinder 3 stands out.
        val chances = demoFeedback().health!!
        page("engine-chances", "w360dp-h1000dp-xhdpi") { Page { EngineCard(Cars.EDGE, check(few, listOf(0, 9, 1, 0), few, listOf(0, 7, 1, 0), few, listOf(0, 20, 0, 2)), null, null, chances) } }
        assertTrue(said.keys.any { it.startsWith("Next with the same fault") })
        page("engine-other", "w360dp-h760dp-xhdpi") { Page { EngineCard(Cars.EDGE, check(few, listOf(0, 1, 9, 0), few, listOf(0, 1, 7, 0), few, listOf(0, 0, 20, 2)), null, null, chances) } }
        assertTrue(said.keys.none { it.startsWith("Next with the same fault") })
        page("settings-advanced", "w360dp-h700dp-xhdpi") { Page { Advanced(start = true) { DimCard(AppSettings(LocalContext.current)); DashcamSoon() } } }
        assertTrue(said.keys.any { it.startsWith("Dim at night") })
    }

    /** SIMULATED trips: every reading in one line, then one of them with its details. */
    @Test fun ecoBoostInShort() {
        val lines = ecoBoostCheck(Cars.EDGE, demoTrips(Cars.EDGE, 0))
        val odds = demoFeedback().health!!.odds
        page("eco-closed", "w360dp-h820dp-xhdpi") { Page { EcoBoostCard(lines, odds) } }
        assertTrue("$said", said.keys.none { "What sets off" in it } && lines.all { it.name in said && it.short in said })
        assertTrue("cut off: $said", lines.none { said[it.name] == true || said[it.short] == true })
        assertEquals("Plug\u00A048\u00A0%, Coil\u00A041\u00A0%", likelyOf(listOf(Odds("Plug", 48), Odds("Coil", 41), Odds("Injector", 11))))
        assertEquals("Pump\u00A060\u00A0%", likelyOf(listOf(Odds("Sensor", 40), Odds("Pump", 60))))
        for (topic in listOf(EcoTopic.MISFIRES, EcoTopic.TRANSMISSION)) {
            page("eco-${topic.name.lowercase()}", "w360dp-h1500dp-xhdpi") { Page { EcoBoostCard(lines, odds, topic) } }
            assertTrue("$said", "What sets off the warning" in said && "Look first" in said)
        }
    }

    @Test fun settingsScreen() {
        RuntimeEnvironment.setQualifiers("w360dp-h2600dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { SettingsScreen(Runner.Live(), AdapterStatus.NONE, screen.get()) } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "settings")
        screen.pause().stop().destroy()
    }

    /** SIMULATED: a version that does not exist. */
    @Test fun aNewVersionIsOffered() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val newer = Newer("0.99.0", "https://github.com/edge-obd/app/releases/download/v0.99.0/a.apk", 9_400_000, null)
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { Page {
                Card { UpdateText(newer, "0.11.0", null, null) }
                Card { UpdateText(newer, "0.11.0", .4f, null) }
                Card { UpdateText(newer, "0.11.0", null, "The file did not arrive whole") }
                UpdateCard(remember { AppSettings(screen.get()) })
            } } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "update")
        screen.pause().stop().destroy()
    }

    /** SIMULATED: what can be shared of a trip with video. */
    @Test fun shareChoices() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent {
            val films = listOf(Film(File("a.mp4"), "t", 60.0, 120.0, Kept.NO), Film(File("b.mp4"), "t", 120.0, 180.0, Kept.JOLT))
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { Page { Card { ShareChoices(madeUp(480.0), films) } } } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "share")
        screen.pause().stop().destroy()
    }

    /** SIMULATED: everything about one trip on one page. */
    @Test fun tripReport() {
        val csv = simulatedTrip(File(System.getProperty("java.io.tmpdir"), "trip-picture"), Cars.EDGE)
        val report = reportOf(csv)
        val graphs = Graphs.ofTrip(Guides.EDGE)
        val samples = samplesOf(csv, Cars.EDGE, graphs)
        csv.parentFile!!.deleteRecursively()
        RuntimeEnvironment.setQualifiers("w360dp-h3600dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent {
            val moments = listOf(Moment(12.0, "Engine started", "coolant 12 °C", Signs.ENGINE), Moment(95.0, "Strong acceleration", "6 s, boost up to 14.2 PSI, 4200 rpm", Signs.GAUGE), Moment(140.0, "Hard stop", "16 km/h slower each second", Signs.CAR, 2))
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { CompositionLocalProvider(LocalInspectionMode provides true) { ReportView(report, graphs, samples, moments, emptyList(), remember { Look(95.0) }) } } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "report")
        screen.pause().stop().destroy()
    }

    private fun roots(v: View): List<RootForTest> = listOfNotNull(v as? RootForTest) + if (v is ViewGroup) (0 until v.childCount).flatMap { roots(v.getChildAt(it)) } else emptyList()

    /** Every text on the last [page], and whether it is cut off. */
    private var said = emptyMap<String, Boolean>()

    private fun textsOf(view: View) = roots(view).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.mapNotNull { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } ?: return@mapNotNull null
        val laid = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
        text to laid.any { l -> // hasVisualOverflow is also true for a text that is only narrower than its room.
            l.multiParagraph.didExceedMaxLines || l.multiParagraph.height > l.size.height + 2 || (0 until l.lineCount).any { l.isLineEllipsized(it) || l.getLineRight(it) - l.getLineLeft(it) > l.size.width + 2 }
        }
    }.toMap()

    /** How large the letters of a text are, in sp. */
    private fun sizeOf(view: View, text: String): Float? = roots(view).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.firstNotNullOfOrNull { node ->
        if (node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } != text) return@firstNotNullOfOrNull null
        val laid = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
        laid.firstOrNull()?.layoutInput?.style?.fontSize?.value
    }

    /** The car card on a narrow phone. SIMULATED: no car was asked. */
    @Test fun theCarCard() {
        val settings = AppSettings(RuntimeEnvironment.getApplication())
        fun card(name: String, live: Runner.Live = Runner.Live()): Set<String> {
            page(name, "w360dp-h330dp-xhdpi") { Page { CarChoice(settings, live, LocalContext.current as MainActivity) } }
            assertEquals("$name: cut off", emptyList<String>(), said.filterValues { it }.keys.toList())
            return said.keys
        }
        fun warned(texts: Set<String>) = texts.count { "not been extensively tested" in it }

        val fresh = card("car-fresh")
        assertTrue("$fresh", fresh.any { it.startsWith("Asked when") } && warned(fresh) == 1)

        settings.learn(LiveState(Phase.RECORDING, car = Cars.EDGE, foundName = "2017 Ford Edge 2.0L EcoBoost"))
        for (ratio in listOf(4.584, 2.964, 1.912)) settings.learn(LiveState(Phase.RECORDING, car = Cars.EDGE, foundName = "2017 Ford Edge 2.0L EcoBoost", latest = mapOf("221E19" to ratio)))
        val found = card("car-found")
        assertTrue("$found", "Found: 2017 Ford® Edge 2.0L EcoBoost" in found && "Engine: 2.0L EcoBoost, turbo inline 4, second generation" in found && "Transmission: 6F35, 6-speed automatic. Its gears fit" in found)
        assertEquals("the car we drive needs no warning", 0, warned(found))

        settings.learn(LiveState(Phase.RECORDING, car = Cars.ANY, typeUnknown = true))
        val unknown = card("car-unknown")
        assertTrue("$unknown", "Your car did not say what it is. Pick it here." in unknown && "Any other car" in unknown)
        assertEquals(1, warned(unknown))
        assertFalse("nothing to stop", "Stop recording" in unknown)
        assertTrue("the list needs a stop first", "Stop recording" in card("car-unknown-running", Runner.Live(running = true, car = Cars.ANY)))

        settings.pick(Cars.EDGE20)
        val picked = card("car-picked")
        assertTrue("$picked", "Ford® Edge 2.0L, 2015 to 2018" in picked && picked.none { it.startsWith("Found") || it.startsWith("Your car") })
        assertEquals(1, warned(picked))
    }

    /** Made-up values: three large dials as on the Edge, with six dashes for the cylinders and a fuel trim for each bank. */
    @Test fun aV6AndAThreeCylinderEcoBoost() {
        val drive = DriveView(
            coolant = Reading(92.0), intake = 41.0, warmth = .8, load = 42.0, past = madeUp(38), boost = 82.0, spark = 9.0, trimShort = 1.0, trimLong = 2.0, trimBank2 = 14.0, trimLevel = Level.WATCH, trimLongRange = -1.0..4.0,
            rail = Reading(17900.0), volts = 14.2, engineRunning = true, rpm = 3100.0, misfires = Reading(17.0, unproven = true), misfiresBy = listOf(1, 0, 2, 0, 13, 1), misfireLevels = List(6) { if (it == 4) Level.WATCH else Level.NONE }, coolantUsual = 82.0..102.0,
        )
        fun live(car: com.edge.core.CarProfile, drive: DriveView) = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING, seconds = 754.0), car = car, drive = drive)
        for ((name, size) in listOf("" to "w360dp-h800dp-xhdpi", "-small" to "w360dp-h640dp-xhdpi", "-side" to "w800dp-h360dp-land-xhdpi")) {
            val six = page("drive-v6$name", size) { DriveScreen(live(Cars.ECO27, drive), false, AdapterStatus.NONE, LocalContext.current as MainActivity) }
            for (text in listOf("Misfires", "Trim bank 2 WATCH", "Trim bank 2", "WATCH", "Battery", ".2 V", "Load")) assertTrue("$text is cut off, $size", said[text] != true)
            if (name.isEmpty()) assertEquals("it is there", setOf("Misfires", "Trim bank 2", "WATCH"), said.keys.intersect(setOf("Misfires", "Trim bank 2", "WATCH")))
            val three = page("drive-i3$name", size) { DriveScreen(live(Cars.ECO10, drive.copy(misfiresBy = listOf(1, 0, 2), misfireLevels = emptyList(), trimBank2 = null, trimLevel = Level.NONE)), false, AdapterStatus.NONE, LocalContext.current as MainActivity) }
            assertFalse(size, six.sameAs(three))
        }
    }

    private fun page(name: String, size: String, content: @androidx.compose.runtime.Composable () -> Unit): Bitmap {
        RuntimeEnvironment.setQualifiers(size)
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { CompositionLocalProvider(LocalInspectionMode provides true) { content() } } } }
        waitFor(1) { false }
        val drawn = picture(screen.get().window.decorView, name)
        said = textsOf(screen.get().window.decorView)
        screen.pause().stop().destroy()
        return drawn
    }

    /** The slides of the tour, each at the end of its movement: all of them upright, and the first of each gauge sideways. */
    @Test fun tourOfTheGauges() {
        for ((name, size) in listOf("" to "w360dp-h740dp-xhdpi", "-side" to "w800dp-h360dp-land-xhdpi")) {
            var before: Bitmap? = null
            for ((i, leaf) in LEAVES.withIndex()) if (name.isEmpty() || leaf.at == 0) {
                val drawn = page("tour$name-${leaf.stop + 1}-${leaf.at + 1}", size) { TourScreen(Cars.EDGE, i, 1f, plays = false) {} }
                assertTrue("$size ${leaf.gauge.name}: words are there", leaf.slide.head in said)
                assertFalse("$size ${leaf.slide.head}", before?.sameAs(drawn) == true)
                before = drawn
            }
        }
        page("tour-small", "w360dp-h560dp-xhdpi") { TourScreen(Cars.RAV4, LEAVES.indexOfFirst { it.gauge.name == "Misfires" }, 1f, plays = false) {} }
        page("tour-banner", "w360dp-h60dp-xhdpi") { SimulatedBanner(false, "Transmission slips", {}, {}) }
    }

    /** What a tap on each gauge opens, for the Edge both ways round and for the other kinds of cars. All parts have a number and words. */
    @Test fun everyGaugeExplainsItself() {
        val cars = listOf(Cars.EDGE, Cars.ECO27, Cars.RAV4, Cars.SAAB)
        for (car in cars) for ((name, size) in listOf("" to "w360dp-h780dp-xhdpi", "-side" to "w800dp-h336dp-land-xhdpi")) if (car === Cars.EDGE || name.isEmpty()) {
            val guide = Guides.of(car)
            for (ask in guide.dials.map { Ask(it) } + List(3) { Ask(small = it) }) {
                val all = explain(ask, guide)
                page("explain$name-${car.id}-${ask.dial?.name?.lowercase() ?: ask.small}", size) { ExplainScreen(ask, guide) {} }
                assertTrue("${car.name} ${all.title}", all.title in said && all.marks.isNotEmpty() && all.spans.isNotEmpty() && all.more.isNotEmpty())
                for (mark in all.marks) assertTrue("${car.name} ${mark.name}", mark.name in said)
            }
        }
    }

    /** What comes back from the analysis, on its three pages. */
    @Test fun analysisOnThreePages() {
        val said = feedbackOf(FeedbackTest.ANSWER)
        fun live(short: Double) = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING, seconds = 60.0, latest = mapOf("0106" to short, "0107" to 1.5, "010C" to 1900.0, "010D" to 88.0, "0103" to 2.0)))
        val drawn = page("analysis", "w360dp-h1500dp-xhdpi") {
            Page {
                AnalysisNow(said, live(1.2)); AnalysisNow(demoFeedback(), live(9.0)); AnalysisNow(said, Runner.Live())
                AnalysisOfNewest(said, { "Jan 15, 2027" }) {}
                AnalysisOfTrip(said.trips[0], on = true, sent = true) {}; AnalysisOfTrip(demoFeedback().trips[0], on = true, sent = true) {}
                AnalysisOfTrip(null, on = true, sent = true) {}; AnalysisOfTrip(null, on = true, sent = false) {}; AnalysisOfTrip(null, on = false, sent = false) {}
                AnalysisOverTrips(said); AnalysisOverTrips(demoFeedback())
            }
        }
        assertTrue(drawn.width == 720)
    }

    /** The first try on the phone was filmed well and could not be looked at. */
    @Test fun aTryOfTheCameraCanBePlayed() {
        val film = Film(File("try@1079-11505.mp4"), "try", 1.079, 11.505, Kept.NO)
        val none = page("try-none", "w360dp-h300dp-xhdpi") { FilmView(emptyList(), remember { Look() }) }
        assertFalse("no sign to play it", none.sameAs(page("try", "w360dp-h300dp-xhdpi") { FilmView(listOf(film), remember { Look() }) }))
    }

    /** The pages that open over the others. Drawn with the cloud closed, as it ships, and open. */
    @Test fun cloudAndHelp() {
        page("ai-soon", "w360dp-h760dp-xhdpi") { AiScreen(open = false) {} }
        page("ai-signup", "w360dp-h760dp-xhdpi") { AiScreen(open = true) {} }
        page("cloud-off", "w360dp-h500dp-xhdpi") { Page { Card { CloudSettings(false, false, {}) {} } } }
        page("cloud-on", "w360dp-h700dp-xhdpi") { Page { Card { CloudSettings(true, true, {}) {} } } }
        for (share in listOf(true, false)) page("first-$share", "w320dp-h620dp-xhdpi") { UseText(true, share, false) {} }
        page("data", "w320dp-h700dp-xhdpi") { DataText(ask = false, open = false) {} }
        for (one in GUIDE) page("guide-${one.title}", "w360dp-h1000dp-xhdpi") { Page { Card { PagePicture(one) } } }
    }

    /** The start of the app, at three moments, and the disk that turns while a trip is read. */
    @Test fun theLogo() {
        val seen = listOf(.05f, .55f, 1f).map { at -> page("load-${(at * 100).toInt()}", "w360dp-h800dp-xhdpi") { Logo { at } } }
        assertFalse(seen[0].sameAs(seen[1]) || seen[1].sameAs(seen[2]))
        page("load-side", "w800dp-h360dp-land-xhdpi") { Logo { .55f } }
        val drive = (0..600).map { History.Sample(it.toDouble(), listOf(40 + 35 * sin(it / 40.0))) }
        page("window", "w360dp-h320dp-xhdpi") { Page { for (part in listOf(Stretch(0.0, 600.0), Stretch(200.0, 150.0), Stretch(590.0, 10.0))) TripWindow(part, 600.0, drive, 0, emptyList(), emptyList(), part.start + 5, {}, {}) } }
        page("disk", "w60dp-h60dp-xhdpi") { Disk("x") }
        for (stage in listOf(Stage.CHECKS, Stage.MOMENTS)) page("steps-$stage", "w360dp-h640dp-xhdpi") { Page { StepsCard(Guides.EDGE, stage) } }
    }

    /** The question must not lie over the logo, and the logo must go by itself. */
    @Test fun theLogoGoesAndThenTheQuestionComes() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-xhdpi")
        // Pictures at the pace of a phone. Otherwise the whole animation is over at once.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertEquals("a question over the logo", null, org.robolectric.shadows.ShadowDialog.getLatestDialog())
        assertTrue("no question after the logo", waitFor(10) { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true })
        assertFalse("nothing is on before the button", AppSettings(screen.get()).uploadOn)
        screen.pause().stop().destroy()
    }

    /** One test for all sizes: the screen is closed and opened again in one process, as when the phone is turned. */
    @Test fun everySizeShowsTheRunningDemo() {
        for ((name, size) in listOf("upright" to "w411dp-h891dp-xxhdpi", "sideways" to "w891dp-h411dp-land-xxhdpi", "small" to "w360dp-h640dp-xhdpi")) {
            RuntimeEnvironment.setQualifiers(size)
            val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
            val view = screen.get().window.decorView
            waitFor(3) { false } // The logo goes first.
            val idle = picture(view, "$name-idle")
            screen.get().startDemo()
            assertTrue(name, waitFor(30) { Runner.live.value.state.phase == Phase.RECORDING && Runner.live.value.state.rows > 25 })
            waitFor(1) { false }
            assertFalse("$name did not follow the engine", idle.sameAs(picture(view, "$name-demo")))
            screen.pause().stop().destroy()
            assertTrue("$name: leaving the screen ends the demo", waitFor(10) { !Runner.live.value.running })
        }
    }

    private fun madeUp(seconds: Double) = Trip(File("Edge_USB_20270115_080000_demo.csv"), null, 1_800_000_000_000, seconds, (seconds * 2).toInt(), "key off", false)

    /** Made-up recordings: a short one and one of many hours. */
    @Test fun recordings() {
        RuntimeEnvironment.setQualifiers("w360dp-h460dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { Page { for ((i, seconds) in listOf(754.0, 40_354.0, 1_260.0).withIndex()) TripCard(madeUp(seconds).copy(startMillis = 1_795_885_620_000), i == 1, Sent.entries[i], {}, {}, {}, {}) } } }
        }
        waitFor(1) { false }
        picture(screen.get().window.decorView, "recordings")
        val words = textsOf(screen.get().window.decorView)
        for (one in Sent.entries) assertEquals("${one.word} stands there in full", false, words[one.word])
        assertTrue("cut off: ${words.filterValues { it }.keys}", words.none { it.value })
        screen.pause().stop().destroy()
    }

    @Test fun aTripTellsWhetherItWasUploaded() {
        fun trip(state: InCloud?, uploaded: Boolean = false) = madeUp(60.0).copy(uploaded = uploaded, cloud = state?.let { CloudMark("one", it) })
        assertEquals(Sent.THERE, sentOf(trip(InCloud.SENT), there = true, sending = true))
        assertEquals("deleted there", Sent.NOT, sentOf(trip(InCloud.SENT), there = false, sending = true))
        assertEquals("the owner's own place", Sent.THERE, sentOf(trip(null, uploaded = true), there = false, sending = false))
        assertEquals(Sent.WAITING, sentOf(trip(null), there = false, sending = true))
        assertEquals("on its way when the net broke", Sent.WAITING, sentOf(trip(InCloud.WAITING), there = false, sending = true))
        assertEquals("sending is off", Sent.NOT, sentOf(trip(null), there = false, sending = false))
        assertEquals(Sent.NOT, sentOf(trip(InCloud.OUT), there = false, sending = true))
    }

    /** In the demo both pages have something to show, and the owner's own service list stays as it is. */
    @Test fun demoFillsHealthAndCodes() {
        RuntimeEnvironment.setQualifiers("w360dp-h2700dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val own = serviceFile(screen.get(), Cars.EDGE).apply { writeText("{\"services\":[]}") }
        screen.get().startDemo()
        assertTrue(waitFor(30) { Runner.live.value.state.phase == Phase.RECORDING && Runner.live.value.state.rows > 5 })
        for ((name, page) in listOf<Pair<String, @androidx.compose.runtime.Composable () -> Unit>>(
            "demo-health" to { HealthScreen(Runner.live.value) },
            "demo-codes" to { CodesScreen(Runner.live.collectAsState().value, screen.get()) },
        )) {
            screen.get().setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { page() } } }
            // Nobody presses the button.
            if (name == "demo-codes") assertTrue(waitFor(20) { Runner.live.value.state.codes.run { !busy && codes?.stored == listOf("P0456") } })
            waitFor(1) { false }
            picture(screen.get().window.decorView, name)
        }
        assertEquals("{\"services\":[]}", own.readText())
        own.delete()
        screen.pause().stop().destroy()
        assertTrue(waitFor(10) { !Runner.live.value.running })
    }
}
