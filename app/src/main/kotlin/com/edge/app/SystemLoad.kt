package com.edge.app

/**
 * How hard engine and transmission work together, 0 to 100: the owner's wish of 2026-12-27, instead of the time of the trip.
 * CALCULATED: the force of the engine, times what the torque converter makes of it while it slips. 100 is as much as this engine ever gave.
 *
 * [ownScale]: the 2.0L of the Edge. Its force goes by the pressure in the manifold: MEASURED up to 228 kPa on the drives of December 2026,
 * about 47 at idle. Its own "engine load" says 36 % at idle, because it compares with what is possible at that speed of the engine.
 * Right after a cold start the engine burns late on purpose, to heat the catalyst: MEASURED 86 kPa at a standstill with the spark at 10 to 16 degrees after
 * the top. Little of that becomes force, so [spark] takes its part off, only while the car [stands]. How much is ASSUMED.
 * Other cars have only that one. That a converter makes up to 1.9 times the force of it at a standstill is ASSUMED, a usual value.
 */
internal fun systemLoad(rpm: Double?, manifold: Double?, engineLoad: Double?, slip: Double?, ownScale: Boolean, spark: Double? = null, stands: Boolean = false): Double? {
    if (rpm == null) return null
    if (rpm <= 0) return 0.0
    val late = if (stands && spark != null) (1 + LATE * spark).coerceIn(.4, 1.0) else 1.0
    val engine = late * (if (ownScale && manifold != null) (manifold - EMPTY) / (FULL - EMPTY) * 100 else engineLoad ?: return null).coerceIn(0.0, 100.0)
    val turns = if (slip == null) 1.0 else ((rpm - slip) / rpm).coerceIn(0.0, 1.0)
    return (engine * (1 + MORE * ((COUPLED - turns) / COUPLED).coerceAtLeast(0.0))).coerceAtMost(100.0)
}

private const val EMPTY = 30.0
private const val FULL = 225.0
private const val MORE = .9
private const val LATE = .035

/** From here on the converter only passes the force on. */
private const val COUPLED = .85
