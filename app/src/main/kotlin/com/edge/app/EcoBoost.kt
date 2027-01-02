package com.edge.app

import com.edge.core.CarProfile
import kotlin.math.abs

/*
 * The EcoBoost check: what matters for a small turbo engine with direct injection, one line for each thing. Everything here is
 * worked out from finished trips, without Android, so that it can move to other systems. All limits are provisional.
 */

/** In the order of urgency. */
enum class EcoState(val words: String) { LOOK("Look here first"), WATCH("Watch"), FINE("Nothing unusual"), FEW("Not enough trips yet"), UNTOLD("This car does not tell") }

/** [codes]: trouble codes that belong to it. */
enum class EcoTopic(val title: String, val means: String, val first: String, private val codes: Regex) {
    BOOST(
        "Boost, asked and arrived", "The time from the moment the engine asks for boost until it is there. It grows when charge air escapes or the wastegate does not close.",
        "charge pipes and clamps, the wastegate and its hoses, then the turbo.", Regex("P0(234|299|24[3-6])"),
    ),
    RAIL(
        "Fuel pressure, asked and arrived", "Direct injection needs thousands of PSI. The number says how far the fuel rail stays under the pressure the engine asks for, warm and while that holds still. Ford® engines set a fault at about 25 %.",
        "fuel level, the pump in the tank, the high-pressure pump and its valve, the rail pressure sensor.", Regex("P0(08[7-9]|090|19[1-3])"),
    ),
    MISFIRES(
        "Misfires by cylinder", "A few, spread over all cylinders, are normal. The same cylinder again and again after a cold start is the pattern worth a check of the coolant level: coolant can get into a cylinder while the car stands. A weak plug, coil or injector looks the same. Misfires before the first reading of a trip are not counted.",
        "coolant level with the engine cold, then the plug and coil of that cylinder. Swap its coil with a neighbor and see whether the misfires move along. Then the injector.", Regex("P03(0[0-6]|16)"),
    ),
    FUEL(
        "Fuel trim and gas", "Fuel trim is how much the engine corrects its fuel. A jump right after a fill-up can come from the gas, or from fuel vapor for a while. The app compares the trips before and after each fill-up. It is still learning this: one odd fill-up proves nothing.",
        "the next fill-up at another station. If the trim stays away from zero: air leaks, fuel pressure, the front O2 sensor.", Regex("P(017[0-5]|219[56]|218[78])"),
    ),
    KNOCK(
        "Charge air and knock", "Hot charge air or poor fuel makes a turbo engine knock, and the computer then holds back. The octane adjustment is its memory of that: toward -1 is good, above zero means it keeps knocking.",
        "better fuel, then spark plugs, a dirty or blocked intercooler, carbon.", Regex("P03(2[4-9]|3[0-3])"),
    ),
    HEAT(
        "Coolant and oil heat", "A small engine that makes much power runs hot. Hot days and long climbs raise these numbers too. No reading shows the coolant level, so a slow loss stays unseen here until the engine gets hot.",
        "coolant level with the engine cold, every few weeks. Then thermostat, fans, water pump, radiator.", Regex("P(0217|1285|1299|012[568])"),
    ),
    TRANSMISSION(
        "Transmission heat and slip", "Heat ages the fluid. If the engine turns more for the same road speed in the same gear, something slips. Worn or smaller tires do it too.",
        "fluid level and condition, its cooler, the converter clutch.", Regex("P0(7\\d\\d|218)"),
    ),
    BATTERY(
        "Battery", "The charge is the car's own estimate. Cold and short trips lower it, and the car lowers its charging voltage on purpose at times. The app cannot find what drains a parked car.",
        "a load test, the battery cables and grounds, then belt and alternator.", Regex("P0(56[0-3]|62[0256])"),
    );

    fun has(code: String) = codes.matches(code)
}

/** One reading that speaks for a fault, or against it. */
class Clue(val text: String, val speaks: Boolean)

/** One line of the check. [trips]: on how many of them the reading was there. [warns]: what sets it off. [lately]: see [MetricTrend.lately]. */
class EcoLine(val topic: EcoTopic, val state: EcoState, val text: String, val trips: Int, val clues: List<Clue> = emptyList(), val warns: String = "", val lately: Int? = null) {
    /** For a line with little room. */
    val short: String get() = when (state) { EcoState.LOOK -> "Look here"; EcoState.WATCH -> "Watch"; EcoState.FINE -> "No sign"; EcoState.FEW -> "Learning"; EcoState.UNTOLD -> "Not told" }

    /** The title for one line. */
    val name: String get() = when (topic) { EcoTopic.MISFIRES -> "Misfires"; EcoTopic.TRANSMISSION -> "Transmission"; else -> topic.title.substringBefore(",") }

