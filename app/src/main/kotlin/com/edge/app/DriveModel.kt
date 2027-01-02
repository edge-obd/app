package com.edge.app

import com.edge.core.LiveState
import com.edge.core.OilEstimate
import com.edge.core.Phase
import kotlin.math.abs

/** One reading. [unproven]: one of the maker's own that was never compared with another tool on this car. */
data class Reading(val value: Double? = null, val unproven: Boolean = false)

/** What the Drive screen shows. Null means no fresh data and is drawn as a dash. */
data class DriveView(
    val coolant: Reading = Reading(),
    val coolantPerMinute: Double? = null,
    val coolantLevel: Level = Level.NONE,
    val trans: Reading = Reading(),
    val transPerMinute: Double? = null,
    val transLevel: Level = Level.NONE,
    /** Engine oil. Nobody gives a limit for it here, so there is no warning. Its bar is colored by assumed ones. */
    val oil: Reading = Reading(),
    /** [oil] is not measured but worked out from the other readings, see [OilEstimate]. */
    val oilEstimated: Boolean = false,
    /** kPa above outside air, calculated with the barometer. In the manifold, or at the turbo when [boostAtTurbo]. */
    val boost: Double? = null,
    /** Actual and target are both measured before the throttle, by Ford-only codes. */
    val boostAtTurbo: Boolean = false,
    /** Null when the car does not report a target. Never estimated. */
    val boostTarget: Double? = null,
    val boostSeconds: Double? = null,
    /** The highest boost of this drive, and the average while there was some, see [BoostMarks]. In kPa like [boost]. */
    val boostMost: Double? = null,
    val trimShort: Double? = null,
    val trimLong: Double? = null,
    /** The lowest and highest long-term trim of the last minute. The car keeps one for each load, so it jumps about while driving. */
    val trimLongRange: ClosedFloatingPointRange<Double>? = null,
    /** Short and long together, for engines with two banks of cylinders. */
    val trimBank2: Double? = null,
    val trimLevel: Level = Level.NONE,
    /** The trim is low because the engine is warming up after a cool start, see [ColdEngine]. Said in words, not as a warning. */
    val trimWarmsUp: Boolean = false,
    val volts: Double? = null,
    /** The car's own reading, good to hundredths. An adapter gives tenths. */
    val voltsFine: Boolean = false,
    val voltsLevel: Level = Level.NONE,
    /** The voltage limits only count with the engine running. */
    val engineRunning: Boolean = false,
    val rpm: Double? = null,
    val load: Double? = null,
    val intake: Double? = null,
    val rail: Reading = Reading(),
    val railTarget: Reading = Reading(),
    val slip: Reading = Reading(),
    /** The car tells its oil temperature. Decided by its sensors, so that a missed reading does not change a dial. */
    val oilTold: Boolean = false,
    /** What the car asks for while the converter is to hold. Null while it is open, and in cars that do not say it. */
    val slipTarget: Double? = null,
    val converterOpen: Boolean = false,
    /** Only while the converter is to hold: slip is normal at any other time. */
    val slipLevel: Level = Level.NONE,
    /** Counted by the car since this drive began. */
    val misfires: Reading = Reading(),
    /** How near each cylinder is to the car's own limit, see [MisfireRate]. */
    val misfireLevels: List<Level> = emptyList(),
    /** What the car counted in each cylinder in this drive, cylinder 1 first. Empty when it does not say. */
    val misfiresBy: List<Int?> = emptyList(),
    /** How much of the way from cold to working temperature the coldest of coolant, oil and transmission is. 1: ready for a strong pull. */
    val warmth: Double? = null,
    /** The last half hour, oldest first, for the rings of the small dials. */
    val past: List<RingPart?> = emptyList(),
    /** What the car's own battery sensor says, in percent. */
    val charge: Int? = null,
    val spark: Double? = null,
    /** Engaged gear, CALCULATED from shaft or engine speed and road speed. Unproven while it rests on a maker's own reading. */
    val gear: Reading = Reading(),
    val gearAsked: Int? = null,
    val gearLevel: Level = Level.NONE,
    val moving: Boolean = false,
    /** Road speed, km/h. */
    val speed: Double? = null,
    /** Air outside, °C. */
    val outside: Double? = null,
    /** Where these usually are this long after the start, see [WarmUp]. */
    val coolantUsual: ClosedFloatingPointRange<Double>? = null,
    val transUsual: ClosedFloatingPointRange<Double>? = null,
    /** What was not heard of for a while and only stands there until a newer one comes, see [Holding]. */
    val old: Set<Part> = emptySet(),
) {
    /** The car went silent: every number is an old one. */
    fun aged() = copy(old = Part.entries.toSet())

    /** On the shared dial the coolant sets the colors, unless the transmission is nearer to trouble. */
    val transLeads: Boolean get() = transLevel > coolantLevel

    /** The second bank is further from zero than the first, so the colors and the words belong to it. */
    val bank2Leads: Boolean get() = trimLevel != Level.NONE && abs(trimBank2 ?: 0.0) > abs(trimTotal ?: 0.0)

    val trimTotal: Double? get() = if (trimShort != null && trimLong != null) trimShort + trimLong else null
}

