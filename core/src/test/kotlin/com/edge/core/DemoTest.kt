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
        val before = gap(Cars.EDGE.run { CarProfile(id, name, filePrefix, ways, own.entries.take(19).associate { it.toPair() }, codeRequests) })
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
            "ECT (°C)" to (65.0 to 104.0), "TFT (°C)" to (65.0 to 106.0), "TCBP (kPa)" to (101.0 to 185.0), "FRP (kPa)" to (3000.0 to 14000.0), "TC_SLIPACT (1/min)" to (-60.0 to 420.0), // Read about once a second, so the very top may fall between two readings.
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

    /** What the owner of an EcoBoost should see in the demo: possible scenes, as asked for on 2026-12-27. */
    @Test fun `the demo shows misfires, a rail that falls short and other trims after filling up`() {
        for (car in Cars.ALL.filter { it.ecoBoost }) {
            val drive = DemoDrive(car)
            val all = (0..4800).map { drive.at(it / 10.0) }
            val misses = all.map { now -> (1..car.cylinders).map { now.getValue("06A${it + 1}") } }
            assertEquals("${car.name}: only cylinder 2", listOf(2), (1..car.cylinders).filter { misses.last()[it - 1] > misses.first()[it - 1] })
            assertEquals(car.name, 86.0, all.last().getValue("220345") - all.first().getValue("220345"), 0.0)
            assertTrue("${car.name}: the total is the sum of the cylinders, as MEASURED on the owner's Edge", all.indices.all { all[it].getValue("220345") == misses[it].sum() })
            assertEquals("${car.name}: all of them", 86.0, misses.last()[1] - misses.first()[1], 0.0)
            assertTrue("${car.name}: with the boost up", (1..4800).filter { misses[it][1] > misses[it - 1][1] }.all { all[it].getValue("22033E") > 120 })
            val short = (790..810).map { 1 - all[it].getValue("0123") / all[it].getValue("2203DC") }
            assertTrue("${car.name}: ${short.min()} to ${short.max()}", short.min() > .1 && short.max() < .22)
            fun trim(range: IntRange) = range.map { all[it].getValue("0107") }.average()
            assertTrue("${car.name}: ${trim(1000..2100)}, then ${trim(3400..4500)}", trim(3400..4500) - trim(1000..2100) in .7..2.5)
            assertTrue(car.name, all[4000].getValue("012F") > all[1000].getValue("012F") + 50)
            assertTrue("${car.name}: no column of a cylinder it does not have", (car.cylinders + 1..6).none { "06A${it + 1}" in all[0] })
        }
        val csv = simulatedTrip(temp.newFolder("trip"), Cars.ECO27, 20)
        assertTrue(csv.readLines().first(), csv.readLines().first().contains("MISSES_CYL6 (count)"))
    }

    @Test fun `each scene of the demo shows what its name says`() {
        for (car in Cars.ALL) {
            val drive = DemoDrive(car)
            val all = (0..2400).map { drive.at(it / 10.0) }
            fun during(name: String, id: String) = all.indices.filter { demoScene(it / 10.0) == name }.map { all[it].getValue(id) }
            assertTrue(car.name, all[0].getValue("0105") < 25 && all[0].getValue("221E1C") < 25)
            assertTrue(car.name, during("Highway pull", "010D").max() > 115)
            assertTrue("${car.name}: ${during("Hot climb", "0105").max()}", during("Hot climb", "0105").max() > 98)
            assertTrue("${car.name}: ${during("Not charging", "0142").min()} V", during("Not charging", "0142").min() < 12.0)
            assertTrue("${car.name}: only then", all.indices.filter { demoScene(it / 10.0) != "Not charging" }.all { all[it].getValue("0142") > 12.4 })
        }
    }

    /** The limits are those of the Edge in the app: trim 10 and 20, slip 100 and 200, coolant 102 and 108. */
    @Test fun `every second round of the demo has other troubles, one at a time`() {
        val wrong = ArrayList<String>()
        fun goal(what: String, met: Boolean) { if (!met) wrong.add(what) }
        for (car in Cars.ALL) {
            val drive = DemoDrive(car, troubles = true)
            val all = (0..7200).map { drive.at(it / 10.0) }
            fun round(from: Double, to: Double) = (((240 + from) * 10).toInt()..((240 + to) * 10).toInt()).map { all[it] }
            fun span(values: List<Double>) = "%.2f to %.2f, %d".format(values.minOrNull() ?: 0.0, values.maxOrNull() ?: 0.0, values.size)
            fun Map<String, Double>.trim() = getValue("0106") + getValue("0107")
            fun Map<String, Double>.short() = 1 - getValue("0123") / getValue("2203DC")
            val name = car.name
            round(18.0, 36.0).map { it.trim() }.let { goal("$name: trim, a warning first ${span(it)}", it.max() < 21 && it.count { one -> one > 10 } > 150) }
            round(50.0, 64.0).map { it.trim() }.let { goal("$name: trim, then red ${span(it)}", it.count { one -> one > 20 } > 110) }
            round(95.0, 176.0).map { it.trim() }.let { goal("$name: trim comes back ${span(it)}", it.max() < 10) }
            if (car.id == Cars.EDGE.id || car.id == Cars.EDGE20.id) {
                fun held(from: Double, to: Double) = round(from, to).filter { it.getValue("221E35") <= 100 }.map { it.getValue("221E14") }
                held(120.0, 136.0).let { goal("$name: slips a little ${span(it)}", it.size > 100 && it.min() > 100 && it.max() < 200) }
                held(150.0, 170.0).let { goal("$name: far too much ${span(it)}", it.size > 120 && it.min() > 200 && it.max() < 600) }
            }
            if (car.ecoBoost) {
                round(80.0, 86.0).map { it.getValue("220466") - it.getValue("22033E") }.let { goal("$name: boost stays short, kPa ${span(it)}", it.max() > 28) }
                round(203.0, 206.0).map { it.short() }.let { goal("$name: rail far short ${span(it)}", it.min() > .4) }
                round(190.0, 206.0).map { it.getValue("2203DC") }.let { goal("$name: enough to see it, kPa ${span(it)}", it.min() > 6500) }
                round(190.0, 196.0).map { it.short() }.let { goal("$name: rail a little short ${span(it)}", it.min() > .15 && it.max() < .25) }
            }
            // The first seconds still cool down from the round before.
            for ((id, range) in listOf("0142" to 12.4..15.5, "0105" to 60.0..102.0, "221E1C" to 40.0..104.0)) round(30.0, 239.0).map { it.getValue(id) }.let { goal("$name: nothing else is wrong, $id ${span(it)}", it.min() in range && it.max() in range) }
            if (car.ecoBoost) goal("$name: no misfire", all[2400].getValue("06A3") == all[4799].getValue("06A3"))
            all.subList(5800, 6600).map { it.getValue("0105") }.let { goal("$name: hot again in the third ${span(it)}", it.max() > 104) }
            goal("$name: not charging again", all.subList(6900, 7180).minOf { it.getValue("0142") } < 12.0)
            goal("$name: engine speed jumps", (1 until all.size).all { kotlin.math.abs(all[it].getValue("010C") - all[it - 1].getValue("010C")) < 900 })
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
        assertEquals("Transmission slips", demoScene(240 + 150.0, true))
        assertEquals("Hot climb", demoScene(480 + 120.0, true))
        assertEquals("only where it is asked for", "Misfires", demoScene(240 + 150.0))
    }

    /** A real car must never be asked faster because the demo is. */
    @Test fun `only the demo's clock may run faster`() {
        fun ran(opener: LinkOpener): Double {
            val pace = paceFor(opener)
            val before = System.nanoTime()
            val from = pace.now()
            pace.pause(.3)
            return (pace.now() - from) / ((System.nanoTime() - before) / 1e9)
        }
        assertEquals(DEMO_SPEED, ran(simulatedOpener()), .1)
        assertEquals(1.0, ran(LinkOpener { null }), .1)
        val pace = paceFor(simulatedOpener())
        val before = System.nanoTime()
        pace.pause(.6)
        assertTrue("its waiting goes by the same clock", (System.nanoTime() - before) / 1e9 * DEMO_SPEED in 0.55..1.2)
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
