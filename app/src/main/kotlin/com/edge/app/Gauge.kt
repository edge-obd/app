package com.edge.app

import android.os.SystemClock
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** GOOD only means inside the provisional limits in [Limits]. NONE is not judged. */
enum class Zone { COLD, GOOD, WATCH, BAD, NONE }

/** Part of a dial, up to [end]. */
class Band(val end: Double, val zone: Zone)

/**
 * The scale of a dial. The bands follow each other from [from]. With [follows] the light reaches from the green part to the needle,
 * for a reading that crosses the end of the green all the time without anything being wrong. Otherwise the whole band lights up.
 * [middle] stands at 12 o'clock, and each side has a scale of its own up to its end. The numbers then part each side in three, or with [round]
 * they are the same round ones on both.
 */
class Gauge(val from: Double, vararg val bands: Band, val follows: Boolean = false, val middle: Double? = null, val round: Boolean = false) {
    val to = bands.last().end

    /** Has limits. */
    val zoned = bands.any { it.zone != Zone.NONE }

    /** Where on the dial, 0 to 1. Past the ends the needle stops there. */
    fun fraction(value: Double): Float = when {
        middle == null -> (value - from) / (to - from)
        value < middle -> .5 * (value - from) / (middle - from)
        else -> .5 + .5 * (value - middle) / (to - middle)
    }.coerceIn(0.0, 1.0).toFloat()

    /** Made once, so that a dial is not drawn anew with each reading. */
    val inFahrenheit: Gauge by lazy { Gauge(from * 1.8 + 32, *bands.map { Band(it.end * 1.8 + 32, it.zone) }.toTypedArray(), follows = follows, middle = middle?.let { it * 1.8 + 32 }, round = round) }

    /** The color for a reading: the one of its band. */
    fun colour(value: Double?): Color = colourOf(if (value == null || !value.isFinite()) Zone.NONE else band(value).zone)

    fun band(value: Double): Band = bands.firstOrNull { value < it.end } ?: bands.last()
}

class Gauges(limits: Limits) {
    private val normal = limits.coolantUsual.run { (start + endInclusive) / 2 }

    /**
     * From -5 °C, so that the air on a cold day has its place on it: the owner's wish of 2026-12-27. The middle
     * of the coolant's normal range is at the top, 90 on the Edge. Above it the scale is wider, there a few degrees count.
     */
    val coolant = heat(130.0, limits.coolantCold, limits.coolantWatch, limits.coolantOver)
    /** Only for the color of its bar. */
    val oil = heat(150.0, limits.oilCold, limits.oilWatch, limits.oilOver)
    val trans = heat(130.0, limits.transCold, limits.transWatch, limits.transOver)

    private fun heat(top: Double, cold: Double, watch: Double, over: Double) =
        Gauge(-5.0, Band(cold, Zone.COLD), Band(watch, Zone.GOOD), Band(over, Zone.WATCH), Band(top, Zone.BAD), middle = normal, round = true)

    val trim = Gauge(
        -25.0, Band(-limits.trimOver, Zone.BAD), Band(-limits.trimWatch, Zone.WATCH), Band(limits.trimWatch, Zone.GOOD),
        Band(limits.trimOver, Zone.WATCH), Band(25.0, Zone.BAD),
    )

    /** The project has no limit for a voltage that is too high, so the top of the scale is not green. */
    val volts = Gauge(8.0, Band(limits.voltsBad, Zone.BAD), Band(limits.voltsLow, Zone.WATCH), Band(15.0, Zone.GOOD), Band(16.0, Zone.NONE))

    val rpm = Gauge(0.0, Band(7000.0, Zone.NONE))

    /** In PSI. No zones: there is no limit for boost yet. The target is marked instead. */
    val boostAtTurbo = Gauge(0.0, Band(25.0, Zone.NONE))
    val boostInManifold = Gauge(-15.0, Band(25.0, Zone.NONE))

    /** In thousands of PSI. No zones: there is no proven limit. */
    val rail = Gauge(0.0, Band(limits.railTop, Zone.NONE))

    /**
     * Green is where it goes when it locks. Beyond it the converter slips on purpose: blue. The same at every gear change, so nothing
     * flashes. Zero is at the top, the owner's wish of 2026-12-25. Below zero the car pushes the engine. The ends are MEASURED on six rides
     * of the Edge, 17,687 readings above 5 km/h: 1 in 100 lies below -296 and 1 in 100 above 618. The ends of all were -574 and 1072.
     */
    val slip = Gauge(-300.0, Band(-limits.slipWatch, Zone.COLD), Band(limits.slipWatch, Zone.GOOD), Band(600.0, Zone.COLD), follows = true, middle = 0.0)

    /** The same scale once it has slipped for some seconds while it should hold: only then yellow and red. */
    val slipFault = Gauge(
        -300.0, Band(-limits.slipOver, Zone.BAD), Band(-limits.slipWatch, Zone.WATCH), Band(limits.slipWatch, Zone.GOOD), Band(limits.slipOver, Zone.WATCH), Band(600.0, Zone.BAD),
        middle = 0.0,
    )

    /** No zones on any of these: nobody gives a limit for this car. */
    val spark = Gauge(-20.0, Band(50.0, Zone.NONE))
    val intake = Gauge(-20.0, Band(80.0, Zone.NONE))
    val gear = Gauge(0.0, Band(5.0, Zone.NONE))
}

internal const val START = 135f // Degrees, clockwise from 3 o'clock.
internal const val SWEEP = 270f

// All in parts of the outer radius. The numbers stand on a ring around a sunken middle, as in the Edge.
private const val FACE = .962f
internal const val WELL = .60f
internal const val BAND = .67f
private const val NUMBERS = .818f
internal val ICE = Color(0xFF3DBBF2) // The needles of the Edge.
internal val PRINT = Color(0xFFECE9E2)

