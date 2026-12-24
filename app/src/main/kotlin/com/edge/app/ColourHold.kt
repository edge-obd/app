package com.edge.app

/** The colour of a number and the word next to it. NONE: no limit passed. Not proof that all is well, the limits are provisional. */
enum class Level { NONE, WATCH, OVER }

/** Changes colour only after the reading has stayed past a limit, or back inside it, for [holdSeconds]. */
class ColourHold(private val holdSeconds: Double = 5.0, private val maxGapSeconds: Double = 3.0) {
    private val seen = ArrayDeque<Pair<Double, Level>>()
    private var shown = Level.NONE

    /** Give null when the reading is missing. The colour then goes away at once. */
    fun update(now: Double, level: Level?): Level {
        val last = seen.lastOrNull()?.first
        if (level == null || (last != null && (now < last || now - last > maxGapSeconds))) {
            seen.clear()
            shown = Level.NONE
        }
        if (level == null) return shown
        seen.addLast(now to level)
        // Keep one entry from before the hold time, so the whole time is covered.
        while (seen.size > 1 && seen[1].first <= now - holdSeconds) seen.removeFirst()
        if (seen.first().first <= now - holdSeconds) {
            shown = shown.coerceIn(seen.minOf { it.second }, seen.maxOf { it.second })
        }
        return shown
    }
}
