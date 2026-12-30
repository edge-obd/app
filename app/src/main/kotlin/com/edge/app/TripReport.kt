package com.edge.app

import java.io.File
import java.io.IOException
import kotlin.math.abs

/** One finding about a trip. [level] says whether a provisional limit was passed. */
data class Finding(val title: String, val text: String, val level: Level = Level.NONE, /** Which parts to look at first. */ val parts: String? = null)

/** One reading over the trip, averaged per second. Seconds without a reading are left out. */
class Series(val title: String, val unit: String, val decimals: Int, val gauge: Gauge?, val points: List<Pair<Double, Double>>)

class TripReport(
    val findings: List<Finding>,
    val charts: List<Series>,
    val km: Double = 0.0,
    val odometerKm: Double? = null,
    /** For comparing trips. What this trip could not show is left out. */
    val values: Map<Metric, Double> = emptyMap(),
    val seconds: Double = 0.0,
    val topSpeed: Double? = null,
    /** When, and how many km/h were lost each second. */
    val hardStops: List<Pair<Double, Double>> = emptyList(),
    /** Only for an EcoBoost. */
    val notes: TurboNotes? = null,
) {
    /** With what the trouble codes say, in front. */
    fun with(more: List<Finding>) = TripReport(more + findings, charts, km, odometerKm, values, seconds, topSpeed, hardStops, notes)
}

/** A limit counts only when it was passed for this long in total, as on the Drive screen. */
private const val COUNTS_S = 5.0

/** Longest step between two rows that still counts as time measured. */
private const val STEP_S = 2.0

/** An engine that is still cold after running this long has a reason for it. */
private const val WARM_BY_S = 15 * 60.0

/** A start this cold, in °C, shows how long the warm-up takes. */
private const val COLD_START = 40.0
private const val CRUISE_KMH = 60.0

/** The alternator needs a moment after the start. */
private const val CHARGING_AFTER_S = 30.0
private const val HIGH_VOLTS_S = 60.0

private const val LONG_IDLE_S = 300.0

/** 225 °F: Ford tests this transmission between 70 and 225 °F. */
private const val TRANS_TESTED = 107.0

/** Whether the reading in column [bit] was read in this row or is repeated from an earlier one. */
private fun fresh(mask: String, bit: Int): Boolean = mask.toBigIntegerOrNull()?.testBit(bit) ?: false

/** Lean at idle and much better at speed, in points: unmetered air matters most when the engine breathes least. */
private const val IDLE_GAP = 10.0

/** Sums up a reading over time. */
private class Track {
    val points = ArrayList<Pair<Double, Double>>()
    var min: Double? = null
    var max: Double? = null
    private var second = -1L
    private var sum = 0.0
    private var count = 0

    fun add(time: Double, value: Double?) {
        if (value == null) return
        min = minOf(min ?: value, value)
        max = maxOf(max ?: value, value)
        if (time.toLong() != second) flush()
        second = time.toLong()
        sum += value
        count++
    }

    fun flush() {
        if (count > 0) points.add(second.toDouble() to sum / count)
        sum = 0.0
        count = 0
    }
}

private class Average(private val atLeast: Double = 10.0) {
    private var sum = 0.0
    var seconds = 0.0
        private set

    fun add(value: Double, step: Double) {
        sum += value * step
        seconds += step
    }

    val value: Double? get() = if (seconds >= atLeast) sum / seconds else null
}

/** The highest mean over a full minute. Shorter trips have none. */
internal class BestMinute {
    private val held = ArrayDeque<Pair<Double, Double>>()
    private var sum = 0.0
    private var seconds = 0.0
    var value: Double? = null
        private set

    fun add(value: Double, step: Double) {
        if (step <= 0) return
        held.addLast(value to step); sum += value * step; seconds += step
        while (held.isNotEmpty() && seconds - held.first().second >= 60) held.removeFirst().let { (old, long) -> sum -= old * long; seconds -= long }
        if (seconds >= 60) this.value = maxOf(this.value ?: 0.0, sum / seconds)
    }
}

/**
 * Reads a finished trip and says what stands out. Simple checks with the limits of the Drive screen.
 * Missing readings are said to be missing, never guessed. Slow: not for the main thread.
 */
