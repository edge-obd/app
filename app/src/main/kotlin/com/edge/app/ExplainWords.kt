package com.edge.app

import androidx.compose.ui.graphics.Color

/** Straight down and straight up on a dial, in degrees clockwise from 3 o'clock. */
private const val DOWN = 90f
private const val UP = 270f

/** Where the parts of a shared dial lie, in parts of its radius: see [SharedDial]. */
private const val ON_NEEDLE = .76f
private const val ON_BAND = .635f
private const val ON_NUMBER = .845f

private fun Gauge.angle(value: Double) = START + SWEEP * fraction(value)

private fun heat(celsius: Double) = Units.text("°C", celsius)
private val gray = Ink.grey

/** The bands of a gauge as they are drawn, so that the words can never differ from the colors. [words] says a number, [means] what a band stands for, by how many are before it. */
private fun Gauge.spans(words: (Double) -> String, means: (Zone, Int) -> String): List<Shade> = bands.mapIndexed { i, band ->
    val from = if (i == 0) null else bands[i - 1].end
    Shade(colourOf(band.zone), if (from == null) "Below ${words(band.end)}" else if (i == bands.lastIndex) "From ${words(from)}" else "${words(from)} to ${words(band.end)}", means(band.zone, i))
}

private fun coolantSpans(guide: CarGuide) = "Coolant" to guide.gauges.coolant.spans(::heat) { zone, _ ->
    when (zone) {
        Zone.COLD -> "Blue: still warming up. Go easy."
        Zone.GOOD -> "Green: warm, as it should be."
        Zone.WATCH -> "Yellow: warmer than usual. Ease off and watch it."
        else -> "Red: too hot. Stop where it is safe and let it cool."
    }
}

private fun transSpans(guide: CarGuide) = "Transmission fluid" to guide.gauges.trans.spans(::heat) { zone, _ ->
    when (zone) {
        Zone.COLD -> "Blue: still cold. It takes the longest to warm up."
        Zone.GOOD -> "Green: warm, as it should be."
        Zone.WATCH -> "Yellow: hot. Ease off, above all when towing or climbing."
        else -> "Red: too hot. Stop where it is safe."
    }
}

private fun oilSpans(guide: CarGuide) = "Engine oil, only its bar" to guide.gauges.oil.spans(::heat) { zone, _ ->
    when (zone) {
        Zone.COLD -> "Blue: cold. No hard pulls yet."
        Zone.GOOD -> "Green: warm."
        Zone.WATCH -> "Yellow: hot. There is no warning beside the dial for it."
        else -> "Red: very hot."
    }
}

private fun trimSpans(guide: CarGuide, waits: Boolean = false) = "Fuel trim" to guide.gauges.trim.spans({ "${show(it, signed = true)} %" }) { zone, before ->
    val takes = before < 2
    when (zone) {
        Zone.GOOD -> "Green: normal, to both sides of zero."
        Zone.WATCH -> if (takes) "Yellow: it takes much fuel away.${if (waits) " After 20 seconds." else ""}" else "Yellow: it adds much fuel.${if (waits) " After 20 seconds." else ""}"
        else -> if (takes) "Red: far too much fuel.${if (waits) " After 10 seconds." else ""}" else "Red: far too little fuel.${if (waits) " After 10 seconds." else ""}"
    }
}

private fun slipSpans(guide: CarGuide): Pair<String, List<Shade>> {
    val (watch, over) = guide.limits.slipWatch.toInt() to guide.limits.slipOver.toInt()
    // Yellow and red need to know whether it should hold: only the cars with readings of their own tell that.
    return "Converter slip" to listOfNotNull(
        Shade(Ink.good, "Within $watch turns per minute", "Green: it holds."),
        Shade(Ink.cold, "More, while it may slip", "Blue: pulling away or changing gear. That is normal."),
        Shade(Ink.watch, "$watch to $over, while it should hold", "Yellow, if it lasts for a moment.").takeIf { guide.ownReadings },
        Shade(Ink.over, "From $over, while it should hold", "Red, if it lasts for a moment.").takeIf { guide.ownReadings },
    )
}

