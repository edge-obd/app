package com.edge.core

import kotlin.math.abs

/**
 * Engine and transmission in words, worked out from what [CarType] found, such as "2017 Ford Edge 2.0L EcoBoost". The car's number has a
 * letter for the engine but none for the transmission, so that one follows from model, year and engine, and only where a source names it.
 * Sources: 24_Marketing/ECOBOOST_FAMILY.md (EPA list, Ford bulletins).
 */
object DriveLine {
    private val FOUND = Regex("""(\d{4}) (.+) (\d\.\d)L( EcoBoost)?""")

    private class Known(val year: Int, val model: String, val size: String, val eco: Boolean)

    private fun read(found: String) = FOUND.matchEntire(found)?.destructured?.let { (year, model, size, eco) -> Known(year.toInt(), model.substringAfter(' '), size, eco.isNotEmpty()) }

    /** "2.0L EcoBoost, turbo inline 4, second generation". Null when the name says nothing about it. */
    fun engine(found: String): String? {
        val car = read(found) ?: return null
        val name = "${car.size}L" + if (car.eco) " EcoBoost" else ""
        val built = if (car.eco) when (car.size) {
            "1.0" -> "turbo inline 3"
            "1.5" -> if (car.model == "Bronco Sport" || car.model == "Escape" && car.year >= 2020) "turbo inline 3" else "turbo inline 4"
            "1.6", "2.0", "2.3" -> "turbo inline 4"
            "2.7", "3.0", "3.5" -> "twin-turbo V6"
            else -> return name
        } else when (car.size) {
            "1.6", "2.0", "2.5" -> "inline 4"
            "3.0", "3.3", "3.5", "3.7" -> "V6"
            "4.6", "5.0", "5.2", "5.4", "6.2", "7.3" -> "V8"
            "6.8" -> if (car.year >= 2023) "V8" else "V10"
            else -> return name
        }
        val generation = if (!car.eco || car.size != "2.0") "" else if (car.year >= (SECOND[car.model] ?: 9999)) ", second generation" else ", first generation"
        return "$name, $built$generation"
    }

    /** First year of the second 2.0L EcoBoost, by model. */
    private val SECOND = mapOf("Edge" to 2015, "Fusion" to 2017, "MKZ" to 2017, "Escape" to 2017, "MKC" to 2017, "Nautilus" to 2019, "Corsair" to 2020, "Bronco Sport" to 2021, "Maverick" to 2022)

    /** "6F35, 6-speed automatic". Null where no source names it, or where the same car came with more than one. */
    fun gearbox(found: String): String? {
        val car = read(found) ?: return null
        if (!car.eco) return null
        val year = car.year
        return when (car.size) {
            "1.5" -> if (car.model == "Escape" && year in 2017..2019) SIX else null
            "2.0" -> when (car.model) {
                "Edge" -> if (year in 2015..2018) SIX else if (year >= 2019) EIGHT else null
                "Fusion", "MKZ" -> SIX.takeIf { year in 2017..2020 }
                "Escape" -> if (year in 2017..2019) SIX else if (year >= 2020) EIGHT else null
                "Nautilus", "Corsair", "Bronco Sport", "Maverick" -> EIGHT
                else -> null
            }
            "2.3" -> if (car.model == "Explorer" && year in 2020..2022) "10R60, 10-speed automatic" else if (car.model == "Ranger" && year in 2019..2023) TEN else null
            "3.5" -> if (car.model == "F-150" && year in 2017..2020) TEN else null
            else -> null
        }
    }

    private const val SIX = "6F35, 6-speed automatic"
    private const val EIGHT = "8F35, 8-speed automatic"
    private const val TEN = "10R80, 10-speed automatic"

    /** The gears of the 6F35, as the owner's Edge tells them (MEASURED, 221E19). */
    private val RATIOS_6F35 = listOf(4.584, 2.964, 1.912, 1.446, 1.0, .746)

    /** Which gear of a 6F35 this ratio is, 1 to 6. Null: none of them. */
    fun gearOf6F35(ratio: Double): Int? = RATIOS_6F35.indexOfFirst { abs(ratio - it) <= it * .01 }.takeIf { it >= 0 }?.plus(1)
}
