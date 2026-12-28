package com.edge.core

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * SIMULATED: roughly what each kind of car is, so that load, gears and pressures follow from one drive. Assumed, not measured, and no
 * data sheet: the torque is what this drive has to ask for until the boost is at its top, and the pickups carry a load.
 */
private class Build(val mass: Double, val turbo: Boolean, val ratios: List<Double>, /** Input shaft, rpm for each km/h in a gear of 1.0. */ val perKmh: Double, val torque: Double, val idle: Double)

private val SIX = listOf(4.584, 2.964, 1.912, 1.446, 1.0, .746)
private val EIGHT = listOf(4.69, 3.31, 3.01, 1.92, 1.45, 1.0, .75, .62)
private val TEN = listOf(4.70, 2.99, 2.15, 1.80, 1.52, 1.28, 1.0, .85, .69, .64)

private fun build(car: CarProfile) = when (car.id) {
    Cars.EDGE.id, Cars.EDGE20.id -> Build(1900.0, true, SIX, 24.9, 373.0, 750.0)
    Cars.ECO10.id -> Build(1400.0, true, SIX, 27.0, 170.0, 830.0)
    Cars.ECO15T3.id -> Build(1650.0, true, EIGHT, 27.5, 255.0, 840.0)
    Cars.ECO15.id -> Build(1600.0, true, SIX, 26.0, 250.0, 760.0)
    Cars.ECO16.id -> Build(1580.0, true, SIX, 25.5, 245.0, 760.0)
    Cars.ECO20.id -> Build(1850.0, true, EIGHT, 26.0, 370.0, 740.0)
    Cars.ECO23.id -> Build(2100.0, true, TEN, 27.5, 345.0, 720.0)
    Cars.ECO27.id -> Build(2600.0, true, TEN, 25.0, 480.0, 700.0)
    Cars.ECO30.id -> Build(2350.0, true, TEN, 26.5, 414.0, 700.0)
    Cars.ECO35.id -> Build(3000.0, true, TEN, 25.0, 550.0, 690.0)
    Cars.SAAB.id -> Build(1550.0, true, listOf(3.77, 2.05, 1.40, 1.02, .76), 31.0, 300.0, 820.0)
    else -> Build(1500.0, false, listOf(3.87, 2.15, 1.39, 1.0), 24.2, 215.0, 720.0)
}

/**
 * SIMULATED, for the demo only. One drive of four minutes, again and again: a cold start, town, a red light, a hard pull onto the highway,
 * a long climb in the heat on which cylinder 2 misfires, down the other side, and a hot idle with a battery that is not charged. [demoScene] names them. Road speed and the hill are given, everything else follows from the
 * work the engine has to do, so that the dials and graphs move together as in a car. What the numbers look like at idle, in a cruise
 * and under boost is taken from the owner's rides of 2026-12-23. Two things are not as in a healthy car: heat comes about four times
 * as fast, so that every zone is seen, and a small vacuum leak makes the mixture lean at idle (that is the pending P0171).
 *
 * The EcoBoost cars also show what is worth watching on such an engine: at each hard pull cylinder 2 misses a few times and the rail
 * pressure falls 15 % short for two seconds, on the climb the same cylinder misses until its bar turns yellow and red, and after the first round the tank is full of other fuel, so
 * that the long-term trim settles a little higher.
 *
 * With [troubles] every second round has other ones on the same road, the owner's wish of 2026-12-27: the fuel trim drifts from a warning to
 * red, the boost stays short at the pull, the transmission slips on the climb, first a little and then far too much, and the fuel pressure
 * falls behind on the second half of the climb. The heat, the misfires and the battery are then as they should be, so that only one thing is wrong at a time.
 *
 * With a [scenario] it is that short stretch instead, once.
 */
internal class DemoDrive(private val car: CarProfile, private val troubles: Boolean = false, private val scenario: Plot? = null) {
    private val build = build(car)
    private var begin = Double.NaN
    private var time = 0.0
    private var gear = 0
    private var shifted = -9.0
    private var slip = 17.0
    private var slipAsked = OPEN
    private var manifold = 40.0
    private var asked = 40.0
    private var rail = 6000.0
    private var coolant = 20.0
    private var trans = 19.0
    private var intake = 20.0
    private var effort = 0.0
    private var volts = 14.4
    private var rpm = build.idle
    private var input = build.idle - 17
    private var pull = 0.0
    private var speed = 0.0
    private var lift = 0.0
    private var learned = 1.6 // Long-term fuel trim.

