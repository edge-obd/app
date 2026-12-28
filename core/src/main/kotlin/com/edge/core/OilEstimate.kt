package com.edge.core

import kotlin.math.exp
import kotlin.math.min

/**
 * Engine oil temperature worked out from other readings, for a car that does not give it. ESTIMATE, never compared with a measured oil
 * temperature: the 2.0L EcoBoost here refuses every known request, and FORScan has none either (2026-12-26).
 *
 * One lump of oil and the metal around it. Heat comes in from friction and the pistons, goes to or comes from the coolant, and leaves
 * through the pan to the outside air. The idea is in patents US6681172 and US8019568. All numbers are ASSUMED sizes for a 2.0L with
 * about 5 L of oil and a coolant-fed oil cooler. The result goes on the dial only, never into a recording.
 */
class OilEstimate {
    private var oil: Double? = null
    private var at = 0.0

    /** [now] in seconds. °C, kPa in the manifold, km/h, and [running]: seconds since the engine was started. Null until it can say something. */
    fun add(
        now: Double, coolant: Double?, rpm: Double?, manifold: Double?, kmh: Double?, outside: Double?, intake: Double?, trans: Double?, running: Double?
    ): Double? {
        if (coolant == null || rpm == null) return oil.takeIf { now - at < HOLD_S }
        val before = oil
        if (before == null || now - at > KEEP_S || now < at) {
            if (running == null || trans == null) return null // Without them the start would be a blind guess.
            oil = begin(coolant, trans, running)
        } else if (rpm > 0) {
            var left = now - at
            var t: Double = before
            while (left > 0) { // Small steps, so that a gap in the readings cannot swing it.
                val step = min(left, 5.0)
                t += step * flow(t, coolant, rpm, manifold ?: 40.0, kmh ?: 0.0, outside ?: intake ?: 15.0, intake ?: 20.0) / STORES
                left -= step
            }
            oil = t
        }
        at = now
        return oil
    }

    companion object {
        private const val STORES = 40.0 // kJ per degree, oil with the metal that warms along
        private const val HOLD_S = 10.0
        private const val KEEP_S = 600.0
        private const val LAG_S = 600.0

        /** A drive that is recorded from the middle: the transmission still shows how cold it all was, the time since the start how far the oil came. */
        internal fun begin(coolant: Double, trans: Double, running: Double): Double {
            val warm = coolant + 3
            return warm - (warm - min(coolant, trans)) * exp(-running.coerceAtLeast(0.0) / LAG_S)
        }

        /** kW into the oil. */
        internal fun flow(oil: Double, coolant: Double, rpm: Double, manifold: Double, kmh: Double, outside: Double, intake: Double): Double {
            val air = .0020 * rpm / 120 * manifold / (.287 * (intake + 273.15)) * .9 // kg a second through a 2.0L
            val burned = air / 14.7 * 43_000
            val friction = .8 * rpm / 1000 * (1 + rpm / 6000)
            return friction + .02 * burned + (.04 + .05 * rpm / 1000) * (coolant - oil) - (.008 + .0002 * kmh) * (oil - outside)
        }
    }
}
