package com.edge.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The next trip starts with what the last one learned. SIMULATED adapter and car, character by character. */
class RecallTest {
    @get:Rule val temp = TemporaryFolder()

    private class Trip(val startS: Double, val requests: Int, val learned: Any?, val rows: List<Map<String, String>>, val columns: Set<String>)

    private var clock = 100.0

    /** One trip with an app that was just started: seconds until the first row, and what was kept. */
    private fun trip(folder: File, radio: Boolean, seconds: Double = 200.0, missing: Set<String> = emptySet(), chip: Boolean = true, trouble: Trouble = Trouble(), garbled: Set<String> = emptySet()): Trip {
        val pace = FakePace(clock)
        val began = clock
        clock += seconds + 60
        val silent = missing + setOf("0170", "016D", "015C", "0162") // The Edge does not have these.
        val car = WireCar(pace, { key, _ -> if (key in silent) null else 1.0 }, if (chip) 4 else 3, trouble, radio = radio).apply { this.garbled = garbled; mixed = radio; stn = chip; longCommand = false; volts = { 13.9 } }
        val known = folder.listFiles().orEmpty().toSet()
        val bench = Bench(folder, car.opener, pace, EngineSettings(minFreeBytes = 0, light = true, recall = true))
        bench.run(seconds)
        assertTrue("only reading", car.heard.all { it.bytes.firstOrNull() in setOf(1, 6, 0x22) })
        val file = folder.listFiles()!!.filter { it !in known && it.name.endsWith(".csv") }.maxBy { it.length() }
        val info = readJson(File(folder, file.name.replace(".csv", ".json")))
        val rows = bench.rows(file)
        return Trip((info["start_utc"] as Number).toDouble() - (1_766_500_000.0 + began), car.requests, info["learned"], rows, rows[0].keys)
    }

    private fun uses(trip: Trip) = ((trip.learned as Map<*, *>)["uses"] as Number).toInt()
    private fun sure(trip: Trip) = (trip.learned as Map<*, *>)["sure"] == true
    private fun list(trip: Trip, name: String) = ((trip.learned as Map<*, *>)[name] as List<*>).map { it.toString() }

    /** What goes to the phone's own log meanwhile. */
    private fun <T> logged(work: () -> T): Pair<T, List<String>> {
        val lines = ArrayList<String>()
        val handler = object : java.util.logging.Handler() {
            override fun publish(record: java.util.logging.LogRecord) { lines.add(record.message) }
            override fun flush() = Unit
            override fun close() = Unit
        }
        LOG.addHandler(handler)
        try { return work() to lines } finally { LOG.removeHandler(handler) }
    }

    /** Two trips that found the same. One alone may have missed a reading by bad luck, and that must not stay away for good. */
    private fun learn(folder: File, radio: Boolean): Trip {
        val first = trip(folder, radio)
        val again = trip(folder, radio)
        assertEquals("not used before it was found twice", listOf(0, 0), listOf(uses(first), uses(again)))
        assertEquals(listOf(false, true), listOf(sure(first), sure(again)))
        return again
    }

    @Test fun `once two trips agree the next one shows its gauges soon and reads the same`() {
        for (radio in listOf(false, true)) {
            val folder = temp.newFolder()
            val slow = learn(folder, radio)
            val quick = trip(folder, radio)
            val next = trip(folder, radio)
            println("SIMULATED ${if (radio) "Bluetooth" else "cable"}: first row after ${"%.1f".format(slow.startS)} s, then ${"%.1f".format(quick.startS)} and ${"%.1f".format(next.startS)} s. Requests in 200 s: ${slow.requests}, then ${quick.requests}")
            assertEquals("the same readings", slow.columns, quick.columns)
            assertEquals(listOf(1, 2), listOf(uses(quick), uses(next)))
            assertTrue("${quick.startS} after ${slow.startS}", quick.startS < slow.startS * .45 && quick.startS < 7)
            for (name in quick.columns) assertEquals("$name comes on both", slow.rows.any { it.getValue(name).isNotEmpty() }, quick.rows.any { it.getValue(name).isNotEmpty() })
        }
    }

    @Test fun `another adapter or another way there is asked anew`() {
        val folder = temp.newFolder()
        learn(folder, radio = false)
        assertEquals("over the air now", 0, uses(trip(folder, radio = true)))
        assertEquals("and back", 0, uses(trip(folder, radio = false)))
        assertEquals("found twice again", 0, uses(trip(folder, radio = false)))
        assertEquals(1, uses(trip(folder, radio = false)))
        assertEquals("the car offers less", 0, uses(trip(folder, radio = false, missing = setOf("012F"))))
    }

    @Test fun `only what stays away for a whole trip is dropped`() {
        val folder = temp.newFolder()
        val slow = learn(folder, radio = true)
        val (without, lines) = logged { trip(folder, radio = true, missing = setOf("221E1C")) }
        assertEquals(listOf("Learned plan kept without what never answered: 221E1C"), lines.filter { it.startsWith("Learned plan") })
        assertTrue("the others go on", without.rows.count { it.getValue("RPM").isNotEmpty() } > without.rows.size * .9)
        assertEquals("the rest is kept", list(slow, "own") - "221E1C", list(without, "own"))
        assertEquals(listOf(1, true), listOf(uses(without), sure(without)))
        val after = trip(folder, radio = true, missing = setOf("221E1C"))
        assertTrue("not on the list now: ${after.columns}", after.columns.none { it.startsWith("TFT") })
        assertTrue("${after.startS} after ${slow.startS}", after.startS < slow.startS * .5)
        assertEquals(2, uses(after))
        assertTrue("asked once more, then left alone", "221E1C" in list(after, "asked") && "221E1C" !in list(after, "own"))
    }

    @Test fun `what was dropped comes back when it answers on the next trip`() {
        val folder = temp.newFolder()
        val slow = learn(folder, radio = false)
        trip(folder, radio = false, missing = setOf("221E1C"))
        val back = trip(folder, radio = false)
        assertTrue("${back.columns}", back.columns.any { it.startsWith("TFT") })
        assertEquals(2, uses(back))
        assertEquals(list(slow, "own").toSet(), list(back, "own").toSet())
    }

    @Test fun `after replies that cannot be read the whole plan is given up`() {
        val folder = temp.newFolder()
        learn(folder, radio = false)
        val (bad, lines) = logged { trip(folder, radio = false, garbled = setOf("221E1C")) }
        assertEquals("tried", bad.learned)
        assertEquals(listOf("Learned plan given up, never answered and replies missed or not readable: 221E1C"), lines.filter { it.startsWith("Learned plan") })
        assertTrue("the log names the request: $lines", lines.any { it.startsWith("Not readable, request 221E1C: ") })
        assertEquals("asked anew", 0, uses(trip(folder, radio = false)))
    }

    @Test fun `a trip that ends at once does not trust the old answer again`() {
        val folder = temp.newFolder()
        learn(folder, radio = true)
        assertEquals("tried", trip(folder, radio = true, seconds = 30.0).learned)
        assertEquals(0, uses(trip(folder, radio = true)))
    }

    @Test fun `after twenty trips everything is asked anew`() {
        val folder = temp.newFolder()
        assertEquals(listOf(0) + (0..20) + 0 + 1, List(24) { uses(trip(folder, radio = false, seconds = 110.0)) })
    }
}
