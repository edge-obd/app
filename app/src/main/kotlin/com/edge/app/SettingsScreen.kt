package com.edge.app

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edge.core.DriveLine
import com.edge.core.CarProfile
import com.edge.core.Phase
import com.edge.core.Cars
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(live: Runner.Live, adapter: AdapterStatus, actions: Actions) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val recording = live.running && !live.demo
    var fordReads by remember { mutableStateOf(settings.fordReads) }
    var light by remember { mutableStateOf(settings.light) }
    var auto by remember { mutableStateOf(settings.autoRecord) }
    var archive by remember { mutableStateOf(settings.archive) }

    Page {
        Brand()
        CarChoice(settings, live, actions)
        UnitChoice(settings)
        ConnectionChoice(settings, live, adapter, actions)
        Card {
            Heading(Signs.RECORD, "Recording", if (recording) (if (live.state.phase == Phase.RECORDING) "Running" else "Looking for the car") else if (live.resting) "Asleep until the car drives" else if (adapter == AdapterStatus.READY) "Ready to start" else "Starts by itself when the adapter is plugged in", Ink.good, off = !recording && !auto)
            if (recording) Main(if (auto && live.state.phase != Phase.RECORDING) "Sleep now" else "Stop recording", onClick = actions::stopRecording)
            else Main("Start recording", Signs.PLAY, adapter == AdapterStatus.READY && !live.demo, onClick = actions::startRecording)
            Choice("Auto drive", "Records every drive by itself. 2 minutes after the engine it saves the trip, 2 minutes later phone and adapter sleep. Driving off, power or the car's Bluetooth wakes them. After Stop on a drive it waits for your Start.", auto) {
                auto = it
                settings.autoRecord = it
                if (it && !live.running) actions.startRecording()
                if (!it && live.resting) actions.stopRecording()
            }
            if (settings.follow { car }.hasOwn) Choice("Read the Ford-only readings", "Read only. Counts from the next start.", fordReads) {
                fordReads = it
                settings.fordReads = it
            }
            Choice("Ask the car less", "Only what the gauges, Health and the analysis need. Counts from the next start.", light) {
                light = it
                settings.light = it
            }
            Choice("Archive older drives", "Trips shows the newest ${Archive.STAYS}. Older ones that are safe in the EDGE-OBD cloud are cleared from this phone and open from there. Videos stay. Nothing is cleared while sharing is off.", archive) {
                archive = it
                settings.archive = it
                if (it) UploadJob.schedule(context, now = true)
            }
        }
        DashcamSettings(settings, actions)
        Card {
            Heading(Signs.PLAY, "Demo", "A simulated car, to try the pages", Ink.good, off = !live.demo) {
                if (live.demo) Quiet("Stop demo", onClick = actions::stopDemo) else Quiet("Start demo", enabled = !recording, onClick = actions::startDemo)
            }
        }
        val free = batteryFree(context)
        Fold(Signs.PHONE, "Phone", if (free) "Set up well for long drives" else "Battery saving may cut a recording short", if (free) Ink.good else Ink.watch, !free) {
            if (!free) Small("Find Edgetastic in the list and allow it. On a Samsung also add it to Never sleeping apps.")
            remember { endedByPhone(context) }?.let { Small(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Quiet("Battery settings") {
                    try {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (ignored: ActivityNotFoundException) { // This phone has no such page.
                    }
                }
                Quiet("Notifications", onClick = actions::askNotifications)
            }
        }
        ShareSettings(settings, actions)
        UploadSettings(settings)
        UpdateCard(settings)
        ShareApp()
        GuideCard()
        PapersCard()
    }
}

@Composable
private fun Brand() {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_app_front), null, Modifier.size(64.dp).background(Color(0xFF0B0E11), RoundedCornerShape(16.dp)))
        Column {
            Row {
                Text("Edgetastic", Modifier.alignByBaseline(), color = Ink.text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("  by EDGE-OBD", Modifier.alignByBaseline(), color = Ink.grey, fontSize = 14.sp)
            }
            Dim("Know before it breaks.  Version $version")
        }
    }
}

