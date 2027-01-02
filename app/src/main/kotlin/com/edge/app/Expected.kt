package com.edge.app

import kotlin.math.exp

/*
 * Where a reading usually is at this moment. It only decides where the bar on a dial is brightest: it is not a limit, nothing is
 * judged by it and it is never shown as a number. Null where nothing is known, and then the bar is lit evenly.
 */

/**
 * From cold to warm, CALCULATED from where this drive began. The pace is MEASURED on the Edge on 2026-12-23: coolant from 48 to
 * 70 °C in two minutes, transmission from 63 to 79 °C in twenty. For the other cars it is an assumption.
 */
internal class WarmUp(private val warm: ClosedFloatingPointRange<Double>, private val pace: Double) {
    private var from: Double? = null
    private var since = 0.0

    fun usual(now: Double, value: Double?): ClosedFloatingPointRange<Double>? {
        if (from == null && value != null) {
            from = value
            since = now
        }
        val begin = from ?: return null
        val left = exp(-(now - since) / pace)
        fun reached(end: Double) = if (begin >= end) end else end - (end - begin) * left
        return reached(warm.start)..reached(warm.endInclusive)
    }

    companion object {
        const val COOLANT = 170.0
        const val TRANSMISSION = 840.0
    }
}

/**
 * The engine is still warming up after a cool start. It then runs in a way of its own: MEASURED on the Edge, cold and idling: 1240 instead of 750
 * turns, the spark 16 degrees late to heat the catalyst, the purge valve shut, and a fuel trim of -9 to -11 % where a warm engine has -3 %.
 * Over once the coolant was at [WARM], for the whole trip. Also over after [LONGEST]: an engine that never gets warm is no longer a warm-up.
 * The longest one seen took 12 minutes, idling at 0 degrees C.
 */
internal class ColdEngine {
    private var since: Double? = null
    private var over = false

    /** True while it lasts. Without a coolant temperature nobody knows, so the usual limits count. */
    fun add(now: Double, coolant: Double?): Boolean {
        if (coolant != null) {
            if (coolant >= WARM) over = true else if (since == null) since = now
        }
        val began = since ?: return false
        if (now - began > LONGEST) over = true
        return !over
    }

    companion object {
        const val WARM = 70.0
        const val LONGEST = 1200.0
    }
}

/** In the unit of the dial. A target from the car comes first, then what the car is doing, then what is usual for most cars. */
internal fun expected(what: Show, d: DriveView): ClosedFloatingPointRange<Double>? {
    fun only(value: Double?) = value?.let { it..it }
    return when (what) {
        Show.COOLANT -> d.coolantUsual
        Show.TRANSMISSION -> d.transUsual
        Show.TEMPERATURES -> if (d.transLeads) d.transUsual else d.coolantUsual
        Show.BOOST, Show.SLIP_AND_BOOST -> only(psi(d.boostTarget))
        Show.FUEL_RAIL -> only(kpsi(d.railTarget.value))
        // Between the two bars of the long-term trim. The limits stay where they are, or a slowly growing fault would turn green.
        Show.FUEL_TRIM, Show.FUEL -> d.trimLongRange ?: -3.0..3.0
        Show.BATTERY -> if (d.engineRunning) 13.5..14.7 else 12.4..12.9
        Show.ENGINE_SPEED -> if (!d.engineRunning) null else if ((d.speed ?: return null) < 3) 650.0..900.0 else 1200.0..2800.0
        Show.GEAR -> only(d.gearAsked?.toDouble())
        // MEASURED on the Edge: 17 while it stands. Driving with an open converter, half of the readings are from 22 to 193.
        Show.CONVERTER_SLIP -> if (d.slipTarget != null) only(d.slipTarget) else if (d.converterOpen && (d.speed ?: 0.0) > 3) 20.0..200.0 else 0.0..50.0
        Show.SPARK -> if (!d.engineRunning) null else if ((d.speed ?: return null) < 3) 5.0..20.0 else 15.0..40.0
        // MEASURED on the Edge: 10 to 45 degrees above the air outside.
        Show.INTAKE_AIR -> d.outside?.let { it + 10..it + 45 }
    }
}