/** Round steps for the numbers on a dial, about six of them, and how many small lines each step is cut into. */
internal fun ticksOf(from: Double, to: Double): Pair<Double, Int> {
    val rough = (to - from) / 7
    val ten = 10.0.pow(floor(log10(rough)))
    val lead = listOf(1.0, 2.0, 5.0, 10.0).first { it * ten >= rough * .999 }
    return if (lead * ten < 1) 1.0 to 1 else lead * ten to if (lead * ten == 1.0) (if (to - from > 4) 2 else 4) else if (lead == 2.0) 4 else 5
}

/**
 * Moves like a pointer with some weight: it starts softly, and comes to rest on [goal] without swinging past it, so it never
 * shows more than the car sent. All in parts of the scale.
 *
 * Between two readings it goes on at an even speed instead of running to each one and waiting there for the next: it follows a point
 * that takes as long to the new reading as the last one took to come. CALCULATED for a reading every 0.7 s: its slowest moment has 0.6 of its
 * fastest speed, before it was 0.3, and it is 0.1 s later. [pull] is how closely it follows. [longest] 0 is for the digits, which roll at once.
 */
internal class Glide(start: Float, private val pull: Float = 10f, private val longest: Float = 3f) {
    var at by mutableFloatStateOf(start)
        private set
    var goal = start
        private set
    private var speed = 0f
    private var last = 0L
    private var aimed = 0L
    private var lead = start // The point it follows, how fast that goes, and the seconds until it is on the goal.
    private var pace = 0f
    private var left = 0f

    val still get() = at == goal && speed == 0f && left == 0f

    /** A new reading, at [now] in nanoseconds. */
    fun aim(to: Float, now: Long) {
        if (to == goal) return
        val gap = if (aimed == 0L) FIRST else ((now - aimed) / 1e9f * 1.15f).coerceAtLeast(.05f) // A bit longer, because no reading comes on the dot.
        // Something that jumps after a long rest is news and must not take its time. Temperatures creep, and may.
        left = minOf(gap, if (abs(to - goal) > .06f) AT_ONCE else longest, longest)
        aimed = now
        goal = to
        if (left > 0f) pace = (to - lead) / left else { lead = to; pace = 0f }
    }

    /** [now] in nanoseconds, the time of the picture that is being drawn. */
    fun frame(now: Long) {
        step(if (last == 0L) 1 / 60f else (now - last) / 1e9f)
        last = if (still) 0L else now
    }

    /** The exact answer for any length of time, so a late picture only shows it further on. */
    fun step(seconds: Float) {
        val moving = minOf(seconds, left)
        if (moving > 0f) {
            follow(moving)
            left -= moving
            if (left < 1e-5f) { left = 0f; pace = 0f; lead = goal }
        }
        if (seconds > moving) follow(seconds - moving)
        if (left == 0f && abs(at - goal) < .0002f && abs(speed) < .002f) jump()
    }

    private fun follow(seconds: Float) {
        val behind = 2 * pace / pull
        val away = at - (lead - behind)
        val push = speed - pace + pull * away
        val fade = exp(-pull * seconds)
        lead += pace * seconds
        at = lead - behind + (away + push * seconds) * fade
        speed = pace + (push - pull * (away + push * seconds)) * fade
    }

    fun jump(to: Float = goal) {
        goal = to
        at = to
        lead = to
        speed = 0f
        pace = 0f
        left = 0f
        last = 0L
    }

    private companion object {
        const val FIRST = .4f
        const val AT_ONCE = .8f
    }
}

@Composable
internal fun rememberGlide(scale: Gauge, goal: Float): Glide {
    // Two gauges with the same scale share the needle, so it does not jump when only the limits change.
    val glide = remember(scale.from, scale.to) { Glide(goal) }
    LaunchedEffect(glide, goal) {
        glide.aim(goal, SystemClock.uptimeMillis() * 1_000_000) // The clock of the pictures too.
        // The phone's own setting for people who want no movement.
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) glide.jump()
        while (!glide.still) withFrameNanos(glide::frame)
    }
    return glide
}

/** Where the needle lies without a reading: below the scale, as in a real instrument, so it cannot be taken for a value. */
internal const val REST = -.05f

/** A picture that is kept by the graphics chip and only copied to the screen while the needle in front of it moves. */
private fun Modifier.kept() = fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }

/**
 * A round instrument after pictures the owner gave on 2026-12-23: two Ford clusters, one of them an Edge (lit blue needle in a
 * holder, thin pale rim, numbers on a black ring around a sunken middle with a fine mesh), and one whose face glows when a limit is
 * passed; the words next to it say so too. The colours of the bar flow into each other, and it is brightest around [usual], where the
 * reading is expected now. [judged] false draws it without the colours of the limits. The needle glides, and the number rolls to
 * exactly what the car sent.
 */
@Composable
internal fun Dial(title: String, gauge: Gauge, value: Double?, text: String, unit: String, level: Level, judged: Boolean, target: Double?, usual: Usual?, modifier: Modifier, bars: ClosedFloatingPointRange<Double>? = null, slim: Boolean = false) {
    // Every layer is its own composable and takes only what it shows. So a new reading moves the needle and leaves the rest alone.
    Box(modifier, contentAlignment = Alignment.Center) {
        val known = value?.takeIf { it.isFinite() }
        val hand = rememberGlide(gauge, if (known != null) gauge.fraction(known) else REST)
        Box(Modifier.square()) {
            Body()
            Glow(level == Level.WATCH, WATCH_GLOW)
            Glow(level == Level.OVER, OVER_GLOW)
            LightBar(gauge, judged && gauge.zoned, usual.takeIf { known != null }, hand)
            if (judged && gauge.zoned) if (gauge.follows) FollowingLight(gauge, hand) else LitZone(gauge, hand)
            Print(gauge, title, unit, slim)
            RollingNumber(text, "$title $text $unit")
            if (bars != null && known != null) {
                RangeBar(rememberGlide(gauge, gauge.fraction(bars.start)))
                RangeBar(rememberGlide(gauge, gauge.fraction(bars.endInclusive)))
            }
            if (target != null && target.isFinite()) TargetMark(rememberGlide(gauge, gauge.fraction(target)))
            Needle(hand)
        }
    }
}