/** Why Android last ended the app without being asked, for a recording that was cut short. Null when it did not. */
private fun endedByPhone(context: Context): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val last = manager.getHistoricalProcessExitReasons(null, 0, 10).firstOrNull { it.reason in WHY_ENDED } ?: return null
    val at = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last.timestamp))
    return "The phone last ended this app by itself on $at: ${WHY_ENDED.getValue(last.reason)}."
}

private val WHY_ENDED = mapOf(
    ApplicationExitInfo.REASON_CRASH to "the app had a fault", ApplicationExitInfo.REASON_CRASH_NATIVE to "the app had a fault",
    ApplicationExitInfo.REASON_ANR to "the app did not answer", ApplicationExitInfo.REASON_LOW_MEMORY to "too little memory",
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "it used too much power or processor", ApplicationExitInfo.REASON_SIGNALED to "no reason given",
)

/** Follows a saved choice, also when the engine changes it while the page is open. */
@Composable
internal fun <T> AppSettings.follow(read: AppSettings.() -> T): T {
    var now by remember(this) { mutableStateOf(read(this)) }
    DisposableEffect(this) {
        val stop = watch { now = read(this@follow) }
        now = read(this@follow) // It may have changed before the watching began.
        onDispose { stop() }
    }
    return now
}

/** Short enough for the list on a narrow phone. */
internal fun CarProfile.short() = name.replace("Ford Edge 2.0L EcoBoost,", "Ford Edge 2.0L,").replace(", petrol turbo", ", turbo")

/** The car says what it is, or the owner picks it. In the list the EcoBoost engines come right after the Edge, by size: the order of [Cars.ALL]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CarChoice(settings: AppSettings, live: Runner.Live, actions: Actions) {
    val auto = settings.follow { autoCar }
    val car = settings.follow { car }
    val found = settings.follow { foundName }
    val unknown = settings.follow { carUnknown }
    val fit = settings.follow { gearsFit }
    val free = !live.running
    Card {
        Heading(Signs.CAR, "Car", if (free) "Gauges and limits follow the car" else "Stop recording to change it")
        FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Read from the car", auto) { if (free) settings.autoCar = true }
            Chip("Pick it", !auto) { if (free && auto) settings.pick(car) }
        }
        if (!auto) Pick(Cars.ALL, car, CarProfile::short, free) { settings.pick(it) }
        else if (unknown) {
            Text("Your car did not say what it is. Pick it here.", color = Ink.text, fontSize = 15.sp)
            Pick(Cars.ALL, car, CarProfile::short, free) {
                settings.pick(it)
                if (settings.autoRecord) actions.startRecording() // It was stopped only for this.
            }
            if (!free && !live.demo) Quiet("Stop recording", onClick = actions::stopRecording)
        } else if (found != null) {
            Text("Found: $found", color = Ink.text, fontSize = 15.sp)
            DriveLine.engine(found)?.let { Small("Engine: $it") }
            Small("Transmission: " + (DriveLine.gearbox(found)?.let { if (fit) "$it. Its gears fit" else it } ?: "not told by this car"))
        }
        else Small("Asked when the next recording starts." + if (car === Cars.ANY) "" else " Until then: ${car.short()}")
        // The one warning in the app, as the owner asked. What is known about each car will be shared later.
        if (!car.tested) Text("This model has not been extensively tested yet. First time: parked, key on, engine off. Not for electric cars.", color = Ink.watch, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun UnitChoice(settings: AppSettings) = Card {
    Heading(Signs.GAUGE, "Units", "For every page. Recordings stay as they are.")
    Either("Temperature", "°F", "°C", Units.fahrenheit) { settings.fahrenheit = it; Units.fahrenheit = it }
    Either("Speed and distance", "mi", "km", Units.miles == true) { settings.miles = it; Units.miles = it }
}

/** One of two. */
@Composable
private fun Either(title: String, one: String, other: String, first: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = Ink.text, fontSize = 15.sp)
        Chip(one, first, Modifier.width(64.dp)) { change(true) }
        Chip(other, !first, Modifier.width(64.dp)) { change(false) }
    }

