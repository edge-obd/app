package com.edge.app

/**
 * Seconds from the engine asking for boost until it has it. Pressures are kPa above outside air.
 * Works only from a target the car reports. Without one it never gives a time.
 * It sees a few values a second, so a time is good to a few tenths.
 */
class BoostTimer(
    private val minTarget: Double = 20.0,
    private val tolerance: Double = 7.0,
    private val maxGapSeconds: Double = 2.0,
) {
    private var started: Double? = null
    private var last: Double? = null

    /** The most recent completed rise, or null when there has been none. */
    var lastSeconds: Double? = null
        private set

    /** Completed rises so far. Two in a row can take equally long, so [lastSeconds] alone does not show a new one. */
    var count = 0
        private set

    fun add(now: Double, actual: Double?, target: Double?) {
        val gap = last?.let { now < it || now - it > maxGapSeconds } ?: false
        last = now
        if (actual == null || target == null || target < minTarget) {
            started = null // Driver lifted, or data is missing. An unfinished rise has no time.
            return
        }
        if (gap) started = null
        val begun = started
        if (actual < target - tolerance) {
            if (begun == null) started = now
        } else if (begun != null) {
            lastSeconds = now - begun
            count++
            started = null
        }
    }
}