/** Where a reading is expected, in parts of the scale. In steps, so that a slow drift does not keep the phone drawing. */
data class Usual(val low: Float, val high: Float) {
    companion object {
        fun on(gauge: Gauge, range: ClosedFloatingPointRange<Double>?) = range?.let { Usual(step(gauge.fraction(it.start)), step(gauge.fraction(it.endInclusive))) }
        private fun step(spot: Float) = (spot * 100).roundToInt() / 100f
    }
}

/** The largest square that fits. */
internal fun Modifier.square() = layout { inside, space ->
    val side = minOf(space.maxWidth, space.maxHeight)
    val placed = inside.measure(Constraints.fixed(side, side))
    layout(side, side) { placed.place(0, 0) }
}

@Composable
internal fun Body() = Spacer(Modifier.kept().drawWithCache { body() })

@Composable
internal fun Glow(on: Boolean, colours: List<Color>) {
    val light = animateFloatAsState(if (on) 1f else 0f, tween(600), label = "glow")
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = light.value }.drawWithCache { glow(colours) })
}

@Composable
internal fun Print(gauge: Gauge, title: String, unit: String, slim: Boolean = false, low: Boolean = false) = Print(gauge, title, listOf(Other(unit, "", Ink.grey)), slim, low)

/** Low in the dial stand the names of the [others], small and bent like its rim. Right below each is its number: [Values]. */
@Composable
internal fun Print(gauge: Gauge, title: String, others: List<Other>, slim: Boolean, low: Boolean) {
    val measurer = rememberTextMeasurer(16)
    // The same list as long as the names stay, so that a new number does not print the whole face anew.
    val names = others.map { it.name to it.colour }.let { now -> remember(now) { now } }
    Spacer(Modifier.kept().drawWithCache { print(gauge, title, names, measurer, slim, low) })
}

/** Another reading that belongs to a dial: its [name] in the [colour] of its bar and below it its [value] in white, both inside the dial. */
internal class Other(
    val name: String, val value: String, val colour: Color,
    /** Not heard of for a while: the number is gray. */
    val old: Boolean = false,
) {
    val ink: Color get() = if (old) OLD else Color.White
}

/** A number that waits for a newer one. */
internal val OLD = Color(0xFF7C8790)

/** How far apart two of them stand around the dial, in degrees. The scale begins and ends 45 degrees from the lowest point. */
private const val APART = 36f

/** Two together stand a little to the right: the degree signs behind them weigh less than the digits. */
private const val ASIDE = 4f

/** How far from the middle of the dial names and numbers stand, and how large they are, in parts of the radius. */
private const val NAMES = .695f
private const val SMALL = .105f
private const val VALUES = .845f
private const val LARGE = .19f

/**
 * The numbers of the [others], bent like the rim, below their names and inside the dial: the owner's wish of 2026-12-25. Apart from the
 * face, so that a new number does not print it anew.
 */
@Composable
internal fun Values(others: List<Other>) {
    if (others.isEmpty()) return
    val measurer = rememberTextMeasurer(48)
    Spacer(Modifier.fillMaxSize().semantics { contentDescription = others.joinToString { "${it.name} ${it.value}" } }.drawWithCache {
        val radius = size.width / 2
        val bent = others.map { measurer.bent(it.value.orNothing(), TextStyle(color = it.ink, fontSize = (radius * LARGE).toSp(), fontWeight = FontWeight.SemiBold)) }
        onDrawBehind { bent.forEachIndexed { i, text -> bend(text, radius * VALUES, spotOf(i, bent.size), Offset(radius * .009f, radius * .014f)) } }
    })
}

/** Degrees from the lowest point of the dial, to the right. */
private fun spotOf(which: Int, count: Int) = if (count == 1) 0f else APART * (which - (count - 1) / 2f) + ASIDE

/** A line letter by letter, each with the place of its middle from the middle of the line. */
internal fun TextMeasurer.bent(text: String, style: TextStyle): List<Pair<TextLayoutResult, Float>> {
    val whole = measure(text, style, softWrap = false, maxLines = 1)
    return text.indices.filter { text[it] != ' ' }.map { measure(text[it].toString(), style, softWrap = false, maxLines = 1) to whole.getBoundingBox(it).center.x - whole.size.width / 2f }
}

/**
 * Draws it around the middle of the dial, [away] from it. In the lower half [middle] is in degrees from the lowest point to the right. With
 * [above] it is an arch over the middle of the dial.
 */
internal fun DrawScope.bend(letters: List<Pair<TextLayoutResult, Float>>, away: Float, middle: Float, under: Offset, above: Boolean = false) {
    for ((letter, aside) in letters) {
        val turn = (middle + Math.toDegrees((aside / away).toDouble()).toFloat()) * if (above) -1 else 1
        val spot = Math.toRadians(turn.toDouble()).let { center + if (above) Offset(-away * sin(it).toFloat(), -away * cos(it).toFloat()) else Offset(away * sin(it).toFloat(), away * cos(it).toFloat()) }
        val corner = spot - Offset(letter.size.width / 2f, letter.size.height / 2f)
        rotate(-turn, spot + under) { drawText(letter, Color.Black.copy(alpha = .75f), corner + under) }
        rotate(-turn, spot) { drawText(letter, topLeft = corner) }
    }
}

