package com.edge.app

import com.edge.core.Cars
import com.edge.core.TroubleCodes
import java.io.File
import java.util.Locale
import com.edge.core.PlugReading
import com.edge.core.drainText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Made-up trips and service entries with known answers. */
@RunWith(RobolectricTestRunner::class)
class HealthTest {
    @get:Rule val temp = TemporaryFolder()

    companion object {
        private const val DAY = 86_400_000L
        private const val NOW = 1_800_000_000_000

        fun trip(n: Int, at: Long, values: Map<Metric, Double> = emptyMap(), codes: TroubleCodes? = null, km: Double = 20.0, odometer: Double? = null) =
            TripSummary("Edge_USB_202612${"%02d".format(Locale.ROOT, n)}T080000Z_0000000$n", at, km, odometer, values, codes)

        /** Nine trips: trim creeps up, the rest stays. A code comes and the codes get cleared once. */
        fun trips(now: Long) = (1..9).map { n ->
            val codes = when (n) {
                3 -> TroubleCodes(true, 1, listOf("P0171"), emptyList(), null, 5000)
                6 -> TroubleCodes(false, 0, emptyList(), emptyList(), null, 40)
                9 -> TroubleCodes(true, 1, listOf("P0456"), emptyList(), null, 300)
                else -> null
            }
            trip(
                n, now - (30 - 3 * n) * DAY,
                mapOf(Metric.IDLE_TRIM to if (n > 6) 9.0 + n % 2 else 2.0 + n % 2, Metric.VOLTS to 14.1 + .05 * (n % 3), Metric.COOLANT_TOP to 84.0 + n % 3) +
                    if (n < 4) mapOf(Metric.WARM_UP to 6.0 + n) else emptyMap(),
                codes,
            )
        }
    }

    private fun trend(metric: Metric, vararg values: Double) = trendsOf(values.mapIndexed { i, v -> trip(i + 1, NOW, mapOf(metric to v)) }).single()

    @Test fun `a trend needs six trips and a clear step`() {
        val few = trend(Metric.VOLTS, 14.2, 14.2, 14.2, 13.0, 13.0)
        assertEquals("Last 13.0 V. 5 trips so far, a trend needs 6.", few.text)
        assertEquals(Level.NONE, few.level)
        assertEquals("Now 14.1 V, before 14.2 V. Steady.", trend(Metric.VOLTS, 14.2, 14.2, 14.2, 14.1, 14.1, 14.1).text)
        val worse = trend(Metric.VOLTS, 14.2, 14.2, 14.2, 13.5, 13.4, 13.5)
        assertEquals(Level.WATCH, worse.level)
        assertTrue(worse.text, worse.text.startsWith("Now 13.5 V, before 14.2 V. Worse than before."))
        assertEquals("Now 14.2 V, before 13.4 V. Better than before.", trend(Metric.VOLTS, 13.4, 13.4, 13.4, 14.2, 14.2, 14.2).text)
    }

    @Test fun `battery age and charge come out of the trip file, newest first`() {
        fun told(text: String) = batteryOf(temp.newFile().apply { writeText(text) })
        val both = told("""{"battery":{"t":21.5,"days":700,"charge":79}}""")
        assertEquals(700, both?.days)
        assertEquals(79, both?.chargePercent)
        assertNull("an older trip", told("""{"codes":null}"""))
        assertNull("nothing answered", told("""{"battery":{"t":21.5,"days":null,"charge":null}}"""))
        assertNull("a damaged file", told("""{"battery":"""))
        assertNull(batteryOf(null))
        fun with(n: Int, days: Int?, charge: Int?) = TripSummary("Edge_USB_2026120${n}T080000Z_0000000$n", n.toLong(), 5.0, null, emptyMap(), null, com.edge.core.BatteryWatch(days, charge))
        val lines = batteryLines(listOf(with(1, 700, 79), trip(2, 2), with(3, null, 74), with(4, 703, null))) { "day $it" }
        assertEquals(listOf("day 4: charge not told, 703 days in the car.", "day 3: 74 % charged, age not told.", "day 1: 79 % charged, 700 days in the car."), lines)
    }

