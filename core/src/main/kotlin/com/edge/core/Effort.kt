package com.edge.core

import kotlin.math.abs

/**
 * Whether the engine works hard or changes quickly. Boost, rail pressure, slip and wastegate then move within tenths of a
 * second and are read more often, at the cost of what moves slowly anyway. Stays on for [HOLD_S], for what comes just after.
 */
internal class Effort {
    private var rpm: Double? = null
    private var until = Double.NEGATIVE_INFINITY

    fun add(now: Double, rpm: Double?, load: Double?): Boolean {
        val before = this.rpm
        val turning = rpm != null && rpm > 0
        if (turning && ((load ?: 0.0) >= LOAD || (before != null && before > 0 && abs(rpm!! - before) >= RPM_STEP))) until = now + HOLD_S
        this.rpm = rpm
        return now < until
    }

    private companion object {
        const val LOAD = 60.0
        const val RPM_STEP = 250.0
        const val HOLD_S = 3.0
    }
}
