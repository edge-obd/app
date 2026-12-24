package com.edge.app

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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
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
 */
class Gauge(val from: Double, vararg val bands: Band, val follows: Boolean = false) {
    val to = bands.last().end

    /** Has limits. */
    val zoned = bands.any { it.zone != Zone.NONE }

    /** Where on the dial, 0 to 1. Past the ends the needle stops there. */
    fun fraction(value: Double): Float = ((value - from) / (to - from)).coerceIn(0.0, 1.0).toFloat()

    fun band(value: Double): Band = bands.firstOrNull { value < it.end } ?: bands.last()
}

class Gauges(limits: Limits) {
    val coolant = Gauge(20.0, Band(limits.coolantCold, Zone.COLD), Band(limits.coolantWatch, Zone.GOOD), Band(limits.coolantOver, Zone.WATCH), Band(130.0, Zone.BAD))
    val trans = Gauge(
        20.0, Band(limits.transCold, Zone.COLD), Band(limits.transWatch, Zone.GOOD),
        Band(limits.transOver, Zone.WATCH), Band(130.0, Zone.BAD),
    )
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

    /** In thousands of PSI. No zones: there is no proven limit. The highest in the past drives was 2.94. */
    val rail = Gauge(0.0, Band(4.0, Zone.NONE))

    /** Green is where it goes when it locks. Beyond it the converter slips on purpose: blue. The same at every gear change, so nothing flashes. */
    val slip = Gauge(-200.0, Band(-limits.slipWatch, Zone.COLD), Band(limits.slipWatch, Zone.GOOD), Band(1000.0, Zone.COLD), follows = true)

    /** The same scale once it has slipped for some seconds while it should hold: only then yellow and red. */
    val slipFault = Gauge(-200.0, Band(-limits.slipWatch, Zone.WATCH), Band(limits.slipWatch, Zone.GOOD), Band(limits.slipOver, Zone.WATCH), Band(1000.0, Zone.BAD))

    /** No zones on any of these: nobody gives a limit for this car. */
    val spark = Gauge(-20.0, Band(50.0, Zone.NONE))
    val intake = Gauge(-20.0, Band(80.0, Zone.NONE))
    val gear = Gauge(0.0, Band(5.0, Zone.NONE))
}

private const val START = 135f // Degrees, clockwise from 3 o'clock.
private const val SWEEP = 270f

// All in parts of the outer radius. The numbers stand on a ring around a sunken middle, as in the Edge.
private const val FACE = .97f
private const val WELL = .60f
private const val BAND = .67f
private const val NUMBERS = .818f
private val ICE = Color(0xFF3DBBF2) // The needles of the Edge.
private val PRINT = Color(0xFFECE9E2)

/** Round steps for the numbers on a dial, about six of them, and how many small lines each step is cut into. */
internal fun ticksOf(from: Double, to: Double): Pair<Double, Int> {
    val rough = (to - from) / 7
    val ten = 10.0.pow(floor(log10(rough)))
    val lead = listOf(1.0, 2.0, 5.0, 10.0).first { it * ten >= rough * .999 }
    return if (lead * ten < 1) 1.0 to 1 else lead * ten to if (lead * ten == 1.0) (if (to - from > 4) 2 else 4) else if (lead == 2.0) 4 else 5
}

/**
 * Moves like a pointer with some weight: it starts softly, and comes to rest on [goal] without swinging past it, so it never
 * shows more than the car sent. A new goal on the way does not make it stop or jump. All in parts of the scale.
 * 5 for [quick] is most of the way in 0.4 s, for readings that come twice a second or more. 2 for [slow] is 1 s, for those that
 * come every few seconds: temperatures, counters.
 */
internal class Glide(start: Float, private val quick: Float = 5f, private val slow: Float = 2f) {
    var at by mutableFloatStateOf(start)
        private set
    var goal = start
        private set
    private var speed = 0f
    private var last = 0L
    private var aimed = 0L
    private var pull = quick

    val still get() = at == goal && speed == 0f

    /** A new reading, at [now] in nanoseconds. One that comes seldom is given longer, so the needle does not stop and go. */
    fun aim(to: Float, now: Long) {
        if (to == goal) return
        if (aimed != 0L) pull = (2.5e9f / (now - aimed).coerceAtLeast(1L)).coerceIn(slow, quick)
        aimed = now
        goal = to
    }

    /** [now] in nanoseconds, the time of the picture that is being drawn. */
    fun frame(now: Long) {
        step(if (last == 0L) 1 / 60f else (now - last) / 1e9f)
        last = if (still) 0L else now
    }

