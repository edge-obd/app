package com.edge.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.em
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The dash and the words of engine oil and transmission, the owner's choice of 2026-12-25. The bars themselves show the state. */
internal val OIL = Color(0xFFFF9EB5) // Far enough from every color that says something here. White looked like the coolant.
internal val TRANS = Color(0xFFB57BFF)
internal val CHROME = Color(0xFFCFE3F5)
/** Boost in the slip dial: the same as the rail pressure, the owner's word of 2026-12-27. It was red, but a color of a warning may not stand there when nothing is wrong. */
internal val BOOST = CHROME
/** Spark timing, on the boost dial of a car that does not tell its converter slip. */
internal val TIMING = Color(0xFFB9A4FF)
/** One reading that goes by the scale of a shared dial. */
internal class Hand(val value: Double?, val colour: Color)

/**
 * Another reading inside the scale, by its own [gauge], filled in its [colour] up to the value. Across it lies a thin white line at the [target].
 * With a [dash] there is no target: the same line in that color stands at the end of the fill and tells whose bar it is.
 * A [broad] one is as thick as two together. With a [zero] it fills from there to either side, and a gray line stands at it. One with a [lead] comes softly out of its number, that many degrees before its scale begins.
 */
internal class Ring(
    val gauge: Gauge, val value: Double?, val target: Double?, val colour: Color, val dash: Color? = null,
    val broad: Boolean = false, val lead: Float = 0f, val zero: Double? = null,
) {
    val soft get() = lead > 0f

    companion object {
        /**
         * Rail pressure: the bar is what really is there, the white line what the car asks for right now, the owner's wish of 2026-12-27.
         * A car that does not tell what it asks for has no line.
         */
        fun asked(gauge: Gauge, asked: Double?, arrived: Double?, colour: Color) = Ring(gauge, arrived, asked, colour)
    }
}

/**
 * The [Dial] with more than one reading, from the same parts. The owner chose this on 2026-12-25 to come down to three dials. All
 * [hands] go by the scale of [gauge]: the first is the needle. Its colors and its light belong to the hand number [lead].
 * Every number stands where its scale is, the owner's wish of 2026-12-27: [inside] are those of the [rings], large in the middle with their names. The [title] is only
 * for what all of them share, because the needle lies over it most of the time. The [outside] ones belong to the hands and stand at the bottom of the rim, the name in the color of the needle.
 * The [rings] lie inside the scale, the first one outermost. A white [line] can stand across the scale, as the most boost of the drive. [rim] goes by the same scale as the needle and has the pointer of [TargetMark] on the rim.
 */
@Composable
internal fun SharedDial(
    title: String, inside: List<Other>, outside: List<Other>, gauge: Gauge, hands: List<Hand>, lead: Int, level: Level, usual: Usual?, modifier: Modifier,
    bars: ClosedFloatingPointRange<Double>? = null, rings: List<Ring> = emptyList(), rim: Double? = null, waits: Boolean = false, line: Double? = null,
) = Box(modifier, contentAlignment = Alignment.Center) {
    val needles = hands.map { rememberGlide(gauge, it.value?.takeIf(Double::isFinite)?.let(gauge::fraction) ?: REST) }
    val known = hands[lead].value?.isFinite() == true
    Box(Modifier.square()) {
        Body()
        Glow(level == Level.WATCH, WATCH_GLOW)
        Glow(level == Level.OVER, OVER_GLOW)
        LightBar(gauge, gauge.zoned, usual.takeIf { known }, needles[lead], waits)
        if (gauge.follows) FollowingLight(gauge, needles[lead]) else LitZone(gauge, needles[lead], waits)
        Print(gauge, "", outside, slim = true, low = rings.isNotEmpty()) // Also where nothing lies around the outside, so that the dials beside each other look alike.
        // One is thick, two share the room. The owner wants them thick.
        rings.forEachIndexed { i, ring -> if (ring.broad) Tube(ring, .513f, .134f, .022f) else if (rings.size == 1) Tube(ring, .538f, .082f, .022f) else Tube(ring, .5385f - .089f * i, .083f, .008f) }
        Values(outside)
        Inside(title, inside)
        if (bars != null && known) {
            RangeBar(rememberGlide(gauge, gauge.fraction(bars.start)))
            RangeBar(rememberGlide(gauge, gauge.fraction(bars.endInclusive)))
        }
        if (line?.isFinite() == true) RangeBar(rememberGlide(gauge, gauge.fraction(line)))
        // Without a reading there is no pointer: it would look like a very cold one.
        if (rim?.isFinite() == true) TargetMark(rememberGlide(gauge, gauge.fraction(rim)), rim = true)
        Needle(needles[0], hands[0].colour)
    }
}