    /** Never "it is fine": only that nothing was seen. */
    val words: String get() = if (state == EcoState.FINE) "Nothing unusual seen in ${counted(trips)}" else state.words
}

/** What one trip tells about such an engine, beside the numbers of [Metric]. Null is what it did not tell. */
class TurboNotes(
    val coldStart: Boolean? = null,
    /** Added on this trip, by cylinder. */
    val misfires: List<Int>? = null,
    /** The same until the engine was warm, on a cold start only. */
    val misfiresCold: List<Int>? = null,
    /** Those with much boost in the seconds before the car counted them. Null in what was kept before 0.11.10 from an archived trip. */
    val misfiresHard: List<Int>? = null,
    /** Of [misfiresHard] those with cool charge air, under [COOL_AIR]. Null when no charge air was told. */
    val misfiresCool: List<Int>? = null,
    /** Fuel level in the first and the last minute, in percent. */
    val fuelFrom: Double? = null,
    val fuelTo: Double? = null,
    val octane: Double? = null,
    val knocks: Int? = null,
    /** Charge air over outside air at speed, in °C. */
    val chargeOver: Double? = null,
    val oilTop: Double? = null,
    /** Which of [ASKED] the car answered at all. */
    val told: Set<String> = emptySet(),
)

private const val COOLANT = "ECT (°C)"
private const val TRIM = "STFT1 (%)"
private const val BOOST_WANTED = "TCBP_DSD (kPa)"
private const val RAIL_WANTED = "FRP_DSD (kPa)"
private const val FLUID = "TFT (°C)"
private const val OIL_HEAT = "EOT (°C)"
private const val FUEL_LEVEL = "FUEL_LEVEL (%)"
private const val OCTANE = "OCTADJ (ratio)"
private const val CHARGE_AIR = "CHARGETEMP (°C)"

/** Cool air is denser: more of it gets into the cylinder, and the spark has a harder time. °C after the intercooler. */
internal const val COOL_AIR = 20.0
private const val MISSES = "MISSES (count)"
internal const val BY_CYLINDER = "MISSES_CYL1 (count)"
private const val KNOCKS = "KNOCK_CYL1 (count)"
internal val ASKED = listOf(COOLANT, TRIM, BOOST_WANTED, RAIL_WANTED, FLUID, OIL_HEAT, FUEL_LEVEL, OCTANE, CHARGE_AIR, MISSES, BY_CYLINDER, KNOCKS)

/** How much a counter of the car went up. It can still hold the drive before, and begins anew at some point. */
private class Added {
    private var last: Double? = null
    private var sum = 0.0

    /** How much was added just now. */
    fun add(count: Double?): Double {
        if (count == null) return 0.0
        val before = last
        val more = if (before == null) 0.0 else if (count >= before) count - before else count
        sum += more
        last = count
        return more
    }

    val value: Int? get() = if (last == null) null else sum.toInt()
}

/** Collects the [TurboNotes] while a trip is read. */
internal class TurboReader(cylinders: Int, private val warmFrom: Double) {
    private val told = HashSet<String>()
    private val missesOf = (1..cylinders).map { "MISSES_CYL$it (count)" }
    private val knocksOf = (1..cylinders).map { "KNOCK_CYL$it (count)" }
    private val misses = missesOf.map { Added() }
    private val early = missesOf.map { Added() }
    private val hard = DoubleArray(cylinders)
    private val cool = DoubleArray(cylinders)
    private var coolPull = false
    private var chargeTold = false
    private var boosted: Double? = null
    private var pressure = false
    private val knocks = knocksOf.map { Added() }
    private val level = ArrayList<Double>()
    private var second = -1L
    private var firstCoolant: Double? = null
    private var warm = false
    private var octane: Double? = null
    private var oil: Double? = null
    private var over = 0.0
    private var overSeconds = 0.0

    fun add(time: Double, step: Double, coolant: Double?, kmh: Double?, read: (String) -> Double?) {
        if (coolant != null) {
            if (firstCoolant == null) firstCoolant = coolant
            if (coolant >= warmFrom) warm = true
        }
        val charge = read(CHARGE_AIR)
        if (charge != null) chargeTold = true
        read("MAP (kPa)")?.let {
            pressure = true
            if (it >= HARD_KPA) {
                boosted = time
                coolPull = charge != null && charge < COOL_AIR
            }
        }
        val pulled = boosted?.let { time - it <= COUNTED_AFTER_S } == true
        missesOf.forEachIndexed { i, name ->
            val count = read(name)
            val more = misses[i].add(count)
            if (pulled) hard[i] += more
            if (pulled && coolPull) cool[i] += more
            if (!warm) early[i].add(count)
        }
        knocksOf.forEachIndexed { i, name -> knocks[i].add(read(name)) }
        read(OCTANE)?.let { octane = it }
        read(OIL_HEAT)?.let { oil = maxOf(oil ?: it, it) }
        if (time.toLong() != second) {
            second = time.toLong()
            for (name in ASKED) if (name !in told && read(name) != null) told += name
            read(FUEL_LEVEL)?.let(level::add)
        }
        val outside = read("AAT (°C)")
        if (warm && charge != null && outside != null && kmh != null && kmh >= AT_SPEED_KMH) {
            over += (charge - outside) * step
            overSeconds += step
        }
    }

