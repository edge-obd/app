package com.edge.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlinx.coroutines.delay

/** What stands on a small dial, or as words in a box where there is no room for one. */
internal class Extra(
    val name: String, val value: String, val colour: Color = Ink.text,
    /** The last half hour, oldest first. Empty: this one has no ring. */
    val ring: List<Tick?> = emptyList(),
    /** One for each cylinder from 0 to 1, null where nothing is known. Grey, yellow or red by its level. */
    val bars: List<Float?> = emptyList(), val levels: List<Level> = emptyList(),
    /** The car says how full its battery is: [charge] in percent, null until it did. */
    val cell: Boolean = false, val charge: Int? = null,
    /** [charge] is from an earlier trip, or was not heard of for a while. */
    val chargeOld: Boolean = false,
    /** The car is being asked for it. Until it told, a faint pulse runs through the battery. */
    val chargeAsked: Boolean = false,
    /** The number and a small sign for what it counts. */
    val unit: Pair<String, String>? = null,
    /** The value in two lines, the second one smaller: 14 and .23 V. */
    val split: Pair<String, String>? = null,
    /** Before the name, when something is wrong. */
    val sign: ImageVector? = null,
    /** How far its ring reaches in, as a part of its radius. */
    val deep: Float = DEEP,
    /** On a small dial its bars say it alone: nothing to count needs no 0, the owner's wish of 2026-12-28. */
    val quiet: Boolean = false,
)

/** One part of a ring: how far it reaches in from the rim, 0 for a mere dot. */
internal class Tick(val height: Float, val colour: Color)

/** Everything cold, and everything at its working temperature. */
internal val COLD = Color(0xFF2F8CFF)
internal val WARM = Color(0xFFF4F8FB)

private val TRACK = Color(0xFF2A3138)

/**
 * Half the colour and 30 % less light, so that the small dials stay behind the large ones: the owner's wish of 2026-12-27.
 * Yellow and red mean that something is wrong and stay as they are.
 */
internal fun subdued(colour: Color, light: Float = .7f): Color {
    if (colour.copy(alpha = 1f).let { it == Ink.watch || it == Ink.over }) return colour
    val grey = .2126f * colour.red + .7152f * colour.green + .0722f * colour.blue
    fun part(own: Float) = (grey + (own - grey) * .5f) * light
    return Color(part(colour.red), part(colour.green), part(colour.blue), colour.alpha)
}

/** The small letters are grey already. Any darker and they could not be read at a glance. */
private val LETTERS = subdued(Ink.dim, .85f)

/** How far the ring reaches into the dial, as a part of its radius. */
internal const val DEEP = .19f

/** The ring of the load, so that a small difference is seen. */
internal const val DEEPER = .28f

/** The load that is little and the one that is all there is. Only gray: a full load is no warning, the owner's word of 2026-12-28. */
private val LITTLE = Color(0xFF7D8790)
private val MUCH = Color(0xFFF0F3F5)

/**
 * How long the bar for a load is, from 0 to 1. Low loads are drawn larger: from 4 to 5 it grows by about a pixel and a half on the owner's phone, which
 * was a quarter of one. The number beside it stays a plain percentage.
 */
internal fun loadBar(load: Double): Float = (.08 + .92 * ln(1 + load.coerceIn(0.0, 100.0) / 4) / ln(26.0)).toFloat()

/** The harder the car works, the longer and the brighter the bar. Nothing to do is a dot. Blue while something is cold, gray when all of it is warm. */
internal fun loadRing(past: List<RingPart?>): List<Tick?> = past.map { one ->
    val load = one?.load ?: return@map null
    val long = loadBar(load)
    val colour = lerp(lerp(COLD, Color.Black, .45f * (1 - long)), lerp(LITTLE, MUCH, long), (one.warmth ?: 0.0).toFloat().coerceIn(0f, 1f))
    if (load < 1) Tick(0f, colour.copy(alpha = .75f)) else Tick(long, colour)
}

/** Nothing missed is a mere dot, like the trip while the car stands: the owner's wish of 2026-12-27. Where the engine missed it is a line, the longer the more, full at 10: light grey for single ones, yellow where they gathered. */
internal fun missRing(past: List<RingPart?>): List<Tick?> = past.map { one ->
    if (one == null) null else if (one.misses <= 0) Tick(0f, Ink.grey) else Tick((.6f + .04f * one.misses).coerceAtMost(1f), if (one.gathered) Ink.watch else WARM)
}