/** A pale bar across the ring. Two of them stand at the lowest and the highest value of the last minute. */
@Composable
internal fun RangeBar(mark: Glide) = Spacer(
    Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; rotationZ = START + SWEEP * mark.at }.drawWithCache {
        val radius = size.width / 2
        val from = Offset(radius * (1 + WELL - .025f), radius)
        val to = Offset(radius * (1 + BAND + .035f), radius)
        val chrome = Brush.verticalGradient(listOf(Color.White, Color(0xFFE6F3FF), Color(0xFF8FA6BA)), radius * .985f, radius * 1.015f)
        onDrawBehind {
            drawLine(Color(0xFF0B1118), from, to, radius * .060f, StrokeCap.Round)
            drawLine(chrome, from, to, radius * .030f, StrokeCap.Round)
        }
    },
)

/** Reaches [MARK_ROOM] of the radius outward from [MARK_BEFORE] before its point, so that its light and its shadow fit in. */
private const val MARK_ROOM = .34f
private const val MARK_BEFORE = .06f

/**
 * A pointer of whitish blue chrome, lying above the dial with a shadow of its own: what the car asks for, on the bar. On the [rim] it shows
 * another reading by the same scale. The owner wants both alike.
 */
@Composable
internal fun TargetMark(mark: Glide, rim: Boolean = false) {
    val form = if (rim) RIM else TARGET
    val near = form[0].first - MARK_BEFORE
    // Everything is drawn as seen from the whole dial, and the small picture shows its part of it.
    fun CacheDrawScope.whole() = size.width / MARK_ROOM
    fun DrawScope.part(radius: Float, draw: DrawScope.() -> Unit) = translate(-radius * (1 + near), size.height / 2 - radius, draw)
    // Drawn anew only when the reflection has moved enough to see it, every 1.5 degrees. Turning alone costs nothing.
    val seen by remember(mark) { derivedStateOf { (mark.at * GLINTS).roundToInt() } }
    Spacer(Modifier.rider(near, MARK_ROOM).graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        transformOrigin = pivot(near, MARK_ROOM)
        rotationZ = START + SWEEP * mark.at
        translationX = size.width / MARK_ROOM * .018f
        translationY = size.width / MARK_ROOM * .032f
    }.drawWithCache {
        val radius = whole()
        val shapes = listOf(.034f, .017f, 0f).map { outline(radius, form, it) }
        onDrawBehind { part(radius) { for (shape in shapes) drawPath(shape, Color.Black.copy(alpha = .34f)) } }
    })
    Spacer(Modifier.rider(near, MARK_ROOM).graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        transformOrigin = pivot(near, MARK_ROOM)
        rotationZ = START + SWEEP * mark.at
    }.drawWithCache {
        val radius = whole()
        val shape = outline(radius, form)
        onDrawBehind {
            // The room stays where it is while the mark goes round, so what the chrome mirrors slides across it: a bright sky,
            // a dark horizon, light ground. Most light comes from above, a little from the left.
            val turned = (START + SWEEP * seen / GLINTS - LIGHT) * PI.toFloat() / 180
            val slide = radius * .050f * sin(turned)
            val facing = .5f + .5f * cos(turned)
            val sky = lerp(Color(0xFFBFD9F0), Color.White, facing)
            val chrome = Brush.verticalGradient(
                0f to sky, .30f to lerp(Color(0xFF9FC3E4), Color(0xFFE6F3FF), facing), .46f to Color(0xFF9CC4E8), .53f to lerp(Color(0xFF2F4C68), Color(0xFF5B82A6), facing),
                .64f to Color(0xFFB4D5F1), 1f to lerp(Color.White, Color(0xFFD5E8F8), facing),
                startY = radius * .938f + slide, endY = radius * 1.062f + slide,
            )
            // The glint of the lamp runs along the mark.
            val spot = Offset(radius * (1.01f + form[1].first + .10f * cos(turned)), radius + slide * .7f)
            val glint = Brush.radialGradient(listOf(Color.White.copy(alpha = .95f), Color.White.copy(alpha = 0f)), spot, radius * .055f)
            part(radius) {
                drawPath(shape, Color(0xFFCFE8FF).copy(alpha = .22f), style = Stroke(radius * .07f, join = StrokeJoin.Round))
                drawPath(shape, Color(0xFF0B1118), style = Stroke(radius * .028f, join = StrokeJoin.Round))
                drawPath(shape, chrome)
                drawPath(shape, glint)
                drawPath(shape, Color.White.copy(alpha = .85f), style = Stroke(radius * .007f, join = StrokeJoin.Round))
            }
        }
    })
}

/** Turned as a whole by the graphics chip, as finished pictures: drawing the soft light anew each time is far too slow for the phone. */
@Composable
internal fun Needle(hand: Glide, colour: Color = ICE) {
    // The light stays above, so the shadow always falls down and to the right.
    Spacer(Modifier.fillMaxSize().graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        rotationZ = START + SWEEP * hand.at
        translationX = size.width * .015f
        translationY = size.width * .032f
    }.drawWithCache { shadow() })
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; rotationZ = START + SWEEP * hand.at }.drawWithCache { needle(colour) })
    Holder(hand, colour)
}

/** The metal that holds the needle: the side that faces the lamp is bright, whichever way it points. */
@Composable
private fun Holder(hand: Glide, colour: Color) {
    val seen by remember(hand) { derivedStateOf { (hand.at * GLINTS).roundToInt() } }
    Spacer(Modifier.rider(-.42f, .84f).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; rotationZ = START + SWEEP * hand.at }.drawWithCache {
        val radius = size.width / .84f
        val holder = outline(radius, HOLDER)
        val slot = outline(radius, SLOT)
        val along = { part: Float -> Offset(radius * (1 + part), radius) }
        onDrawBehind {
            val turned = START + SWEEP * seen / GLINTS
            fun side(degrees: Float) = lerp(Color(0xFF24292E), Color(0xFFF0F4F7), facing(degrees))
            val metal = Brush.verticalGradient(
                0f to side(turned - 90), .44f to lerp(side(turned - 90), Color(0xFF7D848B), .55f), .56f to lerp(side(turned + 90), Color(0xFF7D848B), .55f), 1f to side(turned + 90),
                startY = radius * .942f, endY = radius * 1.058f,
            )
            translate(size.width / 2 - radius, size.height / 2 - radius) {
                drawPath(holder, Color(0xFF0B0D0F), style = Stroke(radius * .018f, join = StrokeJoin.Round))
                drawPath(holder, metal)
                drawPath(slot, Color(0xFF101316))
                drawPath(slot, colour.copy(alpha = .80f))
                drawLine(Color.White.copy(alpha = .55f), along(-.07f), along(.28f), radius * .009f, StrokeCap.Round)
            }
        }
    })
}

