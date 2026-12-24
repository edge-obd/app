package com.edge.app

import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.Cars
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
        Page { Card { Heading(Signs.ROAD, "The demo is on", "Its recordings are simulated and are never listed, exported or sent. Stop the demo to see your trips.") } }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { TripStore(TripStore.realFolder(context)) }
    var trips by remember { mutableStateOf<List<Trip>?>(null) }
    var changes by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var toDelete by remember { mutableStateOf<Trip?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) } // Still open after sliding to another page and back.
    LaunchedEffect(changes, live.state.phase) { trips = withContext(Dispatchers.IO) { store.list() } }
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
            items(trips.orEmpty(), key = { it.id }) { trip ->
                TripCard(trip, { opened = trip.id }, {
                    try {
                        shareTrip(context, trip)
                    } catch (e: IllegalArgumentException) {
                        message = "This trip cannot be shared."
                    } catch (e: ActivityNotFoundException) {
                        message = "No app to share with."
                    }
                }, { copy(listOf(trip)) }, { toDelete = trip })
            }
        }
    }

    toDelete?.let { trip ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this trip?") },
            text = { Text("${titleOf(trip)}\n\nIt is removed from this phone for good. Copies elsewhere stay.") },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    message = if (store.delete(trip)) "Deleted." else "Could not delete it."
                    changes++
                }) { Text("Delete", color = Ink.over) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Keep") } },
        )
    }
}

/** The time has a place of its own on the right and never breaks, however long the drive was. */
@Composable
internal fun TripCard(trip: Trip, open: () -> Unit, share: () -> Unit, copy: () -> Unit, delete: () -> Unit) = Card {
    // Start and length each on one line of their own, however long the trip was.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(Signs.ROAD, if (trip.uploaded) Ink.good else Ink.cold)
        Column(Modifier.weight(1f)) {
            Text(titleOf(trip), color = Ink.text, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(showTime(trip.seconds), color = Ink.cold, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                Text(detailsOf(trip), color = Ink.dim, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Quiet("Analyze", onClick = open)
        Quiet("Share", Ink.grey, onClick = share)
        Quiet("Copy", Ink.grey, onClick = copy)
        Quiet("Delete", Ink.over, onClick = delete)
    }
}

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
    trip.car.name.takeIf { trip.car !== Cars.EDGE },
    trip.rows?.let { "$it rows" },
    trip.ended?.let { "ended: $it" },
    if (trip.uploaded) "sent" else null,
).joinToString(", ")