    init {
        if (scenario != null) {
            coolant = scenario.coolant
            trans = scenario.trans
            learned = scenario.learned
            if (warm) intake = OUTSIDE + 14
            shifted = -99.0
            // Some seconds before it begins, so that the gear, the pressures and the converter are where they belong.
            time = -LEAD
            while (time < 0) step()
            coolant = scenario.coolant
            trans = scenario.trans
            learned = scenario.learned
        }
    }

    /** The mixture is controlled from the start, unless it is a cold one. */
    private val warm get() = scenario != null && scenario.coolant >= 60
    private val hurry get() = scenario?.hurry ?: 1.0

    /** In a round with the other troubles. */
    private fun other() = scenario == null && troubles && otherRound(time)

    /** The readings at [t] seconds. The drive starts with the first question, and time only goes forward. */
    fun at(t: Double): Map<String, Double> {
        if (begin.isNaN()) begin = t
        while (time + STEP <= t - begin) step()
        return readings()
    }

    private fun speedAt(t: Double): Double {
        val road = scenario?.road ?: ROAD
        val s = if (scenario == null) t % ROUND else t.coerceIn(0.0, road.last().first)
        for (i in 1 until road.size) {
            val (t0, v0) = road[i - 1]
            val (t1, v1) = road[i]
            if (s <= t1) {
                val part = (s - t0) / (t1 - t0)
                // Pulling away and settling softly. Held speeds wander by a km/h or two.
                return v0 + (v1 - v0) * part * part * (3 - 2 * part) + if (v0 > 0 && v0 == v1) 1.5 * sin(PI * part) * sin((s - t0) / 3.1) else 0.0
            }
        }
        return 0.0
    }

    private fun near(from: Double, to: Double, seconds: Double) = from + (to - from) * (1 - exp(-STEP / seconds))

