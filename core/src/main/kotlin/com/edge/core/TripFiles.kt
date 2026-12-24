package com.edge.core

import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** What the trip files need from the phone's storage. Tests replace it to simulate a full or broken one. */
internal open class Storage {
    /** Returns once the data is really on the storage chip. */
    open fun sync(file: FileDescriptor) = file.sync()
    open fun freeBytes(folder: File): Long = folder.usableSpace
}

private const val PARTIAL = ".csv.partial"

/** Replaces the file in one step, so a kill leaves either the old or the new one. */
internal fun writeJson(path: File, value: Map<String, Any?>, storage: Storage) {
    val temporary = File(path.path + ".tmp")
    FileOutputStream(temporary).use { stream ->
        stream.write(toJson(value).toByteArray())
        storage.sync(stream.fd)
    }
    Files.move(temporary.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    try { // The new name must also survive a power cut. Windows cannot do this, Android can.
        FileChannel.open(path.absoluteFile.parentFile.toPath(), StandardOpenOption.READ).use { it.force(true) }
    } catch (e: IOException) {
        // The file itself is safe.
    }
}

/** A missing or damaged file counts as empty. It must not stop the recorder. */
internal fun readJson(path: File): Map<String, Any?> {
    val value = try {
        parseJson(path.readText())
    } catch (e: IOException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
    val found = LinkedHashMap<String, Any?>()
    if (value is Map<*, *>) for ((key, item) in value) found[key.toString()] = item
    return found
}

/** Finishes trips cut short by a kill or an empty battery. Only an incomplete last line is dropped. */
internal fun recoverPartials(folder: File, storage: Storage) {
    for (part in folder.listFiles().orEmpty().filter { it.name.endsWith(PARTIAL) }.sortedBy { it.name }) {
        try {
            recoverPartial(part, storage)
        } catch (e: IOException) {
            // Storage full or damaged. The others still count, and so does the next drive. Tried again later.
        }
    }
}

private fun recoverPartial(part: File, storage: Storage) {
    val name = part.name.removeSuffix(PARTIAL)
    var lines = 0
    var lastLine = 0L // Where the last whole line starts.
    var end = 0L // Just after the last whole line.
    // Read in pieces: a long trip does not fit in a phone app's memory. A power cut can leave zero bytes
    // where the last rows were being written, so nothing after the first of those counts.
    part.inputStream().buffered().use { stream ->
        var at = 0L
        while (true) {
            val byte = stream.read()
            if (byte <= 0) break // End of file (-1) or a zero byte.
            at++
            if (byte == '\n'.code) {
                lines++
                lastLine = end
                end = at
            }
        }
    }
    if (lines < 4) {
        Files.move(part.toPath(), File(part.parentFile, "$name.csv.empty").toPath(), StandardCopyOption.REPLACE_EXISTING)
        return
    }
    val seconds = RandomAccessFile(part, "rw").use { file ->
        if (file.length() != end) {
            file.setLength(end)
            storage.sync(file.fd)
        }
        val start = ByteArray(minOf(40L, end - lastLine).toInt())
        file.seek(lastLine)
        file.readFully(start)
        String(start, Charsets.ISO_8859_1).substringBefore(',').trim().toDoubleOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
    }
    val info = File(part.parentFile, "$name.json")
    val trip = LinkedHashMap<String, Any?>(readJson(info))
    if (trip.isEmpty()) trip["id"] = name
    trip["ended"] = "power lost"
    trip["rows"] = lines - 1
    trip["seconds"] = seconds
    writeJson(info, trip, storage)
    Files.move(part.toPath(), File(part.parentFile, "$name.csv").toPath())
}

internal fun countLines(path: File): Int {
    var lines = 0
    path.inputStream().use { stream ->
        val piece = ByteArray(65536)
        while (true) {
            val size = stream.read(piece)
            if (size < 0) return lines
            for (i in 0 until size) if (piece[i] == '\n'.code.toByte()) lines++
        }
    }
}
