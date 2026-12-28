package com.edge.app

import com.edge.core.CarProfile
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.File
import java.io.IOException

/** More are not kept. Of a longer trip every second one is dropped, again and again. */
private const val MOST_SAMPLES = 8000

/**
 * Runs a finished trip through the same [DriveModel] as a live one, so its graphs show what the Readings page showed on the road.
 * What did not arrive stays missing. Slow: not for the main thread.
 */
fun samplesOf(csv: File, car: CarProfile, graphs: List<Graph>, most: Int = MOST_SAMPLES): List<History.Sample> = csv.bufferedReader().use { reader ->
    val header = reader.readLine()?.split(",") ?: throw IOException("The trip is empty.")
    if (header.first() != "Time (s)") throw IOException("This is not a trip file.")
    val columns = header.indices.drop(1).mapNotNull { i -> car.columnsByHeader[header[i]]?.let { i to it } }
    val masked = header.last() == "FRESHMASK (bits)"
    val sensors = columns.map { it.second }
    val model = DriveModel(Guides.of(car))
    val readAt = HashMap<String, Double>()
    var samples = ArrayList<History.Sample>()
    var every = History.EVERY_S
    while (true) {
        val cells = (reader.readLine() ?: break).split(",")
        if (cells.size != header.size) continue // Cut off in the middle.
        val time = cells[0].toDoubleOrNull() ?: continue
        val fresh = if (masked) cells.last().toBigIntegerOrNull() else null
        val latest = LinkedHashMap<String, Double>()
        for ((i, sensor) in columns) {
            latest[sensor.id] = cells[i].toDoubleOrNull() ?: continue
            if (!masked || fresh?.testBit(i - 1) == true) readAt[sensor.id] = time
        }
        val state = LiveState(Phase.RECORDING, sensors = sensors, latest = latest, readAt = latest.keys.associateWith { readAt[it] ?: time }, seconds = time, tripId = csv.name)
        model.add(state, time)
        val drive = model.read // Only what was read: a gap stays a gap.
        if (samples.isNotEmpty() && time - samples.last().at < every) continue
        samples += History.Sample(time, graphs.flatMap { graph -> graph.traces.map { it.of(state, drive) } })
        if (samples.size > most) {
            samples = samples.filterIndexedTo(ArrayList()) { i, _ -> i % 2 == 0 }
            every *= 2
        }
    }
    samples
}

/** Where the window begins so that [at] is in it. It stays where it is as long as it can. */
internal fun windowFor(at: Double, start: Double, length: Double, end: Double): Double =
    (if (at in start..start + length) start else at - length / 4).coerceIn(0.0, maxOf(0.0, end - length))
