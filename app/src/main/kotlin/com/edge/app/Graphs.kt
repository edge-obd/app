package com.edge.app

import com.edge.core.LiveState
import com.edge.core.Phase
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** One reading in a graph. */
class Trace(val label: String, val of: (LiveState, DriveView) -> Double?)

/** One graph. Its readings share one unit and one scale, so at most two that belong together. */
class Graph(val title: String, val unit: String, val decimals: Int, /** Never zoomed in closer than this, so that noise looks small. */ val span: Double, vararg val traces: Trace) {
    init { require(traces.size in 1..2) }
}

private val COOLANT = Trace("Coolant") { _, d -> d.coolant.value }
private val TRANSMISSION = Trace("Transmission") { _, d -> d.trans.value }
private val INTAKE = Trace("Intake air") { _, d -> d.intake }
private val TRIM = Graph("Fuel trim", "%", 1, 10.0, Trace("Short-term") { _, d -> d.trimShort }, Trace("Long-term") { _, d -> d.trimLong })
private val THROTTLE = Graph("Throttle and load", "%", 0, 40.0, Trace("Throttle") { s, _ -> s.reading("TP (%)").value ?: s.reading("TP_REL (%)").value }, Trace("Total load") { _, d -> d.load })
/** Engine, transmission, turbo and alternator together: [systemLoad]. */
private val LOAD = Graph("Total load", "%", 0, 20.0, Trace("All systems") { _, d -> d.load })
private val ENGINE = Graph("Engine speed", "rpm", 0, 1000.0, Trace("Engine") { _, d -> d.rpm })
private val SPEED = Graph("Road speed", "km/h", 0, 20.0, Trace("Speed") { _, d -> d.speed })
private val SPARK = Graph("Spark timing", "°", 0, 20.0, Trace("Before top center") { _, d -> d.spark })

private val SLIP = Graph("Converter slip", "rpm", 0, 100.0, Trace("Slip") { _, d -> d.slip.value }, Trace("Requested") { _, d -> d.slipTarget })
private val VOLTS = Graph("Voltage", "V", 1, 2.0, Trace("Battery") { _, d -> d.volts })

/** Nine or ten readings for each car, the most telling ones first. */
object Graphs {
    val EDGE = listOf(
        Graph("Temperatures", "°C", 0, 20.0, COOLANT, TRANSMISSION),
        Graph("Boost", "PSI", 1, 6.0, Trace("Boost") { _, d -> psi(d.boost) }, Trace("Requested") { _, d -> psi(d.boostTarget) }),
        Graph("Fuel rail", K_PSI, 2, .6, Trace("Pressure") { _, d -> kpsi(d.rail.value) }, Trace("Requested") { _, d -> kpsi(d.railTarget.value) }),
        TRIM, LOAD, ENGINE, SPEED,
    )

    /** For the shift that goes wrong: the gap between the first two lines is the converter's slip. */
    val RAV4 = listOf(
        Graph("Engine and transmission input", "rpm", 0, 1000.0, Trace("Engine") { _, d -> d.rpm }, Trace("Input") { s, _ -> s.reading("NT (rpm)").value }),
        Graph("Gear", "", 0, 3.0, Trace("Engaged") { _, d -> d.gear.value }, Trace("Asked for") { _, d -> d.gearAsked?.toDouble() }),
        Graph("Temperatures", "°C", 0, 20.0, COOLANT, TRANSMISSION),
        TRIM, SPEED,
    )
    val SAAB = listOf(
        Graph("Boost", "PSI", 1, 6.0, Trace("Boost") { _, d -> psi(d.boost) }),
        SPARK, ENGINE, Graph("Temperatures", "°C", 0, 20.0, COOLANT, INTAKE), TRIM, THROTTLE, SPEED,
    )
    val OTHER = listOf(
        Graph("Temperatures", "°C", 0, 20.0, COOLANT, INTAKE), TRIM, ENGINE, THROTTLE, SPARK, SPEED,
        VOLTS,
    )

    /** For a finished trip: what the Readings page draws, and what else has a dial or is always worth a look back. */
    fun ofTrip(guide: CarGuide): List<Graph> =
        guide.graphs + listOfNotNull(SLIP.takeIf { guide.shows(Show.CONVERTER_SLIP) }, VOLTS).filter { more -> guide.graphs.none { it.title == more.title } }
}

/** The last minutes of the graphs, kept while the trip is recorded and shown until the next one starts. Written by the engine thread. */
class History(val graphs: List<Graph>, private val keepS: Double = KEEP_S) {
    /** [values] holds the traces of all graphs in their order. Null: not arriving at that moment. */
    class Sample(val at: Double, val values: List<Double?>)

    private val samples = ArrayDeque<Sample>()

    @Synchronized
    fun add(state: LiveState, drive: DriveView, now: Double) {
        if (state.phase != Phase.RECORDING) return
        val last = samples.lastOrNull()
        if (last != null && now - last.at < EVERY_S) return
        samples.addLast(Sample(now, graphs.flatMap { graph -> graph.traces.map { it.of(state, drive) } }))
        while (samples.first().at < now - keepS) samples.removeFirst()
    }

    @Synchronized
    fun all(): List<Sample> = samples.toList()

    companion object {
        const val KEEP_S = 15 * 60.0
        const val EVERY_S = .45
        /** Longer without news: a gap in the line, never a straight line across. */
        const val GAP_S = 3.0
    }
}

/** Bottom, top and the distance of the grid lines, in round numbers. */
class Scale(val low: Double, val high: Double, val step: Double) {
    val lines: List<Double> get() = generateSequence(low) { it + step }.takeWhile { it <= high + step / 1000 }.toList()

    companion object {
        fun of(values: List<Double>, span: Double): Scale {
            val least = values.minOrNull() ?: 0.0
            val most = values.maxOrNull() ?: span
            val missing = maxOf(0.0, span - (most - least)) / 2
            // What is never below zero gets no room below zero.
            val bottom = if (least >= 0) maxOf(0.0, least - missing) else least - missing
            val top = maxOf(most + missing, bottom + span)
            val rough = (top - bottom) / 3
            val ten = 10.0.pow(floor(log10(rough)))
            val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * ten >= rough * .999 } * ten
            return Scale(floor(bottom / step + 1e-9) * step, ceil(top / step - 1e-9) * step, step)
        }
    }
}

/** The sample nearest to a moment, or null when there is none close by. */
fun nearest(samples: List<History.Sample>, at: Double): History.Sample? = samples.minByOrNull { abs(it.at - at) }?.takeIf { abs(it.at - at) <= History.GAP_S }

/** How many pieces a line is cut into at most. */
internal const val THIN = 250

/** Fewer points for the same picture: of each piece the ends, the highest, the lowest and the first missing one of each of the [traces]. */
internal fun thin(samples: List<History.Sample>, traces: IntRange): List<History.Sample> {
    if (samples.size <= THIN * 3) return samples
    return samples.chunked((samples.size + THIN - 1) / THIN).flatMap { piece ->
        val keep = sortedSetOf(0, piece.lastIndex)
        for (trace in traces) {
            val there = piece.indices.filter { piece[it].values[trace] != null }
            there.minByOrNull { piece[it].values[trace]!! }?.let(keep::add)
            there.maxByOrNull { piece[it].values[trace]!! }?.let(keep::add)
            piece.indexOfFirst { it.values[trace] == null }.takeIf { it >= 0 }?.let(keep::add)
        }
        keep.map { piece[it] }
    }
}