/** The highest bar of a cylinder within the normal range, and how many misfires fill it at least. */
private const val NORMAL = .7f
private const val MANY = 20

/**
 * How high the bar of a cylinder is: the more misfires, the more lines. 1, 3 and 10 are told apart, and the first ones count most. The owner's wish of 2026-12-28.
 * Empty where nothing was missed. Yellow and red stand clearly above the normal ones. Null: the car told nothing about it.
 */
internal fun missBar(count: Int?, most: Int, level: Level): Float? = when {
    count == null -> null
    count <= 0 -> 0f
    level == Level.OVER -> 1f
    level == Level.WATCH -> .85f
    else -> NORMAL * ln(1f + count) / ln(1f + maxOf(MANY, most))
}

/** From 11 to 15 V. */
internal fun voltRing(past: List<RingPart?>): List<Tick?> = past.map { one ->
    one?.volts?.let { Tick(((it - 11) / 4).toFloat().coerceIn(.08f, 1f), if (one.voltsLow) Ink.watch else ICE) }
}

/** The edge of the screen that cuts a small dial in half. */
internal enum class Edge { LEFT, RIGHT, BOTTOM, TOP }

/**
 * A small dial whose middle is the [edge] of the screen, so it looks like a C, or like a hill or a bowl when the phone is held sideways. Its ring is
 * the last half hour, from the bottom to the top or from left to right. The owner's wishes of 2026-12-27.
 * When the phone is turned the arc stays, and the words spin level if the dial has a [name] for that.
 */
