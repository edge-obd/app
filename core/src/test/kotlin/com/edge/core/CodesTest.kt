package com.edge.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Reading trouble codes. The cars are SIMULATED. */
class CodesTest {
    @get:Rule val temp = TemporaryFolder()

    /** Example from SAE J2012: two bytes, the first two bits are the letter. */
    @Test fun `two bytes become a code`() {
        assertEquals(listOf("P0171", "C0123", "B1234", "U0100", "P2BAD"), codesIn(listOf(0x01, 0x71, 0x41, 0x23, 0x92, 0x34, 0, 0, 0xC1, 0x00, 0x2B, 0xAD)))
    }

    @Test fun `a CAN reply counts only when its number of codes fits`() {
        assertEquals(listOf("P0171"), Can.codes(listOf("7E8 04 43 01 01 71 00 00 00"), "03", 1))
        assertEquals(emptyList<String>(), Can.codes(listOf("7E8 02 43 00 00 00 00 00 00"), "03", 1))
        assertNull("one code missing", Can.codes(listOf("7E8 04 43 02 01 71 00 00 00"), "03", 1))
        assertNull("answer to another question", Can.codes(listOf("7E8 04 47 01 01 71 00 00 00"), "03", 1))
        assertNull(Can.codes(listOf("NO DATA"), "03", 1))
    }

    /** Found by a random drive: a byte came twice, and the last frame, cut to size, then looked like a filled one. */
    @Test fun `a doubled byte in a frame that is cut to size is noticed`() {
        val whole = listOf("7E8 10 0C 43 05 01 71 04 56", "7E8 21 02 99 03 01 03 02")
        val doubled = listOf(whole[0], "7E8 21 02 02 99 03 01 03 02")
        assertEquals(listOf("P0171", "P0456", "P0299", "P0301", "P0302"), Can.codes(whole, "03", -1))
        assertNull(Can.codes(doubled, "03", -1))
        assertEquals(0, payload(listOf("7E8 03 41 0B 0B 2D"), -1).size)
    }

    private val NONE = mapOf(3 to emptyList<Int>(), 7 to emptyList())
    private val FAULT = mapOf(3 to listOf(0x0171), 7 to listOf(0x0301))
    private fun bench(car: WireCar) = Bench(temp.root, car.opener, car.pace)
    private fun wire(volts: Double = 14.1) = WireCar(FakePace(), { key, _ -> if (key == "010C") 800.0 else if (key == "0105") 80.0 else null }, 1).also { car -> car.volts = { volts } }

    @Test fun `codes are read during a trip and kept with it`() {
        val car = wire()
        car.codes = mapOf(3 to listOf(0x0171, 0x0456, 0x0299, 0x0128), 7 to listOf(0x0301))
        val b = bench(car)
        car.pace.after(40.0) { b.engine.readCodes() }
        b.run(75.0)
        val codes = b.live.codes.codes!!
        assertEquals(TroubleCodes(true, 4, listOf("P0171", "P0456", "P0299", "P0128"), listOf("P0301"), null, checks = WireCar.CHECKS), codes)
        val kept = b.info()["codes"] as Map<*, *>
        assertEquals(codes.stored, kept["stored"])
        assertNull("this car has no list of permanent codes, which is not the same as none", kept["permanent"])
        assertFalse("nothing ever asks to clear", car.heard.any { it.bytes[0] == 4 })
        assertTrue("the trip went on", b.rows().last().getValue("Time (s)").toDouble() > 30)
    }

    @Test fun `an earlier reading on the same trip is kept too`() {
        val car = wire()
        car.codes = mapOf(3 to listOf(0x0171), 7 to listOf(0x0301))
        val b = bench(car)
        car.pace.after(30.0) { b.engine.readCodes() }
        car.pace.after(60.0) { car.codes = mapOf(3 to emptyList(), 7 to emptyList()); b.engine.readCodes() }
        b.run(100.0)
        val kept = b.info()["codes"] as Map<*, *>
        assertEquals(emptyList<String>(), kept["stored"])
        val before = (kept["before"] as List<*>).single() as Map<*, *>
        assertEquals(listOf("P0171") to listOf("P0301"), before["stored"] to before["pending"])
        assertTrue((before["t"] as Number).toDouble() < (kept["t"] as Number).toDouble())
    }

