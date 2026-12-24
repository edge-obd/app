package com.edge.app

import kotlin.math.abs

/** An automatic by its steps: how many times faster than in top gear the engine turns in each gear, at the same road speed. */
class Gearbox(val steps: List<Double>, /** Engine speed over road speed in top gear, in rpm per km/h: from the lowest to the highest that is possible. */ val top: ClosedFloatingPointRange<Double>)

/** Which gear a ratio may be this far from. */
private const val NEAR = .06

/** Two rows with less change than this between them are steady. */
private const val STEADY = .04

/** A gear counts as engaged after this long. */
private const val HELD_S = 2.0

/** Steady driving needed before the gears are told apart. */
private const val ENOUGH_S = 60.0

/** Shaft speed this far above the lower gear during an upshift means that nothing held it for a moment. */
private const val RAN_UP = 1.12

/** The longest a shift can take and still count as one. */
private const val SHIFT_S = 4.0
private const val FAST_KMH = 75.0

/**
 * The engaged gear while driving, CALCULATED as in [ShiftChecks] but only from what came before. Tires and axle are not
 * known, so it takes a minute of steady driving to tell the gears apart. Until then there is no gear, and no guess.
 */
internal class LiveGear(private val box: Gearbox) {
    private val tops = generateSequence(box.top.start) { it + .1 }.takeWhile { it <= box.top.endInclusive }.toList()
    private val fits = DoubleArray(tops.size)
    private var steadyS = 0.0
    private var before: Double? = null
    private var last: Double? = null
    private var inputs = 0
    private var inputsThatFit = 0
    private var sameS = 0.0
    private var differS = 0.0

    var gear: Int? = null
        private set

    /** What the computer asks for. Only given once it has agreed with the engaged gear for a while, so a wrong scale shows nothing. */
    var asked: Int? = null
        private set

    /** Null while the two cannot be compared. */
    val differs: Boolean? get() = asked?.let { wanted -> gear?.let { it != wanted } }

    /** Goes by the transmission's own input speed, and not by engine speed. */
    var byInput = false
        private set

    fun add(now: Double, rpm: Double?, kmh: Double?, input: Double?, command: Double?, status: Double?) {
        val step = last?.let { now - it }?.takeIf { it > 0 && it < 2 }
        last = now
        gear = null
        asked = null
        if (rpm == null || kmh == null || rpm < 500 || kmh < 15) {
            before = null
            return
        }
        if (input != null) {
            inputs++
            if (input / rpm in .75..1.1) inputsThatFit++
        }
        // Never mix the two: they differ by what the converter slips.
        val use = inputs >= 20 && inputsThatFit > .8 * inputs
        if (use != byInput) {
            byInput = use
            fits.fill(0.0)
            steadyS = 0.0
            before = null
        }
        val ratio = (if (byInput) input else rpm)?.let { it / kmh }
        val previous = before
        before = ratio
        if (ratio == null || previous == null || step == null || abs(ratio / previous - 1) > STEADY) return
        steadyS += step
        for (i in tops.indices) fits[i] += step * box.steps.maxOf { maxOf(0.0, 1 - abs(ratio / (tops[i] * it) - 1) / NEAR) }
        if (steadyS < ENOUGH_S || fits.max() < .5 * steadyS) return
        val top = tops[fits.indices.maxBy { fits[it] }]
        val nearest = box.steps.indices.minBy { abs(ratio / (top * box.steps[it]) - 1) }
        if (abs(ratio / (top * box.steps[nearest]) - 1) > NEAR) return
        gear = nearest + 1
        val wanted = askedGear(command?.toInt(), status?.toInt(), box) ?: return
        if (wanted == gear) sameS += step else differS += step
        if (sameS >= 30 && sameS >= differS) asked = wanted
    }
}

/** Bits 8 to 10 of the command, or the three lowest of the shift status. */
private fun askedGear(command: Int?, status: Int?, box: Gearbox): Int? = (command?.let { it shr 8 } ?: status)?.let { it and 7 }?.takeIf { it in 1..box.steps.size }

/**
 * Which gear is really engaged, from shaft or engine speed and road speed, and whether it is the one the computer asked
 * for. CALCULATED: road speed comes in whole km/h, so only steady stretches count.
 *
 * Input speed and gear asked for are Toyota's own readings and not proven on this car. Each is first compared with what the
 * standard readings say, and left out when it does not fit.
 */
