package com.edge.core

import java.io.File
import java.io.IOException

/** What the Edge may be sent, and its columns, by the names the tests know. */
internal val ALLOWED get() = Cars.EDGE.allowed
internal fun columns(key: String, interval: Double) = Cars.EDGE.columns(key, interval)

/** Simulated time. Waiting costs nothing and scripted events happen on the way. Everything runs on the test's own thread. */
internal class FakePace(private var time: Double = 100.0) : Pace {
    private class Event(val time: Double, val action: () -> Unit)

    private val events = ArrayList<Event>()
    override var stopped = false
        private set

    override fun stop() {
        stopped = true
    }

    override fun now() = time

    override fun utcMillis(): Long = 1_766_500_000_000L + (time * 1000).toLong()

    override fun pause(seconds: Double) {
        if (!stopped) moveTo(time + maxOf(0.0, seconds))
    }

    /** Runs [action] this many seconds from now. */
    fun after(seconds: Double, action: () -> Unit) {
        events.add(Event(time + seconds, action))
    }

    /** Runs [action] about once a second from [seconds] on, until it returns true. */
    fun poll(seconds: Double, action: () -> Boolean) {
        after(seconds) { if (!action()) poll(1.0, action) }
    }

    fun moveTo(target: Double) {
        while (true) {
            val next = events.filter { it.time <= target }.minByOrNull { it.time } ?: break
            events.remove(next)
            time = maxOf(time, next.time)
            next.action()
        }
        time = maxOf(time, target)
        check(time < 20_000) { "The test ran for hours of simulated time without ending" }
    }
}

/**
 * SIMULATED adapter and car, answering the way an OBDLink with headers on does. Port of Car and SlowCar
 * from the tests of an earlier recorder. It records every request, and in [broken] every request that reached the car
 * although the adapter had not answered ATI and the whole setup since the last bad reply.
 */
internal open class Car(val pace: FakePace, var volts: String = "14.1V", var awake: Boolean = true) : SerialLink {
    var rpm = 900
    var present = true
    val seen = ArrayList<String>()
    val broken = ArrayList<String>()

    /** From this request on the adapter says nothing at all. */
    var muteAt: String? = null
    var mute = false

    /** Holds back the next answer to a request starting with [first], for [second] seconds. */
    var hold: Pair<String, Double>? = null

    /** Characters lost when something is sent while the adapter is still busy. */
    var lose = 0

    /** What the car says when it is asked what it is (0902). */
    var number: () -> List<String> = { listOf("NO DATA") }

    /** Returns the whole text to send instead of the normal reply, prompt included, or null. */
    var garble: (String) -> String? = { null }

    /** Bytes of the Ford codes this car knows. */
    private val ford = mapOf("22033E" to 13100L, "220466" to 24500L, "2205FC" to 5760L, "2203DC" to 300L, "221E14" to -40L, "221E1C" to 800L, "220318" to -88L, "2203E8" to -1638L)
    private val silent = setOf("0170", "016D", "015C", "0162")

    private class Reply(val at: Double, val text: String)

    private val replies = ArrayList<Reply>()
    private var busyUntil = 0.0
    private var steps = 0 // ATI and setup steps answered in order since the last bad reply.

    val opener = LinkOpener { if (present) this else null }

    /** The adapter says something nobody asked for. */
    fun say(text: String) {
        steps = 0
        replies.add(Reply(pace.now(), text))
        replies.sortBy { it.at }
    }

    /** Requests that went to the car, without the adapter's own. */
    fun carRequests() = seen.filter { !it.startsWith("AT") && it != "STI" }

    protected open fun latency() = .003

    protected open fun dataOf(pid: Int, size: Int): IntArray =
        if (pid == 0x0C) bytesOf(rpm * 4L, 2) else if (pid == 0x0D && rpm == 0) IntArray(1) else IntArray(size) { 90 }

    protected open fun fordData(key: String): IntArray? = ford[key]?.let { bytesOf(it, 2) }