    fun notes(): TurboNotes {
        val cold = firstCoolant?.let { it <= COLD_START }
        return TurboNotes(
            cold, all(misses), if (cold == true) all(early) else null, if (pressure && all(misses) != null) hard.map { it.toInt() } else null,
            if (pressure && chargeTold && all(misses) != null) cool.map { it.toInt() } else null,
            if (level.isEmpty()) null else middle(level.take(MINUTE)), if (level.isEmpty()) null else middle(level.takeLast(MINUTE)),
            octane, knocks.mapNotNull { it.value }.takeIf { it.isNotEmpty() }?.sum(), if (overSeconds >= ENOUGH_S) over / overSeconds else null, oil, told,
        )
    }

    /** Only when every cylinder told. */
    private fun all(counts: List<Added>): List<Int>? = counts.mapNotNull { it.value }.takeIf { it.size == counts.size && it.isNotEmpty() }

    private companion object {
        const val COLD_START = 40.0
        const val AT_SPEED_KMH = 60.0
        const val ENOUGH_S = 20.0
        const val MINUTE = 60

        /** About 7 PSI of boost. */
        const val HARD_KPA = 150.0

        /** The car is asked for each count every 20 seconds or so. */
        const val COUNTED_AFTER_S = 25.0
    }
}

/** The fuel level rose by this much, in points: a fill-up. Less can be the tank sloshing on a hill. */
private const val FILLED = 15.0

/** The trips on each tank of gas, oldest first. A trip during which the tank was filled is mixed, so it is in none. */
internal fun tanksOf(inOrder: List<TripSummary>): List<List<TripSummary>> {
    val tanks = ArrayList<ArrayList<TripSummary>>()
    tanks.add(ArrayList())
    var last: Double? = null
    for (trip in inOrder) {
        val from = trip.notes?.fuelFrom
        val to = trip.notes?.fuelTo
        val before = last
        if (from != null && before != null && from - before >= FILLED) tanks.add(ArrayList())
        if (from != null && to != null && to - from >= FILLED) tanks.add(ArrayList()) else tanks[tanks.lastIndex].add(trip)
        if (to != null) last = to
    }
    return tanks.filter { it.isNotEmpty() }
}

/** A tank on which the engine behaved unlike on all the others. [over]: a later one was as usual again. */
private class OddTank(val over: Boolean, val text: String)

private const val TRIM_JUMP = 5.0
private const val OCTANE_JUMP = .2

/** Looks for the newest tank that stands out, by at least two trips on it and two on the others. */
private fun oddTank(tanks: List<List<TripSummary>>, metric: Metric): OddTank? {
    fun trims(trips: List<TripSummary>) = trips.mapNotNull { it.values[metric] }
    fun octanes(trips: List<TripSummary>) = trips.mapNotNull { it.notes?.octane }
    fun typical(values: List<Double>) = if (values.size >= 2) middle(values) else null
    for (i in tanks.indices.reversed()) {
        val others = tanks.filterIndexed { n, _ -> n != i }.flatten()
        val here = typical(trims(tanks[i]))
        val usual = typical(trims(others))
        val octaneHere = typical(octanes(tanks[i]))
        val octaneUsual = typical(octanes(others))
        val said = listOfNotNull(
            if (here != null && usual != null && abs(here - usual) >= TRIM_JUMP) "trim ${show(here, 1, signed = true)} %, usually ${show(usual, 1, signed = true)} %" else null,
            if (octaneHere != null && octaneUsual != null && octaneHere - octaneUsual >= OCTANE_JUMP) "octane adjustment ${show(octaneHere, 2)}, usually ${show(octaneUsual, 2)}" else null,
        ).joinToString("; ")
        if (said.isEmpty()) continue
        if (i == tanks.lastIndex) return OddTank(false, "Changed with the last fill-up: $said.")
        // With two tanks nobody knows which one is the odd one.
        if (tanks.size == 2) return null
        // Newer ones were looked at first and did not stand out, if there was enough to look at.
        val over = tanks.drop(i + 1).any { trims(it).size >= 2 }
        return OddTank(over, "One fill-up stood out: $said. " + if (over) "Back to usual since." else "Too few trips since then.")
    }
    return null
}

