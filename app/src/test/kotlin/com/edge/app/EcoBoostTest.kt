package com.edge.app

import com.edge.core.BatteryWatch
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.TroubleCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Made-up trips with known answers. */
class EcoBoostTest {
    private val told = ASKED.toSet()

    private fun trip(n: Int, values: Map<Metric, Double> = emptyMap(), notes: TurboNotes? = null, codes: TroubleCodes? = null, charge: Int? = null) =
        TripSummary("Edge_USB_%02d".format(n), 1_800_000_000_000 + n, 20.0, null, values, codes, charge?.let { BatteryWatch(700, it) }, notes)

    private fun line(topic: EcoTopic, trips: List<TripSummary>, car: CarProfile = Cars.EDGE) = ecoBoostCheck(car, trips).single { it.topic == topic }

    /** Three trips, then three more. */
    private fun moved(metric: Metric, before: Double, now: Double) = (0..5).map { trip(it, mapOf(metric to if (it < 3) before else now)) }

    private fun state(topic: EcoTopic, metric: Metric, before: Double, now: Double) = line(topic, moved(metric, before, now)).state

    @Test fun `only an EcoBoost has the check`() {
        for (car in Cars.ALL) assertEquals(car.name, if (car.ecoBoost) EcoTopic.entries.size else 0, ecoBoostCheck(car, demoTrips(car, 0)).size)
    }

    @Test fun `no trips and few trips are said and not called fine`() {
        assertTrue(ecoBoostCheck(Cars.EDGE, emptyList()).all { it.state == EcoState.FEW || it.state == EcoState.UNTOLD })
        assertEquals("Getting to know your engine", ecoSummary(ecoBoostCheck(Cars.EDGE, emptyList())))
        val few = line(EcoTopic.RAIL, moved(Metric.RAIL_SHORT, 2.0, 2.0).take(5))
        assertEquals(EcoState.FEW, few.state)
        assertTrue(few.text, few.text.endsWith("5 trips so far, 6 are needed."))
        assertEquals("Nothing unusual seen in 6 trips", line(EcoTopic.RAIL, moved(Metric.RAIL_SHORT, 2.0, 2.0)).words)
    }

    @Test fun `what a car does not tell is said`() {
        val plain = ecoBoostCheck(Cars.ECO15, emptyList()).associate { it.topic to it.state }
        for (topic in listOf(EcoTopic.BOOST, EcoTopic.RAIL, EcoTopic.KNOCK, EcoTopic.TRANSMISSION)) assertEquals(topic.title, EcoState.UNTOLD, plain[topic])
        fun silent(count: Int) = line(EcoTopic.BOOST, (1..count).map { trip(it, notes = TurboNotes()) }).state
        assertEquals("it may still come", EcoState.FEW, silent(2))
        assertEquals("asked for on three trips, never answered", EcoState.UNTOLD, silent(3))
    }

    @Test fun `boost and fuel pressure at their limits`() {
        assertEquals(EcoState.FINE, state(EcoTopic.BOOST, Metric.BOOST_RISE, 1.5, 1.75))
        assertEquals(EcoState.WATCH, state(EcoTopic.BOOST, Metric.BOOST_RISE, 1.5, 2.25))
        assertEquals(EcoState.LOOK, state(EcoTopic.BOOST, Metric.BOOST_RISE, 1.5, 2.5))
        assertEquals(EcoState.FINE, state(EcoTopic.RAIL, Metric.RAIL_SHORT, 6.0, 7.9))
        assertEquals("much, but always so", EcoState.WATCH, state(EcoTopic.RAIL, Metric.RAIL_SHORT, 8.0, 8.0))
        assertEquals("it grew", EcoState.WATCH, state(EcoTopic.RAIL, Metric.RAIL_SHORT, 1.0, 5.0))
        assertEquals(EcoState.LOOK, state(EcoTopic.RAIL, Metric.RAIL_SHORT, 12.0, 12.0))
    }

    private fun misfires(cold: Boolean, vararg trips: List<Int>) = line(EcoTopic.MISFIRES, trips.mapIndexed { i, counts -> trip(i, notes = TurboNotes(cold, counts, counts.takeIf { cold }, told = told)) })

