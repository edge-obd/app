package com.edge.app

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.first

/** One place of a number. It goes straight from the old digit to the new one: passing those between them flickered. */
internal class Wheel {
    var digit by mutableIntStateOf(0)
        private set
    var before by mutableIntStateOf(0)
        private set

    /** Up for the next higher digit, the short way round: 9 to 0 is up. */
    var up by mutableStateOf(true)
        private set

    /** 0 the old digit, 1 the new one. */
    val turn = Glide(1f, 8.5f, 0f)

    /** 0 gone, 1 there. A place that is new or no longer needed slides in or out. */
    val there = Glide(0f, 9f, 0f)

    /** A sign or a point. Null for a digit. */
    var mark by mutableStateOf<Char?>(null)

    val still get() = turn.still && there.still

    fun show(c: Char, now: Long) {
        val next = c.digitToIntOrNull()
        if (next != null) {
            if (mark != null || there.at == 0f) {
                digit = next
                turn.jump(1f)
            } else if (next != digit) {
                // Caught half way: the one that is mostly seen is the old one.
                if (turn.at > .5f) before = digit
                up = (next - before).mod(10) <= 5
                digit = next
                turn.jump(if (next == before) 1f else 0f)
                turn.aim(1f, now)
            }
        }
        mark = if (next == null) c else null
        there.aim(1f, now)
    }

    fun frame(now: Long) {
        turn.frame(now)
        there.frame(now)
    }

    fun jump() {
        turn.jump()
        there.jump()
    }
}

/** How much of the new digit is seen. The old one leaves as the new one comes, and both rest at the ends of the way. */
internal fun change(turn: Float): Float = ((turn - .15f) / .7f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** A number as a row of wheels, the last place first. Every wheel comes to rest on the digit the car sent. */
internal class Wheels(text: String) {
    val all = List(8) { Wheel() }

    /** What has no digits, such as the dash, is not rolled. */
    var plain by mutableStateOf<String?>(null)

    val still get() = all.all { it.still }

    init {
        show(text, 0)
        all.forEach { it.jump() }
    }

    fun show(text: String, now: Long) {
        val back = plain != null
        plain = text.takeIf { t -> t.none { it.isDigit() } }
        if (plain != null) return
        val places = text.reversed()
        all.forEachIndexed { i, wheel -> if (i < places.length) wheel.show(places[i], now) else wheel.there.aim(0f, now) }
        if (back) all.forEach { it.jump() }
    }
}

/** A new number at most this often: faster ones could not be read. The latest one always comes. */
private const val PACE = 320_000_000L

/**
 * [text] in the lower middle of a dial, its digits rolling softly to the next number. [said] is for a screen reader. [tall] is its size
 * and [down] how far below the middle it stands, in parts of the radius.
 */
@Composable
internal fun RollingNumber(text: String, said: String, tall: Float = if (text.length > 4) .30f else .35f, down: Float = .37f, ink: Color = Color.White) {
    val measurer = rememberTextMeasurer(16)
    val wheels = remember { Wheels(text) }
    val latest by rememberUpdatedState(text)
    LaunchedEffect(wheels) {
        val quiet = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        var shown = text
        var at = 0L
        while (true) {
            // Asleep while nothing moves and nothing new has come.
            if (wheels.still) snapshotFlow { latest }.first { it != shown }
            withFrameNanos { now ->
                if (latest != shown && now - at >= PACE) {
                    shown = latest
                    at = now
                    wheels.show(shown, now)
                    if (quiet) wheels.all.forEach { it.jump() }
                }
                wheels.all.forEach { it.frame(now) }
            }
        }
    }
    // Without data there is nothing at once, never an old number.
    val dash = text.takeIf { t -> t.none { it.isDigit() } }
    Spacer(Modifier.fillMaxSize().semantics { contentDescription = said }.drawWithCache {
        val radius = size.width / 2
        val style = TextStyle(color = ink, fontSize = (radius * tall).toSp(), fontWeight = FontWeight.SemiBold)
        val glyphs = "0123456789.+-".associateWith { measurer.measure(it.toString(), style) }
        val nought = glyphs.getValue('0')
        val wide = nought.size.width
        val high = nought.size.height * .10f // The owner found .13 too much and .04 too little.
        val bottom = radius * (1 + down) + nought.firstBaseline - nought.size.height / 2f
        onDrawBehind {
            fun put(what: TextLayoutResult, x: Float, up: Float = 0f, strength: Float = 1f) {
                if (strength > .01f) drawText(what, topLeft = Offset(x, bottom - what.firstBaseline - up), alpha = strength.coerceIn(0f, 1f))
            }
            if (dash != null || wheels.plain != null) {
                return@onDrawBehind
            }
            fun width(wheel: Wheel) = wheel.there.at * (wheel.mark?.let { glyphs[it]?.size?.width } ?: wide)
            var x = radius + wheels.all.sumOf { width(it).toDouble() }.toFloat() / 2
            for (wheel in wheels.all) {
                x -= width(wheel)
                val mark = wheel.mark
                if (mark != null) { glyphs[mark]?.let { put(it, x, strength = wheel.there.at) }; continue }
                val turn = wheel.turn.at
                val new = change(turn)
                val way = if (wheel.up) high else -high
                put(glyphs.getValue('0' + wheel.before), x, turn * way, wheel.there.at * (1 - new))
                put(glyphs.getValue('0' + wheel.digit), x, (turn - 1) * way, wheel.there.at * new)
            }
        }
    })
}
