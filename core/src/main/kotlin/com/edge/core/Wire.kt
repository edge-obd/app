package com.edge.core

/*
 * How engine computers put their replies on the wire, as the adapter prints them with headers on. One [Wire] per kind
 * of connection. What a damaged reply looks like differs, so each one decides for itself what it can trust.
 */

private val NOBODY = setOf("CAN ERROR", "BUS ERROR", "BUS BUSY", "FB ERROR", "UNABLE TO CONNECT")

internal interface Wire {
    /** How many readings one request may ask for. */
    val perRequest: Int

    /** How long the first answer after the setup may take, in ms. Some connections are opened slowly. Null: like any other. */
    val wakeMs: Int?

    /** The shortest pause between an answer and the next request, in seconds. */
    val gapS: Double

    /** Requests go to the engine computer alone, so no other one answers. */
    val direct: Boolean get() = false

    /** Whether the adapter may be told how many replies to wait for. */
    val counts: Boolean get() = true

    /** Whether exactly one computer answered. Only then may the adapter be told to stop waiting after one reply. */
    fun alone(lines: List<String>): Boolean

    /** The adapter could not open the connection. It may be the wrong kind for this car. */
    fun notOpened(lines: List<String>): Boolean

    /** Nobody there: a clear sign of the wrong kind of connection, or of a car that is off. A damaged reply is no such sign. */
    fun nobody(lines: List<String>): Boolean = notOpened(lines) || lines.isNotEmpty() && lines.all { it == "NO DATA" || it in NOBODY }

    /** Takes out what the adapter says while it opens the connection. */
    fun clean(lines: List<String>): List<String>

    /** The data bytes of the engine computer's one reply. Empty when it is not whole. [fill] and [end]: what [filling] and [ending] showed so far. */
    fun payload(lines: List<String>, fill: Int, end: Int = 0): IntArray

    /** The trouble codes in a reply to mode 03, 07 or 0A. Null when it is not whole. */
    fun codes(lines: List<String>, mode: String, fill: Int, end: Int = 0): List<String>?

    /** A whole, readable "no". */
    fun refused(lines: List<String>, mode: String): Boolean

    /** Whether frames are filled to a fixed size (1), cut to size (-1), or it does not show (0). */
    fun filling(lines: List<String>): Int

    /** The same for the last frame of a long reply, which some adapters print the other way. */
    fun ending(lines: List<String>): Int = 0
}

/** CAN, on nearly every car from 2008 on. */
internal class CanWire(override val direct: Boolean, /** The addresses an engine computer may answer from, likeliest first. */ private vararg val engines: String) : Wire {
    private fun from(lines: List<String>): String {
        val all = lines.map { it.replace(" ", "") }
        return engines.firstOrNull { from -> all.any { it.startsWith(from) } } ?: engines[0]
    }

    override val perRequest = 6
    override val wakeMs: Int? = null
    override val gapS = 0.0
    override fun alone(lines: List<String>) = direct || lines.map { it.replace(" ", "").take(engines[0].length) }.distinct().size == 1
    override fun notOpened(lines: List<String>) = false
    override fun clean(lines: List<String>) = lines
    override fun payload(lines: List<String>, fill: Int, end: Int) = payload(lines, fill, from(lines), end)
    override fun refused(lines: List<String>, mode: String) = refused(lines, mode, from(lines))
    override fun filling(lines: List<String>) = filling(lines, from(lines))
    override fun ending(lines: List<String>) = ending(lines, from(lines))

    /** The reply says how many codes follow, so none can go missing unseen. */
    override fun codes(lines: List<String>, mode: String, fill: Int, end: Int): List<String>? {
        val data = payload(lines, fill, end)
        if (data.size < 2 || data[0] != (0x40 or mode.toInt(16)) || data.size != 2 + 2 * data[1]) return null
        return codesIn(data.drop(2))
    }
}

/** With 11-bit addresses, as most cars have it. */
internal val Can = CanWire(true, "7E8")

/** The body computer of the Edge. */
internal val BodyCan = CanWire(true, "72E")

/** With 29-bit addresses, as many Hondas have it. All computers are asked at once, so others may answer too. */
internal val LongCan = CanWire(false, "18DAF110", "18DAF111")

/**
 * The connections before CAN: three header bytes, up to seven data bytes and a check byte in every message. The check
 * byte finds nearly every damaged message, so no lengths have to be learned.
 */
internal class Older(override val wakeMs: Int?, override val gapS: Double, override val counts: Boolean = true, private val check: (List<Int>) -> Int) : Wire {
    override val perRequest = 1
    override fun filling(lines: List<String>) = 0

    override fun clean(lines: List<String>) = lines.mapNotNull { line ->
        OPENING.matchAt(line, 0)?.let { line.substring(it.value.length).trim().ifEmpty { null } } ?: line.takeUnless { OPENING.matchesAt(it, 0) }
    }

    override fun notOpened(lines: List<String>) = lines.any { it.startsWith("BUS INIT") && (it.endsWith("ERROR") || it.endsWith("BUSY")) || it == "UNABLE TO CONNECT" }

