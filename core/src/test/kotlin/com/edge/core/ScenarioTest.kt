package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The short scenarios of the demo: each shows what its name says, nothing else goes wrong, and the car moves like a car. */
class ScenarioTest {
    private val cars = Cars.ALL.filter { it.ways.any { way -> way.wire is CanWire } }

    private class Run(car: CarProfile, one: Scenario) {
        val name = "${car.name}, ${one.name}"
        private val drive = DemoDrive(car, scenario = one.plot)
        val rows = (0..(one.seconds * 4).toInt()).map { it / 4.0 to drive.at(it / 4.0) }
        fun all(id: String) = rows.map { it.second[id] ?: 0.0 }
        fun longest(test: (Map<String, Double>) -> Boolean): Double {
            var best = 0; var now = 0
            for ((_, row) in rows) { if (test(row)) now++ else now = 0; best = maxOf(best, now) }
            return best / 4.0
        }
        fun trim() = { row: Map<String, Double> -> row.getValue("0106") + row.getValue("0107") }
    }

    @Test fun `each scenario shows its own trouble and no other`() {
        val wrong = ArrayList<String>()
        fun goal(what: String, ok: Boolean) { if (!ok) wrong += what }
        for (car in cars) for (one in Scenario.of(car)) {
            val r = Run(car, one)
            val trim = r.trim()
            val short = { row: Map<String, Double> -> 1 - row.getValue("0123") / row.getValue("2203DC") }
            val hot = one.name == "Coolant loss"
            goal("${r.name}: coolant ${r.all("0105").max()}", if (hot) r.longest { it.getValue("0105") > 108 } > 8 else r.all("0105").max() < 101)
            goal("${r.name}: trans ${r.all("221E1C").max()}", if (one.name == "Towing uphill") r.longest { it.getValue("221E1C") > 110 } > 8 else r.all("221E1C").max() < 104)
            if (one.name == "Stuck purge valve") {
                goal("${r.name}: yellow for ${r.longest { trim(it) > 10 }} s", r.longest { trim(it) > 10 } > 40)
                goal("${r.name}: red for ${r.longest { trim(it) > 20 }} s", r.longest { trim(it) > 20 } in 14.0..32.0)
            } else goal("${r.name}: trim ${r.rows.maxOf { trim(it.second) }}", r.longest { trim(it) > 10 } < 8)
            goal("${r.name}: volts ${r.all("0142").min()}", if (one.name == "Not charging") r.longest { it.getValue("0142") < 12.0 } > 30 else r.all("0142").min() > 12.5)
            goal("${r.name}: misses", (r.all("220345").last() > r.all("220345").first()) == (one.name in listOf("Coolant leak inside", "Worn plug or coil")))
            if (car.hasOwn) {
                val rail = r.longest { short(it) > .3 }
                goal("${r.name}: rail short for $rail s", if (one.name == "Weak fuel pump") rail > 8 else rail < 1)
                val gap = r.longest { it.getValue("220466") - it.getValue("22033E") > 27.6 }
                goal("${r.name}: boost short for $gap s", if (one.name == "Wastegate or leak") gap > 5 else gap < 3.5) // A turbo needs a moment.
                // What is to be seen on the dial: the fill far below the line, for long enough to notice.
                val far = r.longest { it.getValue("220466") > 160 && it.getValue("22033E") - 100 < .55 * (it.getValue("220466") - 100) }
                goal("${r.name}: far below the line for $far s", if (one.name == "Wastegate or leak") far >= 6 else far < 1.5)
                val low = r.longest { it.getValue("2203DC") > 7000 && short(it) > .33 }
                goal("${r.name}: rail far below the line for $low s", if (one.name == "Weak fuel pump") low >= 6 else low < 1)
                // While it changes gear it slips for a moment, as it should.
                val (some, much) = listOf(100, 200).map { limit -> r.longest { it.getValue("221E35") < 1000 && it.getValue("221E14") > limit } }
                goal("${r.name}: slips for $some s, far too much for $much s", if (one.name == "Transmission slips") some > 20 && much > 8 else some < 2)
            }
            if ("pull" in one.name) goal("${r.name}: boost ${r.all("010B").max()}", r.all("010B").max() > 150)
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun `it begins in the right gear and moves like a car`() {
        for (car in cars) for (one in Scenario.of(car)) {
            val r = Run(car, one)
            assertTrue(r.name, r.all("010C").all { it in 500.0..6500.0 })
            for ((a, b) in r.rows.zipWithNext()) assertTrue("${r.name} at ${a.first}: speed jumps", Math.abs(a.second.getValue("010D") - b.second.getValue("010D")) < 8)
            assertTrue("${r.name}: long enough to see and short enough to wait for", one.seconds in 30.0..60.0)
            assertTrue("${one.name}: ${one.look}", one.name.length <= 19 && one.look.length <= 36 && "\u2014" !in one.look)
        }
        assertEquals(11, Scenario.of(Cars.EDGE).size)
        assertTrue(Scenario.of(Cars.ANY).size >= 4)
    }

    @Test fun `sliding goes on and back, around the whole drive, and begins anew`() {
        val stage = DemoStage(Cars.EDGE)
        val sensors = listOf(Sensor("0105", "ECT (°C)", "Coolant", 1.0, false), Sensor("221E14", "TC_SLIPACT (1/min)", "Slip", 1.0, true), Sensor("0199", "NOBODY", "Nobody knows it", 1.0, false))
        val state = LiveState(Phase.RECORDING, sensors = sensors, latest = mapOf("0105" to 55.0), seconds = 300.0, tripId = "a")
        assertEquals("the drive as it is", state to false, stage.show(state, 0.0))
        stage.move(1)
        val (first, anew) = stage.show(state, 1.0)
        assertTrue(anew)
        assertEquals("Cold start", stage.scenario!!.name)
        assertEquals(setOf("0105", "221E14"), first.latest.keys)
        assertEquals(20.0, first.latest.getValue("0105"), .5)
        assertEquals(0.0, first.seconds, .0)
        val (later, again) = stage.show(state, 31.0)
        assertTrue(!again && later.latest.getValue("0105") > 50)
        assertTrue("it repeats", stage.show(state, 61.5).second)
        assertEquals("while it connects nothing is made up", LiveState(Phase.CONNECTING), stage.show(LiveState(Phase.CONNECTING), 62.0).first)
        stage.move(-1)
        assertEquals("back to the drive, with clean dials", state to true, stage.show(state, 63.0))
        assertEquals(state to false, stage.show(state, 64.0))
        stage.move(-1)
        assertEquals("Not charging", stage.scenario!!.name)
        repeat(stage.count) { stage.move(1) }
        assertEquals("all the way round", "Not charging", stage.scenario!!.name)
    }
}