private fun noColors(what: String, gauge: Gauge, unit: String, why: String) = what to listOf(Shade(gray, "${show(gauge.from)} to ${show(gauge.to)} $unit", "The whole scale. $why"))

/** The example as this car would show it: what is requested, and the pressure at the turbo, are told only by the cars with readings of their own. */
private fun example(guide: CarGuide) = EXAMPLE.copy(
    boostAtTurbo = guide.ownReadings, boostTarget = EXAMPLE.boostTarget.takeIf { guide.ownReadings }, railTarget = if (guide.ownReadings) EXAMPLE.railTarget else Reading(),
    misfiresBy = List(guide.car.cylinders) { EXAMPLE.misfiresBy.getOrElse(it) { 0 } }, misfireLevels = List(guide.car.cylinders) { EXAMPLE.misfireLevels.getOrElse(it) { Level.NONE } },
)

private const val BELOW_ZERO = "Below zero the engine sucks: no boost."

/** The tour is about the dials of the Edge. */
internal fun fitsTour(guide: CarGuide) = guide.dials == Guides.EDGE.dials && guide.shows(Show.CONVERTER_SLIP) && guide.shows(Show.TRANSMISSION) && guide.car.cylinders == 4

/** The slides of the tour about a gauge, without the first one, which names its parts, and the one with the levels: both stand above in full. */
private fun toured(vararg names: String) = TOUR.filter { it.name in names }.flatMap { it.slides.drop(1) }.filter { it.head != "Its levels" }.map { it.head to it.words }

/** For the gauges the tour does not have. */
private fun general(what: Show): List<Pair<String, String>> = when (what) {
    Show.COOLANT -> listOf(
        "Coolant" to "Read from the car. It warms up in the first minutes and then stays nearly the same. Climbs, towing, hot days and standing in traffic raise it.",
        "Running hot: look here first" to "Stop, engine off, let it cool. Never open it hot. Then the coolant level with the engine cold, leaks, fans and thermostat.",
    )
    Show.TRANSMISSION -> listOf("Transmission fluid" to "Read from the car. It warms up slower than the engine. Heat ages it, so a cooler transmission lasts longer. If it runs hot: fluid level, color and smell, and its cooler.")
    Show.INTAKE_AIR -> listOf("Intake air" to "Read from the car: the air that goes into the engine. It sits above the outside air and climbs when you stand in traffic. Hot air is thinner and costs power.")
    Show.BOOST -> listOf(
        "Boost" to "Read from the car, with the air outside taken off. So zero means no boost. Close to zero while you cruise, and it climbs in a hard pull.",
        "Boost missing: look here first" to "Charge pipes and clamps, wastegate, air filter, and last the turbo itself.",
    )
    Show.SPARK -> listOf("Spark timing" to "Read from the car: how early the engine lights the fuel. It moves all the time. When the engine is about to knock, its computer takes some of it back.")
    Show.FUEL_TRIM -> listOf(
        "Fuel trim" to "Read from the car: how much the engine corrects its fuel, the correction of this moment and the learned one together. Near zero is good. Short swings are normal. After a cold start it stays low until the engine is warm. That is normal too.",
        "Far out: look here first" to "Right: air that leaks in, the purge valve, fuel pressure.\nLeft: an injector that leaks.\nIf you smell fuel, do not drive.",
    )
    Show.FUEL_RAIL -> listOf("Fuel pressure" to "Read from the car. A hard pull needs the most. If it stays short of what is requested: fuel level, the pump in the tank, the high-pressure pump.")
    Show.CONVERTER_SLIP -> listOf(
        "Converter slip" to "Read from the car: how much faster the engine turns than the transmission behind it. When you pull away or it changes gear, it slips on purpose.",
        "It slips when it should hold: look here first" to "Fluid level, color and smell. Then, at a shop, the converter clutch.",
    )
    Show.GEAR -> listOf("Gear" to "Calculated from engine speed and road speed. If it stays away from the gear that is asked for, check the transmission fluid first.")
    Show.ENGINE_SPEED -> listOf("Engine speed" to "Read from the car, in turns per minute.")
    Show.BATTERY -> listOf("Voltage" to "Read from the car. Mostly 13 to 14.5 volts while the engine runs. If it stays low: the belt, battery cables and grounds, the alternator.")
    else -> what.parts.flatMap(::general)
}

