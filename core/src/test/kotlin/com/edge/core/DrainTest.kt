package com.edge.core

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** SIMULATED: made-up stops and a made-up adapter. */
class DrainTest {
    @get:Rule val temp = TemporaryFolder()
    private val hour = 3_600_000L
    private fun at(hours: Double, volts: Double) = PlugReading((hours * hour).toLong(), volts)
    private fun said(hours: Double, before: Int?, after: Int?, vararg plug: PlugReading) = drainOf(0, (hours * hour).toLong(), before, after, plug.toList())?.let(::drainText)

    @Test fun `the car's own count goes first`() {
        assertEquals("Parked 14 h: about 4 % of the battery lost (90 % to 86 %). Vampire load about 200 mA. Estimate.", said(14.0, 90, 86, at(4.0, 12.7), at(13.0, 12.6)))
        assertEquals("Parked 14 h: less than 1 % of the battery lost (90 % to 90 %). Vampire load under 50 mA. Estimate.", said(14.0, 90, 90))
        assertEquals("too short for a number of the load", "Parked 2 h: less than 1 % of the battery lost (90 % to 90 %).", said(2.0, 90, 90))
        assertEquals("Parked 14 h: no loss seen (84 % to 90 %). The car counts anew after a rest.", said(14.0, 84, 90))
        assertEquals("Parked 3 days: about 12 % of the battery lost (90 % to 78 %). Vampire load about 120 mA. Estimate.", said(72.0, 90, 78))
        assertNull("a short stop", said(.9, 90, 80))
    }

    @Test fun `without it the voltage of a settled battery tells`() {
        val fell = arrayOf(at(.1, 13.0), at(4.0, 12.7), at(8.0, 12.6), at(14.0, 12.5))
        assertEquals("Parked 14 h: about 35 % of the battery lost. Vampire load about 1750 mA. Estimate.", said(14.0, null, 60, *fell))
        assertEquals("one step is nothing", "Parked 15 h: no loss seen at the plug.", said(15.0, null, null, at(4.0, 12.7), at(14.0, 12.6)))
        val few = "Parked 15 h. Too few battery readings to tell the drain."
        assertEquals("the first hours after a drive are no loss", few, said(15.0, null, null, at(.1, 13.0), at(2.0, 12.7)))
        assertEquals(few, said(15.0, null, null))
        assertEquals("half a day says nothing about four days", "Parked 4 days. Too few battery readings to tell the drain.", said(96.0, null, null, *fell))
        assertEquals("another stop", few, said(15.0, 90, null, at(-9.0, 12.7), at(-1.0, 12.2)))
    }

    @Test fun `the log keeps a parked car only`() {
        val log = PlugLog(temp.root.resolve("deep/parked.csv"))
        assertEquals(emptyList<PlugReading>(), log.all())
        assertTrue(log.add(at(0.0, 12.9)))
        assertFalse("a moment later", log.add(at(.1, 12.9)))
        assertFalse("the engine runs", log.add(at(1.0, 14.1)))
        assertFalse("not in a car", log.add(at(1.0, 0.4)))
        assertTrue(log.add(at(1.0, 12.7)))
        temp.root.resolve("deep/parked.csv").appendText("cut off he")
        assertEquals("a damaged line is left out", listOf(at(0.0, 12.9), at(1.0, 12.7)), log.all())
        assertEquals("At the plug with the car off: 12.9 V, then 12.7 V 1 h later. 2 readings.", plugText(log.all()))
        assertEquals("", plugText(log.all().take(1)))
    }

    @Test fun `the log does not grow for ever`() {
        val log = PlugLog(temp.newFile())
        repeat(2005) { log.add(at(it.toDouble(), 12.7)) }
        assertTrue(log.all().size in 1000..2000)
        assertEquals(at(2004.0, 12.7), log.all().last())
    }

    @Test fun `reading the voltage sends nothing to the car`() {
        val car = Car(FakePace(), volts = "12.6V", awake = false)
        assertEquals(12.6, plugVolts(object : LinkOpener { override fun open(baud: Int) = car })!!, 0.0)
        assertEquals(emptyList<String>(), car.carRequests())
        assertNull("not in a car", plugVolts(object : LinkOpener { override fun open(baud: Int) = Car(FakePace(), volts = "0.3V") }))
        assertNull(plugVolts(object : LinkOpener { override fun open(baud: Int): SerialLink = throw IOException("out of reach") }))
        assertNull(plugVolts(object : LinkOpener { override fun open(baud: Int): SerialLink? = null }))
    }
}
