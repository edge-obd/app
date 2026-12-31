package com.edge.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The charge of the battery: asked for until it is told, and remembered for the next trip. SIMULATED adapter and car. */
class BatteryTest {
    @get:Rule val temp = TemporaryFolder()

    private class Drive(val car: WireCar, val bench: Bench, private val began: Double) {
        /** Seconds after the start of the app at which the body computer was asked something. */
        val asked: List<Double> get() = car.heard.filter { it.header == "726" }.map { it.at - began }
        /** When each try began. */
        val tries: List<Double> get() = asked.let { all -> all.filterIndexed { i, at -> i == 0 || at - all[i - 1] > 20 } }
        val gaps: List<Double> get() = tries.zipWithNext { a, b -> b - a }
        /** What the trip itself says. */
        val kept: Map<*, *>? get() = bench.info(bench.files(".csv").last())["battery"] as? Map<*, *>
        /** Seconds after the start of the app at which the trip began. */
        val start: Double get() = (bench.info(bench.files(".csv").last())["start_utc"] as Number).toDouble() - 1_766_500_000.0 - began
        val first: LiveState get() = bench.states.first { it.phase == Phase.RECORDING }

        /** Runs [action] some seconds after this many tries. */
        fun afterTries(count: Int, action: () -> Unit) = bench.pace.poll(1.0) {
            val now = tries.size >= count && bench.pace.now() - began - asked.last() > 5
            if (now) action()
            now
        }
    }

    private var clock = 100.0

    /** One trip with an app that was just started. [speed] by the seconds since then. */
    private fun drive(folder: File = temp.newFolder(), seconds: Double = 300.0, speed: (Double) -> Double? = { 0.0 }, radio: Boolean = false, set: (Drive) -> Unit): Drive {
        val pace = FakePace(clock)
        val began = clock
        clock += seconds + 60
        val car = WireCar(pace, { key, _ -> if (key == "010C") 800.0 else if (key == "0105") 80.0 else if (key == "010D") speed(pace.now() - began) else null }, 1, radio = radio)
        car.volts = { 14.1 }
        car.needsPair = false
        val drive = Drive(car, Bench(folder, car.opener, pace, EngineSettings(minFreeBytes = 0, light = true)), began)
        set(drive)
        drive.bench.run(seconds)
        assertTrue("only reading", car.heard.all { it.bytes.firstOrNull() in setOf(1, 6, 0x22) })
        return drive
    }

    /** The slowest case: nobody answers, on either way. The screen calls its values old after 8 s. */
    @Test fun `the first try comes soon after the start and the dials hardly wait`() {
        for (radio in listOf(false, true)) for (pair in listOf(false, true)) {
            val drive = drive(seconds = 120.0, radio = radio) { it.car.needsPair = pair }
            val gap = drive.bench.rows(drive.bench.files(".csv").last()).map { it.getValue("Time (s)").toDouble() }.zipWithNext { a, b -> b - a }.max()
            println("SIMULATED, over the air $radio, second way $pair: first try ${"%.1f".format(drive.tries.first() - drive.start)} s into the trip, longest wait between rows ${"%.1f".format(gap)} s")
            assertTrue("${drive.tries.first() - drive.start}", drive.tries.first() - drive.start in 5.0..9.0)
            assertTrue("$gap", gap < 6)
        }
    }

    @Test fun `a trip that stands only for its first seconds has its charge`() {
        var one: Drive? = null
        val drive = drive(seconds = 200.0, speed = { if ((one?.bench?.live?.seconds ?: 0.0) < 10) 0.0 else 50.0 }) { one = it; it.car.battery = 700 to 79 }
        assertEquals("79", drive.kept!!["charge"].toString())
        assertEquals(1, drive.tries.size)
    }

    @Test fun `two tries fail and a later one brings the charge`() {
        val drive = drive(seconds = 500.0) { it.afterTries(2) { it.car.battery = 700 to 79 } }
        assertEquals("then it is not asked again", 3, drive.tries.size)
        assertTrue("${drive.gaps}", drive.gaps.all { it in 59.0..70.0 })
        assertEquals("700 79", drive.kept!!.let { "${it["days"]} ${it["charge"]}" })
        assertEquals(79, drive.bench.live.charge)
    }

    @Test fun `a car that never tells is asked less and less`() {
        val drive = drive(seconds = 1300.0) { }
        val wanted = listOf(60.0, 60.0, 120.0, 300.0, 300.0, 300.0)
        assertEquals("${drive.gaps}", wanted.size, drive.gaps.size)
        assertTrue("${drive.gaps}", drive.gaps.zip(wanted).all { (gap, least) -> gap in least - 1..least + 10 })
        assertNull(drive.kept)
        assertNull(drive.bench.live.charge)
    }