    private fun step() {
        time += STEP
        val before = speed
        speed = max(0.0, speedAt(time))
        val s = if (scenario == null) time % ROUND else maxOf(time, 0.0)
        val v = speed / 3.6
        val after = if (other()) .06 else -.012 // It goes on uphill there: the rail only falls behind where the engine works.
        val slope = if (scenario != null) scenario.slope.at(s) else along(s, 0.0 to 0.0, 100.0 to 0.0, 106.0 to .075, 176.0 to .075, 184.0 to after, 206.0 to after, 212.0 to 0.0, ROUND to 0.0)
        val force = build.mass * (speed - before) / 3.6 / STEP + (if (v > .2) build.mass * 9.81 * (.011 + slope) + .5 * v * v else 0.0)
        val watts = force * v / .85
        // Lifting off or rolling downhill: the fuel is cut and the car drives the engine.
        lift = near(lift, if (watts < -1500 && speed > 12) 1.0 else 0.0, .3)
        effort = near(effort, (watts / (build.torque * 460)).coerceIn(0.0, 1.0), .25)

        // Gears by the speed of the input shaft, later when the foot is down.
        fun shaft(g: Int) = speed * build.perKmh * build.ratios[g]
        val up = 2000 + 3500 * effort
        val down = min(1080 + 2600 * effort, up / 1.65) // Never so high that the gear before would be taken again at once.
        if (time - shifted > 1.4) {
            if (gear < build.ratios.lastIndex && shaft(gear) > up) { gear++; shifted = time } else if (gear > 0 && shaft(gear) < down) { gear--; shifted = time }
        }
        val standing = speed < 1.5
        val turning = shaft(gear)
        // A stopped car is taken out of gear by itself, as the owner's rides show: the slip stays small then.
        val open = speed < 28 || effort > .75 || time - shifted < .7
        // As on the owner's rides: no target while the converter is open, then one that falls while it closes, then 0 to 20.
        val holds = !standing && !open && gear >= 3
        slipAsked = if (!holds) OPEN else if (time - shifted < 1.6) 100.0 else if (lift > .5) 4.0 else 4 + 16 * effort
        val wanted = if (standing) 17.0 else if (lift > .5) (if (holds) -6.0 else -55 - .5 * speed)
        else if (gear == 0 && speed < 28) max(60 + 300 * effort, 850 + 700 * effort - turning) // Pulling away, the converter does the work.
        else if (!holds) 50 + 270 * effort else max(slipAsked + 4 * effort, if (scenario != null) scenario.slip.at(s) else if (other()) along(s, 0.0 to 0.0, 108.0 to 0.0, 116.0 to 135.0, 138.0 to 150.0, 146.0 to 300.0, 172.0 to 340.0, 177.0 to 0.0, ROUND to 0.0) else 0.0)
        slip = near(slip, wanted, if (abs(wanted) > abs(slip)) .22 else .45)
        val idling = build.idle + (if (coolant < 65) 60.0 else 0.0) + 8 * sin(time * 1.9)
        rpm = near(rpm, max(idling, if (standing) idling else turning + slip), .18)
        input = if (standing) near(input, rpm - 17, .3) else near(input, turning, .12)

        // Torque from the work, pressure from the torque. The target goes first, the turbo needs a moment.
        pull = if (standing) 0.0 else (max(watts, 0.0) / (max(rpm, 900.0) * PI / 30)).coerceAtMost(build.torque)
        val calm = (if (coolant < 65) 38.0 else 42.0) + 1.2 * sin(time * 1.3)
        val need = if (lift > .5) 26.0 else calm + pull * (if (build.turbo) 175.0 else 56.0) / build.torque
        asked = near(asked, need, .15)
        // A leak or a stuck valve: the engine asks for it and does not get it.
        val arrives = scenario?.boost ?: if (other()) .3 else 1.0
        val got = if (need > 104) 104 + (need - 104) * arrives else need
        manifold = near(manifold, got, if (need > 100 && need > manifold) .8 else .25)
        rail = near(rail, railTarget(), .2)

        val work = (pull / build.torque).coerceIn(0.0, 1.0)
        val climbs = scenario == null && s > 106 && s < 180
        coolant = near(coolant, 86 + (scenario?.hotter?.at(s) ?: 0.0) + (if (climbs) (if (other()) 4.0 else if (troubles) 22.0 else 18.0) else if (speed < 5 && time > 60) 9.0 else 0.0) + 4 * work, (if (coolant < 80) 38.0 else 24.0) / hurry)
        trans = near(trans, 82 + (scenario?.transHotter?.at(s) ?: 0.0) + (if (climbs) (if (other()) 14.0 else 24.0) else 0.0) + 10 * work, (if (trans < 76) 48.0 else 32.0) / hurry)
        intake = near(intake, OUTSIDE + (if (speed < 5) 42.0 else 14.0) + 22 * work, if (speed < 5) 22.0 else 14.0)
        if (time > 30 || warm) learned = near(learned, 1.6 + (scenario?.drift?.at(s) ?: 0.0) + (if (filledUp()) 1.4 else 0.0) + leak() * (2.2 + 3.6 * hot()) + (if (other()) along(s, 0.0 to 0.0, 10.0 to 10.5, 36.0 to 10.5, 42.0 to 25.0, 64.0 to 25.0, 67.0 to 0.0, ROUND to 0.0) else 0.0), 9.0 / hurry)
        val charged = if (scenario != null) scenario.charged.at(s) else if (other()) 1.0 else along(s, 0.0 to 1.0, 196.0 to 1.0, 212.0 to 0.0, 232.0 to 0.0, 237.0 to 1.0, ROUND to 1.0)
        volts = near(volts, 11.7 + charged * ((if (coolant > 98) 1.6 else 2.4) + (if (lift > .5) .6 else 0.0) - .7 * work), .8)
    }

    /** MEASURED on the owner's rides: 2,850 kPa at a warm idle, 6,400 cold, 2,900 to 9,000 in a cruise, up to 15,700 under boost. */
    private fun railTarget() = max(if (coolant < 60) 5200.0 else 0.0, along(asked, 26.0 to 1800.0, 42.0 to 2850.0, 60.0 to 4600.0, 100.0 to 9300.0, 150.0 to 13200.0, 200.0 to 16000.0, 240.0 to 18500.0))

    /** Air that leaks in counts most when the engine takes little, and on a hot engine. From 0 to 1. */
    private fun leak() = if (lift > .5 || scenario != null) 0.0 else ((52 - manifold) / 12).coerceIn(0.0, 1.0)
    private fun hot() = ((coolant - 84) / 6).coerceIn(0.0, 1.0)

