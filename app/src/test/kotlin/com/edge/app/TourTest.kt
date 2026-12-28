package com.edge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words and the made-up readings of the tour. */
class TourTest {
    private fun worst(d: DriveView) = (listOf(d.coolantLevel, d.transLevel, d.slipLevel, d.trimLevel, d.voltsLevel) + d.misfireLevels).max()

    @Test fun `several slides for each gauge, in words that promise nothing`() {
        assertEquals("each gauge once", TOUR.size, TOUR.map { it.name }.distinct().size)
        for (stop in TOUR) {
            assertTrue(stop.name, stop.slides.size in 4..7)
            assertEquals("${stop.name}: each slide once", stop.slides.size, stop.slides.map { it.head }.distinct().size)
        }
        for (stop in LEAVES) {
            val slide = stop.slide
            assertTrue("${slide.head}: ${slide.words}", slide.words.split(" ", "\n").size in 14..58 && slide.head.length <= 32)
            assertTrue("${slide.head}: time to read", slide.seconds in 7f..23f)
            val said = "${slide.head} ${slide.words}".lowercase()
            for (word in listOf("predict", "detect", "diagnos", "guarantee", "\u2014", "–")) assertFalse("${slide.head} says $word", word in said)
        }
        for (stop in TOUR.drop(1)) for (head in listOf("Where the numbers come from", "Its levels")) assertTrue("${stop.name}: $head", stop.slides.any { it.head == head })
        assertEquals(TOUR.sumOf { it.slides.size }, LEAVES.size)
    }

    @Test fun `what is said to be normal looks normal, and every slide moves`() {
        for (leaf in LEAVES) {
            val name = "${leaf.gauge.name}, ${leaf.slide.head}"
            assertFalse("$name does not move", leaf.slide.view(0f) == leaf.slide.view(1f))
            if (leaf.slide.head == "What is normal") for (i in 0..100) assertEquals(name, Level.NONE, worst(leaf.slide.view(i / 100f)))
            if (leaf.slide.head == "Its levels") assertEquals(name, leaf.gauge.name in listOf("Boost", "Load"), worst(leaf.slide.view(1f)) == Level.NONE)
        }
        val yellow = TOUR[0].slides.first { "Yellow" in it.head }.view
        assertEquals(Level.WATCH, worst(yellow(1f)))
        assertEquals(Level.OVER, worst(TOUR[0].slides.first { "Red" in it.head }.view(1f)))
    }

    @Test fun `what can warn starts calm and ends with its warning`() {
        for (name in listOf("Colors", "Slip", "Fuel", "Misfires", "Battery")) {
            val stop = TOUR.first { it.name == name }
            assertEquals(name, Level.NONE, worst(stop.view(0f)))
            assertTrue(name, worst(stop.view(1f)) != Level.NONE)
            assertTrue("$name goes through yellow", (0..100).any { worst(stop.view(it / 100f)) == Level.WATCH })
        }
        val boost = TOUR.first { it.name == "Boost" }.view(1f)
        assertTrue("it stays short", boost.boost!! < boost.boostTarget!! * .7)
        for (stop in TOUR) assertFalse("${stop.name} moves", stop.view(0f) == stop.view(1f))
    }
}
