package com.edge.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ResponseTest {
    @Test fun trendGivesUnitsPerMinute() {
        val trend = Trend()
        for (t in 0..100) trend.add(t.toDouble(), 20 + t * 2.0 / 60)
        assertEquals(2.0, trend.perMinute(100.0)!!, 0.001)
    }

    @Test fun trendWaitsForEnoughData() {
        val trend = Trend()
        for (t in 0..44) trend.add(t.toDouble(), 20.0 + t)
        assertNull(trend.perMinute(44.0))
        trend.add(45.0, 65.0)
        assertNotNull(trend.perMinute(45.0))
    }

    @Test fun trendUsesOnlyTheLastTwoMinutes() {
        val trend = Trend()
        for (t in 0..300) trend.add(t.toDouble(), if (t < 170) t.toDouble() else 170.0)
        assertEquals(0.0, trend.perMinute(300.0)!!, 0.001)
    }

    @Test fun trendEndsWhenDataStopsAndStartsOverAfterAGap() {
        val trend = Trend()
        for (t in 0..60) trend.add(t.toDouble(), 50.0)
        trend.add(65.0, null)
        assertNotNull(trend.perMinute(65.0))
        assertNull(trend.perMinute(69.0))
        trend.add(70.0, 90.0)
        assertNull(trend.perMinute(70.0))
    }

    @Test fun boostTimeRunsFromAskingToReaching() {
        val timer = BoostTimer()
        timer.add(0.0, 0.0, 5.0)
        timer.add(1.0, 5.0, 80.0)
        timer.add(1.5, 40.0, 85.0)
        assertNull(timer.lastSeconds)
        timer.add(2.2, 79.0, 85.0)
        assertEquals(1.2, timer.lastSeconds!!, 0.001)
    }

    @Test fun boostTimeNeedsATarget() {
        val timer = BoostTimer()
        for (t in 0..20) timer.add(t * 0.2, t * 5.0, null)
        assertNull(timer.lastSeconds)
    }

    @Test fun boostTimeIsDroppedWhenTheDriverLiftsOrDataIsMissing() {
        val lifted = BoostTimer()
        lifted.add(0.0, 5.0, 80.0)
        lifted.add(0.5, 30.0, 0.0)
        lifted.add(1.0, 80.0, 80.0)
        assertNull(lifted.lastSeconds)

        val gap = BoostTimer()
        gap.add(0.0, 5.0, 80.0)
        gap.add(5.0, 80.0, 80.0)
        assertNull(gap.lastSeconds)
    }

    @Test fun colourIgnoresAShortSpike() {
        val hold = ColourHold()
        for (i in 0..50) assertEquals(Level.NONE, hold.update(i * 0.2, Level.NONE))
        assertEquals(Level.NONE, hold.update(10.2, Level.OVER))
        assertEquals(Level.NONE, hold.update(10.7, Level.OVER))
        for (i in 0..50) assertEquals(Level.NONE, hold.update(11 + i * 0.2, Level.NONE))
    }

    @Test fun colourChangesAfterFiveSecondsBothWays() {
        val hold = ColourHold()
        for (t in 0..4) assertEquals(Level.NONE, hold.update(t.toDouble(), Level.OVER))
        assertEquals(Level.OVER, hold.update(5.0, Level.OVER))
        for (t in 6..10) assertEquals(Level.OVER, hold.update(t.toDouble(), Level.NONE))
        assertEquals(Level.NONE, hold.update(11.0, Level.NONE))
    }

    @Test fun colourStillWarnsWhenAReadingSwingsAroundTheUpperLimit() {
        val hold = ColourHold()
        var level = Level.NONE
        for (t in 0..10) level = hold.update(t.toDouble(), if (t % 2 == 0) Level.WATCH else Level.OVER)
        assertEquals(Level.WATCH, level)
    }

    @Test fun missingDataIsGreyAtOnce() {
        val hold = ColourHold()
        for (t in 0..6) hold.update(t.toDouble(), Level.OVER)
        assertEquals(Level.NONE, hold.update(6.2, null))
        assertEquals(Level.NONE, hold.update(6.4, Level.OVER))
    }

    @Test fun numbersAndDashes() {
        assertEquals("--", show(null))
        assertEquals("--", show(Double.NaN))
        assertEquals("84", show(84.2))
        assertEquals("0.0", show(-0.04, 1))
        assertEquals("+1.5", show(1.5, 1, signed = true))
        assertEquals("-1.5", show(-1.5, 1, signed = true))
        assertEquals("0.0", show(0.0, 1, signed = true))
        assertEquals("01:05", showTime(65.0))
        assertEquals("1:00:01", showTime(3601.0))
        assertEquals("°C", unitOf("TFT (°C)"))
        assertEquals("rpm", unitOf("TC_SLIPACT (1/min)"))
        assertEquals("rpm", unitOf("RPM"))
        assertEquals("", unitOf("GEARCODE (code)"))
        assertEquals("2.60 K PSI", valueText("FRP (kPa)", 17900.0) { show(it) })
        assertEquals("31.9 PSI absolute", valueText("TCBP (kPa)", 220.0) { show(it) })
        assertEquals("65 PSI", valueText("LPFP_ACT (kPa)", 450.0) { show(it) })
        assertEquals("-- K PSI", valueText("FRP_DSD (kPa)", null) { show(it) })
        assertEquals("101 kPa", valueText("BARO (kPa)", 101.0) { show(it) })
    }
}