@Composable
private fun ConnectionChoice(settings: AppSettings, live: Runner.Live, adapter: AdapterStatus, actions: Actions) {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(settings.bluetooth) }
    var paired by remember { mutableStateOf(BluetoothAccess.paired(context)) }
    val answer = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { paired = BluetoothAccess.paired(context) }
    val free = !live.running
    val found = (live.running && !live.demo) || adapter == AdapterStatus.READY || adapter == AdapterStatus.NEEDS_PERMISSION
    Card {
        Heading(Signs.PLUG, "Adapter", if (free) "Pair a Bluetooth adapter in the phone's settings first" else "Stop recording to change it", Ink.good, off = !found) {
            if (!BluetoothAccess.allowed(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Quiet("Bluetooth", enabled = free) { answer.launch(Manifest.permission.BLUETOOTH_CONNECT) }
            else Quiet("Look again", enabled = free) { paired = BluetoothAccess.paired(context) }
        }
        // The chosen one stays in the list while Bluetooth is off.
        Pick(listOf(null) + (paired + listOfNotNull(chosen)).distinctBy { it.address }, chosen, { it?.let { one -> "${one.name}, Bluetooth" } ?: "USB cable (OBDLink SX)" }, free) {
            chosen = it
            settings.bluetooth = it
            actions.connectionChanged()
        }
    }
}

@Composable
private fun ShareApp() = Card {
    val context = LocalContext.current
    Heading(Signs.SHARE, "Share this app", "Free and open source. The link shows how to install it.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet("Share the link") { shareApp(context) }
        Quiet("Open the page", Ink.grey) { openPage(context, APP_PAGE) }
    }
}

@Composable
private fun ShareSettings(settings: AppSettings, actions: Actions) {
    var on by remember { mutableStateOf(settings.shareOn) }
    var code by remember { mutableStateOf(if (settings.shareOn) settings.shareCode else "") }
    Card {
        Heading(Signs.LAPTOP, "Share with my laptop", "Only on Wi-Fi and while this app is open", Ink.good, off = !on) {
            Switch(on, {
                on = it
                settings.shareOn = it
                code = if (it) settings.shareCode else ""
                actions.sharingChanged()
            }, Modifier.semantics { contentDescription = "Let my laptop collect trips" })
        }
        if (on) {
            Text(code.chunked(4).joinToString("-"), color = Ink.text, fontSize = 22.sp, fontFamily = FontFamily.Monospace)
            Small("Type this code into Edge Trips on the laptop. Trips are not encrypted on the way, so use your own Wi-Fi.")
            Quiet("Make a new code") {
                settings.shareCode = newShareCode()
                code = settings.shareCode
                actions.sharingChanged()
            }
        }
    }
}

@Composable
private fun UploadSettings(settings: AppSettings) {
    val context = LocalContext.current
    val tokens = remember { TokenStore(context) }
    var on by remember { mutableStateOf(settings.sending) }
    var wifiOnly by remember { mutableStateOf(settings.wifiOnly) }
    var sendTo by remember { mutableStateOf(settings.sendTo) }
    val toGitHub = sendTo == SendTo.GITHUB
    var place by remember { mutableStateOf(if (toGitHub) settings.gitHub else settings.serverAddress) }
    var token by remember { mutableStateOf("") } // Only while typing. Never shown again and never put in saved screen state.
    var haveToken by remember { mutableStateOf(tokens.exists) }
    var message by remember { mutableStateOf(settings.lastUpload) }
    DisposableEffect(settings) { // Shows how the sending went while the page is open.
        var last = settings.lastUpload
        val stop = settings.watch {
            val now = settings.lastUpload
            if (now != last) message = now
            last = now
        }
        onDispose { stop() }
    }

    fun fits(text: String) = if (toGitHub) gitHubRepo(text) != null else uploadAddress(text, "x") != null
    fun off(why: String) {
        on = false
        settings.uploadOn = false
        UploadJob.cancel(context)
        settings.lastUpload = why
        message = why
    }

    var asking by remember { mutableStateOf(false) }
    val turn: (Boolean) -> Unit = {
        if (!it) off("Sending is off.")
        else {
            on = true
            settings.uploadOn = true
            settings.lastUpload = if (sendTo == SendTo.CLOUD) waiting() else waiting(true) // Written down, so that the next result always counts as new.
            UploadJob.schedule(context, now = true)
        }
    }
    if (asking) DataDialog(ask = true, open = CLOUD_ADDRESS.isNotEmpty()) { yes ->
        asking = false
        if (yes) { if (agreeToCloud(context)) turn(true) else message = settings.lastUpload }
    }

    val note = when (sendTo) {
        SendTo.CLOUD -> if (!on) "Off" else if (CLOUD_ADDRESS.isEmpty()) "On, starts when the cloud opens" else "On"
        SendTo.GITHUB -> if (on) "Trips go to your GitHub instead" else "Off"
        SendTo.SERVER -> if (on) "Trips go to your server instead" else "Off"
    }
    // The switch stays in sight, also while the card is closed.
    val choice: (@Composable ColumnScope.() -> Unit)? = if (sendTo != SendTo.CLOUD) null else ({
        Choice("Analyze my trips", if (on) "What the model says shows on Readings, Trips and Health. Thank you for sharing!" else "Sends every finished trip, anonymized. What the model says comes back to Readings, Trips and Health.", on) {
            if (it && settings.cloudTerms != CLOUD_TERMS) asking = true else turn(it)
        }
    })
    Fold(Signs.CLOUD, "EDGE-OBD analysis", note, Ink.good, off = !on, always = choice) {
        Pick(SendTo.entries, sendTo, { when (it) { SendTo.CLOUD -> "Share with EDGE-OBD, anonymized"; SendTo.GITHUB -> "My private GitHub repository"; SendTo.SERVER -> "My own server" } }, true) {
            if (it != sendTo) { // A key is never sent to the other place.
                sendTo = it
                settings.sendTo = it
                place = if (it == SendTo.GITHUB) settings.gitHub else settings.serverAddress
                tokens.clear()
                haveToken = false
                token = ""
                off(if (it == SendTo.CLOUD) "" else "Enter where to send, and its key.")
            }
        }
        if (sendTo == SendTo.CLOUD) CloudSettings(on, turn = turn) { message = it }
        else {
        OutlinedTextField(
            place, { place = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (toGitHub) "Repository, like name/trips" else "Address, starts with https://") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        )
        if (toGitHub) {
            Small("Make a key that opens only this repository: choose \"Only select repositories\" and pick it. Then copy the key and paste it here.")
            Quiet("Make a key at GitHub", enabled = fits(place)) {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(gitHubKeyPage(gitHubRepo(place)!!))))
                } catch (ignored: ActivityNotFoundException) {
                    message = "This phone has no browser."
                }
            }
        }
        OutlinedTextField(
            token, { token = it.trim() }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (haveToken) "Key saved. Enter a new one to replace it" else "Key") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), // Never learned or suggested.
        )
        Main("Save", onClick = {
            message = when {
                !fits(place) -> if (toGitHub) "Enter the repository like name/trips." else "The address must start with https://"
                token.isNotEmpty() && !tokenLooksRight(token) -> "The key needs at least 24 characters and no spaces."
                else -> try {
                    if (toGitHub) settings.gitHub = place else settings.serverAddress = place
                    if (token.isNotEmpty()) {
                        tokens.save(token)
                        haveToken = true
                        token = ""
                    }
                    if (haveToken) "Saved." else "Saved. The key is still missing."
                } catch (e: Exception) { // The phone's Keystore can fail in many ways.
                    "The phone could not store the key safely, so it was not saved."
                }
            }
        })
        Choice("Send every finished trip", "By itself, as soon as there is a connection.", on) {
            if (it && (!fits(if (toGitHub) settings.gitHub else settings.serverAddress) || !haveToken)) message = "Save the place and the key first." else turn(it)
        }
        }
        Choice("Wi-Fi only", "Off also uses mobile data.", wifiOnly) {
            wifiOnly = it
            settings.wifiOnly = it
            UploadJob.schedule(context, now = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (on && (sendTo != SendTo.CLOUD || CLOUD_ADDRESS.isNotEmpty())) Quiet("Send now") {
                settings.lastUpload = "Waiting for the network."
                UploadJob.schedule(context, now = true)
            }
            if (haveToken && sendTo != SendTo.CLOUD) Quiet("Remove key") {
                tokens.clear()
                haveToken = false
                off("Key removed. Sending is off.")
            }
        }
        if (message.isNotEmpty()) Small(message)
    }
}

