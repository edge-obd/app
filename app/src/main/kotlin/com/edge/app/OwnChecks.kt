package com.edge.app

import kotlin.math.abs

/* Checks on the Edge's own readings, by the limits Ford and others publish. Provisional: tried on this car's healthy drives only. */

/** The time a condition held without a break, and the longest such time. */
private class Run {
    var longest = 0.0
        private set
    private var now = 0.0

    fun add(on: Boolean, step: Double) {
        now = if (on) now + step else 0.0
        longest = maxOf(longest, now)
    }
}

/** How much a reading moved over the last [seconds]. */
private class Window(private val seconds: Double) {
    private val points = ArrayDeque<Pair<Double, Double>>()

    fun add(time: Double, value: Double?) {
        if (value == null) return points.clear()
        points.addLast(time to value)
        while (points.first().first < time - seconds) points.removeFirst()
    }

    /** Null until it was watched for nearly the whole time. */
    val spread: Double? get() = if (points.size < 2 || points.last().first - points.first().first < seconds - 1) null else points.maxOf { it.second } - points.minOf { it.second }
}

private fun median(values: List<Double>): Double = values.sorted()[values.size / 2]

/** The drive the regulations ask for before a car counts it: ten minutes, five of them at 40 km/h or more, and half a minute standing. */
internal class GeneralConditions {
    private var running = 0.0
    private var driving = 0.0
    private val standing = Run()
    private var weather = false
    private var bad = false

    fun add(step: Double, engineOn: Boolean, kmh: Double?, outside: Double?, barometer: Double?) {
        if (outside != null && barometer != null) {
            weather = true
            if (outside < -7 || barometer < 75.2) bad = true
        }
        if (engineOn) running += step
        if (engineOn && kmh != null && kmh >= 40) driving += step
        standing.add(engineOn && kmh != null && kmh <= 1.6, step)
    }

    val met get() = weather && !bad && running >= 600 && driving >= 300 && standing.longest >= 30
}

internal class OwnChecks(private val guide: CarGuide) {
    private val byCylinder = ByCylinder(guide.car.cylinders)
    private val railTarget = Window(3.0)
    private val railShort = ArrayList<Double>()
    private val railLow = Run()
    private val boostLow = Run()
    private val charging = Run()
    private var turns = 0.0
    private var firstMisses: Double? = null
    private var lastMisses = 0.0
    private var octane: Double? = null
    private val gear = Window(4.0)
    private val slipTarget = Window(4.0)
    private val speed = Window(4.0)
    private val revs = Window(4.0)
    private val ratios = ArrayList<Double>()
    private val slips = ArrayList<Double>()
    private var slipsOver = 0
    private var slipsBad = 0
    private var slipping = Level.NONE
    private var standing = 0.0
    private var coldest: Double? = null

    /** [isNew] says whether a reading was read in this row, so that a repeated one is not counted twice. */
    fun add(time: Double, step: Double, rpm: Double?, coolant: Double?, kmh: Double?, read: (String) -> Double?, isNew: (String) -> Boolean) {
        val engineOn = rpm != null && rpm > 0
        read("AAT (°C)")?.let { coldest = minOf(coldest ?: it, it) }
        read("OCTADJ (ratio)")?.let { octane = it }
        if (engineOn) {
            turns += rpm!! * step / 60
            if (kmh == null || kmh < 2) standing += step
        }
        byCylinder.add((1..guide.car.cylinders).map { read("MISSES_CYL$it (count)") })
        read("MISSES (count)")?.let {
            if (firstMisses == null || it < lastMisses) firstMisses = it
            lastMisses = it
        }

        val target = read("FRP_DSD (kPa)")
        val rail = read("FRP (kPa)")
        railTarget.add(time, target)
        val moved = railTarget.spread
        val steady = engineOn && target != null && target > 0 && rail != null && moved != null && moved <= .05 * target && (coolant ?: 0.0) >= 70 && read("FUEL_SYS (code)") == 2.0
        val short = if (steady) (target!! - rail!!) / target * 100 else null
        short?.let(railShort::add)
        railLow.add(short != null && short > RAIL_SHORT, step)

        val gap = (read("TCBP_DSD (kPa)") ?: 0.0) - (read("TCBP (kPa)") ?: Double.MAX_VALUE)
        boostLow.add(gap > BOOST_SHORT && (read("WGDC (%)") ?: 0.0) >= 95, step)
        val duty = read("GENDUTY (%)")
        charging.add(engineOn && duty != null && (duty <= 3 || duty >= 98), step)

        val slip = read("TC_SLIPACT (1/min)")
        val slipWanted = read("SLIP_DSD (1/min)")
        val ratio = read("GEAR_RATIO (ratio)")
        gear.add(time, read("GEARCODE (code)"))
        slipTarget.add(time, slipWanted)
        speed.add(time, kmh)
        revs.add(time, rpm)
        if (slip == null || !isNew("TC_SLIPACT (1/min)")) return
        val sameGear = gear.spread == 0.0
        if (sameGear && kmh != null && kmh > 40 && ratio != null && ratio > 0 && engineOn) ratios.add((rpm!! - slip) / (kmh * ratio))
        // 1020 rpm as a target means that the clutch is not asked to hold.
        val holding = sameGear && slipWanted != null && slipWanted <= 100 && slipTarget.spread == 0.0 && (read("TFT (°C)") ?: 0.0) in 21.0..107.0 &&
            (read("ACCEL_PEDAL (%)") ?: 0.0) > 16.5 && (revs.spread ?: 999.0) <= 100 && (speed.spread ?: 999.0) <= 3
        if (holding) slips.add(abs(slip))
        slipsOver = if (holding && abs(slip) > SLIP_WATCH) slipsOver + 1 else 0
        slipsBad = if (holding && abs(slip) > SLIP_BAD) slipsBad + 1 else 0
        if (slipsBad >= 3) slipping = Level.OVER else if (slipsOver >= 3 && slipping == Level.NONE) slipping = Level.WATCH
    }

