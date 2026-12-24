package com.edge.app

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.edge.core.Cars
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(live: Runner.Live, adapter: AdapterStatus, actions: Actions) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val recording = live.running && !live.demo
    var fordReads by remember { mutableStateOf(settings.fordReads) }

    Page {
        Brand()
        if (Cars.ALL.size > 1) CarChoice(settings, live)
        ConnectionChoice(settings, live, actions)
        Card {
            Heading(Signs.RECORD, "Recording", if (recording) "Running" else if (adapter == AdapterStatus.READY) "Ready to start" else "Starts by itself when the adapter is plugged in", if (recording) Ink.good else Ink.cold)
            if (recording) Main("Stop recording", onClick = actions::stopRecording)
            else Main("Start recording", Signs.PLAY, adapter == AdapterStatus.READY && !live.demo, onClick = actions::startRecording)
            if (settings.car.hasOwn) Choice("Read the Ford-only readings", "Read only. Counts from the next start.", fordReads) {
                fordReads = it
                settings.fordReads = it
            }
        }
        Card {
            Heading(Signs.PLAY, "Demo", "A simulated car, to try the pages") {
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

@Composable
private fun CarChoice(settings: AppSettings, live: Runner.Live) {
    var car by remember { mutableStateOf(settings.car) }
    Card {
        Heading(Signs.CAR, "Car", if (live.running) "Stop recording to change it" else "Gauges and limits follow the car")
        Pick(Cars.ALL, car, { it.name }, !live.running) {
            car = it
            settings.car = it
        }
        // The one warning on this page, as the owner asked on 2026-12-23. What is known about each car will be shared later.
        Text("New car? First time: parked, key on, engine off. Not for electric cars.", color = Ink.watch, fontSize = 13.sp)
    }
}

@Composable
private fun ConnectionChoice(settings: AppSettings, live: Runner.Live, actions: Actions) {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(settings.bluetooth) }
    var paired by remember { mutableStateOf(BluetoothAccess.paired(context)) }
    val answer = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { paired = BluetoothAccess.paired(context) }
    val free = !live.running
    Card {
        Heading(Signs.PLUG, "Adapter", if (free) "Pair a Bluetooth adapter in the phone's settings first" else "Stop recording to change it") {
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
private fun ShareSettings(settings: AppSettings, actions: Actions) {
    var on by remember { mutableStateOf(settings.shareOn) }
    var code by remember { mutableStateOf(if (settings.shareOn) settings.shareCode else "") }
    Card {
        Heading(Signs.LAPTOP, "Share with my laptop", "Only on Wi-Fi and while this app is open", if (on) Ink.good else Ink.cold) {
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
    var on by remember { mutableStateOf(settings.uploadOn) }
    var wifiOnly by remember { mutableStateOf(settings.wifiOnly) }
    var address by remember { mutableStateOf(settings.serverAddress) }
    var token by remember { mutableStateOf("") } // Only while typing. Never shown again and never put in saved screen state.
    var haveToken by remember { mutableStateOf(tokens.exists) }
    var message by remember { mutableStateOf(settings.lastUpload) }

    fun ready() = uploadAddress(settings.serverAddress, "x") != null && haveToken

    Fold(Signs.CLOUD, "Send trips to your server", if (on) "On" else "Off", if (on) Ink.good else Ink.cold) {
        OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Address, starts with https://") }, singleLine = true)
        OutlinedTextField(
            token, { token = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (haveToken) "Token saved. Type a new one to replace it" else "Token") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), // Never learned or suggested.
        )
        Main("Save", onClick = {
            message = when {
                uploadAddress(address, "x") == null -> "The address must start with https://"
                token.isNotEmpty() && !tokenLooksRight(token) -> "The token needs at least 24 characters and no spaces."
                else -> try {
                    settings.serverAddress = address
                    if (token.isNotEmpty()) {
                        tokens.save(token)
                        haveToken = true
                        token = ""
                    }
                    "Saved."
                } catch (e: Exception) { // The phone's Keystore can fail in many ways.
                    "The phone could not store the token safely, so it was not saved."
                }
            }
        })
        if (haveToken) {
            Quiet("Remove token") {
                tokens.clear()
                haveToken = false
                on = false
                settings.uploadOn = false
                UploadJob.cancel(context)
                message = "Token removed. Sending is off."
            }
        }
        Choice("Send finished trips", "Off until you turn it on.", on) {
            if (it && !ready()) {
                message = "Save the address and the token first."
            } else {
                on = it
                settings.uploadOn = it
                if (it) UploadJob.schedule(context, now = true) else UploadJob.cancel(context)
            }
        }
        Choice("Wi-Fi only", "Off also uses mobile data.", wifiOnly) {
            wifiOnly = it
            settings.wifiOnly = it
            UploadJob.schedule(context, now = true)
        }
        if (on) {
            Quiet("Send now") {
                UploadJob.schedule(context, now = true)
                message = "Sending starts as soon as the network allows."
            }
        }
        if (message.isNotEmpty()) Small(message)
    }
}

@Composable
private fun Small(text: String) = Text(text, color = Ink.dim, fontSize = 13.sp, lineHeight = 18.sp)

@Composable
private fun Choice(title: String, note: String, on: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink.text, fontSize = 15.sp)
            Text(note, color = Ink.dim, fontSize = 13.sp)
        }
        Switch(on, change)
    }
}
