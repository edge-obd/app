package com.edge.app

import com.edge.core.ChargeBefore
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.Sensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** No number of the Drive page goes blank on a drive, and an old one does not look like a new one. */
class HoldingTest {
    private val sensors = listOf(
        "010C" to "RPM", "010D" to "VSS (km/h)", "010B" to "MAP (kPa)", "0105" to "ECT (°C)", "0142" to "VPWR (V)", "0133" to "BARO (kPa)", "22033E" to "TCBP (kPa)", "220466" to "TCBP_DSD (kPa)",
        "0106" to "STFT1 (%)", "0107" to "LTFT1 (%)", "0123" to "FRP (kPa)", "221E1C" to "TFT (°C)", "221E14" to "TC_SLIPACT (1/min)", "2205FC" to "MISSES (count)", "010F" to "IAT (°C)",
    ).map { (id, header) -> Sensor(id, header, header, 1.0, id.startsWith("22")) }
    private val all = mapOf(
        "010C" to 2000.0, "010D" to 60.0, "010B" to 90.0, "0105" to 84.0, "0142" to 14.1, "0133" to 100.0, "22033E" to 130.0, "220466" to 132.0, "0106" to 1.0, "0107" to -4.0, "0123" to 6000.0,
        "221E1C" to 60.0, "221E14" to 12.0, "2205FC" to 3.0, "010F" to 20.0,
    )

    private fun state(values: Map<String, Double>, phase: Phase = Phase.RECORDING, trip: String? = "a", seconds: Double = 60.0) =
        LiveState(phase, sensors = sensors, latest = values, tripId = trip, seconds = seconds)

    private fun numbers(d: DriveView) = listOf(d.coolant.value, d.volts, d.boost, d.boostTarget, d.trimTotal, d.rail.value, d.trans.value, d.slip.value, d.misfires.value, d.intake, d.load)

    @Test fun `every single reading may be missing and nothing goes blank`() {
        for (lost in all.keys) {
            val model = DriveModel()
            val before = model.add(state(all), 0.0)
            assertTrue(numbers(before).none { it == null })
            for (t in 1..60) assertTrue("$lost lost for $t s", numbers(model.add(state(all - lost), t.toDouble())).none { it == null })
        }
    }

    @Test fun `what was not heard of for ten seconds is marked as old until it comes back`() {
        val model = DriveModel()
        model.add(state(all), 0.0)
        assertFalse(Part.SLIP in model.add(state(all - "221E14"), 5.0).old)
        val later = model.add(state(all - "221E14"), 12.0)
        assertEquals(setOf(Part.SLIP), later.old)
        assertEquals(12.0, later.slip.value!!, .0)
        val back = model.add(state(all + ("221E14" to 90.0)), 13.0)
        assertTrue(back.old.isEmpty())
        assertEquals(90.0, back.slip.value!!, .0)
    }

    @Test fun `the graphs get only what was read`() {
        val model = DriveModel()
        model.add(state(all), 0.0)
        assertEquals(84.0, model.add(state(all - "0105"), 2.0).coolant.value!!, .0)
        assertNull(model.read.coolant.value)
    }

    @Test fun `while the adapter connects again everything stays and is old, but not for ever`() {
        val model = DriveModel()
        model.add(state(all), 0.0)
        for (t in listOf(5, 60, 119)) {
            val gap = model.add(state(emptyMap(), Phase.CONNECTING, null, 0.0), t.toDouble())
            assertTrue("$t s", numbers(gap).none { it == null })
            assertTrue(Part.COOLANT in gap.old && Part.LOAD in gap.old)
            assertFalse("the buttons are there again", gap.moving)
        }
        assertTrue(numbers(model.add(state(emptyMap(), Phase.CONNECTING, null, 0.0), 121.0)).all { it == null })
    }

    @Test fun `a new drive takes over number by number`() {
        val model = DriveModel()
        model.add(state(all), 0.0)
        model.add(state(emptyMap(), Phase.CONNECTING, null, 0.0), 20.0)
        val first = model.add(state(mapOf("0105" to 85.0), trip = "b", seconds = 1.0), 40.0)
        assertEquals(85.0, first.coolant.value!!, .0)
        assertFalse(Part.COOLANT in first.old)
        assertEquals(12.0, first.slip.value!!, .0)
        assertTrue(Part.SLIP in first.old)
    }

    @Test fun `the charge of an earlier trip is marked as old until this one has its own`() {
        val model = DriveModel()
        val before = model.add(state(all).copy(chargeBefore = ChargeBefore(79, 0)), 0.0)
        assertEquals(79, before.charge)
        assertEquals(setOf(Part.CHARGE), before.old)
        val now = model.add(state(all).copy(charge = 74), 1.0)
        assertEquals(74, now.charge)
        assertTrue(now.old.isEmpty())
    }

    /** A hot engine whose reading is lost must not look like a cool one. */
    @Test fun `a warning stays with its number`() {
        val model = DriveModel()
        var view = DriveView()
        for (t in 0..10) view = model.add(state(all + ("0105" to 125.0)), t.toDouble())
        assertEquals(Level.OVER, view.coolantLevel)
        for (t in 11..40) view = model.add(state(all - "0105"), t.toDouble())
        assertEquals(125.0, view.coolant.value!!, .0)
        assertEquals(Level.OVER, view.coolantLevel)
        for (t in 41..50) view = model.add(state(all), t.toDouble())
        assertEquals(Level.NONE, view.coolantLevel)
    }

    @Test fun `no dashes on the page, also before the first reading`() {
        assertEquals(" ", show(null).orNothing())
        assertEquals(" ", "-- V".orNothing())
        assertEquals("-4", "-4".orNothing())
        assertEquals("" to "", extras(Runner.Live()).last().unit)
    }
}
