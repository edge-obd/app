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
) {
    val id: String get() = csv.nameWithoutExtension
    val car: CarProfile get() = Cars.ofFile(csv.name)
    val files: List<File> get() = listOfNotNull(csv, info)
}

/** Finished trips in one folder. A file still being recorded ends in .partial and is not listed. */
class TripStore(private val folder: File) {
    fun list(): List<Trip> = folder.listFiles().orEmpty()
        .filter { it.isFile && Cars.TRIP_NAME.matches(it.name) }
        .sortedByDescending { it.name }
        .map(::read)

    /** Only on the owner's word. Never called to make room. */
    fun delete(trip: Trip): Boolean {
        require(trip.csv.parentFile == folder) { "Not a trip in this folder" }
        if (trip.csv.exists() && !trip.csv.delete()) return false
        trip.info?.delete()
        studyFiles(trip.csv).forEach { it.delete() }
        uploadedMark(trip).delete()
        cloudMark(trip.id).delete()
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
        )
    }

    companion object {
        fun realFolder(context: Context) = File(context.filesDir, "trips")

        /** Demo files stay here. Nothing lists, shares, exports or uploads this folder. */
        fun demoFolder(context: Context) = File(context.filesDir, "demo")
    }
}