    @Test fun `misfires count when the same cylinder leads again and again`() {
        val two = listOf(0, 2, 0, 0)
        val none = listOf(0, 0, 0, 0)
        val cold = misfires(true, two, none, two, none, two, none)
        assertEquals(EcoState.LOOK, cold.state)
        assertEquals("Cylinder 2 has 6 of 6 misfires of the last 6 cold starts.", cold.text)
        assertEquals("warm engine", EcoState.WATCH, misfires(false, two, none, two, none, two, none).state)
        assertEquals("one odd start", EcoState.FINE, misfires(true, listOf(0, 9, 0, 0), none, none, none, none, none).state)
        assertEquals("too few to tell", EcoState.FINE, misfires(true, none, listOf(0, 1, 0, 0), none, listOf(0, 1, 0, 0), none, two).state)
        assertEquals("spread over all", EcoState.FINE, misfires(true, *Array(6) { listOf(1, 2, 1, 1) }).state)
        assertEquals(EcoState.FEW, misfires(true, none, none).state)
        assertEquals(EcoState.LOOK, state(EcoTopic.MISFIRES, Metric.MISFIRE_RATE, 18.0, 18.0))
        assertEquals(EcoState.FINE, state(EcoTopic.MISFIRES, Metric.MISFIRE_RATE, 16.5, 17.9))
        assertTrue(EcoTopic.MISFIRES.first.startsWith("coolant level with the engine cold"))
    }

    private fun counted(vararg trips: List<Int>, hard: List<Int>? = null, cold: Boolean = false) =
        trips.mapIndexed { i, counts -> trip(i, notes = TurboNotes(cold, counts, counts.takeIf { cold }, hard, told = told)) }

    @Test fun `the engine points at a cylinder only when it is far ahead`() {
        val few = listOf(1, 1, 1, 0)
        fun states(vararg trips: List<Int>) = cylindersOf(counted(*trips))!!.all.map { it.state }
        val calm = List(4) { EcoState.FINE }
        assertEquals(null, cylindersOf(listOf(trip(0), trip(1, notes = TurboNotes()))))
        assertEquals("too few trips", List(4) { EcoState.FEW }, states(few, few))
        assertEquals("a few everywhere", calm, states(*Array(10) { few }))
        assertEquals("twice as many is not far ahead", calm, states(*Array(10) { listOf(2, 4, 2, 2) }))
        // One hard pull, and two small trips on which the same one leads.
        val one = listOf(0, 1, 72, 2)
        assertEquals("one trip alone: watch", EcoState.WATCH, states(few, few, few, few, few, one)[2])
        val led = arrayOf(few, listOf(0, 1, 3, 0), few, listOf(0, 1, 2, 0), few, one)
        assertEquals(listOf(EcoState.FINE, EcoState.FINE, EcoState.LOOK, EcoState.FINE), states(*led))
        assertEquals("gone from the newest ten: quiet again", calm, states(*led, *Array(10) { few }))
        assertEquals("a tie leads nobody", listOf(false, false, true), listOf(few, listOf(0, 2, 2, 0), one).map { leads(it, 2) })
        // The line of the check says the same.
        val line = line(EcoTopic.MISFIRES, counted(*led))
        assertEquals(EcoState.LOOK, line.state)
        assertEquals("Cylinder 3 has 80 of 91 misfires of the last 6 trips.", line.text)
        for (car in Cars.ALL.filter { it.ecoBoost }) assertEquals(car.name, 2, cylindersOf(demoTrips(car, 0))?.worst?.number)
    }

    @Test fun `the words follow when it misses`() {
        val led = arrayOf(listOf(0, 0, 4, 0), listOf(0, 0, 4, 0), listOf(0, 0, 4, 0))
        fun words(hard: List<Int>?, cold: Boolean) = cylindersOf(counted(*led, hard = hard, cold = cold))!!.let { wordsFor(it.worst!!, it.trips) }
        assertEquals("Cylinder 3: 12 misfires on the last 3 trips. 9 of them in hard pulls.", words(listOf(0, 0, 3, 0), false)[0])
        assertTrue(words(null, true).let { "12 of them after a cold start" in it[0] && "coolant level" in it[1] })
        assertEquals("Cylinder 3: 12 misfires on the last 3 trips.", words(listOf(0, 0, 1, 0), false)[0])
        val quiet = cylindersOf(counted(*Array(6) { listOf(1, 1, 1, 1) }))!!
        assertEquals(listOf("Cylinder 1: 6 misfires on the last 6 trips. Nothing unusual."), wordsFor(quiet.all[0], quiet.trips))
    }