    @Test fun `codes are read by themselves only when one appears`() {
        fun wired(speed: (Double) -> Double): WireCar {
            val pace = FakePace()
            val began = pace.now()
            return WireCar(pace, { key, _ -> if (key == "010C") 800.0 else if (key == "0105") 80.0 else if (key == "010D") speed(pace.now() - began) else null }, 1).also { it.volts = { 14.1 }; it.codes = NONE }
        }
        fun drive(car: WireCar, folder: File = temp.newFolder(), news: Boolean = true, before: (Bench) -> Unit = {}): Bench {
            val b = Bench(folder, car.opener, car.pace, EngineSettings(minFreeBytes = 0, codesOnNews = news))
            before(b)
            b.run(600.0)
            assertFalse("nothing ever asks to clear", car.heard.any { it.bytes[0] == 4 })
            return b
        }
        fun WireCar.lists() = heard.count { it.bytes[0] == 3 }
        fun WireCar.lamps() = heard.count { it.bytes.toList() == listOf(1, 1) }
        fun Bench.at() = ((info()["codes"] as Map<*, *>?)?.get("t") as Number?)?.toDouble()

        val quiet = wired { 0.0 }
        drive(quiet)
        assertEquals("nothing new, so no list is asked for", 0, quiet.lists())
        assertTrue("one short question every two minutes: ${quiet.lamps()}", quiet.lamps() in 4..8)

        // It comes up on the road at 200 s. The car stops at 400 s.
        val road = wired { now -> if (now < 400) 50.0 else 0.0 }
        val news = drive(road) { road.pace.after(200.0) { road.codes = FAULT } }
        assertTrue("read at the stop: ${news.at()}", news.at()!! in 370.0..430.0)
        assertEquals(listOf("P0171"), news.live.codes.codes!!.stored)
        assertTrue(news.live.codes.short && !news.live.codes.busy)
        assertNull("the long part is not asked for", news.live.codes.codes!!.tests)
        val once = road.lists()
        assertTrue("$once", once in 1..3)
        assertTrue("the trip went on", news.rows().last().getValue("Time (s)").toDouble() > 550)

        val still = wired { 0.0 }.also { it.codes = FAULT }
        drive(still, news.folder)
        assertEquals("the next trip knows it already, also after a new start of the app", 0, still.lists())

        val more = wired { 0.0 }.also { it.codes = mapOf(3 to listOf(0x0171, 0x0456), 7 to emptyList()) }
        drive(more, news.folder)
        assertTrue("a second one is news", more.lists() > 0)

        val moving = wired { 50.0 }.also { it.codes = FAULT }
        val never = drive(moving)
        assertEquals("not while it moves", 0, moving.lists())
        val next = wired { 0.0 }.also { it.codes = FAULT }
        drive(next, never.folder)
        assertTrue("so the next trip still has to", next.lists() > 0)

        val off = wired { 0.0 }.also { it.codes = FAULT }
        drive(off, news = false)
        assertEquals("switched off", 0 to 0, off.lists() to off.lamps())
    }

    @Test fun `a car without codes says so itself`() {
        val b = bench(wire())
        b.pace.after(40.0) { b.engine.readCodes() }
        b.run(60.0)
        assertEquals(TroubleCodes(false, 0, emptyList(), emptyList(), emptyList(), checks = WireCar.CHECKS), b.live.codes.codes)
    }

    @Test fun `distance since clearing is read, kept with the trip and never made up`() {
        for (km in listOf(0, 1, 300, 65535, null)) {
            val car = wire()
            car.clearedKm = km
            val b = Bench(temp.newFolder("$km"), car.opener, car.pace)
            car.pace.after(40.0) { b.engine.readCodes() }
            b.run(60.0)
            assertEquals(km, b.live.codes.codes!!.clearedKm)
            assertEquals(km?.toLong(), ((b.info()["codes"] as Map<*, *>)["clearedKm"] as Number?)?.toLong())
            assertEquals("asked only when the car has it", km != null, car.heard.any { it.bytes == listOf(1, 0x31) })
        }
    }

    private val misfires = mapOf(0x21 to listOf(listOf(0x81, 0x20, 74, 0, 256)), 0xA2 to listOf(listOf(0x0B, 0x24, 0, 0, 0xFFFF), listOf(0x0C, 0x24, 14, 0, 0xFFFF)))

    @Test fun `freeze frame and test results are read and kept with the trip`() {
        val car = wire()
        car.codes = mapOf(3 to listOf(0x0302))
        car.frozen = 0x0302 to mapOf("010C" to 2100.0, "0105" to 91.0, "0107" to 4.7, "011F" to 640.0)
        car.results = misfires
        val b = bench(car)
        car.pace.after(40.0) { b.engine.readCodes() }
        b.run(75.0)
        val codes = b.live.codes.codes!!
        assertEquals(FreezeFrame("P0302", mapOf("010C" to 2100.0, "0105" to 91.0, "0107" to 4.6875, "011F" to 640.0)), codes.freeze!!.copy(values = codes.freeze!!.values.toSortedMap()))
        assertEquals(listOf(TestResult(0x21, 0x81, 0x20, 74, 0, 256), TestResult(0xA2, 0x0B, 0x24, 0, 0, 65535), TestResult(0xA2, 0x0C, 0x24, 14, 0, 65535)), codes.tests!!.results)
        val kept = b.info()["codes"] as Map<*, *>
        assertEquals("P0302", (kept["freeze"] as Map<*, *>)["code"])
        assertEquals("[162, 12, 36, 14, 0, 65535]", ((kept["tests"] as Map<*, *>)["results"] as List<*>).last().toString())
        assertFalse("nothing ever asks to clear", car.heard.any { it.bytes[0] == 4 })
        assertTrue("only tests the car has", car.heard.none { it.bytes == listOf(6, 0xA3) })
        assertTrue("the trip went on", b.rows().last().getValue("Time (s)").toDouble() > 30)
    }

