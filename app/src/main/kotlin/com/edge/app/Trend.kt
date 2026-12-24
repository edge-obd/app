package com.edge.app

/**
 * How fast a reading changes, in units per minute: a straight line fitted through the last [windowSeconds].
 * Null until [minSpanSeconds] of data exist, and after a gap. Times are seconds on any steady clock.
 */
class Trend(
    private val windowSeconds: Double = 120.0,
    private val minSpanSeconds: Double = 45.0,
    private val maxGapSeconds: Double = 8.0,
) {
    private val points = ArrayDeque<Pair<Double, Double>>()

    fun add(now: Double, value: Double?) {
        if (value == null) return
        val last = points.lastOrNull()?.first
        if (last != null) {
            if (now < last || now - last > maxGapSeconds) points.clear()
            else if (now - last < 1.0) return
        }
        points.addLast(now to value)
        while (now - points.first().first > windowSeconds) points.removeFirst()
    }

    fun perMinute(now: Double): Double? {
        if (points.isEmpty() || now - points.last().first > maxGapSeconds) return null
        if (points.last().first - points.first().first < minSpanSeconds) return null
        val meanTime = points.sumOf { it.first } / points.size
        val meanValue = points.sumOf { it.second } / points.size
        val spread = points.sumOf { (it.first - meanTime) * (it.first - meanTime) }
        return points.sumOf { (it.first - meanTime) * (it.second - meanValue) } / spread * 60
    }
}