/** [x] to the right of the middle and [y] below it, in parts of the radius: beside a number, so that the mark does not cover its digits. */
private fun placed(x: Float, y: Float, name: String, says: String, colour: Color = Ink.text) =
    Label(Math.toDegrees(kotlin.math.atan2(y.toDouble(), x.toDouble())).toFloat(), kotlin.math.hypot(x, y), name, says, colour)

private fun number(name: String, value: String) =
    placed(.08f + .045f * value.substringBefore(" PSI").count { it != ' ' }, ON_NUMBER - .03f, "Number at the bottom: $name", "The same in digits, here $value.", ICE)

/** All about the gauge, for this car and in the units in use. */
internal fun explain(ask: Ask, guide: CarGuide): Explained = ask.dial?.let { dial(it, guide) } ?: small(ask.small, guide)

private fun dial(what: Show, guide: CarGuide): Explained {
    val g = guide.gauges
    val d = example(guide)
    val tour = fitsTour(guide)
    fun more(vararg names: String) = if (tour) toured(*names) else what.parts.filter(guide::shows).flatMap(::general).ifEmpty { general(what) }
    return when (what) {
        Show.TEMPERATURES -> {
            val trans = guide.shows(Show.TRANSMISSION)
            val marks = listOfNotNull(
                Label(g.coolant.angle(d.coolant.value!!), ON_NEEDLE, "Needle: coolant", "How hot the coolant is, on the scale around the dial.", ICE),
                number("Coolant", heat(d.coolant.value)),
                Label(g.coolant.angle(66.0), if (trans) .5385f else .538f, if (trans) "Outer bar: engine oil" else "Bar: engine oil", "Longer is hotter. The color of the bar says if that is good. ${if (trans) "Estimated, this car does not tell it." else ""}".trim(), OIL).takeIf { trans },
                Label(g.coolant.angle(48.0), .4495f, "Inner bar: transmission fluid", "The same for the transmission.", TRANS).takeIf { trans },
                Label(g.intake.angle(d.intake!!), .538f, "Bar: intake air", "The air that goes into the engine. Some engines tell their oil temperature: then the bar is the oil.", CHROME).takeIf { !trans },
                (if (trans) placed(-.28f, .42f, "Numbers in the middle", "Oil and transmission in digits.") else placed(-.25f, .31f, "Number in the middle", "The bar in digits.")),
                Label(g.coolant.angle(d.intake), 1f, "Small chrome pointer: intake air", "The air that goes into the engine, on the same scale.", CHROME).takeIf { trans },
                Label(g.coolant.angle(115.0), ON_BAND, "Colored band", "The part the coolant is in lights up."),
            )
            Explained(
                "Temperatures", "How warm engine and transmission are, all on one dial.", d, marks,
                listOfNotNull(coolantSpans(guide), transSpans(guide).takeIf { trans }, oilSpans(guide).takeIf { trans }), if (tour) more("Temp") else general(Show.COOLANT) + general(Show.INTAKE_AIR),
            )
        }
        Show.SLIP_AND_BOOST -> {
            val slips = guide.shows(Show.CONVERTER_SLIP)
            val gauge = if (d.boostAtTurbo || slips) g.boostAtTurbo else g.boostInManifold
            val marks = listOfNotNull(
                Label(gauge.angle(psi(d.boost)!!), ON_NEEDLE, "Needle: boost", "The pressure the turbo makes right now.", ICE),
                number("Boost", "${show(psi(d.boost))} PSI"),
                psi(d.boostTarget)?.let { Label(gauge.angle(it), 1f, "Chrome pointer at the rim: requested", "The boost the engine asks for right now. In a pull the needle should catch up with it.", CHROME) },
                Label(gauge.angle(psi(d.boostMost)!!), ON_BAND, "White line: the most", "The highest boost of this drive."),
                if (slips) Label(g.slip.angle(22.0), .513f, "Bar inside: converter slip", "How much faster the engine turns than the transmission behind it. Short is good.", Ink.good)
                else Label(g.spark.angle(0.0), .538f, "Bar inside: spark timing", "How early the engine lights the fuel, in degrees.", TIMING),
                Label(UP, .513f, "Gray line: no slip", "The bar grows to the right when the engine runs ahead, and to the left when the car pushes the engine.").takeIf { slips },
                placed(-.25f, .31f, "Number in the middle", if (slips) "The slip in turns per minute." else "The spark timing in degrees."),
            )
            Explained(
                if (slips) "Boost and Converter Slip" else "Boost and spark", if (slips) "Does the boost arrive, and does the transmission hold?" else "Does the boost arrive, and does the engine hold back?", d, marks,
                listOfNotNull(slipSpans(guide).takeIf { slips }, noColors("Boost", gauge, "PSI", if (gauge.from < 0) BELOW_ZERO else "No yellow and no red.")),
                if (tour) more("Boost", "Slip") else general(Show.BOOST) + general(if (slips) Show.CONVERTER_SLIP else Show.SPARK),
            )
        }
        Show.FUEL -> {
            val two = guide.twoBanks
            val marks = listOfNotNull(
                Label(g.trim.angle(d.trimTotal!!), ON_NEEDLE, "Needle: fuel trim", "How much the engine corrects its fuel right now. To the right it adds fuel, to the left it takes some away.", ICE),
                if (two) Label(DOWN, ON_NUMBER, "Numbers at the bottom: Trim 1 and 2", "One for each side of the engine.", ICE) else number("Fuel Trim", "${show(d.trimTotal, signed = true)} %"),
                Label(g.trim.angle(d.trimLong!!), 1f, "Chrome pointer at the rim: learned", "What the engine has learned over time, the long-term trim.", CHROME),
                Label(g.trim.angle(d.trimLongRange!!.start), ON_BAND, "Two white lines", "The lowest and highest long-term trim of the last minute."),
                Label(g.rail.angle(.62), .538f, "Fill inside: fuel pressure", "The pressure in the fuel rail right now.", CHROME),
                kpsi(d.railTarget.value)?.let { Label(g.rail.angle(it), .538f, "White line inside: requested", "The pressure the engine asks for. The fill should reach it.") },
                placed(-.25f, .31f, "Number in the middle", "The fuel pressure in PSI."),
                Label(g.trim.angle(-14.0), ON_BAND, "Colored band", "The part the needle is in lights up."),
            )
            Explained("Fuel", "Does the engine get the right amount of fuel, with enough pressure?", d.copy(trimBank2 = 1.0.takeIf { two }), marks, listOf(trimSpans(guide, waits = true), noColors("Fuel pressure", Gauge(0.0, Band(g.rail.to * 1000, Zone.NONE)), "PSI", "No yellow and no red.")), more("Fuel"))
        }
        else -> plain(what, guide)
    }
}

