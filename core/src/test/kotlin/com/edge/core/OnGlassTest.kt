package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Test

class OnGlassTest {
    private val pages = listOf(TurnedPage(0, 720f, 1600f), TurnedPage(1, 1600f, 720f), TurnedPage(2, 720f, 1600f), TurnedPage(3, 1600f, 720f))

    @Test fun `every page of a phone has the same glass, and there and back is the same place`() {
        for (page in pages) {
            assertEquals(720f to 1600f, page.glass)
            for ((x, y) in listOf(0f to 0f, 100f to 700f, page.wide to page.high)) {
                val (gx, gy) = page.toGlass(x, y)
                assertEquals("$page", x to y, page.fromGlass(gx, gy))
                assert(gx in 0f..720f && gy in 0f..1600f)
            }
        }
    }

    /** With the top to the left the upper left corner of the glass is the lower left one of the page, and so on round. */
    @Test fun `the corner by the camera goes round with the phone`() {
        assertEquals(listOf(0f to 0f, 0f to 720f, 720f to 1600f, 1600f to 0f), pages.map { it.fromGlass(0f, 0f) })
    }

    @Test fun `a gauge begins as it stood on the glass and ends level at its place`() {
        for (before in pages) for (after in pages) if (before != after) {
            val old = before.level(200f, 300f, 400f)
            val rest = after.fromGlass(old.x, old.y).let { (x, y) -> after.level(x + 30, y, 200f) }
            val first = after.shift(rest, between(old, rest, 0f))
            assertEquals("$before $after", Shift(-30f, 0f, 2f, first.angle), first)
            // The page went by so many quarters to the left, so the gauge seems turned to the left by as many.
            assertEquals(0f, shortWay(first.angle, -90f * (after.turn - before.turn)) % 360f, .01f)
            assert(first.angle in -180f..180f)
            val last = after.shift(rest, between(old, rest, 1f))
            assertEquals(0f, last.x, .01f); assertEquals(1f, last.scale, .001f); assertEquals(0f, last.angle, .01f)
            // It goes one way, without a jump.
            val way = (0..10).map { after.shift(rest, between(old, rest, it / 10f)).angle }
            for ((a, b) in way.zipWithNext()) assert(kotlin.math.abs(b) < kotlin.math.abs(a) && kotlin.math.abs(shortWay(a, b)) < 19f) { "$way" }
        }
    }

    @Test fun `never more than half a turn`() {
        assertEquals(-90f, shortWay(0f, 270f), 0f)
        assertEquals(90f, shortWay(270f, 0f), 0f)
        assertEquals(0f, shortWay(90f, 450f), 0f)
    }
}
