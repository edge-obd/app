package com.edge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** All readings here are SIMULATED. */
class BoostMarksTest {
    @Test fun `the highest one stays`() {
        val marks = BoostMarks()
        repeat(60) { marks.add(-40.0) }
        assertNull("no boost yet", marks.most)
        for (boost in listOf(50.0, 100.0, null, 90.0, 0.0)) marks.add(boost)
        assertEquals(100.0, marks.most!!, 0.0)
    }

    /** The owner on 2026-12-27: the line is what is asked for, the fill what really is there. */
    @Test fun `the bar is what arrives, the line what the car asks for`() {
        val gauge = Guides.EDGE.gauges.boostAtTurbo
        assertEquals(9.0 to 16.0, Ring.asked(gauge, 16.0, 9.0, BOOST).let { it.value to it.target })
        assertEquals("not told what it asks for", 9.0 to null, Ring.asked(gauge, null, 9.0, BOOST).let { it.value to it.target })
        assertEquals("asked, nothing read: an empty bar", null to 16.0, Ring.asked(gauge, 16.0, null, BOOST).let { it.value to it.target })
    }
}
