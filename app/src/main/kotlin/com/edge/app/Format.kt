package com.edge.app

import java.util.Locale

const val DASH = "--"

/** On the Drive page a place without a number stays empty: the owner does not want dashes there. */
internal fun String.orNothing() = if (DASH in this) " " else this

/** A number for the screen, or a dash when it is missing. */
fun show(value: Double?, decimals: Int = 0, signed: Boolean = false): String {
    if (value == null || value.isNaN() || value.isInfinite()) return DASH
    var text = String.format(Locale.US, "%.${decimals}f", value)
    if (text.startsWith("-") && text.none { it in '1'..'9' }) text = text.drop(1) // "-0.0" reads as an error.
    return if (signed && !text.startsWith("-") && text.any { it in '1'..'9' }) "+$text" else text
}

fun showTime(seconds: Double?): String {
    if (seconds == null || seconds < 0) return DASH
    val total = seconds.toLong()
    val hours = total / 3600
    val rest = String.format(Locale.US, "%02d:%02d", total / 60 % 60, total % 60)
    return if (hours > 0) "$hours:$rest" else rest
}

/** "TFT (°C)" gives "°C". Units that only repeat the obvious are left out. */
fun unitOf(header: String): String {
    val unit = header.substringAfterLast('(', "").removeSuffix(")")
    return when (unit) {
        "1/min" -> "rpm"
        "code", "ratio" -> ""
        "" -> if (header == "RPM") "rpm" else ""
        else -> unit
    }
}

const val K_PSI = "K PSI"

/** Boost and fuel pressure are shown in PSI, as the owner asked. Files stay in kPa, so that old and new trips can be compared. */
fun psi(kPa: Double?): Double? = kPa?.div(6.894757)

/** In thousands. */
fun kpsi(kPa: Double?): Double? = psi(kPa)?.div(1000)

/** A reading with its unit. Fuel rail pressure in thousands of PSI, the low-pressure side and boost in PSI. The car counts boost from zero pressure, not from outside air. */
fun valueText(header: String, value: Double?, text: (Double?) -> String): String = when (header.substringBefore(" (")) {
    "FRP", "FRP_DSD" -> "${show(kpsi(value), 2)} $K_PSI"
    "LPFP_ACT", "LPFP_DSD", "FUEL_P" -> "${show(psi(value))} PSI"
    "TCBP", "TCBP_DSD", "BOOST_ACT", "BOOST_DES" -> "${show(psi(value), 1)} PSI absolute"
    else -> unitOf(header).let { "${text(Units.value(it, value))} ${Units.name(it)}".trim() }
}