/** Most misfires in one cylinder: [its] of [all]. */
internal class Gathered(val cylinder: Int, val its: Int, val all: Int)

private const val FEWEST_MISFIRES = 5
private const val MOST_OF_THEM = .7
internal const val TIMES = 3
internal const val NEWEST_TRIPS = 6

/** One odd drive means nothing: the same cylinder has to lead on at least three. */
internal fun gathered(trips: List<List<Int>>): Gathered? {
    val sums = sumOf(trips)
    val all = sums.sum()
    val its = sums.maxOrNull() ?: return null
    val place = sums.indexOf(its)
    val led = trips.count { leads(it, place) }
    return if (all >= FEWEST_MISFIRES && its >= MOST_OF_THEM * all && led >= TIMES) Gathered(place + 1, its, all) else null
}

/** Has the cylinder at [place] more misfires on this trip than every other one? A tie leads nobody. */
internal fun leads(trip: List<Int>, place: Int): Boolean = trip.getOrElse(place) { 0 } > (trip.filterIndexed { i, _ -> i != place }.maxOrNull() ?: 0)

internal fun sumOf(trips: List<List<Int>>): List<Int> = (0 until (trips.maxOfOrNull { it.size } ?: 0)).map { i -> trips.sumOf { it.getOrElse(i) { 0 } } }

private fun counted(count: Int) = if (count == 1) "1 trip" else "$count trips"

/** Empty for a car without such an engine. The most urgent first. It says nothing about when a part will fail. */
fun ecoBoostCheck(car: CarProfile, trips: List<TripSummary>, trends: List<MetricTrend> = trendsOf(trips, car)): List<EcoLine> =
    if (car.ecoBoost) EcoCheck(car, trips.sortedBy { it.id.substringAfter("_USB_") }, trends.associateBy { it.metric }).lines().sortedBy { it.state } else emptyList()

/** The whole check in a few words. */
fun ecoSummary(lines: List<EcoLine>): String {
    val look = lines.count { it.state == EcoState.LOOK }
    val watch = lines.count { it.state == EcoState.WATCH }
    return when {
        look + watch > 0 -> listOfNotNull("$look to look at first".takeIf { look > 0 }, "$watch to watch".takeIf { watch > 0 }).joinToString(", ")
        lines.any { it.state == EcoState.FINE } -> "Nothing unusual seen so far"
        else -> "Getting to know your engine"
    }
}

/** [trips] in order, oldest first. */
private class EcoCheck(private val car: CarProfile, private val trips: List<TripSummary>, private val trends: Map<Metric, MetricTrend>) {
    private val limits = Guides.of(car).limits
    private val codes = trips.lastOrNull { it.codes?.stored != null }?.codes
    private val notes = trips.mapNotNull { it.notes }

    fun lines() = listOf(boost(), rail(), misfires(), fuel(), knock(), heat(), transmission(), battery())

    /** After three trips without an answer it is called a reading this car does not have. */
    private fun tells(header: String) = header in car.columnsByHeader && (notes.size < TIMES || notes.any { header in it.told })

    /** A code of the newest reading weighs more than the numbers. A permanent one alone is an old story. */
    private fun line(topic: EcoTopic, state: EcoState, text: String, count: Int = 0): EcoLine {
        val stored = codes?.stored.orEmpty().filter(topic::has)
        val pending = codes?.pending.orEmpty().filter(topic::has)
        val all = (stored + pending).distinct()
        val told = state != EcoState.UNTOLD
        val clues = if (!told) emptyList() else cluesOf(topic) + listOfNotNull(if (all.isNotEmpty()) Clue("Trouble code ${all.joinToString()}", true) else if (codes != null) Clue("No trouble code that belongs to it", false) else null)
        val warns = if (told) warnsAt(topic) else ""
        if (all.isEmpty()) return EcoLine(topic, state, text, count, clues, warns, latelyOf(topic))
        return EcoLine(topic, minOf(state, if (stored.isNotEmpty()) EcoState.LOOK else EcoState.WATCH), "Trouble code ${all.joinToString()}. $text", count, clues, warns, latelyOf(topic))
    }

    private fun trendsFor(topic: EcoTopic) = when (topic) {
        EcoTopic.BOOST -> listOf(Metric.BOOST_RISE)
        EcoTopic.RAIL -> listOf(Metric.RAIL_SHORT)
        EcoTopic.MISFIRES -> listOf(Metric.MISFIRE_RATE)
        EcoTopic.FUEL -> listOf(Metric.CRUISE_TRIM, Metric.IDLE_TRIM)
        EcoTopic.KNOCK -> emptyList()
        EcoTopic.HEAT -> listOf(Metric.COOLANT_TOP, Metric.WARM_UP)
        EcoTopic.TRANSMISSION -> listOf(Metric.TRANS_TOP, Metric.TURNS)
        EcoTopic.BATTERY -> listOf(Metric.KEY_VOLTS, Metric.VOLTS)
    }.mapNotNull { trends[it] }.filter { it.now != null }

