package com.edge.app

import com.edge.core.BatteryWatch
import com.edge.core.CarProfile
import com.edge.core.Cars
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
    val guide = Guides.of(car)
    val transmission = Show.TRANSMISSION in guide.dials
    val edge = car === Cars.EDGE
    return (0 until TRIPS).map { n ->
        val wave = ((n * 7) % 5 - 2) / 2.0 // -1 to 1, so that no two trips are alike.
        val late = ((n - 9) / 4.0).coerceIn(0.0, 1.0)
        val values = buildMap {
            put(Metric.IDLE_TRIM, 2.0 + .8 * wave + 6.5 * late)
            put(Metric.CRUISE_TRIM, 1.5 + .7 * wave)
            if (n % 2 == 0) put(Metric.WARM_UP, 6.5 + .8 * wave)
            put(Metric.COOLANT_TOP, 95 + 1.5 * wave)
            put(Metric.VOLTS, 14.2 + .05 * wave - .45 * late)
            if (edge) put(Metric.KEY_VOLTS, 12.5 + .05 * wave)
            if (guide.turbo) put(Metric.BOOST_RISE, 1.6 + .15 * wave)
            if (transmission) put(Metric.TRANS_TOP, 84 + 2 * wave + 10 * late)
            if (edge) put(Metric.RAIL_SHORT, 1.7 + .4 * wave)
            if (car === Cars.RAV4) put(Metric.TURNS, 28 + .2 * wave)
            if (edge) put(Metric.MISFIRE_RATE, if (n < 8) 3.6 + .4 * wave else .3 + .1 * wave)
        }
        val codes = when (n) {
            4 -> TroubleCodes(true, 1, listOf("P0171"), emptyList(), null, 5000)
            8 -> TroubleCodes(false, 0, emptyList(), emptyList(), null, 40)
            12 -> TroubleCodes(false, 0, emptyList(), listOf("P0456"), null, 380)
            TRIPS - 1 -> TroubleCodes(true, 1, listOf("P0456"), listOf("P0171"), null, 700)
            else -> null
        }
        val battery = if (edge && n % 4 == 1) BatteryWatch(630 + 4 * n, 86 - n / 2) else null
        TripSummary("Demo_USB_%02d".format(n), now - (TRIPS - 1 - n) * 4 * DAY, 22 + 6 * wave, null, values, codes, battery)
    }
}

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
