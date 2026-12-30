package com.edge.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How the wait is called while the cloud is still closed, and after that. */
internal fun waiting(open: Boolean = CLOUD_ADDRESS.isNotEmpty()) = if (open) "Waiting for the network." else "Starts when the cloud opens."

/** The owner said yes: from here on finished trips go to a folder of their own, once the cloud is open. False when the phone cannot keep the key. */
internal fun agreeToCloud(context: Context): Boolean {
    val settings = AppSettings(context)
    val keys = TokenStore(context, TokenStore.CLOUD)
    try {
        if (!keys.exists) keys.save(newCloudSecret())
    } catch (e: Exception) { // The phone's Keystore can fail in many ways.
        settings.lastUpload = "The phone could not store the key safely, so nothing is sent."
        return false
    }
    settings.cloudTerms = CLOUD_TERMS
    settings.cloudSince = System.currentTimeMillis()
    settings.sendTo = SendTo.CLOUD
    settings.uploadOn = true
    settings.lastUpload = waiting()
    UploadJob.schedule(context, now = true)
    return true
}

/**
 * What happens with shared trips, and a thank you. [ask]: sharing is not on yet, and only a yes here turns it on.
 * Otherwise it is on already, and this is the place to change one's mind. [done]: whether to share.
 */
@Composable
internal fun DataDialog(ask: Boolean, open: Boolean = CLOUD_ADDRESS.isNotEmpty(), done: (Boolean) -> Unit) {
    var terms by remember { mutableStateOf(false) }
    if (terms) PaperDialog(Paper.CLOUD) { terms = false }
    AlertDialog(
        onDismissRequest = { done(!ask) },
        title = { Text(if (ask) "Share with EDGE-OBD?" else "Thank you for sharing!") },
        text = { DataText(ask, open) { terms = true } },
        confirmButton = { TextButton(onClick = { done(true) }) { Text(if (ask) "Yes, share" else "Done") } },
        dismissButton = { TextButton(onClick = { done(false) }) { Text(if (ask) "No" else "Don't share", color = Ink.grey) } },
    )
}

/** Says the same as docs/TERMS.md, only shorter. */
@Composable
internal fun DataText(ask: Boolean, open: Boolean, terms: () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
    Text(if (ask) "Every drive you share may help to see failures coming, on your car and on others like it." else "Every drive you share may help to see failures coming, on your car and on others like it. That only works because people like you take part.")
    @Composable fun point(title: String, text: String) = Text(styled("**$title** $text"))
    point("What for:", "looking for the signs that come before a part fails. Never sold, never used for ads.")
    point("Anonymized first, on this phone:", "no name, no plate, no identification number, no place. Time of day and odometer are taken out. Only the day stays.")
    point("What goes:", "the car's readings, trouble codes and the kind of car, also from trips already on this phone. Videos never go.")
    point("A model looks at it:", "a program that learns from drives, and answers what stood out. It runs in the cloud, can be wrong, and is a hint, not a diagnosis.")
    point("Who sees it:", "only the people who run EDGE-OBD.")
    point("You decide:", "stop or delete it at any time in Settings, EDGE-OBD analysis.")
    if (!open) Text("The EDGE-OBD cloud is not open yet. Sharing starts when it opens. Until then nothing leaves this phone.", color = Ink.watch)
    Quiet("Read the terms", onClick = terms)
}

private val LINK = Regex("\\[([^]]+)]\\([^)]+\\)")

/** Bold, and the names of links. That is all these texts need inside a line. */
internal fun styled(text: String): AnnotatedString = buildAnnotatedString {
    LINK.replace(text, "$1").split("**").forEachIndexed { i, part -> if (i % 2 == 0) append(part) else withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } }
}

