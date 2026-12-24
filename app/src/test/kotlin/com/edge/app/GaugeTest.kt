package com.edge.app

import com.edge.core.Cars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GaugeTest {
    private fun zones(gauge: Gauge, vararg values: Double) = values.map { gauge.band(it).zone }

    @Test fun zonesFollowTheLimits() {
        assertEquals(listOf(Zone.COLD, Zone.GOOD, Zone.GOOD, Zone.WATCH, Zone.WATCH, Zone.BAD), zones(Guides.EDGE.gauges.coolant, 20.0, 90.0, 101.9, 102.1, 107.9, 108.0))
        assertEquals(listOf(Zone.COLD, Zone.GOOD, Zone.WATCH, Zone.BAD), zones(Guides.EDGE.gauges.trans, 60.0, 95.9, 96.0, 105.0))
        assertEquals(listOf(Zone.BAD, Zone.WATCH, Zone.GOOD), zones(Guides.EDGE.gauges.volts, 9.9, 12.3, 14.2))
        assertEquals(listOf(Zone.BAD, Zone.WATCH, Zone.GOOD, Zone.GOOD, Zone.WATCH, Zone.BAD), zones(Guides.EDGE.gauges.trim, -16.0, -14.0, -4.0, 4.0, 14.0, 16.0))
    }

    @Test fun whatHasNoLimitIsNotGreen() {
        assertEquals(listOf(Zone.NONE), zones(Guides.EDGE.gauges.volts, 15.5))
        assertEquals(listOf(Zone.NONE, Zone.NONE), zones(Guides.EDGE.gauges.boostAtTurbo, 1.0, 22.0))
        assertEquals(listOf(Zone.NONE, Zone.NONE), zones(Guides.EDGE.gauges.boostInManifold, -9.0, 22.0))
        assertEquals(listOf(Zone.NONE, Zone.NONE), zones(Guides.EDGE.gauges.rail, .4, 2.94))
    }

    @Test fun everyCarHasItsOwnFullRowsOfDials() {
        for (car in Cars.ALL) {
            val guide = Guides.of(car)
            assertEquals(car.name, 0, guide.dials.size % 2)
            assertEquals("${car.name}: no dial twice", guide.dials.size, guide.dials.distinct().size)
            assertEquals("${car.name}: boost only with a turbo", guide.turbo, Show.BOOST in guide.dials)
            assertEquals("${car.name}: gears only where they are known", guide.gearbox != null, Show.GEAR in guide.dials)
        }
        // The owner wants these next to each other: in one row with two dials to a row and with three. Slip is right below the transmission.
        fun together(car: com.edge.core.CarProfile, a: Show, b: Show) {
            val (one, two) = Guides.of(car).dials.run { indexOf(a) to indexOf(b) }
            assertTrue("${car.name}: $a, $b", two == one + 1 && one / 2 == two / 2 && one / 3 == two / 3)
        }
        together(Cars.EDGE, Show.COOLANT, Show.TRANSMISSION)
        together(Cars.RAV4, Show.COOLANT, Show.TRANSMISSION)
        together(Cars.EDGE, Show.FUEL_RAIL, Show.FUEL_TRIM)
        for (car in listOf(Cars.EDGE, Cars.RAV4)) assertEquals(2, Guides.of(car).dials.run { indexOf(Show.CONVERTER_SLIP) - indexOf(Show.TRANSMISSION) })
        assertEquals(3, listOf(Cars.EDGE, Cars.RAV4, Cars.SAAB).map { Guides.of(it).dials }.distinct().size)
    }

    @Test fun theNeedleStopsAtTheEnds() {
        assertEquals(0f, Guides.EDGE.gauges.coolant.fraction(-30.0), 0f)
        assertEquals(1f, Guides.EDGE.gauges.coolant.fraction(300.0), 0f)
        assertEquals(.5f, Guides.EDGE.gauges.trim.fraction(0.0), 1e-6f)
        assertEquals("past the end counts as the last zone", Zone.BAD, Guides.EDGE.gauges.coolant.band(300.0).zone)
    }

    private val picture = 1_000_000_000L / 60

    @Test fun `the needle starts softly and comes to rest on the reading without passing it`() {
        val glide = Glide(.2f).apply { aim(.8f, 1) }
        var now = 1L
        val way = mutableListOf(glide.at)
        while (!glide.still) { glide.frame(now); way += glide.at; now += picture; assertTrue("comes to rest", way.size < 200) }
        assertEquals(.8f, glide.at)
        assertTrue("never back, never past", way.zipWithNext().all { (a, b) -> b >= a } && way.all { it <= .8f })
        val steps = way.zipWithNext { a, b -> b - a }
        assertTrue("no jump: at most 2 % of the scale in one picture", steps.max() < .02f)
        assertTrue("the first step is a small one", steps.first() < steps.max() / 3)
        assertTrue("most of the way in half a second", way[30] > .2f + .6f * .7f)
    }

    @Test fun `a new reading on the way does not make the needle stop or jerk`() {
        val glide = Glide(0f)
        var now = 1L
        val way = mutableListOf(0f)
        // Twice a second, as from the car, always a bit more.
        for (picture in 0 until 300) {
            if (picture % 30 == 0) glide.aim(glide.goal + .08f, now)
            glide.frame(now); now += this.picture; way += glide.at
        }
        val steps = way.zipWithNext { a, b -> b - a }.drop(60)
        assertTrue("always moving", steps.all { it > .0008f })
        assertTrue("no jerk from one picture to the next", steps.zipWithNext { a, b -> kotlin.math.abs(b - a) }.max() < .0008f)
    }

    @Test fun `a reading that comes every five seconds still moves the needle without long stops`() {
        val glide = Glide(0f)
        var now = 1L
        var standing = 0
        for (picture in 0 until 1800) {
            if (picture % 300 == 0) glide.aim(glide.goal + .15f, now)
            val before = glide.at
            glide.frame(now); now += this.picture
            if (picture >= 600 && glide.at - before < .00002f) standing++
        }
        assertTrue("standing in $standing of 1200 pictures", standing < 400)
    }

    @Test fun `a late picture shows the needle where it would have been anyway`() {
        val often = Glide(.1f).apply { aim(.9f, 1) }
        repeat(24) { often.step(1 / 60f) }
        val once = Glide(.1f).apply { aim(.9f, 1); step(24 / 60f) }
        assertEquals(often.at, once.at, .0005f)
    }

    /** What the wheels show when they stand still. */
    private fun read(wheels: Wheels) = wheels.plain ?: wheels.all.filter { it.there.at == 1f }.reversed().joinToString("") { it.mark?.toString() ?: (if (change(it.turn.at) > .5f) it.digit else it.before).toString() }

    @Test fun `the wheels always come to rest on the number that was sent`() {
        val wheels = Wheels("--")
        assertEquals("--", read(wheels))
        var now = 1L
        val chance = kotlin.random.Random(3)
        val sent = listOf("0", "9", "10", "99", "100", "99", "-0.8", "+0.8", "+12.5", "--", "17.9", "18.0", "6950", "700") + List(300) { show(chance.nextDouble(-200.0, 7000.0), chance.nextInt(2)) }
        for (text in sent) {
            wheels.show(text, now)
            var pictures = 0
            while (!wheels.still) { wheels.all.forEach { it.frame(now) }; now += picture; assertTrue(text, pictures++ < 120) }
            assertEquals(text, read(wheels))
        }
        // The next number comes while the wheels still turn.
        for (text in sent) { wheels.show(text, now); repeat(5) { wheels.all.forEach { it.frame(now) }; now += picture } }
        while (!wheels.still) { wheels.all.forEach { it.frame(now) }; now += picture }
        assertEquals(sent.last(), read(wheels))
    }

    @Test fun `a wheel turns the short way`() {
        val wheels = Wheels("9")
        val wheel = wheels.all[0]
        wheels.show("0", 1)
        assertTrue(wheel.up)
        assertEquals("goes straight there", 9 to 0, wheel.before to wheel.digit)
        // Hardly begun, so the 9 is still what is seen, and 8 is below it.
        wheels.show("8", 2)
        assertFalse(wheel.up)
        assertEquals(9 to 8, wheel.before to wheel.digit)
        assertEquals(0f, change(.1f), 0f)
        assertEquals(.5f, change(.5f), .001f)
        assertEquals(1f, change(.9f), 0f)
    }

    @Test fun `past a limit the green part of the bar goes dark`() {
        val g = Guides.EDGE.gauges
        fun past(gauge: Gauge, value: Double) = gauge.pastLimit(gauge.fraction(value))
        for (fine in listOf(30.0, 86.0, 101.0)) assertFalse("$fine", past(g.coolant, fine))
        assertTrue(past(g.coolant, 104.0))
        assertFalse(past(g.trans, 90.0))
        assertTrue(past(g.trans, 98.0) && past(g.trans, 110.0) && past(g.trans, 130.0))
        assertFalse(past(g.trim, -3.0))
        assertTrue(past(g.trim, -9.0) && past(g.trim, 13.0))
        assertFalse("the needle rests", g.coolant.pastLimit(-.1f))
        assertFalse("no limits", past(g.rail, 3.5))
        assertFalse("an open converter slips on purpose", past(g.slip, 900.0))
        assertTrue("a locked one must not", past(g.slipFault, 150.0) && past(g.slipFault, 900.0) && past(g.slipFault, -150.0))
        assertFalse(past(g.slipFault, 20.0))
        assertEquals("one needle for both", g.slip.fraction(300.0), g.slipFault.fraction(300.0), 0f)
    }

    @Test fun `the light on the slip dial never jumps`() {
        val g = Guides.EDGE.gauges.slip
        fun gone(rpm: Double) = g.beyondGreen(g.fraction(rpm))
        assertEquals(0f, gone(17.0), 0f)
        assertEquals("half and half at the end of the green", .5f, gone(100.0), .001f)
        assertEquals(.5f, gone(-100.0), .001f)
        assertEquals(1f, gone(480.0), 0f)
        // Around 100 rpm the demo and the real rides go to and fro all the time.
        for (rpm in -200..995) assertTrue("$rpm", kotlin.math.abs(gone(rpm + 5.0) - gone(rpm.toDouble())) < .12f)
        assertTrue("yellow and red only once it slips while it should hold", g.bands.none { it.zone == Zone.WATCH || it.zone == Zone.BAD })
    }

    @Test fun `the bar is brightest where the reading is expected`() {
        assertEquals(1f, nearness(.5f, .4f, .6f), 0f)
        val fall = (60..100).map { nearness(it / 100f, .4f, .6f) }
        assertTrue(fall.zipWithNext().all { (a, b) -> b < a } && fall.last() < .01f)
        val colours = tints(Guides.EDGE.gauges.coolant, true)
        assertEquals(colourOf(Zone.COLD), colours.first())
        assertEquals(colourOf(Zone.BAD), colours.last())
        assertEquals(colourOf(Zone.GOOD), colours[(Guides.EDGE.gauges.coolant.fraction(86.0) * 48).toInt()])
        assertEquals("without limits one colour", 1, tints(Guides.EDGE.gauges.rail, false).distinct().size)
    }

    @Test fun `what is expected follows the warm-up, the target and the engine`() {
        val warm = WarmUp(82.0..98.0, WarmUp.COOLANT)
        assertEquals(null, warm.usual(0.0, null))
        assertEquals(48.0..48.0, warm.usual(10.0, 48.0))
        // MEASURED on 2026-12-23: 48 degrees, two minutes later 70.
        val later = warm.usual(130.0, 60.0)!!
        assertTrue("$later", 70.0 in later)
        val end = warm.usual(3000.0, 90.0)!!
        assertEquals(82.0, end.start, .1); assertEquals(98.0, end.endInclusive, .1)
        val hot = WarmUp(82.0..98.0, WarmUp.COOLANT)
        assertEquals("a warm start is not expected to cool down first", 82.0..90.0, hot.usual(0.0, 90.0))
        assertEquals("in PSI, like the dial", 17.5, expected(Show.BOOST, DriveView(boostTarget = 120.658))!!.start, .001)
        assertEquals("no target, nothing expected", null, expected(Show.BOOST, DriveView(boost = 40.0)))
        assertEquals(2.9, expected(Show.FUEL_RAIL, DriveView(railTarget = Reading(20000.0)))!!.start, .01)
        assertEquals(650.0..900.0, expected(Show.ENGINE_SPEED, DriveView(engineRunning = true, speed = 0.0)))
        assertEquals(null, expected(Show.ENGINE_SPEED, DriveView(engineRunning = true)))
        assertEquals(12.4..12.9, expected(Show.BATTERY, DriveView()))
        for (car in Cars.ALL) for (what in Guides.of(car).dials) expected(what, DriveView())
    }

    @Test fun `the screen gets the last reading, but not every one`() = kotlinx.coroutines.runBlocking {
        val news = kotlinx.coroutines.flow.flow { for (i in 1..60) { emit(i); kotlinx.coroutines.delay(10) } }
        val seen = mutableListOf<Int>()
        calm(news).collect { seen += it }
        assertTrue("$seen", seen.size in 2..5)
        assertEquals(60, seen.last())
    }
}
