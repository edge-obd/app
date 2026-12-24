package com.edge.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What one trip shows: findings first, then a chart of each reading. [here]: this page is the one in view, so Back belongs to it. */
@Composable
fun ReportScreen(title: String, trip: Trip, here: Boolean = true, close: () -> Unit) {
    BackHandler(here, close)
    val context = LocalContext.current
    var result by remember(trip.id) { mutableStateOf<Result<TripReport>?>(null) }
    LaunchedEffect(trip.id) { result = withContext(Dispatchers.IO) { read(trip, context) } }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(close) { Text("Back") }
            Text(title, color = Ink.text, fontSize = 18.sp)
        }
        val report = result
        when {
            report == null -> Text("Reading the trip.", color = Ink.dim, fontSize = 18.sp)
            report.isFailure -> Text(report.exceptionOrNull()?.message ?: "This trip cannot be read.", color = Ink.text, fontSize = 18.sp)
            else -> ReportView(report.getOrThrow())
        }
    }
}

private fun read(trip: Trip, context: Context): Result<TripReport> = try {
    val report = reportOf(trip.csv)
    val codes = codesOf(trip.info)?.let { CodeBook(context).let { book -> listOfNotNull(codeFinding(it, trip.car, book), testFinding(it, trip.car, book)) } }.orEmpty()
    Result.success(TripReport(codes + report.findings, report.charts, report.km, report.odometerKm, report.values))
} catch (e: IOException) {
    Result.failure(e)
}

@Composable
fun ReportView(report: TripReport) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (finding in report.findings) {
            val colour = when (finding.level) {
                Level.NONE -> Ink.text
                Level.WATCH -> Ink.watch
                Level.OVER -> Ink.over
            }
            val word = when (finding.level) {
                Level.NONE -> ""
                Level.WATCH -> ": watch this"
                Level.OVER -> ": over the limit"
            }
            Column {
                Text(finding.title + word, color = colour, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(finding.text, color = Ink.text, fontSize = 15.sp)
                finding.parts?.let { Text("Look at: $it", color = Ink.dim, fontSize = 15.sp) }
            }
        }
        Text("Limits are provisional, not proven for this car. Parts are hints where to look first, not a verdict." + if (report.findings.any { "*" in it.title }) " * Ford-only, not verified." else "", color = Ink.dim, fontSize = 13.sp)
        report.charts.forEach { Chart(it) }
    }
}

/** A line over the trip. The zones of the gauge lie behind it. Where readings are missing, the line has a gap. */
@Composable
private fun Chart(series: Series) {
    val low = series.points.minOf { it.second }
    val high = series.points.maxOf { it.second }
    val pad = maxOf((high - low) * 0.08, 0.5)
    val bottom = low - pad
    val top = high + pad
    val end = maxOf(series.points.last().first, 1.0)
    Column(Modifier.fillMaxWidth().background(Ink.tile, RoundedCornerShape(12.dp)).padding(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(series.title, color = Ink.text, fontSize = 16.sp)
            Text("${show(low, series.decimals)} to ${show(high, series.decimals)} ${series.unit}", color = Ink.dim, fontSize = 14.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(120.dp).padding(vertical = 6.dp).clipToBounds()) {
            fun x(time: Double) = (time / end * size.width).toFloat()
            fun y(value: Double) = ((top - value) / (top - bottom) * size.height).toFloat()
            var from = series.gauge?.from ?: 0.0
            series.gauge?.bands?.forEach { band ->
                val upper = y(band.end).coerceIn(0f, size.height)
                val lower = y(from).coerceIn(0f, size.height)
                drawRect(colourOf(band.zone).copy(alpha = 0.18f), Offset(0f, upper), Size(size.width, lower - upper))
                from = band.end
            }
            val line = Path()
            var last: Double? = null
            for ((time, value) in series.points) {
                if (last == null || time - last!! > 5) line.moveTo(x(time), y(value)) else line.lineTo(x(time), y(value))
                last = time
            }
            drawPath(line, Ink.text, style = Stroke(2.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0:00", color = Ink.dim, fontSize = 12.sp)
            Text(showTime(end), color = Ink.dim, fontSize = 12.sp)
        }
    }
}