    @Test fun `the life of a plug is what is left of its interval unless its cylinder misfires`() {
        fun life(state: EcoState, used: Float?) = lifeOf(OneCylinder(1, 0, null, null, 0, state), used).let { it.text to it.left }
        assertEquals("misfires come before a new plug", "check" to null, life(EcoState.LOOK, .1f))
        assertEquals("watch" to null, life(EcoState.WATCH, .1f))
        assertEquals("75 %" to .75f, life(EcoState.FINE, .25f))
        assertEquals("due" to 0f, life(EcoState.FINE, 1.2f))
        assertEquals("nothing entered", "ok" to null, life(EcoState.FINE, null))
        assertEquals("too few trips", "?" to null, life(EcoState.FEW, null))
        val all = listOf(Service("Spark plugs", 100_000.0, null, 60_000.0, null), Service("Engine oil", 110_000.0, null, 5000.0, null), Service("Coils", null, null, null, null))
        assertEquals(.25f, usedOf(all, "plug", 115_000.0, 0))
        assertEquals("no interval", null, usedOf(all, "coil", 115_000.0, 0))
    }

    @Test fun `misfires right after much boost are told apart`() {
        val reader = TurboReader(4, 70.0)
        for (t in 0..200) {
            val now = mapOf("MAP (kPa)" to if (t in 50..55) 190.0 else 60.0, "CHARGETEMP (°C)" to if (t in 50..55) 15.0 else 30.0, "MISSES_CYL3 (count)" to if (t < 70) 5.0 else if (t < 150) 12.0 else 14.0)
            reader.add(t.toDouble(), 1.0, 90.0, 80.0) { name -> now[name] ?: if (name.startsWith("MISSES_CYL")) 0.0 else null }
        }
        assertEquals(listOf(0, 0, 9, 0), reader.notes().misfires)
        assertEquals("the later two came long after it", listOf(0, 0, 7, 0), reader.notes().misfiresHard)
        assertEquals("the pull had cool air", listOf(0, 0, 7, 0), reader.notes().misfiresCool)
        val silent = TurboReader(4, 70.0)
        for (t in 0..9) silent.add(t.toDouble(), 1.0, 90.0, 80.0) { name -> if (name.startsWith("MISSES_CYL")) 0.0 else null }
        assertEquals("no pressure told", null, silent.notes().misfiresHard)
        assertEquals("no charge air told", null, silent.notes().misfiresCool)
    }

    /** Two or more trips on each tank: how trim and octane adjustment were on it. */
    private fun tanks(vararg tanks: Pair<Double, Double>, each: Int = 3) = tanks.flatMapIndexed { tank, (trim, octane) ->
        (0 until each).map { i ->
            trip(tank * each + i, mapOf(Metric.CRUISE_TRIM to trim), TurboNotes(fuelFrom = 90.0 - 15 * i, fuelTo = 80.0 - 15 * i, octane = octane, told = told))
        }
    }

    @Test fun `a fill-up that changes something is seen, and so is the way back`() {
        assertEquals(listOf(3, 3), tanksOf(tanks(1.0 to -.4, 1.0 to -.4)).map { it.size })
        assertEquals("filled during a trip, which then belongs to no tank", listOf(1, 1), tanksOf(listOf(20.0 to 15.0, 15.0 to 90.0, 88.0 to 80.0).mapIndexed { i, (from, to) -> trip(i, notes = TurboNotes(fuelFrom = from, fuelTo = to)) }).map { it.size })
        assertEquals(EcoState.FINE, line(EcoTopic.FUEL, tanks(1.0 to -.4, 1.0 to -.4, 5.9 to -.4)).state)
        val odd = line(EcoTopic.FUEL, tanks(1.0 to -.4, 1.0 to -.4, 1.0 to -.1))
        assertEquals(EcoState.WATCH, odd.state)
        assertTrue(odd.text, "Changed with the last fill-up: octane adjustment -0.10, usually -0.40." in odd.text)
        val over = line(EcoTopic.FUEL, tanks(1.0 to -.4, 6.5 to -.4, 1.0 to -.4, 1.0 to -.4))
        assertEquals(EcoState.FINE, over.state)
        assertTrue(over.text, "Back to usual since." in over.text)
        assertTrue("one trip on it proves nothing", "Changed" !in line(EcoTopic.FUEL, tanks(1.0 to -.4, 1.0 to -.4) + tanks(1.0 to -.4, 1.0 to -.4, 9.0 to 0.0).drop(6).take(1)).text)
        assertTrue("learning" in EcoTopic.FUEL.means)
    }