/** Finds a reading by its CSV header, because the same reading can come from different codes. */
fun LiveState.reading(header: String): Reading {
    val sensor = sensors.firstOrNull { it.header == header && it.id in latest } ?: return Reading()
    return Reading(latest[sensor.id], sensor.ford && !sensor.checked)
}

/** Seconds between the moments two readings were read. Null when one of them is not there. */
fun LiveState.apart(one: String, other: String): Double? {
    fun at(header: String) = sensors.firstOrNull { it.header == header && it.id in readAt }?.let { readAt.getValue(it.id) }
    return abs((at(one) ?: return null) - (at(other) ?: return null))
}

/** Misfires of each cylinder since the recording began. The car's own numbers can still hold the drive before, so only what is added counts. */
internal class ByCylinder(cylinders: Int = 4) {
    private val first = arrayOfNulls<Double>(cylinders)
    private val last = arrayOfNulls<Double>(cylinders)
    val added: List<Int>? get() = if (last.any { it == null }) null else last.indices.map { (last[it]!! - first[it]!!).toInt() }

    /** The counts, cylinder 1 first. */
    fun add(counts: List<Double?>) {
        counts.forEachIndexed { i, count ->
            if (count == null) return@forEachIndexed
            if (first[i] == null || count < last[i]!!) first[i] = if (first[i] == null) count else 0.0 // It began anew: a new drive.
            last[i] = count
        }
    }
}

private const val VOLTS_HOLD_S = 20.0 // A short dip is not a flat battery.
private const val ROW_GAP_S = 8.0 // Over Bluetooth rows came up to 5 s apart. With 3 s between them at most, no warning would ever have come on.

/**
 * Seconds past a trim limit before yellow and red come on. MEASURED on 11 drives of the Edge, 2.7 hours, healthy or not: it was past 8 %
 * for 10 to 33 % of the time. Yellow would come on 107 times after 5 s, 14 times after 15 s and 4 times after 20 s. Red 3 times after 10 s.
 */
private const val TRIM_WATCH = 20.0
private const val TRIM_OVER = 10.0

/** Too much fuel taken away is normal while the engine is [cold]. Too much added is not, so that side keeps its limits. */
internal fun Limits.trimLevel(trim: Double, cold: Boolean): Level {
    val taken = cold && trim < 0
    val watch = if (taken) maxOf(trimWatch, trimColdWatch) else trimWatch
    val over = if (taken) maxOf(trimOver, trimColdOver) else trimOver
    return if (abs(trim) >= over) Level.OVER else if (abs(trim) >= watch) Level.WATCH else Level.NONE
}

/** Where the warming up begins on the small dial, in degrees C. */
private const val COLD_START = 10.0

/** The lowest and highest value of the last [seconds]. */
internal class Span(private val seconds: Double) {
    private val seen = ArrayDeque<Pair<Double, Double>>()

    fun add(now: Double, value: Double?): ClosedFloatingPointRange<Double>? {
        while (seen.isNotEmpty() && now - seen.first().first > seconds) seen.removeFirst()
        // The same value many times a second is kept once a second.
        if (value != null && seen.lastOrNull().let { it == null || it.second != value || now - it.first >= 1 }) seen.addLast(now to value)
        return if (seen.isEmpty()) null else seen.minOf { it.second }..seen.maxOf { it.second }
    }
}