    /** Over a fixed limit, whatever it was before. */
    private fun over(metric: Metric, now: Double) = when (metric) {
        Metric.COOLANT_TOP -> now >= limits.coolantWatch
        Metric.TRANS_TOP -> now >= limits.transWatch
        Metric.RAIL_SHORT -> now >= RAIL_WATCH
        Metric.IDLE_TRIM, Metric.CRUISE_TRIM -> abs(now) >= limits.trimWatch
        Metric.MISFIRE_RATE -> now >= MISFIRES_LOOK
        else -> false
    }

    private fun cluesOf(topic: EcoTopic): List<Clue> = trendsFor(topic).map { Clue("${it.metric.title.removeSuffix("*")}: ${moved(it)}", it.level != Level.NONE || over(it.metric, it.now!!)) } + when (topic) {
        EcoTopic.MISFIRES -> cylindersOf(trips)?.let { all -> listOf(all.worst?.let { Clue("Cylinder ${it.number}: ${it.misfires} of ${all.sum} misfires on the last ${all.trips} trips", true) } ?: Clue("No cylinder stands out", false)) }.orEmpty()
        EcoTopic.KNOCK -> {
            val octane = nowAndBefore(notes.mapNotNull { it.octane })
            val charge = nowAndBefore(notes.mapNotNull { it.chargeOver })
            listOfNotNull(
                octane?.let { (now, before) -> Clue("Octane adjustment: ${show(now, 2, signed = true)}, before ${show(before, 2, signed = true)}", now > 0 || now - before >= OCTANE_JUMP) },
                charge?.let { (now, before) -> Clue("Charge air over outside air: ${show(Units.size("°C", now))} ${Units.name("°C")}, before ${show(Units.size("°C", before))}", now - before >= CHARGE_HOTTER) },
            )
        }
        EcoTopic.TRANSMISSION -> slipWhenHot()?.let { listOf(if (it >= Metric.TURNS.step) Clue("It slips more on the hotter trips", true) else Clue(if (it >= SLIGHT) "Slip on the hotter trips only a little higher" else "No more slip on the hotter trips", false)) }.orEmpty()
        EcoTopic.BATTERY -> nowAndBefore(trips.mapNotNull { it.battery?.chargePercent?.toDouble() })?.let { (now, before) -> listOf(Clue("Charge: ${show(now)} %, before ${show(before)} %", now <= CHARGE_WATCH || before - now >= CHARGE_LOST)) }.orEmpty()
        else -> emptyList()
    }

    /** The worst of its readings. */
    private fun latelyOf(topic: EcoTopic): Int? = trendsFor(topic).mapNotNull { it.lately }.maxOrNull()

    private fun degrees(size: Double) = "${show(Units.size("°C", size))} ${Units.name("°C")}"

    private fun warnsAt(topic: EcoTopic): String = when (topic) {
        EcoTopic.BOOST -> "Boost ${show(Metric.BOOST_RISE.step, 1)} s later than on your first trips."
        EcoTopic.RAIL -> "Pressure ${show(RAIL_WATCH)} % under its target, or ${show(Metric.RAIL_SHORT.step)} % further under than on your first trips."
        EcoTopic.MISFIRES -> "One cylinder far ahead of the others, or ${show(Metric.MISFIRE_RATE.step)} more misfires per 1000 turns than on your first trips."
        EcoTopic.FUEL -> "Fuel trim ${show(limits.trimWatch)} % away from zero, ${show(Metric.IDLE_TRIM.step)} % further than on your first trips, or a jump after a fill-up."
        EcoTopic.KNOCK -> "Octane adjustment over zero or up by ${show(OCTANE_JUMP, 1)}, more knocks per trip, or charge air ${degrees(CHARGE_HOTTER)} hotter than on your first trips."
        EcoTopic.HEAT -> "Coolant ${Units.heat(limits.coolantWatch)}, oil ${Units.heat(limits.oilWatch)}, coolant ${degrees(Metric.COOLANT_TOP.step)} hotter than on your first trips and over ${Units.heat(limits.coolantUsual.endInclusive)}, or a warm-up ${show(Metric.WARM_UP.step)} min longer."
        EcoTopic.TRANSMISSION -> "Fluid ${Units.heat(limits.transWatch)}, or ${degrees(Metric.TRANS_TOP.step)} hotter than on your first trips and over ${Units.heat(limits.transUsual.endInclusive)}, or more slip."
        EcoTopic.BATTERY -> "Charge ${show(CHARGE_WATCH)} % or ${show(CHARGE_LOST)} % lost, ${show(Metric.KEY_VOLTS.step, 1)} V less before the start, or ${show(Metric.VOLTS.step, 1)} V less while charging."
    }

