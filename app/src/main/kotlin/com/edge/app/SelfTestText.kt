package com.edge.app

import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.FreezeFrame
import com.edge.core.SelfTests
import com.edge.core.TestResult
import com.edge.core.TroubleCodes
import com.edge.core.standardReading
import kotlin.math.abs

/* Words for the freeze frame and for the results of the car's own tests. */

private class TestText(val name: String, val code: String?)

/**
 * By monitor * 256 + test. From Ford's "OBD System Operation Summary for Gasoline Engines", 2012 and 2020 to 2023: there is
 * none for 2017 here, so nothing says for certain that this car uses the same. Two layouts of the leak tests are listed.
 */
private val EDGE_TESTS = mapOf(
    0x0101 to TestText("Front O2 sensor, switch point", "P0133"), 0x0180 to TestText("Front O2 sensor, signal swing", "P0133"),
    0x0184 to TestText("Front O2 sensor, response", "P0133"), 0x0187 to TestText("Front O2 sensor, rich to lean time", "P0133"),
    0x0188 to TestText("Front O2 sensor, lean to rich time", "P0133"), 0x0189 to TestText("Front O2 sensor, rich to lean time", "P0133"),
    0x018A to TestText("Front O2 sensor, lean to rich time", "P0133"), 0x018C to TestText("Front O2 sensor, rich to lean delay", "P0133"),
    0x018D to TestText("Front O2 sensor, lean to rich delay", "P0133"),
    0x0201 to TestText("Rear O2 sensor, switch point", null), 0x0285 to TestText("Rear O2 sensor, response rate", "P013A"),
    0x0286 to TestText("Rear O2 sensor, response time", "P013E"), 0x0287 to TestText("Rear O2 sensor, stuck rich", "P2271"),
    0x0288 to TestText("Rear O2 sensor, stuck lean", "P2270"),
    0x2180 to TestText("Catalyst", "P0420"), 0x2181 to TestText("Catalyst, oxygen storage", "P0420"),
    0x3580 to TestText("Cam timing, intake or exhaust, too far advanced", "P0011"), 0x3581 to TestText("Cam timing, intake or exhaust, too far retarded", "P0012"),
    0x3982 to TestText("Large vapor leak or open cap", "P0455"), 0x3A80 to TestText("Vapor system, too much vacuum", "P1450"),
    0x3A81 to TestText("Purge valve stuck open", "P1450"), 0x3A82 to TestText("Large vapor leak or open cap", "P0455"),
    0x3A83 to TestText("Medium vapor leak", "P0442"), 0x3B80 to TestText("Small vapor leak", "P0442"), 0x3B83 to TestText("Small vapor leak", "P0442"),
    0x3C81 to TestText("Very small vapor leak, pressure", "P0456"), 0x3C82 to TestText("Very small vapor leak, vacuum", "P0456"),
    0x3C83 to TestText("Very small vapor leak, average", "P0456"),
    0x3D80 to TestText("Blocked vapor line, first test", "P144A"), 0x3D81 to TestText("Blocked vapor line, second test", "P144A"),
    0x3D82 to TestText("Vapor blocking valve", "P2450"), 0x3D88 to TestText("Purge flow, too much vacuum", "P1450"), 0x3D89 to TestText("Purge check valves", null),
    0x4181 to TestText("Front O2 sensor, heater current", "P0053"), 0x4281 to TestText("Rear O2 sensor, heater current", "P0054"),
    0x4282 to TestText("Rear O2 sensor, heater resistance", "P00D2"), 0x8180 to TestText("Fuel mixture between cylinders", "P219A"),
    0xA180 to TestText("Misfire rate, level that harms the catalyst", "P0300"), 0xA181 to TestText("Misfire rate, emission level", "P0300"),
    0xA182 to TestText("Highest misfire rate, level that harms the catalyst", "P0300"), 0xA183 to TestText("Highest misfire rate, emission level", "P0300"),
    0xA184 to TestText("Catalyst temperature, calculated", null),
) + (1..4).flatMap { n ->
    val monitor = (0xA1 + n) * 256
    listOf(
        monitor + 0x80 to TestText("Cylinder $n misfire rate, level that harms the catalyst", "P030$n"),
        monitor + 0x81 to TestText("Cylinder $n misfire rate, emission level", "P030$n"),
    )
}

/** The part a monitor belongs to, the same for all cars with CAN (SAE J1979). */
fun monitorName(monitor: Int): String = when (monitor) {
    0x01 -> "front O2 sensor"
    0x02 -> "rear O2 sensor"
    0x21 -> "catalyst"
    0x35 -> "cam timing"
    in 0x39..0x3C -> "vapor leaks"
    0x3D -> "purge flow"
    0x41 -> "front O2 sensor heater"
    0x42 -> "rear O2 sensor heater"
    0x81 -> "fuel system"
    0xA1 -> "misfires, all cylinders"
    in 0xA2..0xA7 -> "misfires, cylinder ${monitor - 0xA1}"
    else -> "monitor %02X".format(java.util.Locale.ROOT, monitor)
}

