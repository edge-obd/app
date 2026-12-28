package com.edge.app

import kotlin.math.abs
import kotlin.math.hypot

/** A dial on the page. */
internal class Round(val x: Float, val y: Float, val radius: Float)

/** The middle of a warning, and how large it is drawn. */
internal data class Spot(val x: Float, val y: Float, val scale: Float)

/** How far a box around ([x], [y]) stays away from the round. Below 0: they touch. */
internal fun Round.clear(x: Float, y: Float, wide: Float, high: Float) =
    hypot((abs(x - this.x) - wide / 2).coerceAtLeast(0f), (abs(y - this.y) - high / 2).coerceAtLeast(0f)) - radius

/**
 * Where a warning of [wide] by [high] stands: right below the middle of its [own] dial if it is free there, else in the middle of the gap
 * beside its lower half. It touches none of the [others] and not the edge of the page. Only where there is no room at all it gets smaller.
 * The owner's wish of 2026-12-27. Any unit, as long as it is the same for all.
 */
internal fun spotFor(wide: Float, high: Float, own: Round, others: List<Round>, pageWide: Float, pageHigh: Float): Spot {
    var best = Spot(own.x, own.y + own.radius + high / 2, SMALLEST) to Float.NEGATIVE_INFINITY
    for (step in 0..4) {
        val scale = 1 - (1 - SMALLEST) * step / 4
        val w = wide * scale
        val h = high * scale
        fun free(x: Float, y: Float) = minOf(
            others.minOfOrNull { it.clear(x, y, w, h) } ?: Float.MAX_VALUE, own.clear(x, y, w, h),
            minOf(x - w / 2, pageWide - x - w / 2, pageHigh - y - h / 2) + CLEAR / 2, // The edge of the page is no dial: half as much is enough there.
        )
        val below = own.y + own.radius + CLEAR + h / 2
        if (free(own.x, below) >= CLEAR - .01f) return Spot(own.x, below, scale)
        var y = own.y + own.radius * .4f
        while (y < own.y + own.radius + h) {
            var x = own.x - own.radius * 2
            while (x < own.x + own.radius * 2) {
                if (own.clear(x, y, w, h) < NEAR) free(x, y).let { if (it > best.second) best = Spot(x, y, scale) to it }
                x += 2
            }
            y += 2
        }
        if (best.second >= CLEAR) return best.first
    }
    return best.first
}

private const val SMALLEST = .7f
private const val CLEAR = 6f

/** Further away nobody would know whose it is. */
private const val NEAR = 40f