    private fun filledUp() = scenario == null && car.ecoBoost && time > FILL_UP

    /** How far the rail stays under its target at the hard pull, as a share of it. */
    private fun railShort() = if (scenario != null) scenario.railShort.at(maxOf(time, 0.0)) else if (other()) along(time % ROUND, 0.0 to 0.0, 184.0 to 0.0, 189.0 to .18, 196.0 to .22, 202.0 to .45, 212.0 to .45, 216.0 to 0.0, ROUND to 0.0) else if (car.ecoBoost) .15 * along(time % ROUND, 0.0 to 0.0, 78.0 to 0.0, 79.0 to 1.0, 81.0 to 1.0, 83.0 to 0.0, ROUND to 0.0) else 0.0

    /** Misfires of cylinder 2 since the drive began. */
    private fun misses(): Int {
        if (!car.ecoBoost) return 0
        if (scenario != null) return scenario.misses.count { it <= time }
        val rounds = (time / ROUND).toInt()
        return (if (troubles) (rounds + 1) / 2 else rounds) * MISSES.size + if (other()) 0 else MISSES.count { it <= time % ROUND }
    }

    private fun readings(): Map<String, Double> {
        val ripple = sin(2 * PI * time / 7)
        val quick = sin(time * 2.7) + .5 * sin(time * 6.1)
        val boosting = ((manifold - 100) / 90).coerceIn(0.0, 1.0)
        val work = (pull / build.torque).coerceIn(0.0, 1.0)
        val foot = if (lift > .5) 10.6 else along(asked, 26.0 to 10.6, 43.5 to 10.8, 60.0 to 17.0, 100.0 to 36.0, 150.0 to 58.0, 215.0 to 84.0)
        val load = along(manifold, 26.0 to 13.0, 42.0 to 33.0, 60.0 to 42.0, 104.0 to 70.0, 170.0 to 84.0, 230.0 to 96.0) + .4 * quick
        // Before 30 s the mixture is not controlled yet.
        val short = if (time < 30 && !warm) 0.0 else 1.1 * quick + leak() * (3.2 + 3.8 * hot()) - 3.0 * lift + 1.0 * boosting
        val spark = if (lift > .5) 12 + ripple else along(manifold, 26.0 to 30.0, 42.0 to 6.0, 50.0 to 24.0, 62.0 to 34.0, 100.0 to 19.0, 150.0 to 8.0, 220.0 to 3.0) - (if (time - shifted < .5) 9.0 else 0.0) + 1.2 * quick
        val lambda = 1 - .13 * ((work - .7) / .3).coerceIn(0.0, 1.0)
        val ratio = build.ratios[gear]
        val atTurbo = max(100.0, manifold + 4)
        val askedAtTurbo = max(100.0, asked + 4)
        val target = railTarget()
        val values = simulatedValues(time) + mapOf(
            "010C" to rpm, "010D" to speed, "0104" to load, "010B" to manifold, "0111" to foot, "0149" to max(0.0, foot - 10.6), "0145" to max(0.0, foot - 10.6), "010E" to spark,
            "0106" to short, "0107" to learned, "0108" to short, "0109" to learned, "0105" to coolant, "010F" to intake, "0146" to OUTSIDE, "0142" to volts, "0133" to 100.0,
            "0123" to rail * (.986 + .003 * quick) * (1 - railShort()), "0134" to (if (lift > .5) 1.35 else lambda + .008 * quick), "0144" to lambda, "0143" to load * 1.1, "0154" to .03 * ripple,
            "013C" to 420 + 330 * work + 60 * boosting, "012E" to (if (speed > 20 && lift < .5) 25 + 8 * ripple else 0.0), "0115" to .68 + .06 * ripple,
            "22033E" to atTurbo, "220466" to askedAtTurbo, "220462" to 80 * boosting, "2203DC" to target, "2205FC" to coolant + 2,
            "221E1C" to trans, "221E14" to slip, "221E35" to slipAsked, "221E12" to gear + 1.0, "221E19" to ratio, "221E16" to ratio, "221E1A" to 500 + 900 * work,
            "2203CA" to intake + 6 + 14 * boosting, "220307" to intake + 4 + 30 * boosting, "2203EC" to -1.5 * boosting, "2205B3" to 98.5 - 30 * boosting,
            "22091A" to 2 + 40 * boosting, "22093C" to 2 + 40 * boosting + .05 * ripple, "221E0A" to 110 + 400 * work,
        )
        if (car.ecoBoost) return values + mapOf("220345" to ((1..car.cylinders).sumOf(::misfiresBefore) + misses()).toDouble(), "012F" to max(5.0, (if (filledUp()) 92 else 31) - time / 600)) +
            (1..car.cylinders).associate { "06A${it + 1}" to misfiresBefore(it) + (if (it == 2) misses() else 0).toDouble() }
        if (car.ownPages.isEmpty()) return values
        // The gear asked for is always the one engaged. In fourth the converter is locked once the car is calm.
        return values + mapOf("01F7" to input, "01F8" to gear + 1.0 + (if (gear == 3 && slip < 60) 8.0 else 0.0), "01FB" to 4.0, "01F9" to 6.0, "01B4" to trans)
    }

