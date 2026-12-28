package com.edge.core

import kotlin.math.abs

/**
 * How much a reading is wanted now, when the car is asked less (see [EngineSettings.light]): how far the last value has probably moved since
 * it was read. What changes is asked for more often, what stands still less often, and the most requests a second stay the same.
 *
 * SIMULATED on 2026-12-27 with eight recorded drives of the Edge, against fixed times for each reading: what the dials show was 16 % nearer
 * to the truth over Bluetooth with 4 % fewer requests, and 18 % over USB with 5 % more.
 */
internal class Need(private val weight: Double, private val spans: Map<String, Double>, private val interval: Double, private val stirred: Boolean, /** Boost and slip. */ val first: Boolean) {
    private var rate = .05 / interval // Parts of its usual range in a second.
    private var last: Map<String, Double> = emptyMap()
    private var at: Double? = null

    fun read(now: Double, values: Map<String, Double>) {
        val moved = spans.maxOf { (id, span) -> last[id]?.let { before -> values[id]?.let { abs(it - before) / span } } ?: 0.0 }
        at?.let { rate += SMOOTH * (moved / maxOf(.3, now - it) - rate) }
        last = values.filterKeys { it in spans }
        at = now
    }

    /** 1 and more: it is time. [waited]: seconds since it was asked for. */
    fun due(waited: Double, stir: Double): Double {
        if (waited < SOONEST * interval) return 0.0
        val moved = (rate * (if (stirred) 1 + STIR * stir else 1.0) + DRIFT) * waited
        return maxOf(weight * minOf(moved, 9.0) / ENOUGH, waited / (LATEST * interval))
    }

    companion object {
        private const val SMOOTH = .4
        private const val STIR = 3.0
        private const val DRIFT = .0006 // Nothing stands still for ever.
        private const val ENOUGH = .03 // Of the usual range.
        private const val SOONEST = .4

        /** At the latest after so many times its usual interval. */
        const val LATEST = 4.0

        /** From the lowest to the highest usual value, MEASURED on the Edge (5 % to 95 % of the time), and what a dial needs most. */
        private val SPANS = mapOf(
            "0123" to 6800.0, "010D" to 114.0, "0106" to 14.0, "0105" to 15.0, "0107" to 16.0, "0142" to 1.8, "010F" to 46.0, "0146" to 13.0, "0133" to 5.0,
            "22033E" to 34.0, "221E14" to 750.0, "221E1C" to 64.0, "2205FC" to 24.0, "2203CA" to 42.0, "220462" to 100.0,
        )
        private val WEIGHTS = mapOf("22033E" to 2.2, "221E14" to 2.0, "221E1C" to 2.0, "0123" to 1.2, "0105" to 1.2, "2205FC" to .7, "2203CA" to .7, "220462" to .4)

        /** What follows the engine: when that is stirred up, these move at once. */
        private val QUICK = setOf("0123", "22033E", "221E14", "220462")

        private val FIRST = setOf("22033E", "221E14")

        /** Null for what keeps its fixed time, such as the misfire count: it stands still until the moment it matters. */
        fun of(keys: List<String>, interval: Double): Need? {
            val spans = SPANS.filterKeys { it in keys }
            return if (spans.isEmpty()) null else Need(keys.maxOf { WEIGHTS[it] ?: 1.0 }, spans, interval, keys.any { it in QUICK }, keys.any { it in FIRST })
        }
    }
}

/** How much the engine is stirred up: quick changes of speed and manifold pressure, fading away within some rows. */
internal class Stir {
    private var rpm: Double? = null
    private var pressure: Double? = null
    var now = 0.0
        private set

    fun add(rpm: Double?, pressure: Double?) {
        fun step(value: Double?, before: Double?, span: Double) = if (value == null || before == null) 0.0 else 2 * abs(value - before) / span
        now = maxOf(.7 * now, minOf(1.5, step(rpm, this.rpm, 1550.0) + step(pressure, this.pressure, 104.0)))
        rpm?.let { this.rpm = it }
        pressure?.let { this.pressure = it }
    }
}
