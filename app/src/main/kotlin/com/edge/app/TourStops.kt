package com.edge.app

/** What is to be seen beside the words of the tour. */
internal sealed interface Sight {
    class Dial(val what: Show) : Sight
    /** One of [extras], at the side of the screen where it stands on the Drive page. */
    class Small(val which: Int, val right: Boolean) : Sight
}

/**
 * One slide about a gauge: a line and what there is to know, while the gauge moves. [view] is what it shows when a part of the time, 0 to 1,
 * has passed. [sight] only where it is not the one of its gauge. The words follow the units in use.
 */
internal class Slide(val head: String, val view: (Float) -> DriveView, val sight: Sight? = null, private val say: () -> String) {
    val words get() = say()

    /** Time to read it without hurry, in seconds. */
    val seconds: Float = (3f + "$head ${say()}".split(" ", "\n").size / 3.2f).coerceAtLeast(7f)
}

/** One gauge and its slides. All numbers are made up. [view]: from normal to its warning, if it has one. */
internal class Stop(val name: String, val sight: Sight, val view: (Float) -> DriveView, val slides: List<Slide>)

/** Slide [at] of stop [stop], in one row through all of them. */
internal class Leaf(val stop: Int, val at: Int) {
    val gauge get() = TOUR[stop]
    val slide get() = gauge.slides[at]
    val sight get() = slide.sight ?: gauge.sight
}

private const val PSI = 6.894757
private val limits = Guides.EDGE.limits

/** From [from] to [to] between the parts [after] and [until] of a stop, soft at both ends. */
private fun go(part: Float, from: Double, to: Double, after: Float = 0f, until: Float = 1f): Double {
    val way = ((part - after) / (until - after)).coerceIn(0f, 1f).toDouble()
    return from + (to - from) * way * way * (3 - 2 * way)
}

private fun levelOf(value: Double, watch: Double, over: Double) = if (value >= over) Level.OVER else if (value >= watch) Level.WATCH else Level.NONE

/** Loads of a mixed drive: standing, town, highway and a hard pull. */
private val WORK = listOf(9.0, 22.0, 38.0, 14.0, 30.0, 61.0, 26.0, 33.0, 88.0, 18.0, 45.0)

/** A made-up half hour, or its first [parts]. */
private fun ring(parts: Int, volts: (Int) -> Double = { 14.2 }, misses: (Int) -> Int = { 0 }) = List(parts) { i ->
    RingPart(if (i % 14 < 3) 0.0 else WORK[i / 3 % WORK.size], (.1 + i / 45.0).coerceAtMost(1.0), misses(i), volts(i), volts(i) < limits.voltsLow)
}

/** A warm engine on an easy road. */
private val EASY = DriveView(
    coolant = Reading(90.0), trans = Reading(86.0), oil = Reading(94.0, unproven = true), oilEstimated = true, intake = 24.0,
    boost = 3 * PSI, boostAtTurbo = true, boostTarget = 3 * PSI, slip = Reading(8.0), engineRunning = true,
    trimShort = 1.0, trimLong = 1.0, trimLongRange = -1.0..3.0, rail = Reading(6000.0), railTarget = Reading(6000.0),
    misfires = Reading(0.0), misfiresBy = listOf(0, 0, 0, 0), misfireLevels = List(4) { Level.NONE }, warmth = 1.0, volts = 14.2, voltsFine = true, charge = 86, load = 28.0, past = ring(60),
)

/** Made up so that every part of each gauge can be seen, for its picture with numbers. */
internal val EXAMPLE = EASY.copy(
    coolant = Reading(90.0), trans = Reading(80.0), oil = Reading(88.0, unproven = true), boost = 9 * PSI, boostTarget = 14 * PSI, boostMost = 18 * PSI, slip = Reading(45.0),
    trimShort = 4.0, trimLong = 3.0, trimLongRange = -1.0..5.0, rail = Reading(11000.0), railTarget = Reading(15000.0),
    misfires = Reading(7.0), misfiresBy = listOf(1, 5, 1, 0), misfireLevels = listOf(Level.NONE, Level.WATCH, Level.NONE, Level.NONE),
    volts = 14.23, load = 42.0, spark = 18.0, rpm = 2100.0, speed = 80.0, gear = Reading(3.0), gearAsked = 4, past = ring(46, misses = { mapOf(27 to 1, 34 to 1, 41 to 5)[it] ?: 0 }).map { it.copy(gathered = it.misses >= MisfireRate.GATHERED) },
)

