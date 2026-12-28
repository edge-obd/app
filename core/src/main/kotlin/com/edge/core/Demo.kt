package com.edge.core

import java.io.IOException
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

/*
 * SIMULATED. Nothing here comes from a car. The numbers are made up to look plausible, so the
 * screens can be tried without one. They say nothing about how this Edge behaves.
 *
 * Trips recorded from this must not be mixed with real ones: give the engine another folder.
 * The simulated adapter calls itself SIMULATED, and that name is saved in each trip's .json.
 */

/** How much faster the demo's clock runs than a real one. Three times was tried on 2026-12-27: the needles hurried, so it is a real drive's speed again. */
const val DEMO_SPEED = 1.0

/** A SIMULATED adapter and car for the demo: one drive again and again, see [DemoDrive]. */
fun simulatedOpener(car: CarProfile = Cars.EDGE): LinkOpener = SimulatedOpener(car, DEMO_SPEED)

internal class SimulatedOpener(private val car: CarProfile, val speed: Double) : LinkOpener {
    private val origin = System.nanoTime()
    override fun open(baud: Int) = SimulatedLink({ (System.nanoTime() - origin) / 1e9 * speed }, { Thread.sleep((it / speed * 1000).toLong()) }, car, touring = true)
}

/** What an adapter with response headers on prints for one reply of the engine computer. */
internal fun frames(data: IntArray): List<String> {
    fun hex(bytes: List<Int>) = bytes.joinToString("") { it.toString(16).uppercase().padStart(2, '0') }
    if (data.size <= 7) return listOf("7E8" + hex(listOf(data.size) + data.toList()))
    val first = listOf(0x10 or (data.size shr 8), data.size and 255) + data.take(6)
    val rest = data.drop(6).chunked(7).mapIndexed { i, piece -> listOf(0x20 or ((i + 1) and 15)) + piece }
    return (listOf(first) + rest).map { "7E8" + hex(it) }
}

/** The PIDs asked for in one Mode 01 request, without the reply count that may follow them. */
internal fun requestedPids(command: String): List<Int> =
    command.drop(2).chunked(2).filter { it.length == 2 }.map { it.toInt(16) }

/** Which PIDs of a support page are answered, as the four bytes the car would send. */
internal fun supportPage(page: Int, supported: Collection<Int>): IntArray {
    var bits = 0L
    for (pid in supported) if (pid in page + 1..page + 32) bits = bits or (1L shl (32 - (pid - page)))
    if (supported.any { it > page + 32 }) bits = bits or 1L // The next page has something too.
    return bytesOf(bits, 4)
}

internal fun bytesOf(value: Long, size: Int): IntArray =
    IntArray(size) { ((value shr (8 * (size - 1 - it))) and 255L).toInt() }

/** SIMULATED adapter: warm-up from cold, and a drive that repeats every 3 minutes, or a [DemoDrive]. Time and waiting are passed in so tests can run it fast. */
internal class SimulatedLink(private val now: () -> Double, private val sleep: (Double) -> Unit, private val car: CarProfile = Cars.EDGE, private val touring: Boolean = false) : SerialLink {
    private var reply: ByteArray? = null
    private var closed = false

    // This Edge does not answer these four, so the simulated one does not either.
    private val silent = setOf("0170", "016D", "015C", "0162")
    private val wire = car.ways[0].wire
    private val secondBank = car.cylinders == 6 && wire is CanWire
    // SIMULATED: a small engine without an air flow meter and with one bank of cylinders. The V6 of the EcoBoost family tell the fuel trims of both.
    private val oneBank = setOf("0110", "0118", "0119") + (if (secondBank) emptySet<String>() else setOf("0108", "0109")) + setOf("0124", "010A", "015B", "015E") + setOf("01BB", "01FC", "01FD", "01FE")
    private val drive = if (touring) DemoDrive(car, troubles = true) else null
    private val pids = car.keys.filter { it !in silent && it !in oneBank }.associateBy { it.substring(2).toInt(16) }