internal class ShiftChecks(private val box: Gearbox) {
    private class Row(val time: Double, val step: Double, val rpm: Double, val kmh: Double, val input: Double?, val asked: Int?, val fourthAllowed: Boolean)

    private val rows = ArrayList<Row>()

    /** Gear in use by time, for the chart. Filled by [findings]. */
    val gears = ArrayList<Pair<Double, Double>>()

    fun add(time: Double, step: Double, rpm: Double?, kmh: Double?, warm: Boolean, read: (String) -> Double?) {
        if (rpm == null || kmh == null || rpm < 500) return
        val status = read("SHIFT_ST (code)")?.toInt()
        val command = read("GEAR_CMD (code)")?.toInt()
        val asked = askedGear(command, status, box)
        val held = (status ?: 0) and 0x10 != 0 || (read("SELECT_ST (code)")?.toInt() ?: 0) and 0x1000 != 0 // Overdrive switched off.
        rows.add(Row(time, step, rpm, kmh, read("NT (rpm)"), asked, warm && !held))
    }

    private fun gearOf(ratio: Double, top: Double): Int? = box.steps.indices.minBy { abs(ratio / (top * box.steps[it]) - 1) }.takeIf { abs(ratio / (top * box.steps[it]) - 1) <= NEAR }?.plus(1)

