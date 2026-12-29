package com.edge.app

import com.edge.core.BatteryWatch
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.PlugReading
import com.edge.core.TroubleCodes
import java.io.File

/*
 * SIMULATED, for the demo only: a made-up past of a car, so that the Health page has something to show. It never touches a
 * real trip or the owner's own service list.
 */

private const val DAY = 24L * 3600 * 1000
private const val TRIPS = 18
private const val MILES = 120_000.0

/** Eighteen trips in ten weeks. Some things stay as they are, some get worse, one gets better, and codes come and go. */
internal fun demoTrips(car: CarProfile, now: Long): List<TripSummary> {
    if (car.ecoBoost) return demoEcoBoost(car, now)
    val guide = Guides.of(car)
    val transmission = guide.shows(Show.TRANSMISSION)
    return (0 until TRIPS).map { n ->
        val wave = waveOf(n)
        val late = ((n - 9) / 4.0).coerceIn(0.0, 1.0)
        val values = buildMap {
            put(Metric.IDLE_TRIM, 2.0 + .8 * wave + 6.5 * late)
            put(Metric.CRUISE_TRIM, 1.5 + .7 * wave)
            if (n % 2 == 0) put(Metric.WARM_UP, 6.5 + .8 * wave)
            put(Metric.COOLANT_TOP, 95 + 1.5 * wave)
            put(Metric.VOLTS, 14.2 + .05 * wave - .8 * late)
            if (guide.turbo) put(Metric.BOOST_RISE, 1.6 + .15 * wave)
            if (transmission) put(Metric.TRANS_TOP, 84 + 2 * wave + 10 * late)
            if (car === Cars.RAV4) put(Metric.TURNS, 28 + .2 * wave)
        }
        val codes = when (n) {
            4 -> TroubleCodes(true, 1, listOf("P0171"), emptyList(), null, 5000)
            8 -> TroubleCodes(false, 0, emptyList(), emptyList(), null, 40)
            12 -> TroubleCodes(false, 0, emptyList(), listOf("P0456"), null, 380)
            TRIPS - 1 -> TroubleCodes(true, 1, listOf("P0456"), listOf("P0171"), null, 700)
            else -> null
        }
        demoTrip(n, now, values, codes)
    }
}

/** -1 to 1, so that no two trips are alike. */
private fun waveOf(n: Int) = ((n * 7) % 5 - 2) / 2.0

private fun demoTrip(n: Int, now: Long, values: Map<Metric, Double>, codes: TroubleCodes?, battery: BatteryWatch? = null, notes: TurboNotes? = null) =
    TripSummary("Demo_USB_%02d".format(n), now - (TRIPS - 1 - n) * 4 * DAY, 22 + 6 * waveOf(n), null, values, codes, battery, notes)

private val FILL_UPS = listOf(5, 10, 14)

/**
 * The same ten weeks of a small turbo engine. Misfires gather on cylinder 2 after cold starts, the fuel rail drifts under its target and
 * the battery gets weaker. One tank of gas, trips 10 to 13, moves trim and octane adjustment, and the next one puts them back. Boost and
 * heat stay quiet, and it warms up quicker since a new thermostat. Only what this car would tell is there.
 */
