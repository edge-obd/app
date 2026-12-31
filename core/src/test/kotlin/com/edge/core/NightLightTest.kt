package com.edge.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightLightTest {
    private val york = ZoneId.of("America/New_York")
    private val berlin = ZoneId.of("Europe/Berlin")
    private val minute = 60_000L

    private fun at(text: String, zone: ZoneId = york) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun bySun(now: Long, zone: ZoneId = york) = NightLight.night(now, zone, DimChoice.AUTO)

    /** The right times are worked out for the real place of the city, on its clock with summer time. */
    @Test fun `sunrise and sunset are within an hour`() {
        for ((zone, day, true_) in listOf(
            Triple(york, "2026-06-21", "05:25" to "20:31"), Triple(york, "2026-12-21", "07:17" to "16:32"),
            Triple(berlin, "2026-06-21", "04:43" to "21:33"), Triple(berlin, "2026-12-21", "08:15" to "15:54"),
        )) {
            val (rise, set) = NightLight.sun(LocalDate.parse(day), zone)
            for ((said, right) in listOf(rise to true_.first, set to true_.second)) {
                val off = (said - LocalDate.parse(day).atTime(LocalTime.parse(right)).atZone(zone).toInstant().toEpochMilli()) / minute
                assertTrue("$zone $day $right: $off min off", abs(off) <= 60)
            }
        }
    }

    @Test fun `noon is day and midnight is night`() {
        for (zone in listOf("America/New_York", "America/Los_Angeles", "Europe/Berlin", "Australia/Sydney", "Asia/Tokyo", "UTC", "Pacific/Auckland").map { ZoneId.of(it) }) for (month in 1..12) {
            val day = "2026-%02d-15".format(month)
            assertEquals("$zone $day", 0.0, bySun(at("${day}T12:00", zone), zone), 0.0)
            assertEquals("$zone $day", 1.0, bySun(at("${day}T00:30", zone), zone), 0.0)
        }
        assertTrue("winter in July", NightLight.sun(LocalDate.parse("2026-07-01"), ZoneId.of("Australia/Sydney")).let { (rise, set) -> set - rise } < 11 * 60 * minute)
    }

    @Test fun `dusk and dawn go one way and without a jump`() {
        for (zone in listOf(york, berlin)) for (day in listOf("2026-03-08", "2026-06-21", "2026-11-01", "2026-12-31")) {
            val noon = at("${day}T12:00", zone)
            var last = 0.0
            var turned = 0
            for (i in 0..24 * 60) {
                val now = bySun(noon + i * minute, zone)
                assertTrue("$zone $day $i", abs(now - last) <= .11)
                if (i <= 12 * 60) assertTrue("evening: only darker", now >= last)
                if (i > 14 * 60) assertTrue("morning: only lighter", now <= last)
                if (now >= .5 != last >= .5) turned++
                last = now
            }
            assertEquals("$zone $day", 2, turned)
        }
    }

    @Test fun `the owner's choice comes first, then the car, then the sun`() {
        val (noon, midnight) = at("2026-12-30T12:00") to at("2026-12-30T00:30")
        assertEquals(1.0, NightLight.night(noon, york, DimChoice.NIGHT, car = false), 0.0)
        assertEquals(0.0, NightLight.night(midnight, york, DimChoice.DAY, car = true), 0.0)
        assertEquals("lamps on in the rain", 1.0, NightLight.night(noon, york, DimChoice.AUTO, car = true), 0.0)
        assertEquals(0.0, NightLight.night(midnight, york, DimChoice.AUTO, car = false), 0.0)
        assertEquals(1.0, NightLight.night(noon, york, DimChoice.DAY, Flip(true, noon + minute)), 0.0)
    }

    @Test fun `a flip by hand lasts until the next change between day and night`() {
        for ((from, night) in listOf("2026-12-30T14:00" to true, "2026-12-30T22:00" to false)) {
            val then = at(from)
            val flip = NightLight.flip(then, york, DimChoice.AUTO)
            assertEquals(from, night, flip.night)
            val (rise, set) = NightLight.sun(LocalDate.parse(if (night) "2026-12-30" else "2026-12-31"), york)
            assertEquals("until the change is over", if (night) set + NightLight.CHANGE_MS else rise, flip.until)
            var last = if (night) 1.0 else 0.0
            for (now in then..flip.until + 60 * minute step minute) {
                val seen = NightLight.night(now, york, DimChoice.AUTO, flip)
                assertEquals("no jump when it ends", last, seen, 0.0)
                last = seen
            }
            assertEquals("later the sun decides again", 1 - last, NightLight.night(flip.until + 16 * 60 * minute, york, DimChoice.AUTO, flip), 0.0)
            assertEquals("and back by hand", !night, NightLight.flip(then + minute, york, DimChoice.AUTO, flip).night)
        }
        // In the middle of dusk it does not end with the very change it was made against.
        val set = NightLight.sun(LocalDate.parse("2026-12-30"), york).second
        val late = NightLight.flip(set + 8 * minute, york, DimChoice.AUTO)
        assertFalse(late.night)
        assertEquals(NightLight.sun(LocalDate.parse("2026-12-31"), york).first, late.until)
        assertEquals("over a wrong clock", 0.0, NightLight.night(at("2026-12-30T12:00"), york, DimChoice.AUTO, Flip(true, at("2027-02-01T12:00"))), 0.0)
        // Over a choice in Settings too.
        val noon = at("2026-12-30T12:00")
        val day = NightLight.flip(noon, york, DimChoice.NIGHT)
        assertFalse(day.night)
        assertEquals(1.0, NightLight.night(day.until, york, DimChoice.NIGHT, day), 0.0)
    }

    @Test fun `how bright`() {
        assertNull("by day the phone decides, warning or not", NightLight.brightness(0.0, .25f, .8f, true))
        assertEquals(.25f, NightLight.brightness(1.0, .25f, .8f, false)!!, .001f)
        assertEquals("half way", .525f, NightLight.brightness(.5, .25f, .8f, false)!!, .001f)
        assertEquals("never brighter than the phone", .1f, NightLight.brightness(1.0, .25f, .1f, false)!!, .001f)
        assertEquals("never under 5 %", .05f, NightLight.brightness(1.0, .01f, .8f, false)!!, .001f)
        assertEquals("a warning", NightLight.WARNING, NightLight.brightness(1.0, .05f, .8f, true)!!, .001f)
        assertEquals("a night that is brighter stays", .7f, NightLight.brightness(1.0, .7f, .8f, true)!!, .001f)
    }
}
