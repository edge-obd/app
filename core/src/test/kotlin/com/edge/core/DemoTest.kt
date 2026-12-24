package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The demo of every car: it records and gives its SIMULATED trouble codes. */
class DemoTest {
    @get:Rule val temp = TemporaryFolder()

    /** The slow Ford readings added on 2026-12-23 share the time with the ones on the dials. */
    @Test fun `the dials keep their pace`() {
        fun gap(car: CarProfile): Double {
            val pace = FakePace()
            val b = Bench(temp.newFolder(), { SimulatedLink(pace::now, pace::pause, car) }, pace, EngineSettings(minFreeBytes = 0, car = car))
            b.run(200.0)
            val at = b.rows().first().keys.toList().indexOf("TCBP (kPa)") - 1
            val times = b.rows().filter { it.getValue("FRESHMASK (bits)").toBigInteger().testBit(at) }.map { it.getValue("Time (s)").toDouble() }
            return (times.last() - times.first()) / (times.size - 1)
        }
        val before = gap(Cars.EDGE.run { CarProfile(id, name, filePrefix, tried, ways, own.entries.take(19).associate { it.toPair() }, codeRequests) })
        val now = gap(Cars.EDGE)
        println("SIMULATED: inlet pressure every ${"%.2f".format(before)} s with 19 Ford readings, ${"%.2f".format(now)} s with ${Cars.EDGE.own.size}")
        assertTrue("$before, now $now", now < before * 1.25 && now < 1.0)
    }

    @Test fun `every car has a demo`() {
        for (car in Cars.ALL) {
            val pace = FakePace()
            val b = Bench(temp.newFolder(car.id), { SimulatedLink(pace::now, pace::pause, car) }, pace, EngineSettings(minFreeBytes = 0, car = car))
            pace.after(20.0) { b.engine.readCodes() }
            b.run(60.0)
            println("${car.name}: ${b.rows().size} rows, ${b.info()["sensors"].toString().split("id=").size - 1} readings, ${b.live.codes}")
            assertTrue(car.name, b.rows().size > 60)
            assertEquals(car.name, listOf("P0456"), b.live.codes.codes?.stored)
            assertEquals(car.name, listOf("P0171"), b.live.codes.codes?.pending)
            assertEquals(car.name, 1234, b.live.codes.codes?.clearedKm)
            assertEquals(car.name, 87, b.live.codes.codes?.lampKm)
            assertEquals(car.name, 41, b.live.codes.codes?.warmUps)
            assertEquals(car.name, listOf("Fuel vapor leaks"), b.live.codes.codes?.checks?.filterValues { !it }?.keys?.toList())
        }
    }

    /** Every kind of moment comes up in one round, and each zone stays longer than the 5 s after which a limit is taken seriously. */
    @Test fun `the demo drive goes through the zones of the dials`() {
        val ends = mapOf(
            "ECT (°C)" to (65.0 to 104.0), "TFT (°C)" to (65.0 to 106.0), "TCBP (kPa)" to (101.0 to 185.0), "FRP (kPa)" to (3000.0 to 14000.0), "TC_SLIPACT (1/min)" to (-60.0 to 440.0),
            "RPM" to (850.0 to 4300.0), "SPARKADV (deg)" to (8.0 to 30.0), "IAT (°C)" to (37.0 to 48.0), "VPWR (V)" to (13.4 to 14.6),
        )
        for (car in Cars.ALL) {
            val pace = FakePace()
            val b = Bench(temp.newFolder(car.id), { SimulatedLink(pace::now, pace::pause, car, touring = true) }, pace, EngineSettings(minFreeBytes = 0, car = car))
            b.run(245.0)
            val rows = b.rows()
            for ((name, wanted) in ends) {
                // Only the turbo engines get to these pressures.
                if (name !in rows.first().keys || name == "FRP (kPa)" && car !== Cars.EDGE) continue
                val seen = rows.mapNotNull { it.getValue(name).toDoubleOrNull() }
                assertTrue("${car.name}, $name: ${seen.minOrNull()} to ${seen.maxOrNull()}", seen.min() <= wanted.first && seen.max() >= wanted.second)
            }
        }
        val drive = DemoDrive(Cars.EDGE)
        val all = (0 until 480).map { drive.at(it.toDouble()) }
        fun seconds(id: String, range: ClosedFloatingPointRange<Double>) = all.count { it.getValue(id) in range }
        for ((id, range) in listOf("0105" to 20.0..70.0, "0105" to 70.0..102.0, "0105" to 102.0..115.0, "221E1C" to 20.0..74.0, "221E1C" to 74.0..96.0, "221E1C" to 96.0..105.0, "221E1C" to 105.0..118.0))
            assertTrue("$id in $range: ${seconds(id, range)} s", seconds(id, range) >= 8)
        val trims = all.map { it.getValue("0106") + it.getValue("0107") }
        assertTrue("${trims.min()} to ${trims.max()}", trims.count { it in -5.0..5.0 } > 300 && trims.count { it in 8.0..12.0 } >= 8 && trims.count { it in 12.0..20.0 } >= 8)
    }