/** A dial with one reading. */
private fun plain(what: Show, guide: CarGuide): Explained {
    val g = guide.gauges
    val d = example(guide)
    class One(val title: String, val about: String, val gauge: Gauge, val value: Double, val said: String, val spans: List<Pair<String, List<Shade>>>, val target: Double? = null)
    val one = when (what) {
        Show.COOLANT -> One("Coolant", "How warm the engine is.", g.coolant, d.coolant.value!!, heat(d.coolant.value), listOf(coolantSpans(guide)))
        Show.TRANSMISSION -> One("Transmission", "How warm the transmission fluid is.", g.trans, d.trans.value!!, heat(d.trans.value), listOf(transSpans(guide)))
        Show.BOOST -> (if (d.boostAtTurbo) g.boostAtTurbo else g.boostInManifold).let { One("Boost", "The pressure the turbo makes.", it, psi(d.boost)!!, "${show(psi(d.boost), 1)} PSI", listOf(noColors("", it, "PSI", if (it.from < 0) BELOW_ZERO else "No yellow and no red.")), psi(d.boostTarget)) }
        Show.FUEL_RAIL -> One("Fuel rail", "The pressure of the fuel.", g.rail, kpsi(d.rail.value)!!, "${show(kpsi(d.rail.value), 2)} $K_PSI", listOf(noColors("", g.rail, K_PSI, "No yellow and no red.")), kpsi(d.railTarget.value))
        Show.FUEL_TRIM -> One("Fuel trim", "How much the engine corrects its fuel.", g.trim, d.trimTotal!!, "${show(d.trimTotal, signed = true)} %", listOf(trimSpans(guide)))
        Show.BATTERY -> One("Battery", "Is it being charged?", g.volts, d.volts!!, "${show(d.volts, 1)} V", listOf("With the engine running" to g.volts.spans({ "${show(it, 1)} volts" }) { zone, before -> if (zone == Zone.GOOD) "Green: it is charged." else if (before == 0) "Red: hardly any charge. Look at the belt and the alternator." else if (before == 1) "Yellow: low." else "No color: higher than usual." }))
        Show.GEAR -> One("Gear", "The gear it drives in, and the one that is asked for.", g.gear, d.gear.value!!, show(d.gear.value), listOf(noColors("", g.gear, "", "A warning comes when it stays away from the gear that is asked for.")), d.gearAsked?.toDouble())
        Show.CONVERTER_SLIP -> One("Converter Slip", "Does the transmission hold?", g.slip, d.slip.value!!, "${show(d.slip.value)} turns per minute", listOf(slipSpans(guide)))
        Show.SPARK -> One("Spark timing", "How early the engine lights the fuel.", g.spark, d.spark!!, "${show(d.spark)}°", listOf(noColors("", g.spark, "degrees", "No yellow and no red.")))
        Show.INTAKE_AIR -> One("Intake air", "The air that goes into the engine.", g.intake, d.intake!!, heat(d.intake), listOf(noColors("", g.intake.heat, Units.name("°C"), "No yellow and no red.")))
        else -> One("Engine speed", "How fast the engine turns.", g.rpm, d.rpm!!, "${show(d.rpm)} turns per minute", listOf(noColors("", g.rpm, "turns per minute", "No yellow and no red.")))
    }
    val marks = listOfNotNull(
        Label(one.gauge.angle(one.value), ON_NEEDLE, "Needle", "The reading on the scale, here ${one.said}.", ICE),
        placed(-.09f - .1f * one.said.substringBefore(" ").trimEnd('°').length.coerceAtMost(3), .40f, "Number", "The same in digits."),
        one.target?.let { Label(one.gauge.angle(it), .93f, "Pointer: requested", "What the car asks for. The needle should reach it.", CHROME) },
        d.trimLongRange?.takeIf { what == Show.FUEL_TRIM }?.let { Label(one.gauge.angle(it.start), ON_BAND, "Two white lines", "The lowest and highest long-term trim of the last minute.") },
        if (one.gauge.zoned) Label(one.gauge.angle(one.gauge.bands.last().let { one.gauge.to - (one.gauge.to - one.gauge.bands[one.gauge.bands.size - 2].end) / 2 }), ON_BAND, "Colored band", "The part the needle is in lights up.") else null,
    )
    return Explained(one.title, one.about, d, marks, one.spans, general(what))
}