    override fun alone(lines: List<String>) = whole(lines).orEmpty().map { it[2] }.distinct().size == 1

    /** Every message with its header and without its check byte. Null when any is damaged. */
    private fun whole(lines: List<String>): List<List<Int>>? {
        val found = ArrayList<List<Int>>()
        for (line in lines) {
            val text = line.replace(" ", "")
            if (text == "NODATA") continue
            if (text.length !in 10..22 || text.length % 2 != 0 || text.any { it !in "0123456789ABCDEF" }) return null
            val raw = text.chunked(2).map { it.toInt(16) }
            if (check(raw.dropLast(1)) != raw.last()) return null
            // To the tester: 6B by the older standards, F1 (its address) by ISO 14230.
            if (raw[1] != 0x6B && raw[1] != 0xF1) return null
            // ISO 14230 puts the number of data bytes in the first header byte.
            if (raw[0] >= 0x80 && raw[0] and 0x3F != raw.size - 4) return null
            found.add(raw.dropLast(1))
        }
        return found
    }

    /**
     * The data of every message of the engine computer. Null when any message is damaged. Most engine computers answer
     * from 10 to 17. Some real ones answer from another address, such as 09. Then it is the lowest that is no transmission.
     */
    private fun messages(lines: List<String>): List<List<Int>>? {
        val all = whole(lines) ?: return null
        val from = all.map { it[2] }.distinct().sorted()
        val engine = from.firstOrNull { it in ENGINE } ?: from.firstOrNull { it !in TRANSMISSION }
        return all.filter { it[2] == engine }.map { it.drop(3) }
    }

    override fun payload(lines: List<String>, fill: Int, end: Int): IntArray {
        val answers = messages(lines).orEmpty().filter { it[0] != 0x7F }.distinct()
        return if (answers.size == 1) answers[0].toIntArray() else IntArray(0) // Two that differ: which one is right?
    }

    /** Three codes in each message, filled up with zeros. How many messages there are is not said. */
    override fun codes(lines: List<String>, mode: String, fill: Int, end: Int): List<String>? {
        val answers = messages(lines)?.filter { it[0] != 0x7F }
        if (answers.isNullOrEmpty() || answers.any { it.size != 7 || it[0] != (0x40 or mode.toInt(16)) }) return null
        return codesIn(answers.flatMap { it.drop(1) }).distinct()
    }

    override fun refused(lines: List<String>, mode: String): Boolean {
        if (lines.isEmpty()) return false
        val said = messages(lines) ?: return false
        return said.all { it.size >= 2 && it[0] == 0x7F && it[1] == mode.toInt(16) && it.last() != 0x78 } // 78 is "wait".
    }

    /** One message as the adapter prints it. For the simulated car. */
    fun line(data: IntArray): String {
        val bytes = listOf(0x48, 0x6B, 0x10) + data.toList()
        return (bytes + check(bytes)).joinToString(" ") { "%02X".format(java.util.Locale.ROOT, it) }
    }

    companion object {
        private val ENGINE = 0x10..0x17
        private val TRANSMISSION = 0x18..0x1F
        private val OPENING = Regex("BUS INIT: ?(\\.\\.\\.)? ?OK")

        /** J1850: a check over all bits (CRC-8, polynomial 1D). */
        fun crc(bytes: List<Int>): Int {
            var crc = 0xFF
            for (byte in bytes) {
                crc = crc xor byte
                repeat(8) { crc = if (crc and 0x80 != 0) ((crc shl 1) xor 0x1D) and 0xFF else (crc shl 1) and 0xFF }
            }
            return crc xor 0xFF
        }

        /** ISO 9141-2 and ISO 14230: the sum of all bytes. */
        fun sum(bytes: List<Int>): Int = bytes.sum() and 0xFF
    }
}

/** Two bytes per code: the first two bits are the letter. 0000 is no code. */
internal fun codesIn(bytes: List<Int>): List<String> = bytes.chunked(2).filter { it.size == 2 && (it[0] or it[1]) != 0 }
    .map { (high, low) -> "PCBU"[high shr 6] + "%X%X%02X".format(java.util.Locale.ROOT, (high shr 4) and 3, high and 15, low) }

// ---- CAN frames ------------------------------------------------------------------------------

private val FRAMES = listOf("7E8", "72E", "18DAF110", "18DAF111").associateWith { Regex("$it(?:[0-9A-F]{2}){2,8}") }

/**
 * Joins one PCM reply, which may span several CAN frames (ISO 15765-2). Empty when it is not whole.
 * Echoes, other controllers, negative responses and malformed frames are skipped.
 *
 * An adapter prints frames either always filled up to 8 bytes ([fill] above 0) or cut to size (below 0). Any other
 * length means that characters were lost or doubled on the way, and then a wrong byte could pass for a reading.
 *
 * MEASURED on 2026-12-27 with a vLinker FD in the car: every reply whose last frame was not full was refused, while short ones and the
 * one that ends with a full frame were taken. So the last frame may be printed the other way, once that was seen twice more than not: [end].
 */