fun reportOf(csv: File, guide: CarGuide = Guides.ofTrip(csv.name)): TripReport = csv.bufferedReader().use { reader ->
    val limits = guide.limits
    val gauges = guide.gauges
    val header = reader.readLine()?.split(",") ?: throw IOException("The trip is empty.")
    val place = header.withIndex().associate { it.value to it.index }
    val timeAt = place["Time (s)"] ?: throw IOException("This is not a trip file.")

    val coolant = Track()
    val trans = Track()
    val boost = Track()
    val trim = Track()
    val volts = Track()
    val speed = Track()
    var distance = 0.0
    var running = 0.0
    var warmAt: Double? = null
    var firstCoolant: Double? = null
    var coolantOver = 0.0
    var coolantWatch = 0.0
    var transWatch = 0.0
    var transOver = 0.0
    var voltsLow = 0.0
    var runningVolts: Double? = null
    val trimLight = Average()
    val trimBoost = Average()
    val trimBank2 = Average()
    val idle = Average(20.0)
    val cruise = Average(20.0)
    val charging = BestMinute()
    val keyOn = Average(2.0)
    var voltsHigh = 0.0
    var cooledDown = 0.0
    var warmedUp = false
    var misses: Double? = null
    var odometer: Double? = null
    var standing = 0.0
    val general = GeneralConditions()
    val own = if (guide.ownReadings) OwnChecks(guide) else null
    val shifts = guide.gearbox?.let { ShiftChecks(it) }
    val turbo = if (guide.car.ecoBoost) TurboReader(guide.car.cylinders, limits.coolantCold) else null
    val timer = BoostTimer()
    val stops = HardStops()
    val hardStops = ArrayList<Pair<Double, Double>>()
    val speedMark = if (header.last() == "FRESHMASK (bits)") place["VSS (km/h)"]?.minus(1) else null
    val rises = ArrayList<Double>()
    val atTurbo = "TCBP (kPa)" in place && "TCBP_DSD (kPa)" in place
    var last: Double? = null
    var end = 0.0

    while (true) {
        val cells = (reader.readLine() ?: break).split(",")
        if (cells.size != header.size) continue // Cut off in the middle.
        fun read(name: String): Double? = place[name]?.let { cells[it].toDoubleOrNull() }
        val time = cells[timeAt].toDoubleOrNull() ?: continue
        val step = last?.let { (time - it).coerceIn(0.0, STEP_S) } ?: 0.0
        last = time
        end = time

        val rpm = read("RPM")
        val engineOn = rpm != null && rpm > 0
        if (engineOn) running += step

        val ect = read("ECT (°C)")
        coolant.add(time, ect)
        if (ect != null) {
            if (firstCoolant == null) firstCoolant = ect
            if (warmAt == null && ect >= limits.coolantCold) warmAt = time
            if (ect >= limits.coolantOver) coolantOver += step
            if (ect >= limits.coolantWatch) coolantWatch += step
            if (ect >= limits.coolantCold + 3) warmedUp = true
            if (warmedUp && engineOn && ect < limits.coolantCold && (read("VSS (km/h)") ?: 0.0) >= CRUISE_KMH) cooledDown += step
        }
        val tft = read("TFT (°C)")
        trans.add(time, tft)
        if (tft != null && tft >= limits.transWatch) transWatch += step
        if (tft != null && tft >= limits.transOver) transOver += step

        val battery = read("VPWR (V)") ?: read("VBAT (V)")
        volts.add(time, battery)
        if (battery != null && engineOn) {
            runningVolts = minOf(runningVolts ?: battery, battery)
            if (battery < limits.voltsLow) voltsLow += step
            if (battery > limits.voltsHigh) voltsHigh += step
            if (running > CHARGING_AFTER_S) charging.add(battery, step)
        } else if (battery != null && rpm == 0.0 && running == 0.0) keyOn.add(battery, step)
        read("MISSES (count)")?.let { misses = it }
        read("ODO (km)")?.takeIf { it > 0 }?.let { odometer = it }

        val kmh = read("VSS (km/h)")
        speed.add(time, kmh)
        if (kmh != null && (speedMark == null || fresh(cells.last(), speedMark))) stops.add(time, kmh)?.let { hardStops += time to it }
        if (kmh != null) distance += kmh * step / 3600
        if (engineOn && kmh != null && kmh < 2) standing += step
        general.add(step, engineOn, kmh, read("AAT (°C)"), read("BARO (kPa)"))
        own?.add(time, step, rpm, ect, kmh, ::read) { name -> place[name]?.let { fresh(cells.last(), it - 1) } ?: false }

        turbo?.add(time, step, ect, kmh, ::read)
        shifts?.add(time, step, rpm, kmh, (ect ?: 0.0) >= limits.coolantCold, ::read)

        val outside = read("BARO (kPa)")
        val map = read("MAP (kPa)")
        val pressure = if (atTurbo) read("TCBP (kPa)") else map
        val target = if (atTurbo) read("TCBP_DSD (kPa)") else null
        val actual = if (pressure != null && outside != null) pressure - outside else null
        boost.add(time, actual)
        val before = timer.count
        timer.add(time, actual, if (target != null && outside != null) target - outside else null)
        if (timer.count > before) timer.lastSeconds?.let(rises::add)

        val short = read("STFT1 (%)")
        val long = read("LTFT1 (%)")
        if (short != null && long != null) {
            trim.add(time, short + long)
            if (engineOn && map != null && (ect ?: 0.0) >= limits.coolantCold) {
                val short2 = read("STFT2 (%)")
                val long2 = read("LTFT2 (%)")
                if (short2 != null && long2 != null) trimBank2.add(short2 + long2, step)
                val loop = read("FUEL_SYS (code)")
                if (loop == null || loop == 2.0) { // 2: the O2 sensor steers the fuel.
                    if (kmh != null && kmh < 2 && rpm!! < 1100) idle.add(short + long, step)
                    if (kmh != null && kmh >= CRUISE_KMH && map < 90) cruise.add(short + long, step)
                }
                if (map < 90) trimLight.add(short + long, step) else if (map > 120) trimBoost.add(short + long, step)
            }
        }
    }
    listOf(coolant, trans, boost, trim, volts, speed).forEach { it.flush() }

    fun hot(over: Double, watch: Double = 0.0) =
        if (over >= COUNTS_S) Level.OVER else if (watch >= COUNTS_S) Level.WATCH else Level.NONE

    val findings = mutableListOf(
        Finding("Trip", "${showTime(end)}, engine on ${showTime(running)}, ${Units.text("km", distance, 1)}, top speed ${Units.text("km/h", speed.max)}" +
            (if (standing >= LONG_IDLE_S) ". Stood with the engine on for ${showTime(standing)}" else "") +
            (if (general.met) ". The general conditions for the car's own checks were met" else "")),
    )
    val first = firstCoolant
    findings += if (first == null) Finding("Coolant", "Not recorded.") else {
        val warm = when {
            first >= limits.coolantCold -> "Already warm at the start."
            warmAt == null -> "Never reached ${Units.heat(limits.coolantCold)}."
            else -> "Reached ${Units.heat(limits.coolantCold)} after ${showTime(warmAt)}."
        }
        val over = (if (coolantWatch > 0) " At ${Units.heat(limits.coolantWatch)} or more for ${showTime(coolantWatch)}." else "") +
            (if (coolantOver > 0) " At ${Units.heat(limits.coolantOver)} or more for ${showTime(coolantOver)}." else "")
        val level = hot(coolantOver, coolantWatch)
        // Long enough to get warm even in the cold, and still it did not.
        val stayedCold = warmAt == null && running >= WARM_BY_S
        val fell = cooledDown >= COUNTS_S
        val drop = if (fell) " Fell back under ${Units.heat(limits.coolantCold)} while driving, for ${showTime(cooledDown)}." else ""
        Finding(
            "Coolant", "Highest ${Units.heat(coolant.max)}. $warm$over$drop", if (level == Level.NONE && (stayedCold || fell)) Level.WATCH else level,
            if (level != Level.NONE) guide.partsFor(Sign.COOLANT_HOT) else if (stayedCold || fell) guide.partsFor(Sign.COOLANT_COLD) else null,
        )
    }
    if (guide.ownReadings || trans.max != null) findings += if (trans.max == null) Finding("Transmission", "Not recorded.") else Finding(
        "Transmission",
        "Highest ${Units.heat(trans.max)}." + (if (transWatch > 0) " At ${Units.heat(limits.transWatch)} or more for ${showTime(transWatch)}." else "") +
            (if (guide.ownReadings && (trans.max ?: 0.0) > TRANS_TESTED) " Above ${Units.heat(TRANS_TESTED)} is hotter than the maker's own test range. From ${Units.heat(130.0)} on, stop and let it cool." else ""),
        hot(transOver, transWatch),
        if (hot(transOver, transWatch) != Level.NONE) guide.partsFor(Sign.TRANS_HOT) else null,
    )
    findings += if (runningVolts == null) Finding("Battery", "Not recorded with the engine on.") else Finding(
        "Battery",
        "Lowest ${show(runningVolts, 1)} V with the engine on." +
            (if (voltsLow > 0) " Under ${show(limits.voltsLow, 1)} V for ${showTime(voltsLow)}." else "") +
            (if (voltsHigh > 0) " Over ${show(limits.voltsHigh, 1)} V for ${showTime(voltsHigh)}." else "") +
            (keyOn.value?.let { " ${show(it, 1)} V before the start, key on." } ?: ""),
        if (voltsHigh >= HIGH_VOLTS_S) Level.WATCH else hot(0.0, voltsLow),
        if (hot(0.0, voltsLow) != Level.NONE) guide.partsFor(Sign.VOLTS_LOW) else if (voltsHigh >= HIGH_VOLTS_S) guide.partsFor(Sign.VOLTS_HIGH) else null,
    )
    val rise = when {
        !atTurbo -> " No target recorded, so no rise time."
        rises.isEmpty() -> " No full boost rise to time."
        else -> " Boost rises timed: ${rises.size}, typical ${show(rises.sorted()[rises.size / 2], 1)} s, slowest ${show(rises.max(), 1)} s."
    }
    if (guide.turbo) findings += if (boost.max == null) Finding("Boost", "Not recorded.")
    else Finding("Boost", "Highest ${show(psi(boost.max), 1)} PSI above outside air.$rise")

    val light = trimLight.value
    val heavy = trimBoost.value
    val other = trimBank2.value
    val worst = listOfNotNull(light, heavy, other).maxByOrNull { abs(it) } ?: 0.0
    val idleTrim = idle.value
    val cruiseTrim = cruise.value
    val airLeak = idleTrim != null && cruiseTrim != null && idleTrim >= limits.trimWatch && cruiseTrim < limits.trimWatch && idleTrim - cruiseTrim >= IDLE_GAP
    val trimLevel = if (airLeak && abs(worst) < limits.trimOver) Level.WATCH else if (abs(worst) >= limits.trimOver) Level.OVER else if (abs(worst) >= limits.trimWatch) Level.WATCH else Level.NONE
    val sign = if (airLeak) Sign.LEAN_AT_IDLE else if (worst < 0) Sign.RICH else if (guide.turbo && worst == heavy) Sign.LEAN_IN_BOOST else Sign.LEAN
    findings += if (light == null && heavy == null) Finding("Fuel trim", "Not enough warm driving to judge.") else Finding(
        "Fuel trim",
        "Warm average ${show(light, 1, signed = true)} % at light load" +
            (if (guide.turbo) ", ${show(heavy, 1, signed = true)} % in boost" else "") +
            (if (other != null) ", bank 2 ${show(other, 1, signed = true)} %" else "") + "." +
            (if (idleTrim != null && cruiseTrim != null) " Idle ${show(idleTrim, 1, signed = true)} %, steady speed ${show(cruiseTrim, 1, signed = true)} %." else "") +
            (if (airLeak) " Lean at idle and better at speed is the usual pattern of an air leak." else ""),
        trimLevel,
        if (trimLevel != Level.NONE) guide.partsFor(sign) else null,
    )

    if (shifts != null) findings += shifts.findings(guide)
    if (own != null) findings += own.findings(running, first, warmAtLeast = coolant.max)

    TripReport(
        findings,
        listOfNotNull(
            Series("Coolant", "°C", 0, gauges.coolant, coolant.points),
            Series("Transmission", "°C", 0, gauges.trans, trans.points),
            if (guide.turbo) Series("Boost", "PSI", 1, null, boost.points.map { (time, kPa) -> time to kPa / 6.894757 }) else null,
            Series("Fuel trim", "%", 1, gauges.trim, trim.points),
            Series("Battery", "V", 1, gauges.volts, volts.points),
            Series("Speed", "km/h", 0, null, speed.points),
            Series("Gear in use", "", 0, null, shifts?.gears.orEmpty()),
        ).filter { it.points.size > 1 },
        distance, odometer,
        listOfNotNull(
            idleTrim?.let { Metric.IDLE_TRIM to it },
            cruiseTrim?.let { Metric.CRUISE_TRIM to it },
            warmAt?.takeIf { first != null && first <= COLD_START }?.let { Metric.WARM_UP to it / 60 },
            coolant.max?.takeIf { warmedUp }?.let { Metric.COOLANT_TOP to it },
            charging.value?.let { Metric.VOLTS to it },
            keyOn.value?.let { Metric.KEY_VOLTS to it },
            rises.takeIf { it.isNotEmpty() }?.let { Metric.BOOST_RISE to it.sorted()[it.size / 2] },
            trans.max?.takeIf { warmedUp }?.let { Metric.TRANS_TOP to it },
            misses?.let { Metric.MISSES to it },
        ).toMap() + own?.values().orEmpty(),
        end, speed.max, hardStops, turbo?.notes(),
    )
}
