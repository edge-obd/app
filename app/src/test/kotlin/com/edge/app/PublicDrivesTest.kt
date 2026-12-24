package com.edge.app

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * How often the fuel trim rules warn on cars nobody complained about. Runs only when EDGE_DRIVES names a folder with one
 * folder of trip files per car, made from the public Vehicle Energy Dataset. Coolant and manifold pressure in them are
 * ASSUMED. Its cars have no list of faults, so this is a rate of warnings, not of false ones.
 */
class PublicDrivesTest {
    private class Car(val name: String, val trips: List<TripSummary>, val levels: List<Level>)

    private val metrics = listOf(Metric.IDLE_TRIM, Metric.CRUISE_TRIM)

    @Test fun `warnings on public drives`() {
        val folder = System.getenv("EDGE_DRIVES")?.let(::File)
        assumeTrue(folder?.isDirectory == true)
        val pool = Executors.newFixedThreadPool(4)
        val jobs: List<Future<Car>> = folder!!.listFiles()!!.filter { it.isDirectory }.sorted().map { one ->
            pool.submit<Car> {
                val levels = ArrayList<Level>()
                val trips = one.listFiles()!!.sortedBy { it.name.substringAfter("_USB_") }.map { csv ->
                    val report = reportOf(csv)
                    report.findings.first { it.title == "Fuel trim" }.takeUnless { "Not enough" in it.text }?.let { levels += it.level }
                    TripSummary(csv.nameWithoutExtension, null, report.km, null, report.values.filterKeys { it in metrics }, null)
                }
                Car(one.name, trips, levels)
            }
        }
        val cars = jobs.map { it.get() }.filter { it.levels.isNotEmpty() }
        pool.shutdown()
        val levels = cars.flatMap { it.levels }
        println("PUBLIC drives: ${cars.size} cars, ${levels.size} trips judged. Watch ${share(levels.count { it == Level.WATCH }, levels.size)}, over ${share(levels.count { it == Level.OVER }, levels.size)}")
        println("PUBLIC cars where at least half of the trips warn: ${cars.count { c -> c.levels.count { it != Level.NONE } * 2 >= c.levels.size }}, where none does: ${cars.count { c -> c.levels.all { it == Level.NONE } }}")
        for (metric in metrics) {
            val lines = cars.map { c -> c.trips.mapNotNull { it.values[metric] } }.filter { it.size >= TRIPS_FOR_TREND }
            // The trend as the owner would see it after every trip.
            fun warned(values: List<Double>) = (TRIPS_FOR_TREND..values.size).map { n -> trend(metric, values.take(n)) }
            val all = lines.map(::warned)
            val starts = all.sumOf { w -> w.indices.count { w[it] && (it == 0 || !w[it - 1]) } }
            println("PUBLIC $metric: ${lines.size} cars, ${lines.sumOf { it.size }} trips. Warning shown after ${share(all.sumOf { w -> w.count { it } }, all.sumOf { it.size })} of the trips, $starts warnings began, ${all.count { w -> w.any { it } }} cars ever warned")
            // SIMULATED fault: the second half of the trips moved up by this much.
            for (shift in listOf(4.0, 6.0, 8.0, 10.0)) {
                var found = 0; var tried = 0
                for (values in lines) {
                    if (values.size < 25) continue
                    val from = values.size / 2
                    if (trend(metric, values.take(from))) continue
                    tried++
                    if ((from + 1..minOf(values.size, from + 5)).any { n -> trend(metric, values.take(n).mapIndexed { i, v -> if (i >= from) v + shift else v }) }) found++
                }
                println("SIMULATED shift of $shift % in $metric: found within 5 trips on $found of $tried cars")
            }
        }
    }

    private fun trend(metric: Metric, values: List<Double>) =
        trendsOf(values.mapIndexed { i, v -> TripSummary("RAV4_USB_%06d".format(java.util.Locale.ROOT, i), null, 0.0, null, mapOf(metric to v), null) }).single().level != Level.NONE

    private fun share(part: Int, of: Int) = "%.1f %%".format(java.util.Locale.ROOT, 100.0 * part / maxOf(1, of))
}
