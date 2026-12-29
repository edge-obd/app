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
