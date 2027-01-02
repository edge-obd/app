package com.edge.app

import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.Sensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveModelTest {
    private val sensors = listOf(
        Sensor("010C", "RPM", "Engine speed", 0.0, false),
        Sensor("010B", "MAP (kPa)", "Manifold pressure", 0.0, false),
        Sensor("0106", "STFT1 (%)", "Short-term fuel trim", 0.0, false),
        Sensor("0107", "LTFT1 (%)", "Long-term fuel trim", 1.0, false),
        Sensor("010D", "VSS (km/h)", "Speed", 0.2, false),
        Sensor("0170.1", "BOOST_DES (kPa)", "Boost target", 0.2, false),
        Sensor("0105", "ECT (°C)", "Coolant", 1.0, false),
        Sensor("0142", "VPWR (V)", "Voltage", 1.0, false),
        Sensor("0133", "BARO (kPa)", "Barometer", 10.0, false),
        Sensor("221E1C", "TFT (°C)", "Transmission fluid", 2.0, true),
        Sensor("221E14", "TC_SLIPACT (1/min)", "Converter slip", .5, true),
        Sensor("221E35", "SLIP_DSD (1/min)", "Converter slip target", 1.0, true),
    )

    private fun recording(vararg values: Pair<String, Double>, trip: String = "a") =
        LiveState(Phase.RECORDING, sensors = sensors, latest = mapOf(*values), volts = 14.0, tripId = trip)

    /** The Edge gives no oil temperature: it is worked out, and says so. A car that measures it shows the measured one. */
    @Test fun `engine oil is measured, or worked out and marked`() {
        val more = sensors + listOf(Sensor("010B", "MAP (kPa)", "Manifold", .2, false), Sensor("011F", "RUNTIME (s)", "Running", 60.0, false), Sensor("221E1C", "TFT (°C)", "Transmission", 10.0, true))
            .filter { new -> sensors.none { it.id == new.id } }
        val warm = recording("0105" to 85.0, "010C" to 2000.0, "010B" to 70.0, "010D" to 110.0, "011F" to 900.0, "221E1C" to 60.0).copy(sensors = more)
        val worked = DriveModel().add(warm, 0.0)
        assertTrue(worked.oilEstimated)
        assertEquals(81.8, worked.oil.value!!, .2)
        assertEquals("nothing to work with", null, DriveModel().add(recording("0105" to 80.0), 0.0).oil.value)
        val measured = Sensor("015C", "EOT (°C)", "Oil temperature", 1.0, false)
        val view = DriveModel().add(warm.copy(sensors = more + measured, latest = warm.latest + (measured.id to 91.0)), 0.0)
        assertEquals(Reading(91.0), view.oil)
        assertFalse(view.oilEstimated)
    }

    /** The transmission is the last to get warm. */
    @Test fun `it is warm when all of it is`() {
        fun warmth(coolant: Double, trans: Double) = DriveModel().add(recording("0105" to coolant, "221E1C" to trans), 0.0).warmth!!
        assertEquals(1.0, warmth(84.0, 80.0), .0)
        assertEquals("the coolant has not opened the thermostat yet", true, warmth(72.0, 80.0) in .8..<1.0)
        assertEquals("the transmission is still cold", .34, warmth(84.0, 32.0), .01)
        assertEquals(0.0, warmth(5.0, 5.0), .0)
        assertEquals("nothing known", null, DriveModel().add(recording("221E1C" to 60.0), 0.0).warmth)
    }

    /** 1020 is what the car sends while the converter is not asked to hold. */
    @Test fun `the slip target is only there while the converter is to hold`() {
        val locked = DriveModel().add(recording("221E14" to 12.0, "221E35" to 20.0, "010D" to 60.0), 0.0)
        assertEquals(20.0, locked.slipTarget!!, .3)
        assertFalse(locked.converterOpen)
        assertEquals(locked.slipTarget!!..locked.slipTarget!!, expected(Show.CONVERTER_SLIP, locked))
        val open = DriveModel().add(recording("221E14" to 480.0, "221E35" to 1020.0, "010D" to 15.0), 0.0)
        assertEquals(null, open.slipTarget)
        assertTrue(open.converterOpen)
        val silent = DriveModel().add(recording("221E14" to 12.0), 0.0)
        assertEquals(null, silent.slipTarget)
        assertFalse(silent.converterOpen)
    }

    @Test fun `slip only gets a colour when it stays high while the converter is to hold`() {
        fun after(slip: Double, asked: Double?, seconds: Int = 6, apart: Double = 0.0, speed: Double = 60.0): Level {
            val model = DriveModel()
            var level = Level.NONE
            for (t in 0..seconds) {
                val state = recording(*listOfNotNull("221E14" to slip, "010D" to speed, asked?.let { "221E35" to it }).toTypedArray())
                level = model.add(state.copy(readAt = mapOf("221E14" to t.toDouble(), "221E35" to t - apart)), t.toDouble()).slipLevel
            }
            return level
        }
        assertEquals(Level.NONE, after(20.0, 20.0))
        assertEquals(Level.WATCH, after(150.0, 20.0))
        assertEquals(Level.OVER, after(-260.0, 20.0))
        assertEquals("a target from 4 s ago says nothing", Level.NONE, after(260.0, 20.0, apart = 4.0))
        assertEquals("pulling away", Level.NONE, after(260.0, 20.0, speed = 10.0))
        assertEquals("closing takes a few seconds", Level.NONE, after(290.0, 20.0, seconds = 3))
        assertEquals("open", Level.NONE, after(480.0, 1020.0))
        assertEquals("the car does not say what it asks for", Level.NONE, after(480.0, null))
    }

    @Test fun missingReadingsStayEmpty() {
        val view = DriveModel().add(recording("010C" to 800.0), 0.0)
        assertNull(view.coolant.value)
        assertNull(view.trans.value)
        assertNull(view.boost)
        assertNull(view.boostTarget)
        assertNull(view.boostSeconds)
        assertNull(view.trimTotal)
        assertNull("the battery value must be a fresh one", view.volts)
    }

    /** The owner on 2026-12-27: show the last recorded value as long as it is within range. */
    @Test fun `slow readings stay between two rounds`() {
        val model = DriveModel()
        val engine = "010C" to 800.0
        model.add(recording(engine, "221E1C" to 57.0, "0133" to 99.0, "010B" to 35.0), 0.0)
        val later = model.add(recording(engine, "010B" to 120.0), 400.0)
        assertEquals(57.0, later.trans.value!!, 0.0)
        assertNull("a trend needs new readings", later.transPerMinute)
        assertEquals("with the outside air of before", 21.0, later.boost!!, .01)
        assertNull("boost itself changes quickly", model.heard(recording(engine), 401.0).boost)
        assertNull("the car does not answer", model.heard(recording(), 402.0).trans.value)
        assertEquals("and it is back", 57.0, model.add(recording(engine), 403.0).trans.value!!, 0.0)
        model.add(recording(engine, "221E1C" to 140.0), 404.0)
        assertNull("too hot is only shown while it is measured", model.heard(recording(engine), 500.0).trans.value)
        model.add(recording(engine, "221E1C" to 60.0), 501.0)
        assertNull("not into the next drive", model.heard(recording(engine, trip = "b"), 502.0).trans.value)
    }

    @Test fun aValueThatStopsArrivingGoesAwayWithItsTrend() {
        val model = DriveModel()
        for (t in 0..60) model.add(recording("0105" to 80.0), t.toDouble())
        assertNotNull(model.add(recording("0105" to 80.0), 61.0).coolantPerMinute)
        val gone = model.heard(recording(), 62.0)
        assertNull(gone.coolant.value)
        assertNull(gone.coolantPerMinute)
        assertEquals("the dial keeps it", 80.0, model.add(recording(), 63.0).coolant.value!!, 0.0)
    }

    @Test fun boostIsAboveOutsideAirAndHasNoTargetUnlessTheCarGivesOne() {
        val model = DriveModel()
        val without = model.add(recording("010B" to 186.0, "0133" to 100.0), 0.0)
        assertEquals(86.0, without.boost!!, 0.001)
        assertNull(without.boostTarget)
        val with = model.add(recording("010B" to 186.0, "0133" to 100.0, "0170.1" to 190.0), 1.0)
        assertEquals(90.0, with.boostTarget!!, 0.001)
        assertEquals("the outside air pressure of a moment ago still counts", 86.0, model.add(recording("010B" to 186.0), 2.0).boost!!, 0.001)
        assertNull("no barometer, no boost", DriveModel().add(recording("010B" to 186.0), 2.0).boost)
    }

    @Test fun theFordTargetIsComparedWithThePressureBeforeTheThrottle() {
        val turbo = sensors.filter { it.id != "0170.1" } + listOf(
            Sensor("22033E", "TCBP (kPa)", "Throttle inlet pressure", .5, true),
            Sensor("220466", "TCBP_DSD (kPa)", "Throttle inlet pressure target", .5, true),
        )
        fun state(vararg values: Pair<String, Double>) = recording(*values).copy(sensors = turbo)
        val model = DriveModel()
        // Closed throttle: 35 kPa in the manifold is no shortfall against a target of 101 before the throttle.
        val idle = model.add(state("010B" to 35.0, "0133" to 100.0, "22033E" to 101.0, "220466" to 101.0), 0.0)
        assertEquals(1.0, idle.boost!!, 0.001)
        assertEquals(1.0, idle.boostTarget!!, 0.001)
        assertTrue(idle.boostAtTurbo)
        model.add(state("0133" to 100.0, "22033E" to 120.0, "220466" to 180.0), 1.0)
        assertEquals(1.5, model.add(state("0133" to 100.0, "22033E" to 178.0, "220466" to 180.0), 2.5).boostSeconds!!, 0.001)
        val missing = model.heard(state("010B" to 35.0, "0133" to 100.0), 3.0)
        assertNull("a missing reading is a dash, not the manifold pressure", missing.boost)
        assertNull(missing.boostTarget)
    }

    @Test fun trimColoursEitherWayFromZeroAfterALongWhile() {
        fun after(short: Double, long: Double, seconds: Int = 21): DriveView {
            val model = DriveModel()
            for (t in 0 until seconds) model.add(recording("0106" to short, "0107" to long), t.toDouble())
            return model.add(recording("0106" to short, "0107" to long), seconds.toDouble())
        }
        assertEquals(Level.NONE, after(3.0, 4.0).trimLevel)
        assertEquals(Level.NONE, after(-4.0, -5.0).trimLevel)
        assertEquals(Level.WATCH, after(-5.0, -6.0).trimLevel)
        assertEquals(Level.OVER, after(-1.0, 22.0).trimLevel)
        assertEquals(Level.WATCH, after(-1.0, 14.0).trimLevel)
        assertEquals("driving does that all the time", Level.NONE, after(-1.0, 14.0, 15).trimLevel)
        assertEquals("far off counts sooner", Level.OVER, after(-1.0, 22.0, 12).trimLevel)
        assertEquals("but not at once", Level.NONE, after(-1.0, 22.0, 6).trimLevel)
    }

    /** The owner's wish of 2027-01-01: a cold engine in the morning runs low on trim by design. */
    @Test fun `a low trim is no warning while the engine warms up`() {
        fun after(trim: Double, coolant: Double?, seconds: Int = 40, before: Double? = coolant): DriveView {
            val model = DriveModel()
            fun row(water: Double?) = recording(*listOfNotNull("0106" to trim, "0107" to 0.0, water?.let { "0105" to it }).toTypedArray())
            model.add(row(before), 0.0)
            for (t in 1 until seconds) model.add(row(coolant), t.toDouble())
            return model.add(row(coolant), seconds.toDouble())
        }
        val cold = after(-13.0, 20.0)
        assertEquals(Level.NONE, cold.trimLevel)
        assertTrue(cold.trimWarmsUp)
        assertEquals("as low as the Edge goes", Level.NONE, after(-19.0, 5.0).trimLevel)
        assertEquals("lower than any cold start", Level.WATCH, after(-21.0, 20.0).trimLevel)
        assertEquals("far too much fuel, cold or not", Level.OVER, after(-27.0, 20.0).trimLevel)
        assertEquals("fuel added is not part of it", Level.WATCH, after(12.0, 20.0).trimLevel)
        assertEquals(Level.OVER, after(22.0, 20.0).trimLevel)
        assertFalse(after(12.0, 20.0).trimWarmsUp)
        assertFalse("a little low needs no words", after(-4.0, 20.0).trimWarmsUp)
        assertEquals("warm", Level.WATCH, after(-13.0, 85.0).trimLevel)
        assertFalse(after(-13.0, 85.0).trimWarmsUp)
        assertEquals("was warm already on this trip", Level.WATCH, after(-13.0, 60.0, before = 75.0).trimLevel)
        assertEquals("nobody knows how warm it is", Level.WATCH, after(-13.0, null).trimLevel)
    }

    @Test fun `warming up ends by itself and begins anew with a trip`() {
        val model = DriveModel()
        fun at(t: Int, trip: String = "a") = model.add(recording("0106" to -13.0, "0107" to 0.0, "0105" to 40.0, trip = trip), t.toDouble())
        for (t in 0..1200) assertEquals("$t s", Level.NONE, at(t).trimLevel)
        for (t in 1201..1225) at(t)
        assertEquals("20 minutes and still cold is no warm-up", Level.WATCH, at(1226).trimLevel)
        for (t in 1227..1260) at(t, "b")
        assertEquals(Level.NONE, at(1261, "b").trimLevel)
        assertTrue(at(1262, "b").trimWarmsUp)
    }

    @Test fun `the trim's yellow goes soon after it is back`() {
        val model = DriveModel()
        fun level(t: Int, trim: Double) = model.add(recording("0106" to 0.0, "0107" to trim), t.toDouble()).trimLevel
        for (t in 0..25) level(t, 12.0)
        assertEquals(Level.WATCH, level(26, 12.0))
        for (t in 27..30) level(t, 2.0)
        assertEquals("a short dip changes nothing", Level.WATCH, level(31, 12.0))
        for (t in 32..37) level(t, 2.0)
        for (t in 38..60) assertEquals("and stays away, $t s", Level.NONE, level(t, 2.0))
    }

    @Test fun `the two bars hold the long-term trim of the last minute`() {
        val model = DriveModel()
        fun at(t: Int, long: Double) = model.add(recording("0106" to 1.0, "0107" to long), t.toDouble()).trimLongRange
        assertEquals(2.0..2.0, at(0, 2.0))
        assertEquals(-7.0..2.0, at(10, -7.0))
        assertEquals(-7.0..14.8, at(30, 14.8))
        assertEquals("what is older than a minute no longer counts", 3.0..14.8, at(80, 3.0))
    }

    @Test fun trimNeedsBothParts() {
        val model = DriveModel()
        assertNull(model.add(recording("0106" to 2.0), 0.0).trimTotal)
        assertEquals(12.0, model.add(recording("0106" to 2.0, "0107" to 10.0), 1.0).trimTotal!!, 0.001)
    }

    @Test fun onlyFordReadingsThatWereNeverComparedAreMarked() {
        val state = recording("221E1C" to 60.0, "0105" to 80.0)
        val view = DriveModel().add(state, 0.0)
        assertTrue(view.trans.unproven)
        assertFalse(view.coolant.unproven)
        val compared = state.copy(sensors = state.sensors.map { it.copy(checked = true) })
        assertFalse(DriveModel().add(compared, 0.0).trans.unproven)
    }

    @Test fun limitsNeedSeconds() {
        val model = DriveModel()
        var view = DriveView()
        for (t in 0..4) view = model.add(recording("0105" to 103.0, "221E1C" to 106.0), t.toDouble())
        assertEquals(Level.NONE, view.coolantLevel)
        view = model.add(recording("0105" to 103.0, "221E1C" to 106.0), 5.0)
        assertEquals("yellow comes before red", Level.WATCH, view.coolantLevel)
        for (t in 6..11) view = model.add(recording("0105" to 109.0, "221E1C" to 106.0), t.toDouble())
        assertEquals(Level.OVER, view.coolantLevel)
        assertEquals(Level.WATCH, view.transLevel)
    }

    /** What was really read, without what only stays on the dials. */
    private fun DriveModel.heard(state: LiveState, now: Double): DriveView { add(state, now); return read }

    @Test fun lowVoltageCountsOnlyWithTheEngineRunning() {
        val off = DriveModel()
        val on = DriveModel()
        var offView = DriveView()
        var onView = DriveView()
        for (t in 0..60) onView = on.add(recording("0142" to 12.1, "010C" to 700.0), t.toDouble())
        assertEquals("the car lets it fall this far on purpose", Level.NONE, onView.voltsLevel)
        for (t in 61..70) onView = on.add(recording("0142" to 11.8, "010C" to 700.0), t.toDouble())
        assertEquals("a short dip", Level.NONE, onView.voltsLevel)
        for (t in 71..95) {
            offView = off.add(recording("0142" to 11.9, "010C" to 0.0), t.toDouble())
            onView = on.add(recording("0142" to 11.9, "010C" to 700.0), t.toDouble())
        }
        assertEquals(Level.NONE, offView.voltsLevel)
        assertEquals(Level.WATCH, onView.voltsLevel)
        assertEquals("no LOW beside 14 V", Level.NONE, on.add(recording("0142" to 14.0, "010C" to 700.0), 96.0).voltsLevel)
    }

    @Test fun movingHoldsThroughAStopButNotForEver() {
        val model = DriveModel()
        assertTrue(model.add(recording("010D" to 50.0), 0.0).moving)
        assertTrue(model.add(recording("010D" to 0.0), 5.0).moving)
        assertFalse(model.add(recording("010D" to 0.0), 11.0).moving)
    }

    @Test fun aNewTripStartsWithoutOldTrends() {
        val model = DriveModel()
        for (t in 0..60) model.add(recording("0105" to 80.0), t.toDouble())
        assertNull(model.add(recording("0105" to 80.0, trip = "b"), 61.0).coolantPerMinute)
    }

    /** SIMULATED: 24.2 rpm per km/h in top gear. */
    private class Drive4(val readings: Boolean, val inputScale: Double = 1.0) {
        private val model = DriveModel(Guides.RAV4)
        private val sensors = listOf(Sensor("010C", "RPM", "", 0.0, false), Sensor("010D", "VSS (km/h)", "", 0.0, false)) + if (!readings) emptyList() else
            listOf(Sensor("01F7", "NT (rpm)", "", 0.0, true), Sensor("01F8", "SHIFT_ST (code)", "", 0.0, true))
        private var now = 0.0

        fun drive(seconds: Int, gear: Int, kmh: Double, asked: Int = gear): DriveView {
            var view = DriveView()
            repeat(seconds) {
                val input = 24.2 * listOf(3.87, 2.15, 1.39, 1.0)[gear - 1] * kmh
                val values = mapOf("010C" to input * 1.03, "010D" to kmh, "01F7" to input * inputScale, "01F8" to asked.toDouble())
                view = model.add(LiveState(Phase.RECORDING, sensors = sensors, latest = values.filterKeys { id -> sensors.any { it.id == id } }, tripId = "a"), now)
                now += 1.0
            }
            return view
        }
    }

    @Test fun theGearShowsOnlyAfterAMinuteOfSteadyDriving() {
        val car = Drive4(readings = true)
        assertNull(car.drive(30, 3, 60.0).gear.value)
        assertEquals(3.0, car.drive(70, 3, 60.0).gear.value!!, 0.0)
        val fourth = car.drive(60, 4, 90.0)
        assertEquals(4.0, fourth.gear.value!!, 0.0)
        assertTrue("it rests on Toyota's own reading", fourth.gear.unproven)
        assertEquals(4, fourth.gearAsked)
        assertEquals(Level.NONE, fourth.gearLevel)
        assertEquals(.03 * 24.2 * 90, fourth.slip.value!!, .01)
        assertNull("standing still", car.drive(3, 1, 0.0).gear.value)
    }

    @Test fun anotherGearThanAskedForIsSaid() {
        val car = Drive4(readings = true)
        car.drive(80, 3, 60.0)
        car.drive(40, 4, 90.0)
        val wrong = car.drive(10, 3, 60.0, asked = 4)
        assertEquals(3.0, wrong.gear.value!!, 0.0)
        assertEquals(4, wrong.gearAsked)
        assertEquals(Level.WATCH, wrong.gearLevel)
    }

    @Test fun aWrongInputSpeedIsNotUsed() {
        val car = Drive4(readings = true, inputScale = .5)
        car.drive(80, 3, 60.0)
        val view = car.drive(40, 4, 90.0)
        assertEquals("by engine speed", 4.0, view.gear.value!!, 0.0)
        assertFalse(view.gear.unproven)
    }

    @Test fun withoutToyotasReadingsThereIsStillAGearButNoneAskedFor() {
        val car = Drive4(readings = false)
        car.drive(80, 2, 40.0)
        val view = car.drive(60, 3, 60.0)
        assertEquals(3.0, view.gear.value!!, 0.0)
        assertNull(view.gearAsked)
        assertNull(view.slip.value)
        assertEquals(Level.NONE, view.gearLevel)
    }

    @Test fun onlyWhatThisDriveAddsCounts() {
        val count = ByCylinder()
        count.add(listOf(0.0, 14.0, 0.0, 1.0))
        assertEquals("what was there before does not count", listOf(0, 0, 0, 0), count.added)
        count.add(listOf(0.0, 31.0, 1.0, 1.0))
        count.add(listOf(null, null, null, null))
        assertEquals("a missed reading changes nothing", listOf(0, 17, 1, 0), count.added)
        val anew = ByCylinder()
        anew.add(listOf(3.0, 9.0, 0.0, 0.0))
        anew.add(listOf(0.0, 0.0, 8.0, 0.0))
        assertEquals("the car began a new drive", listOf(0, 0, 8, 0), anew.added)
        assertNull("one cylinder never told", ByCylinder().apply { add(listOf(0.0, null, 9.0, 0.0)) }.added)
    }

    /** SIMULATED: 2000 turns a minute, so 1000 turns take 30 s. The car tells its counts every 20 s. */
    @Test fun aCylinderTurnsYellowNearTheCarsOwnLimitAndRedPastIt() {
        /** The worst level of cylinder 3 while it misses [per1000] times in 1000 turns for [seconds], and the one [later] seconds after that. */
        fun worst(per1000: Double, seconds: Int, later: Int = 0, cylinders: Int = 4): Pair<Level, Level> {
            val rate = MisfireRate(cylinders)
            var most = Level.NONE
            var last = Level.NONE
            var told = 40.0 // From the drive before.
            for (t in 0..seconds + later) {
                if (t % 20 == 0) told = 40 + Math.floor(per1000 * minOf(t, seconds) / 30.0)
                val all = rate.add(t.toDouble(), 2000.0, List(cylinders) { if (it == 2) told else 7.0 })
                assertTrue("the others stay grey", all.withIndex().all { (i, level) -> i == 2 || level == Level.NONE })
                last = all[2]
                most = maxOf(most, last)
            }
            return most to last
        }
        assertEquals("what the drive before left does not count", Level.NONE, worst(0.0, 600).first)
        assertEquals("a few far apart are normal", Level.NONE, worst(1.5, 600).first)
        assertEquals("they gather", Level.WATCH, worst(5.0, 600).first)
        assertEquals("a bit below the limit", Level.WATCH, worst(11.0, 600).first)
        assertEquals("past it", Level.OVER, worst(40.0, 120).first)
        assertEquals("it stays for some minutes", Level.OVER, worst(40.0, 120, 200).second)
        assertEquals("and then goes", Level.NONE, worst(40.0, 120, 420).second)
        assertEquals("three cylinders fire less often, so fewer are too many", Level.OVER, worst(13.0, 600, cylinders = 3).first)
        assertEquals("nothing told", List(4) { Level.NONE }, MisfireRate(4).add(0.0, null, listOf(null, null, null, null)))
    }

    @Test fun everyCylinderOfAnotherEngineCounts() {
        fun view(car: com.edge.core.CarProfile, counts: List<Double>, told: Int = counts.size): DriveView {
            val of = counts.indices.map { Sensor("06A${it + 2}", "MISSES_CYL${it + 1} (count)", "Misfires", 20.0, true) }
            return DriveModel(Guides.of(car)).add(LiveState(Phase.RECORDING, sensors = of, latest = of.indices.take(told).associate { of[it].id to counts[it] }, tripId = "a"), 0.0)
        }
        val v6 = view(com.edge.core.Cars.ECO27, listOf(1.0, 0.0, 2.0, 0.0, 13.0, 1.0))
        assertEquals(listOf(1, 0, 2, 0, 13, 1), v6.misfiresBy)
        assertEquals("no total of its own: the sum", Reading(17.0, unproven = true), v6.misfires)
        assertEquals(3, view(com.edge.core.Cars.ECO10, listOf(4.0, 0.0, 1.0)).misfiresBy.size)
        assertNull("a cylinder is missing, so no total", view(com.edge.core.Cars.ECO27, listOf(1.0, 0.0, 2.0, 0.0, 13.0, 1.0), told = 5).misfires.value)
    }

    @Test fun waitingShowsOnlyBatteryVoltage() {
        val model = DriveModel()
        assertEquals(12.6, model.add(LiveState(Phase.WAITING, volts = 12.6), 0.0).volts!!, 0.001)
        for (phase in listOf(Phase.NO_ADAPTER, Phase.CONNECTING, Phase.ERROR)) assertNull(model.add(LiveState(phase, volts = 12.6), 1.0).volts)
    }
}
