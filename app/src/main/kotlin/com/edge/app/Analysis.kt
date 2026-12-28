package com.edge.app

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.edge.core.CarProfile
import com.edge.core.Cars
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** The newest answer of the analysis on this phone. Kept as a file, so that it is there without a connection. */
object Analysis {
    var now by mutableStateOf<Feedback?>(null)
        private set

    private fun file(context: Context) = File(context.filesDir, "feedback.json")

    fun load(context: Context) {
        now = try {
            file(context).takeIf { it.exists() }?.let { feedbackOf(it.readText()) }
        } catch (e: IOException) {
            Log.w("EdgeAnalysis", "The kept answer cannot be read", e)
            null
        }
    }

    /** Asks the cloud. False when the newest trip that was sent is not in the answer yet. An answer that cannot be read leaves the old one. */
    fun fetch(context: Context, cloud: Cloud, store: TripStore): Boolean {
        val sent = store.list().filter { covers(it.car) && it.cloud?.state == InCloud.SENT && (it.seconds ?: 0.0) >= SHORTEST_S }
        val answer = cloud.feedback()
        if (answer == null) {
            file(context).delete()
            now = null
            return sent.isEmpty()
        }
        val text = String(answer)
        val said = feedbackOf(text)
        val part = File(context.filesDir, "feedback.part")
        part.writeText(text)
        Files.move(part.toPath(), file(context).toPath(), StandardCopyOption.REPLACE_EXISTING) // renameTo does not replace a file on Windows, where the tests run too.
        now = said
        val known = said.trips.mapTo(HashSet()) { it.trip }
        return sent.maxByOrNull { it.startMillis ?: 0 }?.let { it.cloud!!.name in known } != false
    }

    fun isOn(settings: AppSettings) = settings.sending && settings.sendTo == SendTo.CLOUD

    /** The model has only learned this car so far. */
    fun covers(car: CarProfile) = car === Cars.EDGE

    private const val SHORTEST_S = 180.0
}