private fun demoEcoBoost(car: CarProfile, now: Long): List<TripSummary> {
    fun tells(header: String) = header in car.columnsByHeader
    return (0 until TRIPS).map { n ->
        val wave = waveOf(n)
        val cold = n % 2 == 0
        val hot = n % 3 == 0
        val badGas = n in 10..13
        val drift = ((n - 7) / 8.0).coerceIn(0.0, 1.0)
        val values = buildMap {
            put(Metric.IDLE_TRIM, 2.0 + .8 * wave + if (badGas) 6.5 else 0.0)
            put(Metric.CRUISE_TRIM, 1.5 + .7 * wave + if (badGas) 6.5 else 0.0)
            if (cold) put(Metric.WARM_UP, (if (n < 8) 10.5 else 6.5) + .5 * wave)
            put(Metric.COOLANT_TOP, 95 + 1.5 * wave)
            put(Metric.VOLTS, 14.2 + .05 * wave)
            put(Metric.KEY_VOLTS, 12.6 + .03 * wave - .5 * drift)
            if (tells("TCBP_DSD (kPa)")) put(Metric.BOOST_RISE, 1.6 + .15 * wave)
            if (tells("TFT (°C)")) put(Metric.TRANS_TOP, 88 + 2 * wave + if (hot) 6 else 0)
            if (tells("FRP_DSD (kPa)")) put(Metric.RAIL_SHORT, 1.6 + .3 * wave + 4.6 * drift)
            if (tells("TC_SLIPACT (1/min)")) put(Metric.TURNS, 24.7 + .1 * wave + if (hot) .5 else 0.0)
            if (tells("MISSES (count)")) put(Metric.MISFIRE_RATE, .3 + .1 * wave)
        }
        val codes = when (n) {
            4 -> TroubleCodes(true, 1, listOf("P0456"), emptyList(), null, 5000)
            8 -> TroubleCodes(false, 0, emptyList(), emptyList(), null, 40)
            12 -> TroubleCodes(false, 0, emptyList(), listOf("P0171"), null, 380)
            TRIPS - 1 -> TroubleCodes(true, 1, listOf("P0456"), emptyList(), null, 700)
            else -> null
        }
        val early = List(car.cylinders) { i -> if (!cold) 0 else if (i == 1 && n >= 8) 3 + n / 2 % 3 else if (i == 2 && n % 6 == 0) 1 else 0 }
        val filled = FILL_UPS.lastOrNull { it <= n }
        val level = if (filled == null) 80.0 - 13 * n else 96.0 - 13 * (n - filled)
        val notes = TurboNotes(
            coldStart = cold,
            misfires = if (tells("MISSES_CYL1 (count)")) early.mapIndexed { i, count -> if (i == 0 && n % 5 == 3) count + 1 else count } else null,
            misfiresCold = if (cold && tells("MISSES_CYL1 (count)")) early else null,
            fuelFrom = level, fuelTo = level - 10,
            octane = if (tells("OCTADJ (ratio)")) (if (badGas) -.12 else -.45) + .02 * wave else null,
            knocks = if (tells("KNOCK_CYL1 (count)")) (if (badGas) 14 else 2) + n % 3 else null,
            chargeOver = if (tells("CHARGETEMP (°C)")) 12 + 2 * wave else null,
            oilTop = if (tells("EOT (°C)")) 104 + 2 * wave else null,
            told = ASKED.filterTo(HashSet(), ::tells),
        )
        val battery = if (n % 2 == 1 && (car === Cars.EDGE || car === Cars.EDGE20)) BatteryWatch(630 + 4 * n, 88 - (11 * drift).toInt()) else null
        // The newest stop tells its drain: it needs the charge before it too.
        val told = if (battery == null && n == TRIPS - 2 && (car === Cars.EDGE || car === Cars.EDGE20)) BatteryWatch(630 + 4 * n, 81, 82) else battery
        demoTrip(n, now, values, codes, told, notes)
    }
}

/** Fourteen hours of a parked car, made up as all the rest: the voltage settles, and then falls slowly. */
internal fun demoPlug(now: Long): List<PlugReading> = List(15) { hour -> PlugReading(now - (15 - hour) * 3_600_000L, listOf(12.9, 12.8, 12.7).getOrElse(hour) { if (hour < 9) 12.6 else 12.5 }) }

/** A made-up service list in [file], which is thrown away and written anew each time. */
internal fun demoService(file: File, now: Long): ServiceLog {
    file.delete()
    return ServiceLog(file).apply {
        save(
            listOf(
                Service("Engine oil", MILES - 4700, now - 170 * DAY, 5000.0, 6),
                Service("Transmission fluid", MILES - 31_000, now - 900 * DAY, 30_000.0, null),
                Service("Spark plugs", MILES - 1200, now - 40 * DAY, 60_000.0, null),
                Service("Coolant", null, null, 100_000.0, null),
            ),
            Odometer(MILES, now),
        )
    }
}
