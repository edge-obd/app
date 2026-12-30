package com.edge.app

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Told apart by color-blind eyes too, checked against the tile behind them. The first reading is always the first color. */
private val LINES = listOf(Color(0xFF3987E5), Color(0xFFD95926))
private val GRID = Color(0xFF2B323A)

/** The most telling readings as graphs over one common time, and below them every reading the car offers. */
@Composable
fun ReadingsScreen(live: Runner.Live, said: Feedback? = null) {
    val sensors = live.state.sensors
    val samples = live.history?.all().orEmpty()
    if (sensors.isEmpty() && samples.isEmpty()) {
        if (said == null) Text("Readings appear here when the car answers.", Modifier.padding(16.dp), color = Ink.dim, fontSize = 18.sp)
        else Page {
            AnalysisNow(said, live)
            Text("Readings appear here when the car answers.", color = Ink.dim, fontSize = 18.sp)
        }
        return
    }
    var minutes by rememberSaveable { mutableStateOf(5) }
    var picked by remember(live.history) { mutableStateOf<Double?>(null) }
    val newest = samples.lastOrNull()?.at ?: 0.0
    // A short trip fills the width sooner: the window grows to the chosen length.
    val length = (newest - (samples.firstOrNull()?.at ?: newest)).coerceIn(30.0, minutes * 60.0)
    val shown = samples.filter { it.at >= newest - length }
    val at = picked?.takeIf { it >= newest - length }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (said != null) item(key = "analysis") { Box(Modifier.padding(top = 10.dp)) { AnalysisNow(said, live) } }
        if (shown.isNotEmpty()) {
            item(key = "window") {
                Column(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // Three equal parts over the whole width, as the owner asked.
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (choice in listOf(1, 5, 15)) Chip("$choice min", minutes == choice, Modifier.weight(1f)) { minutes = choice; picked = null }
                    }
                    // Always as high, so that the graph does not jump away under the finger.
                    Box(Modifier.padding(top = 6.dp).height(36.dp), Alignment.Center) {
                        if (at != null) Chip("${ago(newest - at)} ago  ✕", true, Modifier) { picked = null }
                        else Text(if (live.running) "Tap to look back" else "Last trip", color = Ink.dim, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
            var first = 0
            for (graph in live.history!!.graphs) {
                val from = first
                first += graph.traces.size
                if (shown.any { sample -> graph.traces.indices.any { sample.values[from + it] != null } })
                    item(key = graph.title) { GraphTile(graph, from, shown, newest, length, at, "${ago(length)} ago", if (live.running) "now" else "end") { picked = it } }
            }
        }
        if (sensors.isNotEmpty()) item(key = "all") { Text("All readings", Modifier.padding(top = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        items(sensors, key = { it.id }) { sensor ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(sensor.name, fontSize = 18.sp)
                    Text(if (!sensor.ford) Units.header(sensor.header) else if (sensor.checked) "Ford®-only, same as FORScan" else if (sensor.id.startsWith("01")) "Toyota-only, not verified" else "Ford®-only, not verified", color = Ink.dim, fontSize = 13.sp)
                }
                Text(valueText(sensor.header, live.state.latest[sensor.id]) { show(it, 2) }, fontSize = 20.sp)
            }
            HorizontalDivider(Modifier.padding(top = 8.dp), color = Ink.tile)
        }
    }
}

private fun ago(seconds: Double) = if (seconds < 90) "${show(seconds)} s" else "${show(seconds / 60, 1).removeSuffix(".0")} min"

@Composable
internal fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier.padding(end = 8.dp), onClick: () -> Unit) {
    Text(
        text,
        modifier.clip(RoundedCornerShape(50)).background(if (on) Ink.grey else Ink.tile)
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
        color = if (on) Ink.back else Ink.grey, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 1,
    )
}

/** In the unit the owner chose. */
private fun Graph.shown(sample: History.Sample, place: Int) = Units.value(unit, sample.values[place])

/** The values of [at], or the newest ones, then the lines. [left] and [right] say which times the ends are. */
@Composable
internal fun GraphTile(
    graph: Graph, first: Int, samples: List<History.Sample>, newest: Double, length: Double, at: Double?, left: String, right: String,
    onPick: (Double) -> Unit,
) {
    val now = if (at == null) samples.lastOrNull() else nearest(samples, at)
    Column(Modifier.fillMaxWidth().background(Ink.tile, RoundedCornerShape(14.dp)).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp)) {
        Text(graph.title + if (graph.unit.isEmpty()) "" else ", ${Units.name(graph.unit)}", color = Ink.dim, fontSize = 14.sp)
        Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp)) {
            graph.traces.forEachIndexed { i, trace ->
                val seen = samples.mapNotNull { graph.shown(it, first + i) }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 14.dp, height = 4.dp).background(LINES[i], RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(6.dp))
                        Text(trace.label, color = Ink.grey, fontSize = 13.sp, maxLines = 1)
                    }
                    Text(show(now?.let { graph.shown(it, first + i) }, graph.decimals), fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (seen.isEmpty()) "not arriving" else "${show(seen.min(), graph.decimals)} to ${show(seen.max(), graph.decimals)}", color = Ink.dim, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
        Lines(graph, first, samples, newest, length, at, left, right, onPick)
    }
}