    /** The owner on 2026-12-26: the app should be looking at which cylinder misfires. SIMULATED. */
    @Test fun `misfires of each cylinder are read during the drive`() {
        fun counts(second: Int) = (0xA2..0xA5).associateWith { listOf(listOf(0x0B, 0x24, 0, 0, 0xFFFF), listOf(0x0C, 0x24, if (it == 0xA3) second else 0, 0, 0xFFFF)) }
        val car = wire()
        car.results = counts(2)
        car.pace.after(60.0) { car.results = counts(19) }
        val b = bench(car)
        b.run(120.0)
        val second = b.rows().mapNotNull { it["MISSES_CYL2 (count)"]?.toDoubleOrNull() }
        assertEquals(2.0, second.first(), 0.0)
        assertEquals(19.0, second.last(), 0.0)
        assertEquals(0.0, b.rows().mapNotNull { it["MISSES_CYL3 (count)"]?.toDoubleOrNull() }.max(), 0.0)
        val asked = car.heard.count { it.bytes == listOf(6, 0xA3) }
        assertTrue("$asked times in two minutes", asked in 4..9)
        assertFalse("nothing ever asks to clear", car.heard.any { it.bytes[0] == 4 })
    }

    @Test fun `with everything a car can have, recording pauses only for seconds`() {
        val car = wire()
        car.clearedKm = 500
        car.frozen = 0x0302 to mapOf("010C" to 2100.0, "010D" to 60.0, "0105" to 91.0, "010F" to 30.0, "010B" to 50.0, "010E" to 20.0, "0103" to 2.0,
            "0106" to 1.0, "0107" to 4.7, "0123" to 5000.0, "0133" to 100.0, "0142" to 14.0, "0144" to 1.0, "011F" to 640.0)
        car.results = TESTS.associate { it.substring(2).toInt(16) to List(4) { n -> listOf(0x80 + n, 0x20, 74, 0, 256) } }
        val b = bench(car)
        car.pace.after(40.0) { b.engine.readCodes() }
        b.run(75.0)
        val codes = b.live.codes.codes!!
        assertEquals(68, codes.tests!!.results.size)
        assertEquals(emptyList<Any>(), codes.tests!!.unread + codes.freeze!!.unread)
        val gap = b.rows().map { it.getValue("Time (s)").toDouble() }.zipWithNext { x, y -> y - x }.max()
        println("SIMULATED: reading everything paused the recording for ${"%.1f".format(gap)} s")
        assertTrue("$gap s", gap < 8)
    }

    @Test fun `nothing saved, not told and a car without test results are three things`() {
        for ((name, frozen) in listOf("none" to (0 to emptyMap<String, Double>()), "silent" to null)) {
            val car = wire()
            car.frozen = frozen
            val b = Bench(temp.newFolder(name), car.opener, car.pace)
            car.pace.after(40.0) { b.engine.readCodes() }
            b.run(60.0)
            assertEquals(if (frozen == null) null else FreezeFrame(null), b.live.codes.codes!!.freeze)
            assertNull(b.live.codes.codes!!.tests)
            assertEquals("the codes are there all the same", emptyList<String>(), b.live.codes.codes!!.stored)
        }
    }

    @Test fun `the cable comes out during the test results and the codes are kept`() {
        val car = wire()
        car.codes = mapOf(3 to listOf(0x0302))
        car.results = misfires
        val b = bench(car)
        car.pace.after(40.0) { b.engine.readCodes() }
        fun watch() { if (car.heard.any { it.bytes == listOf(6, 0x21) }) car.present = false else car.pace.after(.01) { watch() } }
        car.pace.after(40.0) { watch() }
        b.run(75.0)
        val shown = b.live.codes
        assertEquals(listOf("P0302"), shown.codes!!.stored)
        assertNull(shown.codes!!.tests)
        assertFalse(shown.busy)
        assertEquals("The adapter is not there.", shown.problem)
        assertEquals(listOf("P0302"), (b.info()["codes"] as Map<*, *>)["stored"])
    }

    @Test fun `with the key off the owner is told, and it is not tried for ever`() {
        val car = wire(12.4)
        car.awake = false
        val b = bench(car)
        car.pace.after(200.0) { b.engine.readCodes() }
        b.run(400.0)
        assertNull(b.live.codes.codes)
        assertEquals("The car did not answer. Key on, then try again.", b.live.codes.problem)
        assertFalse(b.live.codes.busy)
        assertTrue("then the sleeping car is left alone", car.heard.none { it.at > 100 + 230 })
    }

    @Test fun `without the adapter the owner is told`() {
        val car = wire()
        car.present = false
        val b = bench(car)
        car.pace.after(5.0) { b.engine.readCodes() }
        b.run(20.0)
        assertEquals("The adapter is not there.", b.live.codes.problem)
    }
}