    protected open fun answer(cmd: String): List<String> {
        if (cmd == "ATI") return listOf("ELM327 v1.3a")
        if (cmd == "ATRV") return listOf(volts)
        if (cmd.startsWith("AT")) return listOf("OK")
        if (cmd == "0902") return if (awake) number() else listOf("NO DATA")
        if (cmd.length < 4 || cmd.take(2) !in setOf("01", "22")) return listOf("?")
        if (!awake) return listOf("NO DATA")
        if (cmd.startsWith("22")) {
            val key = cmd.take(6) // A seventh digit is only for the adapter.
            val value = fordData(key) ?: return listOf("7E8037F2231")
            val code = key.substring(2).toInt(16)
            return frames(intArrayOf(0x62, code shr 8, code and 255) + value)
        }
        val pids = requestedPids(cmd)
        if (pids[0] % 32 == 0) {
            val have = SIGNALS.keys.filter { it !in silent }.map { it.substring(2).toInt(16) }
            return frames(intArrayOf(0x41, pids[0]) + supportPage(pids[0], have))
        }
        var data = intArrayOf(0x41)
        for (pid in pids) {
            val key = "01" + pid.toString(16).uppercase().padStart(2, '0')
            data = data + intArrayOf(pid) + dataOf(pid, SIGNALS.getValue(key).size)
        }
        return frames(data)
    }

    override fun write(bytes: ByteArray) {
        if (!present) throw IOException("unplugged")
        var text = String(bytes, Charsets.US_ASCII)
        if (lose > 0 && busyUntil > pace.now()) { // A character stops a busy adapter, and the first few are lost.
            replies.removeAt(replies.size - 1)
            text = text.drop(lose)
            steps = 0
            busyUntil = pace.now() + .003
            replies.add(Reply(busyUntil, "STOPPED\r\n>"))
        }
        for (cmd in text.split('\r').dropLast(1)) handle(cmd.trim()) // The adapter ignores spaces.
    }

    private fun handle(cmd: String) {
        seen.add(cmd)
        val toCar = cmd.isNotEmpty() && cmd[0].isDigit()
        if (toCar && steps <= SETUP.size) broken.add(cmd)
        if (cmd == muteAt) mute = true
        if (mute) {
            steps = 0
            return
        }
        if (cmd == "ATI") steps = 1
        else if (steps in 1..SETUP.size && cmd == SETUP[steps - 1]) steps++
        val special = garble(cmd)
        if (special != null) steps = 0
        var at = maxOf(pace.now(), busyUntil) + latency()
        val held = hold
        if (held != null && cmd.startsWith(held.first)) {
            hold = null
            steps = 0
            at += held.second
        }
        busyUntil = at
        replies.add(Reply(at, special ?: (answer(cmd).joinToString("\r\n") + "\r\n>")))
    }

    override fun read(timeoutMs: Int): ByteArray {
        if (!present) throw IOException("unplugged")
        val deadline = pace.now() + timeoutMs / 1000.0
        val next = replies.firstOrNull()
        if (next == null || next.at > deadline) {
            pace.moveTo(deadline)
            val said = replies.firstOrNull { it.at <= deadline } ?: return ByteArray(0) // Arrived during the wait.
            replies.remove(said)
            return said.text.toByteArray(Charsets.ISO_8859_1)
        }
        replies.removeAt(0)
        pace.moveTo(next.at)
        return next.text.toByteArray(Charsets.ISO_8859_1)
    }

    override fun discardInput() {
        if (!present) throw IOException("unplugged")
        replies.removeAll { it.at <= pace.now() }
    }

    override fun close() {}
}

/** Runs the engine on this thread against a simulated car and keeps what the screen was told. */
internal class Bench(
    val folder: File,
    opener: LinkOpener,
    val pace: FakePace,
    settings: EngineSettings = EngineSettings(minFreeBytes = 0),
    storage: Storage = Storage(),
) {
    constructor(folder: File, car: Car, settings: EngineSettings = EngineSettings(minFreeBytes = 0), storage: Storage = Storage()) :
        this(folder, car.opener, car.pace, settings, storage)

    val states = ArrayList<LiveState>()
    val engine = Engine(folder, opener, settings, { states.add(it) }, pace, storage)
    val live: LiveState get() = states.lastOrNull() ?: LiveState()
    val recording: Boolean get() = live.phase == Phase.RECORDING

    /** Runs until [seconds] of simulated time have passed. */
    fun run(seconds: Double) {
        pace.after(seconds) { engine.stop() }
        engine.run()
    }

    fun files(ending: String): List<File> = folder.listFiles().orEmpty().filter { it.name.endsWith(ending) }.sortedBy { it.name }

    /** The rows of a finished trip as maps from header to text. */
    fun rows(file: File = files(".csv").single()): List<Map<String, String>> {
        val lines = file.readText().split("\r\n").dropLast(1).map { it.split(",") }
        return lines.drop(1).map { cells -> lines[0].zip(cells).toMap() }
    }

    fun info(file: File = files(".csv").single()) = readJson(File(folder, file.name.removeSuffix(".csv") + ".json"))
}
