package com.edge.core

import java.io.IOException
import java.util.Random

/** What can go wrong, each with a chance per request, plus things that happen at set times. */
internal class Trouble(
    val perRequest: Double = 0.0,
    /** Seconds after which nothing goes wrong any more. */
    val until: Double = Double.MAX_VALUE,
    val kinds: List<Kind> = Kind.entries,
) {
    enum class Kind {
        LOST_CHARACTERS, DOUBLE_CHARACTER, LOST_FRAME, SWAPPED_FRAMES, WAIT_THEN_ANSWER, BUSY, NO_DATA, ERROR_WORD,
        ERROR_AT_LINE_END, LATE, SILENT, OTHER_COMPUTER, OLD_ANSWER, NUL_BYTES, RESET, QUICK_RESET,
    }
}

/**
 * SIMULATED OBDLink and car, character by character. Unlike [Car] it does not know what the app means to do.
 * It behaves as the ELM327 and STN1100 manuals say: echo, headers and protocol are at their defaults after a power dip,
 * an empty line repeats the last request, a character stops a busy adapter and the first few are lost, spaces are
 * ignored, an odd last digit is a reply count. Replies arrive at 115200 baud in the small portions of the USB chip.
 *
 * [heard] is what counts: the bytes that reached the car, whatever the app thought it was sending.
 * How the owner's own adapter and car behave can only be seen in the car.
 */
