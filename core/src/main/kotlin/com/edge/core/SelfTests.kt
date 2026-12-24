package com.edge.core

/*
 * Two more things a car keeps for a workshop, both read only: the results of its own tests with their limits (Mode 06 on
 * CAN), and the readings it saved at the moment a fault was stored (Mode 02, the freeze frame).
 */

/**
 * One result as the car sent it, in raw numbers. [monitor] says which part was tested and [test] how. The names differ
 * between makers, so they are in the app. [unit] says what one step of the numbers is worth.
 */
data class TestResult(val monitor: Int, val test: Int, val unit: Int, val value: Int, val low: Int, val high: Int) {
    /** Units from 80 on count below zero too. */
    private fun real(raw: Int) = if (unit >= 0x80 && raw >= 0x8000) raw - 0x10000 else raw

    /** All zeros: the car has not finished this test since its memory was cleared. That is not a pass. */
    val notRun: Boolean get() = value == 0 && low == 0 && high == 0

    /** Null when the test has not run. */
    val passed: Boolean? get() = if (notRun) null else real(value) in real(low)..real(high)

    /** The lowest or highest number that fits is how a car says "no limit on this side". */
    val hasLow: Boolean get() = real(low) != (if (unit >= 0x80) -0x8000 else 0)
    val hasHigh: Boolean get() = real(high) != (if (unit >= 0x80) 0x7FFF else 0xFFFF)

    /** The unit in the words of the screen. Null when the app does not know this unit: then the numbers are raw. */
    val unitName: String? get() = UNITS[unit]?.name

    fun shown(raw: Int): Double = UNITS[unit].let { real(raw) * (it?.scale ?: 1.0) + (it?.offset ?: 0.0) }
}

/** [unread]: tests the car has but gave no readable answer to. */
data class SelfTests(val results: List<TestResult>, val unread: List<Int> = emptyList())

/** [code] is the fault that made the car save this, or null when it says that nothing is saved. [values] go by reading, such as "010C". */
data class FreezeFrame(val code: String?, val values: Map<String, Double> = emptyMap(), val unread: List<String> = emptyList())

/** What one step is worth, by unit number (SAE J1979, from the public table of python-OBD). */
private class UnitOf(val name: String, val scale: Double, val offset: Double = 0.0)

private val UNITS: Map<Int, UnitOf> = HashMap<Int, UnitOf>().apply {
    fun both(id: Int, name: String, scale: Double) { put(id, UnitOf(name, scale)); put(id or 0x80, UnitOf(name, scale)) }
    both(0x01, "", 1.0); both(0x02, "", .1); both(0x03, "", .01); both(0x04, "", .001); both(0x05, "", .0000305); both(0x06, "", .000305)
    both(0x0A, "mV", .122); both(0x0B, "V", .001); both(0x0C, "V", .01); both(0x0D, "mA", .00390625); both(0x0E, "A", .001)
    both(0x10, "ms", 1.0); both(0x1C, "°", .01); both(0x1D, "°", .5); both(0x28, "g/s", 1.0); both(0x29, "Pa/s", .25); both(0x2F, "%", .01)
    for ((id, unit) in listOf(
        0x07 to UnitOf("rpm", .25), 0x08 to UnitOf("km/h", .01), 0x09 to UnitOf("km/h", 1.0), 0x0F to UnitOf("A", .01),
        0x11 to UnitOf("ms", 100.0), 0x12 to UnitOf("s", 1.0), 0x13 to UnitOf("mOhm", 1.0), 0x14 to UnitOf("Ohm", 1.0), 0x15 to UnitOf("kOhm", 1.0),
        0x16 to UnitOf("°C", .1, -40.0), 0x17 to UnitOf("kPa", .01), 0x18 to UnitOf("kPa", .0117), 0x19 to UnitOf("kPa", .079),
        0x1A to UnitOf("kPa", 1.0), 0x1B to UnitOf("kPa", 10.0), 0x1E to UnitOf("", .0000305), 0x1F to UnitOf("", .05), 0x20 to UnitOf("", 1.0 / 256),
        0x21 to UnitOf("mHz", 1.0), 0x22 to UnitOf("Hz", 1.0), 0x23 to UnitOf("kHz", 1.0), 0x24 to UnitOf("", 1.0), 0x25 to UnitOf("km", 1.0),
        0x26 to UnitOf("mV/ms", .1), 0x27 to UnitOf("g/s", .01), 0x2B to UnitOf("", 1.0), 0x30 to UnitOf("%", .001526),
        0x34 to UnitOf("min", 1.0), 0x35 to UnitOf("ms", 10.0), 0x39 to UnitOf("%", .01, -327.68), 0x3D to UnitOf("mA", .01),
        0x96 to UnitOf("°C", .1), 0x99 to UnitOf("kPa", .1), 0xB0 to UnitOf("%", .003052), 0xB1 to UnitOf("mV/s", 2.0),
        0xFC to UnitOf("kPa", .01), 0xFD to UnitOf("kPa", .001), 0xFE to UnitOf("Pa", .25),
    )) put(id, unit)
}

/** The results in one answer to a Mode 06 request. Null unless it is whole and only about [monitor]. */
internal fun testsOf(data: IntArray, monitor: Int): List<TestResult>? {
    if (data.size < 10 || data[0] != 0x46 || (data.size - 1) % 9 != 0) return null
    val each = data.drop(1).chunked(9)
    if (each.any { it[0] != monitor }) return null
    fun two(from: List<Int>, at: Int) = from[at] * 256 + from[at + 1]
    return each.map { TestResult(it[0], it[1], it[2], two(it, 3), two(it, 5), two(it, 7)) }.distinct() // Some cars send one twice.
}

/** The data bytes of one saved reading. The answer must name the same reading and the same frame, 0. */
internal fun savedOf(data: IntArray, command: String, size: Int): List<Int>? =
    if (data.size == 3 + size && data[0] == 0x42 && data[1] == command.substring(2, 4).toInt(16) && data[2] == 0) data.drop(3) else null

/** A name and header for a reading of a freeze frame. */
fun standardReading(id: String): Sensor? = STANDARD[id]?.takeIf { it.parts.isEmpty() }?.let { Sensor(id, it.header, it.name, 0.0, false) }