    @Test fun `a long stop tells what the battery lost`() {
        val hour = 3_600_000L
        fun trip(n: Int, startHour: Double, charge: Int?, last: Int? = null) =
            TripSummary("Edge_USB_2026120${n}T080000Z_0000000$n", NOW + (startHour * hour).toLong(), 5.0, null, emptyMap(), null, com.edge.core.BatteryWatch(700, charge, last), seconds = 1800.0)
        fun said(vararg trips: TripSummary, plug: List<PlugReading> = emptyList()) = parkedOf(trips.toList(), plug)?.let(::drainText)
        assertEquals("Parked 24 h: about 4 % of the battery lost (90 % to 86 %). Vampire load about 120 mA. Estimate.", said(trip(1, 0.0, 84, last = 90), trip(2, 24.5, 86)))
        assertEquals("the charge at the start when the end was not read", "Parked 2 h: less than 1 % of the battery lost (90 % to 90 %).", said(trip(1, 0.0, 90), trip(2, 2.5, 90)))
        assertEquals("Parked 14 h: no loss seen (84 % to 90 %). The car counts anew after a rest.", said(trip(1, 0.0, 84), trip(2, 14.5, 90)))
        assertEquals("the short one tells nothing, so the one before it", "Parked 5 h: about 3 % of the battery lost (88 % to 85 %). Vampire load about 420 mA. Estimate.", said(trip(1, 0.0, 88), trip(2, 5.5, 85), trip(3, 6.2, 84)))
        assertNull(said(trip(1, 0.0, null), trip(2, 9.0, 90)))
        assertNull(said(trip(1, 0.0, 90)))
        val plug = listOf(.6 to 12.9, 4.0 to 12.7, 9.0 to 12.5, 26.0 to 12.8, 27.0 to 12.7).map { (hours, volts) -> PlugReading(NOW + (hours * hour).toLong(), volts) }
        assertEquals("a car that does not tell its charge", "Parked 9 h: about 45 % of the battery lost. Vampire load about 3500 mA. Estimate.", said(trip(1, 0.0, null), trip(2, 9.5, null), plug = plug))
        assertEquals("the stop that goes on", listOf(12.8, 12.7), standingOf(listOf(trip(1, 0.0, null), trip(2, 9.5, null)), plug).map { it.volts })
        assertEquals(listOf(12.9, 12.7, 12.5), standingOf(listOf(trip(1, 0.0, null), trip(2, 9.5, null)), plug.take(4)).map { it.volts })
        assertEquals(88, batteryOf(temp.newFile().apply { writeText("""{"battery":{"t":21.5,"days":700,"charge":79,"lastT":900,"last":88}}""") })?.lastPercent)
    }

    @Test fun `the best minute counts, not the time in which the car saves fuel`() {
        val best = BestMinute()
        repeat(59) { best.add(14.6, 1.0) }
        assertNull("not a full minute yet", best.value)
        best.add(14.6, 1.0)
        repeat(600) { best.add(12.6, 1.0) }
        assertEquals(14.6, best.value!!, .001)
        repeat(20) { best.add(15.6, 1.0) }
        assertEquals("a short peak is no minute", 14.6, best.value!!, .001)
    }

    /** Lost over 40 trips. Against all trips before, the old ones would sink along and hide it. */
    @Test fun `a slow change is seen against the first trips`() {
        val sinking = DoubleArray(40) { 14.2 - .02 * it }
        assertEquals(Level.WATCH, trend(Metric.VOLTS, *sinking).level)
        assertTrue(trend(Metric.VOLTS, *sinking).text, "before 14.1 V" in trend(Metric.VOLTS, *sinking).text)
        assertEquals("two odd trips among many", Level.NONE, trend(Metric.VOLTS, *(DoubleArray(18) { 14.2 } + doubleArrayOf(13.0, 13.0))).level)
    }

    @Test fun `one odd trip is no trend`() =
        assertEquals(Level.NONE, trend(Metric.COOLANT_TOP, 84.0, 85.0, 84.0, 85.0, 84.0, 85.0, 104.0).level)

    @Test fun `fuel trim is worse further from zero, either way`() {
        assertEquals(Level.WATCH, trend(Metric.IDLE_TRIM, 1.0, 1.0, 1.0, 9.0, 9.0, 9.0).level)
        assertEquals(Level.WATCH, trend(Metric.IDLE_TRIM, -1.0, -1.0, -1.0, -9.0, -9.0, -9.0).level)
        assertEquals("Now +3.0 %, before -3.0 %. Changed.", trend(Metric.IDLE_TRIM, -3.0, -3.0, -3.0, 3.0, 3.0, 3.0).text)
        trend(Metric.IDLE_TRIM, -6.0, -6.0, -6.0, 6.0, 6.0, 6.0).let { assertTrue(it.text, "other side" in it.text); assertEquals(Level.WATCH, it.level) }
        assertTrue("Better" in trend(Metric.IDLE_TRIM, 9.0, 9.0, 9.0, 1.0, 1.0, 1.0).text)
    }

