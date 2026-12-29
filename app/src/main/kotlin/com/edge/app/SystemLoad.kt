package com.edge.app

/**
 * The total load of the car, 0 to 100: engine, transmission, turbo and alternator together. The owner's wishes of 2026-12-27 and 2026-12-28.
 * CALCULATED, with ASSUMED weights. 100 is as much as this engine ever gave.
 *
 * The engine: its force, times what the torque converter makes of it while it slips, so the transmission's work is in it.
 * [ownScale]: the 2.0L of the Edge. Its force goes by the pressure in the manifold: MEASURED up to 228 kPa on the drives of December 2026,
 * about 47 at idle. Its own "engine load" says 36 % at idle, because it compares with what is possible at that speed of the engine.
 * Right after a cold start the engine burns late on purpose, to heat the catalyst: MEASURED 86 kPa at a standstill with the spark at 10 to 16 degrees after
 * the top. Little of that becomes force, so [spark] takes its part off, only while the car [stands]. How much is ASSUMED.
 * Other cars have only that one. That a converter makes up to 1.9 times the force of it at a standstill is ASSUMED, a usual value.
 *
 * In plain power the others would never be seen beside the engine: 40 A are half a kilowatt. So each is judged against its own most, and fills a part of the
 * room that the engine leaves. In a full pull there is none left: the boost is in the pressure of the manifold already and does not count twice.
 * [amps] of the alternator, MEASURED 14 to 77 while the engine runs. [turbo] is its pressure above the outside air in kPa. What a car does not tell is left out.
 */
internal fun systemLoad(
    rpm: Double?, manifold: Double?, engineLoad: Double?, slip: Double?, ownScale: Boolean, spark: Double? = null, stands: Boolean = false,
    amps: Double? = null, turbo: Double? = null,
): Double? {
    if (rpm == null) return null
    if (rpm <= 0) return 0.0
    val late = if (stands && spark != null) (1 + LATE * spark).coerceIn(.4, 1.0) else 1.0
    val engine = late * (if (ownScale && manifold != null) (manifold - EMPTY) / (FULL - EMPTY) * 100 else engineLoad ?: return null).coerceIn(0.0, 100.0)
    val turns = if (slip == null) 1.0 else ((rpm - slip) / rpm).coerceIn(0.0, 1.0)
    val drive = (engine * (1 + MORE * ((COUPLED - turns) / COUPLED).coerceAtLeast(0.0))).coerceAtMost(100.0)
    fun left(value: Double?, most: Double, weight: Double) = 1 - weight * ((value ?: 0.0) / most).coerceIn(0.0, 1.0)
    return 100 - (100 - drive) * left(amps, MOST_AMPS, ALTERNATOR) * left(turbo, MOST_TURBO, TURBO)
}

/** The most seen on the drives of December 2026, rounded up, and how much of the free room each may fill. */
private const val MOST_AMPS = 80.0
private const val MOST_TURBO = 130.0
private const val ALTERNATOR = .15
private const val TURBO = .10

private const val EMPTY = 30.0
private const val FULL = 225.0
private const val MORE = .9
private const val LATE = .035

/** From here on the converter only passes the force on. */
private const val COUPLED = .85