    private val misfiresPerThousand get() = firstMisses?.takeIf { turns >= 1000 }?.let { (lastMisses - it) / turns * 1000 }

    fun findings(running: Double, firstCoolant: Double?, warmAtLeast: Double?): List<Finding> = listOfNotNull(
        railShort.takeIf { it.size >= 20 }?.let {
            val low = railLow.longest >= HELD_S
            Finding(
                "Fuel rail pressure", "Typically ${show(abs(median(it)), 1)} % ${if (median(it) >= 0) "under" else "over"} its target." +
                    if (low) " More than ${show(RAIL_SHORT)} % under it for ${show(railLow.longest)} s." else "",
                if (low) Level.WATCH else Level.NONE,
                if (low) "fuel level, low-pressure fuel pump, high-pressure pump and its valve, rail pressure sensor." else null,
            )
        },
        if (boostLow.longest >= HELD_S) Finding(
            "Boost control", "More than ${show(psi(BOOST_SHORT))} PSI under its target for ${show(boostLow.longest)} s with the wastegate control at its end.", Level.WATCH,
            "charge pipes and clamps, wastegate and its hoses, boost sensor.",
        ) else null,
        if (charging.longest >= CHARGING_S) Finding(
            "Alternator control", "At the end of its range for ${showTime(charging.longest)}.", Level.WATCH, "battery and its cables, belt, alternator.",
        ) else null,
        // Ford's thermostat check: a cold start, not freezing, driven more than stood, and still not warm. Under 70 °C the coolant finding says it.
        if (firstCoolant != null && firstCoolant <= 51.7 && warmAtLeast != null && warmAtLeast in guide.limits.coolantCold..77.7 && running >= 15 * 60 && (coldest ?: -40.0) >= -6.7 && standing < running / 2) Finding(
            "Warm-up", "Still under ${Units.heat(78.0)} after ${showTime(running)}, most of it driving.", Level.WATCH, guide.partsFor(Sign.COOLANT_COLD),
        ) else null,
        misfiresPerThousand?.let {
            Finding(
                "Misfires*", "${show(lastMisses - firstMisses!!)} counted, ${show(it, 2)} per 1000 turns of the engine. The car's own limit for all cylinders together lies between 18 and 30." +
                    (byCylinder.added?.takeIf { all -> all.any { it > 0 } }?.let { " Cylinders 1 to ${it.size}: ${it.joinToString()}." } ?: ""),
                if (it >= MISFIRE_LIMIT) Level.WATCH else Level.NONE, if (it >= MISFIRE_LIMIT) "spark plugs and coils, injectors, coolant in a cylinder." else null,
            )
        },
        if (slips.isEmpty()) null else Finding(
            "Converter clutch", "Slipped ${show(median(slips))} rpm typically and ${show(slips.max())} rpm at most while it should hold.", slipping,
            if (slipping == Level.NONE) null else "transmission fluid level and condition, converter clutch and its solenoid.",
        ),
        octane?.takeIf { it > 0 }?.let {
            Finding("Knock learning*", "${show(it, 2, signed = true)}. Above zero means the engine keeps knocking. Toward -1 is good.", Level.WATCH, "better fuel first, then spark plugs, hot intake air, carbon.")
        },
    )

    fun values(): Map<Metric, Double> = listOfNotNull(
        railShort.takeIf { it.size >= 20 }?.let { Metric.RAIL_SHORT to median(it) },
        ratios.takeIf { it.size >= 20 }?.let { Metric.TURNS to median(it) },
        misfiresPerThousand?.let { Metric.MISFIRE_RATE to it },
    ).toMap()

    private companion object {
        const val HELD_S = 5.0
        const val RAIL_SHORT = 25.0
        const val BOOST_SHORT = 27.6 // 4 psi.
        const val CHARGING_S = 30.0
        const val MISFIRE_LIMIT = 18.0
        const val SLIP_WATCH = 100.0
        const val SLIP_BAD = 200.0
    }
}
