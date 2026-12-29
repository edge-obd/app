package com.edge.core

import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * What a parked car takes from its battery. The owner's wish of 2026-12-29. Two sources:
 *   the charge as the car's body computer counts it, before and after a stop, in whole percent
 *   the voltage at the plug, MEASURED by the adapter now and then while the car is off, in steps of 0.1 V
 * What is lost comes from them. The load in milliamps is an ESTIMATE, because nobody told the app how large the battery is.
 */

/** The voltage at the plug with the engine off. */
data class PlugReading(val millis: Long, val volts: Double)

/** ASSUMED: a usual size for a car like this one. */
const val BATTERY_AH = 70

/** With more than this something charges the battery: the engine, or a charger. */
const val RESTING_BELOW = 13.2

/** Shorter stops say nothing: the car tells whole percents only. */
const val STOP_HOURS = 1.0

private const val PLUGGED_ABOVE = 6.0
private const val SETTLED_HOURS = 3.0 // A battery that was just charged stands higher for some hours, and falling from there is no loss.
private const val PERCENT_PER_VOLT = 125.0 // A lead battery at rest: about 0.2 V for a quarter of its charge.
private const val ONE_STEP = .15 // The adapter tells tenths. One step up or down can be nothing.
private const val HOUR = 3_600_000.0

/**
 * Asks the adapter alone for the voltage at the plug and lets go of it again. Nothing goes to the car, so a sleeping car goes on sleeping.
 * Null when the adapter is out of reach or does not answer.
 */
fun plugVolts(opener: LinkOpener): Double? = try {
    openAdapter(opener, RealPace()).use { it.voltage() }?.takeIf { it > PLUGGED_ABOVE }
} catch (e: AdapterError) {
    null
} catch (e: IOException) {
    null
}

/** The readings of the parked car, one line each: time and volts. They stay in this file on the phone. */
class PlugLog(private val file: File) {
    @Synchronized
    fun all(): List<PlugReading> = try {
        file.readLines().mapNotNull { line ->
            val (time, volts) = line.split(',').takeIf { it.size == 2 } ?: return@mapNotNull null
            PlugReading(time.toLongOrNull() ?: return@mapNotNull null, volts.toDoubleOrNull()?.takeIf(Double::isFinite) ?: return@mapNotNull null)
        }
    } catch (e: IOException) {
        emptyList()
    }

    /** False when it is not kept: the engine or a charger is running, or the last one was a moment ago. */
    @Synchronized
    fun add(reading: PlugReading): Boolean {
        if (reading.volts <= PLUGGED_ABOVE || reading.volts >= RESTING_BELOW) return false
        val before = all()
        if (before.lastOrNull()?.let { abs(reading.millis - it.millis) < APART_MS } == true) return false
        return try {
            file.parentFile?.mkdirs()
            if (before.size < MOST) file.appendText(line(reading)) else file.writeText((before.takeLast(MOST / 2) + reading).joinToString("", transform = ::line))
            true
        } catch (e: IOException) {
            false
        }
    }

    private fun line(reading: PlugReading) = "${reading.millis},${reading.volts}\n"

    companion object {
        const val APART_MS = 10 * 60_000L
        private const val MOST = 2000 // At one an hour nearly three months.
    }
}

/** What one stop took. [before] and [after] are the car's own count in percent, null when it did not tell. [lost] is null when nothing can be said. */
class Drain(val hours: Double, val before: Int?, val after: Int?, val lost: Double?, val plug: List<PlugReading>) {
    /** Told by the car, and not worked out from the voltage. */
    val byCar get() = before != null && after != null

    /** ESTIMATE of what the parked car takes all the time. Null when less was lost than can be told. */
    val milliamps: Int? get() = lost?.takeIf { it > 0 }?.let { tens(it / 100 * BATTERY_AH / hours * 1000) }

    /** When nothing was seen: it takes less than this, or a whole percent would be gone. Only the car's own count is that fine. */
    val under: Int? get() = if (lost == 0.0 && byCar && hours >= LONG) tens(BATTERY_AH / 100.0 / hours * 1000) else null

    private fun tens(value: Double) = maxOf(10, (value / 10).roundToInt() * 10)

    private companion object {
        const val LONG = 6.0
    }
}

/** The stop from [left] to [back], or null when it was too short to say anything. [plug] may hold readings of other times too. */
fun drainOf(left: Long, back: Long, before: Int?, after: Int?, plug: List<PlugReading>): Drain? {
    val hours = (back - left) / HOUR
    if (hours < STOP_HOURS) return null
    val here = plug.filter { it.millis in left..back }.sortedBy { it.millis }
    val lost = if (before != null && after != null) maxOf(0, before - after).toDouble() else byVoltage(here.filter { it.millis >= left + SETTLED_HOURS * HOUR }, hours)
    return Drain(hours, before, after, lost, here)
}

/** Percent over the whole stop, from readings that begin once the battery has settled. A few hours say nothing about days. */
private fun byVoltage(settled: List<PlugReading>, hours: Double): Double? {
    if (settled.size < 2) return null
    val span = (settled.last().millis - settled.first().millis) / HOUR
    if (span < maxOf(SETTLED_HOURS, hours / 2)) return null
    val fell = settled.first().volts - settled.last().volts
    return if (fell < ONE_STEP) 0.0 else minOf(100.0, fell * PERCENT_PER_VOLT * hours / span)
}

private fun timeOf(hours: Double) = if (hours < 48) "${hours.roundToInt()} h" else "${(hours / 24).roundToInt()} days"

/** For the start of a drive: how much is gone, over how long, and how much the car took all that time. */
fun drainText(drain: Drain): String {
    val time = "Parked ${timeOf(drain.hours)}"
    val lost = drain.lost ?: return "$time. Too few battery readings to tell the drain."
    val counts = if (drain.byCar) " (${drain.before} % to ${drain.after} %)" else ""
    val load = drain.milliamps?.let { " Vampire load about $it mA." } ?: drain.under?.let { " Vampire load under $it mA." } ?: ""
    return when {
        lost > 0 -> "$time: about ${lost.roundToInt()} % of the battery lost$counts.$load Estimate."
        drain.byCar && drain.after!! > drain.before!! -> "$time: no loss seen$counts. The car counts anew after a rest."
        drain.byCar -> "$time: less than 1 % of the battery lost$counts.$load" + if (load.isEmpty()) "" else " Estimate."
        else -> "$time: no loss seen at the plug."
    }
}

/** The measured voltages of a stop in a few words. Empty with less than two. */
fun plugText(readings: List<PlugReading>): String {
    val (first, last) = (readings.firstOrNull() ?: return "") to readings.last()
    if (readings.size < 2) return ""
    return "At the plug with the car off: ${first.volts} V, then ${last.volts} V ${timeOf((last.millis - first.millis) / HOUR)} later. ${readings.size} readings."
}
