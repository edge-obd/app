package com.edge.app

import com.edge.core.Cars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GaugeTest {
    private fun zones(gauge: Gauge, vararg values: Double) = values.map { gauge.band(it).zone }

    @Test fun zonesFollowTheLimits() {
        assertEquals(listOf(Zone.COLD, Zone.GOOD, Zone.GOOD, Zone.WATCH, Zone.WATCH, Zone.BAD), zones(Guides.EDGE.gauges.coolant, 20.0, 90.0, 101.9, 102.1, 107.9, 108.0))
        assertEquals(listOf(Zone.COLD, Zone.GOOD, Zone.WATCH, Zone.BAD), zones(Guides.EDGE.gauges.trans, 60.0, 103.9, 104.0, 110.0))
        assertEquals(listOf(Zone.BAD, Zone.WATCH, Zone.GOOD), zones(Guides.EDGE.gauges.volts, 9.9, 11.9, 14.2))
        assertEquals(listOf(Zone.BAD, Zone.WATCH, Zone.GOOD, Zone.GOOD, Zone.WATCH, Zone.BAD), zones(Guides.EDGE.gauges.trim, -21.0, -14.0, -9.0, 9.0, 14.0, 21.0))
    }

    @Test fun whatHasNoLimitIsNotGreen() {
        assertEquals(listOf(Zone.NONE), zones(Guides.EDGE.gauges.volts, 15.5))
        assertEquals(listOf(Zone.NONE, Zone.NONE), zones(Guides.EDGE.gauges.boostAtTurbo, 1.0, 22.0))
        assertEquals(listOf(Zone.NONE, Zone.NONE), zones(Guides.EDGE.gauges.boostInManifold, -9.0, 22.0))
        assertEquals(listOf(Zone.NONE, Zone.NONE), zones(Guides.EDGE.gauges.rail, .4, 2.94))
    }

    @Test fun threeDialsUprightAreLargeAndTouchNothing() {
        for ((width, height) in listOf(352f to 720f, 352f to 686f, 352f to 560f, 403f to 830f, 312f to 500f, 600f to 640f)) {
            val place = Stagger(width, height)
            val aside = width - place.side
            val name = "$width x $height: ${place.side}, ${place.step}"
            assertTrue(name, kotlin.math.hypot(aside, place.step) >= place.side + Stagger.GAP - 1)
            assertTrue("$name: clear of the one two above", 2 * place.step >= place.side + Stagger.GAP - 1)
            assertTrue("$name: inside", 2 * place.step + place.side <= height + 1)
        }
        // With room for a pointer on both sides they are as large as before.
        for ((width, height) in listOf(352f to 752f, 352f to 712f, 403f to 830f, 312f to 540f)) {
            val place = upright(width, height)
            assertEquals("$width", Stagger(width - 7, height).side, place.side, 3f)
            assertTrue("$width x $height", kotlin.math.hypot(width - 14 - place.side, place.step) >= place.side + Stagger.GAP - 1 && 2 * place.step + place.side <= height + 1)
        }
        // Sideways the same is laid on its side. In one row they were 218 wide on the owner's phone.
        val sideways = Stagger(345f, 686f, Stagger.MOST_SIDEWAYS)
        assertTrue("${sideways.side}", sideways.side > 236 && 2 * sideways.step + sideways.side <= 687)
        // On the owner's phone two to a row are 172 wide.
        assertTrue("${Stagger(352f, 720f).side}", Stagger(352f, 720f).side > 220)
    }

    @Test fun everyCarHasItsOwnFullRowsOfDials() {
        for (car in Cars.ALL) {
            val guide = Guides.of(car)
            assertTrue(car.name, guide.dials.size % 2 == 0 || guide.dials.size == 3)
            assertEquals("${car.name}: no dial twice", guide.dials.size, guide.dials.distinct().size)
            // Three have their warnings beside them when upright, and those are known only for shared dials.
            if (guide.dials.size == 3) assertTrue(car.name, guide.dials.all { it.parts.isNotEmpty() })
            assertEquals("${car.name}: boost only with a turbo", guide.turbo, guide.shows(Show.BOOST))
            assertEquals("${car.name}: gears only where they are known", guide.gearbox != null, guide.shows(Show.GEAR))
        }
        // The owner wants these next to each other: in one row with two dials to a row and with three. Slip is right below the transmission.
        fun together(car: com.edge.core.CarProfile, a: Show, b: Show) {
            val (one, two) = Guides.of(car).dials.run { indexOf(a) to indexOf(b) }
            assertTrue("${car.name}: $a, $b", two == one + 1 && one / 2 == two / 2 && one / 3 == two / 3)
        }
        together(Cars.RAV4, Show.COOLANT, Show.TRANSMISSION)
        // On the Edge they share a dial: three, sideways and upright, and nothing the six dials showed is gone.
        assertEquals(listOf(Show.TEMPERATURES, Show.SLIP_AND_BOOST, Show.FUEL), Guides.EDGE.dials)
        for (what in listOf(Show.COOLANT, Show.TRANSMISSION, Show.BOOST, Show.CONVERTER_SLIP, Show.FUEL_RAIL, Show.FUEL_TRIM)) assertTrue("$what", Guides.EDGE.shows(what))
        assertEquals(2, Guides.RAV4.dials.run { indexOf(Show.CONVERTER_SLIP) - indexOf(Show.TRANSMISSION) })
        assertEquals(3, listOf(Cars.EDGE, Cars.RAV4, Cars.SAAB).map { Guides.of(it).dials }.distinct().size)
    }

    @Test fun everyCarHasAGuideOfItsOwn() {
        for (car in Cars.ALL) assertTrue(car.name, Guides.of(car).car === car)
        for (car in Cars.ALL.filter { it.ecoBoost }) {
            val guide = Guides.of(car)
            assertTrue(car.name, guide.turbo && guide.shows(Show.BOOST) && guide.shows(Show.FUEL_RAIL) && guide.misfires)
            assertEquals("${car.name}: only what it tells", car.hasOwn, guide.shows(Show.TRANSMISSION) && guide.shows(Show.CONVERTER_SLIP))
            assertEquals(car.name, car.cylinders == 6, guide.twoBanks)
            for (sign in listOf(Sign.COOLANT_HOT, Sign.COOLANT_COLD, Sign.VOLTS_LOW, Sign.VOLTS_HIGH, Sign.LEAN, Sign.LEAN_AT_IDLE, Sign.LEAN_IN_BOOST, Sign.RICH)) assertTrue("${car.name}: $sign", guide.partsFor(sign) != null)
            assertTrue("${car.name}: level cold first", guide.partsFor(Sign.COOLANT_HOT)!!.startsWith("coolant level first, engine cold"))
        }
        assertEquals("the same car, the same dials", Guides.EDGE.dials to Guides.EDGE.graphs, Guides.of(Cars.EDGE20).run { dials to graphs })
        assertTrue(Guides.of(Cars.EDGE20).ownReadings)
    }

    @Test fun oneDashForEachCylinder() {
        for ((car, count) in listOf(Cars.EDGE to 4, Cars.EDGE20 to 4, Cars.ECO10 to 3, Cars.ECO15T3 to 3, Cars.ECO20 to 4, Cars.ECO27 to 6, Cars.ECO35 to 6)) {
            val counts = List(count) { it }
            val levels = List(count) { if (it == count - 1) Level.OVER else Level.NONE }
            val all = extras(Runner.Live(car = car, drive = DriveView(misfires = Reading(9.0), misfiresBy = counts, misfireLevels = levels)))
            assertEquals("battery, misfires, trip", 3, all.size)
            assertEquals(car.name, count, all[1].bars.size)
            assertEquals("it never says more", "Misfires", all[1].name)
            assertEquals(levels, all[1].levels)
            assertEquals("the number too", Ink.over, all[1].colour)
        }
        fun battery(volts: Double?, fine: Boolean) = extras(Runner.Live(drive = DriveView(volts = volts, voltsFine = fine)))[0]
        assertEquals("14" to ".23 V", battery(14.231, true).split)
        assertEquals("14.23 V", battery(14.231, true).value)
        assertEquals("an adapter gives tenths", "12" to ".6 V", battery(12.6, false).split)
        assertNull(battery(null, false).split)
        assertEquals("engine and transmission together", "42 %", extras(Runner.Live(drive = DriveView(load = 42.3)))[2].value)
        assertEquals("42" to "%", extras(Runner.Live(drive = DriveView(load = 42.3)))[2].unit)
        assertTrue("the Edge says how full its battery is", extras(Runner.Live(car = Cars.EDGE))[0].cell)
        assertFalse("another car does not", extras(Runner.Live(car = Cars.ECO20))[0].cell)
        assertEquals("a car that does not count them", "Intake air", extras(Runner.Live(car = Cars.SEBRING))[1].name)
    }

    @Test fun `the words name the bank that is further off`() {
        val one = DriveView(trimShort = 12.0, trimLong = 0.0, trimBank2 = 2.0, trimLevel = Level.WATCH)
        assertFalse(one.bank2Leads)
        assertTrue(one.copy(trimBank2 = -14.0).bank2Leads)
        assertFalse("nothing is wrong", one.copy(trimBank2 = -14.0, trimLevel = Level.NONE).bank2Leads)
        assertFalse("one bank only", one.copy(trimBank2 = null).bank2Leads)
    }

    @Test fun `the shared temperature dial follows the one nearer to trouble and only speaks up then`() {
        val calm = DriveView(coolant = Reading(90.0), trans = Reading(88.0), coolantUsual = 82.0..98.0, transUsual = 80.0..100.0)
        assertFalse(calm.transLeads)
        assertEquals("no words when all is well", "", temperatureWarning(calm))
        assertEquals(calm.coolantUsual, expected(Show.TEMPERATURES, calm))
        assertEquals("boost has the needle", 10.0, expected(Show.SLIP_AND_BOOST, DriveView(boostTarget = 68.94757, slip = Reading(8.0)))!!.start, .001)
        val hot = calm.copy(trans = Reading(111.0), transLevel = Level.OVER, coolantLevel = Level.WATCH)
        assertTrue(hot.transLeads)
        assertEquals("Trans HOT", temperatureWarning(hot))
        assertEquals(calm.transUsual, expected(Show.TEMPERATURES, hot))
        assertEquals("the same, the coolant leads", "Coolant HOT", temperatureWarning(hot.copy(coolantLevel = Level.OVER)))
        assertEquals("Coolant WATCH", temperatureWarning(calm.copy(coolantLevel = Level.WATCH)))
        for (gauges in Guides.EDGE.gauges.run { listOf(coolant to trans) }) assertEquals("one scale", gauges.first.from to gauges.first.to, gauges.second.from to gauges.second.to)
    }

    @Test fun theNeedleStopsAtTheEnds() {
        assertEquals(0f, Guides.EDGE.gauges.coolant.fraction(-30.0), 0f)
        Guides.EDGE.gauges.coolant.let { dial ->
            assertTrue("the air on a cold day is on the scale", dial.fraction(5.0) in .05f..0.15f)
            assertEquals("normal is at the top", .5f, dial.fraction(90.0), .001f)
            assertEquals("the green lies around it", .5f, (dial.fraction(70.0) + dial.fraction(102.0)) / 2, .08f)
            assertEquals("the same place in °F", dial.fraction(5.0), dial.inFahrenheit.fraction(41.0), .001f)
            assertEquals("the transmission lies on the same scale", dial.fraction(88.0), Guides.EDGE.gauges.trans.fraction(88.0), .001f)
        }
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
        assertTrue("no jump: at most 2.5 % of the scale in one picture", steps.max() < .025f)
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

    /** The owner on 2026-12-27: not as smooth as I like it. The readings come every 0.7 s, never on the dot, and the needle ran and waited. */
    @Test fun `between the readings the needle keeps its speed`() {
        val glide = Glide(0f)
        var now = 1L
        var next = 0.0
        var n = 0
        val way = mutableListOf(0f)
        for (picture in 0 until 270) {
            val time = picture / 60.0
            if (time >= next) { glide.aim((.18 * time).toFloat(), now); next += .7 * (1 + .15 * kotlin.math.sin(2.1 * n++)) }
            glide.frame(now); now += this.picture; way += glide.at
        }
        val steps = way.zipWithNext { a, b -> b - a }.drop(120)
        assertTrue("slowest ${steps.min()}, fastest ${steps.max()}", steps.min() > .5f * steps.max())
        assertTrue("not far behind the car: ${way.last()}", way.last() > .18f * (4.5f - 1.4f))
    }

    @Test fun `a reading that comes every five seconds still moves the needle without long stops`() {
        val glide = Glide(0f)
        var now = 1L
        var standing = 0
        for (picture in 0 until 1800) {
            if (picture % 300 == 0) glide.aim(glide.goal + .03f, now) // As a temperature does.
            val before = glide.at
            glide.frame(now); now += this.picture
            if (picture >= 600 && glide.at - before < .000005f) standing++
        }
        assertTrue("standing in $standing of 1200 pictures", standing < 500)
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
        assertFalse(past(g.trans, 99.5))
        assertTrue(past(g.trans, 105.0) && past(g.trans, 112.0) && past(g.trans, 130.0))
        assertFalse(past(g.trim, -9.0))
        assertTrue(past(g.trim, -11.0) && past(g.trim, 13.0))
        assertFalse("the needle rests", g.coolant.pastLimit(-.1f))
        val yellow = g.trim.fraction(11.0)
        assertEquals("not for long enough: the green stays on", Zone.GOOD, g.trim.bands[g.trim.litAt(yellow, true)].zone)
        assertEquals(Zone.WATCH, g.trim.bands[g.trim.litAt(yellow, false)].zone)
        assertEquals("at rest nothing is lit", -1, g.trim.litAt(-.1f, true))
        assertFalse("no limits", past(g.rail, 3.5))
        assertFalse("an open converter slips on purpose", past(g.slip, 900.0))
        assertTrue("a locked one must not", past(g.slipFault, 150.0) && past(g.slipFault, 900.0) && past(g.slipFault, -150.0))
        assertFalse(past(g.slipFault, 20.0))
        assertEquals("one needle for both", g.slip.fraction(300.0), g.slipFault.fraction(300.0), 0f)
    }

    @Test fun `each bar has the color of its own fluid by its limits`() {
        val g = Guides.EDGE.gauges
        fun colours(gauge: Gauge, vararg heat: Double?) = heat.map(gauge::colour)
        val all = listOf(Zone.COLD, Zone.GOOD, Zone.WATCH, Zone.BAD).map(::colourOf)
        assertEquals(all, colours(g.trans, 60.0, 95.0, 106.0, 112.0))
        assertEquals(all, colours(g.oil, 60.0, 106.0, 124.0, 135.0))
        assertEquals("no color of a state without a reading", listOf(colourOf(Zone.NONE), colourOf(Zone.NONE)), colours(g.oil, null, Double.NaN))
    }

    @Test fun `slip has its zero at the top and both sides reach their end`() {
        for (g in listOf(Guides.EDGE.gauges.slip, Guides.EDGE.gauges.slipFault)) {
            for ((rpm, at) in listOf(-300.0 to 0f, -150.0 to .25f, 0.0 to .5f, 200.0 to 4 / 6f, 300.0 to .75f, 600.0 to 1f, -574.0 to 0f, 1072.0 to 1f)) assertEquals("$rpm", at, g.fraction(rpm), 1e-6f)
            assertTrue("it never goes back", (-320..620).map { g.fraction(it.toDouble()) }.zipWithNext().all { (a, b) -> b >= a })
        }
    }

    @Test fun `the light on the slip dial never jumps`() {
        val g = Guides.EDGE.gauges.slip
        fun gone(rpm: Double) = g.beyondGreen(g.fraction(rpm))
        assertEquals(0f, gone(17.0), 0f)
        assertEquals("half and half at the end of the green", .5f, gone(100.0), .001f)
        assertEquals(.5f, gone(-100.0), .001f)
        assertEquals(1f, gone(480.0), 0f)
        // Around 100 rpm the demo and the real rides go to and fro all the time.
        for (rpm in 0..595) assertTrue("$rpm", kotlin.math.abs(gone(rpm + 5.0) - gone(rpm.toDouble())) < .12f)
        for (rpm in -300..0) assertTrue("$rpm: the same way on the dial, whose left side is drawn twice as wide", kotlin.math.abs(gone(rpm - 2.5) - gone(rpm.toDouble())) < .12f)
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