/** How bright the bar is where the reading is not expected: enough to see where the limits are. */
private const val DIM = .30f
private const val STOPS = 48

/** The colour of the bar at each of its steps. At a limit two colours meet half and half. */
internal fun tints(gauge: Gauge, coloured: Boolean): List<Color> = List(STOPS + 1) { i ->
    val spot = i / STOPS.toFloat()
    if (!coloured) return@List ICE
    val blend = .035f
    gauge.bands.foldIndexed(Color.Unspecified) { n, before, band ->
        val colour = colourOf(band.zone)
        if (n == 0) colour else lerp(before, colour, ((spot - gauge.fraction(gauge.bands[n - 1].end)) / (2 * blend) + .5f).coerceIn(0f, 1f))
    }
}

/** 1 from [low] to [high], falling off softly to both sides. */
internal fun nearness(spot: Float, low: Float, high: Float): Float {
    val away = maxOf(low - spot, spot - high, 0f) / .13f
    return exp(-away * away)
}

/** The number of the band at a spot on the scale. -1 while the needle rests. */
internal fun Gauge.bandAt(spot: Float): Int = if (spot < 0) -1 else bands.indexOfFirst { spot < fraction(it.end) }.let { if (it < 0) bands.lastIndex else it }

/** With the needle in yellow or red, the green part goes dark: only the zone the needle is in is lit. */
internal fun Gauge.pastLimit(spot: Float): Boolean = bands.getOrNull(bandAt(spot))?.zone.let { it == Zone.WATCH || it == Zone.BAD }

/** Which band is lit. [waits]: past a limit, but not for long enough to mean anything. Then the green stays on. */
internal fun Gauge.litAt(spot: Float, waits: Boolean): Int = if (waits && pastLimit(spot)) bands.indexOfFirst { it.zone == Zone.GOOD } else bandAt(spot)

/** The zone the needle is in lights up as a whole. */
@Composable
internal fun LitZone(gauge: Gauge, hand: Glide, waits: Boolean = false) {
    val here by remember(gauge, hand, waits) { derivedStateOf { gauge.litAt(hand.at, waits) } }
    for (i in gauge.bands.indices) if (gauge.bands[i].zone != Zone.NONE) ZoneLight(gauge, i, i == here)
}

@Composable
private fun ZoneLight(gauge: Gauge, index: Int, on: Boolean) {
    val light = animateFloatAsState(if (on) 1f else 0f, tween(400), label = "zone")
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = light.value }.drawWithCache {
        val radius = size.width / 2
        val colour = colourOf(gauge.bands[index].zone)
        val from = if (index == 0) 0f else gauge.fraction(gauge.bands[index - 1].end) + .004f
        val to = gauge.fraction(gauge.bands[index].end) - if (index == gauge.bands.lastIndex) 0f else .004f
        onDrawBehind {
            lit(colour, from, to, radius)
        }
    })
}

/** A part of the bar with its soft light around it. */
private fun DrawScope.lit(colour: Color, from: Float, to: Float, radius: Float, power: Float = 1f) {
    for ((wider, strength) in listOf(.06f to .07f, .04f to .10f, .02f to .18f, 0f to 1f)) {
        val middle = radius * (WELL + BAND) / 2
        drawArc(
            colour.copy(alpha = strength * power), START + SWEEP * from, SWEEP * (to - from), false,
            center - Offset(middle, middle), Size(2 * middle, 2 * middle), style = Stroke(radius * (BAND - WELL + 2 * wider)),
        )
    }
}

/** How much of the light has left the green part, from 0 to 1. It changes over softly around the end of the green, half and half right on it. */
internal fun Gauge.beyondGreen(spot: Float): Float {
    val green = bands.indexOfFirst { it.zone == Zone.GOOD }
    val away = maxOf(fraction(bands[green - 1].end) - spot, spot - fraction(bands[green].end))
    val share = (away / .06f + .5f).coerceIn(0f, 1f)
    return share * share * (3 - 2 * share)
}

/** The green part while the needle is in it, and further out only the way from the green to the needle. */
@Composable
internal fun FollowingLight(gauge: Gauge, hand: Glide) {
    val green = gauge.bands.indexOfFirst { it.zone == Zone.GOOD }
    val low = gauge.fraction(gauge.bands[green - 1].end)
    val high = gauge.fraction(gauge.bands[green].end)
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val spot = hand.at
        if (spot < 0) return@Canvas // At rest: no reading.
        val gone = gauge.beyondGreen(spot)
        if (gone < 1) lit(colourOf(Zone.GOOD), low, high, size.width / 2, 1 - gone)
        if (spot > high) lit(colourOf(gauge.bands[green + 1].zone), high, spot, size.width / 2, gone)
        else if (spot < low) lit(colourOf(gauge.bands[green - 1].zone), spot, low, size.width / 2, gone)
    }
}

