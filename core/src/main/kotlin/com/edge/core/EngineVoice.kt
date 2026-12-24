package com.edge.core

import java.io.File
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** What the engine did over a trip. [boost] is pressure above the outside air, in kPa. */
class EngineLog(private val at: DoubleArray, private val rpm: DoubleArray, private val load: DoubleArray, private val boost: DoubleArray) {
    data class Now(val rpm: Double, val load: Double, val boost: Double)

    /** Between two rows it goes straight from one to the other. Silent where nothing was read. */
    fun now(time: Double): Now {
        val found = at.binarySearch(time)
        if (found >= 0) return Now(rpm[found], load[found], boost[found])
        val next = -found - 1
        if (next == 0 || next == at.size) return SILENT
        val last = next - 1
        val gap = at[next] - at[last]
        if (gap > GAP_S) return SILENT
        val part = if (gap > 0) (time - at[last]) / gap else 0.0
        fun between(of: DoubleArray) = of[last] + (of[next] - of[last]) * part
        return Now(between(rpm), between(load), between(boost))
    }

    companion object {
        private const val GAP_S = 6.0
        val SILENT = Now(0.0, 0.0, 0.0)

        /** Null when the trip has no engine speed. */
        fun of(csv: File): EngineLog? = csv.bufferedReader().use { reader ->
            val header = reader.readLine()?.split(",") ?: throw IOException("The trip is empty.")
            val rpmAt = header.indexOf("RPM").takeIf { it > 0 } ?: return null
            val loadAt = header.indexOf("LOAD (%)")
            val mapAt = header.indexOf("MAP (kPa)")
            val airAt = header.indexOf("BARO (kPa)")
            val rows = ArrayList<DoubleArray>()
            var air = 100.0
            while (true) {
                val cells = (reader.readLine() ?: break).split(",")
                if (cells.size != header.size) continue
                val time = cells[0].toDoubleOrNull() ?: continue
                val turns = cells[rpmAt].toDoubleOrNull() ?: continue
                cells.getOrNull(airAt)?.toDoubleOrNull()?.let { air = it }
                val over = cells.getOrNull(mapAt)?.toDoubleOrNull()?.let { maxOf(0.0, it - air) } ?: 0.0
                rows += doubleArrayOf(time, turns, cells.getOrNull(loadAt)?.toDoubleOrNull() ?: 30.0, over)
            }
            if (rows.isEmpty()) return null
            fun column(i: Int) = DoubleArray(rows.size) { rows[it][i] }
            EngineLog(column(0), column(1), column(2), column(3))
        }
    }
}

/**
 * Makes a sound from engine speed, load and boost. MADE UP: it follows the numbers, it is not how this engine sounds.
 * Each firing gives one pulse, as in a real exhaust. Three resonances turn the pulses into a tone that a phone can play.
 */
class EngineVoice(private val cylinders: Int = 4, val rate: Int = 22_050) {
    private class Resonance(hz: Double, width: Double, private val gain: Double, rate: Int) {
        private val fade = exp(-PI * width / rate)
        private val a = 2 * fade * cos(2 * PI * hz / rate)
        private val b = fade * fade
        private val scale = sin(2 * PI * hz / rate)
        private var one = 0.0
        private var two = 0.0
        fun next(push: Double): Double {
            val out = push * scale + a * one - b * two
            two = one
            one = out
            return out * gain
        }
    }

    private val pipe = listOf(Resonance(95.0, 45.0, 1.0, rate), Resonance(260.0, 110.0, .9, rate), Resonance(640.0, 260.0, .55, rate))
    private val uneven = doubleArrayOf(1.0, .9, .96, .87, .98, .92) // No two cylinders are alike.
    private val hiss = Random(1)
    private var turn = 0.0 // Up to the next firing.
    private var cylinder = 0
    private var whistle = 0.0
    private var soft = 0.0
    private var before = EngineLog.SILENT

    /** How often a cylinder has fired so far. */
    var firings = 0L
        private set

    /** The next stretch of sound. The engine goes evenly from where it was to [now], so that nothing clicks. */
    fun fill(out: ShortArray, now: EngineLog.Now) {
        val from = before
        before = now
        for (i in out.indices) {
            val part = (i + 1.0) / out.size
            val rpm = from.rpm + (now.rpm - from.rpm) * part
            val load = ((from.load + (now.load - from.load) * part) / 100).coerceIn(0.0, 1.0)
            val boost = ((from.boost + (now.boost - from.boost) * part) / 120).coerceIn(0.0, 1.0)
            val on = ((rpm - 250) / 250).coerceIn(0.0, 1.0) // Fades while the engine starts and stops.
            var push = 0.0
            turn += rpm.coerceIn(0.0, 9000.0) / 60 * cylinders / 2 / rate
            if (turn >= 1) {
                turn -= 1
                firings++
                cylinder = (cylinder + 1) % cylinders
                push = (4.5 + 11 * load) * uneven[cylinder % uneven.size]
            }
            val noise = hiss.nextDouble() * 2 - 1
            soft += (noise - soft) * .25
            push += soft * (.12 + .9 * load) * (rpm / 6000)
            val exhaust = pipe.sumOf { it.next(push * on) }
            whistle = (whistle + (1800 + 3200 * boost) / rate) % 1.0
            val turbo = sin(2 * PI * whistle) * .05 * boost * on
            out[i] = (tanh(exhaust * .1 + turbo) * 30_000).toInt().toShort()
        }
    }
}