    /** The exact answer for any length of time, so a late picture only shows it further on. */
    fun step(seconds: Float) {
        val away = at - goal
        val push = speed + pull * away
        val fade = exp(-pull * seconds)
        at = goal + (away + push * seconds) * fade
        speed = (push - pull * (away + push * seconds)) * fade
        if (abs(at - goal) < .0002f && abs(speed) < .002f) jump()
    }

    fun jump(to: Float = goal) {
        goal = to
        at = to
        speed = 0f
        last = 0L
    }
}

@Composable
private fun rememberGlide(scale: Gauge, goal: Float): Glide {
    // Two gauges with the same scale share the needle, so it does not jump when only the limits change.
    val glide = remember(scale.from, scale.to) { Glide(goal) }
    LaunchedEffect(glide, goal) {
        glide.aim(goal, System.nanoTime())
        // The phone's own setting for people who want no movement.
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) glide.jump()
        while (!glide.still) withFrameNanos(glide::frame)
    }
    return glide
}

/** Where the needle lies without a reading: below the scale, as in a real instrument, so it cannot be taken for a value. */
private const val REST = -.05f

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
fun Dial(title: String, gauge: Gauge, value: Double?, text: String, unit: String, level: Level, judged: Boolean, target: Double?, usual: Usual?, modifier: Modifier) {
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
            Print(gauge, title, unit)
            RollingNumber(text, "$title $text $unit")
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
private fun Modifier.square() = layout { inside, space ->
    val side = minOf(space.maxWidth, space.maxHeight)
    val placed = inside.measure(Constraints.fixed(side, side))
    layout(side, side) { placed.place(0, 0) }
}

@Composable
private fun Body() = Spacer(Modifier.kept().drawWithCache { body() })

@Composable
private fun Glow(on: Boolean, colours: List<Color>) {
    val light = animateFloatAsState(if (on) 1f else 0f, tween(600), label = "glow")
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = light.value }.drawWithCache { glow(colours) })
}

@Composable
private fun Print(gauge: Gauge, title: String, unit: String) {
    val measurer = rememberTextMeasurer(16)
    Spacer(Modifier.kept().drawWithCache { print(gauge, title, unit, measurer) })
}

/** What the car asks for: a pointer of whitish blue chrome on the bar, lying above the dial with a shadow of its own. */
@Composable
private fun TargetMark(mark: Glide) {
    // Drawn anew only when the reflection has moved enough to see it, every 1.5 degrees. Turning alone costs nothing.
    val seen by remember(mark) { derivedStateOf { (mark.at * GLINTS).roundToInt() } }
    Spacer(Modifier.fillMaxSize().graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        rotationZ = START + SWEEP * mark.at
        translationX = size.width * .009f
        translationY = size.width * .016f
    }.drawWithCache {
        val shapes = listOf(.034f, .017f, 0f).map { outline(size.width / 2, TARGET, it) }
        onDrawBehind { for (shape in shapes) drawPath(shape, Color.Black.copy(alpha = .34f)) }
    })
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; rotationZ = START + SWEEP * mark.at }.drawWithCache {
        val radius = size.width / 2
        val shape = outline(radius, TARGET)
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
            val spot = Offset(radius * (1.61f + .10f * cos(turned)), radius + slide * .7f)
            val glint = Brush.radialGradient(listOf(Color.White.copy(alpha = .95f), Color.White.copy(alpha = 0f)), spot, radius * .055f)
            drawPath(shape, Color(0xFFCFE8FF).copy(alpha = .22f), style = Stroke(radius * .07f, join = StrokeJoin.Round))
            drawPath(shape, Color(0xFF0B1118), style = Stroke(radius * .028f, join = StrokeJoin.Round))
            drawPath(shape, chrome)
            drawPath(shape, glint)
            drawPath(shape, Color.White.copy(alpha = .85f), style = Stroke(radius * .007f, join = StrokeJoin.Round))
        }
    })
}

/** Turned as a whole by the graphics chip, as finished pictures: drawing the soft light anew each time is far too slow for the phone. */
@Composable
private fun Needle(hand: Glide) {
    // The light stays above, so the shadow always falls down and to the right.
    Spacer(Modifier.fillMaxSize().graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        rotationZ = START + SWEEP * hand.at
        translationX = size.width * .012f
        translationY = size.width * .024f
    }.drawWithCache { shadow() })
    Spacer(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; rotationZ = START + SWEEP * hand.at }.drawWithCache { needle() })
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