private fun textOf(car: CarProfile, one: TestResult) = if (car === Cars.EDGE || car === Cars.EDGE20) EDGE_TESTS[one.monitor * 256 + one.test] else null

fun testName(car: CarProfile, one: TestResult): String = textOf(car, one)?.name
    ?: (monitorName(one.monitor).replaceFirstChar { it.uppercase() } + ", test %02X".format(java.util.Locale.ROOT, one.test))

/** The trouble code this test leads to when it keeps failing. */
fun codeOfTest(car: CarProfile, one: TestResult): String? = textOf(car, one)?.code

/** Up to three digits that matter, and no zeros at the end. */
private fun short(value: Double): String {
    val text = show(value, if (abs(value) >= 100) 0 else if (abs(value) >= 10) 1 else 2)
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}

/** "0.29 (at most 1)". A unit the app does not know is said, not guessed. */
fun resultText(one: TestResult): String {
    fun said(raw: Int) = short(one.shown(raw))
    val limit = when {
        one.hasLow && one.hasHigh -> "${said(one.low)} to ${said(one.high)}"
        one.hasHigh -> "at most ${said(one.high)}"
        one.hasLow -> "at least ${said(one.low)}"
        else -> "no limit"
    }
    val unit = one.unitName
    return "${said(one.value)}${if (unit.isNullOrEmpty()) "" else " $unit"} ($limit${if (unit == null) ", raw numbers" else ""})"
}

private const val AVERAGE = 0x0B // Of the last ten drives. Test numbers below 80 mean the same on every car.
private const val LATEST = 0x0C

val TestResult.isMisfireCount: Boolean get() = monitor in 0xA2..0xAD && (test == AVERAGE || test == LATEST)

/** What the car counted for one cylinder. Null when it has not counted yet or did not tell. */
class Misfires(val cylinder: Int, val latest: Int?, val average: Int?) {
    val text: String get() = "Cylinder $cylinder: ${latest ?: DASH}, average ${average ?: DASH}"
}

fun misfiresOf(tests: SelfTests): List<Misfires> = tests.results.filter { it.isMisfireCount }.groupBy { it.monitor - 0xA1 }.toSortedMap()
    .map { (cylinder, all) ->
        fun count(test: Int) = all.firstOrNull { it.test == test && !it.notRun }?.value
        Misfires(cylinder, count(LATEST), count(AVERAGE))
    }

/** 1 and 2 are everyday, the others say that something keeps the car from trimming its fuel. */
private fun loop(value: Int) = when (value) {
    1 -> "open loop, engine not warm yet"
    2 -> "closed loop, normal"
    4 -> "open loop, because of load or coasting"
    8 -> "open loop, because of a fault"
    16 -> "closed loop, with a sensor fault"
    else -> "code $value"
}

/** The saved readings as name and text. What the car did not give readably has a dash. */
fun savedLines(freeze: FreezeFrame): List<Pair<String, String>> = (freeze.values.keys + freeze.unread).mapNotNull { id ->
    val reading = standardReading(id) ?: return@mapNotNull null
    val value = freeze.values[id]
    reading.name to when {
        value == null -> DASH
        id == "0103" -> loop(value.toInt())
        id == "010D" && Units.miles == true -> Units.text("km/h", value)
        id == "010D" -> "${show(value)} km/h (${show(value / KM_PER_MILE)} mph)"
        id == "011F" -> showTime(value)
        else -> valueText(reading.header, value) { short(it!!) }
    }
}

/** For the analysis of a trip: what the car saved, its misfires, and tests outside their limits. Null when none of it was read. */
fun testFinding(codes: TroubleCodes, car: CarProfile, book: CodeBook): Finding? {
    val lines = ArrayList<String>()
    codes.freeze?.let { freeze -> if (freeze.code != null) lines.add("Saved for ${freeze.code}: " + savedLines(freeze).joinToString { (name, value) -> "${name.lowercase()} $value" }) }
    val tests = codes.tests
    val failed = tests?.results.orEmpty().filter { it.passed == false && !it.isMisfireCount }
    if (tests != null) {
        val misfires = misfiresOf(tests).filter { it.latest != null }
        if (misfires.isNotEmpty()) lines.add("Misfires on this or the last drive: " + misfires.joinToString { "cylinder ${it.cylinder}: ${it.latest}" })
        for (one in failed) lines.add("${testName(car, one)}: ${resultText(one)}. Outside its limit")
        val ran = tests.results.count { it.passed == true && !it.isMisfireCount }
        if (ran > 0) lines.add("Results within their limits: $ran")
        if (tests.unread.isNotEmpty()) lines.add("Not readable: " + tests.unread.joinToString(transform = ::monitorName))
    }
    if (lines.isEmpty()) return null
    val parts = failed.mapNotNull { codeOfTest(car, it) }.flatMap { book.of(car, it).parts.split("; ") }.filter { it.isNotEmpty() }.distinct().joinToString("; ")
    return Finding("The car's own tests", lines.joinToString("\n"), if (failed.isEmpty()) Level.NONE else Level.WATCH, parts.ifEmpty { null })
}