private fun voltSpans(guide: CarGuide): Pair<String, List<Shade>> {
    val (low, bad) = show(guide.limits.voltsLow) to show(guide.limits.voltsBad)
    return "With the engine running" to listOf(
        Shade(ICE, "From $low volts", "Blue ring: no warning."),
        Shade(Ink.watch, "$bad to $low volts", "Yellow: low. It waits 20 seconds first."),
        Shade(Ink.over, "Below $bad volts", "Red number: the battery is nearly empty."),
    )
}

/** Where the words and pictures stand on a small dial that is cut by the right edge of the screen: [x] to the left of the edge and [y] down, in parts of its radius. */
private fun beside(x: Float, y: Float, name: String, says: String, colour: Color = Ink.text) =
    Label(Math.toDegrees(kotlin.math.atan2(y.toDouble(), -x.toDouble())).toFloat(), kotlin.math.hypot(x, y), name, says, colour)

/** On the ring, [part] of the half hour from its beginning. */
private fun ring(part: Float, name: String, says: String, colour: Color = Ink.text) = Label(90f + 180f * part, .87f, name, says, colour)

/** The order of [extras]. */
private fun small(which: Int, guide: CarGuide): Explained {
    val d = example(guide)
    val now = Label(90f + 180f * (d.past.size - .5f) / Past.PARTS, .97f, "Bright dot: now", "The ring fills from the bottom to the top. When it is full, the oldest part goes.")
    val battery = Show.BATTERY !in guide.dials
    return when {
        which == 2 -> Explained(
            "Load", "How hard the car works right now, from 0 to 100 percent.", d,
            listOf(
                beside(.63f, -.08f, "Number: total load", if (guide.ownReadings) "Engine, transmission, turbo and alternator together." else "The engine, and what else this car tells."),
                ring(.42f, "Ring: the last half hour", "Each line is a part of it. Longer and brighter means harder work. A dot is next to nothing."), now,
            ),
            listOf("" to listOf(
                Shade(COLD, "Blue", "Something is still cold. Long blue lines are hard work on a cold engine."),
                Shade(gray, "Gray", "All of it is warm, ready for a strong pull."),
                Shade(WARM, "Brighter gray", "More load. There is no yellow and no red: 100 percent is not a fault."),
            )),
            toured("Load"),
        )
        which == 1 && guide.misfires -> Explained(
            "Misfires", "Every time a cylinder does not push, counted for each cylinder.", d,
            listOf(
                beside(.30f, -.36f, "Number: all of this drive", "It appears with the first misfire."),
                beside(.62f, .24f, "Bars: one for each cylinder", "The more lines, the more misfires. Empty means none. The digit below is the cylinder."),
                ring(.33f, "Ring: when they happened", "The last half hour. A small dot means nothing was missed, a line means misfires."), now,
            ),
            listOf("One cylinder, in 1000 turns of the engine" to listOf(
                Shade(gray, "1 or 2", "Light gray: far apart. That is accepted."),
                Shade(Ink.watch, "From ${MisfireRate.GATHERED}", "Yellow: they gather."),
                Shade(Ink.over, "From the limit of the car", "Red: about where it turns on the check engine light."),
            )),
            toured("Misfires"),
        )
        which == 0 && battery -> Explained(
            "Battery", "Is the battery being charged?", d,
            listOfNotNull(
                beside(.58f, -.36f, "Large number: the voltage", "Now, with its decimals below."),
                ring(.42f, "Ring: the last half hour", "Longer means a higher voltage."), now,
                beside(.60f, .50f, "Small battery: its charge", "How full it is, from the car's own sensor. A gray pulse: still asking the car.").takeIf { guide.ownReadings },
            ),
            listOf(voltSpans(guide)), if (guide.ownReadings) toured("Battery") else general(Show.BATTERY),
        )
        else -> {
            val air = which == 1 && Show.INTAKE_AIR !in guide.dials
            val speed = guide.shows(Show.ENGINE_SPEED)
            Explained(
                if (air) "Intake air" else if (speed) "Speed" else "Engine", if (air) "The air that goes into the engine." else if (speed) "The speed of the car." else "How fast the engine turns.", d,
                listOf(beside(.36f, -.10f, "Number", if (air) "Its temperature." else if (speed) "Read from the car." else "In turns per minute.")),
                listOf("" to listOf(Shade(gray, "Always gray", "It has no yellow and no red."))), if (air) general(Show.INTAKE_AIR) else if (speed) listOf("Speed" to "Read from the car. The dash can show a little more.") else general(Show.ENGINE_SPEED),
            )
        }
    }
}
