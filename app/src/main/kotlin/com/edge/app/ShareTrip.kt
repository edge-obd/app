package com.edge.app

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Sharing happens on the owner's word only, through another app on the phone and with the owner's account there.

/** Where the app comes from, for everybody. */
const val APP_PAGE = "https://github.com/edge-obd/app"

internal enum class What(val title: String) { BOTH("Video and data"), VIDEO("Just the video"), DATA("Just the data") }

/** An app that takes one video at a time. [page] is where the same can be done without it. */
internal enum class Place(val title: String, val app: String, val page: String) {
    YOUTUBE("YouTube", "com.google.android.youtube", "https://www.youtube.com/upload"),
    INSTAGRAM("Instagram", "com.instagram.android", "https://www.instagram.com/"),
}

internal fun filesFor(what: What, trip: Trip, pieces: Collection<Film>): List<File> =
    (if (what == What.DATA) emptyList() else pieces.sortedBy { it.from }.map { it.file }) + if (what == What.VIDEO) emptyList() else trip.files

/** What Android passes on. One video alone goes as such, because many apps take nothing else. */
internal fun sendIntent(files: List<File>, address: (File) -> Uri): Intent {
    val type = if (files.all { it.extension == "mp4" }) "video/mp4" else "*/*"
    val send = if (files.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, address(files.single()))
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, files.mapTo(ArrayList(), address))
    return send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private fun Context.send(files: List<File>) = sendIntent(files) { FileProvider.getUriForFile(this, "$packageName.files", it) }

/** Opens Android's share sheet. Returns what to tell the owner, empty when it opened. */
internal fun shareFiles(context: Context, files: List<File>): String = try {
    context.startActivity(Intent.createChooser(context.send(files), "Share trip"))
    ""
} catch (ignored: IllegalArgumentException) {
    "This cannot be shared."
} catch (ignored: ActivityNotFoundException) {
    "No app to share with."
}

/** Straight to one app. Without it, its page in the browser. */
private fun sendTo(context: Context, place: Place, film: Film): String = try {
    context.startActivity(context.send(listOf(film.file)).setPackage(place.app))
    ""
} catch (ignored: IllegalArgumentException) {
    "This cannot be shared."
} catch (ignored: ActivityNotFoundException) {
    if (openPage(context, place.page)) "${place.title} is not on this phone, so its page opened. Use Save to gallery first, then pick the video there."
    else "${place.title} is not on this phone."
}

internal fun openPage(context: Context, page: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
    true
} catch (ignored: ActivityNotFoundException) {
    false
}

internal fun shareApp(context: Context) {
    val text = "Edgetastic by EDGE-OBD: gauges, trips and hints when something in your car changes. Free and open source.\n$APP_PAGE"
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share the app"))
}

/** Before Android 10 this would need permission to all files of the phone, so it is not offered there. */
private val CAN_SAVE = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

/** Copies videos to Movies/Edgetastic, where every app on the phone can find them. Not for the main thread. */
private fun saveToGallery(context: Context, films: List<Film>) {
    if (!CAN_SAVE) return
    val resolver = context.contentResolver
    for (film in films) {
        val about = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, film.file.name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Edgetastic")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, about) ?: throw IOException("The gallery did not take the video.")
        try {
            val copied = resolver.openOutputStream(target)?.use { out -> film.file.inputStream().use { it.copyTo(out) } }
            if (copied != film.file.length()) throw IOException("The video was not copied completely.")
            resolver.update(target, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(target, null, null) // Half a video is of no use to anybody.
            throw e
        }
    }
}

/** What to share of a trip with video, and where to. [first] is the piece the owner was looking at. */
@Composable
internal fun ShareDialog(trip: Trip, films: List<Film>, first: Film? = null, close: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text("Share this trip") },
    text = { Column(Modifier.verticalScroll(rememberScrollState())) { ShareChoices(trip, films, first) } },
    confirmButton = { TextButton(onClick = close) { Text("Close") } },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShareChoices(trip: Trip, films: List<Film>, first: Film? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var what by remember { mutableStateOf(What.VIDEO) }
    var pieces by remember { mutableStateOf(setOf(first ?: films.firstOrNull { it.kept != Kept.NO } ?: films.first())) }
    var message by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Pick(What.entries, what, { it.title }, true) { what = it; message = "" }
        if (what != What.DATA) {
            if (films.size > 1) FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (film in films) Chip("${showTime(film.from)} to ${showTime(film.to)}", film in pieces) { pieces = if (film in pieces) pieces - film else pieces + film }
                Chip("All", pieces.size == films.size) { pieces = films.toSet() }
            }
            Dim("${show(pieces.sumOf { it.file.length() } / 1e6)} MB of video. It may show faces, number plates and where you live.")
        }
        val files = filesFor(what, trip, pieces)
        val one = pieces.singleOrNull()?.takeIf { what == What.VIDEO }
        if (what == What.VIDEO) {
            for (place in Place.entries) Main(place.title, enabled = one != null) { message = sendTo(context, place, one!!) }
            if (one == null) Dim("YouTube and Instagram: pick one piece at a time.")
        }
        Main("Another app", enabled = files.isNotEmpty() && (what == What.DATA || pieces.isNotEmpty())) { message = shareFiles(context, files) }
        if (what == What.BOTH) Dim("Many apps take only the video. Mail or Drive take the data too.")
        if (what != What.DATA && CAN_SAVE) Quiet(if (saving) "Saving" else "Save to gallery", enabled = pieces.isNotEmpty() && !saving) {
            saving = true
            scope.launch {
                message = try {
                    withContext(Dispatchers.IO) { saveToGallery(context, pieces.sortedBy { it.from }) }
                    "Saved in Movies, Edgetastic."
                } catch (e: IOException) {
                    e.message ?: "Saving failed."
                }
                saving = false
            }
        }
        if (message.isNotEmpty()) Text(message, color = Ink.text)
        Dim("It goes out with your own account there. EDGE-OBD never gets your videos.")
    }
}