    fun findings(guide: CarGuide): List<Finding> {
        val driving = rows.filter { it.kmh >= 15 }
        if (driving.sumOf { it.step } < ENOUGH_S) return listOf(Finding(TITLE, "Not enough driving to tell the gears apart."))

        val inputs = driving.mapNotNull { row -> row.input?.let { it / row.rpm } }.sorted()
        val useInput = inputs.size > driving.size * .8 && inputs[inputs.size / 2] in .75..1.1
        fun ratio(row: Row): Double? = (if (useInput) row.input else row.rpm)?.takeIf { row.kmh >= 15 }?.let { it / row.kmh }
        val ratios = rows.map(::ratio)
        fun steady(i: Int): Boolean {
            val now = ratios[i] ?: return false
            val before = ratios.getOrNull(i - 1) ?: return false
            return rows[i].step < 2 && abs(now / before - 1) <= STEADY
        }

        // Tires and axle are not known, so top gear is where most of the steady driving fits one of the gears.
        val steadyRows = rows.indices.filter(::steady)
        val tops = generateSequence(box.top.start) { it + .1 }.takeWhile { it <= box.top.endInclusive }.toList()
        // The nearer, the better: else all values within the tolerance would look the same.
        fun fit(top: Double) = steadyRows.sumOf { i -> box.steps.maxOf { maxOf(0.0, 1 - abs(ratios[i]!! / (top * it) - 1) / NEAR) } * rows[i].step }
        val top = tops.maxBy(::fit)
        val gear = rows.indices.map { i -> if (steady(i)) gearOf(ratios[i]!!, top) else null }
        val known = rows.indices.sumOf { if (gear[it] != null) rows[it].step else 0.0 }
        if (known < ENOUGH_S || known < .5 * steadyRows.sumOf { rows[it].step }) return listOf(Finding(TITLE, "The gears could not be told apart. It takes a few minutes at steady speeds."))

        rows.indices.forEach { i -> gear[i]?.let { gears.add(rows[i].time to it.toDouble()) } }
        val times = DoubleArray(box.steps.size)
        rows.indices.forEach { i -> gear[i]?.let { times[it - 1] += rows[i].step } }

        // Engaged and asked for, each unchanged for a while, so a shift on its way does not count.
        var same = 0.0
        var differ = 0.0
        val pairs = HashMap<Pair<Int, Int>, Double>()
        val askedTimes = DoubleArray(box.steps.size)
        var gearSince = 0.0
        var askedSince = 0.0
        for (i in rows.indices) {
            val row = rows[i]
            if (i == 0 || gear[i] == null || gear[i] != gear[i - 1]) gearSince = row.time
            if (i == 0 || row.asked == null || row.asked != rows[i - 1].asked) askedSince = row.time
            val asked = row.asked ?: continue
            if (row.kmh >= 15) askedTimes[asked - 1] += row.step
            val real = gear[i] ?: continue
            if (row.time - gearSince < HELD_S || row.time - askedSince < HELD_S) continue
            if (asked == real) same += row.step else {
                differ += row.step
                pairs.merge(asked to real, row.step, Double::plus)
            }
        }
        val compared = same + differ
        val stuck = compared >= ENOUGH_S && times.count { it >= 5 } == 1 && askedTimes.count { it >= 10 } >= 3
        val useAsked = compared >= 30 && (same >= .5 * compared || stuck)

        // An upshift in which the shaft ran up before the next gear held it. Only the input speed shows it: the converter slips too.
        val runs = java.util.TreeMap<Int, Int>()
        if (useInput) {
            var from: Int? = null
            var left = 0.0
            var highest = 0.0
            for (i in rows.indices) {
                val now = gear[i]
                if (now == null) {
                    ratios[i]?.let { if (rows[i].kmh >= 25) highest = maxOf(highest, it) }
                    continue
                }
                val before = from
                if (before != null && now == before + 1 && rows[i].time - left <= SHIFT_S && highest > RAN_UP * top * box.steps[before - 1]) runs.merge(before, 1, Int::plus)
                from = now
                left = rows[i].time
                highest = 0.0
            }
        }

        // Only when most of it was clearly in another gear. By engine speed alone, converter slip can hide top gear.
        val last = box.steps.size
        val fastRows = rows.indices.filter { rows[it].kmh >= FAST_KMH && rows[it].fourthAllowed }
        val fast = fastRows.sumOf { rows[it].step }
        val lower = fastRows.sumOf { i -> if (gear[i].let { it != null && it < last }) rows[i].step else 0.0 }
        val noTop = lower >= ENOUGH_S && lower >= .7 * fast && times[last - 1] < 5
        val worst = pairs.maxByOrNull { it.value }?.takeIf { useAsked && it.value >= 5 }

        val text = StringBuilder("Time in ${times.withIndex().filter { it.value >= 1 }.joinToString { "${name(it.index + 1)} ${showTime(it.value)}" }}, CALCULATED from ${if (useInput) "transmission input speed" else "engine speed"} and road speed.")
        if (useAsked) text.append(" The gear asked for was the gear engaged for ${show(100 * same / compared)} % of the time.")
        if (worst != null) text.append(" For ${showTime(worst.value)} the computer asked for ${name(worst.key.first)} and ${name(worst.key.second)} was engaged.")
        if (stuck) text.append(" It stayed in ${name(times.indexOfFirst { it >= 5 } + 1)} whatever was asked for, which is also what it does to protect itself.")
        if (noTop) text.append(if (useAsked && askedTimes[last - 1] < 5) " ${name(last)} was never asked for, though fast and warm enough for ${showTime(fast)}." else " Never in ${name(last)}, though fast and warm enough for ${showTime(fast)}.")
        for ((from, count) in runs) text.append(" Between ${name(from)} and ${name(from + 1)} the shaft ran up $count ${if (count == 1) "time" else "times"} before the gear held.")
        if (!useAsked) text.append(if (compared < 30) " This car did not say which gear was asked for, so this cannot tell the computer from the transmission." else " The number for the gear asked for does not fit the gears driven, so it is not used.")
        if (!useInput && inputs.isNotEmpty()) text.append(" The input speed does not fit the engine speed, so it is not used.")
        if (useAsked || useInput) text.append(" Toyota-only readings, not verified on this car.")

        val notAsked = noTop && useAsked && askedTimes[last - 1] < 5
        val notFollowed = worst != null || stuck || runs.values.sum() >= 2
        return listOf(
            Finding(
                TITLE, text.toString(), if (notFollowed || noTop) Level.WATCH else Level.NONE,
                when {
                    notFollowed -> guide.partsFor(Sign.SHIFT_NOT_FOLLOWED)
                    notAsked -> guide.partsFor(Sign.SHIFT_NOT_ASKED)
                    noTop -> listOfNotNull(guide.partsFor(Sign.SHIFT_NOT_FOLLOWED), guide.partsFor(Sign.SHIFT_NOT_ASKED)).joinToString(" Or ")
                    else -> null
                },
            ),
        )
    }

    private fun name(gear: Int) = listOf("1st", "2nd", "3rd").getOrElse(gear - 1) { "${gear}th" }

    private companion object { const val TITLE = "Shifting" }
}
