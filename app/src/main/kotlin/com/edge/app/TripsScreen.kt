package com.edge.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.Cars
import com.edge.core.CarProfile
import com.edge.core.simulatedTrip
import java.io.File
import java.io.IOException
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TripsScreen(live: Runner.Live, here: Boolean = true) {
    if (live.demo) {
        DemoTrip(live.car, here)
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { TripStore(TripStore.realFolder(context)) }
    val films = remember { FilmStore.of(context) }
    var trips by remember { mutableStateOf<List<Trip>?>(null) }
    var filmed by remember { mutableStateOf<Map<String, List<Film>>>(emptyMap()) }
    var changes by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var toDelete by remember { mutableStateOf<Trip?>(null) }
    var toShare by remember { mutableStateOf<Trip?>(null) }
    val settings = remember { AppSettings(context) }
    var inCloud by remember { mutableStateOf<List<CloudTrip>?>(null) } // Null: not asked, or no answer.
    var fromCloud by remember { mutableStateOf<Pair<CloudTrip, Trip>?>(null) }
    var outOfCloud by remember { mutableStateOf<CloudTrip?>(null) }
    var archived by remember { mutableStateOf<List<Trip>>(emptyList()) } // Only in the cloud, but known here.
    var showOld by rememberSaveable { mutableStateOf(false) }
    var oldOutOfCloud by remember { mutableStateOf<Trip?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) } // Still open after sliding to another page and back.
    LaunchedEffect(changes, live.state.phase) {
        filmed = withContext(Dispatchers.IO) { films.list().groupBy { it.trip } }
        archived = withContext(Dispatchers.IO) { store.archived() }
        trips = withContext(Dispatchers.IO) { store.list() }
    }
    DisposableEffect(opened) { // Its readings must not be cleared away under the page.
        Archive.open = opened
        onDispose { Archive.open = null }
    }
    LaunchedEffect(changes, here) {
        if (!here || settings.sendTo != SendTo.CLOUD) return@LaunchedEffect
        try {
            inCloud = withContext(Dispatchers.IO) { cloudOf(context)?.list() }
        } catch (e: IOException) {
            message = "Your folder in the cloud could not be read: ${e.message ?: "no connection"}."
        }
    }
    fromCloud?.let { (there, trip) ->
        ReportScreen(if (trip.cloud == null) titleOf(there) else titleOf(trip), trip, here, cloudName = there.name) { fromCloud = null }
        return
    }
    if (opened != null) {
        val trip = (trips ?: return).find { it.id == opened }
        if (trip == null) opened = null
        else {
            ReportScreen(titleOf(trip), trip, here) { opened = null }
            return
        }
    }

    fun copy(list: List<Trip>) {
        val folder = AppSettings(context).exportFolder
        if (folder == null) {
            message = "Pick a folder first."
            return
        }
        message = "Copying."
        scope.launch {
            message = try {
                val written = withContext(Dispatchers.IO) { copyToFolder(context, folder, list) }
                if (written == 0) "Everything was already in the folder." else "Copied $written files."
            } catch (e: IOException) {
                e.message ?: "Copying failed."
            }
        }
    }

    fun fetch(one: CloudTrip, get: (Cloud) -> Trip) {
        message = "Fetching the trip."
        scope.launch {
            try {
                fromCloud = one to withContext(Dispatchers.IO) { get(cloudOf(context) ?: throw IOException("the key can no longer be read")) }
                message = ""
            } catch (e: IOException) {
                message = "The trip could not be fetched: ${e.message ?: "no connection"}."
            }
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder != null) message = keepFolder(context, folder)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Quiet("Pick folder") { pick.launch(null) }
            Quiet("Copy all to folder", enabled = !trips.isNullOrEmpty()) { copy(trips.orEmpty()) }
        }
        if (message.isNotEmpty()) Text(message, color = Ink.dim, fontSize = 15.sp)
        if (trips?.isEmpty() == true) Text("No trips yet.", Modifier.padding(top = 16.dp), color = Ink.dim, fontSize = 18.sp)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val said = Analysis.now?.takeIf { Analysis.isOn(settings) && it.trips.isNotEmpty() }
            if (said != null) item(key = "analysis") {
                AnalysisOfNewest(said, { name -> trips.orEmpty().find { it.cloud?.name == name }?.let(::titleOf) }) { name -> trips.orEmpty().find { it.cloud?.name == name }?.let { opened = it.id } }
            }
            // Hidden are only those that are safe elsewhere. Past the newest ten, most of them are no longer on the phone at all.
            val older = if (settings.archive) Archive.older(trips.orEmpty()).mapTo(HashSet()) { it.id } else emptySet()
            val card: @Composable (Trip) -> Unit = { trip ->
                TripCard(trip, trip.id in filmed, sentOf(trip, isThere(trip, inCloud), settings.sending), { opened = trip.id }, {
                    if (trip.id in filmed) toShare = trip else message = shareFiles(context, trip.files)
                }, { copy(listOf(trip)) }, { toDelete = trip })
            }
            items(trips.orEmpty().filter { it.id !in older }, key = { it.id }) { card(it) }
            val here = trips.orEmpty().mapNotNullTo(HashSet()) { it.cloud?.name } + archived.mapNotNull { it.cloud?.name }
            val only = inCloud.orEmpty().filter { it.name !in here }
            if (only.isNotEmpty()) item { Section("Only in the cloud") }
            items(only, key = { it.name }) { one ->
                CloudCard(one, { fetch(one) { fetchCloudTrip(it, one, File(context.cacheDir, "cloud")) } }) { outOfCloud = one }
            }
            val old = (trips.orEmpty().filter { it.id in older } + archived).sortedByDescending { it.order }
            if (old.isNotEmpty()) {
                item(key = "archive") { ArchiveLine(old.size, showOld) { showOld = !showOld } }
                if (showOld) items(old, key = { it.id }) { trip ->
                    if (!trip.archived) card(trip)
                    else ArchivedCard(trip, trip.id in filmed, inCloud?.none { it.name == trip.cloud?.name } != true, { fetch(CloudTrip(trip.cloud?.name.orEmpty(), 0)) { Archive.fetch(it, trip, File(context.cacheDir, "cloud")) } }) { oldOutOfCloud = trip }
                }
            }
        }
    }

    toShare?.let { trip -> filmed[trip.id]?.let { ShareDialog(trip, it) { toShare = null } } }
    fun removeFromCloud(name: String) {
        message = "Deleting from the cloud."
        scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    (cloudOf(context) ?: throw IOException("the key can no longer be read")).delete(name)
                    store.list().find { it.cloud?.name == name }?.let { store.markCloud(it, name, InCloud.OUT) }
                }
                "Deleted from the cloud."
            } catch (e: IOException) {
                "It is still in the cloud: ${e.message ?: "no connection"}."
            }
            changes++
        }
    }
    oldOutOfCloud?.let { trip ->
        AlertDialog(
            onDismissRequest = { oldOutOfCloud = null },
            title = { Text("Delete this archived drive?") },
            text = { Text("${titleOf(trip)}\n\nThe copy in the cloud is the last one. It is deleted for good" + (if (trip.id in filmed) ", with its video on this phone." else ".") + " This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    oldOutOfCloud = null
                    message = "Deleting."
                    scope.launch {
                        message = try {
                            withContext(Dispatchers.IO) {
                                trip.cloud?.name?.let { (cloudOf(context) ?: throw IOException("the key can no longer be read")).delete(it) }
                                store.delete(trip)
                                films.deleteOf(trip.id)
                            }
                            "Deleted."
                        } catch (e: IOException) {
                            "It is still in the cloud: ${e.message ?: "no connection"}."
                        }
                        changes++
                    }
                }) { Text("Delete", color = Ink.over) }
            },
            dismissButton = { TextButton(onClick = { oldOutOfCloud = null }) { Text("Keep") } },
        )
    }
    outOfCloud?.let { one ->
        AlertDialog(
            onDismissRequest = { outOfCloud = null },
            title = { Text("Delete this trip from the cloud?") },
            text = { Text("${titleOf(one)}\n\nIt is only there, not on this phone. This cannot be undone.") },
            confirmButton = { TextButton(onClick = { outOfCloud = null; removeFromCloud(one.name) }) { Text("Delete", color = Ink.over) } },
            dismissButton = { TextButton(onClick = { outOfCloud = null }) { Text("Keep") } },
        )
    }
    toDelete?.let { trip ->
        val there = trip.cloud?.name?.takeIf { isThere(trip, inCloud) }
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this trip?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${titleOf(trip)}\n\nIt is removed from this phone for good, with its video. Copies elsewhere stay" + if (there == null) "." else ", also the one in the cloud.")
                    if (there != null) Quiet("Delete only in the cloud", Ink.over) { toDelete = null; removeFromCloud(there) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    message = if (store.delete(trip)) "Deleted.".also { films.deleteOf(trip.id) } else "Could not delete it."
                    changes++
                }) { Text("Delete", color = Ink.over) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Keep") } },
        )
    }
}