    private fun size(metric: Metric) = trends[metric]?.points?.size ?: 0
    private fun worse(metric: Metric) = trends[metric]?.let { it.level != Level.NONE } == true
    private fun say(metric: Metric, value: Double) = Units.text(metric.unit, value, metric.decimals, signed = metric.upIsWorse == null)

    /** "95 °C, before 94 °C", or the newest alone while there are too few. */
    private fun moved(trend: MetricTrend): String {
        val now = trend.now
        val before = trend.before
        return if (now == null || before == null) say(trend.metric, trend.points.last()) else "${say(trend.metric, now)}, before ${say(trend.metric, before)}"
    }

    private fun few(count: Int) = " ${counted(count)} so far, $TRIPS_FOR_TREND are needed."

    private fun boost(): EcoLine {
        val topic = EcoTopic.BOOST
        val trend = trends[Metric.BOOST_RISE] ?: return if (tells(BOOST_WANTED)) line(topic, EcoState.FEW, "No strong acceleration to time yet.") else line(topic, EcoState.UNTOLD, "It does not say how much boost it asks for.")
        val count = trend.points.size
        val now = trend.now
        val before = trend.before
        if (now == null || before == null) return line(topic, EcoState.FEW, "Arrived after ${moved(trend)}.${few(count)}", count)
        val state = if (now - before >= 2 * trend.metric.step) EcoState.LOOK else if (worse(trend.metric)) EcoState.WATCH else EcoState.FINE
        return line(topic, state, "Arrived after ${moved(trend)}.", count)
    }

    private fun rail(): EcoLine {
        val topic = EcoTopic.RAIL
        val trend = trends[Metric.RAIL_SHORT] ?: return if (tells(RAIL_WANTED)) line(topic, EcoState.FEW, "Needs some steady driving with a warm engine.") else line(topic, EcoState.UNTOLD, "It does not say how much fuel pressure it asks for.")
        val count = trend.points.size
        val now = trend.now ?: return line(topic, EcoState.FEW, "Under its target by ${moved(trend)}.${few(count)}", count)
        val state = if (now >= RAIL_LOOK) EcoState.LOOK else if (now >= RAIL_WATCH || worse(trend.metric)) EcoState.WATCH else EcoState.FINE
        return line(topic, state, "Under its target by ${moved(trend)}.", count)
    }

    private fun misfires(): EcoLine {
        val topic = EcoTopic.MISFIRES
        val all = notes.mapNotNull { it.misfires }
        val newest = all.takeLast(NEWEST_TRIPS)
        val cold = notes.mapNotNull { it.misfiresCold }.takeLast(NEWEST_TRIPS)
        val trend = trends[Metric.MISFIRE_RATE]
        val rate = trend?.now
        val count = maxOf(all.size, size(Metric.MISFIRE_RATE))
        if (count == 0) {
            // The car's own average of its last ten drives, from a reading of the codes.
            val own = trips.lastOrNull { it.codes?.tests != null }?.codes?.tests?.let(::misfiresOf).orEmpty().mapNotNull { it.average }
            if (own.isNotEmpty()) return line(topic, if (own.sum() >= FEWEST_MISFIRES && own.max() >= MOST_OF_THEM * own.sum()) EcoState.WATCH else EcoState.FINE, "The car's own average of ten drives, by cylinder: ${own.joinToString()}.", TEN_DRIVES)
            return if (tells(BY_CYLINDER) || tells(MISSES)) line(topic, EcoState.FEW, "None recorded with a count yet.") else line(topic, EcoState.UNTOLD, "It gives no count while driving. Read the codes for its own test results.")
        }
        val afterCold = gathered(cold)
        val any = gathered(newest)
        val ahead = cylindersOf(trips)
        val worst = ahead?.worst
        val state = when {
            afterCold != null || worst?.state == EcoState.LOOK || rate != null && rate >= MISFIRES_LOOK -> EcoState.LOOK
            any != null || worst != null || worse(Metric.MISFIRE_RATE) -> EcoState.WATCH
            count >= TRIPS_FOR_TREND -> EcoState.FINE
            else -> EcoState.FEW
        }
        val text = when {
            afterCold != null -> "Cylinder ${afterCold.cylinder} has ${afterCold.its} of ${afterCold.all} misfires of the last ${cold.size} cold starts."
            any != null -> "Cylinder ${any.cylinder} has ${any.its} of ${any.all} misfires of the last ${counted(newest.size)}."
            worst != null -> "Cylinder ${worst.number} has ${worst.misfires} of ${ahead.sum} misfires of the last ${counted(ahead.trips)}."
            newest.isNotEmpty() -> "By cylinder on the last ${counted(newest.size)}: ${sumOf(newest).joinToString()}."
            else -> "${moved(trend!!)} per 1000 turns. Which cylinder is not told."
        }
        return line(topic, state, if (state == EcoState.FEW) text + few(count) else text, count)
    }

