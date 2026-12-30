package com.edge.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.LiveState
import com.edge.core.Phase
import kotlin.math.cos
import kotlin.math.sin

/** A gauge of the Drive page: a large [dial], or the small one number [small] of [extras]. */
internal data class Ask(val dial: Show? = null, val small: Int = -1) {
    /** For what is kept while the phone is turned. */
    val code get() = dial?.ordinal ?: (SMALL + small)

    companion object {
        private const val SMALL = 100
        fun of(code: Int): Ask? = if (code < 0) null else if (code >= SMALL) Ask(small = code - SMALL) else Ask(Show.entries[code])
    }
}

/** Where the gauges stand in the demo, so that a tap on one opens what there is to know about it. The owner's wish of 2026-12-29. */
@Stable
internal class Asking(val choose: (Ask) -> Unit) {
    var chosen by mutableStateOf<Ask?>(null)

    /** The page that listens. Kept here: a page drawn anew without moving is not told its place again. */
    var page: LayoutCoordinates? = null

    private class Place(val middle: Offset, val reach: Float)

    private val places = HashMap<Ask, Place>()

    fun put(one: Ask, middle: Offset, reach: Float) { places[one] = Place(middle, reach) }

    /** The gauge under a finger. All of it is asked in one place: the corners of the round dials lie over each other. */
    fun at(finger: Offset): Ask? = places.entries.map { (one, place) -> one to (finger - place.middle).getDistance() / place.reach }.filter { it.second <= 1f }.minByOrNull { it.second }?.first
}

/** Null: a tap on a gauge does nothing. */
internal val LocalAsking = staticCompositionLocalOf<Asking?> { null }

/** The whole page listens for the taps. A stroke stays a stroke. */
internal fun Modifier.listens(asking: Asking): Modifier =
    onGloballyPositioned { asking.page = it }.pointerInput(asking) { detectTapGestures { tap -> asking.page?.takeIf { it.isAttached }?.localToRoot(tap)?.let(asking::at)?.let(asking.choose) } }

/** A gauge that can be asked, lit up around its rim once it is chosen. A small dial has its middle at the [edge] of the screen. One with words around it is no circle: not [round]. */
@Composable
internal fun Modifier.asked(one: Ask, edge: Edge? = null, round: Boolean = true): Modifier {
    val asking = LocalAsking.current ?: return this
    fun circle(size: Size): Pair<Offset, Float> = when (edge) {
        null -> Offset(size.width / 2, size.height / 2) to if (round) size.minDimension / 2 else size.maxDimension / 2
        Edge.LEFT, Edge.RIGHT -> Offset(if (edge == Edge.LEFT) 0f else size.width, size.height / 2) to minOf(size.width, size.height / 2)
        else -> Offset(size.width / 2, if (edge == Edge.TOP) 0f else size.height) to minOf(size.height, size.width / 2)
    }
    return onGloballyPositioned { here -> circle(Size(here.size.width.toFloat(), here.size.height.toFloat())).let { (middle, reach) -> asking.put(one, here.localToRoot(middle), reach) } }
        .semantics { onClick("Explain this gauge") { asking.choose(one); true } }
        .drawWithContent {
            drawContent()
            if (asking.chosen != one) return@drawWithContent
            val (middle, reach) = circle(size)
            for ((wide, light) in listOf(11.dp to .22f, 3.dp to 1f)) {
                val line = Stroke(wide.toPx())
                if (round) drawCircle(CHOSEN.copy(alpha = light), reach, middle, style = line) else drawRoundRect(CHOSEN.copy(alpha = light), cornerRadius = CornerRadius(12.dp.toPx()), style = line)
            }
        }
}

private val CHOSEN = Color(0xFFEAF6FF)

/** One thing on a gauge: where it is, in degrees clockwise from 3 o'clock and in parts of the radius, what it is and what it says. */
internal class Label(val angle: Float, val away: Float, val name: String, val says: String, val colour: Color = Ink.text)

/** One color and from where to where it goes. */
internal class Shade(val colour: Color, val from: String, val means: String)

/** All about one gauge. It is drawn with [drive], made-up readings at which every part of it can be seen. [spans] by what they are for. */
internal class Explained(val title: String, val about: String, val drive: DriveView, val marks: List<Label>, val spans: List<Pair<String, List<Shade>>>, val more: List<Pair<String, String>>)

/**
 * The chosen gauge large with numbers on all its parts, and below or beside it what each number is, the colors and their limits, and how it works.
 * The gauge stays in view while the words are moved.
 */