    @Test fun `the days alone are no charge`() {
        var early: LiveState? = null
        var days: Any? = null
        val drive = drive { one ->
            one.car.battery = 700 to 255 // No percentage.
            one.afterTries(1) {
                early = one.bench.live
                days = (readJson(one.bench.files(".json").single())["battery"] as Map<*, *>)["days"]
                one.car.battery = 700 to 79
            }
        }
        assertNull(early!!.charge)
        assertEquals("the days are kept all the same", "700", days.toString())
        assertEquals(2, drive.tries.size)
        assertEquals("79", drive.kept!!["charge"].toString())
        assertEquals(79, drive.bench.live.charge)
    }

    @Test fun `the charge of the last trip is shown until this one has its own`() {
        val folder = temp.newFolder()
        val from = clock
        assertNull("nothing to remember yet", drive(folder) { it.car.battery = 700 to 79 }.first.chargeBefore)
        val next = drive(folder) { it.afterTries(1) { it.car.battery = 701 to 74 } }
        assertNull("it is not taken for a new one", next.first.charge)
        assertEquals(79, next.first.chargeBefore!!.percent)
        assertTrue("with its time", next.first.chargeBefore!!.utcMillis - 1_766_500_000_000L in (from * 1000).toLong()..((from + 300) * 1000).toLong())
        assertEquals(74, next.bench.live.charge)
        assertNull("replaced", next.bench.live.chargeBefore)
        assertEquals("74", next.kept!!["charge"].toString())
    }

    @Test fun `what is only remembered does not get into the trip`() {
        val folder = temp.newFolder()
        drive(folder) { it.car.battery = 700 to 79 }
        val moving = drive(folder, speed = { 50.0 }) { it.car.battery = 701 to 74 }
        assertEquals("shown to the end", 79, moving.bench.states.last { it.phase == Phase.RECORDING }.chargeBefore?.percent)
        assertNull(moving.bench.live.charge)
        assertNull(moving.kept)
        val third = drive(folder, speed = { 50.0 }) { }
        assertEquals("still that of the first trip, and as old", moving.first.chargeBefore, third.first.chargeBefore)
    }

    @Test fun `an old charge and one of another car are forgotten`() {
        fun remembered(prefix: String, days: Int): ChargeBefore? {
            val folder = temp.newFolder()
            File(folder, "${prefix}_USB_20250101T000000Z_00000000.json").writeText("""{"start_utc": ${1_766_500_100L - days * 86_400L}, "battery": {"t": 21.5, "days": 700, "charge": 81, "lastT": 900, "last": 80}}""")
            clock = 100.0
            return drive(folder, 60.0, { 50.0 }) { }.first.chargeBefore
        }
        assertEquals("the later one of that trip", ChargeBefore(80, (1_766_500_100L - 6 * 86_400L + 900) * 1000), remembered("Edge", 6))
        assertNull("too old", remembered("Edge", 8))
        assertNull("another car", remembered("Edge20", 1))
    }

    @Test fun `the body computer is asked only while the car stands`() {
        val moving = drive(seconds = 400.0, speed = { 50.0 }) { it.car.battery = 700 to 79 }
        assertEquals(emptyList<Double>(), moving.asked)
        val stop = drive(seconds = 400.0, speed = { if (it in 300.0..310.0) 0.0 else 50.0 }) { it.car.battery = 700 to 79 }
        assertTrue("${stop.asked}", stop.asked.isNotEmpty() && stop.asked.all { it in 300.0..312.0 })
        assertEquals("79", stop.kept!!["charge"].toString())
        // The speed is no longer told. The last one was 0 and is still in the rows for a while.
        var one: Drive? = null
        val silent = drive(seconds = 100.0, speed = { if ((one?.bench?.live?.seconds ?: 0.0) < 3.5) 0.0 else null }) { one = it; it.car.battery = 700 to 79 }
        assertEquals(emptyList<Double>(), silent.asked)
    }

    /** The chip is only asked for its name at the start when there are Ford readings, and this car has none. */
    @Test fun `the second way to the battery is tried although the chip was not known`() {
        val drive = drive { it.car.battery = 700 to 79; it.car.needsPair = true }
        assertEquals("79", drive.kept!!["charge"].toString())
        assertEquals(1, drive.tries.size)
        assertEquals("back at the engine computer", "7E0", drive.car.heard.last().header)
    }
}