private fun heat(celsius: Double) = Units.text("°C", celsius)
private fun first(vararg steps: String) = steps.withIndex().joinToString("\n") { (i, step) -> "${i + 1}. $step" }
private fun wave(part: Float, times: Int) = kotlin.math.sin(part * times * 2 * Math.PI)

// What each gauge shows, first from normal to its warning, then while all is well.
private val heats = { it: Float ->
    val coolant = go(it, 20.0, 90.0, 0f, .4f) + go(it, 0.0, 26.0, .5f, 1f)
    EASY.copy(coolant = Reading(coolant), coolantLevel = levelOf(coolant, limits.coolantWatch, limits.coolantOver))
}
private val hotter = { it: Float ->
    val coolant = go(it, 90.0, 116.0, .1f, .95f)
    EASY.copy(coolant = Reading(coolant), coolantLevel = levelOf(coolant, limits.coolantWatch, limits.coolantOver), oil = Reading(go(it, 94.0, 118.0), unproven = true))
}
private val allHeats = { it: Float ->
    val coolant = go(it, 20.0, 116.0, 0f, .8f)
    val trans = go(it, 15.0, 114.0, .1f, 1f)
    EASY.copy(
        coolant = Reading(coolant), coolantLevel = levelOf(coolant, limits.coolantWatch, limits.coolantOver), trans = Reading(trans), transLevel = levelOf(trans, limits.transWatch, limits.transOver),
        oil = Reading(go(it, 16.0, 134.0, .05f, .95f), unproven = true),
    )
}
private val airWarms = { it: Float -> EASY.copy(intake = go(it, 14.0, 52.0, .1f, .9f)) }
private val toYellow = { it: Float -> hotter(it * .62f) }
private val warmsUp = { it: Float -> EASY.copy(coolant = Reading(go(it, 12.0, 90.0, 0f, .6f)), oil = Reading(go(it, 10.0, 92.0, .1f, .85f), unproven = true), trans = Reading(go(it, 9.0, 84.0, .15f, 1f))) }
private val warm = { it: Float -> EASY.copy(coolant = Reading(82 + go(it, 0.0, 5.0)), oil = Reading(go(it, 84.0, 93.0), unproven = true), trans = Reading(go(it, 70.0, 82.0))) }

private val boostShort = { it: Float -> EASY.copy(boostTarget = go(it, 2.0, 16.0, .1f, .3f) * PSI, boost = go(it, 2.0, 9.5, .15f, .7f) * PSI, boostMost = 14 * PSI) }
private val boostArrives = { it: Float -> EASY.copy(boostTarget = go(it, 2.0, 16.0, .1f, .3f) * PSI, boost = go(it, 2.0, 15.7, .15f, .5f) * PSI, boostMost = go(it, 12.0, 15.7, .4f, .5f) * PSI) }

private val slips = { it: Float ->
    val slip = go(it, 10.0, 260.0, .15f, .95f)
    EASY.copy(slip = Reading(slip), slipLevel = levelOf(slip, limits.slipWatch, limits.slipOver))
}
/** Pulling away, holding, and then slipping when it should not. */
private val allSlips = { it: Float -> if (it < .45f) EASY.copy(slip = Reading(go(it, 480.0, 10.0, .1f, .4f)), converterOpen = it < .3f) else slips((it - .45f) / .55f) }
private val holds = { it: Float -> EASY.copy(slip = Reading(8 + 14 * wave(it, 2) + 6 * it)) }

private val trimLeaves = { it: Float ->
    val total = go(it, 2.0, 23.0, .15f, .95f)
    EASY.copy(trimShort = total * .45, trimLong = total * .55, trimLongRange = 1.0..(total * .55 + 1), trimLevel = levelOf(total, limits.trimWatch + 1, limits.trimOver), rail = Reading(go(it, 6000.0, 9000.0)), railTarget = Reading(go(it, 6000.0, 9000.0)))
}
private val trimSwings = { it: Float -> EASY.copy(trimShort = 3 * wave(it, 3) + it, rail = Reading(6000 + 700 * wave(it, 2)), railTarget = Reading(6000 + 700 * wave(it, 2))) }
private val railFollows = { it: Float -> EASY.copy(rail = Reading(go(it, 4500.0, 15000.0, .15f, .75f)), railTarget = Reading(go(it, 4500.0, 15200.0, .1f, .65f))) }