/** The zone the needle is in lights up as a whole. */
@Composable
private fun LitZone(gauge: Gauge, hand: Glide) {
    val here by remember(gauge, hand) { derivedStateOf { gauge.bandAt(hand.at) } }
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
private fun FollowingLight(gauge: Gauge, hand: Glide) {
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
private fun LightBar(gauge: Gauge, coloured: Boolean, usual: Usual?, hand: Glide) {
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
    val past by remember(gauge, hand, coloured) { derivedStateOf { coloured && gauge.pastLimit(hand.at) } }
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

private val WATCH_GLOW = listOf(Color(0xFF9A5B00), Color(0xFF5C3500), Color(0xFF120B02))
private val OVER_GLOW = listOf(Color(0xFFB80000), Color(0xFF700000), Color(0xFF140202))

/** The thin pale rim, the black ring, and the sunken middle with its mesh. */
private fun CacheDrawScope.body(): DrawResult {
    val radius = size.width / 2
    val middle = Offset(radius, radius)
    val ring = Brush.linearGradient(
        0f to Color(0xFF2A2F35), .4f to Color(0xFF16191C), .7f to Color(0xFF0D0F11), 1f to Color(0xFF1B1F23),
        start = Offset(radius * 1.7f, radius * .3f), end = Offset(radius * .3f, radius * 1.7f),
    )
    val rim = Brush.linearGradient(listOf(Color(0xFF8D959C), Color(0xFF5A6066), Color(0xFF3B4046)), Offset(radius, 0f), Offset(radius, 2 * radius))
    val hollow = Brush.radialGradient(.45f to Color.Black.copy(alpha = .6f), 1f to Color.Transparent, center = middle, radius = radius * .24f)
    return onDrawBehind {
        drawCircle(Color(0xFF08090A), radius)
        drawCircle(ring, radius * FACE)
        drawCircle(GRAIN, radius * FACE)
        drawCircle(rim, radius * .982f, style = Stroke(radius * .011f)) // Thin and matt, as the owner asked: the face counts, not the ring.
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

/** What is printed on the face, and the shade of the edge above it and of the step down to the middle. */
private fun CacheDrawScope.print(gauge: Gauge, title: String, unit: String, measurer: TextMeasurer): DrawResult {
    val radius = size.width / 2
    fun style(part: Float, weight: FontWeight, colour: Color = PRINT) = TextStyle(color = colour, fontSize = (radius * part).toSp(), fontWeight = weight)
    val large = style(.165f, FontWeight.SemiBold)
    val long = style(.135f, FontWeight.SemiBold)
    // The needle passes in front, and lets them through.
    val name = measurer.measure(title, style(if (title.length > 11) .105f else .125f, FontWeight.Medium), softWrap = false, maxLines = 1)
    val below = measurer.measure(unit, style(.125f, FontWeight.Normal, Ink.grey), softWrap = false, maxLines = 1)
    val shade = Brush.radialGradient(
        0f to Color.Transparent, .84f to Color.Transparent, .95f to Color.Black.copy(alpha = .20f), 1f to Color.Black.copy(alpha = .55f),
        center = Offset(radius, radius * 1.04f), radius = radius * 1.03f,
    )
    val step = Brush.radialGradient(
        0f to Color.Transparent, .82f to Color.Transparent, 1f to Color.Black.copy(alpha = .50f),
        center = Offset(radius, radius * 1.03f), radius = radius * (WELL + .03f),
    )
    val lip = Brush.verticalGradient(listOf(Color.Black.copy(alpha = .7f), Color.White.copy(alpha = .16f)), radius * (1 - WELL), radius * (1 + WELL))
    val (apart, parts) = ticksOf(gauge.from, gauge.to)
    val marks = (ceil(gauge.from / apart * parts - 1e-6).toInt()..floor(gauge.to / apart * parts + 1e-6).toInt()).map { n ->
        val number = n * apart / parts
        // Long numbers would run into each other.
        Triple(gauge.fraction(number), parts % 2 == 0 && n.mod(parts) == parts / 2, if (n % parts == 0) show(if (gauge.to >= 5000) number / 1000 else number).let { measurer.measure(it, if (it.length > 3) long else large) } else null)
    }
    return onDrawBehind {
        drawCircle(step, radius * WELL)
        drawCircle(lip, radius * WELL, style = Stroke(radius * .010f))
        for ((spot, half, text) in marks) {
            // Half way between the numbers a short one at the rim, as in the Edge.
            drawLine(PRINT.copy(alpha = if (text != null) 1f else .65f), at(spot, radius * WELL), at(spot, radius * if (text != null) .69f else .662f), radius * if (text != null) .024f else .011f)
            if (half) drawLine(PRINT.copy(alpha = .75f), at(spot, radius * .925f), at(spot, radius * .965f), radius * .012f)
            if (text != null) drawText(text, topLeft = at(spot, radius * NUMBERS) - Offset(text.size.width / 2f, text.size.height / 2f))
        }
        fun middle(text: TextLayoutResult, down: Float) = drawText(text, topLeft = Offset(radius - text.size.width / 2f, radius * (1 + down) - text.size.height / 2f))
        middle(name, -.43f)
        middle(below, .77f)
        drawCircle(shade, radius * FACE)
    }
}

/** The needle and its holder are drawn pointing to the right. Points are in parts of the radius, above the middle line; below is the same. */
private fun outline(radius: Float, points: Array<out Pair<Float, Float>>, wider: Float = 0f) = Path().apply {
    fun spot(along: Float, across: Float) = Offset(radius * (1 + along), radius * (1 + across))
    points.forEachIndexed { i, (along, across) -> spot(along, -across - wider).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
    points.reversed().forEach { (along, across) -> spot(along, across + wider).let { lineTo(it.x, it.y) } }
    close()
}

private val HOLDER = arrayOf(-.15f to .036f, -.13f to .046f, .20f to .058f, .29f to .052f, .37f to .016f)
private val BLADE = arrayOf(.27f to .020f, .345f to .050f, .60f to .027f, .895f to .006f)
/** Where the light on the chrome comes from, in the degrees of the dial: 270 is straight up. */
private const val LIGHT = 250f
private const val GLINTS = 180

/** Its point is on the inner edge of the bar. */
private val TARGET = arrayOf(.50f to .008f, .60f to .050f, .72f to .062f)
private val SLOT = arrayOf(-.09f to .017f, .20f to .026f, .30f to .022f)

private fun CacheDrawScope.shadow(): DrawResult {
    // Three widths on top of each other make a soft edge.
    val shapes = listOf(.024f, .012f, 0f).flatMap { wider -> listOf(outline(size.width / 2, HOLDER, wider) to .20f, outline(size.width / 2, BLADE, wider) to .10f) }
    return onDrawBehind { for ((shape, dark) in shapes) drawPath(shape, Color.Black.copy(alpha = dark)) }
}

/** A blade of lit blue plastic that lets the numbers behind it through, held by dull metal. */
private fun CacheDrawScope.needle(): DrawResult {
    val radius = size.width / 2
    val blade = outline(radius, BLADE)
    val holder = outline(radius, HOLDER)
    val slot = outline(radius, SLOT)
    val along = { part: Float -> Offset(radius * (1 + part), radius) }
    val lit = Brush.linearGradient(
        0f to Color(0xFF8ADCFF).copy(alpha = .95f), .25f to ICE.copy(alpha = .82f), .75f to ICE.copy(alpha = .66f), 1f to Color(0xFFA5E6FF).copy(alpha = .85f),
        start = along(.27f), end = along(.895f),
    )
    val metal = Brush.verticalGradient(listOf(Color(0xFFB4BAC0), Color(0xFF7D848B), Color(0xFF4A4F55)), radius * .942f, radius * 1.058f)
    val core = Brush.linearGradient(0f to Color.White.copy(alpha = .75f), .6f to Color.White.copy(alpha = .30f), 1f to Color.White.copy(alpha = .60f), start = along(.33f), end = along(.88f))
    return onDrawBehind {
        // The glare: ever wider and fainter.
        for ((width, strength) in listOf(.20f to .035f, .14f to .05f, .09f to .08f, .045f to .13f)) {
            drawPath(blade, ICE.copy(alpha = strength), style = Stroke(radius * width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawPath(blade, lit)
        drawLine(core, along(.35f), along(.88f), radius * .012f, StrokeCap.Round)
        drawPath(holder, Color(0xFF101214), style = Stroke(radius * .014f, join = StrokeJoin.Round))
        drawPath(holder, metal)
        drawPath(slot, Color(0xFF15181B))
        drawPath(slot, ICE.copy(alpha = .75f))
        drawLine(Color.White.copy(alpha = .35f), along(-.07f), along(.28f), radius * .010f, StrokeCap.Round)
    }
}

internal fun colourOf(zone: Zone) = when (zone) {
    Zone.COLD -> Ink.cold
    Zone.GOOD -> Ink.good
    Zone.WATCH -> Ink.watch
    Zone.BAD -> Ink.over
    Zone.NONE -> Ink.grey
}
