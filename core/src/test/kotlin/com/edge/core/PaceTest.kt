package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** How often each reading comes, with a SIMULATED car that takes as long as the real one was MEASURED to take on 2026-12-23. */
class PaceTest {
    @get:Rule val temp = TemporaryFolder()

    /** 31 ms for each frame of an answer. Without a reply count the adapter waits another 136 ms for more. */
    private class Timed(pace: FakePace, private val long: Boolean, var hard: Boolean = false) : Car(pace) {
        private var last = ""
        override fun latency(): Double {
            val sent = last
            if (sent.startsWith("AT") || sent == WHICH_CHIP || sent.isEmpty()) return .003
            val counted = sent.startsWith("STPX") || sent.length % 2 == 1
            val frames = if (sent.startsWith("01") && sent.length >= 4) framesFor(requestedPids(sent).map { "01" + it.toString(16).uppercase().padStart(2, '0') }.filter { it in SIGNALS || it in STANDARD }) else 1
            return .031 * frames + if (counted) .001 else .136
        }

        override fun fordData(key: String): IntArray = FORD.getValue(key).let { IntArray(it.size) { 1 } }
        override fun dataOf(pid: Int, size: Int): IntArray = if (pid == 4) intArrayOf(if (hard) 230 else 60) else super.dataOf(pid, size)
        override fun answer(cmd: String): List<String> {
            if (cmd == WHICH_CHIP) return listOf(if (long) "STN1110 v4.2.0" else "?")
            if (cmd.startsWith("STPX")) return if (long) super.answer(cmd.substringAfter("D:").substringBefore(",")) else listOf("?")
            return super.answer(cmd)
        }

        override fun write(bytes: ByteArray) {
            last = String(bytes, Charsets.US_ASCII).trim()
            super.write(bytes)
        }
    }

    /** Seconds between two fresh values of each reading, middle value and the worst of 20, and how often two came in the same row. */
    private fun ride(long: Boolean, hard: Boolean): Pair<Map<String, Pair<Double, Double>>, (String, String) -> Double> {
        val car = Timed(FakePace(), long, hard)
        val bench = Bench(temp.newFolder(), car)
        bench.run(400.0)
        val rows = bench.rows()
        val names = rows[0].keys.toList()
        val at = HashMap<String, ArrayList<Double>>()
        for (row in rows) {
            val mask = row.getValue("FRESHMASK (bits)").toBigInteger()
            val time = row.getValue("Time (s)").toDouble()
            names.drop(1).dropLast(1).forEachIndexed { i, name -> if (mask.testBit(i)) at.getOrPut(name) { ArrayList() }.add(time) }
        }
        val gaps = at.filterValues { it.size > 2 }.mapValues { (_, times) ->
            val all = times.zipWithNext { a, b -> b - a }.sorted()
            all[all.size / 2] to all[all.size * 19 / 20]
        }
        assertEquals(emptyList<String>(), car.broken)
        return gaps to { one, other -> at.getValue(other).toSet().let { both -> at.getValue(one).count { it in both } / at.getValue(one).size.toDouble() } }
    }

    @Test fun `quick readings come quickly and what belongs together comes together`() {
        for (long in listOf(true, false)) for (hard in listOf(false, true)) {
            val (gaps, together) = ride(long, hard)
            println("SIMULATED, long command ${if (long) "works" else "refused"}, ${if (hard) "working hard" else "calm"}: " +
                listOf("RPM", "MAP (kPa)", "FRP (kPa)", "TCBP (kPa)", "TC_SLIPACT (1/min)", "WGDC (%)", "ECT (°C)", "CHT2 (°C)", "TFT (°C)", "CATEMP11 (°C)", "MISSES (count)", "ALT_AMPS (A)", "BARO (kPa)")
                    .joinToString { "$it ${"%.2f".format(gaps[it]?.first)}/${"%.2f".format(gaps[it]?.second)}" })
            fun every(name: String) = gaps.getValue(name).first
            assertTrue("rows", every("RPM") < .5)
            assertTrue("rail", every("FRP (kPa)") < .7)
            assertTrue("boost ${every("TCBP (kPa)")}", every("TCBP (kPa)") <= if (hard) (if (long) .65 else 1.1) else 1.7)
            assertTrue("coolant", every("ECT (°C)") < 2.5)
            assertTrue("fluid", every("TFT (°C)") < 30)
            for ((one, other) in listOf("TCBP_DSD (kPa)" to "TCBP (kPa)", "SLIP_DSD (1/min)" to "TC_SLIPACT (1/min)", "FRP_DSD (kPa)" to "FRP (kPa)", "CAMIN_DSD (deg)" to "CAMIN_ACT (deg)")) {
                assertEquals("$one with $other", 1.0, together(one, other), 0.0)
            }
        }
    }

    @Test fun `no reading waits for another that this car does not have`() {
        for (spec in FORD.values) spec.beside?.let { assertTrue(it, it in FORD || GROUPS.any { group -> it in group.second }) }
        for ((key, spec) in FORD) { // A circle would never be read.
            var next: String? = key
            val seen = HashSet<String>()
            while (next != null) { assertTrue("$key goes round", seen.add(next)); next = FORD[next]?.beside }
            assertTrue(key, spec.hard in .1..spec.interval)
        }
    }

    @Test fun `working hard is load or a quick change, and holds on for a moment`() {
        val effort = Effort()
        assertFalse(effort.add(0.0, 800.0, 20.0))
        assertTrue(effort.add(1.0, 2000.0, 90.0))
        assertTrue(effort.add(3.5, 2000.0, 20.0))
        assertFalse(effort.add(4.5, 2000.0, 20.0))
        assertTrue("a shift", effort.add(5.0, 1500.0, 20.0))
        assertFalse("engine off", Effort().add(0.0, 0.0, 100.0))
        assertFalse("nothing read", Effort().add(0.0, null, null))
    }
}