/** The words inside the scale are almost white, and so is the title. */
private val TITLE = Color(0xFFE9EDF0)

/**
 * The numbers inside the scale with their short names, bent like the dial: the owner's wish of 2026-12-27. One has its name below it. Two
 * stand one under the other, each a bent line of its own: the number, after it the name, both lines as wide as the title of the dial below them: the owner's wish of 2026-12-29. The first one belongs to the outer bar and stands below, so that each bar comes out of its own number. They share the [title], an arch over the middle.
 */
@Composable
private fun Inside(title: String, all: List<Other>) {
    val measurer = rememberTextMeasurer(48)
    val one = all.singleOrNull()
    if (one != null) RollingNumber(one.value, "${one.name} ${one.value}", if (one.value.length > 3) .20f else .23f, .335f, one.ink)
    Spacer(Modifier.fillMaxSize().semantics { if (one == null) contentDescription = all.joinToString { "${it.name} ${it.value}" } }.drawWithCache {
        val radius = size.width / 2
        val under = Offset(radius * .009f, radius * .014f)
        fun bent(words: String, colour: Color, tall: Float, weight: FontWeight = FontWeight.Medium, apart: Float = 0f) =
            measurer.bent(words, TextStyle(color = colour, fontSize = (radius * tall).toSp(), fontWeight = weight, letterSpacing = apart.em))
        fun wide(letters: List<Pair<TextLayoutResult, Float>>) = if (letters.isEmpty()) 0f else letters.last().let { it.second + it.first.size.width / 2f } - letters.first().let { it.second - it.first.size.width / 2f }
        val name = one?.let { bent(it.name, it.colour, .105f) }
        val arch = bent(title.ifEmpty { " " }, TITLE, .105f)
        val lines = if (one != null) emptyList() else all.map { bent(it.value.orNothing(), it.ink, .140f, FontWeight.SemiBold) to bent(it.name, it.colour, .088f, apart = .06f) }
        val across = maxOf(radius * ACROSS, lines.maxOfOrNull { (number, word) -> wide(number) + radius * .045f + wide(word) } ?: 0f)
        onDrawBehind {
            if (name != null) bend(name, radius * .530f, 0f, under)
            bend(arch, radius * .265f, 0f, under, above = true)
            lines.forEachIndexed { i, (number, word) ->
                // Nearly straight, and both on the same curve, one just higher: digits that lean are hard to read, the owner's wish of 2026-12-27.
                val away = radius * FLAT
                val (first, second) = wide(number) to wide(word)
                fun turn(aside: Float) = Math.toDegrees((aside / away).toDouble()).toFloat()
                translate(top = radius * (LINE - .162f * i) - away) {
                    bend(number, away, turn((first - across) / 2), under)
                    bend(word, away, turn((across - second) / 2), under)
                }
            }
        }
    })
}

/**
 * Fills like a glass tube with something lit in it, from the start of its scale. It lies in a groove, is
 * darker at its sides, and mirrors the lamp. No steps. All of them look alike: the owner's wish of 2026-12-25. [place] is how far out it
 * lies and [wide] how thick it is, in parts of the radius, with a lip of the groove around it.
 */