/** Turns engine states into what the Drive screen shows. Used from one thread. [add] takes seconds on a steady clock. */
class DriveModel(guide: CarGuide = Guides.EDGE, private val ring: Double = Past.SECONDS, private val stays: Double = MisfireRate.STAYS) {
    private val limits = guide.limits
    private var tripId: String? = null
    private var coolantTrend = Trend()
    private var transTrend = Trend()
    private var boostTimer = BoostTimer()
    private var boostMarks = BoostMarks()
    private var coolantHold = ColourHold(maxGapSeconds = ROW_GAP_S, bridges = true)
    private var transHold = ColourHold(maxGapSeconds = ROW_GAP_S, bridges = true)
    private var voltsHold = ColourHold(VOLTS_HOLD_S, ROW_GAP_S, bridges = true, clearsAtOnce = true)
    private var trimHold = SlowHold(TRIM_WATCH, TRIM_OVER)
    private var trimSpan = Span(60.0)
    private var coldEngine = ColdEngine()
    private var coldHold = ColourHold(maxGapSeconds = ROW_GAP_S, bridges = true) // The trim swings, the words are to stand still.
    private var slipHold = ColourHold()
    private var movedAt: Double? = null
    private var coolantWarmUp = WarmUp(limits.coolantUsual, WarmUp.COOLANT)
    private var transWarmUp = WarmUp(limits.transUsual, WarmUp.TRANSMISSION)
    private val gearbox = guide.gearbox
    private var liveGear = gearbox?.let { LiveGear(it) }
    private var gearHold = ColourHold()
    private val cylinders = guide.car.cylinders
    private var misfireRate = MisfireRate(cylinders, stays)
    private var past = Past(ring)
    private val oilFromOthers = if (guide.oilFromOthers) OilEstimate() else null // Lives on through a break in the recording: oil stays warm.

    private val holding = Holding()

    /** What the last state really said, without anything that only stays on the screen. For the graphs. */
    var read = DriveView()
        private set

    fun add(state: LiveState, now: Double): DriveView {
        read = told(state, now)
        return holding.show(read, state.phase == Phase.RECORDING, now)
    }

