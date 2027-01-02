package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The gauges follow the car's own dash. What the car sends is MEASURED, the adapter and the drives here are SIMULATED. */
class DashTest {
    @get:Rule val temp = TemporaryFolder()

    private class Drive(val car: WireCar, val bench: Bench, val began: Double) {
        val tries: List<Double> get() = car.listened.map { it - began }
        fun gap() = bench.rows(bench.files(".csv").last()).map { it.getValue("Time (s)").toDouble() }.zipWithNext { a, b -> b - a }.max()
        val kept: Map<*, *>? get() = bench.info(bench.files(".csv").last())["dash"] as? Map<*, *>
    }

    /** One trip on the road at a steady pace. The times are seconds since the start of the app. */
    private fun drive(
        seconds: Double = 200.0, seed: Long = 1, radio: Boolean = false, rpm: (Double) -> Double = { 1800.0 }, map: (Double) -> Double = { 60.0 }, wanted: (Double) -> Boolean = { true }, set: (Drive) -> Unit,
    ): Drive {
        val pace = FakePace()
        val began = pace.now()
        fun at() = pace.now() - began
        val car = WireCar(pace, { key, _ -> when (key) { "010C" -> rpm(at()); "010B" -> map(at()); "0104" -> map(at()) / 2; "0105" -> 80.0; "010D" -> 50.0; else -> null } }, seed, radio = radio)
        val drive = Drive(car, Bench(temp.newFolder(), car.opener, pace, EngineSettings(minFreeBytes = 0, light = true, dash = { wanted(at()) })), began)
        set(drive)
        drive.bench.run(seconds)
        assertTrue("only reading", car.heard.all { it.setUp && it.bytes.firstOrNull() in setOf(1, 6, 0x22) })
        assertEquals("nothing is asked while the adapter hides the answers", 0, car.unheard)
        return drive
    }

    @Test fun `the messages the car sent when the owner turned the wheel`() {
        val told = listOf("3B3 44 88 54 05 10 00 00 02" to 5, "3B3448854011000000 2".replace(" ", "") to 1, "3B3 44 88 54 0C 10 00 00 02" to 12, "3B3 40 88 54 11 10 00 00 02" to 17)
        for ((line, level) in told) assertEquals(line, level, dashLevel(line))
        for (line in listOf("", "ATMA", "3B3 44 88 54 05 10 00 00", "3B4 44 88 54 05 10 00 00 02", "3B3 44 88 54 00 10 00 00 02", "3B3 44 88 54 FF 10 00 00 02", "3B3 44 88 54 05 10 00 00 02 <RX ERROR", "BUFFER FULL", "7E8 04 41 0C 0E 10"))
            assertNull(line, dashLevel(line))
    }

    @Test fun `it follows the dash, and the dials hardly wait`() {
        for (radio in listOf(false, true)) for (seed in 1L..8L) {
            val drive = drive(seed = seed, radio = radio) { it.car.dash = { at -> if (at - it.began < 60) 12 else if (at - it.began < 130) 3 else 17 } }
            fun seen(level: Int) = drive.bench.states.indexOfFirst { it.dash == level }
            assertTrue("$seed", seen(12) in 0 until seen(3) && seen(3) < seen(17))
            assertEquals(17, drive.bench.states.last { it.phase == Phase.RECORDING }.dash)
            assertNull("not after the trip", drive.bench.live.dash)
            println("SIMULATED, over the air $radio, seed $seed: listened ${drive.tries.size} times in 200 s, longest ${drive.kept!!["longest"]} s, longest wait between rows ${"%.1f".format(drive.gap())} s")
            assertTrue("${drive.gap()}", drive.gap() < if (radio) 5.5 else 3.5)
            assertTrue("${drive.kept}", drive.kept!!["heard"].toString().toInt() in 5..12) // A lone Enter makes an adapter listen once more, so [Drive.tries] can be more.
        }
    }

    @Test fun `nobody listens when the gauges are not in view, and at once when they are again`() {
        assertEquals(emptyList<Double>(), drive(wanted = { false }) { it.car.dash = { 5 } }.tries)
        val later = drive(wanted = { it > 90 }) { it.car.dash = { 5 } }
        assertTrue("${later.tries}", later.tries.first() in 90.0..93.0)
    }

    @Test fun `a car that does not tell is listened to three times`() {
        val drive = drive(seconds = 400.0) { }
        assertEquals(3, drive.tries.size)
        assertTrue(drive.bench.states.all { it.dash == null })
        assertTrue("it drives on", drive.bench.rows(drive.bench.files(".csv").last()).last().getValue("Time (s)").toDouble() > 350)
    }

