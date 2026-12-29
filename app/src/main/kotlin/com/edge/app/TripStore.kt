package com.edge.app

import android.content.Context
import android.util.Log
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.studyFiles
import com.edge.core.studyTrip
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** WAITING: has its name there, but the cloud has not confirmed it. OUT: deleted there or refused, and not to be sent again. */
enum class InCloud { WAITING, SENT, OUT }

/** What a trip is called in the cloud. */
data class CloudMark(val name: String, val state: InCloud)

/** One finished trip: the CSV and, next to it, its JSON details. */
data class Trip(
    val csv: File,
    val info: File?,
    val startMillis: Long?,
    val seconds: Double?,
    val rows: Int?,
    val ended: String?,
    val uploaded: Boolean,
    val cloud: CloudMark? = null,
    /** Its readings were cleared from this phone and are only in the cloud. */
    val archived: Boolean = false,
) {
    val id: String get() = csv.nameWithoutExtension
    /** The time it began, as it stands in its name: the same for every car. */
    val order: String get() = id.substringAfter("_USB_")
    val car: CarProfile get() = Cars.ofFile(csv.name)
    val files: List<File> get() = listOfNotNull(csv, info)
}

/** Finished trips in one folder. A file still being recorded ends in .partial and is not listed. */
class TripStore(private val folder: File) {
    fun list(): List<Trip> = folder.listFiles().orEmpty()
        .filter { it.isFile && Cars.TRIP_NAME.matches(it.name) }
        .sortedByDescending { it.name }
        .map(::read)

    /** Those whose readings are only in the cloud, the newest first. What is known about each stays here: [clear]. */
    fun archived(): List<Trip> = folder.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(ARCHIVED) }.map { File(folder, it.name.removeSuffix(ARCHIVED) + ".csv") }
        .filter { !it.exists() && Cars.TRIP_NAME.matches(it.name) }
        .map(::read).sortedByDescending { it.order }

    /**
     * Takes only the large files away: the readings, and the tags made from them. The details stay, with the time, the trouble codes and the battery, because
     * the copy in the cloud is not whole. So does what Health needs, which must have been written to [memory] before. Only [Archive] calls this.
     */
    internal fun clear(trip: Trip): Boolean {
        require(trip.csv.parentFile == folder) { "Not a trip in this folder" }
        check(trip.cloud?.state == InCloud.SENT && memory(trip.id).length() > 0) { "Not safe yet" }
        File(folder, trip.id + ARCHIVED).writeText("")
        if (!trip.csv.delete()) return false
        studyFiles(trip.csv).forEach { it.delete() }
        return true
    }

    /** The other way: [readings] of an archived drive are on the phone again. */
    internal fun restore(trip: Trip, readings: File) {
        require(trip.csv.parentFile == folder) { "Not a trip in this folder" }
        val part = File(folder, trip.id + ".back")
        try {
            readings.copyTo(part, overwrite = true)
            if (trip.csv.exists() || !part.renameTo(trip.csv)) throw IOException("No room on the phone")
        } finally {
            part.delete()
        }
        File(folder, trip.id + ARCHIVED).delete()
        memory(trip.id).delete()
    }

    /** What Health needs of a drive whose readings are gone from the phone. Not in the cache, which Android may empty. */
    internal fun memory(id: String) = File(folder, "$id.health")

    /** Only on the owner's word. Never called to make room. */
    fun delete(trip: Trip): Boolean {
        require(trip.csv.parentFile == folder) { "Not a trip in this folder" }
        if (trip.csv.exists() && !trip.csv.delete()) return false
        trip.info?.delete()
        studyFiles(trip.csv).forEach { it.delete() }
        uploadedMark(trip).delete()
        cloudMark(trip.id).delete()
        memory(trip.id).delete()
        File(folder, trip.id + ARCHIVED).delete()
        return true
    }

    /** Tags and number rows for every trip that has none yet. Slow. They can always be made again, so a fault here costs nothing. */
    fun study() {
        for (trip in list()) {
            try {
                studyTrip(trip.csv)
            } catch (e: IOException) {
                Log.w("EdgeStudy", "Could not study a trip", e)
            }
        }
    }

    // Not ".sent": on the Pi that mark allows a trip to be removed when space runs low.
    private fun uploadedMark(trip: Trip) = File(folder, trip.id + ".uploaded")
    private fun cloudMark(id: String) = File(folder, "$id.cloud")

    fun markCloud(trip: Trip, name: String, state: InCloud) {
        if (trip.csv.exists()) cloudMark(trip.id).writeText("$name ${state.name}") // It may be deleted while it is being sent.
    }

    private fun cloudOf(id: String): CloudMark? = try {
        cloudMark(id).takeIf { it.exists() }?.readText()?.trim()?.split(" ")?.let { words -> InCloud.entries.find { it.name == words.getOrNull(1) }?.let { CloudMark(words[0], it) } }
    } catch (ignored: IOException) {
        null
    }

    fun markUploaded(trip: Trip) {
        if (trip.csv.exists()) uploadedMark(trip).writeText("")
    }

    private fun read(csv: File): Trip {
        val info = File(folder, csv.nameWithoutExtension + ".json").takeIf { it.isFile }
        val details = try {
            info?.let { JSONObject(it.readText()) }
        } catch (ignored: JSONException) {
            null
        } catch (ignored: java.io.IOException) {
            null
        } ?: JSONObject()
        val start = details.optDouble("start_utc")
        return Trip(
            csv = csv,
            info = info,
            startMillis = if (start.isNaN() || !details.optBoolean("clock_ok", true)) null else (start * 1000).toLong(),
            seconds = details.optDouble("seconds").takeUnless { it.isNaN() },
            rows = if (details.has("rows")) details.optInt("rows") else null,
            ended = details.optString("ended").ifEmpty { null },
            uploaded = File(folder, csv.nameWithoutExtension + ".uploaded").exists(),
            cloud = cloudOf(csv.nameWithoutExtension),
            archived = !csv.exists(),
        )
    }

    companion object {
        private const val ARCHIVED = ".archived"

        fun realFolder(context: Context) = File(context.filesDir, "trips")

        /** Demo files stay here. Nothing lists, shares, exports or uploads this folder. */
        fun demoFolder(context: Context) = File(context.filesDir, "demo")
    }
}