@Composable
internal fun EdgeDial(one: Extra, edge: Edge, modifier: Modifier, name: Any? = null) {
    val low = edge == Edge.BOTTOM
    val flat = low || edge == Edge.TOP
    val right = edge == Edge.RIGHT
    BoxWithConstraints(
        // A layer of its own: the moving needles beside it do not make it draw its many bars again.
        modifier.semantics(mergeDescendants = true) {}.graphicsLayer {}.drawBehind {
            val rim = 2.dp.toPx()
            val radius = (if (flat) minOf(size.height, size.width / 2) else minOf(size.width, size.height / 2)) - rim * 2
            val middle = if (flat) Offset(size.width / 2, if (low) size.height else 0f) else Offset(if (right) size.width else 0f, size.height / 2)
            // Seen from the bottom, over the side that is on the screen, to the top. Or from the left to the right.
            val turn = if (edge == Edge.LEFT || edge == Edge.TOP) -1f else 1f
            val start = if (flat) 180f else 90f
            fun at(part: Float, away: Float) = Math.toRadians(start + turn * 180.0 * part).let { middle + Offset((away * cos(it)).toFloat(), (away * sin(it)).toFloat()) }
            val corner = middle - Offset(radius, radius)
            val whole = Size(2 * radius, 2 * radius)
            // A breath of light in it, gone at the edge of the screen.
            drawArc(Brush.radialGradient(listOf(Color.Transparent, Color.White.copy(alpha = .038f)), middle, radius), start, turn * 180f, true, corner, whole)
            drawArc(TRACK, start, turn * 180f, false, corner, whole, style = Stroke(rim))
            if (one.ring.isEmpty()) return@drawBehind
            val deep = radius * one.deep
            val out = radius - rim * 1.6f
            val wide = (Math.PI * out / Past.PARTS * .68).toFloat()
            // Ten minutes and twenty minutes.
            for (third in 1..2) drawLine(TRACK, at(third / 3f, out), at(third / 3f, out - deep), 1.dp.toPx())
            one.ring.forEachIndexed { i, tick ->
                if (tick == null) return@forEachIndexed
                val colour = subdued(tick.colour)
                val place = (i + .5f) / Past.PARTS
                if (tick.height <= 0f) { drawCircle(colour, wide * .6f, at(place, out - wide)); return@forEachIndexed }
                val inner = at(place, out - deep * tick.height)
                drawLine(colour.copy(alpha = colour.alpha * .16f), at(place, out), inner, wide * 2.6f, StrokeCap.Round)
                drawLine(Brush.linearGradient(listOf(colour, colour.copy(alpha = .45f)), at(place, out), inner), at(place, out), inner, wide, StrokeCap.Round)
            }
            // Now.
            val last = one.ring.lastOrNull { it != null } ?: return@drawBehind
            val now = at((one.ring.size - .5f) / Past.PARTS, radius)
            val lit = subdued(last.colour.copy(alpha = 1f))
            drawCircle(lit.copy(alpha = .25f), rim * 2.6f, now)
            drawCircle(lerp(lit, Color.White, .3f), rim * 1.3f, now)
        },
        contentAlignment = if (low) Alignment.BottomCenter else if (flat) Alignment.TopCenter else if (right) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        val words = if (name == null) Modifier else Modifier.spinsLevel("words $name", grows = false)
        if (flat) return@BoxWithConstraints Hill(one, minOf(maxHeight, maxWidth / 2) - 4.dp, hangs = !low, words)
        val radius = minOf(maxWidth, maxHeight / 2) - 4.dp
        // Everything stands right at the edge of the screen, which is the middle of this dial: the owner's wish of 2026-12-27.
        val inside = radius * (1 - one.deep) - AT_EDGE - 5.dp
        val side = if (right) Alignment.End else Alignment.Start
        val title = if (one.colour == Ink.text || one.colour == OLD) LETTERS else one.colour
        Column(Modifier.padding(start = if (right) 0.dp else AT_EDGE, end = if (right) AT_EDGE else 0.dp).then(words).width(inside), horizontalAlignment = side) {
            if (one.unit != null) {
                Digits(one.unit.first, one.unit.second, inside * .88f, 26f, subdued(one.colour))
                Fit(one.name, inside * .92f, 12.5f, title)
            } else {
                if (one.split != null) {
                    Fit(one.split.first, inside * .84f, 32f, subdued(one.colour), FontWeight.Bold)
                    Fit(one.split.second, inside * .84f, 17f, subdued(one.colour), FontWeight.Bold)
                } else if (!one.quiet) Fit(one.value, inside * (if (one.bars.isEmpty() && !one.cell) .96f else .92f), 24f, subdued(one.colour), FontWeight.Bold)
                Named(one, inside * .98f, title)
                if (one.bars.isNotEmpty()) Cylinders(one, Modifier.padding(top = 5.dp).size(inside * .82f, radius * .46f))
                if (one.cell) Cell(one, Modifier.padding(top = 7.dp).size(inside * .76f, radius * .22f))
            }
        }
    }
}

/** The same words in a dial that the lower edge cuts: there is more room to the sides and less above, so the picture stands beside the number. */
@Composable
private fun Hill(one: Extra, radius: Dp, hangs: Boolean, modifier: Modifier) {
    val inside = radius * (1 - one.deep) - 4.dp
    val picture = one.bars.isNotEmpty() || one.cell
    val room = if (picture) inside * .74f else inside * 1.5f
    val title = if (one.colour == Ink.text || one.colour == OLD) LETTERS else one.colour
    val below = picture && one.sign != null // A warning has two words and its sign: beside a picture it would be too small to read.
    Column(Modifier.padding(bottom = if (hangs) 0.dp else AT_EDGE, top = if (hangs) 2.dp else 0.dp).then(modifier), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = if (hangs) Alignment.Top else if (below) Alignment.CenterVertically else Alignment.Bottom) {
            Column(if (picture) Modifier.width(room) else Modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                if (one.unit != null) Digits(one.unit.first, one.unit.second, inside * .88f, 22f, subdued(one.colour))
                else if (one.split != null) Row {
                    Fit(one.split.first, room * .5f, 27f, subdued(one.colour), FontWeight.Bold, Modifier.alignByBaseline())
                    Fit(one.split.second, room * .5f, 15f, subdued(one.colour), FontWeight.Bold, Modifier.alignByBaseline())
                } else if (!one.quiet) Fit(one.value, room, 27f, subdued(one.colour), FontWeight.Bold)
                if (!below) Named(one, room, title)
            }
            if (one.bars.isNotEmpty()) Cylinders(one, Modifier.size(inside * .72f, inside * .62f))
            if (one.cell) Cell(one, Modifier.padding(bottom = if (below) 0.dp else 10.dp).size(inside * .64f, inside * .28f))
        }
        if (below) Named(one, inside * 1.5f, title)
    }
}

