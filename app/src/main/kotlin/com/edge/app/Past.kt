package com.edge.app

/** A short stretch of the drive on a ring: how hard engine and transmission worked (0 to 100), how warm everything was (0 cold, 1 working temperature), what was missed and whether that was many in one cylinder, the battery. */
data class RingPart(val load: Double? = null, val warmth: Double? = null, val misses: Int = 0, val volts: Double? = null, val voltsLow: Boolean = false, val gathered: Boolean = false)

/**
 * The last [seconds] in [PARTS] equal parts, for the rings of the small dials. Oldest first. It fills up from the beginning of the trip, and once it
 * is full the oldest goes. A part without any reading stays null: a gap in the recording is a gap on the ring.
 */
internal class Past(seconds: Double = SECONDS) {
    private val step = seconds / PARTS
    private val done = ArrayDeque<RingPart?>()
    private var began: Double? = null
    private var part = 0L
    private var loads = Mean()
    private var volts = Mean()
    private var warmth: Double? = null
    private var misses = 0
    private var gathered = false
    private var low = false
    private var heard = false
    private var counted: Double? = null

    fun add(now: Double, load: Double?, warmth: Double?, missesSoFar: Double?, volts: Double?, voltsLow: Boolean, missesGather: Boolean = false): List<RingPart?> {
        val start = began ?: now.also { began = it }
        val at = ((now - start) / step).toLong().coerceAtLeast(part)
        if (at > part) {
            close()
            // Nothing can be further back than the whole ring.
            repeat((at - part - 1).coerceAtMost(PARTS.toLong()).toInt()) { done.addLast(null) }
            while (done.size > PARTS - 1) done.removeFirst()
            part = at
        }
        load?.let { loads.add(it) }
        volts?.let { this.volts.add(it) }
        warmth?.let { this.warmth = it }
        if (load != null || volts != null || warmth != null) heard = true
        low = low || voltsLow
        if (missesSoFar != null) {
            // The car may still hold the count of the drive before, so the first one only is where it begins. A lower one: the car began anew.
            counted?.let { misses += (if (missesSoFar < it) missesSoFar else missesSoFar - it).toInt() }
            counted = missesSoFar
        }
        // The cylinder is told a moment after the total, so the part before may be the one they belong to.
        if (missesGather && !gathered && misses == 0) done.lastOrNull()?.takeIf { it.misses > 0 }?.let { done[done.lastIndex] = it.copy(gathered = true) }
        gathered = missesGather
        return done + moment()
    }

    private fun moment() = if (heard) RingPart(loads.value, warmth, misses, volts.value, low, gathered && misses > 0) else null

    private fun close() {
        done.addLast(moment())
        loads = Mean(); volts = Mean(); misses = 0; low = false; heard = false
    }

    private class Mean {
        private var sum = 0.0
        private var count = 0
        val value: Double? get() = if (count == 0) null else sum / count
        fun add(one: Double) { sum += one; count++ }
    }

    companion object {
        const val PARTS = 90
        const val SECONDS = 30 * 60.0

        /** The demo is a drive of four minutes that begins anew. On the ring of a real trip it would stay a short stub. */
        const val DEMO_SECONDS = 4 * 60.0
    }
}