    @Test fun `codes are followed over the trips and clearing is noticed`() {
        val history = codeHistoryOf(trips(NOW))
        assertEquals(3, history.readings)
        assertEquals(listOf("P0456", "P0171"), history.seen.map { it.code })
        assertTrue(history.seen[0].inNewest && !history.seen[1].inNewest)
        assertEquals(listOf(NOW - 12 * DAY), history.clearedBefore)
        assertEquals(0, codeHistoryOf(emptyList()).readings)
    }

    @Test fun `trips are read once and kept, and leave with the trip`() {
        val folder = temp.newFolder("trips")
        val cache = File(temp.root, "cache")
        val csv = TripReportTest.madeUp(File(folder, "Edge_USB_20261223T075508Z_f25be5af.csv"))
        File(folder, "RAV4_USB_20261223T075508Z_f25be5af.csv").writeText("Time (s),RPM\r\n1,900\r\n")
        File(folder, "Edge_USB_20261224T075508Z_f25be5af.csv").writeText("not a trip")
        val store = TripStore(folder)
        val first = Health(store, cache).summaries(Cars.EDGE).single()
        assertEquals(6.0, first.km, .1)
        assertEquals(90.0, first.values.getValue(Metric.TRANS_TOP), .1)
        csv.writeText("changed") // The kept numbers are used.
        val again = Health(store, cache).summaries(Cars.EDGE).single()
        assertEquals(first.values, again.values)
        assertEquals(true, first.notes!!.coldStart)
        assertEquals("kept too", keptNotes(first.notes!!).toString(), keptNotes(again.notes!!).toString())
        assertNull(again.odometerKm)
        assertTrue(store.delete(store.list().first { it.id == first.id }))
        assertEquals(0, Health(store, cache).summaries(Cars.EDGE).size)
        assertEquals(emptyList<String>(), cache.list()!!.filter { first.id in it })
    }

    @Test fun `what was noted of a turbo engine is kept, and what was not told stays unknown`() {
        val all = notesOf(org.json.JSONObject(keptNotes(TurboNotes(true, listOf(1, 4, 0), listOf(0, 3, 0), listOf(0, 1, 0), listOf(0, 1, 0), 40.0, 90.5, -.45, 7, 15.0, 104.0, setOf("EOT (°C)"))).toString()))
        assertEquals(listOf(true, listOf(1, 4, 0), listOf(0, 3, 0), listOf(0, 1, 0), listOf(0, 1, 0), 40.0, 90.5, -.45, 7, 15.0, 104.0, setOf("EOT (°C)")), listOf(all.coldStart, all.misfires, all.misfiresCold, all.misfiresHard, all.misfiresCool, all.fuelFrom, all.fuelTo, all.octane, all.knocks, all.chargeOver, all.oilTop, all.told))
        val none = notesOf(org.json.JSONObject(keptNotes(TurboNotes()).toString()))
        assertTrue(listOf(none.coldStart, none.misfires, none.misfiresCold, none.misfiresHard, none.misfiresCool, none.fuelFrom, none.fuelTo, none.octane, none.knocks, none.chargeOver, none.oilTop).all { it == null })
        assertEquals(emptySet<String>(), none.told)
    }

    private fun service(doneMiles: Double? = 120_000.0, everyMiles: Double? = 5000.0, doneMillis: Long? = null, everyMonths: Int? = null) = Service("Engine oil", doneMiles, doneMillis, everyMiles, everyMonths)

    @Test fun `service is due by distance or date`() {
        assertEquals("Due in about 2,000 mi", dueOf(service(), 123_000.0, NOW).text)
        assertEquals(Level.WATCH, dueOf(service(), 124_700.0, NOW).level)
        dueOf(service(), 126_000.0, NOW).let { assertEquals("Past due by 1,000 mi", it.text); assertEquals(Level.OVER, it.level) }
        assertEquals("miles left, but the date has passed", "Past due by 35 days", dueOf(service(doneMillis = NOW - 400 * DAY, everyMonths = 12), 121_000.0, NOW).text)
        val byDate = dueOf(service(everyMiles = null, doneMillis = NOW - 400 * DAY, everyMonths = 12), null, NOW)
        assertEquals(Level.OVER, byDate.level)
        assertEquals(Level.NONE, dueOf(service(doneMillis = NOW, everyMonths = 12), 121_000.0, NOW).level)
    }