    @Test fun `fuel trim itself at its limits`() {
        val limits = Guides.of(Cars.EDGE).limits
        assertEquals(EcoState.FINE, state(EcoTopic.FUEL, Metric.IDLE_TRIM, limits.trimWatch - .1, limits.trimWatch - .1))
        assertEquals(EcoState.WATCH, state(EcoTopic.FUEL, Metric.IDLE_TRIM, limits.trimWatch, limits.trimWatch))
        assertEquals("either way", EcoState.LOOK, state(EcoTopic.FUEL, Metric.IDLE_TRIM, -limits.trimOver, -limits.trimOver))
    }

    @Test fun `knock and charge air`() {
        fun knock(before: TurboNotes, now: TurboNotes) = line(EcoTopic.KNOCK, (0..5).map { trip(it, notes = if (it < 3) before else now) }).state
        fun notes(octane: Double? = null, knocks: Int? = null, over: Double? = null) = TurboNotes(octane = octane, knocks = knocks, chargeOver = over, told = told)
        assertEquals(EcoState.FINE, knock(notes(-.45), notes(-.3)))
        assertEquals(EcoState.WATCH, knock(notes(-.45), notes(-.2)))
        assertEquals(EcoState.FINE, knock(notes(0.0), notes(0.0)))
        assertEquals("above zero", EcoState.WATCH, knock(notes(.05), notes(.05)))
        assertEquals(EcoState.FINE, knock(notes(knocks = 40), notes(knocks = 50)))
        assertEquals(EcoState.WATCH, knock(notes(knocks = 5), notes(knocks = 10)))
        assertEquals(EcoState.FINE, knock(notes(over = 12.0), notes(over = 21.0)))
        assertEquals(EcoState.WATCH, knock(notes(over = 12.0), notes(over = 22.0)))
    }

    @Test fun `heat at its limits, and the coolant level is never claimed`() {
        val limits = Guides.of(Cars.EDGE).limits
        assertEquals(EcoState.FINE, state(EcoTopic.HEAT, Metric.COOLANT_TOP, 98.0, limits.coolantWatch - 1))
        assertEquals(EcoState.WATCH, state(EcoTopic.HEAT, Metric.COOLANT_TOP, limits.coolantWatch, limits.coolantWatch))
        assertEquals(EcoState.LOOK, state(EcoTopic.HEAT, Metric.COOLANT_TOP, limits.coolantOver, limits.coolantOver))
        for (trips in listOf(emptyList(), moved(Metric.COOLANT_TOP, 90.0, 90.0))) line(EcoTopic.HEAT, trips).let { assertTrue(it.text, "cannot see the coolant level" in it.text) }
        assertEquals(EcoState.FINE, state(EcoTopic.TRANSMISSION, Metric.TRANS_TOP, 100.0, limits.transWatch - 1))
        assertEquals(EcoState.WATCH, state(EcoTopic.TRANSMISSION, Metric.TRANS_TOP, limits.transWatch, limits.transWatch))
        assertEquals(EcoState.LOOK, state(EcoTopic.TRANSMISSION, Metric.TRANS_TOP, limits.transOver, limits.transOver))
        fun slip(more: Double) = line(EcoTopic.TRANSMISSION, (0..5).map { trip(it, mapOf(Metric.TRANS_TOP to 90.0 + it % 2 * 5, Metric.TURNS to 25.0 + it % 2 * more)) })
        assertEquals(EcoState.FINE, slip(.5).state)
        assertTrue(slip(.5).text, "still small" in slip(.5).text)
        assertEquals(EcoState.WATCH, slip(1.0).state)
    }

    @Test fun `battery at its limits`() {
        fun battery(before: Int, now: Int) = line(EcoTopic.BATTERY, (0..5).map { trip(it, charge = if (it < 3) before else now) }).state
        assertEquals(EcoState.FINE, battery(85, 78))
        assertEquals(EcoState.WATCH, battery(85, 77))
        assertEquals(EcoState.WATCH, battery(65, 65))
        assertEquals(EcoState.LOOK, battery(50, 50))
        assertEquals(EcoState.WATCH, state(EcoTopic.BATTERY, Metric.KEY_VOLTS, 12.6, 12.1))
        assertEquals(EcoState.FINE, state(EcoTopic.BATTERY, Metric.VOLTS, 14.2, 14.1))
    }