    private companion object {
        const val STEP = .05
        const val OPEN = 1020.0
        const val ROUND = 240.0
        const val OUTSIDE = 18.0
        const val FILL_UP = 232.0
        const val LEAD = 12.0

        fun Course.at(s: Double) = along(s, *toTypedArray())

        /** Seconds into each round. */
        val MISSES = listOf(77.5, 78.5, 80.0, 81.5, 83.0) + List(38) { 140 + it * .8 }

        /** Seconds and km/h. */
        val ROAD = listOf(
            0.0 to 0.0, 9.0 to 0.0, 19.0 to 48.0, 33.0 to 48.0, 41.0 to 0.0, 49.0 to 0.0, 61.0 to 66.0, 76.0 to 66.0, 86.0 to 122.0, 96.0 to 108.0,
            124.0 to 108.0, 130.0 to 98.0, 176.0 to 98.0, 188.0 to 74.0, 206.0 to 74.0, 217.0 to 0.0, ROUND to 0.0,
        )
    }
}

/** Every second round of the demo. */
private fun otherRound(seconds: Double) = (seconds / 240).toInt() % 2 == 1

/** What the demo's drive is showing, [seconds] after it began. For the yellow bar. */
fun demoScene(seconds: Double, troubles: Boolean = false): String {
    val s = seconds % 240
    if (troubles && otherRound(seconds)) return when {
        s < 70 -> "Fuel trim drifts"
        s < 98 -> "Boost falls short"
        s < 110 -> "Highway"
        s < 180 -> "Transmission slips"
        s < 214 -> "Fuel pressure falls"
        else -> "In town"
    }
    return when {
        s < 41 -> if (seconds < 240) "Cold start" else "In town"
        s < 70 -> "In town"
        s < 98 -> "Highway pull"
        s < 140 -> "Hot climb"
        s < 178 -> "Misfires"
        s < 200 -> "Cooling down"
        s < 237 -> "Not charging"
        else -> "In town"
    }
}

/** SIMULATED: a finished trip of the demo's drive, two rows each second. Only for looking at in the app. The folder holds nothing else and is emptied first. */
fun simulatedTrip(folder: File, car: CarProfile, seconds: Int = 480): File {
    folder.deleteRecursively()
    folder.mkdirs()
    val drive = DemoDrive(car)
    fun values(t: Double) = drive.at(t).let { it + (PLUG_VOLTS.id to it.getValue("0142")) }
    val known = values(0.0).keys
    val sensors = car.columnsByHeader.values.filter { it.id in known }
    val name = "${car.filePrefix}_USB_DEMO_00000000"
    val all = java.math.BigInteger.ONE.shiftLeft(sensors.size) - java.math.BigInteger.ONE // Every reading is read anew in every row.
    val csv = File(folder, "$name.csv")
    csv.bufferedWriter().use { out ->
        out.write((listOf("Time (s)") + sensors.map { it.header } + "FRESHMASK (bits)").joinToString(",") + "\r\n")
        for (row in 0..seconds * 2) {
            val values = values(row / 2.0)
            out.write((listOf(numberText(row / 2.0)) + sensors.map { cell(it.id, values.getValue(it.id)) } + all.toString()).joinToString(",") + "\r\n")
        }
    }
    File(folder, "$name.json").writeText(toJson(mapOf("id" to name, "car" to car.id, "seconds" to seconds.toDouble(), "rows" to seconds * 2 + 1, "ended" to "simulated")))
    return csv
}