    @Test fun `what is not known is said and not guessed`() {
        assertEquals("Not known when it was last done.", dueOf(service(doneMiles = null), 123_000.0, NOW).text)
        assertEquals("Enter the odometer to see when it is due.", dueOf(service(), null, NOW).text)
        assertEquals("No interval entered.", dueOf(service(everyMiles = null), 123_000.0, NOW).text)
        assertNull(mileageOf(null, trips(NOW)))
    }

    @Test fun `the odometer is what was typed plus the trips since, or what the car told later`() {
        val typed = Odometer(128_000.0, NOW - 10 * DAY)
        val trips = listOf(trip(1, NOW - 20 * DAY, km = 500.0), trip(2, NOW - 5 * DAY, km = KM_PER_MILE * 30))
        assertEquals(128_030.0, mileageOf(typed, trips)!!.miles, .01)
        val told = trips + trip(3, NOW - DAY, odometer = KM_PER_MILE * 128_050)
        assertEquals(128_050.0, mileageOf(typed, told)!!.miles, .01)
        assertEquals("typed later than the car told", 128_100.0, mileageOf(Odometer(128_100.0, NOW), told)!!.miles, .01)
    }

    @Test fun `the log comes back the same and a damaged one is left alone`() {
        val file = File(temp.root, "service.json")
        val all = listOf(service(), service(null, null, NOW, 24))
        assertTrue(ServiceLog(file).save(all, Odometer(128_000.0, NOW)))
        assertTrue(ServiceLog(file).save(all + service(), Odometer(128_001.0, NOW))) // Over an existing one.
        val again = ServiceLog(file)
        assertEquals(all + service(), again.services)
        assertEquals(128_001.0, again.odometer!!.miles, 0.0)
        file.writeText("{\"services\": [")
        val damaged = ServiceLog(file)
        assertTrue(damaged.damaged)
        assertFalse(damaged.save(all))
        assertEquals("{\"services\": [", file.readText())
    }

    @Test fun `typed numbers and dates`() {
        assertEquals(120_000.0, numberIn("120,000")!!, 0.0)
        assertNull(numberIn("abc")); assertNull(numberIn("0")); assertNull(numberIn("-5"))
        assertNull(dateIn("2026-13-01")); assertNull(dateIn("6/30/2026")); assertNull(dateIn("2026-6-3"))
        assertTrue(dateIn("2026-06-30")!! > 0)
    }

    @Test fun `the demo's made-up past shows better, worse and steady for every car`() {
        for (car in com.edge.core.Cars.ALL) {
            val trips = demoTrips(car, NOW)
            val trends = trendsOf(trips)
            for (word in listOf("Steady.", "Worse than before.") + if (car.ecoBoost) listOf("Better than before.") else emptyList()) {
                assertTrue("${car.name}: $word", trends.any { word in it.text })
            }
            assertEquals(car.name, if (car.ecoBoost) "TCBP_DSD (kPa)" in car.columnsByHeader else Guides.of(car).turbo, trends.any { it.metric == Metric.BOOST_RISE })
            val history = codeHistoryOf(trips)
            assertEquals(listOf("P0456", "P0171"), history.seen.map { it.code }.sortedDescending())
            assertEquals("cleared once", 1, history.clearedBefore.size)
            assertEquals(car === Cars.EDGE || car === Cars.EDGE20, batteryLines(trips) { "" }.isNotEmpty())
        }
        val file = temp.newFile()
        val log = demoService(file, NOW)
        val levels = log.services.map { dueOf(it, mileageOf(log.odometer, emptyList())?.miles, NOW).level }
        assertEquals(listOf(Level.WATCH, Level.OVER, Level.NONE, Level.NONE), levels)
        log.save(emptyList())
        assertEquals("written anew each time", 4, demoService(file, NOW).services.size)
    }

    @Test fun `it says whether it still gets worse`() {
        fun lately(vararg values: Double) = trend(Metric.BOOST_RISE, *values).lately
        assertEquals("too few", null, lately(1.0, 1.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0))
        assertEquals(1, lately(1.0, 1.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0, 2.0))
        assertEquals(0, lately(1.0, 1.1, 1.0, 1.1, 1.0, 1.0, 1.1, 1.0, 1.1, 1.0))
        assertEquals(-1, lately(2.0, 2.0, 2.0, 2.0, 2.0, 1.0, 1.0, 1.0, 1.0, 1.0))
        assertEquals("0.5 s more than on your first trips.", trend(Metric.BOOST_RISE, 1.0).warns)
    }
}