    @Test fun `a code of the newest reading counts, an old one does not`() {
        fun rail(vararg codes: TroubleCodes) = line(EcoTopic.RAIL, moved(Metric.RAIL_SHORT, 2.0, 2.0) + codes.mapIndexed { i, one -> trip(6 + i, codes = one) })
        assertEquals(EcoState.LOOK, rail(TroubleCodes(stored = listOf("P0087"), pending = emptyList())).state)
        assertTrue(rail(TroubleCodes(stored = listOf("P0087"))).text.startsWith("Trouble code P0087. "))
        assertEquals(EcoState.WATCH, rail(TroubleCodes(stored = emptyList(), pending = listOf("P0087"))).state)
        assertEquals(EcoState.FINE, rail(TroubleCodes(stored = listOf("P0087")), TroubleCodes(stored = emptyList(), pending = emptyList())).state)
        assertEquals("belongs to something else", EcoState.FINE, rail(TroubleCodes(stored = listOf("P0456"))).state)
    }

    @Test fun `the demo shows misfires first, two lines to watch and the rest quiet`() {
        for (car in listOf(Cars.EDGE, Cars.EDGE20)) {
            val lines = ecoBoostCheck(car, demoTrips(car, 0))
            assertEquals(EcoTopic.MISFIRES, lines[0].topic)
            assertEquals("Cylinder 2 has 21 of 23 misfires of the last 6 cold starts.", lines[0].text)
            assertEquals(listOf(EcoState.LOOK, EcoState.WATCH, EcoState.WATCH) + List(5) { EcoState.FINE }, lines.map { it.state })
            assertEquals(setOf(EcoTopic.RAIL, EcoTopic.BATTERY), lines.filter { it.state == EcoState.WATCH }.map { it.topic }.toSet())
            assertTrue("Back to usual since." in lines.single { it.topic == EcoTopic.FUEL }.text)
            assertTrue("still small" in lines.single { it.topic == EcoTopic.TRANSMISSION }.text)
            assertEquals("1 to look at first, 2 to watch", ecoSummary(lines))
        }
        for (car in Cars.ALL.filter { it.ecoBoost }) assertEquals(car.name, EcoTopic.MISFIRES, ecoBoostCheck(car, demoTrips(car, 0)).single { it.state == EcoState.LOOK }.topic)
        assertTrue(demoTrips(Cars.EDGE, 0).all { it.id.startsWith("Demo_") })
    }

    @Test fun `no line promises or predicts`() {
        for (topic in EcoTopic.entries) for (word in listOf("your engine is fine", "will fail", "\u2014")) assertTrue(topic.title, word !in topic.means + topic.first)
    }

    /** SIMULATED: the first trips were short, so their fluid stayed cool. */
    @Test fun `a fluid that is hotter than on short first trips but still usual is no warning`() {
        fun trips(now: Double) = (0..14).map { trip(it, mapOf(Metric.TRANS_TOP to if (it < 10) 70.0 else now, Metric.TURNS to 24.7)) }
        val usual = line(EcoTopic.TRANSMISSION, trips(82.0))
        assertEquals(usual.text, EcoState.FINE, usual.state)
        assertTrue(usual.clues.none { it.speaks })
        val trend = trendsOf(trips(82.0), Cars.EDGE).single { it.metric == Metric.TRANS_TOP }
        assertEquals(Level.NONE, trend.level)
        assertEquals("Still usual", trend.word)
        assertEquals("No part may look worn by it", Level.NONE, wearOf(trendsOf(trips(82.0), Cars.EDGE)).single { it.part == WearPart.TRANSMISSION }.level)
        val hot = line(EcoTopic.TRANSMISSION, trips(Guides.of(Cars.EDGE).limits.transUsual.endInclusive + 1))
        assertEquals(hot.text, EcoState.WATCH, hot.state)
        assertTrue(hot.clues.any { it.speaks })
    }

    @Test fun `every line says what sets it off and what speaks for it`() {
        for (car in Cars.ALL.filter { it.ecoBoost }) for (line in ecoBoostCheck(car, demoTrips(car, 0))) {
            assertEquals("${car.name}: ${line.topic}", line.state == EcoState.UNTOLD, line.warns.isEmpty())
            assertTrue("${car.name}: ${line.topic} ${line.text}", line.state >= EcoState.FINE || line.topic == EcoTopic.FUEL || line.clues.any { it.speaks })
            assertTrue(line.short, line.short.length <= 15)
            assertTrue("${car.name}: ${line.text} against its details", "a little higher on the hotter" !in line.text || line.clues.none { it.text.startsWith("No more slip") })
        }
    }
}
