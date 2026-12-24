package com.edge.core

import java.math.BigDecimal
import java.math.RoundingMode

/* The standard readings (SAE J1979, Mode 01), the same for every car, and how their numbers are written. */

/** One reading inside a reply that carries several, with its own support bit. */
internal class Part(
    val column: String,
    val bit: Int,
    val at: Int,
    val header: String,
    val name: String,
    val scale: Double,
)

internal class Signal(
    val header: String,
    val name: String,
    val size: Int = 1,
    val scale: Double = 1.0,
    val offset: Double = 0.0,
    val used: Int = size, // leading bytes that hold the value, when not all of them
    val parts: List<Part> = emptyList(),
    val signed: Boolean = false,
    /** Not from the standard: known from recordings and lists for other cars of the maker, and shown as not verified. */
    val unproven: Boolean = false,
)

// Numeric results stay in the units on these CSV headers. Whoever reads the files converts them.
internal val SIGNALS: Map<String, Signal> = linkedMapOf(
    "010C" to Signal("RPM", "Engine speed", 2, .25),
    "0104" to Signal("LOAD (%)", "Engine load", scale = 100.0 / 255),
    "010B" to Signal("MAP (kPa)", "Manifold pressure"),
    "010E" to Signal("SPARKADV (deg)", "Spark timing", scale = .5, offset = -64.0),
    "0111" to Signal("TP (%)", "Throttle", scale = 100.0 / 255),
    "0106" to Signal("STFT1 (%)", "Short-term fuel trim", scale = 100.0 / 128, offset = -100.0),
    "010D" to Signal("VSS (km/h)", "Speed"),
    "0123" to Signal("FRP (kPa)", "Fuel rail pressure", 2, 10.0),
    "0134" to Signal("EQ_RAT11 (ratio)", "Air/fuel ratio", 4, 1.0 / 32768, used = 2),
    "0144" to Signal("LAMBDA_CMD (ratio)", "Air/fuel target", 2, 1.0 / 32768),
    "012E" to Signal("EVAP_PCT (%)", "Vapor purge", scale = 100.0 / 255),
    "0149" to Signal("ACCEL_PEDAL (%)", "Accelerator pedal", scale = 100.0 / 255),
    "0170" to Signal(
        "", "Boost control", 10,
        parts = listOf(
            Part("0170.1", 0, 1, "BOOST_DES (kPa)", "Boost target", 1.0 / 32),
            Part("0170.2", 1, 3, "BOOST_ACT (kPa)", "Boost actual", 1.0 / 32),
        ),
    ),
    "016D" to Signal(
        "", "Fuel pressure control", 11,
        parts = listOf(Part("016D.1", 0, 1, "FRP_DSD (kPa)", "Fuel rail target", 10.0)),
    ),
    "0105" to Signal("ECT (°C)", "Coolant", offset = -40.0),
    "0107" to Signal("LTFT1 (%)", "Long-term fuel trim", scale = 100.0 / 128, offset = -100.0),
    "0103" to Signal("FUEL_SYS (code)", "Fuel loop status", 2, used = 1),
    "015C" to Signal("EOT (°C)", "Oil temperature", offset = -40.0),
    "0142" to Signal("VPWR (V)", "Voltage", 2, .001),
    "0162" to Signal("TORQUE_ACT (%)", "Engine torque", offset = -125.0),
    "010F" to Signal("IAT (°C)", "Intake air", offset = -40.0),
    "0115" to Signal("O2S12 (V)", "Rear O2 sensor", 2, .005, used = 1),
    "013C" to Signal("CATEMP11 (°C)", "Catalyst temperature", 2, .1, -40.0),
    "0146" to Signal("AAT (°C)", "Outside air", offset = -40.0),
    "0133" to Signal("BARO (kPa)", "Barometer"),
    "012F" to Signal("FUEL_LEVEL (%)", "Fuel level", scale = 100.0 / 255),
)