/** Free between the words and the edge of the screen. */
private val AT_EDGE = 5.dp

/** A number and a small sign for what it counts. */
@Composable
private fun Digits(digits: String, unit: String, room: Dp, most: Float, colour: Color) = Row(verticalAlignment = Alignment.Bottom) {
    Fit(digits, room - 15.dp, most, colour, FontWeight.Bold)
    Text(unit, Modifier.padding(start = 1.dp, bottom = 3.dp).width(14.dp), color = LETTERS, fontSize = 13.sp, lineHeight = 15.sp, maxLines = 1, softWrap = false, textAlign = TextAlign.Center)
}

/** The name, after its sign if there is one. */
@Composable
private fun Named(one: Extra, room: Dp, title: Color) = Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
    if (one.sign != null) Icon(one.sign, null, Modifier.size(14.dp), tint = title)
    Fit(one.name, if (one.sign != null) room - 17.dp else room, 12.5f, title)
}

/** One line of words as large as [most], or smaller so that it fits into [room]. */
@Composable
internal fun Fit(text: String, room: Dp, most: Float, colour: Color, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier) {
    val size = if (text.isBlank() || room <= 0.dp) most.sp else fitting(text, room, most, weight) // Nothing to measure: the size would be endless.
    Text(text.orNothing(), modifier, color = colour, fontSize = size, lineHeight = size * 1.12f, fontWeight = weight, letterSpacing = 0.sp, maxLines = 1, softWrap = false)
}

/** Digits are all as wide as a 0, so that the size does not jump about with the number. The text itself needs a letterSpacing of 0. */
@Composable
internal fun fitting(text: String, room: Dp, most: Float, weight: FontWeight): TextUnit {
    val measurer = rememberTextMeasurer()
    val shape = text.replace(Regex("[0-9]"), "0")
    val density = LocalDensity.current
    return remember(shape, room, most, weight, density) {
        val wide = measurer.measure(shape, TextStyle(fontSize = most.sp, fontWeight = weight)).size.width
        (most * minOf(1f, with(density) { room.toPx() } * .98f / wide)).sp
    }
}

/** One bar of short lines for each cylinder with its number below, empty as long as it missed nothing: light grey for a few far apart, yellow when they gather, red past the car's own limit. */
@Composable
private fun Cylinders(one: Extra, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val count = one.bars.size
    fun lit(i: Int) = one.levels.getOrElse(i) { Level.NONE }.takeIf { it != Level.NONE }?.let(::colourOf)
    val numbers = remember(count, one.levels) {
        (1..count).map { measurer.measure("$it", TextStyle(color = lit(it - 1) ?: LETTERS, fontSize = 10.sp, fontWeight = FontWeight.Bold)) }
    }
    Canvas(modifier.clearAndSetSemantics { contentDescription = "Misfires by cylinder" + if (one.bars.isNotEmpty() && one.bars.all { it == 0f }) ": none" else "" }) {
        val step = size.width / count
        val wide = minOf(step * .62f, 9.dp.toPx())
        val high = size.height - numbers[0].size.height - 1.dp.toPx()
        val round = CornerRadius(wide * .35f)
        one.bars.forEachIndexed { i, filled ->
            val left = step * (i + .5f) - wide / 2
            drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF1E242A), Color(0xFF343D46)), 0f, high), Offset(left, 0f), Size(wide, high), round)
            if (filled != null && filled > 0f) {
                val tall = (high * filled.coerceAtMost(1f)).coerceAtLeast(3.dp.toPx())
                val colour = subdued(lit(i) ?: Ink.grey, .98f)
                drawRoundRect(colour.copy(alpha = .16f), Offset(left - 2.dp.toPx(), high - tall - 2.dp.toPx()), Size(wide + 4.dp.toPx(), tall + 4.dp.toPx()), round * 1.4f)
                val line = 1.5.dp.toPx()
                val lines = (tall / (line * 1.8f)).toInt().coerceAtLeast(1)
                for (n in 0 until lines) drawRect(lerp(colour.copy(alpha = .7f), lerp(colour, Color.White, .2f), n / lines.toFloat()), Offset(left, high - line - n * line * 1.8f), Size(wide, line))
            }
            val number = numbers[i]
            drawText(number, topLeft = Offset(step * (i + .5f) - number.size.width / 2f, size.height - number.size.height))
        }
    }
}