    private fun fuel(): EcoLine {
        val topic = EcoTopic.FUEL
        val idle = trends[Metric.IDLE_TRIM]
        val cruise = trends[Metric.CRUISE_TRIM]
        val count = maxOf(size(Metric.IDLE_TRIM), size(Metric.CRUISE_TRIM))
        if (count == 0) return if (tells(TRIM)) line(topic, EcoState.FEW, "Needs some warm driving.") else line(topic, EcoState.UNTOLD, "It does not say how it corrects its fuel.")
        val numbers = listOfNotNull(cruise?.let { "steady speed ${say(it.metric, it.now ?: it.points.last())}" }, idle?.let { "idle ${say(it.metric, it.now ?: it.points.last())}" })
            .joinToString(", ").replaceFirstChar(Char::uppercase) + "."
        val worst = listOfNotNull(idle?.now, cruise?.now).maxOfOrNull { abs(it) } ?: return line(topic, EcoState.FEW, numbers + few(count), count)
        val tanks = tanksOf(trips)
        val odd = oddTank(tanks, if (size(Metric.CRUISE_TRIM) >= size(Metric.IDLE_TRIM)) Metric.CRUISE_TRIM else Metric.IDLE_TRIM)
        val state = when {
            worst >= limits.trimOver -> EcoState.LOOK
            worst >= limits.trimWatch || worse(Metric.IDLE_TRIM) || worse(Metric.CRUISE_TRIM) || odd?.over == false -> EcoState.WATCH
            else -> EcoState.FINE
        }
        val gas = odd?.text ?: if (!tells(FUEL_LEVEL)) "It does not tell its fuel level, so fill-ups are not seen." else if (tanks.size > 1) "No fill-up stood out so far." else "No fill-up to compare yet."
        return line(topic, state, "$numbers $gas", count)
    }

    private fun knock(): EcoLine {
        val topic = EcoTopic.KNOCK
        val octanes = notes.mapNotNull { it.octane }
        val knocks = notes.mapNotNull { it.knocks?.toDouble() }
        val over = notes.mapNotNull { it.chargeOver }
        val count = maxOf(octanes.size, knocks.size, over.size)
        if (count == 0) return if (tells(OCTANE) || tells(KNOCKS) || tells(CHARGE_AIR)) line(topic, EcoState.FEW, "Needs some warm driving.") else line(topic, EcoState.UNTOLD, "Neither knock nor the heat of the charge air.")
        fun now(values: List<Double>) = nowAndBefore(values)?.first ?: values.lastOrNull()
        fun up(values: List<Double>, step: Double) = nowAndBefore(values)?.let { (now, before) -> now - before >= step } == true
        val text = listOfNotNull(
            now(octanes)?.let { "octane adjustment ${show(it, 2, signed = true)}" },
            now(knocks)?.let { "knock counted ${show(it)} times a trip" },
            now(over)?.let { "charge air ${show(Units.size("°C", it))} ${Units.name("°C")} over outside air" },
        ).joinToString(", ").replaceFirstChar(Char::uppercase) + "."
        if (count < TRIPS_FOR_TREND) return line(topic, EcoState.FEW, text + few(count), count)
        val moreKnock = nowAndBefore(knocks)?.let { (now, before) -> now - before >= KNOCKS_MORE && now >= 2 * before } == true
        val knocking = octanes.size >= TRIPS_FOR_TREND && (now(octanes) ?: 0.0) > 0
        val state = if (knocking || up(octanes, OCTANE_JUMP) || moreKnock || up(over, CHARGE_HOTTER)) EcoState.WATCH else EcoState.FINE
        return line(topic, state, text, count)
    }

