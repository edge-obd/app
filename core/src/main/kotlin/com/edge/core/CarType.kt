package com.edge.core

/** What the car said it is. The number it came from is gone by then. */
data class FoundCar(val car: CarProfile, val name: String)

/**
 * Tells the type of a car from its own number. Only places 1 to 8 and 10 are looked at: make, model, engine and year. Place 9 is the
 * check digit, and the rest, which names one single car, only counts for that. Nothing here keeps, shows or passes on the number.
 */
object CarType {
    private const val LETTERS = "ABCDEFGHJKLMNPRSTUVWXYZ" // Without I, O and Q, which look like digits.
    private const val WORTH = "12345678123457923456789" // What each of them counts in the check digit.
    private val WEIGHTS = listOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)
    private const val YEARS = "ABCDEFGHJKLMNPRSTVWXY" // From 2010 on. U is not used.
    private const val FIRST_YEAR = 2010

    /** Null: not genuine, or not in the table. */
    fun find(number: String): FoundCar? {
        if (!genuine(number)) return null
        // In cars before 2010 a digit stands here, and the letters for the year are the same again after 30 years.
        if (number[6] !in LETTERS) return null
        val year = YEARS.indexOf(number[9]).takeIf { it >= 0 }?.plus(FIRST_YEAR) ?: return null
        for (line in CAR_TABLE.lineSequence()) {
            val (id, name, keys) = line.split('|').takeIf { it.size == 3 } ?: continue
            if (keys.split(' ').any { fits(it, number, year) }) return FoundCar(Cars.ALL.first { it.id == id }, "$year $name")
        }
        return null
    }

    /**
     * One key of the table: places 1 to 6, the letter of the engine, the first and the last year, and, when these places are shared by
     * several models, the letters at place 7 that belong to this one: "1FTER1-H-19-23-AEF".
     */
    private fun fits(key: String, number: String, year: Int): Boolean {
        val parts = key.split('-')
        return number.startsWith(parts[0]) && number[7] == parts[1][0] && year - 2000 in parts[2].toInt()..parts[3].toInt() &&
            (parts.size == 4 || number[6] in parts[4])
    }

    /** 17 places, only the letters and digits that are allowed. */
    internal fun wellFormed(number: String) = number.length == 17 && number.all { it in '0'..'9' || it in LETTERS }

    /** Well formed, and the check digit is right. All cars for North America have one. */
    internal fun genuine(number: String) = wellFormed(number) && number[8] == checkDigit(number)

    internal fun checkDigit(number: String): Char =
        "0123456789X"[number.indices.sumOf { WEIGHTS[it] * (LETTERS.indexOf(number[it]).let { at -> if (at >= 0) WORTH[at] else number[it] } - '0') } % 11]
}