    /** Dials and graphs get the same readings, so it is enough that these belong together. */
    @Test fun `in the demo everything follows from the work the engine does`() {
        for (car in Cars.ALL) {
            val drive = DemoDrive(car)
            val all = (0..4800).map { drive.at(it / 10.0) }
            fun of(id: String) = all.map { it.getValue(id) }
            fun together(a: List<Double>, b: List<Double>): Double {
                val x = a.average(); val y = b.average()
                return a.indices.sumOf { (a[it] - x) * (b[it] - y) } / kotlin.math.sqrt(a.sumOf { (it - x) * (it - x) } * b.sumOf { (it - y) * (it - y) })
            }
            for ((a, b) in listOf("0111" to "010B", "0104" to "010B", "0123" to "010B", "0123" to "2203DC", "220466" to "22033E")) {
                val r = together(of(a), of(b))
                assertTrue("${car.name}: $a and $b go together only $r", r > .85)
            }
            for ((n, now) in all.withIndex()) {
                fun v(id: String) = now.getValue(id)
                val where = "${car.name} at ${n / 10.0} s"
                if (v("010D") < 1) assertTrue("$where: ${v("010C")} rpm, ${v("0104")} % while standing", v("010C") in 650.0..1100.0 && v("0104") < 45 && v("22033E") == 100.0)
                if (v("22033E") > 135) assertTrue("$where: boost with ${v("0111")} % throttle at ${v("010C")} rpm", v("0111") > 25 && v("010C") > 1200)
                assertTrue("$where: ${v("010C")} rpm", v("010C") in 600.0..6200.0)
                assertTrue("$where: ${v("221E14")} rpm slip", v("221E14") in -200.0..1000.0)
                val slipAsked = v("221E35")
                assertTrue("$where: slip target $slipAsked", slipAsked == 1020.0 || slipAsked in 0.0..100.0)
                if (v("010D") < 1) assertEquals("$where: slip target", 1020.0, slipAsked, .0)
                if (n == 0) continue
                val last = all[n - 1]
                for (id in listOf("0105", "221E1C", "010F")) assertTrue("$where: $id jumps", kotlin.math.abs(v(id) - last.getValue(id)) < .25)
                assertTrue("$where: engine speed jumps", kotlin.math.abs(v("010C") - last.getValue("010C")) < 900)
            }
        }
        val drive = DemoDrive(Cars.EDGE)
        println("SIMULATED drive: s, km/h, rpm, gear, throttle, load, boost, target (PSI), rail, target (K PSI), slip, coolant, trans, intake, trim, spark, V")
        for (t in 0..240 step 4) drive.at(t.toDouble()).let { v ->
            println(listOf(t.toDouble(), v["010D"]!!, v["010C"]!!, v["221E12"]!!, v["0111"]!!, v["0104"]!!, (v["22033E"]!! - 100) / 6.895, (v["220466"]!! - 100) / 6.895, v["0123"]!! / 6895, v["2203DC"]!! / 6895,
                v["221E14"]!!, v["0105"]!!, v["221E1C"]!!, v["010F"]!!, v["0106"]!! + v["0107"]!!, v["010E"]!!, v["0142"]!!).joinToString(" ") { "%.1f".format(it).padStart(6) })
        }
    }
}