    private fun told(state: LiveState, now: Double): DriveView {
        if (state.phase != Phase.RECORDING) {
            startOver(null)
            // While waiting, this is the battery voltage the adapter measures at the plug every 2 s. In other phases it is old.
            return DriveView(volts = if (state.phase == Phase.WAITING) state.volts else null)
        }
        if (state.tripId != tripId) startOver(state.tripId)

        val coolant = state.reading("ECT (°C)")
        val transNow = state.reading("TFT (°C)")
        val trans = kept(state, "TFT (°C)") { it < limits.transWatch }
        val measuredOil = state.reading("EOT (°C)")
        val oilGuess = if (measuredOil.value != null) null else oilFromOthers?.add(
            now, coolant.value, state.reading("RPM").value, state.reading("MAP (kPa)").value, state.reading("VSS (km/h)").value,
            kept(state, "AAT (°C)").value, kept(state, "IAT (°C)").value, trans.value, state.reading("RUNTIME (s)").value
        )
        val volts = state.reading("VPWR (V)").value ?: state.reading("VBAT (V)").value
        coolantTrend.add(now, coolant.value)
        transTrend.add(now, transNow.value)

        val outside = kept(state, "BARO (kPa)").value
        // The Ford target is for the pressure before the throttle, so it is only compared with the reading from there.
        // Decided by the sensors this car has, not by what is fresh now, so the tile never changes its meaning on a drive.
        val headers = state.sensors.map { it.header }.toSet()
        val atTurbo = "BOOST_DES (kPa)" !in headers && "TCBP (kPa)" in headers && "TCBP_DSD (kPa)" in headers
        val pressure = if (atTurbo) state.reading("TCBP (kPa)").value
        else state.reading("BOOST_ACT (kPa)").value ?: state.reading("MAP (kPa)").value
        val wanted = state.reading(if (atTurbo) "TCBP_DSD (kPa)" else "BOOST_DES (kPa)").value
        val boost = if (pressure != null && outside != null) pressure - outside else null
        val target = if (wanted != null && outside != null) wanted - outside else null
        boostTimer.add(now, boost, target)
        boostMarks.add(boost)

        val trimShort = state.reading("STFT1 (%)").value
        val trimLong = state.reading("LTFT1 (%)").value
        val shortBank2 = state.reading("STFT2 (%)").value
        val longBank2 = state.reading("LTFT2 (%)").value
        val bank2 = if (shortBank2 != null && longBank2 != null) shortBank2 + longBank2 else null
        val trims = if (trimShort != null && trimLong != null) listOfNotNull(trimShort + trimLong, bank2) else null
        val cold = coldEngine.add(now, coolant.value)

        val rpm = state.reading("RPM").value
        val running = (rpm ?: 0.0) > 0
        val input = state.reading("NT (rpm)")
        liveGear?.add(now, rpm, state.reading("VSS (km/h)").value, input.value, state.reading("GEAR_CMD (code)").value, state.reading("SHIFT_ST (code)").value)
        val slip = state.reading("TC_SLIPACT (1/min)").takeIf { it.value != null }
            ?: Reading(if (rpm != null && input.value != null) rpm - input.value else null, input.unproven)
        // MEASURED on 2026-12-23: 0 to 20 while it is locked, up to 290 while it closes, and 1020 for "not asked to hold".
        val slipAsked = state.reading("SLIP_DSD (1/min)").value
        val open = slipAsked != null && slipAsked >= 1000
        if ((state.reading("VSS (km/h)").value ?: 0.0) > 3) movedAt = now

        val misses = (1..cylinders).map { kept(state, "MISSES_CYL$it (count)").value }
        // Only Ford's own list has a total. Elsewhere it is the sum, once every cylinder was told.
        val missed = if ("MISSES (count)" in headers || misses.any { it == null }) kept(state, "MISSES (count)") else Reading(misses.sumOf { it ?: 0.0 }, unproven = true)
        val missLevels = if (misses.all { it == null }) emptyList() else misfireRate.add(now, rpm, misses)

        // With the engine off, a battery sits under this limit without anything being wrong.
        val voltsLevel = voltsHold.update(now, volts?.let {
            if (!running || it >= limits.voltsLow) Level.NONE else if (it < limits.voltsBad) Level.OVER else Level.WATCH
        })
        // MEASURED on the Edge: the coolant settles at 81 to 86. The transmission needs more than 20 minutes in the cold, long after the coolant.
        val warmth = coolant.value?.let { water ->
            listOfNotNull(water to limits.coolantUsual.start - 2, (oilGuess ?: measuredOil.value)?.let { it to limits.oilWorking }, trans.value?.let { it to limits.transCold })
                .minOf { (now, warm) -> ((now - COLD_START) / (warm - COLD_START)).coerceIn(0.0, 1.0) }
        }

        // Only the Edge tells what boost it asks for at that place.
        val load = systemLoad(rpm, state.reading("MAP (kPa)").value, state.reading("LOAD (%)").value ?: state.reading("LOAD_ABS (%)").value, slip.value, ownScale = atTurbo, state.reading("SPARKADV (deg)").value, stands = state.reading("VSS (km/h)").value == 0.0,
            amps = kept(state, "ALT_AMPS (A)").value, turbo = boost.takeIf { atTurbo })

        return DriveView(
            coolant = coolant,
            coolantPerMinute = if (coolant.value == null) null else coolantTrend.perMinute(now),
            coolantLevel = coolantHold.update(now, coolant.value?.let {
                if (it >= limits.coolantOver) Level.OVER else if (it >= limits.coolantWatch) Level.WATCH else Level.NONE
            }),
            trans = trans,
            transPerMinute = if (transNow.value == null) null else transTrend.perMinute(now),
            transLevel = transHold.update(now, trans.value?.let {
                if (it >= limits.transOver) Level.OVER else if (it >= limits.transWatch) Level.WATCH else Level.NONE
            }),
            oil = oilGuess?.let { Reading(it, unproven = true) } ?: measuredOil,
            oilEstimated = oilGuess != null,
            oilTold = "EOT (°C)" in headers,
            boost = boost,
            boostAtTurbo = atTurbo,
            boostTarget = target,
            boostSeconds = if (target == null) null else boostTimer.lastSeconds,
            boostMost = boostMarks.most,
            trimShort = trimShort,
            trimLong = trimLong,
            trimLongRange = trimSpan.add(now, trimLong),
            trimBank2 = bank2,
            trimLevel = trimHold.update(now, trims?.maxOf { limits.trimLevel(it, cold) }),
            trimWarmsUp = coldHold.update(now, trims?.let { if (cold && it.min() <= -limits.trimWatch) Level.WATCH else Level.NONE }) != Level.NONE && cold,
            volts = volts,
            voltsFine = state.reading("VPWR (V)").value != null,
            voltsLevel = voltsLevel,
            engineRunning = running,
            rpm = rpm,
            load = load,
            intake = kept(state, "IAT (°C)").value,
            rail = state.reading("FRP (kPa)"),
            railTarget = state.reading("FRP_DSD (kPa)"),
            slip = slip,
            slipTarget = slipAsked.takeIf { !open },
            converterOpen = open,
            slipLevel = slipHold.update(now, slip.value?.takeIf {
                // A target from some seconds ago says nothing: on a real ride it still said "hold" while the gears had long changed.
                val together = (state.apart("TC_SLIPACT (1/min)", "SLIP_DSD (1/min)") ?: 9.0) <= .5
                together && slipAsked != null && slipAsked <= limits.slipWatch && (state.reading("VSS (km/h)").value ?: 0.0) > 20
            }?.let {
                if (abs(it) > limits.slipOver) Level.OVER else if (abs(it) > limits.slipWatch) Level.WATCH else Level.NONE
            }),
            misfires = missed,
            misfireLevels = missLevels,
            misfiresBy = if (misses.all { it == null }) emptyList() else misses.map { it?.toInt() },
            warmth = warmth,
            past = past.add(now, load, warmth, missed.value, volts, voltsLevel != Level.NONE, missLevels.any { it != Level.NONE }),
            charge = state.charge ?: state.chargeBefore?.percent,
            old = if (state.charge == null && state.chargeBefore != null) setOf(Part.CHARGE) else emptySet(), // Told on an earlier trip.
            spark = state.reading("SPARKADV (deg)").value,
            gear = Reading(liveGear?.gear?.toDouble(), liveGear?.byInput == true),
            gearAsked = liveGear?.asked,
            gearLevel = gearHold.update(now, liveGear?.differs?.let { if (it) Level.WATCH else Level.NONE }),
            speed = state.reading("VSS (km/h)").value,
            outside = kept(state, "AAT (°C)").value,
            coolantUsual = coolantWarmUp.usual(now, coolant.value),
            transUsual = transWarmUp.usual(now, trans.value),
            moving = movedAt?.let { now - it < 10 } ?: false, // Holds through a stop sign or one missed reading.
        )
    }

