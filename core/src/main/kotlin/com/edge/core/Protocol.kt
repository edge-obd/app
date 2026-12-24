package com.edge.core

import java.io.ByteArrayOutputStream
import java.util.Locale

/*
 * Read-only link to the engine computer. Port of an earlier recorder for the Raspberry Pi, made ready for other cars.
 *
 * Only requests in [CarProfile.allowed] can be sent: adapter setup, Mode 01 reads, the maker's own Mode 22 reads and
 * reading trouble codes, the freeze frame (Mode 02) and the car's own test results (Mode 06). There is no write, clear, routine or programming request here.
 */

// ---- understanding replies --------------------------------------------------------------------

/** All requested readings, or null. A partly understood reply is never trusted. */
internal fun decodeGroup(lines: List<String>, keys: List<String>, fill: Int = 0): Map<String, Double>? =
    groupOf(payload(lines, fill), keys)

internal fun groupOf(data: IntArray, keys: List<String>): Map<String, Double>? {
    if (data.isEmpty() || data[0] != 0x41) return null
    val wanted = keys.associateByTo(HashMap<Int, String>()) { it.substring(2).toInt(16) }
    val readings = LinkedHashMap<String, Double>()
    var at = 1
    while (at < data.size && wanted.isNotEmpty()) {
        val key = wanted.remove(data[at]) ?: return null
        val end = at + 1 + STANDARD.getValue(key).size
        if (end > data.size) return null
        readings.putAll(valuesOf(key, data.copyOfRange(at + 1, end)))
        at = end
    }
    return if (wanted.isNotEmpty() || at != data.size) null else readings
}

/** One Ford reading. The reply must name the same code and have the exact length. */
internal fun decodeFord(lines: List<String>, key: String, fill: Int = 0): Double? =
    ownOf(payload(lines, fill), key, FORD.getValue(key))

internal fun ownOf(data: IntArray, key: String, spec: Ford): Double? {
    if (data.size != 3 + spec.size || data[0] != 0x62) return null
    if (data[1] != key.substring(2, 4).toInt(16) || data[2] != key.substring(4, 6).toInt(16)) return null
    var raw = bigEndian(data.copyOfRange(3, 3 + spec.used))
    val span = 1L shl (8 * spec.used)
    if (spec.signed && raw >= span / 2) raw -= span
    return rounded(raw * spec.scale + spec.offset, 4)
}

/** Bits of 0101 for petrol engines, lowest first. Null marks a bit whose meaning changed over the years. */
private val STEADY_CHECKS = listOf("Misfire", "Fuel system", "Components")
private val TRIP_CHECKS = listOf("Catalyst", "Heated catalyst", "Fuel vapor leaks", "Secondary air", null, "O2 sensors", "O2 sensor heaters", "EGR or cam timing")

/** Which of the car's own checks are finished, from the four bytes of 0101. Null for a diesel: its bits mean other things. */
internal fun checksOf(data: IntArray): Map<String, Boolean>? {
    if (data[1] and 8 != 0) return null
    val checks = LinkedHashMap<String, Boolean>()
    STEADY_CHECKS.forEachIndexed { i, name -> if ((data[1] shr i) and 1 == 1) checks[name] = (data[1] shr (i + 4)) and 1 == 0 }
    TRIP_CHECKS.forEachIndexed { i, name -> if (name != null && (data[2] shr i) and 1 == 1) checks[name] = (data[3] shr i) and 1 == 0 }
    return checks
}

private const val NO_DATA = "NO DATA"
private val HEX_LINE = Regex("[0-9A-F ]+")

/** False when the adapter said something else, such as "?", "STOPPED" or "CAN ERROR". */
private fun readable(lines: List<String>) = lines.all { it == NO_DATA || HEX_LINE.matches(it) }

// ---- the adapter -----------------------------------------------------------------------------

internal open class AdapterError(message: String) : Exception(message)

/** The adapter said something nobody asked for, such as its start-up banner. It may have lost its setup. */
internal class Interrupted : AdapterError("The adapter spoke by itself. It may have restarted.")

/** A null [command] reads the keys one at a time. */
internal class Group(val interval: Double, val keys: List<String>, val command: String?)

private val IDENTITY = Regex("^(ELM327|STN\\d+|OBDLINK)\\b")
private val VOLTS = Regex("(\\d+(?:\\.\\d+)?)V?")
private const val MAX_REPLY = 1024
private const val QUIET_MS = 50