    override fun write(bytes: ByteArray) {
        if (closed) throw IOException("Simulated link is closed")
        val command = String(bytes, Charsets.US_ASCII).trim()
        reply = (answer(command).joinToString("\r\n") + "\r\n>").toByteArray(Charsets.US_ASCII)
    }

    override fun read(timeoutMs: Int): ByteArray {
        if (closed) throw IOException("Simulated link is closed")
        val waiting = reply
        reply = null
        sleep(if (waiting == null) timeoutMs / 1000.0 else REPLY_S)
        return waiting ?: ByteArray(0)
    }

    override fun discardInput() {
        reply = null
    }

    override fun close() {
        closed = true
    }

    private fun answer(command: String): List<String> {
        if (command == "ATI") return listOf("ELM327 v1.4 SIMULATED")
        if (command == "ATRV") return listOf("14.2V")
        if (command.startsWith("AT")) return listOf("OK")
        if (command == LAMP) return say(intArrayOf(0x41, 1, 0x81, 7, 0x65, 4)) // One code stored, warning light on, vapor check not finished.
        if (command == LAMP_KM) return say(intArrayOf(0x41, 0x21, 0, 87))
        if (command == WARM_UPS) return say(intArrayOf(0x41, 0x30, 41))
        if (command == CLEARED) return say(intArrayOf(0x41, 0x31, 0x04, 0xD2)) // 1234 km.
        if (command in car.codeRequests) return codes(command)
        if (command.startsWith("02")) return saved(command)
        if (command.startsWith("06")) return tests(command)
        val time = now()
        val values = drive?.at(time) ?: simulatedValues(time).let { if (car.ownPages.isEmpty()) it else it + toyotaValues(it) }
        car.ownPages[command]?.let { size -> return say(intArrayOf(0x41, requestedPids(command)[0]) + ownPage(requestedPids(command)[0], size)) }
        if (command.startsWith("22")) {
            val key = command.take(6) // A seventh digit is only for the adapter.
            val spec = car.own[key] ?: return listOf("7E8037F2231")
            val code = key.substring(2).toInt(16)
            return say(intArrayOf(0x62, code shr 8, code and 255) + encode(values.getValue(key), spec.scale, spec.offset, spec.used, spec.signed).copyOf(spec.size))
        }
        if (!command.startsWith("01")) return listOf("?")
        val asked = requestedPids(command)
        if (asked.isEmpty()) return listOf("?")
        if (asked[0] % 32 == 0) return say(intArrayOf(0x41, asked[0]) + supportPage(asked[0], pids.keys.filter { it < 0x80 } + ON_REQUEST.keys.map { it.substring(2).toInt(16) }))
        var data = intArrayOf(0x41)
        for (pid in asked) {
            val key = pids[pid] ?: continue
            val spec = STANDARD.getValue(key)
            val used = encode(values.getValue(key), spec.scale, spec.offset, spec.used, spec.signed)
            data = data + intArrayOf(pid) + used.copyOf(spec.size)
        }
        return if (data.size == 1) listOf("NO DATA") else say(data)
    }

    /** As recorded on a Yaris: each page ends with a mark for the next one. */
    private fun ownPage(page: Int, size: Int): IntArray {
        var bits = 0L
        for (pid in pids.keys) if (pid in page + 1..page + 8 * size) bits = bits or (1L shl (8 * size - (pid - page)))
        if (pids.keys.any { it > page + 8 * size }) bits = bits or 1L
        return bytesOf(bits, size)
    }

    /** SIMULATED codes: a very small vapor leak is stored, a lean mixture is pending, nothing is permanent. */
    private fun codes(mode: String): List<String> {
        val found = mapOf("03" to intArrayOf(4, 0x56), "07" to intArrayOf(1, 0x71)).getOrDefault(mode, IntArray(0))
        val head = intArrayOf(0x40 or mode.toInt(16))
        return say(if (wire is CanWire) head + intArrayOf(found.size / 2) + found else head + found.copyOf(6))
    }