@Composable
private fun Lines(
    graph: Graph, first: Int, samples: List<History.Sample>, newest: Double, length: Double, at: Double?, from: String, to: String, onPick: (Double) -> Unit,
) {
    // Of a long time only as many points as can be seen, the highest and lowest always among them.
    val drawn = remember(samples, first) { thin(samples, first until first + graph.traces.size) }
    val gap = if (drawn.size == samples.size) History.GAP_S else maxOf(History.GAP_S, 1.5 * length / THIN)
    val measurer = rememberTextMeasurer()
    val small = TextStyle(color = Ink.dim, fontSize = 11.sp)
    val scale = Scale.of(samples.flatMap { s -> graph.traces.indices.mapNotNull { graph.shown(s, first + it) } }, Units.size(graph.unit, graph.span))
    val texts = scale.lines.map { it to measurer.measure(show(it, if (scale.step < 1) 1 else 0), small) }
    val left = texts.maxOf { it.second.size.width }
    // The gestures below outlive this drawing, so they look up the newest numbers.
    val pick by rememberUpdatedState { x: Float, width: Int, gap: Float ->
        val share = ((x - left - gap) / (width - left - gap)).coerceIn(0f, 1f)
        onPick(newest - length * (1 - share))
    }
    Canvas(
        Modifier.fillMaxWidth().height(132.dp).semantics { contentDescription = "Graph of ${graph.title}, $from to $to" }
            .pointerInput(Unit) { detectTapGestures { pick(it.x, size.width, 8.dp.toPx()) } }
            // Held first, then moved: a quick stroke slides to the next page.
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(onDragStart = { pick(it.x, size.width, 8.dp.toPx()) }) { change, _ -> change.consume(); pick(change.position.x, size.width, 8.dp.toPx()) }
            },
    ) {
        val start = left + 8.dp.toPx()
        val floor = size.height - 20.dp.toPx()
        val roof = 7.dp.toPx()
        fun x(time: Double) = (start + (size.width - start) * (1 - (newest - time) / length)).toFloat()
        fun y(value: Double) = (floor - (floor - roof) * (value - scale.low) / (scale.high - scale.low)).toFloat()
        for ((value, text) in texts) {
            drawLine(GRID, Offset(start, y(value)), Offset(size.width, y(value)), 1.dp.toPx())
            drawText(text, topLeft = Offset(left - text.size.width.toFloat(), y(value) - text.size.height / 2f))
        }
        val oldest = measurer.measure(from, small)
        val end = measurer.measure(to, small)
        drawText(oldest, topLeft = Offset(start, size.height - oldest.size.height))
        drawText(end, topLeft = Offset(size.width - end.size.width, size.height - end.size.height))

        for (i in graph.traces.indices.reversed()) { // The first one on top.
            val path = Path()
            var before: History.Sample? = null
            var last: Offset? = null
            for (sample in drawn) {
                val value = graph.shown(sample, first + i)
                if (value == null) { before = null; continue }
                val spot = Offset(x(sample.at), y(value))
                val joined = before != null && sample.at - before.at <= gap
                if (joined) path.lineTo(spot.x, spot.y) else path.moveTo(spot.x, spot.y)
                before = sample
                last = spot
            }
            drawPath(path, LINES[i], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (before != null && last != null && at == null) { drawCircle(Ink.tile, 6.dp.toPx(), last); drawCircle(LINES[i], 4.dp.toPx(), last) }
        }
        if (at != null) {
            drawLine(Ink.grey, Offset(x(at), roof), Offset(x(at), floor), 1.dp.toPx())
            nearest(samples, at)?.let { sample ->
                for (i in graph.traces.indices.reversed()) graph.shown(sample, first + i)?.let {
                    val spot = Offset(x(sample.at), y(it))
                    drawCircle(Ink.tile, 6.dp.toPx(), spot); drawCircle(LINES[i], 4.dp.toPx(), spot)
                }
            }
        }
    }
}
