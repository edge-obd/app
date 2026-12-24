package com.edge.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The stretch of a trip that the graphs show, in seconds. */
data class Stretch(val start: Double, val length: Double) {
    val stop get() = start + length
}

/** What the finger has got hold of. */
enum class Grip { LEFT, RIGHT, ALL }

/** Shorter than this the window does not get: ten seconds, and of a long trip not less than a finger can still move. */
internal fun shortest(end: Double) = minOf(end, maxOf(10.0, end / 60))

/** Where the window is after the finger went [by] seconds, counted from where it was [then]. */
internal fun dragged(grip: Grip, then: Stretch, by: Double, end: Double): Stretch = when (grip) {
    Grip.ALL -> then.copy(start = (then.start + by).coerceIn(0.0, maxOf(0.0, end - then.length)))
    Grip.LEFT -> (then.start + by).coerceIn(0.0, maxOf(0.0, then.stop - shortest(end))).let { Stretch(it, then.stop - it) }
    Grip.RIGHT -> then.copy(length = (then.length + by).coerceIn(minOf(shortest(end), end - then.start), end - then.start))
}

/** The drawn frame, which never gets too narrow to take hold of. All in pixels. */
internal fun frame(from: Float, to: Float, least: Float, left: Float, right: Float): Pair<Float, Float> {
    if (to - from >= least) return from to to
    val start = ((from + to - least) / 2).coerceIn(left, maxOf(left, right - least))
    return start to start + least
}

/** Beside the frame, and a little inside of it, are its ends. Null: the finger is somewhere else. */
internal fun gripAt(x: Float, frame: Pair<Float, Float>, reach: Float): Grip? {
    val inside = minOf(reach / 2, (frame.second - frame.first) / 4)
    return when {
        x < frame.first - reach || x > frame.second + reach -> null
        x < frame.first + inside -> Grip.LEFT
        x > frame.second - inside -> Grip.RIGHT
        else -> Grip.ALL
    }
}

/**
 * The whole trip as one bar, with a window in it. Move the window, or pull one of its ends. A tap goes to that moment.
 * Behind it lies the line [behind], so that one sees where in the drive one is.
 */
@Composable
internal fun TripWindow(
    window: Stretch, end: Double, samples: List<History.Sample>, behind: Int, films: List<Film>, moments: List<Moment>, at: Double?,
    change: (Stretch) -> Unit, pick: (Double) -> Unit,
) {
    // The gestures outlive a drawing, so they look up the newest.
    val now by rememberUpdatedState(window)
    val set by rememberUpdatedState(change)
    val go by rememberUpdatedState(pick)
    val line = remember(samples, behind) { thin(samples, behind..behind) }
    val top = remember(line) { line.maxOfOrNull { it.values[behind] ?: 0.0 }?.takeIf { it > 0 } ?: 1.0 }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(64.dp)
                .semantics { contentDescription = "Part of the trip that is shown"; stateDescription = "${showTime(window.start)} to ${showTime(window.stop)}" }
                .pointerInput(end) { detectTapGestures { go(((it.x - EDGE.toPx()) / (size.width - 2 * EDGE.toPx())).coerceIn(0f, 1f) * end) } }
                .pointerInput(end) {
                    val edge = EDGE.toPx()
                    val wide = size.width - 2 * edge
                    fun x(time: Double) = edge + (time / end * wide).toFloat()
                    awaitEachGesture {
                        // What it holds is settled where the finger was put down. By the time it counts as a stroke it has moved on,
                        // and from the middle of a narrow window, or from beside a wide one, it would have got to an end by then.
                        val finger = awaitFirstDown(requireUnconsumed = false)
                        var way = 0f
                        val stroke = awaitHorizontalTouchSlopOrCancellation(finger.id) { event, over -> event.consume(); way = over } ?: return@awaitEachGesture
                        val down = finger.position.x
                        val hold = gripAt(down, frame(x(now.start), x(now.stop), LEAST.toPx(), edge, edge + wide), REACH.toPx())
                        val grip = hold ?: Grip.ALL
                        // Beside the window: it comes to the finger first.
                        val then = if (hold != null) now else dragged(Grip.ALL, now, (down - edge) / wide * end - now.start - now.length / 2, end)
                        fun move() = set(dragged(grip, then, way / wide * end, end))
                        move()
                        horizontalDrag(stroke.id) { event ->
                            way += event.positionChange().x
                            event.consume()
                            move()
                        }
                    }
                },
        ) {
            val edge = EDGE.toPx()
            val wide = size.width - 2 * edge
            fun x(time: Double) = edge + (time / end * wide).toFloat()
            val round = CornerRadius(8.dp.toPx())
            val roof = 14.dp.toPx()
            val floor = size.height - 9.dp.toPx()
            drawRoundRect(Ink.tile, cornerRadius = round)
            val path = Path()
            var before: History.Sample? = null
            for (sample in line) {
                val value = sample.values[behind]
                if (value == null) { before = null; continue }
                val y = (floor - (floor - roof) * (value / top).coerceIn(0.0, 1.0)).toFloat()
                if (before == null) path.moveTo(x(sample.at), y) else path.lineTo(x(sample.at), y)
                before = sample
            }
            drawPath(path, Ink.dim.copy(alpha = .8f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
            for (film in films) drawRect(if (film.kept == Kept.NO) Ink.cold else Ink.good, Offset(x(film.from), size.height - 5.dp.toPx()), Size(maxOf(x(film.to) - x(film.from), 2f), 5.dp.toPx()))
            for (one in moments) drawCircle(Ink.text, 2.5.dp.toPx(), Offset(x(one.at), 7.dp.toPx()))
            // What is not shown lies in the dark.
            val (from, to) = frame(x(window.start), x(window.stop), LEAST.toPx(), edge, edge + wide)
            drawRoundRect(SHADE, size = Size(from, size.height), cornerRadius = round)
            drawRoundRect(SHADE, Offset(to, 0f), Size(size.width - to, size.height), round)
            drawRect(Ink.cold.copy(alpha = .12f), Offset(from, 0f), Size(to - from, size.height))
            for (y in listOf(0f, size.height - 2.dp.toPx())) drawRect(Ink.cold, Offset(from, y), Size(to - from, 2.dp.toPx()))
            for ((side, x) in listOf(-1 to from - edge, 1 to to)) {
                drawRoundRect(Ink.cold, Offset(x, 0f), Size(edge, size.height), CornerRadius(6.dp.toPx()))
                // Squares off the side towards the window.
                drawRect(Ink.cold, Offset(if (side < 0) x + edge / 2 else x, 0f), Size(edge / 2, size.height))
                for (i in -1..1) drawCircle(Ink.back, 1.7.dp.toPx(), Offset(x + edge / 2, size.height / 2 + i * 7.dp.toPx()))
            }
            if (at != null) drawLine(Color.White, Offset(x(at), 0f), Offset(x(at), size.height), 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${showTime(window.start)} to ${showTime(window.stop)}", color = Ink.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Dim("of ${showTime(end)}")
        }
        Dim("Move the window, or pull its ends. Dots are moments" + if (films.isEmpty()) "." else ", blue is video, green is video that stays.")
    }
}

private val EDGE = 16.dp
private val LEAST = 32.dp
private val REACH = 30.dp
private val SHADE = Color(0xB00E1114)
