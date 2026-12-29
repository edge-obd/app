package com.edge.app

import com.edge.core.Cars
import com.edge.core.LiveState
import com.edge.core.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphsTest {
    private val going = LiveState(Phase.RECORDING)

    @Test fun `every car shows nine to eleven readings`() {
        for (car in Cars.ALL) {
            val graphs = Guides.of(car).graphs
            assertTrue(car.name, graphs.sumOf { it.traces.size } in 9..11)
            assertEquals("the title is the key on the screen", graphs.size, graphs.map { it.title }.toSet().size)
        }
    }

    @Test fun `keeps the newest minutes, twice a second at most, and only while recording`() {
        val history = History(Graphs.EDGE, keepS = 60.0)
        for (i in 0..1000) history.add(going, DriveView(rpm = i.toDouble()), i * .2)
        val kept = history.all()
        assertEquals(200.0, kept.last().at, .7)
        assertTrue(kept.first().at >= kept.last().at - 60)
        assertTrue(kept.zipWithNext().all { (a, b) -> b.at - a.at >= History.EVERY_S })
        history.add(LiveState(Phase.WAITING), DriveView(), 300.0)
        assertEquals(kept.size, history.all().size)
    }

    @Test fun `what does not arrive stays empty`() {
        val history = History(Graphs.EDGE)
        history.add(going, DriveView(coolant = Reading(88.0)), 1.0)
        assertEquals(listOf(88.0) + List(10) { null }, history.all().single().values)
        assertNull(nearest(history.all(), 5.0))
        assertEquals(1.0, nearest(history.all(), 3.0)!!.at, 0.0)
    }

    @Test fun `the scale has round numbers around all values`() {
        for ((values, span) in listOf(listOf(82.0, 96.5) to 20.0, listOf(-3.2, 4.1) to 10.0, listOf(780.0, 5400.0) to 1000.0, listOf(4.9, 19.7) to 4.0, listOf(14.2) to 2.0, listOf(0.0) to 20.0, emptyList<Double>() to 10.0, listOf(-60.0, 125.0) to 40.0)) {
            val scale = Scale.of(values, span)
            assertTrue("$values", values.all { it >= scale.low && it <= scale.high })
            assertTrue("$values $span", scale.high - scale.low >= span - 1e-9)
            assertTrue("$values: ${scale.lines}", scale.lines.size in 3..6 && scale.lines.last() >= scale.high - 1e-6)
            assertTrue("nothing below zero that never is: $values", values.any { it < 0 } || scale.low >= 0)
        }
    }
}