/**
 * Goes before every request to the car. The adapter ignores spaces (STN1100 manual, section 4). Should it be busy after
 * all and lose the first characters, it loses these, and not the "01" that keeps "0104" from being "04", clear codes.
 */
private const val SPARE = "        "

/**
 * After a longer silence than this the adapter is asked for its voltage before the car is asked anything. It may have
 * restarted meanwhile and wake up halfway through the next request, and then the car would get only the end of it.
 * The end of "ATRV" never goes to the car.
 */
private const val SILENCE_S = .015

/** How long the freeze frame and the test results may take together, in seconds. No reading is recorded meanwhile. */
private const val EXTRAS_S = 15.0
internal const val LISTEN_MS = 6 // Before every request. A little more than the USB chip may hold a reply.

/**
 * The adapter on an open link, and the only place that sends anything.
 *
 * The rule: after any missed or unreadable reply nothing goes to the car until the adapter has answered
 * ATI and the full setup again. A busy adapter drops the first characters of what it is sent, and what
 * is left can be another request: "0104" would become "04", which clears codes. [exchange] enforces the
 * rule itself, so a caller that forgets it sends nothing instead of something dangerous.
 */
internal class Adapter(private val link: SerialLink, private val pace: Pace, private val car: CarProfile = Cars.EDGE, /** The setup that worked last time. */ firstWay: Int = 0) : AutoCloseable {
    /** LOST: only ATI may be sent. IDENTIFIED: adapter commands too. READY: also reads to the car. */
    private enum class State { LOST, IDENTIFIED, READY }

    private var state = State.LOST
    private var extra = false // The adapter said more after its prompt.

    private var answeredAt = 0.0
    private var atBody = false // Requests go to the body computer. Only the whole setup leads back.
    private var connected = false // The car has answered since the last setup.

    /** Cars before CAN: a last digit that ends the wait after one reply, when this adapter and car can do that. */
    private var count = ""
    private var alone = false // One computer answers.
    private var has: Set<Int> = emptySet() // The Mode 01 readings the car says it has.

    /** Which of the car's setups is in use. Moves on until the car has answered once. */
    private var way = firstWay
    private val wire: Wire get() = car.ways[way].wire
    private var found = false
    val foundWay: Int? get() = way.takeIf { found }
    private var heardAt = 0.0 // The last answer to a request to the car.

    /** Above 0 when frames come filled up to 8 bytes, below 0 when cut to size. Counts to 3, so that one damaged reply does not change it. */
    private var fill = 0

    val ready: Boolean get() = state == State.READY

    /** How long one whole reply may take. */
    var timeoutMs = 1200

    /** What the adapter calls itself. */
    var identity = ""
        private set

    override fun close() = link.close()