    /** SIMULATED: saved when the vapor leak was stored, in a gentle cruise. */
    private fun saved(command: String): List<String> {
        val pid = command.substring(2, 4).toInt(16)
        val head = intArrayOf(0x42, pid, 0)
        if (command == SAVED_CODE) return say(head + intArrayOf(4, 0x56))
        val have = car.saved.map { it.substring(2, 4).toInt(16) }.filter { (if (wire is CanWire) it != 0x09 || secondBank else it != 0x09 && it != 0x23 && it != 0x44) }
        if (command in SAVED_PAGES) return say(head + supportPage(pid, have))
        if (pid !in have) return listOf("NO DATA")
        val id = "01" + command.substring(2, 4)
        val spec = STANDARD.getValue(id)
        val value = if (id == "011F") 1260.0 else simulatedValues(1160.0).getValue(id)
        return say(head + encode(value, spec.scale, spec.offset, spec.used, false).copyOf(spec.size))
    }

    /** SIMULATED results: cylinder 2 misfired a few times, the small leak test failed, one test has not run. */
    private fun tests(command: String): List<String> {
        val monitor = command.substring(2).toInt(16)
        val firstBank = mapOf(
            0x01 to listOf(listOf(0x87, 0x10, 240, 0, 1100), listOf(0x88, 0x10, 260, 0, 1100)),
            0x21 to listOf(listOf(0x81, 0x20, 74, 0, 256)),
            0x35 to listOf(listOf(0x80, 0x1C, 140, 0, 900), listOf(0x81, 0x1C, 90, 0, 900)),
            0x3B to listOf(listOf(0x83, 0xFE, 480, 0x8000, 2490)), 0x3C to listOf(listOf(0x83, 0x20, 271, 0, 256)),
            0x42 to listOf(listOf(0x81, 0x0E, 0, 0, 0)), 0x81 to listOf(listOf(0x80, 0x20, 61, 0, 256)),
            0xA1 to listOf(listOf(0x80, 0x2F, 12, 0, 2200), listOf(0x81, 0x2F, 9, 0, 120)),
        )
        val other = mapOf(
            0x05 to listOf(listOf(0x87, 0x10, 250, 0, 1100), listOf(0x88, 0x10, 255, 0, 1100)), 0x22 to listOf(listOf(0x81, 0x20, 70, 0, 256)),
            0x46 to listOf(listOf(0x81, 0x0E, 0, 0, 0)), 0x82 to listOf(listOf(0x80, 0x20, 58, 0, 256)),
        )
        val driven = drive?.at(now())
        val misfires = (1..car.cylinders).associate { cylinder ->
            val count = driven?.get("06A${cylinder + 1}")?.toInt() ?: misfiresBefore(cylinder)
            0xA1 + cylinder to listOf(listOf(0x0B, 0x24, if (cylinder == 2) 6 else 0, 0, 0xFFFF), listOf(0x0C, 0x24, count, 0, 0xFFFF))
        }
        val all = if (secondBank) firstBank + other + misfires else firstBank + misfires
        if (command in TEST_PAGES) return say(intArrayOf(0x46, monitor) + supportPage(monitor, all.keys))
        val found = all[monitor] ?: return listOf("NO DATA")
        return say(intArrayOf(0x46) + found.flatMap { (test, unit, value, low, high) -> listOf(monitor, test, unit) + listOf(value, low, high).flatMap { listOf(it shr 8, it and 255) } })
    }

    private fun say(data: IntArray): List<String> = when (wire) {
        is Older -> listOf(wire.line(data))
        else -> frames(data)
    }

    private fun encode(value: Double, scale: Double, offset: Double, size: Int, signed: Boolean): IntArray {
        val span = 1L shl (8 * size)
        val raw = ((value - offset) / scale).roundToLong()
        val fitted = if (signed) raw.coerceIn(-span / 2, span / 2 - 1) else raw.coerceIn(0L, span - 1)
        return bytesOf(fitted, size)
    }