private fun misses(part: Float, second: Int): DriveView {
    val counts = listOf(1, second, 0, 2)
    return EASY.copy(
        misfires = Reading(counts.sum().toDouble()), misfiresBy = counts, misfireLevels = counts.map { levelOf(it.toDouble(), MisfireRate.GATHERED.toDouble(), 19.0) },
        past = ring(20 + (part * 40).toInt(), misses = { if (second > 3 && it > 24 && it % 5 == 0) 3 else 0 }),
    )
}
private val oneMisses = { part: Float -> misses(part, go(part, 0.0, 24.0, .1f, .95f).toInt()) }
private val fewMisses = { part: Float -> misses(part, if (part < .5f) 0 else 1) }

private val notCharged = { it: Float ->
    val volts = go(it, 14.2, 11.7, .1f, .9f)
    EASY.copy(volts = volts, voltsLevel = if (volts < limits.voltsLow) Level.WATCH else Level.NONE, charge = go(it, 84.0, 46.0).toInt(), past = ring(30 + (it * 45).toInt(), volts = { i -> if (i < 38) 14.2 else (14.2 - (i - 38) * .12).coerceAtLeast(11.7) }))
}
private val charges = { it: Float -> EASY.copy(volts = 14.1 + .3 * wave(it, 2) + .1 * it, past = ring(20 + (it * 50).toInt(), volts = { i -> 14.1 + .2 * kotlin.math.sin(i / 4.0) })) }

private val works = { it: Float -> EASY.copy(load = go(it, 9.0, 92.0, .1f, .8f), past = ring(4 + (it * 56).toInt())) }

private val TEMPS = Sight.Dial(Show.TEMPERATURES)
private val TURBO = Sight.Dial(Show.SLIP_AND_BOOST)