internal class WireCar(
    val pace: FakePace, private val source: Source, seed: Long, private val trouble: Trouble = Trouble(), private val style: Style = Style.CAN,
    /** Over the air: everything is late, the answers come in lumps, and now and then one hangs. */ private val radio: Boolean = false,
) : SerialLink {
    /** The kinds of connection, with the adapter command that picks each one and the request address it needs. */
    enum class Style(val pick: String, val address: String) { CAN("ATTP6", "7E0"), LONG("ATTP7", "18DB33F1"), PWM("ATTP1", "616AF1"), VPW("ATTP2", "686AF1"), ISO("ATTP3", "686AF1"), KWP("ATTP4", "C133F1"), FAST("ATTP5", "C133F1") }
    private val kwp = style == Style.KWP || style == Style.FAST
    private val kLine = style == Style.ISO || kwp

    /** Where the engine computer answers from. Real cars were seen with 09 and 13 instead of 10. */
    private val engine = if (style == Style.LONG) 0x10 + (seed % 2).toInt() else listOf(0x10, 0x11, 0x09, 0x13)[(seed and 3).toInt()]
    private val can = style == Style.CAN || style == Style.LONG
    private var picked = "" // The connection the app chose. Empty: the adapter's own choice.

    /** A transmission computer that answers some requests too. Not on the Edge, which asks the engine computer alone. */
    var second = false

    /** The last frame of a long reply is filled up when short ones are cut, or the other way round, as the vLinker FD seems to do it. */
    var mixed = false

    /** Requests that came sooner after an answer than the one-wire standard allows. */
    var tooSoon = 0

    /** The same, when only the Enter of an adapter command got through and the adapter repeated its last request. */
    var repeatedSoon = 0
    private var answeredAt = -1.0

    /** Trouble codes as numbers per mode: 3 stored, 7 pending, 10 permanent. A mode that is absent is not answered. */
    var codes: Map<Int, List<Int>> = mapOf(3 to emptyList(), 7 to emptyList(), 10 to emptyList())

    /** Distance since clearing in km when the simulated clock starts at 100, or null when it does not tell. It grows by 1 every [KM_S] seconds. */
    var clearedKm: Int? = null
    fun clearedAt(at: Double) = clearedKm?.let { minOf(65535, it + ((at - 100) / KM_S).toInt()) }

    /** The freeze frame: the code as a number (0: nothing saved) and values by reading. Null: this car does not answer mode 02. */
    var frozen: Pair<Int, Map<String, Double>>? = null

    /** Its own test results per monitor, each one test, unit, value, lowest, highest. Null: it does not answer mode 06. */
    var results: Map<Int, List<List<Int>>>? = null

    /** Its own number, made up by the test. Null: it does not answer mode 09. */
    var number: String? = null

    /** What the adapter and the car can do. All of it is a guess: only the real ones can tell. */
    var stn = seed % 4 != 3L
    var longCommand = seed % 5 != 4L
    var packs = seed % 3 != 2L
    /** The body computer is heard only after the adapter was told its address. */
    var needsPair = seed % 2 == 1L
    private var pair = false
    var onlyMoving = false
    /** Battery days and charge. Null: the body computer does not know these codes. */
    var battery: Pair<Int, Int>? = null
    private val atBody get() = header == "726"

    /** The level of the dash light, which the body computer sends by itself twice a second. Null: this car does not. */
    var dash: ((Double) -> Int)? = null

    /** The adapter passes on only the dash light, until ATD or a power dip. */
    var deaf = false

    /** Requests to the car whose answer the adapter would have hidden. */
    var unheard = 0

    /** When the adapter began to listen. */
    val listened = ArrayList<Double>()

    /** Requests that never get a readable answer. */
    var garbled: Set<String> = emptySet()

    private var opened = false // The slow start of the older ISO connection.
    val saysNothingWithoutCodes = Random(seed + 7).nextBoolean()

    /** The value of a reading at a time, in the units of the CSV. Null when this car does not have it. */
    fun interface Source { fun value(key: String, now: Double): Double? }

    class Heard(val at: Double, val header: String, val bytes: List<Int>, val setUp: Boolean)
    class Told(val at: Double, val key: String, val value: Double)

    val heard = ArrayList<Heard>()
    val told = HashMap<String, ArrayList<Told>>()
    val happened = java.util.EnumMap<Trouble.Kind, Int>(Trouble.Kind::class.java)
    var requests = 0
    var volts = { 14.1 }
    var awake = true
    var present = true
    var resetAt = -100.0

    /** One list says two bytes for the selector switches, another three. */
    private val longSelector = seed % 2 == 1L

    private val random = Random(seed)
    private val padded = random.nextInt(4) != 0 // The manuals allow both: frames filled up to 8 bytes, or cut to size.
    private val spaces = random.nextBoolean()
    private val lineEnd = if (random.nextBoolean()) "\r\n" else "\r"
    private val countsFrames = random.nextBoolean()
    private val spaceInterrupts = random.nextBoolean()

    private class Out(val at: Double, val byte: Int, /** When the phone gets it over the air. */ val lands: Double)
    private val air = Random(seed + 99)
    private var lump = 0.0
    override val lagMs get() = if (radio) 150 else 0

    /** Everything within one slot lands together. */
    private fun landing(at: Double): Double {
        if (!radio) return at
        if (at + .008 > lump) lump = at + .008 + air.nextDouble() * .025 + if (air.nextInt(40) == 0) air.nextDouble() * .11 else 0.0
        return lump
    }
    private fun out(at: Double, byte: Int) = Out(at, byte, landing(at))
    private val out = ArrayList<Out>()
    private var line = StringBuilder()
    private var baud = 0
    private var busyUntil = 0.0
    private var deafUntil = 0.0
    private var last = ""
    private var echo = true
    private var headers = false
    private var protocol = false
    private var adaptive = true
    private var quickOnes = 0

    /** Long replies that ended after their first part because the adapter had shortened its waiting time, as the real one did. */
    var cutShort = 0
    private var header = "7DF"
    private var previous: List<String> = emptyList()

    val opener = object : LinkOpener {
        override fun speeds(): List<Int> = if (radio) listOf(115200) else super.speeds()
        override fun open(baud: Int): SerialLink? = if (present) this@WireCar.also { this@WireCar.baud = baud } else null
    }

    private fun put(text: String, at: Double): Double {
        var time = maxOf(at, out.lastOrNull()?.at ?: 0.0)
        for (c in text) { time += CHAR_S; out.add(out(time, c.code)) }
        return time
    }

    /** What was not said yet is never said, and holds up nothing that comes after it. */
    private fun drop(at: Double) {
        out.removeAll { it.at > at }
        lump = out.lastOrNull()?.lands ?: 0.0
    }

    /** Power dip, as when the engine is cranked. */
    fun reset(boot: Double, at: Double = pace.now()) {
        opened = false
        drop(at)
        resetAt = at
        deafUntil = at + boot
        echo = true; headers = false; protocol = false; adaptive = true; quickOnes = 0; header = "7DF"; picked = ""; last = ""; pair = false; deaf = false
        line = StringBuilder()
        busyUntil = put("\r\r${NAME}\r\r>", at + boot)
    }

    override fun write(bytes: ByteArray) {
        if (!present) throw IOException("unplugged")
        var at = pace.now() + if (radio) .005 + air.nextDouble() * .02 else 0.0
        for (byte in bytes) { at += CHAR_S; hear((byte.toInt() and 255).toChar(), at) }
    }

    private fun hear(c: Char, at: Double) {
        if (at < deafUntil) return
        if (baud != 115200) { // At the wrong speed one character looks like another, and never like Enter.
            line.append('#')
            if (random.nextInt(3) == 0) out.add(out(at, 0xF8))
            return
        }
        if (at < busyUntil) {
            if (c == ' ' && !spaceInterrupts) return
            drop(at)
            line = StringBuilder()
            deafUntil = at + random.nextInt(6) * CHAR_S + CHAR_S / 2 // This character and up to five more are lost.
            busyUntil = put("STOPPED$lineEnd$lineEnd>", at)
            busyUntil = at // It listens while it prints.
            return
        }
        if (c == '\r') { val said = line.toString(); line = StringBuilder(); process(said, at) }
        else if (c.code > 32) line.append(c.uppercaseChar())
    }

    private fun process(said: String, at: Double) {
        if (echo) put("$said\r", at)
        val command = said.ifEmpty { last }
        last = command
        if (command.isEmpty()) { busyUntil = put(">", at); return }
        if (command.startsWith("AT")) {
            val answer = when (command) {
                "ATI" -> NAME
                "ATRV" -> "%.1fV".format(java.util.Locale.ROOT, volts()).also {
                    told.getOrPut(command) { ArrayList() }.add(Told(at, command, it.dropLast(1).toDouble()))
                }
                "ATE0" -> { echo = false; "OK" }
                "ATM0", "ATCAF1", "ATST22", "ATCAF0", "ATCSM1" -> "OK"
                "ATCRA3B3" -> { deaf = true; "OK" }
                "ATD" -> { deaf = false; echo = true; headers = false; protocol = false; picked = ""; adaptive = true; quickOnes = 0; header = "7DF"; "OK" }
                "ATMA" -> {
                    listened.add(at)
                    var time = at + random.nextDouble() * .5
                    while (time < at + 5) { // A whole message only when it is the one asked for, with its number before it.
                        dash?.let { level -> if (deaf && headers && picked == "ATTP6") put("3B3 44 88 54 %02X 10 00 00 02$lineEnd".format(level(time)).let { if (spaces) it else it.replace(" ", "") }, time) }
                        time += .5
                    }
                    busyUntil = put("BUFFER FULL$lineEnd$lineEnd>", at + 5)
                    return
                }
                "ATAT0" -> { adaptive = false; "OK" }
                "ATAT1" -> { adaptive = true; quickOnes = 0; "OK" }
                "ATTP1", "ATTP2", "ATTP3", "ATTP4", "ATTP5", "ATTP6", "ATTP7" -> {
                    protocol = command == style.pick
                    picked = command
                    opened = false
                    header = when (command) { "ATTP6" -> "7DF"; "ATTP7" -> "18DB33F1"; "ATTP1" -> "616AF1"; "ATTP2", "ATTP3" -> "686AF1"; else -> "C133F1" }
                    "OK"
                }
                "ATH1" -> { headers = true; "OK" }
                "ATSH726" -> { header = "726"; "OK" }
                "ATSH7E0" -> { header = command.drop(4); "OK" }
                else -> "?"
            }
            busyUntil = put("$answer$lineEnd$lineEnd>", at + .001)
            return
        }
        if (stn && (command in setOf("STI", "STCCFCP") || command.startsWith("STCAFCP"))) {
            if (command == "STCCFCP") pair = false else if (command == "STCAFCP726,72E") pair = true
            busyUntil = put("${if (command == "STI") "STN1130 v4.0.1 SIMULATED" else "OK"}$lineEnd$lineEnd>", at + .001)
            return
        }
        LONG_COMMAND.matchEntire(command)?.takeIf { stn && longCommand }?.let { said1 ->
            ask(said1.groupValues[1].chunked(2).map { it.toInt(16) }, said1.groupValues[2].toInt(), at, repeated = said.isEmpty())
            return
        }
        if (command.length < 2 || command.any { it !in "0123456789ABCDEF" }) { busyUntil = put("?$lineEnd$lineEnd>", at + .001); return }
        val count = if (command.length % 2 == 1) command.last().digitToInt(16) else 0
        ask(command.take(command.length / 2 * 2).chunked(2).map { it.toInt(16) }, count, at, repeated = said.isEmpty())
    }

    private fun ask(bytes: List<Int>, count: Int, at: Double, repeated: Boolean) {
        requests++
        if (deaf) unheard++
        if (kLine && opened && at - answeredAt < .0549) { if (repeated) repeatedSoon++ else tooSoon++ }
        // With the wrong connection nothing gets to the car.
        val reached = protocol || can && picked.isEmpty()
        if (reached) heard.add(Heard(at, header, bytes, !echo && headers && protocol && !deaf && (header == style.address || can && atBody)))
        val frames = if (!awake || !reached) emptyList() else if (atBody) bodyFrames(bytes) else framesOf(bytes, at)
        var texts = frames.map { frame -> text(frame) }
        if (second && !can && frames.isNotEmpty() && bytes in listOf(listOf(1, 0), listOf(1, 0x0D), listOf(3))) {
            val own = if (bytes[0] == 3) listOf(7, 0x43, 7, 0, 0, 0, 0, 0) else listOf(2 + frames[0].size - 3, 0x41, bytes[1]) + List(frames[0].size - 3) { 0x11 }
            texts = (texts + text(own, other = true)).shuffled(random)
        }
        if (second && style == Style.LONG && frames.isNotEmpty() && (bytes == listOf(1, 0) || bytes[0] == 1 && 0x0D in bytes || bytes == listOf(3))) {
            val own = if (bytes[0] == 3) listOf(2, 0x43, 0) else if (0x0D in bytes) listOf(3, 0x41, 0x0D, 0x11) else listOf(6, 0x41, 0, 0x11, 0x11, 0x11, 0x11)
            texts = (listOf(text(own, other = true)) + texts).let { if (random.nextBoolean()) it else it.drop(1) + it[0] }
        }
        if (bytes.joinToString("") { "%02X".format(it) } in garbled) texts = listOf("DATA ERROR")
        var wait = .002 + random.nextDouble() * .010 // The car thinks.
        var idle = if (count > 0) 0.0 else if (adaptive) .03 else .136 // Without a count the adapter waits for more.
        if (texts.isEmpty()) { texts = listOf(if (reached || random.nextBoolean()) "NO DATA" else if (picked in setOf("ATTP6", "ATTP7")) "CAN ERROR" else "BUS ERROR"); wait = if (adaptive) .1 else .136; idle = 0.0 } // It waits once.
        else if (count > 0 && countsFrames) texts = texts.take(count)
        if (!opened && (picked in setOf("ATTP3", "ATTP4", "ATTP5") || kLine && picked.isEmpty())) { // Woken with 5 bits a second, which takes seconds.
            val quick = picked == "ATTP5" // Woken with one short pulse.
            val done = put(if (quick) "BUS INIT: " else "BUS INIT: ...", at)
            opened = awake && protocol && kLine
            if (!opened) { busyUntil = put("${if (random.nextInt(4) == 0) "BUS BUSY" else "ERROR"}$lineEnd$lineEnd>", done + if (quick) .3 else 3.0); return }
            put("OK$lineEnd", done + if (quick) .1 else 2.4)
            wait += if (quick) .15 else 2.5
        }
        if (can && adaptive && count > 0) {
            if (texts.size == 1) quickOnes++
            else if (quickOnes >= 3) { quickOnes = 0; cutShort++; texts = texts.take(1) }
        }
        val good = texts
        var ending = "$lineEnd>"
        val kind = if (at < trouble.until && random.nextDouble() < trouble.perRequest) trouble.kinds[random.nextInt(trouble.kinds.size)] else null
        if (kind != null) happened.merge(kind, 1, Int::plus)
        var loseText = 0
        when (kind) {
            Trouble.Kind.LOST_CHARACTERS -> loseText = 1 + random.nextInt(6)
            Trouble.Kind.DOUBLE_CHARACTER -> loseText = -1 - random.nextInt(3)
            Trouble.Kind.LOST_FRAME -> if (texts.size > 1) texts = texts.filterIndexed { i, _ -> i != random.nextInt(texts.size) }
            Trouble.Kind.SWAPPED_FRAMES -> texts = texts.shuffled(random)
            Trouble.Kind.WAIT_THEN_ANSWER -> { texts = listOf(text(listOf(3, 0x7F, bytes[0], 0x78))) + texts; idle = .05 }
            Trouble.Kind.BUSY -> texts = listOf(text(listOf(3, 0x7F, bytes[0], 0x21)))
            Trouble.Kind.NO_DATA -> { texts = listOf("NO DATA"); wait = .2 }
            Trouble.Kind.ERROR_WORD -> {
                val word = ERRORS[random.nextInt(ERRORS.size)]
                texts = if (random.nextBoolean()) listOf(word) else texts.take(random.nextInt(texts.size + 1)) + word
            }
            Trouble.Kind.ERROR_AT_LINE_END -> texts = texts.mapIndexed { i, s -> if (i == texts.size - 1) "$s <${if (random.nextBoolean()) "DATA" else "RX"} ERROR" else s }
            Trouble.Kind.LATE -> wait += .3 + random.nextDouble() * 6
            Trouble.Kind.SILENT -> { busyUntil = at + 2 + random.nextDouble() * 20; return }
            Trouble.Kind.OTHER_COMPUTER -> texts = (texts + text(listOf(3, 0x41, bytes.getOrElse(1) { 0 }, 0x11), other = true)).shuffled(random)
            Trouble.Kind.OLD_ANSWER -> texts = previous.ifEmpty { texts }
            Trouble.Kind.NUL_BYTES -> ending = "\u0000$lineEnd\u0000>\u0000"
            Trouble.Kind.RESET -> { reset(.05 + random.nextDouble() * 2, at + random.nextDouble() * .02); return }
            Trouble.Kind.QUICK_RESET -> { // Right after the answer, before the next request.
                busyUntil = put(good.joinToString(lineEnd) + lineEnd + ending, at + wait)
                reset(.03 + random.nextDouble() * .1, busyUntil + random.nextDouble() * .02)
                return
            }
            null -> {}
        }
        previous = good
        var time = at + wait
        for ((i, one) in texts.withIndex()) time = put(changed(one, if (i == texts.size - 1 || random.nextBoolean()) loseText.also { loseText = 0 } else 0) + lineEnd, time + .0005)
        answeredAt = time
        busyUntil = put(ending, time + idle)
    }

    /** Loses this many characters somewhere in the text, or for a negative number sends some twice. */
    private fun changed(text: String, lose: Int): String {
        if (lose == 0) return text
        val from = random.nextInt(text.length)
        val to = minOf(text.length, from + Math.abs(lose))
        return if (lose > 0) text.removeRange(from, to) else text.substring(0, to) + text.substring(from)
    }

    private fun text(frame: List<Int>, other: Boolean = false): String {
        if (!can) {
            val from = if (other) 0x18 else engine
            val all = (if (kwp) listOf(0x80 or (frame.size - 1), 0xF1, from) else listOf(if (style == Style.PWM) 0x41 else 0x48, 0x6B, from)) + frame.drop(1)
            val shown = (if (headers) all + check(all) else all.drop(3)).map { "%02X".format(it) }
            return shown.joinToString(if (spaces) " " else "")
        }
        val full = if (mixed && frame[0] shr 4 == 2) !padded else padded
        val all = if (full) frame + List(8 - frame.size) { 0 } else frame
        val shown = all.map { "%02X".format(it) }
        val gap = if (spaces) " " else ""
        val head = if (style == Style.CAN) listOf(if (other) "7E9" else if (atBody) "72E" else "7E8") else listOf("18", "DA", "F1", if (other) "18" else "%02X".format(engine))
        return if (headers) (head + shown).joinToString(gap) else shown.drop(1).joinToString(gap)
    }

    /** Written from the standards, not from Wire.kt: J1850 as a long division, ISO as a plain sum. */
    private fun check(bytes: List<Int>): Int {
        if (kLine) return bytes.sum() % 256
        val bits = ArrayList(bytes.flatMap { byte -> (7 downTo 0).map { (byte shr it) and 1 } } + List(8) { 0 })
        for (i in 0..7) bits[i] = 1 - bits[i]
        val divisor = listOf(1, 0, 0, 0, 1, 1, 1, 0, 1)
        for (i in 0 until bits.size - 8) if (bits[i] == 1) for (j in 0..8) bits[i + j] = bits[i + j] xor divisor[j]
        return bits.takeLast(8).fold(0) { sum, bit -> sum * 2 + (1 - bit) }
    }

    private fun bodyFrames(bytes: List<Int>): List<List<Int>> {
        if (needsPair && !pair) return emptyList()
        val (days, charge) = battery ?: return listOf(listOf(3, 0x7F, bytes[0], 0x31))
        return when (bytes) {
            listOf(0x22, 0x40, 0x27) -> listOf(listOf(5, 0x62, 0x40, 0x27, days shr 8, days and 255))
            listOf(0x22, 0x40, 0x28) -> listOf(listOf(4, 0x62, 0x40, 0x28, charge))
            else -> listOf(listOf(3, 0x7F, bytes[0], 0x31))
        }
    }

    private fun framesOf(bytes: List<Int>, at: Double): List<List<Int>> {
        if (bytes[0] in listOf(3, 7, 10) && bytes.size == 1) {
            val pairs = codes[bytes[0]]?.flatMap { listOf(it shr 8, it and 255) } ?: return if (can) listOf(listOf(3, 0x7F, bytes[0], 0x11)) else emptyList()
            if (can) return split(listOf(0x40 or bytes[0], pairs.size / 2) + pairs)
            if (pairs.isEmpty() && saysNothingWithoutCodes && !kwp) return emptyList()
            return pairs.ifEmpty { listOf(0, 0) }.chunked(6).map { listOf(7, 0x40 or bytes[0]) + it + List(6 - it.size) { 0 } }
        }
        if (bytes == listOf(9, 2)) return number?.let { all -> split(listOf(0x49, 2, 1) + all.map { it.code }) } ?: if (can) listOf(listOf(3, 0x7F, 9, 0x11)) else emptyList()
        val answer = ArrayList<Int>()
        when (bytes[0]) {
            1 -> {
                val pids = bytes.drop(1).take(if (can) 6 else 1)
                if (pids.isEmpty()) return emptyList()
                if (pids == listOf(1)) return listOf(listOf(6, 0x41, 1, codes[3].orEmpty().size or (if (codes[3].isNullOrEmpty()) 0 else 0x80), 0x27, 0x65, 0x41))
                answer.add(0x41)
                for (pid in pids) {
                    val data = when {
                        pid % 32 == 0 && pid < 0x80 -> page(pid)
                        pid == 0xB0 || pid == 0xC0 || pid == 0xE0 -> toyotaPage(pid)
                        pid == 0x21 -> clearedKm?.let { listOf(it / 3 shr 8, it / 3 and 255) }
                        pid == 0x30 -> clearedKm?.let { listOf(it % 256) }
                        pid == 0x31 -> clearedAt(at)?.let { listOf(it shr 8, it and 255) }
                        else -> "01%02X".format(pid).let { key -> (if (onlyMoving && pid == 0x0D) 50.0 else source.value(key, at))?.let { encode(key, it, at) } }?.let { if (pid == 0xF9 && longSelector) it + 0 else it }
                    } ?: continue
                    answer.add(pid); answer.addAll(data)
                }
                if (answer.size == 1) return emptyList()
            }
            2 -> {
                val (code, saved) = frozen ?: return if (can) listOf(listOf(3, 0x7F, 2, 0x11)) else emptyList()
                if (bytes.size != 3 || bytes[2] != 0) return emptyList()
                val pid = bytes[1]
                val have = saved.keys.map { it.drop(2).toInt(16) } + 2
                val data = when {
                    pid == 2 -> listOf(code shr 8, code and 255)
                    code == 0 -> return emptyList()
                    pid % 32 == 0 -> bits(pid, have)
                    else -> "01%02X".format(pid).let { key -> saved[key]?.let { raw(SCALES.getValue(key), it).second } }
                } ?: return emptyList()
                answer.addAll(listOf(0x42, pid, 0) + data)
            }
            6 -> {
                val all = results ?: return listOf(listOf(3, 0x7F, 6, 0x11))
                if (bytes.size != 2) return emptyList()
                val monitor = bytes[1]
                answer.add(0x46)
                if (monitor % 32 == 0) { answer.add(monitor); answer.addAll(bits(monitor, all.keys) ?: return emptyList()) }
                else for (one in all[monitor] ?: return emptyList()) {
                    answer.addAll(listOf(monitor, one[0], one[1]))
                    for (number in one.drop(2)) { answer.add(number shr 8); answer.add(number and 255) }
                }
            }
            0x22 -> {
                if (bytes.size > 3 && !packs) return listOf(listOf(3, 0x7F, 0x22, 0x13))
                answer.add(0x62)
                for (code in bytes.drop(1).chunked(2)) {
                    val key = "22" + code.joinToString("") { "%02X".format(it) }
                    val data = source.value(key, at)?.let { encode(key, it, at) } ?: continue
                    answer.addAll(code); answer.addAll(data)
                }
                if (answer.size == 1) return listOf(listOf(3, 0x7F, 0x22, 0x31))
            }
            else -> return listOf(listOf(3, 0x7F, bytes[0], 0x11))
        }
        return split(answer)
    }

    private fun split(answer: List<Int>): List<List<Int>> {
        if (answer.size <= 7) return listOf(listOf(answer.size) + answer)
        val frames = arrayListOf(listOf(0x10 or (answer.size shr 8), answer.size and 255) + answer.take(6))
        answer.drop(6).chunked(7).forEachIndexed { i, part -> frames.add(listOf(0x20 or ((i + 1) and 15)) + part) }
        return frames
    }

    /** B0 stands for 16 readings and has two bytes, as recorded on a Corolla and a Yaris. */
    private fun toyotaPage(base: Int): List<Int>? {
        val have = TOYOTAS.filter { source.value("01%02X".format(it), 0.0) != null }
        if (have.isEmpty()) return null
        val bytes = if (base == 0xB0) 2 else 4
        val marks = have.filter { it in base + 1..base + 8 * bytes }.toMutableSet()
        if (base != 0xE0 && have.any { it > base + 8 * bytes }) marks.add(base + 8 * bytes)
        return (0 until bytes).map { byte -> (0..7).sumOf { bit -> if (base + 1 + 8 * byte + bit in marks) 0x80 shr bit else 0 } }
    }

    private fun page(base: Int): List<Int>? {
        val pids = (base + 1..base + 32).filter { pid ->
            if (pid == 0x21 || pid == 0x30 || pid == 0x31) clearedKm != null
            else if (pid % 32 == 0) (clearedKm != null && pid == 0x20) || SCALES.keys.any { it.startsWith("01") && it.drop(2).toInt(16).let { n -> n > pid && n < 0x80 } && source.value(it, 0.0) != null }
            else source.value("01%02X".format(pid), 0.0) != null
        }
        if (pids.isEmpty()) return null
        var bits = 0L
        for (pid in pids) bits = bits or (1L shl (32 - (pid - base)))
        return listOf(24, 16, 8, 0).map { ((bits shr it) and 255).toInt() }
    }

    /** Four bytes that say which of the next 32 numbers there are. The last bit: there is a next page. */
    private fun bits(base: Int, have: Collection<Int>): List<Int>? {
        if (have.none { it > base }) return null
        val marks = BooleanArray(33)
        for (n in have) if (n in base + 1..base + 32) marks[n - base] = true
        if (have.any { it > base + 32 }) marks[32] = true
        return (0..3).map { byte -> (1..8).sumOf { bit -> if (marks[byte * 8 + bit]) 1 shl (8 - bit) else 0 } }
    }

    private fun encode(key: String, value: Double, at: Double): List<Int>? {
        val scale = SCALES[key] ?: return null
        val (real, data) = raw(scale, value)
        told.getOrPut(key) { ArrayList() }.add(Told(at, key, (real - scale.add) / scale.perUnit))
        return data
    }

    /** The number that is sent, and its bytes. */
    private fun raw(scale: Scale, value: Double): Pair<Long, List<Int>> {
        val top = 1L shl (8 * scale.bytes)
        var raw = Math.round(value * scale.perUnit + scale.add)
        raw = if (scale.signed) raw.coerceIn(-top / 2, top / 2 - 1) and (top - 1) else raw.coerceIn(0, top - 1)
        val real = if (scale.signed && raw >= top / 2) raw - top else raw
        return real to (scale.bytes - 1 downTo 0).map { ((raw shr (8 * it)) and 255).toInt() } + scale.rest
    }

    override fun read(timeoutMs: Int): ByteArray {
        val deadline = pace.now() + timeoutMs / 1000.0
        while (true) {
            if (!present) throw IOException("unplugged")
            if (radio) {
                val lands = out.firstOrNull()?.lands ?: Double.MAX_VALUE
                if (lands > deadline) {
                    pace.moveTo(deadline)
                    if ((out.firstOrNull()?.lands ?: Double.MAX_VALUE) > pace.now()) return ByteArray(0)
                    continue
                }
                if (lands > pace.now()) { pace.moveTo(lands); continue }
                val some = out.takeWhile { it.lands <= pace.now() }
                out.subList(0, some.size).clear()
                return ByteArray(some.size) { some[it].byte.toByte() }
            }
            val first = out.firstOrNull()?.at
            // The USB chip hands over when it has 62 bytes, or every 4 ms.
            val ready = if (first == null) Double.MAX_VALUE else minOf(Math.ceil(first / CHIP_S) * CHIP_S, out.getOrNull(61)?.at ?: Double.MAX_VALUE)
            if (ready > deadline) {
                val before = out.size
                pace.moveTo(deadline)
                if (out.size == before || (out.firstOrNull()?.at ?: Double.MAX_VALUE) > deadline) return ByteArray(0)
                continue
            }
            if (ready > pace.now()) { pace.moveTo(ready); if (out.firstOrNull()?.at != first) continue }
            val some = out.takeWhile { it.at <= pace.now() }.take(62)
            if (some.isEmpty()) continue
            out.subList(0, some.size).clear()
            return ByteArray(some.size) { some[it].byte.toByte() }
        }
    }

    /** As UsbLink does it. */
    override fun discardInput() {
        if (!present) throw IOException("unplugged")
        out.removeAll { it.lands <= pace.now() }
        while (read(6 + lagMs).isNotEmpty()) Unit
    }

    override fun close() {}

    /** How a value becomes bytes. Written from SAE J1979, not from Protocol.kt, so a wrong formula there shows. */
    class Scale(val bytes: Int, val perUnit: Double, val add: Double = 0.0, val signed: Boolean = false, val rest: List<Int> = emptyList())

    companion object {
        const val NAME = "ELM327 v1.4b SIMULATED"
        private val LONG_COMMAND = Regex("STPXD:((?:[0-9A-F]{2})+),R:([0-9]+)")
        const val CHAR_S = 10.0 / 115200
        const val CHIP_S = .004
        /** What the bytes 27 65 41 say. */
        val CHECKS = mapOf("Misfire" to true, "Fuel system" to false, "Components" to true, "Catalyst" to false, "Fuel vapor leaks" to true,
            "O2 sensors" to true, "O2 sensor heaters" to false)
        const val KM_S = 45.0 // 80 km/h.
        private val ERRORS = listOf("CAN ERROR", "BUFFER FULL", "STOPPED", "?", "BUS ERROR", "UNABLE TO CONNECT", "FC RX TIMEOUT",
            "OUT OF MEMORY", "ACT ALERT", "LV RESET", "ERR94", "BUS INIT: ...ERROR", "FB ERROR", "BUS BUSY", "SEARCHING...")

        val TOYOTAS = listOf(0xB4, 0xBB, 0xF7, 0xF8, 0xF9, 0xFB, 0xFC, 0xFD, 0xFE)

        val SCALES: Map<String, Scale> = linkedMapOf(
            "01B4" to Scale(1, 1.0, 40.0, rest = listOf(0)), "01BB" to Scale(2, 1.0), "01F7" to Scale(1, .02), "01F8" to Scale(1, 1.0),
            "01F9" to Scale(2, 1.0), "01FB" to Scale(1, 1.0), "01FC" to Scale(1, .02), "01FD" to Scale(1, .02), "01FE" to Scale(1, .02),
            "011F" to Scale(2, 1.0),
            "0103" to Scale(1, 1.0, rest = listOf(0)), "0104" to Scale(1, 2.55), "0105" to Scale(1, 1.0, 40.0),
            "0106" to Scale(1, 1.28, 128.0), "0107" to Scale(1, 1.28, 128.0), "010B" to Scale(1, 1.0), "010C" to Scale(2, 4.0),
            "010D" to Scale(1, 1.0), "010E" to Scale(1, 2.0, 128.0), "010F" to Scale(1, 1.0, 40.0), "0111" to Scale(1, 2.55),
            "0115" to Scale(1, 200.0, rest = listOf(255)), "0123" to Scale(2, .1), "012E" to Scale(1, 2.55), "012F" to Scale(1, 2.55),
            "0133" to Scale(1, 1.0), "0134" to Scale(2, 32768.0, rest = listOf(128, 7)), "013C" to Scale(2, 10.0, 400.0),
            "0108" to Scale(1, 1.28, 128.0), "0109" to Scale(1, 1.28, 128.0), "0110" to Scale(2, 100.0),
            "0114" to Scale(1, 200.0, rest = listOf(128)), "0118" to Scale(1, 200.0, rest = listOf(128)), "0119" to Scale(1, 200.0, rest = listOf(255)),
            "0142" to Scale(2, 1000.0), "0144" to Scale(2, 32768.0), "0146" to Scale(1, 1.0, 40.0), "0149" to Scale(1, 2.55),
            "0143" to Scale(2, 2.55), "0154" to Scale(2, 1000.0, signed = true), "0145" to Scale(1, 2.55), "015E" to Scale(2, 20.0),
            // Ford's own: from the same public list as the app, so this proves the handling, not the formulas.
            "22033E" to Scale(2, 1 / .0076285), "220466" to Scale(2, 128.0), "2203DC" to Scale(2, .1),
            "221E14" to Scale(2, 4.0, signed = true), "2205FC" to Scale(2, 64.0, signed = true), "220548" to Scale(2, 2.0, signed = true), "221E1C" to Scale(2, 16.0, signed = true),
            "220318" to Scale(2, 16.0, signed = true), "2203E8" to Scale(2, 16384.0, signed = true),
            "220345" to Scale(4, 1.0), "2205AE" to Scale(1, 1.0), "22031B" to Scale(2, 16.0, signed = true), "220580" to Scale(1, 2.55), "22DD01" to Scale(3, 1.0),
        )
    }
}
