package com.edge.app

/** The colour of a number and the word next to it. NONE: no limit passed. Not proof that all is well, the limits are provisional. */
enum class Level { NONE, WATCH, OVER }

/**
 * For a reading that swings past its limits all the time without anything being wrong: it has to stay past the first one for [watch] seconds
 * and past the second for [over] seconds, but only needs 5 to come back.
 */
class SlowHold(watch: Double, over: Double) {
    private class Step(val from: Level, val seconds: Double) {
        var slow = ColourHold(seconds)
        val quick = ColourHold()
        var on = false
    }

    private val steps = listOf(Step(Level.WATCH, watch), Step(Level.OVER, over))

    fun update(now: Double, level: Level?): Level {
        for (step in steps) {
            val past = level?.let { if (it >= step.from) step.from else Level.NONE }
            val long = step.slow.update(now, past) != Level.NONE
            val lately = step.quick.update(now, past) != Level.NONE
            if (step.on && !lately) step.slow = ColourHold(step.seconds) // The long wait begins anew, or it would come right back.
            step.on = if (step.on) lately else long
        }
        return steps.lastOrNull { it.on }?.from ?: Level.NONE
    }
}

/** Changes colour only after the reading has stayed past a limit, or back inside it, for [holdSeconds]. With [clearsAtOnce] a good reading ends the warning right away: "LOW" beside 14 V is wrong. */
class ColourHold(private val holdSeconds: Double = 5.0, private val maxGapSeconds: Double = 3.0, private val bridges: Boolean = false, private val clearsAtOnce: Boolean = false) {
    private val seen = ArrayDeque<Pair<Double, Level>>()
    private var shown = Level.NONE

    /** Give null when the reading is missing. The colour then goes away at once, or with [bridges] only after the longest gap. */
    fun update(now: Double, level: Level?): Level {
        val last = seen.lastOrNull()?.first
        if (bridges && level == null && last != null && now - last in 0.0..maxGapSeconds) return shown
        if (level == null || clearsAtOnce && level == Level.NONE || (last != null && (now < last || now - last > maxGapSeconds))) {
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