@Composable
private fun Tube(ring: Ring, place: Float, wide: Float, lipped: Float) {
    val bright by animateColorAsState(ring.colour, tween(700), label = "state")
    val deep = lerp(bright, Color.Black, .42f)
    val known = ring.value?.isFinite() == true
    val full = rememberGlide(ring.gauge, if (known) ring.gauge.fraction(ring.value!!) else 0f)
    val target = rememberGlide(ring.gauge, ring.target?.takeIf(Double::isFinite)?.let(ring.gauge::fraction) ?: 0f)
    val zero = ring.zero?.let(ring.gauge::fraction)
    fun DrawScope.arc(paint: Brush, to: Float, wide: Float, alpha: Float = 1f, lead: Float = 0f, from: Float = 0f) {
        val away = size.width / 2 * place
        drawArc(paint, START + SWEEP * from - lead, SWEEP * (to - from) + lead, false, center - Offset(away, away), Size(2 * away, 2 * away), alpha, Stroke(size.width / 2 * wide, cap = StrokeCap.Round))
    }
    // The empty groove never changes, so it stays a finished picture.
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val lip = shaded(Offset(size.width / 2, size.width / 2)) { lerp(Color.Black, Color(0xFF454D55), (1 - it) * (1 - it)) }
        onDrawBehind {
            arc(lip, 1f, wide + lipped)
            arc(EMPTY, 1f, wide + .004f)
            arc(FLOOR, 1f, wide * .55f)
        }
    })
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
        val radius = size.width / 2
        val (dark, side, light) = Triple(SolidColor(lerp(deep, Color.Black, .35f)), SolidColor(deep), SolidColor(bright))
        val shine = shaded(Offset(radius, radius)) { lerp(bright, Color.White, .75f).copy(alpha = .25f + .70f * it) }
        fun spot(part: Float, away: Float) = Math.toRadians((START + SWEEP * part).toDouble()).let { Offset(radius + away * cos(it).toFloat(), radius + away * sin(it).toFloat()) }
        // From nothing at its number to full over the first part of what is filled, and softly out again past the reading, as the light of the coolant does around its needle.
        // It is drawn turned, so that the sweep begins in the gap at the bottom.
        var made = -1
        var veil: Brush = light
        fun fade(to: Float): Brush {
            val now = (to * 400).toInt()
            if (now != made) {
                made = now
                val none = Color.White.copy(alpha = 0f)
                val end = (BEFORE + SWEEP * to) / 360
                veil = Brush.sweepGradient(
                    0f to none, (BEFORE - ring.lead) / 360 to none, BEFORE / 360 to Color.White.copy(alpha = .30f), (BEFORE + SWEEP * minOf(FADE, to * .75f)) / 360 to Color.White,
                    end to Color.White, end + SWEEP * TAIL * .4f / 360 to Color.White.copy(alpha = .38f), end + SWEEP * TAIL / 360 to none, 1f to none, center = Offset(radius, radius),
                )
            }
            return veil
        }
        onDrawBehind {
            if (known) {
                val from = zero ?: 0f
                val to = full.at.coerceAtLeast(.001f).let { if (ring.soft) it + TAIL else it }.let { if (abs(it - from) < .001f) from + .001f else it } // Right on its start it is still a drop.
                fun arc(paint: Brush, to: Float, wide: Float, alpha: Float = 1f, lead: Float = 0f) = arc(paint, to, wide, alpha, lead, from)
                fun bar() {
                    // Two beside each other would shine into one another.
                    if (ring.soft) arc(light, to, wide + .050f, .08f, ring.lead) else arc(light, to, wide + .080f, .09f)
                    arc(light, to, wide + if (ring.soft) .016f else .042f, .17f, ring.lead)
                    arc(dark, to, wide, lead = ring.lead)
                    arc(side, to, wide * .74f, lead = ring.lead)
                    arc(light, to, wide * .46f, lead = ring.lead)
                    arc(shine, to, wide * .20f, lead = ring.lead)
                }
                // The veil takes away from all that lies under it, so the bar gets a sheet of its own. Without one it cuts a hole into the dial.
                if (!ring.soft) bar() else drawContext.canvas.withSaveLayer(Rect(Offset.Zero, size), Paint()) {
                    bar()
                    rotate(START - BEFORE) { drawRect(fade(full.at.coerceAtLeast(.001f)), Offset(-radius, -radius), Size(4 * radius, 4 * radius), blendMode = BlendMode.DstIn) }
                }
            }
            fun across(part: Float, colour: Color, thick: Float) {
                val (from, end) = spot(part, radius * (place - wide / 2 - .010f)) to spot(part, radius * (place + wide / 2 + .010f))
                drawLine(Color(0xFF07090B), from, end, radius * (thick + .024f), StrokeCap.Round)
                drawLine(colour, from, end, radius * thick, StrokeCap.Round)
            }
            if (zero != null) across(zero, MIDDLE, .012f)
            // The same line for all, a little thicker where its color has to tell whose bar it is.
            if (ring.dash != null && known) across(full.at, ring.dash, .022f) else if (ring.target != null) across(target.at, Color.White, .018f)
        }
    })
}

/** The curve of the numbers of two inside, and how far below the middle the lower one stands. */
private const val FLAT = 1.5f
private const val LINE = .500f

/** How wide both of them are, in parts of the radius: like the word on the rim below. */
private const val ACROSS = .42f

/** How much of its scale a soft bar needs to come up to its full color. */
private const val FADE = .62f

/** How far a soft bar goes on past its reading while it fades out. */
private const val TAIL = .17f

/** Degrees between the start of the fade's sweep and the start of the scale. */
private const val BEFORE = 40f

/** The line at the zero of a bar that fills to both sides. */
private val MIDDLE = Color(0xFF9AA5AF)

private val EMPTY = SolidColor(Color(0xFF0C0E10))
private val FLOOR = SolidColor(Color(0xFF1D2226))
