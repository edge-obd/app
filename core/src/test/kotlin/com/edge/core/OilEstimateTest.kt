package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SIMULATED drives. They show that the estimate behaves like oil, not that it is right: no car here gave a measured oil temperature. */
class OilEstimateTest {
    /** One reading a second, everything the same for [seconds]. */
    private fun OilEstimate.drive(from: Double, seconds: Int, coolant: (Double) -> Double, rpm: Double, manifold: Double, kmh: Double, outside: Double = 10.0): List<Double> =
        (0 until seconds).map { add(from + it, coolant(from + it), rpm, manifold, kmh, outside, outside + 10, 15.0, from + it)!! }

    @Test fun `cold start - it lags behind the coolant and ends close to it`() {
        val warming: (Double) -> Double = { minOf(85.0, 10 + it / 4) }
        val oil = OilEstimate().drive(0.0, 1800, warming, 1800.0, 60.0, 70.0)
        assertEquals(10.0, oil.first(), 1.0)
        assertTrue("${oil[300]} behind the coolant at 5 minutes", oil[300] < warming(300.0) - 10)
        assertTrue(oil.zipWithNext().all { (a, b) -> b >= a - .01 })
        assertEquals("some degrees above it", 94.0, oil.last(), 3.0)
    }

    @Test fun `hard work makes it hotter than the coolant, cruising brings it back`() {
        val one = OilEstimate()
        val cruise = one.drive(900.0, 1500, { 83.0 }, 2000.0, 70.0, 110.0).last()
        assertEquals(91.0, cruise, 1.5)
        val pulled = one.drive(2400.0, 60, { 90.0 }, 4500.0, 200.0, 130.0).last()
        assertTrue("$pulled after a minute of hard work", pulled in cruise + 5..cruise + 40)
        assertEquals(cruise, one.drive(2460.0, 1500, { 83.0 }, 2000.0, 70.0, 110.0).last(), .5)
    }

    @Test fun `recorded from the middle of a drive`() {
        assertEquals("just started, all cold", 12.0, OilEstimate.begin(14.0, 12.0, 0.0), .1)
        assertEquals("half an hour later", 88.0, OilEstimate.begin(88.0, 70.0, 1800.0), 2.0)
        assertTrue(OilEstimate.begin(71.0, 23.0, 315.0) in 35.0..55.0)
    }

    @Test fun `gaps and missing readings`() {
        val one = OilEstimate()
        assertNull("no idea how long it runs", one.add(0.0, 85.0, 800.0, 35.0, 0.0, 10.0, 20.0, 60.0, null))
        assertNull(one.add(1.0, null, 800.0, 35.0, 0.0, 10.0, 20.0, 60.0, 500.0))
        val before = one.add(2.0, 85.0, 800.0, 35.0, 0.0, 10.0, 20.0, 60.0, 500.0)!!
        assertEquals("a missed coolant reading", before, one.add(5.0, null, 800.0, 35.0, 0.0, 10.0, 20.0, 60.0, 503.0)!!, .001)
        assertNull("too long without coolant", one.add(30.0, null, 800.0, 35.0, 0.0, 10.0, 20.0, 60.0, 528.0))
        val after = one.add(302.0, 85.0, 800.0, 35.0, 0.0, 10.0, 20.0, 60.0, 5.0)!!
        assertTrue("five minutes without the car change little: $before to $after", after - before in 0.0..15.0)
        assertEquals("another day", 11.0, one.add(80_000.0, 12.0, 1200.0, 50.0, 0.0, 10.0, 12.0, 11.0, 0.0)!!, .1)
    }

    @Test fun `never outside what oil can be`() {
        for (rpm in listOf(700.0, 3000.0, 6300.0)) for (manifold in listOf(20.0, 100.0, 230.0)) for (kmh in listOf(0.0, 200.0)) for (outside in listOf(-30.0, 45.0)) {
            val last = OilEstimate().drive(0.0, 7200, { 95.0 }, rpm, manifold, kmh, outside).last()
            assertTrue("$last at $rpm rpm, $manifold kPa, $kmh km/h, $outside °C", last in 50.0..175.0)
        }
    }
}
