package com.edge.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/** When the gauges are dimmed: by the sun, never, or always. */
enum class DimChoice { AUTO, DAY, NIGHT }

/** Changed by hand on the Drive page: to [night] or to day, until the time [until] in ms. */
data class Flip(val night: Boolean, val until: Long)

/**
 * Is it day or night for the gauges, and how bright are they then. What the owner chose comes first, then what the car says, then the sun.
 *
 * The sun is an ESTIMATE from the date and the time zone alone, so that the app never has to ask where the phone is. The longitude is that of the
 * zone's standard time and the latitude a fixed one for the whole continent. That can be off by an hour, and at the edge of a wide zone by more.
 */
object NightLight {
    /** How long it takes from day to night. It begins at sunset, and ends at sunrise. */
    const val CHANGE_MS = 10 * 60_000L

    /** Never darker than this, as a part of the full brightness. */
    const val LEAST = .05f

    /** At least this bright while a gauge warns. */
    const val WARNING = .5f

    /** The brightest the car's own dash gets with its lamps on. MEASURED on the owner's Edge on 2026-12-31: 1 to 12 by the wheel, 17 with the lamps off. */
    const val CAR_NIGHT = 12

    private const val HOUR_MS = 3_600_000.0
    private const val DAY_MS = 24 * 3_600_000L
    private val SOUTH = listOf("Australia/", "Pacific/Auckland", "America/Argentina/", "America/Sao_Paulo", "America/Santiago")

    /** From 0, day, to 1, night. [car] is the car's own word on it. Null: it says nothing. */
    fun night(now: Long, zone: ZoneId, choice: DimChoice, flip: Flip? = null, car: Boolean? = null): Double = when {
        flip != null && flip.until - now in 1..DAY_MS -> part(flip.night) // Longer than a day: the phone's clock was wrong then.
        choice != DimChoice.AUTO -> part(choice == DimChoice.NIGHT)
        car != null -> part(car)
        else -> bySun(now, zone)
    }

    /** The other way round from how it is now. It lasts until the next change between day and night is over, so that nothing jumps then. */
    fun flip(now: Long, zone: ZoneId, choice: DimChoice, flip: Flip? = null, car: Boolean? = null): Flip =
        Flip(night(now, zone, choice, flip, car) < .5, changes(now, zone).first { it.begin + CHANGE_MS / 2 > now }.begin + CHANGE_MS)

    /** How bright the window is to be, or null: as the phone has it. [level] is the owner's choice for the night, [own] what the phone is set to. */
    fun brightness(night: Double, level: Float, own: Float, warns: Boolean): Float? {
        if (night <= 0) return null
        val dark = minOf(level, own).coerceAtLeast(LEAST) // The night is never brighter than the day.
        val light = own + (dark - own) * night.toFloat()
        return if (warns) maxOf(light, WARNING) else light
    }

    /** The car's own word on day or night, from the level of its dash. */
    fun word(dash: Int?): Boolean? = dash?.let { it <= CAR_NIGHT }

    /** How bright a night is. [most] is the owner's choice. That is for the brightest the car's wheel can do, and a dash turned lower takes the gauges down with it. */
    fun turned(most: Float, dash: Int?): Float =
        if (dash == null || dash > CAR_NIGHT || most <= LEAST) most else LEAST + (most - LEAST) * (dash.coerceAtLeast(1) - 1) / (CAR_NIGHT - 1)

    /** Sunrise and sunset of a day in ms, estimated. */
    fun sun(day: LocalDate, zone: ZoneId): Pair<Long, Long> {
        val standard = zone.rules.getStandardOffset(day.atStartOfDay(ZoneOffset.UTC).toInstant())
        val year = 2 * PI * (day.dayOfYear - .5) / 365.25
        // How far north the sun stands, and how many minutes it is ahead of the clock: the usual series by Spencer.
        val height = .006918 - .399912 * cos(year) + .070257 * sin(year) - .006758 * cos(2 * year) + .000907 * sin(2 * year) - .002697 * cos(3 * year) + .00148 * sin(3 * year)
        val ahead = 229.18 * (.000075 + .001868 * cos(year) - .032077 * sin(year) - .014615 * cos(2 * year) - .040849 * sin(2 * year))
        val north = Math.toRadians(latitude(zone.id))
        // The upper rim of the sun at the horizon, bent light included.
        val angle = (sin(Math.toRadians(-.833)) - sin(north) * sin(height)) / (cos(north) * cos(height))
        val half = acos(angle.coerceIn(-1.0, 1.0)) / PI * 12 * HOUR_MS
        // At the longitude of the standard time the sun is highest at 12, but for that.
        val noon = day.atStartOfDay(standard).toInstant().toEpochMilli() + 12 * HOUR_MS - ahead * 60_000
        return (noon - half).toLong() to (noon + half).toLong()
    }

    /** 40 north for America. Europe lies further north: with 40 there too, Berlin would be more than an hour off in June. */
    private fun latitude(zone: String) = when {
        SOUTH.any { zone.startsWith(it) } -> -35.0
        zone.startsWith("Africa/") -> 0.0
        zone.startsWith("Europe/") -> 48.0
        else -> 40.0
    }

    private class Change(val begin: Long, val toNight: Boolean)

    /** All of yesterday to the day after tomorrow, in their order. */
    private fun changes(now: Long, zone: ZoneId): List<Change> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (-1L..2L).flatMap { sun(today.plusDays(it), zone).let { (rise, set) -> listOf(Change(rise - CHANGE_MS, false), Change(set, true)) } }
    }

    /** It only follows the clock, so it goes one way at dusk and the other way at dawn, and never back and forth. */
    private fun bySun(now: Long, zone: ZoneId): Double {
        val last = changes(now, zone).last { it.begin <= now }
        val done = ((now - last.begin).toDouble() / CHANGE_MS).coerceIn(0.0, 1.0)
        return if (last.toNight) done else 1 - done
    }

    private fun part(night: Boolean) = if (night) 1.0 else 0.0
}
