package com.edge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dials as on the owner's phone, in dp. */
class SpotTest {
    /** Three dials left, right, left on a page of 360, each with a small one at the edge beside it. */
    private fun page(high: Float, side: Float, step: Float): List<Round> = (0..2).flatMap { i ->
        val y = step * i + side / 2
        listOf(Round(if (i % 2 == 0) 11 + side / 2 else 356 - side / 2, y, side / 2), Round(if (i % 2 == 0) 360f else 0f, y, 82f))
    }.also { assertTrue(it.maxOf { one -> one.y + one.radius } <= high + 1) }

    @Test fun `a warning touches no dial, with the buttons below and without`() {
        for ((high, side, step) in listOf(Triple(776f, 234f, 268f), Triple(680f, 232f, 220f))) {
            val dials = page(high, side, step)
            for (own in 0..2) for (wide in listOf(62f, 84f)) {
                val spot = spotFor(wide, 34f, dials[own * 2], dials - dials[own * 2], 360f, high)
                val free = dials.minOf { it.clear(spot.x, spot.y, wide * spot.scale, 34 * spot.scale) }
                println("page $high, dial $own, $wide wide: $spot, $free free")
                assertTrue("$own on $high: $free", free >= 4)
                assertTrue(spot.x - wide * spot.scale / 2 >= 0 && spot.x + wide * spot.scale / 2 <= 360 && spot.y + 17 * spot.scale <= high)
            }
        }
    }

    @Test fun `sideways a warning touches no dial either`() {
        for (width in listOf(686f, 708f)) {
            val place = Stagger(345f, width, Stagger.MOST_SIDEWAYS)
            val dials = (0..2).flatMap { i ->
                val x = place.step * i + place.side / 2
                // The last one is the trim, whose pointer reaches out of it.
                listOf(Round(x, if (i % 2 == 0) 11 + place.side / 2 else 356 - place.side / 2, place.side / 2 + if (i == 2) 11 else 0), Round(x, if (i % 2 == 0) 360f else 0f, 72f))
            }
            for (own in 0..2) for (wide in listOf(62f, 84f)) {
                val spot = spotFor(wide, 34f, dials[own * 2], dials - dials[own * 2], width, 360f)
                val free = dials.minOf { it.clear(spot.x, spot.y, wide * spot.scale, 34 * spot.scale) }
                println("sideways $width, dial $own of ${place.side}, $wide wide: $spot, $free free")
                assertTrue("$own on $width: $spot, $free", free >= 4)
                assertTrue("$spot", spot.x - wide * spot.scale / 2 >= 0 && spot.x + wide * spot.scale / 2 <= width && spot.y + 17 * spot.scale <= 360)
            }
        }
    }

    @Test fun `with room below it stands in the middle of its dial`() {
        val dials = page(776f, 234f, 268f)
        val spot = spotFor(62f, 34f, dials[0], dials.drop(1), 360f, 776f)
        assertEquals(dials[0].x, spot.x, 0f)
        assertEquals(1f, spot.scale, 0f)
    }
}