internal fun payload(lines: List<String>, fill: Int = 0, from: String = "7E8", end: Int = 0): IntArray {
    val whole = FRAMES.getValue(from)
    val nothing = IntArray(0)
    var data = nothing
    var length = 0
    var sequence = 0
    for (line in lines) {
        val frame = line.replace(" ", "")
        if (!whole.matches(frame)) continue
        val raw = IntArray((frame.length - from.length) / 2) { frame.substring(from.length + 2 * it, from.length + 2 + 2 * it).toInt(16) }
        val kind = raw[0] shr 4
        if (kind == 0 && raw[1] == 0x7F) continue // "Not ready yet" may be followed by the real answer.
        if (kind == 0 && length == 0) {
            return if (fits(raw.size, 1 + raw[0], fill) && raw[0] in 1 until raw.size) raw.copyOfRange(1, 1 + raw[0]) else nothing
        }
        if (kind == 1 && length == 0) {
            if (raw.size != 8) return nothing
            length = ((raw[0] and 15) shl 8) or raw[1]
            data = raw.copyOfRange(2, raw.size)
            sequence = 1
        } else if (kind == 2 && length > 0) {
            if ((raw[0] and 15) != (sequence and 15)) return nothing // A lost frame would shift every later value.
            if (!fits(raw.size, minOf(8, 1 + length - data.size), if (knownEnd(end)) end else fill)) return nothing
            data += raw.copyOfRange(1, raw.size)
            sequence++
            if (data.size >= length) return data.copyOf(length)
        }
    }
    return nothing
}

/** Whether a frame has the right length: 8 bytes when filled, [cut] when not, either when it is not known yet. */
private fun fits(size: Int, cut: Int, fill: Int) = (fill >= 0 && size == 8) || (fill <= 0 && size == cut)

/** Whether this reply shows frames filled up to 8 bytes (1), cut to size (-1), or neither (0). */
internal fun filling(lines: List<String>, from: String = "7E8"): Int {
    for (line in lines) {
        val frame = line.replace(" ", "")
        if (!FRAMES.getValue(from).matches(frame)) continue
        val length = frame.substring(from.length, from.length + 2).toInt(16)
        val size = (frame.length - from.length) / 2
        if (length in 1..6) return if (size == 8) 1 else if (size == 1 + length) -1 else 0
    }
    return 0
}

/** Whether these lines are nothing but the first frame of a longer reply. */
internal fun firstOnly(lines: List<String>, from: String = "7E8"): Boolean {
    val frame = lines.singleOrNull()?.replace(" ", "") ?: return false
    return FRAMES.getValue(from).matches(frame) && frame.length == from.length + 16 && frame[from.length] == '1'
}

internal fun knownEnd(end: Int) = end >= 2 || end <= -2

/** Whether the last frame of a long reply is filled up to 8 bytes (1), cut to size (-1), or it does not show (0). */
internal fun ending(lines: List<String>, from: String = "7E8"): Int {
    var left = 0
    var next = 0
    for (line in lines) {
        val frame = line.replace(" ", "")
        if (!FRAMES.getValue(from).matches(frame)) continue
        val size = (frame.length - from.length) / 2
        val first = frame.substring(from.length, from.length + 2).toInt(16)
        if (first shr 4 == 1 && next == 0) {
            if (size != 8) return 0
            left = ((first and 15) shl 8) + frame.substring(from.length + 2, from.length + 4).toInt(16) - 6
            next = 1
        } else if (first shr 4 == 2 && next > 0) {
            if ((first and 15) != (next and 15)) return 0
            if (left < 7) return if (size == 8) 1 else if (size == 1 + left) -1 else 0
            if (size != 8 || left == 7) return 0
            left -= 7
            next++
        }
    }
    return 0
}

/** How a reply looked, without what it said: every digit is an x, except the first of a CAN frame, which tells its place in the reply. */
internal fun shape(lines: List<String>): String = lines.take(8).joinToString(" | ") { line ->
    val at = if (line.startsWith("7E8")) 3 + (if (line.getOrNull(3) == ' ') 1 else 0) else -1
    line.take(40).mapIndexed { i, c -> if (i < 3 && at > 0 || i == at) c else if (c in '0'..'9' || c in 'A'..'F') 'x' else c }.joinToString("")
}

internal fun bigEndian(data: IntArray): Long = data.fold(0L) { sum, byte -> (sum shl 8) or byte.toLong() }

/** A whole, readable "no" to a request of this mode: NO DATA or a negative response. "Wait" (78) is not a "no". */
internal fun refused(lines: List<String>, mode: String, from: String = "7E8"): Boolean {
    val answers = lines.map { it.replace(" ", "") }.filterNot { it.startsWith("${from}037F${mode}78") }
    return answers.isNotEmpty() && answers.all {
        it == "NODATA" || (it.length >= from.length + 8 && it.startsWith("${from}037F$mode") && FRAMES.getValue(from).matches(it))
    }
}
