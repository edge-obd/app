package com.edge.core

import kotlin.math.abs

/**
 * What to look at more closely for a while, when the car is asked less (see [EngineSettings.light]).
 *
 * Everything is read calmly. When something happens, the few readings that explain it come quicker, then the calm goes on.
 * It only changes the order and the pace of readings that are on the list anyway. The most requests a second stay the same.
 */
internal class Focus {
    enum class Subject(val holdS: Double, val every: Map<String, Double>) {
        MISFIRE(30.0, (listOf("220345") + CYLINDER_MISFIRES.keys + KNOCK).associateWith { 5.0 }),
        BOOST(10.0, mapOf("22033E" to .7, "220466" to .7, "220462" to 1.5, "2203CA" to 3.0) + KNOCK.associateWith { 10.0 }),
        FUEL(15.0, mapOf("2203DC" to 1.0)),
        HEAT(60.0, mapOf("2205FC" to 3.0, "221E1C" to 3.0, "2203CA" to 5.0)),
        ELECTRIC(30.0, mapOf("220378" to 5.0, "220551" to 5.0)),
    }

    private val until = HashMap<Subject, Double>()
    private var misfires: Double? = null
    private var time = 0.0

    /** [values]: what is known now, by request. */
    fun add(now: Double, values: Map<String, Double>) {
        time = now
        fun look(subject: Subject, wanted: Boolean) { if (wanted) until[subject] = now + subject.holdS }
        values["220345"]?.let { count ->
            look(Subject.MISFIRE, misfires?.let { count > it } == true)
            misfires = count
        }
        look(Subject.BOOST, (values["010B"] ?: 0.0) - (values["0133"] ?: 100.0) >= BOOST_KPA)
        look(Subject.FUEL, abs((values["0106"] ?: 0.0) + (values["0107"] ?: 0.0)) >= TRIM)
        look(Subject.HEAT, (values["0105"] ?: 0.0) >= COOLANT_C || (values["2205FC"] ?: 0.0) >= HEAD_C || (values["221E1C"] ?: 0.0) >= FLUID_C)
        look(Subject.ELECTRIC, (values["010C"] ?: 0.0) > 400 && (values["0142"] ?: 14.0) < VOLTS)
    }

    val subjects: Set<Subject> get() = until.filterValues { it > time }.keys

    /** How often this one is wanted now, in seconds. Null: as usual. */
    fun every(key: String): Double? = subjects.mapNotNull { it.every[key] }.minOrNull()

    private companion object {
        const val BOOST_KPA = 30.0 // about 4 PSI
        const val TRIM = 20.0
        const val COOLANT_C = 104.0
        const val HEAD_C = 115.0
        const val FLUID_C = 110.0
        const val VOLTS = 12.0
    }
}

private val KNOCK = listOf("2205AC", "2205AD", "2205AE", "2205AF")