    /** The only transmit site. No raw commands from the screen or from files. */
    internal fun exchange(command: String): List<String> {
        require(command in car.allowed) { "Request outside read-only allowlist" }
        val before = state
        val toCar = !(command.startsWith("AT") || command == WHICH_CHIP || command == BODY_PAIR || command in ENGINE_PAIR)
        val permitted = command == "ATI" || before == State.READY || (before == State.IDENTIFIED && !toCar)
        if (!permitted) throw AdapterError("Adapter is not ready. Nothing was sent.")
        if (toCar && (command in BATTERY_REQUESTS) != atBody) throw AdapterError("This is not for the computer being asked. Nothing was sent.")
        if (toCar) {
            val early = heardAt + wire.gapS - pace.now()
            if (early > 0) pace.pause(early)
            if (pace.now() - answeredAt > SILENCE_S && voltage() == null) throw Interrupted()
        }
        state = State.LOST // Until a whole reply is here. Any error on the way leaves it so.
        // A stray prompt or start-up banner would pass for the answer. Before ATI it is dropped. Before anything
        // else it means the adapter may have restarted without its setup, so nothing is sent.
        if (command == "ATI") link.discardInput() else if (!silent()) throw Interrupted()
        if (command == BODY) atBody = true // Even if it is not confirmed.
        val spare = if (toCar || command == BODY || command == BODY_PAIR || command in ENGINE_PAIR) SPARE else ""
        link.write((spare + command + "\r").toByteArray(Charsets.US_ASCII))
        val patience = if (connected || !toCar) timeoutMs else maxOf(timeoutMs, wire.wakeMs ?: 0)
        val reply = receive(patience) ?: throw AdapterError("Adapter stopped responding. Check the adapter and the ignition.")
        if (!extra) state = before
        answeredAt = pace.now()
        val lines = reply.uppercase(Locale.ROOT).split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() && it != command }
        if (!toCar) return lines
        heardAt = pace.now()
        if (!found && car.ways.size > 1 && wire.nobody(lines)) {
            way = (way + 1) % car.ways.size
            state = State.LOST // The other connection needs its own setup first.
            return emptyList()
        }
        if (wire.notOpened(lines)) return lines
        connected = true
        val answer = wire.clean(lines)
        if (!found) found = wire.payload(answer, fill).isNotEmpty()
        return answer
    }

    private fun silent(): Boolean {
        for (attempt in 1..10) {
            val waiting = link.read(LISTEN_MS + link.lagMs / 15)
            if (waiting.isEmpty()) return true
            if (!onlyNoise(waiting)) return false
        }
        return false
    }

    /** Everything up to the prompt, or null when it did not come in time. */
    private fun receive(patience: Int): String? {
        val deadline = pace.now() + patience / 1000.0
        val reply = ByteArrayOutputStream()
        while (true) {
            val left = ((deadline - pace.now()) * 1000).toInt()
            if (left <= 0) return null
            val chunk = link.read(left)
            for ((i, byte) in chunk.withIndex()) {
                if (byte == '>'.code.toByte()) {
                    extra = !onlyNoise(chunk.copyOfRange(i + 1, chunk.size))
                    return String(reply.toByteArray(), Charsets.US_ASCII)
                }
                if (byte != 0.toByte()) reply.write(byte.toInt()) // ELM chips can emit stray NUL bytes.
                if (reply.size() >= MAX_REPLY) return null
            }
        }
    }

    private fun onlyNoise(bytes: ByteArray) = bytes.all { it == 0.toByte() || it == 13.toByte() || it == 10.toByte() || it == 32.toByte() }

    /**
     * Asks the adapter who it is. A probe at the wrong speed leaves junk in its line buffer, so the first
     * request at the right speed is answered "?". Ask once more in that case. A silent port throws on the
     * first try. The short listen afterwards makes sure this was the last answer still on its way.
     */
    fun identify(): Boolean {
        state = State.LOST
        for (attempt in 1..2) {
            val name = exchange("ATI").firstOrNull { IDENTITY.containsMatchIn(it) } ?: continue
            if (extra || !onlyNoise(link.read(QUIET_MS + link.lagMs))) continue
            identity = name
            state = State.IDENTIFIED
            return true
        }
        return false
    }

    /** The fixed setup. Only when every step is accepted may the car be asked anything. */
    fun configure() {
        connected = false
        if (!found && car.ways[way].restS > 0) pace.pause(car.ways[way].restS)
        for (command in car.ways[way].setup) {
            if (pace.stopped) throw AdapterError("Connection cancelled.")
            if (exchange(command) != listOf("OK") || state == State.LOST) {
                state = State.LOST
                throw AdapterError("Adapter did not accept $command. Check ELM327 compatibility.")
            }
        }
        atBody = false
        state = State.READY
    }

    /**
     * Gets back in step after a missed reply. True when the car may be asked again.
     * Engine cranking can reset the adapter, which turns response headers off again.
     * Losing the USB port throws IOException and still ends the recording.
     */
    fun recover(): Boolean {
        state = State.LOST
        for (attempt in 1..2) {
            try {
                pace.pause(.1 + link.lagMs / 1000.0) // An answer still on its way would be taken for the next one.
                if (identify()) {
                    configure()
                    return true
                }
            } catch (e: AdapterError) {
                // Try once more. The recorder's empty-row limit decides when to give up.
            }
        }
        return false
    }

    private fun ensureReady() {
        if (!ready && !recover()) throw AdapterError("Adapter stopped answering. Nothing more was sent to the car.")
    }

    /** Car battery voltage measured by the adapter itself. Not a request to the car. */
    fun voltage(): Double? {
        if (state == State.LOST && !identify()) return null
        val volts = exchange("ATRV").firstNotNullOfOrNull { VOLTS.matchEntire(it) }?.groupValues?.get(1)?.toDoubleOrNull()
        if (volts == null) state = State.LOST
        return volts
    }

    /**
     * False, and the end of the adapter's good standing, unless the reply was an answer, or a readable "no", to
     * this request. A good value next to other text, such as STOPPED, is not kept either.
     */
    private fun judge(lines: List<String>, mode: String, understood: Boolean): Boolean {
        val fine = readable(lines) && (understood || wire.refused(lines, mode))
        if (!fine) state = State.LOST
        fill = (fill + wire.filling(lines)).coerceIn(-3, 3)
        return fine
    }

    /** The data bytes of one Mode 01 PID, or null. */
    internal fun readOne(command: String): IntArray? {
        val fixed = command in PAGES || command in ON_REQUEST || command in car.ownPages
        val size = ON_REQUEST[command] ?: car.ownPages[command] ?: learned[command] ?: if (fixed) 4 else STANDARD.getValue(command).size
        val lines = exchange(if (fixed) command else command + count)
        val data = wire.payload(lines, fill)
        val good = data.size == size + 2 && data[0] == 0x41 && data[1] == command.substring(2).toInt(16)
        if (good && command == PAGES[0]) alone = wire.alone(lines)
        return if (judge(lines, "01", good) && good) data.copyOfRange(2, data.size) else null
    }

    /** How many data bytes this car sends for readings that are not in the standard. */
    private val learned = HashMap<String, Int>()

    /**
     * Two answers of the same length decide it, and from then on nothing else is taken: characters lost on the way must
     * not pass for a shorter answer. False when the car does not answer.
     */
    private fun learn(key: String): Boolean {
        var before: Int? = null
        for (attempt in 1..4) {
            val size = insist {
                val lines = exchange(key + count)
                val data = wire.payload(lines, fill)
                val good = data.size in 3..7 && data[0] == 0x41 && data[1] == key.substring(2).toInt(16)
                if (judge(lines, "01", good) && good) data.size - 2 else null
            } ?: return false
            if (size == before) {
                learned[key] = size
                return true
            }
            before = size
        }
        return false
    }

    fun readGroup(group: Group): Map<String, Double> {
        if (group.command == null) return sample(group.keys)
        val lines = exchange(group.command)
        val readings = groupOf(wire.payload(lines, fill), group.keys)
        return if (judge(lines, "01", readings != null) && readings != null) readings else emptyMap()
    }

    private fun sample(keys: List<String>): Map<String, Double> {
        val readings = LinkedHashMap<String, Double>()
        for (key in keys) {
            if (pace.stopped || !ready) break
            readOne(key)?.let { readings.putAll(valuesOf(key, it)) }
        }
        return readings
    }

    /** The maker's own readings that this adapter gives only without the digit that ends the wait. */
    private val slow = HashSet<String>()

    fun readFord(key: String): Double? {
        val straight = direct && key !in car.quick && key !in slow
        if (straight) direct = ++directMisses <= 3 // Until this one is answered. After three in a row the old way is used again.
        val lines = exchange(if (key in car.quick && key !in slow) key + "1" else if (straight) directly(key) else key)
        val value = ownOf(wire.payload(lines, fill), key, car.own.getValue(key))
        if (!judge(lines, "22", value != null)) return null
        if (straight) { directMisses = 0; direct = true }
        return value
    }

    /** The chip's long command works on this adapter and car, and it is quicker. */
    private var direct = false
    private var directMisses = 0
    private var chip: String? = null

    /** Milliseconds per request of three readable ones in a row, or null. */
    private fun timed(read: () -> Boolean): Double? {
        try {
            ensureReady()
            val began = pace.now()
            for (i in 1..3) if (pace.stopped || !ready || !read()) return null
            return rounded((pace.now() - began) / 3 * 1000, 1)
        } catch (e: AdapterError) {
            return null
        }
    }

    /**
     * A trial at the start of a trip: the readings that take long, asked by the chip's long command, and three codes in
     * one request. Every answer passes the same checks as always. What does not work is not used. The result goes into the
     * trip's .json. The three together are only timed.
     */
    fun tryFaster(found: List<String>): Map<String, Any?> {
        val result = linkedMapOf<String, Any?>("chip" to null)
        try {
            ensureReady()
            chip = exchange(WHICH_CHIP).firstOrNull { it.startsWith("STN") }
        } catch (e: AdapterError) {
            // Not known then.
        }
        result["chip"] = chip
        if (chip == null) {
            state = State.LOST // It said something else: setup again before the car is asked.
            return result
        }
        val key = found.firstOrNull { it !in car.quick && it !in slow } ?: return result
        fun ask(command: String): Boolean {
            val lines = exchange(command)
            return judge(lines, "22", ownOf(wire.payload(lines, fill), key, car.own.getValue(key)) != null) && ready
        }
        val before = timed { ask(key) }
        val after = timed { ask(directly(key)) }
        direct = before != null && after != null && after < before
        result["key"] = key
        result["old_ms"] = before
        result["new_ms"] = after
        result["used"] = direct
        if (direct && found.containsAll(PACK)) for (command in PACKS) {
            val together = timed { exchange(command).let { judge(it, "22", packOf(wire.payload(it, fill)) != null) } }
            result["three_ms"] = together ?: continue
            result["three_by"] = command.last().toString()
            break
        }
        return result
    }

    /** All three codes at their places and the exact length, or null. */
    private fun packOf(data: IntArray): Map<String, Double>? {
        if (data.isEmpty() || data[0] != 0x62) return null
        val values = LinkedHashMap<String, Double>()
        var at = 1
        for (key in PACK) {
            val spec = car.own.getValue(key)
            val end = at + 2 + spec.size
            if (end > data.size) return null
            values[key] = ownOf(intArrayOf(0x62) + data.copyOfRange(at, end), key, spec) ?: return null
            at = end
        }
        return if (at == data.size) values else null
    }

    // ---- battery, from the body computer: reading only ----------------------------------------

    /**
     * Battery age and charge, or null. Takes about a second, so only while the car stands. Whatever happens, the engine
     * computer is asked nothing before the adapter has answered ATI and the whole setup, which also leads back to it.
     */
    fun readBattery(): BatteryWatch? {
        val found = HashMap<String, Int>()
        for (paired in if (chip == null) listOf(false) else listOf(false, true)) {
            if (pace.stopped) break
            try {
                ensureReady()
                accept(BODY)
                if (paired) accept(BODY_PAIR)
                for (key in BATTERY.keys) bodyValue(key)?.let { found[key] = it }
            } catch (e: AdapterError) {
                // What was read before this still counts.
            }
            state = State.LOST
            try {
                if (paired && identify()) ENGINE_PAIR.forEach(::accept)
            } catch (e: AdapterError) {
                // The setup below decides whether it goes on.
            }
            state = State.LOST
            if (found.isNotEmpty()) break
        }
        recover()
        val charge = found[BATTERY_CHARGE]?.takeIf { it <= 100 }
        val days = found[BATTERY_DAYS]?.takeIf { it < 0xFFFF }
        return if (charge == null && days == null) null else BatteryWatch(days, charge)
    }

    private fun accept(command: String) {
        if (exchange(command) != listOf("OK") || state == State.LOST) {
            state = State.LOST
            throw AdapterError("Adapter did not accept $command.")
        }
    }

    /** A value counts when it comes twice the same. */
    private fun bodyValue(key: String): Int? {
        var before: Int? = null
        for (attempt in 1..3) {
            val lines = exchange(if (direct) directly(key) else key)
            val data = BodyCan.payload(lines, 0)
            val good = data.size == 3 + BATTERY.getValue(key) && data[0] == 0x62 && data[1] == key.substring(2, 4).toInt(16) && data[2] == key.substring(4).toInt(16)
            if (!readable(lines) || !good && !BodyCan.refused(lines, "22")) state = State.LOST
            if (!good || state == State.LOST) return null
            val value = bigEndian(data.copyOfRange(3, data.size)).toInt()
            if (value == before) return value
            before = value
        }
        return null
    }

    // ---- trouble codes: reading only ---------------------------------------------------------

    /** Up to three tries, each only after the adapter is in good standing again. */
    private fun <T : Any> insist(read: () -> T?): T? {
        for (attempt in 1..3) {
            if (pace.stopped) return null
            ensureReady()
            try {
                read()?.let { return it }
            } catch (e: AdapterError) {
                // The next round sets the adapter up again first.
            }
        }
        return null
    }

    /**
     * One list of codes. It counts only when it comes twice the same: one wrong letter would send the owner to the wrong
     * part, and older cars do not say how many messages belong to a list.
     */
    private fun readList(mode: String, announced: Int?): List<String>? {
        var before: List<String>? = null
        var noes = 0
        for (attempt in 1..6) {
            if (pace.stopped) return null
            ensureReady()
            val codes = try {
                val lines = exchange(mode)
                val list = wire.codes(lines, mode, fill)
                if (!judge(lines, mode, list != null)) continue
                list
            } catch (e: AdapterError) {
                continue // The next round sets the adapter up again first.
            }
            if (codes == null) {
                // Older cars may say nothing at all when there is no code. Only the number from the car proves it.
                if (++noes == 2) return if (mode == "03" && announced == 0) emptyList() else null
            } else {
                if (codes.toSet() == before?.toSet()) return codes
                before = codes
            }
        }
        return null
    }

    /**
     * Asks for the trouble codes of the engine computer. A list the car did not give, or gave damaged, is null and never
     * an empty list, so "no codes" is only said when the car said it.
     */
    fun readCodes(): TroubleCodes = atOwnPace {
        val lamp = insist { readOne(LAMP) }
        val announced = lamp?.let { it[0] and 0x7F }
        // Permanent codes came with CAN.
        val lists = car.codeRequests.filter { it != "0A" || wire is CanWire }.associateWith { readList(it, announced) }
        TroubleCodes(
            lamp?.let { it[0] and 0x80 != 0 }, announced, lists["03"], lists["07"], lists["0A"],
            settled(CLEARED), settled(LAMP_KM), settled(WARM_UPS), lamp?.let(::checksOf),
        )
    }

    /** Adds what takes longer, the freeze frame and the test results. Trouble here leaves the codes as they are. */
    fun readMore(codes: TroubleCodes): TroubleCodes = atOwnPace {
        val until = pace.now() + EXTRAS_S // On a bad connection the trip is worth more than these.
        codes.copy(freeze = readFreeze(until), tests = readTests(until))
    }

    /**
     * Here the adapter may find its own waiting time, which halves the pause in the recording. It cuts long answers short
     * only after many quick ones, and none of those are asked here. After trouble the setup brings the fixed time back.
     */
    private fun <T> atOwnPace(read: () -> T): T {
        fun tell(command: String) {
            if (ready && "ATAT0" in car.ways[way].setup) try {
                if (exchange(command) != listOf("OK")) state = State.LOST
            } catch (e: AdapterError) {
                state = State.LOST
            }
        }
        tell(OWN_PACE)
        try { return read() } finally { tell("ATAT0") }
    }

    /**
     * One answer, which counts only when it comes twice the same: it may send the owner to a part. Null after two clear
     * noes, or when the time is up.
     */
    private fun <T : Any> steady(command: String, until: Double, read: (IntArray) -> T?): T? {
        var before: T? = null
        var noes = 0
        for (attempt in 1..6) {
            if (pace.stopped || pace.now() > until) return null
            ensureReady()
            val got = try {
                val lines = exchange(command)
                val answer = read(wire.payload(lines, fill))
                if (!judge(lines, command.take(2), answer != null)) continue
                answer
            } catch (e: AdapterError) {
                continue // The next round sets the adapter up again first.
            }
            if (got == null) {
                if (++noes == 2) return null
            } else {
                if (got == before) return got
                before = got
            }
        }
        return null
    }

    /**
     * What a list of support pages says the car has, or null when it does not tell. When a later page gets lost, all that
     * could be on it is asked for: then what does not answer is named as unread, and nothing goes missing unseen.
     */
    private fun offered(pages: List<String>, until: Double, read: (IntArray, String) -> List<Int>?): Set<Int>? {
        val all = HashSet<Int>()
        for ((n, page) in pages.withIndex()) {
            val bits = steady(page, until) { read(it, page) }?.let { bigEndian(it.toIntArray()) }
            val base = page.substring(2, 4).toInt(16)
            if (bits == null) return if (n == 0) null else all + (base + 1..0xFF)
            for (i in 1..32) if ((bits shr (32 - i)) and 1L == 1L) all.add(base + i)
            if (bits and 1L == 0L) break
        }
        return all
    }

    private fun savedCode(until: Double) = steady(SAVED_CODE, until) { savedOf(it, SAVED_CODE, 2) }

    /** The freeze frame. Null when the car did not tell, which is not the same as nothing saved. */
    private fun readFreeze(until: Double): FreezeFrame? {
        val values = LinkedHashMap<String, Double>()
        val unread = ArrayList<String>()
        if (car.saved.isEmpty()) return null
        try {
            val bytes = savedCode(until) ?: return null
            val code = codesIn(bytes).firstOrNull() ?: return FreezeFrame(null)
            val offered = offered(SAVED_PAGES, until) { data, page -> savedOf(data, page, 4) }
            for (request in car.saved) {
                val id = "01" + request.substring(2, 4)
                if (offered != null && id.substring(2).toInt(16) !in offered) continue
                val got = steady(request, until) { savedOf(it, request, STANDARD.getValue(id).size) }
                if (got == null) unread.add(id) else values.putAll(valuesOf(id, got.toIntArray()))
            }
            // A new fault may replace the saved readings halfway. Then these belong to two faults.
            return if (savedCode(until) == bytes) FreezeFrame(code, values, unread) else null
        } catch (e: AdapterError) {
            return null // The recorder sets the adapter up again before anything else is sent.
        }
    }

    /** The car's own test results. What was read before trouble is kept. Null when the car did not tell which tests it has. */
    private fun readTests(until: Double): SelfTests? {
        if (!car.hasTests) return null
        val results = ArrayList<TestResult>()
        val unread = ArrayList<Int>()
        val offered = try {
            offered(TEST_PAGES, until) { data, page ->
                if (data.size == 6 && data[0] == 0x46 && data[1] == page.substring(2).toInt(16)) data.drop(2) else null
            } ?: return null
        } catch (e: AdapterError) {
            return null
        }
        for (request in car.tests) {
            val monitor = request.substring(2).toInt(16)
            if (monitor !in offered) continue
            val got = try { steady(request, until) { testsOf(it, monitor) } } catch (e: AdapterError) { null }
            if (got == null) unread.add(monitor) else results.addAll(got)
        }
        return SelfTests(results, unread)
    }

    /**
     * A counter, asked only when the car says it has it. It counts when it comes twice the same, or 1 more while
     * driving. Trouble here does not take the codes away that were already read.
     */
    private fun settled(command: String): Int? {
        if (command.substring(2).toInt(16) !in has) return null
        var before: Int? = null
        try {
            for (attempt in 1..3) {
                val count = insist { readOne(command) }?.let { bigEndian(it).toInt() } ?: return null
                if (before != null && count - before in 0..1) return count
                before = count
            }
        } catch (e: AdapterError) {
            // Not told. The recorder sets the adapter up again before anything else is sent.
        }
        return null
    }

    // ---- finding out what this car answers ---------------------------------------------------

    /** The first request after ignition-on is often lost. A miss here would remove sensors for the whole drive. */
    internal fun readPage(page: String): Long? {
        for (attempt in 1..maxOf(3, car.ways.size + 2)) { // Round all connections, and the likeliest ones twice.
            if (pace.stopped) break
            ensureReady()
            try {
                readOne(page)?.let { return bigEndian(it) }
            } catch (e: Interrupted) {
                // Nothing was sent. The next round sets the adapter up again first.
            }
        }
        return null
    }

    /**
     * Cranking silences the engine computer for a second or two. A reading missed then would be left out
     * for the whole drive, so give up here and let the recorder ask everything again.
     */
    private fun stillThere() {
        if (readPage("0100") == null) throw AdapterError("The car stopped answering. Engine starting?")
    }

    fun supported(): List<String> {
        val pids = HashSet<Int>()
        for (page in PAGES) {
            if (pace.stopped) return emptyList()
            val bits = readPage(page)
            if (bits == null) {
                if (pids.isNotEmpty()) stillThere()
                break
            }
            val base = page.substring(2).toInt(16)
            for (i in 1..32) if (((bits shr (32 - i)) and 1L) == 1L) pids.add(base + i)
            if ((bits and 1L) == 0L) break
        }
        if (pids.isEmpty()) return emptyList()
        for ((page, size) in car.ownPages) {
            val bits = insist { readOne(page) }?.let { bigEndian(it) }
            if (pace.stopped) return emptyList()
            if (bits == null) stillThere()
            else for (i in 1..8 * size) if (((bits shr (8 * size - i)) and 1L) == 1L) pids.add(page.substring(2).toInt(16) + i)
        }
        has = pids
        val answered = STANDARD.keys.filter { it in car.keys && it.substring(2).toInt(16) in pids }
        val twice = if ("0134" in answered) setOf("0124") else emptySet() // The same sensor, told in two ways.
        return answered - twice - otherScale(pids)
    }

    /** A car may say that some readings use another scale than the standard one. A wrong number is worse than none. */
    private fun otherScale(pids: Set<Int>): Set<String> {
        if (car.hasOwn || RANGES.substring(2).toInt(16) !in pids) return emptySet()
        val top = insist { readOne(RANGES) }
        return (if (top == null || top[0] != 0) setOf("0124", "0134", "0144") else emptySet()) + (if (top == null || top[3] != 0) setOf("010B") else emptySet())
    }

    /** Finds the fastest grouped request this adapter and PCM answer completely. */
    private fun planGroup(interval: Double, keys: List<String>): Group {
        val frames = framesFor(keys)
        val base = "01" + keys.joinToString("") { it.substring(2) }
        var best: Group? = null
        var bestTook = 0.0
        for (count in (if (alone || wire.direct) listOf("", frames.toString(), "1").distinct() else listOf(""))) {
            ensureReady()
            val group = Group(interval, keys, base + count)
            val began = pace.now()
            var complete = true
            try {
                for (attempt in 1..3) {
                    if (pace.stopped) throw AdapterError("Connection cancelled.")
                    if (readGroup(group).isEmpty() || !ready) {
                        complete = false
                        break
                    }
                }
            } catch (e: AdapterError) {
                if (pace.stopped || !recover()) throw e
                complete = false
            }
            val took = pace.now() - began
            if (!complete) {
                pace.pause(.1 + link.lagMs / 1000.0) // Let frames from an early cut-off arrive. If any do, the adapter is set up again first.
                stillThere()
            } else if (best == null || took < bestTook) {
                best = group
                bestTook = took
            }
        }
        return best ?: Group(interval, keys, null)
    }

    /** Cars that take one reading per request. Leaves out what is listed but not answered, and finds the faster way to ask. */
    private fun planSingles(interval: Double, keys: List<String>): Group {
        val answered = keys.filter { key ->
            (if (STANDARD.getValue(key).unproven) learn(key) else insist { readOne(key) } != null).also { if (!it) stillThere() }
        }
        return Group(interval, answered, null)
    }

    /** Whether the reply count works here. Without it the adapter waits after each reply in case there is more. */
    private fun tryCount(key: String) {
        val took = listOf("", "1").associateWith { way ->
            count = way
            val began = pace.now()
            var good = true
            for (attempt in 1..3) {
                good = good && try { ready && readOne(key) != null } catch (e: AdapterError) { false }
            }
            ensureReady()
            if (good) pace.now() - began else Double.MAX_VALUE
        }
        count = if (took.getValue("1") < took.getValue("")) "1" else ""
    }

    fun plan(supported: List<String>): List<Group> {
        val wanted = car.ways[way].groups.map { (interval, keys) -> interval to inOrder(keys.filter { it in supported }) }.filter { (_, keys) -> keys.isNotEmpty() }
        if (wire.perRequest == 1) {
            count = ""
            if (alone && wire.counts) wanted.firstOrNull()?.let { (_, keys) -> tryCount(keys[0]) }
            // The slower readings are read one per row, so that a row does not take seconds.
            return wanted.map { (interval, keys) -> planSingles(interval, keys) }.filter { it.keys.isNotEmpty() }
                .flatMapIndexed { i, group -> if (i == 0) listOf(group) else group.keys.map { Group(group.interval, listOf(it), null) } }
        }
        return wanted.map { (interval, keys) -> planGroup(interval, keys) }
            // A multi-part PID can be listed as supported yet provide none of our readings.
            .filter { group -> group.command != null || !group.keys.all { STANDARD.getValue(it).parts.isNotEmpty() } }
    }

    fun fordSupported(): List<String> {
        val found = ArrayList<String>()
        for (key in car.own.keys) {
            var answered = false
            for (attempt in 1..2) {
                if (pace.stopped) return emptyList()
                ensureReady()
                try {
                    if (readFord(key) != null) {
                        answered = true
                        break
                    }
                } catch (e: AdapterError) {
                    if (!recover()) throw e
                }
                slow.add(key)
            }
            if (answered) found.add(key) else stillThere()
        }
        return found
    }
}

/** No adapter present, or no permission to use it. */
internal class NoAdapter : java.io.IOException("Adapter not found.")

/** Finds the adapter's speed and talks to the adapter alone. Nothing is sent to the car. The caller closes it. */
internal fun openAdapter(opener: LinkOpener, pace: Pace, car: CarProfile = Cars.EDGE, firstWay: Int = 0): Adapter {
    for (baud in opener.speeds()) {
        if (pace.stopped) break
        val adapter = Adapter(opener.open(baud) ?: throw NoAdapter(), pace, car, firstWay)
        var keep = false
        try {
            keep = adapter.identify()
            if (keep) return adapter
        } catch (e: AdapterError) {
            // Silent at this speed. Try the next one.
        } finally {
            if (!keep) adapter.close()
        }
    }
    throw AdapterError("Adapter connected but not answering.")
}
