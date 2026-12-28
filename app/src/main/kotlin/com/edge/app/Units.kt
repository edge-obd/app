package com.edge.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * How temperatures, speeds and distances are shown, on every page. Only for the eye: files, limits and all sums stay in °C and km,
 * so that old and new trips can be compared.
 */
object Units {
    var fahrenheit by mutableStateOf(false)

    /** Null until the owner chooses. Then speeds are in km/h, and the odometer and the service list in miles, as they always were. */
    var miles by mutableStateOf<Boolean?>(null)

    private val road get() = miles == true

    fun from(settings: AppSettings) {
        fahrenheit = settings.fahrenheit
        miles = settings.miles
    }

    /** What stands behind a number that was in [unit]. */
    fun name(unit: String) = when (unit) {
        "°C" -> if (fahrenheit) "°F" else unit
        "km/h" -> if (road) "mph" else unit
        "km" -> if (road) "mi" else unit
        else -> unit
    }

    fun value(unit: String, value: Double?): Double? = when (unit) {
        "°C" -> if (fahrenheit && value != null) value * 1.8 + 32 else value
        "km/h", "km" -> if (road) value?.div(KM_PER_MILE) else value
        else -> value
    }

    /** A difference and not a reading: 10 °C more are 18 °F more. */
    fun size(unit: String, size: Double): Double = if (unit == "°C") (if (fahrenheit) size * 1.8 else size) else value(unit, size)!!

    fun text(unit: String, value: Double?, decimals: Int = 0, signed: Boolean = false) = "${show(value(unit, value), decimals, signed)} ${name(unit)}".trim()

    fun heat(celsius: Double?) = text("°C", celsius)

    /** "ECT (°C)", with the unit that is shown. */
    fun header(header: String) = unitOf(header).let { if (it.isEmpty()) header else header.replace("($it)", "(${name(it)})") }

    // ---- odometer and service, which are kept in miles ----

    val odometerInKm get() = miles == false
    val odometer get() = if (odometerInKm) "km" else "mi"
    fun fromMiles(miles: Double) = if (odometerInKm) miles * KM_PER_MILE else miles
    fun toMiles(typed: Double) = if (odometerInKm) typed / KM_PER_MILE else typed
    fun ofMiles(miles: Double) = "${whole(fromMiles(miles))} $odometer"
}

/** The same dial with the numbers of the chosen unit. Nothing on it moves. */
internal val Gauge.heat get() = if (Units.fahrenheit) inFahrenheit else this