/** The bar around the sunken middle. Its light moves softly to where the reading is expected now. */
@Composable
internal fun LightBar(gauge: Gauge, coloured: Boolean, usual: Usual?, hand: Glide, waits: Boolean = false) {
    // Other limits on the same scale: the colors flow over.
    val goal = remember(gauge, coloured) { tints(gauge, coloured) }
    val ways = remember(gauge.from, gauge.to) { arrayOf(goal, goal) }
    val flow = remember(gauge.from, gauge.to) { Animatable(1f) }
    if (ways[1] !== goal) { ways[0] = ways[1]; ways[1] = goal }
    LaunchedEffect(goal) { if (ways[0] !== goal) { flow.snapTo(0f); flow.animateTo(1f, tween(500)); ways[0] = goal } }
    var last by remember(gauge) { mutableStateOf(usual) } // When it is no longer known, the light fades where it was.
    if (usual != null && usual != last) last = usual
    val low = rememberGlide(gauge, last?.low ?: 0f)
    val high = rememberGlide(gauge, last?.high ?: 0f)
    val sure = animateFloatAsState(if (usual == null) 0f else 1f, tween(600), label = "usual")
    val past by remember(gauge, hand, coloured, waits) { derivedStateOf { coloured && !waits && gauge.pastLimit(hand.at) } }
    // The soft light stays off yellow and red, or they would look as if they were on.
    val calm = remember(gauge, coloured) { FloatArray(STOPS + 1) { if (coloured && gauge.pastLimit(it / STOPS.toFloat())) 0f else 1f } }
    val showing = animateFloatAsState(if (past) 0f else 1f, tween(400), label = "past")
    // Turned, so that the gradient begins where the bar begins.
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; rotationZ = START }) {
        val tints = if (flow.value == 1f) ways[1] else List(STOPS + 1) { lerp(ways[0][it], ways[1][it], flow.value) }
        val light = FloatArray(STOPS + 1) { sure.value * showing.value * nearness(it / STOPS.toFloat(), low.at, high.at) * calm[it] }
        fun brush(colour: (Int) -> Color): Brush {
            val stops = Array(STOPS + 3) { i ->
                when {
                    i <= STOPS -> i / STOPS.toFloat() * SWEEP / 360 to colour(i)
                    i == STOPS + 1 -> SWEEP / 360 + .02f to colour(STOPS)
                    else -> 1f to colour(0)
                }
            }
            return Brush.sweepGradient(*stops, center = center)
        }
        fun arc(brush: Brush, inner: Float, outer: Float) {
            val radius = size.width / 2
            val middle = radius * (inner + outer) / 2
            drawArc(brush, 0f, SWEEP, false, center - Offset(middle, middle), Size(2 * middle, 2 * middle), style = Stroke(radius * (outer - inner)))
        }
        arc(SolidColor(Color.Black.copy(alpha = .55f)), WELL, BAND)
        if (sure.value * showing.value > 0) {
            val shine = brush { tints[it].copy(alpha = .13f * light[it]) }
            arc(shine, WELL - .07f, BAND + .07f)
            arc(shine, WELL - .03f, BAND + .03f)
        }
        val even = (.55f * (1 - sure.value) + DIM * sure.value) * showing.value + DIM * (1 - showing.value)
        arc(brush { lerp(tints[it], Color.White, .28f * light[it]).copy(alpha = even + (1 - even) * light[it]) }, WELL, BAND)
    }
}

private fun DrawScope.at(fraction: Float, distance: Float): Offset {
    val angle = (START + SWEEP * fraction) * PI / 180
    return center + Offset((cos(angle) * distance).toFloat(), (sin(angle) * distance).toFloat())
}

