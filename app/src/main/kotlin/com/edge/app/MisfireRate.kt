package com.edge.app

/**
 * How near each cylinder is to the point where a car switches its engine light on.
 *
 * MEASURED: the owner's Edge gives its own limit in its self-tests (monitor A1 to A5, test 81): 0.94 % of the firings, the same on three days
 * of December 2026. The rule behind it looks at 1000 turns of the engine at a time. On four cylinders those are 2000 firings, so 19 misfires.
 * ASSUMED for the other cars: the same share.
 *
 * Yellow is the owner's wish of 2026-12-29: a few that are far apart are normal, those that gather are not. MEASURED on 22 drives of the Edge, 412,000 turns:
 * 56 misfires, most of them alone. One cylinder never had more than 3 within 1000 turns, and those 3 only once.
 */
internal class MisfireRate(private val cylinders: Int, private val stays: Double = STAYS) {
    private val seen = List(cylinders) { ArrayDeque<Pair<Double, Double>>() } // Turns of the engine and the count from then on.
    private val watchAt = arrayOfNulls<Double>(cylinders)
    private val overAt = arrayOfNulls<Double>(cylinders)
    private var turns = 0.0
    private var heard: Double? = null

    private val limit = cylinders * TURNS / 2 * LAMP

    /** [counts] are the car's own numbers, cylinder 1 first, null where nothing was read. [now] in seconds. */
    fun add(now: Double, rpm: Double?, counts: List<Double?>): List<Level> {
        heard?.let { if (rpm != null) turns += rpm / 60 * (now - it).coerceIn(0.0, 5.0) }
        heard = now
        return List(cylinders) { i ->
            val recent = recent(seen[i], counts.getOrNull(i))
            if (recent >= limit) overAt[i] = now
            if (recent >= GATHERED) watchAt[i] = now
            if (lately(overAt[i], now)) Level.OVER else if (lately(watchAt[i], now)) Level.WATCH else Level.NONE
        }
    }

    /** Misfires within the last 1000 turns. What the car had counted before the first reading is not among them. */
    private fun recent(seen: ArrayDeque<Pair<Double, Double>>, count: Double?): Double {
        if (count != null) {
            val last = seen.lastOrNull()?.second
            if (last != null && count < last) { seen.clear(); seen.addLast(turns to 0.0) } // The car began a new drive.
            if (seen.lastOrNull()?.second != count) seen.addLast(turns to count)
        }
        while (seen.size > 1 && seen[1].first <= turns - TURNS) seen.removeFirst()
        return if (seen.isEmpty()) 0.0 else seen.last().second - seen.first().second
    }

    private fun lately(at: Double?, now: Double) = at != null && now - at <= stays

    companion object {
        private const val TURNS = 1000.0
        private const val LAMP = .0094

        /** So many of one cylinder within [TURNS] are no longer chance. */
        const val GATHERED = 3

        /** A burst of misfires is over in a moment, and nobody looks at the phone just then. */
        const val STAYS = 300.0

        /** The demo shows the next thing by then. */
        const val DEMO_STAYS = 25.0
    }
}