/** A battery lying on its side, as full as the car says it is, with the percentage in it. Weaker when that is old. Until the car told it anew, a pulse runs through. */
@Composable
private fun Cell(one: Extra, modifier: Modifier) = BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val charge = one.charge
    val old = one.chargeOld
    val asked = one.chargeAsked && (charge == null || old)
    val beat = if (asked) pulse() else null
    Canvas(Modifier.size(maxWidth, maxHeight)) {
        val line = 1.5.dp.toPx()
        val nub = 3.dp.toPx()
        val body = Size(size.width - nub - line, size.height - line)
        val from = Offset(line / 2, line / 2)
        drawRoundRect(subdued(Color(0xFF6F7A84)), from, body, CornerRadius(5.dp.toPx()), style = Stroke(line))
        drawRoundRect(subdued(Color(0xFF6F7A84)), Offset(size.width - nub, size.height * .3f), Size(nub, size.height * .4f), CornerRadius(nub / 2))
        if (charge != null) {
            val gap = line * 1.7f
            val full = Size(body.width - 2 * gap + line, body.height - 2 * gap + line)
            drawRoundRect(Brush.verticalGradient(listOf(subdued(Color(0xFF2B95C9)), subdued(Color(0xFF14577C)))), Offset(gap, gap), Size(full.width * (charge / 100f).coerceIn(.06f, 1f), full.height), CornerRadius(3.dp.toPx()), alpha = if (old) .5f else 1f)
        }
        if (beat != null) heartLine(beat.floatValue, Offset(line * 2, line * 2), Size(body.width - 3 * line, body.height - 3 * line), if (charge == null) 1f else .5f)
    }
    // In the middle of its body, without the cap.
    if (charge != null || !asked) Fit(charge?.let { "$it %" } ?: DASH, maxWidth - 9.dp, 13f, if (old) OLD else subdued(Ink.text), FontWeight.Bold, Modifier.padding(end = 4.5.dp))
}

/** From 0 to 1 and again, one heartbeat each. In steps and not with every picture of the screen: it may run for a long time. */
@Composable
private fun pulse(): FloatState {
    val at = remember { mutableFloatStateOf(.62f) }
    if (!LocalInspectionMode.current) LaunchedEffect(Unit) {
        while (true) {
            delay(BEAT_MS / BEAT_STEPS)
            at.floatValue = (at.floatValue + 1f / BEAT_STEPS) % 1f
        }
    }
    return at
}

private const val BEAT_MS = 2000L
private const val BEAT_STEPS = 32

/** One beat as a doctor's screen draws it: how far along, and how far up. */
private val BEAT = listOf(0f to 0f, .22f to 0f, .28f to .16f, .34f to 0f, .41f to 0f, .45f to -.2f, .51f to 1f, .57f to -.5f, .61f to 0f, .70f to 0f, .77f to .26f, .84f to 0f, 1f to 0f)

private fun beatAt(x: Float): Float {
    val next = BEAT.indexOfFirst { it.first >= x }.coerceAtLeast(1)
    val (x0, y0) = BEAT[next - 1]
    val (x1, y1) = BEAT[next]
    return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
}

/** The line is always there, very faint. Behind [head] it is a bit brighter and fades. */
private fun DrawScope.heartLine(head: Float, from: Offset, room: Size, strength: Float) {
    val parts = 60
    fun point(i: Int) = Offset(from.x + room.width * i / parts, from.y + room.height * (.60f - .42f * beatAt(i / parts.toFloat())))
    for (i in 0 until parts) {
        val behind = (head - i / parts.toFloat() + 1f) % 1f
        drawLine(subdued(Color(0xFFA9B3BC)), point(i), point(i + 1), 1.4.dp.toPx(), StrokeCap.Round, alpha = strength * (.16f + .5f * (1 - behind / .55f).coerceAtLeast(0f)))
    }
}
