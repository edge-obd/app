package com.edge.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

private const val NAME = "EDGE-OBD analysis"

private fun colourOf(say: Say) = when (say) {
    Say.LOOK -> Ink.watch
    Say.OK -> Ink.good
    else -> Ink.cold
}

@Composable
private fun Learned(all: Feedback) = if (all.say == Say.LEARNING) Pill("Learning ${all.judged}/${all.needed}", Ink.cold) else Pill("${all.judged} trips", Ink.good)

private fun percent(value: Double) = "${show(value, signed = true)}%"

/** What to show for this car, or null: another car, switched off, or no answer yet. */
@Composable
internal fun analysisFor(live: Runner.Live): Feedback? {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val demo = remember { demoFeedback() }
    return if (!Analysis.covers(live.car)) null else if (live.demo) demo else Analysis.now?.takeIf { Analysis.isOn(settings) }
}

/** Readings: fuel trim now, against what the model expects at this kind of driving. */
@Composable
internal fun AnalysisNow(all: Feedback, live: Runner.Live) = Card {
    val latest = live.state.latest
    val short = latest["0106"]
    val long = latest["0107"]
    val now = if (live.running && short != null && long != null && (latest["0103"] ?: 2.0) == 2.0) short + long else null // 2: the engine computer corrects by its oxygen sensor.
    val driving = Driving.of(latest["010C"], latest["010D"])
    val range = all.expect[driving]
    val inside = now != null && range != null && now in range.low..range.high
    Heading(
        Signs.SPARK, if (now == null || range == null) NAME else if (inside) "Fuel trim as expected" else if (now > range.high) "Fuel trim above expected" else "Fuel trim below expected",
        if (!live.running) "Compares your fuel trim while you drive." else if (now == null || range == null) "Nothing to compare at this moment." else "Now ${percent(now)}, expected ${percent(range.low)} to ${percent(range.high)} ${driving!!.words}",
        if (now == null || range == null || all.say == Say.LEARNING) Ink.cold else if (inside) Ink.good else Ink.watch,
    ) { Learned(all) }
    if (range != null && live.running) RangeBar(range, now)
}

/** From -30 to 30 %, as fuel trim is shown elsewhere. */
@Composable
private fun RangeBar(range: TrimRange, now: Double?) = Canvas(Modifier.fillMaxWidth().height(18.dp)) {
    fun x(value: Double) = ((value.coerceIn(-30.0, 30.0) + 30) / 60 * size.width).toFloat()
    val round = CornerRadius(4.dp.toPx())
    drawRoundRect(Color(0xFF30383F), Offset(0f, size.height * .3f), Size(size.width, size.height * .4f), round)
    drawRoundRect(Ink.good.copy(alpha = .5f), Offset(x(range.low), size.height * .3f), Size(x(range.high) - x(range.low), size.height * .4f), round)
    if (now != null) drawLine(Ink.text, Offset(x(now), 1f), Offset(x(now), size.height - 1f), 3.dp.toPx(), StrokeCap.Round)
}

/** On top of the page of a trip. */
@Composable
internal fun AnalysisOfTrip(said: TripSaid?, on: Boolean, sent: Boolean, go: (Double) -> Unit) {
    if (said == null) return Card {
        if (!on) Heading(Signs.SPARK, NAME, "Off. Switch it on in Settings.", off = true)
        else if (sent) Heading(Signs.SPARK, "Being analyzed", "The answer comes back by itself, usually within 10 minutes.")
        else Heading(Signs.SPARK, "Not analyzed yet", "That happens after the trip was sent.")
    }
    Fold(Signs.SPARK, said.title, NAME, colourOf(said.say), edge = if (said.say == Say.LOOK) Ink.watch else null, always = {
        Text(said.text, color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp)
        for (one in said.outside) Row(Modifier.fillMaxWidth().clickable { go(one.from) }) {
            Line("Fuel trim ${if (one.high) "above" else "below"} the range", "${showTime(one.from)} to ${showTime(one.to)}", Ink.cold)
        }
    }) {
        if (said.parts.isNotEmpty()) Dim("Compared with your other trips")
        for (part in said.parts) Line(part.name, listOfNotNull(gap(part.gap, part.unit), part.usual?.let { "usually ${gap(it, part.unit)}" }).joinToString(", "), if (part.odd == true) Ink.watch else Ink.text)
        Dim("What was measured minus what this car's other trips lead to expect. Not a diagnosis.")
    }
}

/** A difference, in the owner's units. */
private fun gap(value: Double, unit: String): String {
    val here = if (unit == "C") "°C" else unit.removeSuffix(" fuel")
    val shown = Units.size(here, value)
    return "${show(shown, if (abs(shown) < 10) 1 else 0, signed = true)} ${Units.name(here)}"
}

/** On top of the list of trips. */
@Composable
internal fun AnalysisOfNewest(all: Feedback, date: (String) -> String?, open: (String) -> Unit) {
    val newest = all.trips.firstOrNull() ?: return
    Card(modifier = Modifier.clickable { open(newest.trip) }) {
        Heading(Signs.SPARK, newest.title, date(newest.trip)?.let { "$NAME of $it" } ?: "$NAME of the newest trip", colourOf(newest.say)) { Learned(all) }
    }
}

/** Health: does the gap grow from trip to trip, and what would be noticed. */
@Composable
internal fun AnalysisOverTrips(all: Feedback, demo: Boolean = false) = Fold(Signs.SPARK, all.title, NAME, colourOf(all.say), edge = if (all.say == Say.LOOK) Ink.watch else null, always = {
    Text(all.text, color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp)
    val gaps = all.trips.mapNotNull { it.gap }.take(20).reversed()
    if (gaps.size > 1) {
        GapBars(gaps, colourOf(all.say))
        Row(Modifier.fillMaxWidth()) {
            Text("oldest", Modifier.weight(1f), color = Ink.dim, fontSize = 12.sp)
            Text("newest trip", Modifier.weight(1f), color = Ink.dim, fontSize = 12.sp, textAlign = TextAlign.End)
        }
    }
}) {
    if (all.exam.isNotEmpty()) {
        Dim("What it would notice today")
        for (one in all.exam) Line(one.fault, one.from?.let { size(it, one.unit) } ?: "needs more drives", if (one.from == null) Ink.dim else Ink.text)
        if (!demo) Dim("SIMULATED: made-up faults put into your own drives. It gets sharper with every trip you record.")
    }
}

private fun size(from: Double, unit: String): String = if (unit.startsWith("°C")) "from ${show(Units.size("°C", from))} ${Units.name("°C")}" else "from ${show(from)} $unit"

/** One bar for each trip, up when fuel trim was above what the model expected. */
@Composable
private fun GapBars(gaps: List<Double>, colour: Color) = Canvas(Modifier.fillMaxWidth().height(56.dp)) {
    val most = maxOf(5.0, gaps.maxOf { abs(it) })
    val middle = size.height / 2
    val step = size.width / gaps.size
    val wide = minOf(step * .6f, 18.dp.toPx())
    drawLine(Color(0xFF59636C), Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
    gaps.forEachIndexed { i, gap ->
        val high = (abs(gap) / most * (middle - 2)).toFloat().coerceAtLeast(2f)
        drawRoundRect(if (i == gaps.lastIndex) colour else colour.copy(alpha = .55f), Offset(step * i + (step - wide) / 2, if (gap > 0) middle - high else middle), Size(wide, high), CornerRadius(3.dp.toPx()))
    }
}