    @Test fun `not in a hard pull, and not with the engine off`() {
        val pull = drive(map = { if (it in 20.0..150.0) 170.0 else 60.0 }) { it.car.dash = { 5 } }
        assertTrue("${pull.tries}", pull.tries.isNotEmpty() && pull.tries.none { it in 22.0..150.0 })
        assertEquals(emptyList<Double>(), drive(rpm = { 0.0 }) { it.car.dash = { 5 } }.tries)
    }

    /** The app was ended while it listened. The adapter has its power from the car and keeps its settings. */
    @Test fun `an adapter that was left listening answers again on the next trip`() {
        for (seed in 1L..8L) for (radio in listOf(false, true)) {
            val drive = drive(seconds = 60.0, seed = seed, radio = radio, wanted = { false }) { one ->
                val link = one.car.opener.open(115200)!!
                for (command in listOf("ATE0", "ATH1", "ATTP6") + EAR + LISTEN) { link.write("$command\r".toByteArray()); one.bench.pace.moveTo(one.bench.pace.now() + .2) }
                assertTrue(one.car.deaf)
            }
            assertFalse(drive.car.deaf)
            assertTrue("$seed", drive.bench.rows(drive.bench.files(".csv").last()).size > 30)
        }
    }

    /** SIMULATED power dips at every moment of the listening. What is left of a command then may reach the car. */
    @Test fun `a restart of the adapter in the middle of it does no harm`() {
        var writes = 0
        for (seed in 1L..4L) for (step in 0..60) {
            val pace = FakePace()
            val began = pace.now()
            val car = WireCar(pace, { key, _ -> when (key) { "010C" -> 1800.0; "010B" -> 60.0; "010D" -> 50.0; else -> null } }, seed)
            car.dash = { 5 }
            val bench = Bench(temp.newFolder(), car.opener, pace, EngineSettings(minFreeBytes = 0, light = true, dash = { pace.now() - began > 20 }))
            // From the first listening on the next one comes 5 s later. Around that the power dips.
            pace.poll(20.0) { car.listened.isNotEmpty().also { if (it) pace.after(maxOf(0.0, car.listened.last() + 4.5 + step * .05 - pace.now())) { car.reset(.05) } } }
            bench.run(60.0)
            for (one in car.heard) {
                val fine = one.bytes.firstOrNull() in setOf(1, 6, 0x22)
                val left = one.bytes.size <= 2 && one.bytes[0] in setOf(0x3B, 0xA3, 0xB3, 0xCA, 0xAF, 0xF0) // The end of ATCRA3B3 or ATCAF0.
                assertTrue("${one.bytes}", fine || left)
                if (one.bytes[0] == 0x3B) writes++.also { assertEquals("a write of nothing", 1, one.bytes.size) }
            }
            assertEquals(0, car.unheard)
            assertTrue("seed $seed step $step: it goes on", bench.rows(bench.files(".csv").last()).last().getValue("Time (s)").toDouble() > 45)
            assertEquals(5, bench.states.last { it.phase == Phase.RECORDING }.dash)
        }
        println("SIMULATED: 244 power dips around the listening, $writes left a request without a content")
    }

    @Test fun `only the Edge is listened to, and lost characters leave nothing of worth`() {
        for (car in Cars.ALL) assertEquals(car.name, car === Cars.EDGE || car === Cars.EDGE20, EAR.all { it in car.allowed })
        for (car in Cars.ALL) assertFalse(car.name, LISTEN in car.allowed)
        val hex = Regex("[0-9A-F]{2,}")
        val left = (EAR + LISTEN + DEFAULTS).flatMap { command -> (1 until command.length).map { command.drop(it) } }.filter(hex::matches)
        assertEquals("3B without a content is refused by every computer, the others are no services", setOf("CAF0", "AF0", "F0", "A3B3", "3B3", "B3"), left.toSet())
    }

    @Test fun `how bright the gauges are then`() {
        for ((dash, word) in listOf(null to null, 1 to true, 12 to true, 13 to false, 17 to false)) assertEquals("$dash", word, NightLight.word(dash))
        assertEquals("the owner's choice at the top of the wheel", .25f, NightLight.turned(.25f, 12), 1e-6f)
        assertEquals("the darkest", NightLight.LEAST, NightLight.turned(.25f, 1), 1e-6f)
        assertEquals("nothing heard", .25f, NightLight.turned(.25f, null), 1e-6f)
        assertEquals("already the darkest", NightLight.LEAST, NightLight.turned(NightLight.LEAST, 6), 1e-6f)
        val all = (1..12).map { NightLight.turned(.25f, it) }
        assertEquals("step by step", all.sorted().distinct(), all)
    }
}
