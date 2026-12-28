package com.edge.app

import androidx.compose.ui.graphics.lerp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rings of the small dials. All drives here are SIMULATED. */
class PastTest {
    private fun Past.go(from: Int, to: Int, load: Double? = 60.0, warmth: Double? = 1.0, misses: Double? = 0.0): List<RingPart?> {
        var last = emptyList<RingPart?>()
        for (t in from until to) last = add(t.toDouble(), load, warmth, misses, 14.0, false)
        return last
    }

    @Test fun `it fills for half an hour and then the oldest goes`() {
        val past = Past()
        assertEquals("one part is 20 seconds", 1, past.go(0, 20).size)
        assertEquals(3, past.go(20, 60).size)
        assertEquals("ten minutes are a third", Past.PARTS / 3, past.go(60, 600).size)
        val full = past.go(600, 1800)
        assertEquals(Past.PARTS, full.size)
        val later = past.go(1800, 2400, load = 0.0)
        assertEquals(Past.PARTS, later.size)
        assertEquals("nothing to do in the last ten minutes", 30, later.count { it?.load == 0.0 })
        assertEquals("and are at the end", 0.0, later.last()!!.load!!, .0)
        assertEquals(60.0, later.first()!!.load!!, .0)
    }

    @Test fun `a gap stays a gap`() {
        val past = Past()
        past.go(0, 60)
        val after = past.go(200, 220)
        assertEquals(11, after.size)
        assertEquals("from second 60 to 200 nothing was read", 7, after.count { it == null })
        assertEquals("a car that says nothing", null, Past().go(0, 20, null, null, null).single()?.load)
        assertTrue("a day later", past.go(90_000, 90_001).let { ring -> ring.size == Past.PARTS && ring.count { it != null } == 1 })
    }

    @Test fun `misfires stand where they happened`() {
        val past = Past()
        past.go(0, 40, misses = 12.0)
        past.go(40, 50, misses = 15.0)
        val all = past.go(50, 100, misses = 15.0)
        assertEquals("the 12 are from the drive before", listOf(0, 0, 3, 0, 0), all.map { it!!.misses })
        assertEquals("the car began anew and counted 2", 2, past.go(100, 110, misses = 2.0).last()!!.misses)
    }

    @Test fun `work is a bar, nothing to do a dot, cold is blue and warm is white`() {
        val (stands, slow, fast, gap) = loadRing(listOf(RingPart(0.0, 0.0), RingPart(30.0, .5), RingPart(130.0, 1.0), null))
        assertEquals(0f, stands!!.height, 0f)
        assertEquals(COLD.copy(alpha = .55f), stands.colour)
        assertTrue(slow!!.height in .3f..<fast!!.height)
        assertEquals(lerp(COLD, WARM, .5f), slow.colour)
        assertEquals(1f, fast.height, 0f)
        assertEquals(WARM, fast.colour)
        assertNull(gap)
        assertTrue(missRing(listOf(RingPart(), RingPart(misses = 1), RingPart(misses = 40))).map { it!!.height }.let { (none, few, many) -> none == 0f && few > .6f && many == 1f })
        assertEquals(listOf(.75f, .08f), voltRing(listOf(RingPart(volts = 14.0), RingPart(volts = 10.0))).map { it!!.height })
    }

    @Test fun `the small dials are greyer and darker, but not their warnings`() {
        for (colour in listOf(COLD, WARM, ICE, Ink.text)) {
            val quiet = subdued(colour)
            fun light(c: androidx.compose.ui.graphics.Color) = .2126f * c.red + .7152f * c.green + .0722f * c.blue
            fun spread(c: androidx.compose.ui.graphics.Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
            assertEquals(.7f, light(quiet) / light(colour), .02f)
            assertTrue(spread(quiet) < .4f * spread(colour) + .01f)
        }
        assertEquals("half see-through stays so", .5f, subdued(ICE.copy(alpha = .5f)).alpha, .01f)
        assertEquals(Ink.watch, subdued(Ink.watch))
        assertEquals(Ink.over, subdued(Ink.over))
    }

    /** The owner on 2026-12-27: filled with lines to half the height if normal. On 2026-12-28: none is shown as none. */
    @Test fun `a cylinder's bar is half full when all is normal`() {
        assertEquals("none is none", 0f, missBar(0, 6, Level.NONE)!!, 0f)
        assertTrue(missBar(1, 6, Level.NONE)!! in 0.5f..0.55f)
        assertNull("nothing known, nothing shown", missBar(null, 0, Level.NONE))
        val worst = missBar(6, 6, Level.NONE)!!
        assertTrue("the one that misses most still shows", worst > .55f && worst <= .7f && missBar(500, 500, Level.NONE)!! <= .701f)
        assertTrue(missBar(14, 14, Level.WATCH)!! > .8f && missBar(19, 19, Level.OVER) == 1f)
    }
}