    private companion object {
        const val REPLY_S = .012
    }
}

/** SIMULATED: what the car counted for a cylinder before the demo began. */
internal fun misfiresBefore(cylinder: Int) = when (cylinder) { 2 -> 14; 3 -> 1; else -> 0 }

/** Straight lines between (second, value) points. */
internal fun along(t: Double, vararg points: Pair<Double, Double>): Double {
    for (i in 1 until points.size) {
        val (t0, v0) = points[i - 1]
        val (t1, v1) = points[i]
        if (t <= t1) return v0 + (v1 - v0) * ((t - t0) / (t1 - t0)).coerceIn(0.0, 1.0)
    }
    return points.last().second
}

/** SIMULATED four-speed automatic that shifts by road speed alone. The gear asked for is always the one engaged. */
private fun toyotaValues(values: Map<String, Double>): Map<String, Double> {
    val speed = values.getValue("010D")
    val gear = if (speed < 20) 1 else if (speed < 45) 2 else if (speed < 75) 3 else 4
    val input = 24.2 * listOf(3.87, 2.15, 1.39, 1.0)[gear - 1] * speed
    return mapOf(
        "010C" to max(760.0, input * if (gear == 4) 1.0 else 1.06), "01F7" to input, "01F8" to gear + (if (gear == 4) 8.0 else 0.0),
        "01FB" to 4.0, "01F9" to 6.0, "01B4" to values.getValue("221E1C"),
    )
}