@Composable
internal fun TermsText(text: String) = Page {
    for (line in text.lines()) when {
        line.isBlank() || line.startsWith("|--") -> Unit
        line.startsWith("|") -> Text(styled(line.trim('|', ' ').split("|").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ·  ")), color = Ink.dim, fontSize = 14.sp, lineHeight = 19.sp)
        line.startsWith("# ") -> Text(line.drop(2), color = Ink.text, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold)
        line.startsWith("## ") -> Section(line.drop(3))
        line.startsWith("- ") -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("•", color = Ink.cold, fontSize = 15.sp, lineHeight = 21.sp)
            Text(styled(line.drop(2)), color = Ink.text, fontSize = 15.sp, lineHeight = 21.sp)
        }
        else -> Text(styled(line), color = Ink.text, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

/** The same texts as on the public page. */
enum class Paper(val title: String, val file: String) {
    USE("Terms of use", "terms_of_use.md"), PRIVACY("Privacy", "privacy.md"), SECURITY("Security", "security.md"), CLOUD("Cloud terms", "terms.md"), PARTS("Parts by others", "notice.md")
}

@Composable
internal fun PaperDialog(paper: Paper, close: () -> Unit) {
    val context = LocalContext.current
    val text = remember { context.assets.open(paper.file).bufferedReader().use { it.readText() } }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Ink.back, contentColor = Ink.text) {
            Column {
                Row(Modifier.padding(start = 12.dp, top = 10.dp)) { Quiet("Back", onClick = close) }
                TermsText(text)
            }
        }
    }
}

/** The part of "EDGE-OBD analysis" for the EDGE-OBD cloud. [open]: false until there is an address to send to. */
@Composable
internal fun CloudSettings(on: Boolean, open: Boolean = CLOUD_ADDRESS.isNotEmpty(), turn: (Boolean) -> Unit, say: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { AppSettings(context) }
    val keys = remember { TokenStore(context, TokenStore.CLOUD) }
    var haveKey by remember(on) { mutableStateOf(keys.exists) }
    var terms by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<String?>(null) }
    var entering by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var emptying by remember { mutableStateOf(false) }

    Dim("Anonymized on the phone first: no name, no plate, no place, no time of day. Then each trip goes to a private folder of your own and may help to see failures earlier. Videos never go there.")
    if (!open) Dim("The cloud is not open yet. Your choice is kept, and sharing starts when it opens. Until then nothing leaves this phone.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet("How we use your data") { data = true }
        Quiet("Terms", Ink.grey) { terms = true }
    }
    if (haveKey) { Quiet(if (shown == null) "Show my key" else "Hide my key", Ink.grey) { shown = if (shown == null) keys.load() ?: "The phone can no longer read it." else null }
    }
    shown?.let { key ->
        Text(key, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace)
        Dim("This opens your folder. With it another phone of yours can read your trips. Nobody can give you a lost one again, so write it down, and show it to no one.")
        Quiet("Copy", Ink.grey) {
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Key", key))
            say("Copied.")
        }
    }
    if (open) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet("Use a key I have", Ink.grey) { entering = !entering }
        if (haveKey) Quiet("Delete all", Ink.over) { emptying = true }
    }
    if (entering) {
        OutlinedTextField(typed, { typed = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Key from my other phone") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password))
        Main("Save", enabled = cloudSecretLooksRight(typed), onClick = {
            val wanted = typed
            scope.launch {
                say(try {
                    // Archived drives are only in the folder of the key until now.
                    withContext(Dispatchers.IO) {
                        val store = TripStore(TripStore.realFolder(context))
                        if (store.archived().isNotEmpty()) Archive.bringBack(store, cloudOf(context) ?: throw IOException("the old key can no longer be read"), File(context.cacheDir, "back"))
                    }
                    keys.save(wanted)
                    haveKey = true
                    entering = false
                    typed = ""
                    shown = null
                    "Saved. The trips in that folder are on the Trips page."
                } catch (e: IOException) {
                    "Not changed. Your archived drives could not be fetched first: ${e.message ?: "no connection"}."
                } catch (e: Exception) {
                    "The phone could not store the key safely, so it was not saved."
                })
            }
        })
    }

    if (terms) PaperDialog(Paper.CLOUD) { terms = false }
    if (data) DataDialog(ask = !on, open = open) { yes ->
        data = false
        if (yes != on) if (yes && settings.cloudTerms != CLOUD_TERMS) {
            if (agreeToCloud(context)) { haveKey = true; turn(true) } else say(settings.lastUpload)
        } else turn(yes)
    }
    if (emptying) AlertDialog(
        onDismissRequest = { emptying = false },
        title = { Text("Delete all your trips from the cloud?") },
        text = {
            val only = remember { TripStore(TripStore.realFolder(context)).archived().size }
            Text("Your folder is emptied and sending is turned off. Trips on this phone stay." + (if (only == 0) "" else " $only archived ${if (only == 1) "one comes" else "ones come"} back to this phone first.") + " This cannot be undone.")
        },
        confirmButton = {
            TextButton(onClick = {
                emptying = false
                turn(false)
                say("Deleting.")
                scope.launch {
                    say(try {
                        val count = withContext(Dispatchers.IO) { emptyCloud(cloudOf(context) ?: throw IOException("the key can no longer be read"), TripStore(TripStore.realFolder(context)), File(context.cacheDir, "back")) }
                        "Deleted $count from the cloud. Sending is off."
                    } catch (e: IOException) {
                        "Not all could be deleted: ${e.message ?: "no connection"}. Sending is off."
                    })
                }
            }) { Text("Delete", color = Ink.over) }
        },
        dismissButton = { TextButton(onClick = { emptying = false }) { Text("Keep") } },
    )
}

/** Not there yet: what it will do, and a list to hear about it. [open]: there is a place to send the address to. */
@Composable
internal fun AiScreen(here: Boolean = true, open: Boolean = CLOUD_ADDRESS.isNotEmpty(), close: () -> Unit) {
    BackHandler(here, close)
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") } // Never kept on the phone.
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun send(join: Boolean) {
        busy = true
        message = ""
        scope.launch {
            message = try {
                withContext(Dispatchers.IO) { Cloud.news(CloudWeb(), email, join) }
                email = ""
                if (join) "Thank you. You will hear from us when it is ready." else "The address is off the list."
            } catch (e: IOException) {
                "That did not work: ${e.message ?: "no connection"}."
            }
            busy = false
        }
    }
    Surface(Modifier.fillMaxSize(), color = Ink.back, contentColor = Ink.text) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Quiet("Back", onClick = close)
                Text("EDGE-OBD AI", color = Ink.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            Page {
                Card(Ink.cold) {
                    Heading(Signs.SPARK, "Coming soon", "Reads your whole drive and tells you what stood out.") { Pill("Soon", Ink.cold) }
                    AiShow()
                    Text("EDGE-OBD AI is being built to read your whole trip at once: thousands of readings, second by second, and how they move together. It is meant to notice what no single gauge can show, compare it with your earlier trips, and tell you in plain words what changed, what it may mean and where to look first.", color = Ink.text, fontSize = 15.sp, lineHeight = 21.sp)
                    Text("Know before it breaks.", color = Ink.cold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Dim("It does not work yet. Nothing of this trip is sent from this page.")
                }
                Card {
                    Heading(Signs.MAIL, "Sign up for updates", "We write when it is ready.")
                    OutlinedTextField(email, { email = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, enabled = open && !busy, label = { Text("E-mail") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email))
                    Main("Keep me posted", enabled = open && !busy && emailLooksRight(email)) { send(true) }
                    if (open) Quiet("Take this address off the list", Ink.grey, enabled = !busy && emailLooksRight(email)) { send(false) }
                    Dim(if (open) "Only used for news about EDGE-OBD, kept apart from your trips and never given away." else "Signing up opens together with the EDGE-OBD cloud, with a later version.")
                    if (message.isNotEmpty()) Text(message, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp)
                }
            }
        }
    }
}

/** On the page of a trip. */
@Composable
internal fun AiCard(open: () -> Unit) = Card {
    Heading(Signs.SPARK, "EDGE-OBD AI", "Let the model look at this whole trip.") { Pill("Soon", Ink.cold) }
    Main("Analyze with EDGE-OBD AI", onClick = open)
}

/** The version of docs/TERMS_OF_USE.md. A new one is shown again. */
const val USE_TERMS = "2"

/**
 * Before anything else, and again when the terms are new. [offer]: sharing with EDGE-OBD can be chosen here, and starts out as [first].
 * It is not on before the button is pressed, and the button says so.
 */
@Composable
internal fun UseQuestion(offer: Boolean, first: Boolean = true, open: Boolean = CLOUD_ADDRESS.isNotEmpty(), agree: (Boolean) -> Unit) {
    var share by remember { mutableStateOf(offer && first) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Before you start") },
        text = { UseText(offer, share, open) { share = it } },
        confirmButton = { TextButton(onClick = { agree(share) }) { Text(if (share) "Agree and share" else "I agree") } },
    )
}

@Composable
internal fun UseText(offer: Boolean, share: Boolean, open: Boolean, change: (Boolean) -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    var paper by remember { mutableStateOf<Paper?>(null) }
    var data by remember { mutableStateOf(false) }
    paper?.let { PaperDialog(it) { paper = null } }
    if (data) DataDialog(ask = !share, open = open) { data = false; change(it) }
    Text("Edgetastic shows what your car reports. That is information, not a diagnosis. It can be wrong or miss a failure.")
    Text("Watch the road, not the phone. You use it at your own risk and without warranty.")
    if (offer) Card(Ink.cold) {
        Choice("Share my drives with EDGE-OBD", "Your data is anonymized on this phone first: no name, no plate, no place. It may help to see failures coming earlier. Videos never go.", share, change)
        if (share && !open) Dim("Starts when the EDGE-OBD cloud opens. Until then nothing leaves this phone.")
        Quiet("How we use your data") { data = true }
    }
    if (!share) Text("Everything stays on this phone unless you send it.")
    else Text("The newest ${Archive.STAYS} drives stay on this phone. Older ones are cleared here once they are safe in the cloud, and open from there. Settings, Archive older drives, turns that off.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet("Terms of use") { paper = Paper.USE }
        Quiet("Privacy") { paper = Paper.PRIVACY }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PapersCard() {
    var paper by remember { mutableStateOf<Paper?>(null) }
    paper?.let { PaperDialog(it) { paper = null } }
    Card {
        Heading(Signs.LIST, "Terms and who made it", "Edgetastic by EDGE-OBD. Information, not a diagnosis. No warranty.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in Paper.entries) Quiet(one.title, Ink.grey) { paper = one }
        }
        Dim(BRANDS)
    }
}