    private fun heat(): EcoLine {
        val topic = EcoTopic.HEAT
        val level = "The app cannot see the coolant level."
        val trend = trends[Metric.COOLANT_TOP] ?: return if (tells(COOLANT)) line(topic, EcoState.FEW, "Needs a trip that gets warm. $level") else line(topic, EcoState.UNTOLD, level)
        val count = trend.points.size
        val oils = notes.mapNotNull { it.oilTop }
        val oil = nowAndBefore(oils)?.first
        val text = "Coolant at most ${moved(trend)}." + ((oil ?: oils.lastOrNull())?.let { " Oil ${Units.heat(it)}." } ?: "") + " $level"
        val now = trend.now ?: return line(topic, EcoState.FEW, text + few(count), count)
        val state = when {
            now >= limits.coolantOver || oil != null && oil >= limits.oilOver -> EcoState.LOOK
            now >= limits.coolantWatch || oil != null && oil >= limits.oilWatch || worse(Metric.COOLANT_TOP) || worse(Metric.WARM_UP) -> EcoState.WATCH
            else -> EcoState.FINE
        }
        return line(topic, state, if (worse(Metric.WARM_UP)) "$text It warms up slower than before." else text, count)
    }

    private fun transmission(): EcoLine {
        val topic = EcoTopic.TRANSMISSION
        val trend = trends[Metric.TRANS_TOP] ?: return if (tells(FLUID)) line(topic, EcoState.FEW, "Needs a trip that gets warm.") else line(topic, EcoState.UNTOLD, "It does not say how hot its fluid gets.")
        val count = trend.points.size
        val text = "Fluid at most ${moved(trend)}."
        val now = trend.now ?: return line(topic, EcoState.FEW, text + few(count), count)
        val hot = slipWhenHot()
        val step = Metric.TURNS.step
        val state = when {
            now >= limits.transOver -> EcoState.LOOK
            now >= limits.transWatch || worse(Metric.TRANS_TOP) || worse(Metric.TURNS) || hot != null && hot >= step -> EcoState.WATCH
            else -> EcoState.FINE
        }
        val slip = when {
            worse(Metric.TURNS) -> " It slips more than before."
            hot != null && hot >= step -> " It slips more on the hotter trips."
            hot != null && hot >= SLIGHT -> " Slip a little higher on the hotter trips, still small."
            size(Metric.TURNS) >= TRIPS_FOR_TREND -> " Slip steady."
            else -> ""
        }
        return line(topic, state, text + slip, count)
    }

    /** Engine turns per road speed: the hotter half of the trips against the cooler half. */
    private fun slipWhenHot(): Double? {
        val both = trips.mapNotNull { trip -> trip.values[Metric.TRANS_TOP]?.let { heat -> trip.values[Metric.TURNS]?.let { heat to it } } }.sortedBy { it.first }
        if (both.size < TRIPS_FOR_TREND) return null
        val half = both.size / 2
        return middle(both.takeLast(half).map { it.second }) - middle(both.take(half).map { it.second })
    }

    private fun battery(): EcoLine {
        val topic = EcoTopic.BATTERY
        val charges = trips.mapNotNull { it.battery?.chargePercent?.toDouble() }
        val charge = nowAndBefore(charges)
        val key = trends[Metric.KEY_VOLTS]
        val running = trends[Metric.VOLTS]
        val count = maxOf(charges.size, size(Metric.KEY_VOLTS), size(Metric.VOLTS))
        if (count == 0) return line(topic, EcoState.FEW, "Nothing recorded yet.")
        val text = listOfNotNull(
            if (charge != null) "charge ${show(charge.first)} %, before ${show(charge.second)} %" else charges.lastOrNull()?.let { "charge ${show(it)} %" },
            key?.let { "${say(it.metric, it.now ?: it.points.last())} before the start" },
            running?.takeIf { charges.isEmpty() && key == null || worse(Metric.VOLTS) }?.let { "charging at ${moved(it)}" },
        ).joinToString("; ").replaceFirstChar(Char::uppercase) + "."
        val state = when {
            charge != null && charge.first <= CHARGE_LOOK -> EcoState.LOOK
            charge != null && (charge.first <= CHARGE_WATCH || charge.second - charge.first >= CHARGE_LOST) || worse(Metric.KEY_VOLTS) || worse(Metric.VOLTS) -> EcoState.WATCH
            count >= TRIPS_FOR_TREND -> EcoState.FINE
            else -> EcoState.FEW
        }
        return line(topic, state, if (state == EcoState.FEW) text + few(count) else text, count)
    }

    private companion object {
        const val TEN_DRIVES = 10

        /** In percent under the target. Ford sets a fault at about 25. */
        const val RAIL_WATCH = 8.0
        const val RAIL_LOOK = 12.0

        /** Per 1000 turns: the lower end of Ford's own limit. */
        const val MISFIRES_LOOK = 18.0
        const val KNOCKS_MORE = 5.0
        const val CHARGE_HOTTER = 10.0
        const val SLIGHT = .3
        const val CHARGE_LOOK = 50.0
        const val CHARGE_WATCH = 65.0
        const val CHARGE_LOST = 8.0
    }
}
