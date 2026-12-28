package com.edge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pressures are typical ones of the recorded drives of the 2017 Edge. */
class SystemLoadTest {
    private fun edge(rpm: Double, manifold: Double, slip: Double = 0.0) = systemLoad(rpm, manifold, 36.0, slip, true)!!

    @Test fun `idle is little, the highway a third, a full pull everything`() {
        assertEquals(8.7, edge(757.0, 47.0), .1)
        assertEquals(29.2, edge(1822.0, 87.0), .1)
        assertEquals(100.0, edge(5200.0, 226.0), 0.0)
        assertEquals("coasting", 0.0, edge(1500.0, 23.0), 0.0)
    }

    @Test fun `pulling away works the transmission harder than the engine alone`() {
        val alone = edge(1700.0, 110.0)
        val away = edge(1700.0, 110.0, slip = 1500.0)
        assertTrue("$alone $away", away > 1.6 * alone && away <= 1.9 * alone)
        assertEquals("a little slip changes nothing", alone, edge(1700.0, 110.0, slip = 60.0), .001)
        assertEquals("pushed by the car", alone, edge(1700.0, 110.0, slip = -40.0), .001)
        assertEquals("never more than all of it", 100.0, edge(2500.0, 200.0, slip = 2400.0), 0.0)
    }

    /** MEASURED on 2026-12-28 after a cold night: 86 kPa, 1212 turns, spark at -15.5 while the car stood. The force was that of a fast idle. */
    @Test fun `a cold start that heats the catalyst is no hard work`() {
        fun cold(spark: Double?, stands: Boolean) = systemLoad(1212.0, 86.0, 36.0, 0.0, true, spark, stands)!!
        assertEquals(28.7, cold(null, true), .1)
        assertEquals(13.1, cold(-15.5, true), .1)
        assertEquals("on the road nothing is taken off", 28.7, cold(-15.5, false), .1)
        assertEquals("an early spark adds nothing", 28.7, cold(20.0, true), .1)
        assertTrue(cold(-60.0, true) >= 11)
    }

    @Test fun `other cars, a missing reading, an engine that stands`() {
        assertEquals(36.0, systemLoad(750.0, 47.0, 36.0, null, false)!!, 0.0)
        assertEquals("the Edge without its pressure", 36.0, systemLoad(750.0, null, 36.0, null, true)!!, 0.0)
        assertNull(systemLoad(750.0, null, null, null, true))
        assertNull(systemLoad(null, 47.0, 36.0, 0.0, true))
        assertEquals("the manifold has outside air in it then", 0.0, systemLoad(0.0, 100.0, 0.0, null, true)!!, 0.0)
    }
}
