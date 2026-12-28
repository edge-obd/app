package com.edge.app

import com.edge.core.Cars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** All trips here are SIMULATED. */
class WearTest {
    /** Ten trips at [before], then five at [now]. */
    private fun part(metric: Metric, before: Double, now: Double, trips: Int = 15): PartWear {
        val all = List(trips) { n -> TripSummary("Edge_USB_%02d".format(n), null, 20.0, null, mapOf(metric to if (n < 10) before else now), null) }
        return wearOf(trendsOf(all)).single()
    }

    @Test fun `the bar is half full where a change begins to count`() {
        assertEquals(0f, part(Metric.RAIL_SHORT, 2.0, 2.0).share!!, 0f)
        val half = part(Metric.RAIL_SHORT, 2.0, 5.0)
        assertEquals(WearPart.PUMP, half.part)
        assertEquals(.5f, half.share!!, .001f)
        assertEquals(Level.WATCH, half.level)
        val far = part(Metric.RAIL_SHORT, 2.0, 12.0)
        assertEquals(1f, far.share!!, 0f)
        assertEquals(Level.OVER, far.level)
        assertEquals("lower voltage is worse", Level.WATCH, part(Metric.KEY_VOLTS, 12.6, 12.2).level)
        assertEquals("better is no wear", 0f, part(Metric.KEY_VOLTS, 12.2, 12.6).share!!, 0f)
        assertEquals("both ways away from zero", Level.WATCH, part(Metric.IDLE_TRIM, -1.0, -8.0).level)
    }

    @Test fun `too few trips say so`() {
        val young = part(Metric.VOLTS, 14.2, 14.2, trips = 3)
        assertNull(young.share)
        assertEquals("Learning", young.words)
        assertTrue(young.text, young.text.startsWith("3 trips so far"))
        assertEquals("Learning what is normal for your car", wearSummary(listOf(young)))
        assertTrue("nothing told, nothing shown", wearOf(emptyList()).isEmpty())
    }

    @Test fun `it never contradicts the EcoBoost check`() {
        for (car in Cars.ALL.filter { it.ecoBoost }) {
            val trips = demoTrips(car, 0)
            val trends = trendsOf(trips)
            val eco = ecoBoostCheck(car, trips, trends)
            val wear = wearOf(trends, eco)
            for (line in eco.filter { it.state < EcoState.FINE }) {
                val same = wear.firstOrNull { it.part.topic == line.topic } ?: continue
                assertTrue("${car.name}: ${line.topic}", same.level != Level.NONE)
                if (line.state == EcoState.LOOK) assertEquals("${car.name}: ${line.topic}", Level.OVER, same.level)
            }
            assertEquals("the most worn first", wear.map { it.share ?: -1f }.sortedDescending(), wear.map { it.share ?: -1f })
        }
        val edge = demoTrips(Cars.EDGE, 0).let { trendsOf(it) }
        assertEquals("the Edge tells about every part", WearPart.entries.toSet(), wearOf(edge).map { it.part }.toSet())
    }

    @Test fun `it promises no life and no date`() {
        val said = WearPart.entries.joinToString(" ") { "${it.title} ${it.shows} ${it.first}" }.lowercase()
        for (word in listOf("predict", "remaining", "will fail", "% left", "\u2014")) assertFalse(word, word in said)
    }
}