/** Fine grain, like powder paint. It also hides the steps that a dark gradient shows on a cheap screen. */
private val GRAIN: Brush by lazy {
    val chance = Random(7)
    val side = 128
    val dots = IntArray(side * side) { (chance.nextInt(13) shl 24) or if (chance.nextBoolean()) 0xFFFFFF else 0 }
    ShaderBrush(ImageShader(Bitmap.createBitmap(dots, side, side, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/** Fine slanting rows of dots, as on the middle of the Edge's instruments. */
private val MESH: Brush by lazy {
    val light = 0x14FFFFFF
    val dark = 0x50000000
    val dots = intArrayOf(light, 0, dark, 0, 0, dark, 0, light, dark, 0, light, 0, 0, light, 0, dark)
    ShaderBrush(ImageShader(Bitmap.createBitmap(dots, 4, 4, Bitmap.Config.ARGB_8888).asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

internal val WATCH_GLOW = listOf(Color(0xFF9A5B00), Color(0xFF5C3500), Color(0xFF120B02))
internal val OVER_GLOW = listOf(Color(0xFFB80000), Color(0xFF700000), Color(0xFF140202))

/** The thin pale rim, the black ring, and the sunken middle with its mesh. */
private fun CacheDrawScope.body(): DrawResult {
    val radius = size.width / 2
    val middle = Offset(radius, radius)
    val ring = Brush.linearGradient(
        0f to Color(0xFF2A2F35), .4f to Color(0xFF16191C), .7f to Color(0xFF0D0F11), 1f to Color(0xFF1B1F23),
        start = Offset(radius * 1.7f, radius * .3f), end = Offset(radius * .3f, radius * 1.7f),
    )
    // A turned edge: outside it is bright towards the lamp, inside on the far side.
    val (up, down) = Offset(radius * .6f, 0f) to Offset(radius * 1.4f, 2 * radius)
    val rim = Brush.linearGradient(0f to Color(0xFF9AA2A9), .35f to Color(0xFF4E555B), .7f to Color(0xFF24292D), 1f to Color(0xFF565D63), start = up, end = down)
    val inside = Brush.linearGradient(0f to Color(0xFF08090A), .5f to Color(0xFF1A1E21), 1f to Color(0xFF6A727A), start = up, end = down)
    val hollow = Brush.radialGradient(.45f to Color.Black.copy(alpha = .6f), 1f to Color.Transparent, center = middle, radius = radius * .24f)
    return onDrawBehind {
        drawCircle(Color(0xFF08090A), radius)
        drawCircle(ring, radius * FACE)
        drawCircle(GRAIN, radius * FACE)
        drawCircle(rim, radius * .985f, style = Stroke(radius * .019f)) // Still thin and matt, as the owner asked: the face counts, not the ring.
        drawCircle(inside, radius * .970f, style = Stroke(radius * .012f))
        drawCircle(Color(0xFF131619), radius * WELL)
        drawCircle(MESH, radius * WELL)
        drawCircle(hollow, radius * .24f)
    }
}

private fun CacheDrawScope.glow(colours: List<Color>): DrawResult {
    val radius = size.width / 2
    val light = Brush.radialGradient(colours, Offset(radius, radius), radius * FACE)
    return onDrawBehind {
        drawCircle(light, radius * FACE)
        drawCircle(GRAIN, radius * FACE)
    }
}

private val SIDES = SolidColor(Color.Black.copy(alpha = .38f))

/** What is printed on the face, and the shade of the edge above it and of the step down to the middle. */
private fun CacheDrawScope.print(gauge: Gauge, title: String, names: List<Pair<String, Color>>, measurer: TextMeasurer, slim: Boolean, low: Boolean): DrawResult {
    val radius = size.width / 2
    fun style(part: Float, weight: FontWeight, colour: Color = PRINT) = TextStyle(color = colour, fontSize = (radius * part).toSp(), fontWeight = weight)
    // Smaller and further in where another scale lies around the outside.
    val large = style(if (slim) .120f else .165f, FontWeight.SemiBold)
    val long = style(if (slim) .106f else .135f, FontWeight.SemiBold)
    val away = if (slim) .788f else NUMBERS
    // The needle passes in front, and lets them through.
    val name = measurer.measure(title, style(if (title.length > 11) .105f else .125f, FontWeight.Medium), softWrap = false, maxLines = 1)
    val (units, others) = names.partition { it.second == Ink.grey }
    val unit = units.firstOrNull()?.let { (text, colour) -> measurer.measure(text, style(.125f, FontWeight.Normal, colour), softWrap = false, maxLines = 1) }
    val bent = others.map { (text, colour) -> measurer.bent(text, style(SMALL, FontWeight.Medium, colour)) }
    val shade = Brush.radialGradient(
        0f to Color.Transparent, .82f to Color.Transparent, .94f to Color.Black.copy(alpha = .24f), 1f to Color.Black.copy(alpha = .62f),
        center = Offset(radius, radius * 1.04f), radius = radius * 1.03f,
    )
    val step = Brush.radialGradient(
        0f to Color.Transparent, .76f to Color.Transparent, 1f to Color.Black.copy(alpha = .72f),
        center = Offset(radius, radius * 1.03f), radius = radius * (WELL + .03f),
    )
    val lip = Brush.verticalGradient(listOf(Color.Black.copy(alpha = .85f), Color.White.copy(alpha = .10f), Color.White.copy(alpha = .34f)), radius * (1 - WELL), radius * (1 + WELL))
    fun marks(from: Double, to: Double, apart: Double, parts: Int) = (ceil(from / apart * parts - 1e-6).toInt()..floor(to / apart * parts + 1e-6).toInt()).map { n ->
        val number = n * apart / parts
        // Long numbers would run into each other.
        Triple(gauge.fraction(number), parts % 2 == 0 && n.mod(parts) == parts / 2, if (n % parts == 0) show(if (gauge.to >= 5000) number / 1000 else number).let { measurer.measure(it, if (it.length > 3) long else large) } else null)
    }
    // With a middle, three steps to each side: the numbers stand evenly around the dial, although a step is not the same on both.
    val marks = gauge.middle.takeIf { !gauge.round }?.let { marks(gauge.from, it, (it - gauge.from) / 3, 4).dropLast(1) + marks(it, gauge.to, (gauge.to - it) / 3, 4) }
        ?: ticksOf(gauge.from, gauge.to).let { (apart, parts) -> marks(gauge.from, gauge.to, apart, parts) }
    val centre = Offset(radius, radius)
    val ridge = shaded(centre) { Color.White.copy(alpha = .05f + .24f * it) }
    val glass = Path().apply { addOval(Rect(centre, radius * FACE)) }
    val mirrored = Brush.verticalGradient(0f to Color.White.copy(alpha = .12f), .5f to Color.White.copy(alpha = .035f), 1f to Color.Transparent, startY = 0f, endY = radius * .88f)
    val under = Offset(radius * .009f, radius * .014f) // What is printed stands a little above the face.
    return onDrawBehind {
        // The bar is a round one of glass: dark along both sides, a light along the top.
        fun along(paint: Brush, away: Float, wide: Float) = drawArc(paint, START, SWEEP, false, centre - Offset(radius * away, radius * away), Size(2 * radius * away, 2 * radius * away), style = Stroke(radius * wide))
        along(SIDES, WELL + .006f, .012f)
        along(SIDES, BAND - .006f, .012f)
        along(ridge, WELL + .045f, .012f)
        drawCircle(step, radius * WELL)
        drawCircle(lip, radius * WELL, style = Stroke(radius * .010f))
        fun raised(text: TextLayoutResult, spot: Offset) {
            drawText(text, Color.Black.copy(alpha = .75f), spot + under)
            drawText(text, topLeft = spot)
        }
        for ((spot, half, text) in marks) {
            val line = at(spot, radius * WELL) to at(spot, radius * if (text != null) .69f else .662f)
            drawLine(Color.Black.copy(alpha = .55f), line.first + under, line.second + under, radius * if (text != null) .026f else .012f)
            // Half way between the numbers a short one at the rim, as in the Edge.
            drawLine(PRINT.copy(alpha = if (text != null) 1f else .65f), line.first, line.second, radius * if (text != null) .024f else .011f)
            if (half) drawLine(PRINT.copy(alpha = .75f), at(spot, radius * .925f), at(spot, radius * .965f), radius * .012f)
            if (text != null) raised(text, at(spot, radius * away) - Offset(text.size.width / 2f, text.size.height / 2f))
        }
        fun middle(text: TextLayoutResult, down: Float) = raised(text, Offset(radius - text.size.width / 2f, radius * (1 + down) - text.size.height / 2f))
        middle(name, if (low) -.31f else -.43f) // Below a tube inside the scale, where there is room for it.
        if (unit != null) middle(unit, .77f)
        bent.forEachIndexed { i, text -> bend(text, radius * NAMES, spotOf(i, bent.size), under) }
        drawCircle(shade, radius * FACE)
        clipPath(glass) { drawOval(mirrored, Offset(-radius * .17f, -radius * .22f), Size(radius * 2.1f, radius * 1.2f)) }
    }
}

/** The needle and its holder are drawn pointing to the right. Points are in parts of the radius, above the middle line; below is the same. */
internal fun outline(radius: Float, points: Array<out Pair<Float, Float>>, wider: Float = 0f) = Path().apply {
    fun spot(along: Float, across: Float) = Offset(radius * (1 + along), radius * (1 + across))
    points.forEachIndexed { i, (along, across) -> spot(along, -across - wider).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
    points.reversed().forEach { (along, across) -> spot(along, across + wider).let { lineTo(it.x, it.y) } }
    close()
}

private val HOLDER = arrayOf(-.15f to .036f, -.13f to .046f, .20f to .058f, .29f to .052f, .37f to .016f)
private val BLADE = arrayOf(.27f to .020f, .345f to .050f, .60f to .027f, .895f to .006f)
/** Where the light on the chrome comes from, in the degrees of the dial: 270 is straight up. */
internal const val LIGHT = 250f
/** What mirrors the lamp is drawn anew at this many places of the scale, every 1.5 degrees. In between it only turns. */
internal const val GLINTS = 180

/** 1 where the side of something round faces the lamp, 0 on the far side. In the degrees of the dial. */
internal fun facing(degrees: Float): Float = .5f + .5f * cos((degrees - LIGHT) * PI / 180).toFloat()

/** The color all around something round under the lamp. [turned] is how far its layer is turned. */
internal fun shaded(center: Offset, turned: Float = 0f, colour: (Float) -> Color): Brush =
    Brush.sweepGradient(*Array(25) { it / 24f to colour(facing(turned + it * 15f)) }, center = center)

/**
 * A small picture instead of one as large as the dial, for what goes round and has to be drawn anew on the way. It begins at [near] on
 * the way out from the middle and is [room] wide and high, in parts of the radius. Its pivot is [pivot].
 */
internal fun Modifier.rider(near: Float, room: Float) = layout { inside, space ->
    val radius = space.maxWidth / 2f
    val side = (radius * room).roundToInt()
    val placed = inside.measure(Constraints.fixed(side, side))
    layout(space.maxWidth, space.maxHeight) { placed.place((radius * (1 + near)).roundToInt(), (radius - side / 2f).roundToInt()) }
}

/** The middle of the dial, seen from a [rider]. */
internal fun pivot(near: Float, room: Float) = TransformOrigin(-near / room, .5f)

/** Room for the pointer that reaches out of a dial. */
internal val OVER_RIM = 11.dp

/** Its point is on the inner edge of the bar. */
private val TARGET = arrayOf(.50f to .008f, .60f to .050f, .72f to .062f)

/** The same across the rim, clear of the numbers. It reaches out of the dial, so a dial at the edge of a page needs [OVER_RIM] beside it. */
private val RIM = arrayOf(.87f to .007f, .96f to .045f, 1.07f to .056f)
private val SLOT = arrayOf(-.09f to .017f, .20f to .026f, .30f to .022f)

private fun CacheDrawScope.shadow(): DrawResult {
    // Three widths on top of each other make a soft edge.
    val shapes = listOf(.024f, .012f, 0f).flatMap { wider -> listOf(outline(size.width / 2, HOLDER, wider) to .26f, outline(size.width / 2, BLADE, wider) to .17f) }
    return onDrawBehind { for ((shape, dark) in shapes) drawPath(shape, Color.Black.copy(alpha = dark)) }
}

/** A blade of lit plastic, blue where there is only one, that lets the numbers behind it through. */
private fun CacheDrawScope.needle(colour: Color): DrawResult {
    val radius = size.width / 2
    val blade = outline(radius, BLADE)
    val along = { part: Float -> Offset(radius * (1 + part), radius) }
    val lit = Brush.linearGradient(
        0f to lerp(colour, Color.White, .4f).copy(alpha = .95f), .25f to colour.copy(alpha = .82f), .75f to colour.copy(alpha = .66f), 1f to lerp(colour, Color.White, .53f).copy(alpha = .85f),
        start = along(.27f), end = along(.895f),
    )
    val core = Brush.linearGradient(0f to Color.White.copy(alpha = .75f), .6f to Color.White.copy(alpha = .30f), 1f to Color.White.copy(alpha = .60f), start = along(.33f), end = along(.88f))
    return onDrawBehind {
        // The glare: ever wider and fainter.
        for ((width, strength) in listOf(.20f to .035f, .14f to .05f, .09f to .08f, .045f to .13f)) {
            drawPath(blade, colour.copy(alpha = strength), style = Stroke(radius * width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawPath(blade, lit)
        drawLine(core, along(.35f), along(.88f), radius * .012f, StrokeCap.Round)
    }
}

internal fun colourOf(zone: Zone) = when (zone) {
    Zone.COLD -> Ink.cold
    Zone.GOOD -> Ink.good
    Zone.WATCH -> Ink.watch
    Zone.BAD -> Ink.over
    Zone.NONE -> Ink.grey
}