@Composable
private fun Small(text: String) = Text(text, color = Ink.dim, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun DashcamSettings(settings: AppSettings, actions: Actions) {
    val context = LocalContext.current
    val now by Dashcam.state.collectAsStateWithLifecycle()
    val tried by Dashcam.tried.collectAsStateWithLifecycle()
    var on by remember { mutableStateOf(settings.dashcam) }
    var quality by remember { mutableStateOf(settings.filmQuality) }
    var bytes by remember { mutableLongStateOf(settings.filmBytes) }
    var asked by remember { mutableStateOf(false) }
    val lenses = remember { lensesOf(context) }
    var lens by remember { mutableStateOf(settings.filmCamera) }
    val allowed = Dashcam.allowed(context)
    var used by remember { mutableLongStateOf(0L) }
    LaunchedEffect(now.filming) { used = withContext(Dispatchers.IO) { FilmStore.of(context).used() } }
    val note = if (!on) "Off. Films the road while the car drives" else if (!allowed) "The app may not use the camera yet" else now.text.ifEmpty { "Films when the car drives." }
    Fold(Signs.CAMERA, "Dashcam", note, if (allowed) Ink.good else Ink.watch, start = on && !allowed, off = !on) {
        Choice("Film during trip recording", "Pauses when the car stands. No sound. Stays on this phone.", on) {
            on = it
            settings.dashcam = it
            asked = asked || it
            if (it) actions.dashcamChanged()
        }
        if (on && !allowed && asked) Small("If the phone no longer asks: allow the camera for Edgetastic in the phone's own app settings.")
        if (lenses.isNotEmpty()) {
            Text("Camera", color = Ink.text, fontSize = 15.sp)
            Pick(lenses, lenses.find { it.id == lens } ?: lenses[0], { it.label }, true) {
                lens = it.id
                settings.filmCamera = it.id
            }
        }
        Text("Picture", color = Ink.text, fontSize = 15.sp)
        Pick(Quality.entries, quality, { "${it.label}, ${show(1 / it.hours(GB), 1)} GB an hour" }, true) {
            quality = it
            settings.filmQuality = it
        }
        Text("Room for video", color = Ink.text, fontSize = 15.sp)
        Pick(listOf(2L, 4L, 8L).map { it * GB }, bytes, { "${it / GB} GB, about ${show(quality.hours(it), 1)} hours of driving" }, true) {
            bytes = it
            settings.filmBytes = it
        }
        Small("${show(used / GB.toDouble(), 1)} GB used. The oldest video goes first. Minutes you keep stay.")
        Quiet("Film 10 seconds to check the view", enabled = !now.filming) { if (allowed) DashcamService.tryOut(context) else actions.dashcamChanged() }
        tried?.let { file ->
            val film = remember(file) { FilmStore(file.parentFile!!).list().firstOrNull() }
            if (film != null) FilmView(listOf(film), remember(file) { Look() })
        }
        Small("Fix the phone where it does not block your view of the road. Changes count from the next time the car drives off. After the phone was restarted, open the app once: Android then lets it film.")
    }
}

private const val GB = 1_000_000_000L

@Composable
internal fun Choice(title: String, note: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink.text, fontSize = 15.sp)
            Text(note, color = Ink.dim, fontSize = 13.sp)
        }
        Switch(on, change)
    }
}
