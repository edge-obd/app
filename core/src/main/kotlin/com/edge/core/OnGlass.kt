package com.edge.core

import kotlin.math.abs

/** A gauge on the glass of the phone, whichever way that is held: its middle and its size, and by how many degrees it is turned to the right. */
data class OnGlass(val x: Float, val y: Float, val size: Float, val angle: Float)

/** How a gauge has to be drawn so that it seems to stand elsewhere than where the page has it. */
data class Shift(val x: Float, val y: Float, val scale: Float, val angle: Float) {
    companion object { val NONE = Shift(0f, 0f, 1f, 0f) }
}

/**
 * A page [wide] by [high] on a phone that was turned to the left by [turn] quarters. What is level on it is turned to the right on the glass.
 * Free of Android, so that another system can use it.
 */
data class TurnedPage(val turn: Int, val wide: Float, val high: Float) {
    /** The size of the glass with the phone upright. It is the same for every page of the phone. */
    val glass get() = if (turn % 2 == 0) wide to high else high to wide

    fun toGlass(x: Float, y: Float) = when (turn) {
        1 -> high - y to x
        2 -> wide - x to high - y
        3 -> y to wide - x
        else -> x to y
    }

    fun fromGlass(x: Float, y: Float) = when (turn) {
        1 -> y to high - x
        2 -> wide - x to high - y
        3 -> wide - y to x
        else -> x to y
    }

    /** A gauge that stands level on this page, with its middle at [x] and [y]. */
    fun level(x: Float, y: Float, size: Float) = toGlass(x, y).let { (gx, gy) -> OnGlass(gx, gy, size, 90f * turn) }

    /** What makes a gauge that this page has at [rest] look as if it stood at [seen]. */
    fun shift(rest: OnGlass, seen: OnGlass): Shift {
        val (x, y) = fromGlass(rest.x, rest.y)
        val (atX, atY) = fromGlass(seen.x, seen.y)
        return Shift(atX - x, atY - y, if (rest.size > 0 && seen.size > 0) seen.size / rest.size else 1f, shortWay(rest.angle, seen.angle))
    }
}

/** From one angle to the other by no more than half a turn. */
fun shortWay(from: Float, to: Float): Float = ((to - from) % 360f + 540f) % 360f - 180f

/** Between two places, [part] of the way. */
fun between(from: OnGlass, to: OnGlass, part: Float): OnGlass {
    fun mix(a: Float, b: Float) = a + (b - a) * part
    val turned = shortWay(from.angle, to.angle).let { if (abs(it) < .01f) 0f else it }
    return OnGlass(mix(from.x, to.x), mix(from.y, to.y), mix(from.size, to.size), from.angle + turned * part)
}