@Composable
internal fun ExplainScreen(ask: Ask, guide: CarGuide, close: () -> Unit) {
    BackHandler(onBack = close)
    val all = remember(ask, guide, Units.fahrenheit) { explain(ask, guide) }
    // The gauges in here are neither asked nor spun.
    CompositionLocalProvider(LocalAsking provides null, LocalGlass provides null) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .72f)).pointerInput(Unit) { detectTapGestures { close() } }.padding(10.dp)) {
            val sideways = maxWidth > maxHeight
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Ink.back).border(1.dp, Color(0xFF3A444E), RoundedCornerShape(18.dp)).pointerInput(Unit) { detectTapGestures {} },
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 7.dp, bottom = 5.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(all.title, Modifier.weight(1f), color = Ink.text, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                    Quiet("Close", onClick = close)
                }
                if (sideways) Row(Modifier.fillMaxSize()) {
                    Stage(ask, all, guide, Modifier.fillMaxHeight().weight(.92f).padding(bottom = 4.dp))
                    Words(all, Modifier.fillMaxHeight().weight(1f))
                } else {
                    Stage(ask, all, guide, Modifier.fillMaxWidth().weight(.86f))
                    Words(all, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Words(all: Explained, modifier: Modifier) = Column(modifier.verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 14.dp), Arrangement.spacedBy(9.dp)) {
    Text(all.about, color = Ink.grey, fontSize = 15.sp, lineHeight = 20.sp)
    Head("What you see")
    all.marks.forEachIndexed { i, mark ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(MARKER), Alignment.Center) { Text("${i + 1}", color = Color.Black, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold) }
            Column(Modifier.weight(1f)) {
                Text(mark.name, color = mark.colour, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                Text(mark.says, color = Ink.grey, fontSize = 14.sp, lineHeight = 19.sp)
            }
        }
    }
    Head("The colors")
    for ((what, spans) in all.spans) {
        if (what.isNotEmpty()) Text(what, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
        for (one in spans) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Spacer(Modifier.padding(top = 3.dp).size(22.dp, 13.dp).clip(RoundedCornerShape(4.dp)).background(one.colour))
            Column(Modifier.weight(1f)) {
                Text(one.from, color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                Text(one.means, color = Ink.grey, fontSize = 14.sp, lineHeight = 19.sp)
            }
        }
    }
    Head("How it works")
    for ((head, words) in all.more) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(head, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
        Text(words, color = Ink.grey, fontSize = 14.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun Head(name: String) = Column(Modifier.padding(top = 5.dp)) {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2A3138)))
    Text(name, Modifier.padding(top = 7.dp), color = Ink.cold, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
}

private val MARKER = Color(0xFFF4F8FB)

/** How far out the numbers stand, and all the room a dial needs with them, in parts of its radius. */
private const val OUT = 1.15f
private const val ROOM = 1.23f

/** Degrees between two numbers at least. */
private const val BETWEEN = 21f

/** The gauge with a number for each of its parts, and a line from the number to it. */
@Composable
private fun Stage(ask: Ask, all: Explained, guide: CarGuide, modifier: Modifier) = BoxWithConstraints(modifier, Alignment.Center) {
    val dial = ask.dial
    // A small one is cut in half by the edge of the screen here too.
    val radius = if (dial != null) minOf(maxWidth, maxHeight) / 2 / ROOM else minOf(maxHeight / 2 / ROOM, maxWidth * .72f)
    if (dial != null) CompositionLocalProvider(Bare provides true) { CarDial(dial, all.drive, guide, Modifier.size(radius * 2)) }
    else {
        val live = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING, seconds = 1700.0), drive = all.drive, car = guide.car)
        val usual = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(usual.density * LARGER, usual.fontScale)) {
            EdgeDial(extras(live)[ask.small], Edge.RIGHT, Modifier.align(Alignment.CenterEnd).size(radius / LARGER, radius * 2 / LARGER))
        }
    }
    val measurer = rememberTextMeasurer(24)
    val spots = remember(all) { if (dial != null) spread(all.marks.map { it.angle }) else spread(all.marks.map { it.angle }, 100f, 260f) }
    Canvas(Modifier.fillMaxSize()) {
        val middle = Offset(if (dial != null) size.width / 2 else size.width, size.height / 2)
        fun at(angle: Float, away: Float) = Math.toRadians(angle.toDouble()).let { middle + Offset((cos(it) * away).toFloat(), (sin(it) * away).toFloat()) * radius.toPx() }
        val ends = all.marks.mapIndexed { i, mark -> at(spots[i], OUT) to at(mark.angle, mark.away) }
        for ((wide, colour) in listOf(3.4.dp to Color.Black.copy(alpha = .7f), 1.3.dp to MARKER)) for ((from, to) in ends) {
            drawLine(colour, from, to, wide.toPx(), StrokeCap.Round)
            drawCircle(colour, wide.toPx() * 1.7f, to)
        }
        ends.forEachIndexed { i, (from, _) ->
            drawCircle(Color.Black, 11.dp.toPx(), from)
            drawCircle(MARKER, 9.5.dp.toPx(), from)
            val number = measurer.measure("${i + 1}", TextStyle(color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold))
            drawText(number, topLeft = from - Offset(number.size.width / 2f, number.size.height / 2f))
        }
    }
}

/** The same angles in the same order, moved apart until none is nearer to the next one than [BETWEEN]. Between [from] and [to] if they are given, otherwise around the whole circle. */
internal fun spread(angles: List<Float>, from: Float? = null, to: Float? = null): List<Float> {
    val order = angles.indices.sortedBy { ((angles[it] % 360) + 360) % 360 }
    val now = FloatArray(angles.size) { ((angles[order[it]] % 360) + 360) % 360 }
    repeat(400) {
        for (i in now.indices) {
            val last = i == now.lastIndex
            if (last && (from != null || now.size < 2)) break
            val next = if (last) 0 else i + 1
            val gap = now[next] + (if (last) 360 else 0) - now[i]
            if (gap < BETWEEN) { now[i] -= (BETWEEN - gap) / 2 + .01f; now[next] += (BETWEEN - gap) / 2 + .01f }
        }
        if (from != null && to != null) for (i in now.indices) now[i] = now[i].coerceIn(from, to)
    }
    return FloatArray(angles.size).also { for ((place, which) in order.withIndex()) it[which] = now[place] }.toList()
}
