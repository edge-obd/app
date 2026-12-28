package com.edge.core

import java.io.File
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
    private class Timed(pace: FakePace, private val long: Boolean, var hard: Boolean = false, private val lag: Double = 0.0) : Car(pace) {
        private var last = ""
        val sent = ArrayList<Double>() // When the car was asked something. Setting up the adapter does not count.
        override fun latency(): Double {
            val sent = last
            if (sent.startsWith("AT") || sent == WHICH_CHIP || sent.isEmpty()) return .003
            val counted = sent.startsWith("STPX") || sent.length % 2 == 1
            if (sent.startsWith("06")) return lag + .33 // MEASURED on 2026-12-27.
            val frames = if (sent.startsWith("01") && sent.length >= 4) framesFor(requestedPids(sent).map { "01" + it.toString(16).uppercase().padStart(2, '0') }.filter { it in SIGNALS || it in STANDARD }) else 1
            return lag + .031 * frames + if (counted) .001 else .136
        }

        /** A foot that moves all the time: engine speed and manifold pressure jump every few seconds. */
        var surging = false
        var missing = false
        private var misses = 0
        override fun fordData(key: String): IntArray = FORD.getValue(key).let { spec -> IntArray(spec.size) { 1 }.also { if (missing && key == "220345") it[it.size - 1] = ++misses % 200 } }
        override fun dataOf(pid: Int, size: Int): IntArray = when {
            pid == 4 -> intArrayOf(if (hard) 230 else 60)
            surging && pid == 0x0C -> if (pace.now().toInt() / 3 % 2 == 0) intArrayOf(0x17, 0x70) else intArrayOf(0x2E, 0xE0) // 1500 and 3000 rpm.
            surging && pid == 0x0B -> intArrayOf(if (pace.now().toInt() / 3 % 2 == 0) 40 else 120)
            else -> super.dataOf(pid, size)
        }
        override fun answer(cmd: String): List<String> {
            if (cmd == WHICH_CHIP) return listOf(if (long) "STN1110 v4.2.0" else "?")
            if (cmd.startsWith("STPX")) return if (long) super.answer(cmd.substringAfter("D:").substringBefore(",")) else listOf("?")
            if (cmd.startsWith("06A0")) return frames(intArrayOf(0x46, 0xA0, 0x78, 0, 0, 0)) // Tests A2 to A5, the four cylinders.
            if (cmd.startsWith("06A")) return frames(intArrayOf(0x46, cmd.substring(2, 4).toInt(16), 0x0C, 0x24, 0, misses, 0, 0, 0xFF, 0xFF))
            return super.answer(cmd)
        }

        override fun write(bytes: ByteArray) {
            last = String(bytes, Charsets.US_ASCII).trim()
            if (!last.startsWith("AT") && last != WHICH_CHIP && last != "STI" && last.isNotEmpty()) sent.add(pace.now())
            super.write(bytes)
        }
    }

    /** Seconds between two fresh values of each reading, middle value and the worst of 20, and how often two came in the same row. */
    private var asked = 0
    private var most = 0 // In any 10 seconds.
    private var mean: Map<String, Double> = emptyMap() // Seconds between two, on average. The middle value jumps by whole rows.

    private fun ride(long: Boolean, hard: Boolean, light: Boolean = false, lag: Double = 0.0, missing: Boolean = false, surging: Boolean = false, code: String? = null): Pair<Map<String, Pair<Double, Double>>, (String, String) -> Double> {
        val car = Timed(FakePace(), long, hard, lag)
        car.missing = missing
        car.surging = surging
        val folder = temp.newFolder()
        // A trip before this one, on which this code was read.
        code?.let { File(folder, "Edge_USB_20250101T000000Z_00000000.json").writeText("""{"codes": {"lamp": true, "announced": 1, "stored": ["$it"], "pending": [], "permanent": []}}""") }
        val bench = Bench(folder, car, EngineSettings(minFreeBytes = 0, light = light))
        bench.run(400.0)
        asked = car.sent.count { it >= car.sent.last() - WHILE_S } // Without the start, where the car is asked once what it has.
        most = car.sent.filter { it >= car.sent.last() - WHILE_S }.let { times -> times.indices.maxOf { i -> times.drop(i).takeWhile { it < times[i] + 10 }.size } }
        val rows = bench.rows()
        val names = rows[0].keys.toList()
        val at = HashMap<String, ArrayList<Double>>()
        for (row in rows) {
            val mask = row.getValue("FRESHMASK (bits)").toBigInteger()
            val time = row.getValue("Time (s)").toDouble()
            names.drop(1).dropLast(1).forEachIndexed { i, name -> if (mask.testBit(i)) at.getOrPut(name) { ArrayList() }.add(time) }
        }
        mean = at.filterValues { it.size > 2 }.mapValues { (_, times) -> (times.last() - times.first()) / (times.size - 1) }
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

    @Test fun `a trouble code brings its readings forward and the dials keep their pace`() {
        val codes = mapOf("P0302" to Fault.MISFIRE, "P0171" to Fault.FUEL, "P0299" to Fault.BOOST, "P0217" to Fault.HEAT, "P0562" to Fault.CHARGING, "P0741" to Fault.TRANSMISSION, "P0325" to Fault.KNOCK, "P0011" to Fault.CAMS, "P0036" to Fault.EXHAUST)
        assertEquals(Fault.entries.toSet(), codes.values.toSet())
        for ((code, fault) in codes) assertEquals(code, fault, Fault.of(code))
        for (none in listOf("P0456", "P1FFF", "C0035", "U0100", "P03", "")) assertEquals(none, null, Fault.of(none))
        assertEquals("two kinds at most", listOf(Fault.FUEL, Fault.MISFIRE), Fault.all(listOf("P0171", "P0174", "P0302", "P0299")))
        assertTrue("only what is read anyway", Fault.entries.flatMap { it.every.keys }.all { it in FORD || it in STANDARD || it in CYLINDER_MISFIRES })

        val dials = listOf("RPM", "TCBP (kPa)", "TC_SLIPACT (1/min)", "FRP (kPa)", "ECT (°C)", "TFT (°C)")
        val said = ArrayList<String>()
        for (lag in listOf(0.0, .15)) for (lively in listOf(false, true)) {
            ride(long = false, hard = lively, light = true, lag = lag, surging = lively)
            val usual = mean
            val before = asked
            for ((code, fault) in codes) {
                ride(long = false, hard = lively, light = true, lag = lag, surging = lively, code = code)
                val gaps = mean
                val names = fault.every.keys.flatMap { key -> if (key in CYLINDER_MISFIRES) listOfNotNull(Cars.EDGE.cylinderMisfires[key]?.header) else Cars.EDGE.columns(key, 0.0).map { it.header } }
                val quicker = names.count { name -> gaps[name]?.let { it < .8 * (usual[name] ?: 1e9) } == true }
                println("SIMULATED, lag $lag, ${if (lively) "lively" else "calm"}, $code: $quicker of ${names.size} sooner, asked $asked against $before, at most $most in 10 s, " + dials.joinToString { "$it ${"%.1f".format(gaps[it])}/${"%.1f".format(usual[it])}" })
                if (!lively && quicker < 2) said += "$code, lag $lag: only $quicker of its readings come sooner"
                for (dial in dials) if (gaps.getValue(dial) > 1.2 * usual.getValue(dial)) said += "$code, lag $lag, lively $lively: $dial every ${gaps[dial]} s, before ${usual[dial]} s"
                if (most > 75) said += "$code, lag $lag: $most requests in 10 s"
            }
        }
        assertEquals(said.joinToString("\n"), 0, said.size)
    }

    @Test fun `asked less the car gets fewer requests and the dials still move`() {
        val (_, _) = ride(long = false, hard = true)
        val before = asked
        val (gaps, together) = ride(long = false, hard = true, light = true)
        println("SIMULATED, requests in 300 s: $before, asked less: $asked, at most $most in 10 s")
        assertTrue("$asked of $before", asked < before * .6)
        for ((name, most) in listOf("RPM" to .9, "FRP (kPa)" to 1.8, "TCBP (kPa)" to 2.4, "TC_SLIPACT (1/min)" to 2.2, "ECT (°C)" to 4.8, "MISSES (count)" to 16.0)) {
            assertTrue("$name ${gaps[name]?.first}", gaps.getValue(name).first <= most)
        }
        assertEquals(1.0, together("TCBP_DSD (kPa)", "TCBP (kPa)"), 0.0)
        assertFalse("a cam", "CAMIN_ACT (deg)" in gaps)
        for ((key, _) in LIGHT) FORD.getValue(key).beside?.let { if (it in FORD) assertEquals("$key beside $it", LIGHT[it], LIGHT[key]) }
    }

    @Test fun `a slow reading that comes late does not go out between two rounds`() {
        for (round in listOf(75.0, 84.0, 88.0)) assertTrue("outside air every $round s", keptFor(round, 30.0) > round * 1.5)
        for (round in listOf(12.0, 16.0, 25.0)) assertTrue("fluid every $round s", keptFor(round, 10.0) > round * 1.5)
        assertEquals("a quick one goes out quickly", 3.5, keptFor(1.4, 1.4), 1e-9)
        assertEquals("also after a long silence", 25.0, keptFor(300.0, 1.4), 1e-9)
        assertEquals("a slow one after a long silence", 300.0, keptFor(900.0, 30.0), 1e-9)
        // Over Bluetooth on 2026-12-27.
        assertTrue("outside air", keptFor(120.0, 30.0) > 180)
        assertTrue("fluid", keptFor(60.0, 10.0) >= 100)
    }

    @Test fun `a slow adapter is asked less and the dials stay first`() {
        var before = Int.MAX_VALUE
        val wrong = ArrayList<String>()
        fun goal(what: String, met: Boolean) { if (!met) wrong.add(what) }
        for ((lag, dial, cylinder) in listOf(Triple(0.0, .9, 30), Triple(.1, 1.2, 60), Triple(.25, 2.0, 130))) {
            val (gaps, together) = ride(long = false, hard = true, light = true, lag = lag)
            println("SIMULATED, every answer ${"%.2f".format(lag)} s later: $asked requests in 300 s, at most $most in 10 s, " +
                listOf("RPM", "FRP (kPa)", "TCBP (kPa)", "TC_SLIPACT (1/min)", "ECT (°C)", "TFT (°C)", "MISSES (count)", "MISSES_CYL2 (count)", "KNOCK_CYL2 (count)", "ALT_AMPS (A)")
                    .joinToString { "$it ${"%.1f".format(gaps[it]?.first)}/${"%.1f".format(gaps[it]?.second)}" })
            goal("$lag s: $asked after $before", asked < before && asked <= WHILE_S * 8)
            before = asked
            val rpm = gaps.getValue("RPM").first
            goal("$lag s: RPM $rpm", rpm <= dial)
            goal("$lag s: boost ${gaps["TCBP (kPa)"]?.first} at $rpm a row", gaps.getValue("TCBP (kPa)").first <= (if (lag < .2) 3.1 else 8.0) * rpm)
            for (name in listOf("TFT (°C)", "MISSES (count)", "CHT2 (°C)")) goal("$lag s: $name ${gaps[name]?.first}", (gaps[name]?.first ?: 999.0) <= 70)
            for (i in 1..4) "MISSES_CYL$i (count)".let { goal("$lag s: $it ${gaps[it]?.first}", (gaps[it]?.first ?: 999.0) <= cylinder) } // None may be left out.
            goal("$lag s: boost with its target", together("TCBP_DSD (kPa)", "TCBP (kPa)") == 1.0)
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `misfires are looked at more closely and the limit still holds`() {
        val calm = ride(long = false, hard = false, light = true).first
        val before = asked
        val (close, _) = ride(long = false, hard = false, light = true, missing = true)
        fun of(gaps: Map<String, Pair<Double, Double>>) = listOf("RPM", "TCBP (kPa)", "MISSES (count)", "MISSES_CYL2 (count)", "KNOCK_CYL2 (count)", "TFT (°C)").joinToString { "$it ${"%.1f".format(gaps[it]?.first)}" }
        println("SIMULATED, calm: $before requests, ${of(calm)}. While it misfires: $asked requests, ${of(close)}")
        for (name in listOf("MISSES (count)", "MISSES_CYL1 (count)", "MISSES_CYL2 (count)", "KNOCK_CYL2 (count)")) {
            assertTrue("$name ${close[name]?.first} was ${calm[name]?.first}", close.getValue(name).first <= 9 && close.getValue(name).first < calm.getValue(name).first)
        }
        assertTrue("$asked", asked <= WHILE_S * 8)
        assertTrue("RPM ${close["RPM"]?.first}", close.getValue("RPM").first <= 1.0)
    }

    @Test fun `boost comes in nearly every row while the engine is stirred up and calm driving asks for less`() {
        val wrong = ArrayList<String>()
        fun goal(what: String, met: Boolean) { if (!met) wrong.add(what) }
        for (lag in listOf(0.0, .1, .25)) {
            val calm = ride(long = false, hard = false, light = true, lag = lag).first
            val calmAsked = asked
            val (busy, together) = ride(long = false, hard = true, light = true, lag = lag, surging = true)
            val steady = ride(long = false, hard = true, light = true, lag = lag).first
            val names = listOf("RPM", "TCBP (kPa)", "TC_SLIPACT (1/min)", "FRP (kPa)", "ECT (°C)", "TFT (°C)", "MISSES (count)", "MISSES_CYL2 (count)", "KNOCK_CYL2 (count)", "BARO (kPa)")
            fun of(gaps: Map<String, Pair<Double, Double>>) = names.joinToString { "$it ${"%.1f".format(gaps[it]?.first)}/${"%.1f".format(gaps[it]?.second)}" }
            println("SIMULATED, $lag s later. Calm, $calmAsked requests: ${of(calm)}. Stirred, $asked before: ${of(busy)}")
            val row = busy.getValue("RPM").first
            assertTrue("boost ${busy["TCBP (kPa)"]?.first} at $row a row", busy.getValue("TCBP (kPa)").first <= 1.4 * row)
            assertTrue("sooner than without", busy.getValue("TCBP (kPa)").first < steady.getValue("TCBP (kPa)").first)
            assertEquals(1.0, together("TCBP_DSD (kPa)", "TCBP (kPa)"), 0.0)
            if (lag < .2) assertTrue("calm $calmAsked, at work $asked", calmAsked < asked * .95)
            assertTrue("calm RPM ${calm["RPM"]?.first}", calm.getValue("RPM").first <= (if (lag > .2) 2.4 else 1.8))
            assertTrue("misfires while stirred ${busy["MISSES (count)"]?.first}", busy.getValue("MISSES (count)").first <= (if (lag > .2) 20 else 13))
            for (gaps in listOf(calm, busy)) for (name in names.drop(2)) goal("$lag s: $name ${gaps[name]?.first}", (gaps[name]?.first ?: 999.0) <= if (lag > .2) 180 else 130) // Nothing is forgotten.
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `a closer look starts with its reason and ends by itself`() {
        val focus = Focus()
        val calm = mapOf("010C" to 1500.0, "010B" to 60.0, "0133" to 99.0, "0105" to 85.0, "0106" to 3.0, "0107" to -5.0, "0142" to 12.6, "220345" to 27.0)
        focus.add(0.0, calm)
        assertEquals("a count from before is no reason", emptySet<Focus.Subject>(), focus.subjects)
        focus.add(1.0, calm + ("220345" to 28.0))
        assertEquals(setOf(Focus.Subject.MISFIRE), focus.subjects)
        assertEquals(5.0, focus.every("06A3")!!, 0.0)
        focus.add(20.0, calm + ("220345" to 28.0) + ("010B" to 160.0))
        assertEquals(setOf(Focus.Subject.MISFIRE, Focus.Subject.BOOST), focus.subjects)
        assertEquals("the quicker wish counts", 5.0, focus.every("2205AC")!!, 0.0)
        assertEquals(.7, focus.every("22033E")!!, 0.0)
        focus.add(60.0, calm + ("220345" to 28.0))
        assertEquals(emptySet<Focus.Subject>(), focus.subjects)
        assertEquals(null, focus.every("22033E"))
        focus.add(61.0, calm + ("0105" to 106.0) + ("0142" to 11.6) + ("0106" to -24.0))
        assertEquals(setOf(Focus.Subject.HEAT, Focus.Subject.ELECTRIC, Focus.Subject.FUEL), focus.subjects)
        focus.add(62.0, mapOf("010C" to 0.0, "0142" to 11.6)) // The engine is off: 11.6 V is no news. Heat goes on for its minute.
        assertTrue(Focus.Subject.HEAT in focus.subjects)
        for (subject in Focus.Subject.entries) for (key in subject.every.keys) assertTrue(key, key in LIGHT || key in CYLINDER_MISFIRES)
    }

    @Test fun `what moves is asked for more often and nothing is forgotten`() {
        fun gap(step: Double, stir: Double = 0.0): Double {
            val need = Need.of(listOf("22033E"), 1.4)!!
            var value = 100.0
            var now = 0.0
            repeat(20) { value += step; now += 1.4; need.read(now, mapOf("22033E" to value)) }
            return (1..200).map { it / 10.0 }.first { need.due(it, stir) >= 1 }
        }
        assertEquals("standing still, at the latest after four times", 5.6, gap(0.0), .11)
        assertTrue("moving slowly ${gap(.3)}", gap(.3) in .7..3.0)
        assertEquals("moving fast, but never without a pause", .6, gap(20.0), .05)
        assertTrue("a stirred engine", gap(.1, 1.5) < gap(.1))
        assertEquals("what is not known keeps its time", null, Need.of(listOf("2205AC"), 30.0))
        assertEquals("the misfire count keeps its time", null, Need.of(listOf("220345"), 10.0))
        val stir = Stir()
        stir.add(1500.0, 40.0); assertEquals(0.0, stir.now, 0.0)
        stir.add(2500.0, 120.0); assertEquals(1.5, stir.now, 0.0)
        repeat(12) { stir.add(2500.0, 120.0) }; assertTrue(stir.now < .05)
        // A dial must not go blank between two rounds that far apart.
        for ((interval, latest) in listOf(.25 to 1.0, 1.4 to 5.6, 10.0 to 40.0, 30.0 to 120.0)) assertTrue("$interval", keptFor(Need.LATEST * interval, interval) > latest * 1.4)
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

    private companion object { const val WHILE_S = 300 }
}
