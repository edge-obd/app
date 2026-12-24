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

    @Test fun aValueThatStopsArrivingGoesAwayWithItsTrend() {
        val model = DriveModel()
        for (t in 0..60) model.add(recording("0105" to 80.0), t.toDouble())
        assertNotNull(model.add(recording("0105" to 80.0), 61.0).coolantPerMinute)
        val gone = model.add(recording(), 62.0)
        assertNull(gone.coolant.value)
        assertNull(gone.coolantPerMinute)
    }

    @Test fun boostIsAboveOutsideAirAndHasNoTargetUnlessTheCarGivesOne() {
        val model = DriveModel()
        val without = model.add(recording("010B" to 186.0, "0133" to 100.0), 0.0)
        assertEquals(86.0, without.boost!!, 0.001)
        assertNull(without.boostTarget)
        val with = model.add(recording("010B" to 186.0, "0133" to 100.0, "0170.1" to 190.0), 1.0)
        assertEquals(90.0, with.boostTarget!!, 0.001)
        assertNull("no barometer, no boost", model.add(recording("010B" to 186.0), 2.0).boost)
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
        val missing = model.add(state("010B" to 35.0, "0133" to 100.0), 3.0)
        assertNull("a missing reading is a dash, not the manifold pressure", missing.boost)
        assertNull(missing.boostTarget)
    }

    @Test fun trimColoursEitherWayFromZeroAfterAWhile() {
        fun after(short: Double, long: Double): DriveView {
            val model = DriveModel()
            for (t in 0..5) model.add(recording("0106" to short, "0107" to long), t.toDouble())
            return model.add(recording("0106" to short, "0107" to long), 6.0)
        }
        assertEquals(Level.NONE, after(3.0, 4.0).trimLevel)
        assertEquals(Level.WATCH, after(-4.0, -5.0).trimLevel)
        assertEquals(Level.OVER, after(-1.0, 17.0).trimLevel)
        assertEquals(Level.WATCH, after(-1.0, 14.0).trimLevel)
        assertEquals("one sample is not enough", Level.NONE, DriveModel().add(recording("0106" to 0.0, "0107" to 14.0), 0.0).trimLevel)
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
        for (t in 0..4) view = model.add(recording("0105" to 103.0, "221E1C" to 100.0), t.toDouble())
        assertEquals(Level.NONE, view.coolantLevel)
        view = model.add(recording("0105" to 103.0, "221E1C" to 100.0), 5.0)
        assertEquals("yellow comes before red", Level.WATCH, view.coolantLevel)
        for (t in 6..11) view = model.add(recording("0105" to 109.0, "221E1C" to 100.0), t.toDouble())
        assertEquals(Level.OVER, view.coolantLevel)
        assertEquals(Level.WATCH, view.transLevel)
    }

    @Test fun lowVoltageCountsOnlyWithTheEngineRunning() {
        val off = DriveModel()
        val on = DriveModel()
        var offView = DriveView()
        var onView = DriveView()
        for (t in 0..8) {
            offView = off.add(recording("0142" to 11.9, "010C" to 0.0), t.toDouble())
            onView = on.add(recording("0142" to 11.9, "010C" to 700.0), t.toDouble())
        }
        assertEquals(Level.NONE, offView.voltsLevel)
        assertEquals(Level.WATCH, onView.voltsLevel)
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

    @Test fun waitingShowsOnlyBatteryVoltage() {
        val model = DriveModel()
        assertEquals(12.6, model.add(LiveState(Phase.WAITING, volts = 12.6), 0.0).volts!!, 0.001)
        for (phase in listOf(Phase.NO_ADAPTER, Phase.CONNECTING, Phase.ERROR)) assertNull(model.add(LiveState(phase, volts = 12.6), 1.0).volts)
    }
}