/** The gauges one after the other, each with several slides. The owner's wish of 2026-12-27, after a first tour that was too short. */
internal val TOUR = listOf(
    Stop("Colors", TEMPS, heats, listOf(
        Slide("Read the color, not the number", heats) { "The color of a gauge says how things are. One look is enough, and your eyes go back to the road. The numbers are there when you want to know more." },
        Slide("Blue is cold, green is good", warmsUp) { "Blue means it is still warming up: go easy until it turns green. Green is where it belongs. There is nothing to do." },
        Slide("Yellow comes early: watch it", toYellow) { "Something is past where it should be. Ease off and see if it comes back." },
        Slide("Red is important: act on it", hotter) { "Stop where it is safe, then look. The gauge lights up, and a sign with a few words beside it says what is wrong." },
        Slide("Inside and outside", boostArrives, TURBO) { "Two readings share a dial. The large number inside belongs to the bar inside. The number at the bottom edge belongs to the needle and the scale outside. Each has its name right beside it." },
        Slide("Read, calculated, estimated", works, Sight.Small(2, true)) { "Read: the car's own sensors and computers say it, like the coolant.\nCalculated: worked out from such readings, like Load.\nEstimated: a model with assumed values, like the engine oil. Take it as a good guess." },
    )),
    Stop("Temp", TEMPS, hotter, listOf(
        Slide("All the heat on one dial", warm) { "Needle and bottom number: coolant.\nOuter bar: engine oil.\nInner bar: transmission fluid.\nSmall chrome pointer at the rim: the air that goes into the engine." },
        Slide("Where the numbers come from", warm) { "Coolant, transmission and intake air: read from the car.\nEngine oil: estimated. This car does not tell it, so the app follows the heat from coolant, engine speed, load and outside air." },
        Slide("The air going in", airWarms) { "The small chrome pointer at the rim is the intake air, read from the car. It sits above the outside air and climbs when you stand in traffic. Hot air is thinner: less power, and a turbo engine knocks more easily. It has no yellow or red of its own." },
        Slide("Cold: go easy", warmsUp) { "Coolant warms up first. Oil and transmission come later, and the turbo lives on that oil. Wait until all three are green before a hard pull." },
        Slide("What is normal", warm) { "Coolant: about ${heat(82.0)} to ${heat(86.0)} on the road, up to ${heat(100.0)} standing. Transmission: about 20 minutes to reach ${heat(70.0)}. Climbs, towing and hot days raise all of them." },
        Slide("Its levels", allHeats) { "Coolant: blue below ${heat(limits.coolantCold)}, yellow from ${heat(limits.coolantWatch)}, red from ${heat(limits.coolantOver)}.\nTransmission: blue below ${heat(limits.transCold)}, yellow from ${heat(limits.transWatch)}, red from ${heat(limits.transOver)}.\nOil: blue below ${heat(limits.oilCold)}, yellow from ${heat(limits.oilWatch)}, red from ${heat(limits.oilOver)}. Only its bar changes, without a warning." },
        Slide("Running hot: look here first", hotter) { "Stop, engine off, let it cool. Never open it hot.\n" + first("Coolant level with the engine cold", "Leaks, hoses, water pump", "Fans and thermostat") + "\nNo reading shows the coolant level." },
    )),
    Stop("Boost", TURBO, boostShort, listOf(
        Slide("Did the boost arrive?", boostArrives) { "Needle and bottom number: the boost you actually have.\nChrome pointer at the rim: the boost the engine requests right now.\nWhite line across the scale: the most on this drive." },
        Slide("Where the numbers come from", boostArrives) { "Read from the car: the pressure at the turbo, the pressure it asks for, and the air outside.\nCalculated: the outside air is taken off. So zero means no boost." },
        Slide("What is normal", boostArrives) { "Close to zero while you cruise. In a hard pull the chrome pointer, what is requested, jumps ahead. The needle, what you actually have, runs after it. That takes a moment, because the turbo has to spin up first." },
        Slide("The needle stays short", boostShort) { "The chrome pointer shows what is requested, the needle what you actually have. Here the needle never gets there: air is missing. You may feel less power or hear a hiss." },
        Slide("Its levels", boostShort) { "No yellow and no red. Compare the needle with the chrome pointer: actual with requested. Reaching it is good. Staying well below it for a whole pull is a reason to look." },
        Slide("Why it matters", boostArrives) { "A small engine makes its power with the turbo. When boost goes missing, the engine feels weak long before anything breaks. The dash has no gauge for it." },
        Slide("Boost missing: look here first", boostShort) { first("Charge pipes and clamps: loose, split, oily", "Wastegate: its rod, clip and hoses", "Air filter", "Last the turbo itself") },
    )),
    Stop("Slip", TURBO, slips, listOf(
        Slide("Is the transmission holding?", holds) { "Bar and number inside: how much faster the engine turns than the transmission behind it, in turns per minute. Zero is at the top, and the bar grows to the right when the engine runs ahead." },
        Slide("Where the numbers come from", holds) { "Read from the car: the transmission's own computer compares the two sides and says the difference. It also says when it wants them locked together. The app only warns then." },
        Slide("What is normal", holds) { "A short green bar near the top: it holds. When you pull away or it changes gear, it slips on purpose. The gauge does not warn then." },
        Slide("Its levels", allSlips) { "Blue: it slips on purpose, as when you pull away.\nGreen: within ${limits.slipWatch.toInt()} turns per minute, it holds.\nYellow from ${limits.slipWatch.toInt()} and red from ${limits.slipOver.toInt()}, only while it should hold and only if it lasts for a moment." },
        Slide("Why it matters", slips) { "Slip makes heat, and heat ages the fluid. Look at both: this bar, and the transmission bar on the Temp gauge. You may not feel a small slip at all." },
        Slide("It slips: look here first", slips) { first("Fluid level, color and smell", "When was the fluid changed last?", "At a shop: the converter clutch") },
    )),
    Stop("Fuel", Sight.Dial(Show.FUEL), trimLeaves, listOf(
        Slide("Does the fuel fit?", trimSwings) { "Needle and bottom number: fuel trim, how much the engine corrects its fuel right now, in percent.\nChrome pointer at the rim: what it has learned over time." },
        Slide("Fuel pressure inside", railFollows) { "Fill and number inside: the pressure you actually have.\nWhite line: the pressure the engine requests.\nThese engines spray fuel right into the cylinder, with thousands of PSI." },
        Slide("Where the numbers come from", trimSwings) { "Read from the car: the correction of this moment, the learned one, and both fuel pressures.\nCalculated: the needle is the momentary and the learned correction added together." },
        Slide("What is normal", trimSwings) { "Near zero is good. The needle swings all the time: that is how the engine steers its fuel. Short swings do not warn.\nAfter a cold start it stays low for some minutes. The gauge then says warming up." },
        Slide("Its levels", trimLeaves) { "Green: within ${limits.trimWatch.toInt()} percent of zero, to both sides.\nYellow: from ${limits.trimWatch.toInt()} percent, after 20 seconds out there.\nRed: from ${limits.trimOver.toInt()} percent, after 10 seconds.\nThe fuel pressure has no levels: compare its fill with the white line." },
        Slide("Why it matters", railFollows) { "In a hard pull the engine needs the most fuel. If the fill stays short of the white line, it may get too little just then. The high-pressure pump does this work." },
        Slide("Far out: look here first", trimLeaves) { "Right: air that leaks in, the purge valve, fuel pressure.\nLeft: an injector that leaks.\nFill short of the line: fuel level, the pump in the tank, the high-pressure pump.\nIf you smell fuel, do not drive." },
    )),
    Stop("Misfires", Sight.Small(1, false), oneMisses, listOf(
        Slide("Every cylinder counted", oneMisses) { "One bar for each cylinder: the more lines, the more misfires. Empty means it missed nothing.\nLarge number: all misfires of this drive. It appears with the first one.\nRing: when they happened, over the last half hour." },
        Slide("Where the numbers come from", fewMisses) { "Read from the car: its engine computer feels each cylinder that does not push, and counts.\nCalculated: how many of them fell into the last 1000 turns of the engine. The colors go by that, not by the total." },
        Slide("What is normal", fewMisses) { "None, or a few spread over all cylinders. Those are light gray, in the bars and on the ring. As long as nothing was missed, the bars are empty and the ring shows small dots." },
        Slide("Its levels", oneMisses) { "For one cylinder, in 1000 turns of the engine:\nLight gray: 1 or 2. They are far apart, and the car accepts them.\nYellow: from 3. They gather.\nRed: from 19, about where the car turns on its check engine light." },
        Slide("Why it matters", oneMisses) { "Boost is hard on plugs and coils. On some 1.5L and 2.0L engines coolant can leak into a cylinder. The app cannot see that leak, but the same cylinder missing again and again is a reason to look." },
        Slide("One stands out: look here first", oneMisses) { first("Coolant level with the engine cold", "Plug and coil of that cylinder", "Swap the coil with a neighbor: do the misfires move along?", "The injector") },
    )),
    Stop("Battery", Sight.Small(0, true), notCharged, listOf(
        Slide("Is it charging?", charges) { "Large number: the voltage now, with its decimals below.\nRing: the last half hour.\nSmall battery: its charge, from the car's own sensor." },
        Slide("Where the numbers come from", charges) { "Read from the car: the voltage, from the engine computer.\nThe charge in percent is the car's own estimate. The app reads it once at the start of a trip and once after the engine is off." },
        Slide("What is normal", charges) { "Mostly 13 to 14.5 volts while the engine runs. The car lowers it on purpose at times, so a short dip means nothing." },
        Slide("Its levels", notCharged) { "With the engine running:\nBlue ring: ${limits.voltsLow.toInt()} volts and more.\nYellow: below ${limits.voltsLow.toInt()} volts.\nRed: below ${limits.voltsBad.toInt()} volts.\nIt waits 20 seconds first, and ends as soon as the voltage is back." },
        Slide("Not charging: look here first", notCharged) { "The car runs on its battery alone. Drive to a safe place, the engine may stop.\n" + first("The belt", "Battery cables and grounds", "The alternator") },
        Slide("What it cannot tell", charges) { "It cannot say how long a battery will last, or what drains a parked car. The Health page tells how much was lost while the car was parked, and so does the start of the next drive." },
    )),
    Stop("Load", Sight.Small(2, true), works, listOf(
        Slide("How hard is it working?", works) { "Number: the total load of engine, transmission, turbo and alternator together, from 0 to 100 percent. 100 is about the most this engine gives." },
        Slide("Where the numbers come from", works) { "Calculated: the air pressure in the engine shows its force, and a slipping converter makes more of it. The current of the alternator and the boost add their part. How much each counts is assumed.\nAir conditioning has no reading of its own. It shows by what it costs the engine and the alternator." },
        Slide("The last half hour", works) { "On the ring a bar is work: longer and brighter when harder. Low loads are drawn larger, so that small differences show. A dot is next to nothing. When the ring is full, the oldest part goes." },
        Slide("Its levels", works) { "Blue: something is still cold. Gray: coolant, oil and transmission are all warm, ready for a strong pull. Brighter gray only means more load. There is no yellow or red: 100 percent is not a fault. Long blue bars are hard work on a cold engine, and that wears it." },
    )),
)

/** All slides in one row. */
internal val LEAVES = TOUR.flatMapIndexed { i, stop -> stop.slides.indices.map { Leaf(i, it) } }
