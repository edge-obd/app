package com.edge.app

import com.edge.core.LiveState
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
    /** kPa above outside air, calculated with the barometer. In the manifold, or at the turbo when [boostAtTurbo]. */
    val boost: Double? = null,
    /** Actual and target are both measured before the throttle, by Ford-only codes. */
    val boostAtTurbo: Boolean = false,
    /** Null when the car does not report a target. Never estimated. */
    val boostTarget: Double? = null,
    val boostSeconds: Double? = null,
    val trimShort: Double? = null,
    val trimLong: Double? = null,
    /** Short and long together, for engines with two banks of cylinders. */
    val trimBank2: Double? = null,
    val trimLevel: Level = Level.NONE,
    val volts: Double? = null,
    val voltsLevel: Level = Level.NONE,
    /** The voltage limits only count with the engine running. */
    val engineRunning: Boolean = false,
    val rpm: Double? = null,
    val load: Double? = null,
    val intake: Double? = null,
    val rail: Reading = Reading(),
    val railTarget: Reading = Reading(),
    val slip: Reading = Reading(),
    /** What the car asks for while the converter is to hold. Null while it is open, and in cars that do not say it. */
    val slipTarget: Double? = null,
    val converterOpen: Boolean = false,
    /** Only while the converter is to hold: slip is normal at any other time. */
    val slipLevel: Level = Level.NONE,
    /** Counted by the car since this drive began. */
    val misfires: Reading = Reading(),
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
) {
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

/** Turns engine states into what the Drive screen shows. Used from one thread. [add] takes seconds on a steady clock. */
class DriveModel(guide: CarGuide = Guides.EDGE) {
    private val limits = guide.limits
    private var tripId: String? = null
    private var coolantTrend = Trend()
    private var transTrend = Trend()
    private var boostTimer = BoostTimer()
    private var coolantHold = ColourHold()
    private var transHold = ColourHold()
    private var voltsHold = ColourHold()
    private var trimHold = ColourHold()
    private var slipHold = ColourHold()
    private var movedAt: Double? = null
    private var coolantWarmUp = WarmUp(limits.coolantUsual, WarmUp.COOLANT)
    private var transWarmUp = WarmUp(limits.transUsual, WarmUp.TRANSMISSION)
    private val gearbox = guide.gearbox
    private var liveGear = gearbox?.let { LiveGear(it) }
    private var gearHold = ColourHold()

    fun add(state: LiveState, now: Double): DriveView {
        if (state.phase != Phase.RECORDING) {
            startOver(null)
            // While waiting, this is the battery voltage the adapter measures at the plug every 2 s. In other phases it is old.
            return DriveView(volts = if (state.phase == Phase.WAITING) state.volts else null)
        }
        if (state.tripId != tripId) startOver(state.tripId)

        val coolant = state.reading("ECT (°C)")
        val trans = state.reading("TFT (°C)")
        val volts = state.reading("VPWR (V)").value ?: state.reading("VBAT (V)").value
        coolantTrend.add(now, coolant.value)
        transTrend.add(now, trans.value)

        val outside = state.reading("BARO (kPa)").value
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

        val trimShort = state.reading("STFT1 (%)").value
        val trimLong = state.reading("LTFT1 (%)").value
        val shortBank2 = state.reading("STFT2 (%)").value
        val longBank2 = state.reading("LTFT2 (%)").value
        val bank2 = if (shortBank2 != null && longBank2 != null) shortBank2 + longBank2 else null
        val trim = if (trimShort != null && trimLong != null) maxOf(abs(trimShort + trimLong), abs(bank2 ?: 0.0)) else null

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

        return DriveView(
            coolant = coolant,
            coolantPerMinute = if (coolant.value == null) null else coolantTrend.perMinute(now),
            coolantLevel = coolantHold.update(now, coolant.value?.let {
                if (it >= limits.coolantOver) Level.OVER else if (it >= limits.coolantWatch) Level.WATCH else Level.NONE
            }),
            trans = trans,
            transPerMinute = if (trans.value == null) null else transTrend.perMinute(now),
            transLevel = transHold.update(now, trans.value?.let {
                if (it >= limits.transOver) Level.OVER else if (it >= limits.transWatch) Level.WATCH else Level.NONE
            }),
            boost = boost,
            boostAtTurbo = atTurbo,
            boostTarget = target,
            boostSeconds = if (target == null) null else boostTimer.lastSeconds,
            trimShort = trimShort,
            trimLong = trimLong,
            trimBank2 = bank2,
            trimLevel = trimHold.update(now, trim?.let {
                if (it >= limits.trimOver) Level.OVER else if (it >= limits.trimWatch) Level.WATCH else Level.NONE
            }),
            volts = volts,
            // With the engine off, a battery sits under this limit without anything being wrong.
            voltsLevel = voltsHold.update(now, volts?.let {
                if (!running || it >= limits.voltsLow) Level.NONE else if (it < limits.voltsBad) Level.OVER else Level.WATCH
            }),
            engineRunning = running,
            rpm = rpm,
            load = state.reading("LOAD (%)").value,
            intake = state.reading("IAT (°C)").value,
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
            misfires = state.reading("MISSES (count)"),
            spark = state.reading("SPARKADV (deg)").value,
            gear = Reading(liveGear?.gear?.toDouble(), liveGear?.byInput == true),
            gearAsked = liveGear?.asked,
            gearLevel = gearHold.update(now, liveGear?.differs?.let { if (it) Level.WATCH else Level.NONE }),
            speed = state.reading("VSS (km/h)").value,
            outside = state.reading("AAT (°C)").value,
            coolantUsual = coolantWarmUp.usual(now, coolant.value),
            transUsual = transWarmUp.usual(now, trans.value),
            moving = movedAt?.let { now - it < 10 } ?: false, // Holds through a stop sign or one missed reading.
        )
    }

    private fun startOver(trip: String?) {
        tripId = trip
        coolantTrend = Trend()
        transTrend = Trend()
        boostTimer = BoostTimer()
        coolantHold = ColourHold()
        transHold = ColourHold()
        voltsHold = ColourHold()
        trimHold = ColourHold()
        slipHold = ColourHold()
        gearHold = ColourHold()
        liveGear = gearbox?.let { LiveGear(it) }
        movedAt = null
        coolantWarmUp = WarmUp(limits.coolantUsual, WarmUp.COOLANT)
        transWarmUp = WarmUp(limits.transUsual, WarmUp.TRANSMISSION)
    }
}
