package com.edge.app

import com.edge.core.TroubleCodes

/** The checks that run all the time. States leave them out when they count unfinished ones. */
private val STEADY = setOf("Misfire", "Fuel system", "Components")
private const val VAPOR = "Fuel vapor leaks"

/** California passes a car with a permanent code after this much driving since clearing. */
private const val PERMANENT_WARM_UPS = 15
private const val PERMANENT_KM = 322

/** What the codes mean for an emissions test, by the published rules of New York, Texas and California for gasoline cars from 2001 on. */
class Readiness(val text: String, val level: Level)

/** What the car did not tell is said, never taken as a pass. */
fun readinessOf(codes: TroubleCodes): Readiness {
    if (codes.lamp == true || !codes.stored.isNullOrEmpty()) return Readiness("It would fail now: ${if (codes.lamp == true) "the warning light is on" else "a code is stored"}.", Level.WATCH)
    val checks = codes.checks
    if (codes.lamp == null || codes.stored == null || checks.isNullOrEmpty()) return Readiness("Cannot tell. The car did not give everything.", Level.NONE)
    val open = checks.filterValues { !it }.keys - STEADY
    val permanent = !codes.permanent.isNullOrEmpty()
    val driven = (codes.warmUps ?: 0) >= PERMANENT_WARM_UPS && (codes.clearedKm ?: 0) >= PERMANENT_KM
    val california = when {
        permanent && !driven -> " California would fail it for the permanent code."
        codes.permanent == null -> " California also looks at permanent codes, which this car did not give."
        open.isNotEmpty() && open != setOf(VAPOR) -> " California would not take it: there only the vapor check may be open."
        else -> ""
    }
    return when (open.size) {
        0 -> Readiness("Ready: every check that counts is finished.$california", Level.NONE)
        1 -> Readiness("Probably ready: one check is open (${checkName(open.first())}), and most states allow one.$california", Level.NONE)
        else -> Readiness("Not ready: ${open.size} checks are open (${open.joinToString(transform = ::checkName)}), and most states allow one. Clearing codes or a flat battery resets them.", Level.WATCH)
    }
}

internal fun checkName(name: String) = name.lowercase().replace("o2", "O2").replace("egr", "EGR")