/** Added since the Pi logger, and what only other cars have: two banks of cylinders, an air flow meter, other sensors. */
private val MORE: Map<String, Signal> = linkedMapOf(
    "0108" to Signal("STFT2 (%)", "Short-term fuel trim, bank 2", scale = 100.0 / 128, offset = -100.0),
    "0109" to Signal("LTFT2 (%)", "Long-term fuel trim, bank 2", scale = 100.0 / 128, offset = -100.0),
    "0110" to Signal("MAF (g/s)", "Air flow", 2, .01),
    "011F" to Signal("RUNTIME (s)", "Time since engine start", 2),
    "0143" to Signal("LOAD_ABS (%)", "Air per stroke", 2, 100.0 / 255), // Above 100 in boost.
    "0154" to Signal("TANK_VP (kPa)", "Fuel tank vapor pressure", 2, .001, signed = true),
    "0145" to Signal("TP_REL (%)", "Throttle, from closed", scale = 100.0 / 255),
    "0124" to Signal("EQ_RAT11 (ratio)", "Air/fuel ratio", 4, 1.0 / 32768, used = 2),
    "010A" to Signal("FUEL_P (kPa)", "Fuel pressure", scale = 3.0),
    "015B" to Signal("HYBRID_SOC (%)", "Hybrid battery", scale = 100.0 / 255),
    "015E" to Signal("FUEL_RATE (L/h)", "Fuel use", 2, .05),
    "0114" to Signal("O2S11 (V)", "Front O2 sensor", 2, .005, used = 1),
    "0118" to Signal("O2S21 (V)", "Front O2 sensor, bank 2", 2, .005, used = 1),
    "0119" to Signal("O2S22 (V)", "Rear O2 sensor, bank 2", 2, .005, used = 1),
)

/**
 * Toyota's own, for cars of about 1999 to 2004 with one wire. They sit in Mode 01 above 80, which is a plain read. Seen in
 * recordings of Toyota's own scan tool on a Yaris with automatic. On the RAV4 not one of them has been tried yet. The
 * status readings are kept as the number the car sends: what their bits mean is known from one list only. How long an
 * answer is differs between cars and lists too, so the sizes here are only expected ones: [Adapter] learns the real ones.
 */
internal val TOYOTA: Map<String, Signal> = linkedMapOf(
    "01F7" to Signal("NT (rpm)", "Transmission input speed", scale = 50.0, unproven = true),
    "01F8" to Signal("SHIFT_ST (code)", "Shift status, raw", unproven = true),
    "01BB" to Signal("GEAR_CMD (code)", "Gear asked for, raw", 2, unproven = true),
    "01FB" to Signal("SOL_ST (code)", "Solenoids, raw", unproven = true),
    "01FC" to Signal("NC0 (rpm)", "Gear shaft speed 0", scale = 50.0, unproven = true),
    "01FD" to Signal("NC2 (rpm)", "Gear shaft speed 2", scale = 50.0, unproven = true),
    "01FE" to Signal("NC (rpm)", "Gear shaft speed", scale = 50.0, unproven = true),
    "01F9" to Signal("SELECT_ST (code)", "Selector switches, raw", 2, unproven = true),
    "01B4" to Signal("TFT (°C)", "Transmission fluid", 2, offset = -40.0, used = 1, unproven = true),
)

/** Every Mode 01 reading the app can decode. Which of them a car is asked for is in its [CarProfile]. */
internal val STANDARD: Map<String, Signal> = SIGNALS + MORE + TOYOTA

// ---- numbers ---------------------------------------------------------------------------------

/** Rounds like Python: exact value of the double, ties to even. */
internal fun rounded(value: Double, digits: Int): Double =
    BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()

/** Text of a number already rounded to 4 digits or fewer, as Python prints it: "900.0", "-5.5". */
internal fun numberText(value: Double): String {
    val text = BigDecimal(value).setScale(4, RoundingMode.HALF_EVEN).toPlainString().trimEnd('0')
    return if (text.endsWith(".")) text + "0" else text
}

private fun isWhole(value: Double) = value % 1.0 == 0.0

// Python keeps a reading a whole number when its scale and offset are whole: "90", not "90.0".
private val WHOLE_IDS: Set<String> = HashSet<String>().apply {
    for ((key, spec) in STANDARD) {
        if (spec.parts.isEmpty() && isWhole(spec.scale) && isWhole(spec.offset)) add(key)
        for (part in spec.parts) if (isWhole(part.scale)) add(part.column)
    }
    for ((key, spec) in FORD) if (isWhole(spec.scale) && isWhole(spec.offset)) add(key)
}

/** A reading as written in the CSV. */
internal fun cell(id: String, value: Double): String =
    if (id in WHOLE_IDS) value.toLong().toString() else numberText(value)

/** The readings in the data bytes of one PID. */
internal fun valuesOf(key: String, data: IntArray): Map<String, Double> {
    val spec = STANDARD.getValue(key)
    if (spec.parts.isNotEmpty()) {
        // The first byte says which of the readings this PCM really provides.
        return spec.parts.filter { ((data[0] shr it.bit) and 1) == 1 }
            .associate { it.column to rounded(bigEndian(data.copyOfRange(it.at, it.at + 2)) * it.scale, 4) }
    }
    var raw = bigEndian(data.copyOf(spec.used))
    if (spec.signed && raw >= 1L shl (8 * spec.used - 1)) raw -= 1L shl (8 * spec.used)
    return mapOf(key to rounded(raw * spec.scale + spec.offset, 4))
}