    private val lastOnes = HashMap<String, Reading>()

    /**
     * The last value of something that changes slowly, for as long as nothing newer came: the owner's wish of 2026-12-27, the dials must
     * not go blank between two rounds of a slow adapter. A value that is not [fine] goes away as before, and so does everything when
     * the car stops answering. Only for the screen: the recording says when each one was really read.
     */
    private fun kept(state: LiveState, header: String, fine: (Double) -> Boolean = { true }): Reading {
        val now = state.reading(header)
        if (state.latest.isEmpty()) return now
        if (now.value != null) { if (fine(now.value)) lastOnes[header] = now else lastOnes.remove(header) }
        return if (now.value != null) now else lastOnes[header] ?: now
    }

    private fun startOver(trip: String?) {
        tripId = trip
        lastOnes.clear()
        coolantTrend = Trend()
        transTrend = Trend()
        boostTimer = BoostTimer()
        boostMarks = BoostMarks()
        coolantHold = ColourHold(maxGapSeconds = ROW_GAP_S, bridges = true)
        transHold = ColourHold(maxGapSeconds = ROW_GAP_S, bridges = true)
        voltsHold = ColourHold(VOLTS_HOLD_S, ROW_GAP_S, bridges = true, clearsAtOnce = true)
        trimHold = SlowHold(TRIM_WATCH, TRIM_OVER)
        trimSpan = Span(60.0)
        coldEngine = ColdEngine()
        coldHold = ColourHold(maxGapSeconds = ROW_GAP_S, bridges = true)
        slipHold = ColourHold()
        gearHold = ColourHold()
        misfireRate = MisfireRate(cylinders, stays)
        past = Past(ring)
        liveGear = gearbox?.let { LiveGear(it) }
        movedAt = null
        coolantWarmUp = WarmUp(limits.coolantUsual, WarmUp.COOLANT)
        transWarmUp = WarmUp(limits.transUsual, WarmUp.TRANSMISSION)
    }
}