/** SIMULATED: one made-up drive to try the page of a trip with. */
@Composable
private fun DemoTrip(car: CarProfile, here: Boolean) {
    val context = LocalContext.current
    var opened by rememberSaveable { mutableStateOf(false) }
    var trip by remember { mutableStateOf<Trip?>(null) }
    LaunchedEffect(car) {
        trip = withContext(Dispatchers.IO) {
            val folder = File(context.cacheDir, "demo-trip")
            try {
                simulatedTrip(folder, car)
                TripStore(folder).list().firstOrNull()
            } catch (e: IOException) {
                null // The phone is full. The rest of the demo needs no room.
            }
        }
    }
    val made = trip
    if (opened && made != null) return ReportScreen("Simulated drive", made, here, demo = true) { opened = false }
    Page {
        Card {
            Heading(Signs.ROAD, "Simulated drive", made?.seconds?.let { "${showTime(it)}, made up, not from your car" } ?: "Being made up")
            Quiet("Open", enabled = made != null) { opened = true }
        }
        Card { Heading(Signs.LIST, "Your own trips", "Stop the demo to see them. Simulated ones are never mixed with them or sent.") }
    }
}

/** The time has a place of its own on the right and never breaks, however long the drive was. */
@Composable
internal fun TripCard(trip: Trip, filmed: Boolean, sent: Sent, open: () -> Unit, share: () -> Unit, copy: () -> Unit, delete: () -> Unit) = Card {
    // Start and length each on one line of their own, however long the trip was.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(Signs.ROAD, if (sent == Sent.THERE) Ink.good else Ink.cold)
        Column(Modifier.weight(1f)) {
            Text(titleOf(trip), color = Ink.text, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(showTime(trip.seconds), color = Ink.cold, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Text(detailsOf(trip), color = Ink.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        val colour = when (sent) { Sent.THERE -> Ink.good; Sent.WAITING -> Ink.cold; Sent.NOT -> Ink.dim }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { // Together, so that day and time keep their room.
                if (filmed) Icon(Signs.VIDEO, "With video", Modifier.size(24.dp), tint = Ink.cold)
                Icon(sent.sign, null, Modifier.size(24.dp), tint = colour)
            }
            Text(sent.word, color = colour, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Quiet("Open", onClick = open)
        Quiet("Share", Ink.grey, onClick = share)
        Quiet("Copy", Ink.grey, onClick = copy)
        Quiet("Delete", Ink.over, onClick = delete)
    }
}

/** Whether a trip has left the phone: with the trip on its card, so that nobody has to guess. */
internal enum class Sent(val word: String, val sign: ImageVector) { THERE("Uploaded", Signs.CLOUD_DONE), WAITING("Waiting", Signs.CLOUD), NOT("Not sent", Signs.CLOUD_OFF) }

/** [there]: in the cloud. [Trip.uploaded] is the same for a place of the owner's own. A trip that was deleted there does not go again. */
internal fun sentOf(trip: Trip, there: Boolean, sending: Boolean): Sent = when {
    there || trip.uploaded -> Sent.THERE
    sending && (trip.cloud == null || trip.cloud.state == InCloud.WAITING) -> Sent.WAITING
    else -> Sent.NOT
}

/** Sent, and not gone from there since. Without an answer from the cloud the phone's own note counts. */
private fun isThere(trip: Trip, inCloud: List<CloudTrip>?) = trip.cloud?.state == InCloud.SENT && inCloud?.none { it.name == trip.cloud.name } != true

@Composable
internal fun CloudCard(trip: CloudTrip, open: () -> Unit, delete: () -> Unit) = Card {
    Heading(Signs.CLOUD, titleOf(trip), listOfNotNull(trip.car.name.marked().takeIf { trip.car !== Cars.EDGE }, "${maxOf(1, trip.bytes / 1000)} kB").joinToString(", "), Ink.good)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Quiet("Open", onClick = open)
        Quiet("Delete", Ink.over, onClick = delete)
    }
}

/** One line for all the older drives. A tap opens and closes the list. */
@Composable
internal fun ArchiveLine(count: Int, open: Boolean, tap: () -> Unit) = Card {
    Heading(Signs.CLOUD_DONE, "$count older ${if (count == 1) "drive" else "drives"} archived", if (open) "The newest ${Archive.STAYS} stand above" else "Safe in the cloud", Ink.good) { Quiet(if (open) "Hide" else "Show", onClick = tap) }
}

/** Its readings are only in the cloud. [there]: false when the cloud no longer lists it. */
@Composable
internal fun ArchivedCard(trip: Trip, filmed: Boolean, there: Boolean, open: () -> Unit, delete: () -> Unit) = Card {
    Heading(
        Signs.CLOUD, titleOf(trip), (listOf(showTime(trip.seconds)) + listOfNotNull(trip.car.name.marked().takeIf { trip.car !== Cars.EDGE }, "with video".takeIf { filmed }, if (there) "opens from the cloud" else "no longer in the cloud")).joinToString(", "),
        if (there) Ink.good else Ink.dim,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Quiet("Open", enabled = there, onClick = open)
        Quiet("Delete", Ink.over, onClick = delete)
    }
}

/** Only the day is known there. */
private fun titleOf(trip: CloudTrip): String = trip.day?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(java.sql.Date.valueOf(it.toString())) } ?: "Day not known"

/** Remembers the folder, with lasting permission to write there. Returns what to tell the owner. */
private fun keepFolder(context: Context, folder: Uri): String = try {
    val use = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    context.contentResolver.takePersistableUriPermission(folder, use)
    AppSettings(context).exportFolder = folder
    "Folder saved."
} catch (e: SecurityException) {
    "This folder does not allow writing. Pick another one."
}

private fun titleOf(trip: Trip): String =
    trip.startMillis?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: trip.id

private fun detailsOf(trip: Trip): String = listOfNotNull(
    trip.car.name.marked().takeIf { trip.car !== Cars.EDGE },
    trip.rows?.let { "$it rows" },
    trip.ended?.let { "ended: $it" },
    if (trip.uploaded) "sent" else null,
).joinToString(", ")