/** SIMULATED readings, [t] seconds after the start. Made up, not measured. */
internal fun simulatedValues(t: Double): Map<String, Double> {
    val s = t % 180.0
    val ripple = sin(2 * PI * t / 7) // Small slow changes, so nothing looks frozen.
    val speed = along(s, 0.0 to 0.0, 40.0 to 0.0, 60.0 to 80.0, 110.0 to 80.0, 118.0 to 118.0, 130.0 to 105.0, 150.0 to 95.0, 168.0 to 0.0, 180.0 to 0.0)
    val rpm = along(s, 0.0 to 760.0, 40.0 to 760.0, 45.0 to 2300.0, 60.0 to 1700.0, 110.0 to 1700.0, 112.0 to 3600.0, 118.0 to 5200.0, 122.0 to 2100.0, 150.0 to 1800.0, 168.0 to 760.0, 180.0 to 760.0) + 15 * ripple
    val map = along(s, 0.0 to 36.0, 40.0 to 36.0, 44.0 to 95.0, 60.0 to 58.0, 110.0 to 58.0, 113.0 to 178.0, 118.0 to 184.0, 121.0 to 50.0, 150.0 to 42.0, 168.0 to 34.0, 180.0 to 36.0) + ripple
    val throttle = along(s, 0.0 to 14.0, 40.0 to 14.0, 44.0 to 32.0, 60.0 to 21.0, 110.0 to 21.0, 111.0 to 82.0, 118.0 to 82.0, 120.0 to 15.0, 168.0 to 14.0, 180.0 to 14.0)
    val slip = along(s, 0.0 to 0.0, 40.0 to 0.0, 42.0 to 350.0, 60.0 to 3.0, 110.0 to 3.0, 111.5 to 260.0, 118.0 to 20.0, 122.0 to 3.0, 168.0 to 0.0, 180.0 to 0.0)
    val boosting = along(s, 0.0 to 0.0, 110.0 to 0.0, 112.0 to 1.0, 118.0 to 1.0, 120.0 to 0.0, 180.0 to 0.0)
    val warm = 1 - exp(-t / 300)
    val transmissionWarm = 1 - exp(-t / 900)
    val rail = 3000 + 95 * map
    val lambda = 1 - .14 * boosting
    val cam = along(rpm, 700.0 to 0.0, 2000.0 to 22.0, 4000.0 to 28.0, 5500.0 to 10.0)
    return mapOf(
        "010C" to rpm,
        "0104" to (map / 1.9).coerceIn(0.0, 100.0),
        "010B" to map,
        "010E" to 14 + 12 * (1 - map / 185) + ripple,
        "0111" to throttle,
        "0106" to 1.5 * ripple + 2 * boosting,
        "010D" to speed,
        "0123" to rail * (.995 + .004 * ripple),
        "0134" to lambda + .006 * ripple,
        "0144" to lambda,
        "012E" to (if (speed > 20) 25 + 8 * ripple else 0.0),
        "0149" to max(0.0, throttle - 13),
        "0105" to 20 + 62 * warm + .6 * ripple,
        "0107" to 1.0 + 3 * boosting,
        "0108" to 1.3 * ripple + 2 * boosting,
        "0109" to 1.4 + 3 * boosting,
        "0103" to (if (t < 30) 1.0 else 2.0),
        "0142" to 14.2 + .05 * ripple,
        "010F" to 24 + 6 * warm + 4 * boosting,
        "0115" to .68 + .06 * ripple,
        "0114" to 0.45 + 0.35 * sin(2 * PI * t), // Swings between rich and lean once a second.
        "011F" to t, "0143" to map / 1.1, "0145" to max(0.0, throttle - 13), "0154" to .03 * ripple,
        "013C" to 120 + 480 * warm + 120 * boosting,
        "0146" to 18.0,
        "0133" to 100.0,
        "012F" to max(5.0, 62 - t / 600),
        "22033E" to max(100.0, map + 5),
        "220466" to max(100.0, map + 5) + 6 * boosting,
        "220548" to 450 + 5 * ripple,
        "220462" to 80 * boosting,
        "2203BD" to .01 * ripple,
        "22041F" to 450.0,
        "2205FC" to 24 + 68 * warm + 4 * boosting,
        "2203DC" to rail,
        "221E14" to slip + ripple,
        "221E12" to along(speed, 0.0 to 1.0, 20.0 to 1.0, 95.0 to 6.0),
        "220318" to -cam + .2 * ripple,
        "2203BC" to -cam,
        "220319" to cam * .8 + .2 * ripple,
        "2203BB" to cam * .8,
        "220307" to 32 + 30 * boosting + ripple,
        "2203CA" to 30 + 10 * warm + 14 * boosting,
        "221E1C" to 19 + 54 * transmissionWarm,
        "2203E8" to -.1,
        "220345" to (if (t > 400) 2.0 else 0.0),
        "2205AC" to 0.0, "2205AD" to 1.0, "2205AE" to 0.0, "2205AF" to 0.0,
        "2203EC" to -1.5 * boosting,
        "221E35" to slip, "221E1A" to 500 + 900 * boosting,
        "22031A" to .2 * ripple, "22031B" to .2 * ripple,
        "220316" to 48 + ripple, "220317" to 46 + ripple,
        "220338" to .4, "220393" to 1100 + 30 * ripple, "22099B" to 1.0,
        "220378" to 45 + 3 * ripple,
        "220707" to 60.0, "220580" to 60.0,
        "221E19" to along(speed, 0.0 to 4.584, 20.0 to 4.584, 95.0 to .746), "220551" to 25 + ripple, "2205B3" to 98.5 - 30 * boosting,
        "22091A" to 2 + 40 * boosting, "22093C" to 2 + 40 * boosting + .05 * ripple, "22062A" to .2 + .05 * ripple, "221E0A" to 110 + 400 * boosting,
        "2216D3" to 1200.0, "2216D4" to 40.0, "2203B1" to 12.0, "2216D8" to 15.0, "2216D7" to 480.0,
        "221E16" to along(speed, 0.0 to 4.584, 20.0 to 4.584, 95.0 to .746), "2216DC" to 12.0, "2216DD" to 1.0,
        "220382" to .02 * ripple, "220388" to -.02 * ripple, "22038A" to .0, "22038B" to .02 * ripple,
        "22054B" to 63.0, "22DD01" to 100000 + (t / 60).toInt().toDouble(),
    )
}
