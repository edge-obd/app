package com.edge.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.edge.core.Phase
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLConnection
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

// A newer version from the project's page at GitHub. The app looks there about once a day, sends nothing about the car or the drives, and
// asks. Nothing is fetched before the owner said yes, and Android itself asks once more before it installs.

/** What the page offers. [sum]: SHA-256 of the file as GitHub names it, null when it does not. */
data class Newer(val version: String, val file: String, val size: Long, val sum: String?)

internal const val NEWEST_RELEASE = "https://api.github.com/repos/edge-obd/app/releases/latest"
/** The page is going to be renamed from "app". GitHub leads from the old name to the new one, but names the files by the one it has at the time. */
private val FILES = listOf("app", "Edgetastic-for-Android").map { "https://github.com/edge-obd/$it/releases/download/" }
private const val MOST_BYTES = 200_000_000L
private const val LOOK_EVERY_MS = 20 * 3_600_000L // About once a day.
private const val AGAIN_MS = 3_600_000L // After a look that failed, such as without a network.

private fun parts(version: String): List<Int>? = Regex("v?(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})").matchEntire(version.trim())?.groupValues?.drop(1)?.map(String::toInt)

/** 0.11.0 is newer than 0.9.12. What is not three numbers is never newer. */
internal fun isNewer(offered: String, installed: String): Boolean {
    val a = parts(offered) ?: return false
    val b = parts(installed) ?: return false
    return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
}

/** From GitHub's answer to "Get the latest release". Null: nothing newer, or nothing that can be installed. */
internal fun newerIn(answer: String, installed: String): Newer? = try {
    val page = JSONObject(answer)
    val version = page.optString("tag_name").removePrefix("v")
    val files = page.optJSONArray("assets")
    if (page.optBoolean("draft") || page.optBoolean("prerelease") || files == null || !isNewer(version, installed)) null
    else (0 until files.length()).map(files::getJSONObject).firstOrNull { it.optString("name").endsWith(".apk") && it.optString("browser_download_url").let { from -> FILES.any { from.startsWith(it, ignoreCase = true) } } }?.let {
        val sum = it.optString("digest").removePrefix("sha256:").lowercase().takeIf { sum -> sum.matches(Regex("[0-9a-f]{64}")) }
        Newer(version, it.getString("browser_download_url"), it.optLong("size"), sum).takeIf { newer -> newer.size in 1..MOST_BYTES }
    }
} catch (ignored: JSONException) {
    null
}

/** GitHub keeps the files at an address of its own and points there. Nowhere else. */
internal fun mayFetch(address: URL): Boolean = address.protocol == "https" && address.userInfo == null && address.port in setOf(-1, 443) &&
    (address.host == "github.com" || address.host == "api.github.com" || address.host.endsWith(".githubusercontent.com"))

internal class UpdateWeb(private val open: (URL) -> URLConnection = URL::openConnection) {
    private fun <T> get(address: String, read: (HttpsURLConnection) -> T): T {
        var next = URL(address)
        repeat(4) {
            if (!mayFetch(next)) throw IOException("Not an address of GitHub")
            val link = open(next) as? HttpsURLConnection ?: throw IOException("GitHub must be reached over https")
            try {
                link.instanceFollowRedirects = false
                link.connectTimeout = 15_000
                link.readTimeout = 60_000
                link.setRequestProperty("User-Agent", "Edgetastic")
                when (link.responseCode) {
                    200 -> return read(link)
                    301, 302, 303, 307, 308 -> next = URL(next, link.getHeaderField("Location") ?: throw IOException("GitHub points nowhere"))
                    else -> throw IOException("GitHub answered ${link.responseCode}")
                }
            } finally {
                link.disconnect()
            }
        }
        throw IOException("GitHub points on and on")
    }

    fun look(installed: String): Newer? = newerIn(get(NEWEST_RELEASE) { link -> link.inputStream.use { it.readUpTo(1_000_000) }.decodeToString() }, installed)

    /** Leaves nothing behind unless the whole file came. [done]: from 0 to 1. */
    fun fetch(newer: Newer, to: File, going: () -> Boolean = { true }, done: (Float) -> Unit = {}) {
        to.parentFile?.mkdirs()
        val sum = MessageDigest.getInstance("SHA-256")
        var length = 0L
        var whole = false
        try {
            get(newer.file) { link ->
                link.inputStream.use { from ->
                    to.outputStream().use { out ->
                        val piece = ByteArray(64 * 1024)
                        while (true) {
                            if (!going()) throw IOException("Stopped")
                            val n = from.read(piece)
                            if (n < 0) break
                            length += n
                            if (length > newer.size) throw IOException("The file is longer than GitHub says")
                            sum.update(piece, 0, n)
                            out.write(piece, 0, n)
                            done(length / newer.size.toFloat())
                        }
                    }
                }
            }
            if (length != newer.size) throw IOException("The file did not arrive whole")
            if (newer.sum != null && sum.digest().joinToString("") { "%02x".format(it) } != newer.sum) throw IOException("The file is not the one GitHub names")
            whole = true
        } finally {
            if (!whole) to.delete()
        }
    }

    private fun java.io.InputStream.readUpTo(most: Int): ByteArray {
        val all = java.io.ByteArrayOutputStream()
        val piece = ByteArray(16 * 1024)
        while (true) {
            val n = read(piece)
            if (n < 0) return all.toByteArray()
            if (all.size() + n > most) throw IOException("The answer is too long")
            all.write(piece, 0, n)
        }
    }
}

/** Who signed it, as checksums. The newest first, then who it was handed over from. Null: more than one at once, or nobody. */
@Suppress("DEPRECATION")
private fun signers(info: PackageInfo): List<String>? {
    val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.takeIf { !it.hasMultipleSigners() }?.signingCertificateHistory?.reversed()
    else info.signatures?.toList()?.takeIf { it.size == 1 }
    return all?.map { one -> MessageDigest.getInstance("SHA-256").digest(one.toByteArray()).joinToString("") { "%02x".format(it) } }?.takeIf { it.isNotEmpty() }
}

/** Only a newer Edgetastic from the same hands. Android checks the same again. Returns what is wrong, or null. */
internal fun wrongWith(ours: PackageInfo, oursSigned: List<String>?, theirs: PackageInfo?, theirsSigned: List<String>?): String? = when {
    theirs == null -> "The file cannot be read"
    theirs.packageName != ours.packageName -> "That is another app"
    code(theirs) <= code(ours) -> "It is not newer than this one"
    oursSigned == null || theirsSigned == null || oursSigned.first() !in theirsSigned -> "It was signed with another key than this app, so it cannot go over it"
    else -> null
}

@Suppress("DEPRECATION")
private fun code(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

@Suppress("DEPRECATION")
private fun wrongWith(context: Context, file: File): String? {
    val how = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val ours = context.packageManager.getPackageInfo(context.packageName, how)
    val theirs = context.packageManager.getPackageArchiveInfo(file.path, how)
    return wrongWith(ours, signers(ours), theirs, theirs?.let(::signers))
}

internal fun installedVersion(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

private fun place(context: Context) = File(File(context.cacheDir, "updates"), "Edgetastic.apk")

/** Opens Android's own question. The first time it also asks to allow installing from this app. */
private fun install(context: Context, file: File) {
    val shared = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(shared, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Time to look again? A clock that was set back does not stop it. */
internal fun timeToLook(now: Long, looked: Long): Boolean = now - looked >= LOOK_EVERY_MS || now < looked

/** Parked and nothing is being recorded. Waiting for the car is fine: after the update the app waits on by itself. */
internal fun quietNow(live: Runner.Live, moving: Boolean): Boolean = !moving && (!live.running || live.demo || live.state.phase in setOf(Phase.NO_ADAPTER, Phase.WAITING, Phase.ERROR))

/**
 * Looks about once a day while the app is open, and asks. [free]: parked, nothing is being recorded and no other question is open.
 */
@Composable
internal fun UpdateWatch(free: Boolean, web: UpdateWeb = remember { UpdateWeb() }) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val on = settings.follow { updates }
    var newer by remember { mutableStateOf<Newer?>(null) }
    LaunchedEffect(on) {
        if (!on) newer = null
        if (settings.updateLooked == 0L) settings.updateLooked = System.currentTimeMillis() // Just installed: there is nothing newer to tell of on the first day.
        while (on) {
            if (timeToLook(System.currentTimeMillis(), settings.updateLooked)) try {
                newer = withContext(Dispatchers.IO) { web.look(installedVersion(context)) }
                settings.updateLooked = System.currentTimeMillis()
            } catch (e: IOException) {
                Log.i("Edgetastic", "No look for a new version: ${e.message}")
            }
            delay(AGAIN_MS)
        }
    }
    newer?.takeIf { free }?.let { found -> UpdateQuestion(found, web) { newer = null } }
}

@Composable
internal fun UpdateQuestion(newer: Newer, web: UpdateWeb, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var done by remember { mutableFloatStateOf(0f) }
    var problem by remember { mutableStateOf<String?>(null) }
    val later = { job?.cancel(); close() }
    AlertDialog(
        onDismissRequest = later,
        title = { Text("Version ${newer.version} is out") },
        text = { UpdateText(newer, installedVersion(context), done.takeIf { job != null }, problem) },
        confirmButton = {
            if (job == null) TextButton(onClick = {
                problem = null
                done = 0f
                job = scope.launch {
                    val file = place(context)
                    try {
                        withContext(Dispatchers.IO) {
                            web.fetch(newer, file, going = { coroutineContext[Job]?.isActive != false }) { done = it }
                            wrongWith(context, file)?.let { file.delete(); throw IOException(it) }
                        }
                        ensureActive()
                        install(context, file)
                        close()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        problem = e.message ?: "It did not work"
                    } catch (ignored: ActivityNotFoundException) {
                        problem = "This phone does not let apps install"
                    }
                    job = null
                }
            }) { Text(if (problem == null) "Update" else "Try again") }
        },
        dismissButton = {
            if (problem != null) TextButton(onClick = { openPage(context, "$APP_PAGE/releases/latest"); later() }) { Text("Open the page") }
            TextButton(onClick = later) { Text(if (job == null) "Later" else "Stop") }
        },
    )
}

@Composable
internal fun UpdateText(newer: Newer, installed: String, done: Float?, problem: String?) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("You have $installed. The new one goes over it, and your trips and settings stay.")
    Text("It comes from the project's page at GitHub, %.0f MB. Android asks once more before it installs.".format(java.util.Locale.US, maxOf(1.0, newer.size / 1e6)))
    if (done != null) LinearProgressIndicator(progress = { done }, modifier = Modifier, color = Ink.good)
    if (problem != null) Text("Not installed: $problem.", color = Ink.watch)
}

/** The switch in Settings, and a button to look at once. */
@Composable
internal fun UpdateCard(settings: AppSettings, web: UpdateWeb = remember { UpdateWeb() }) = Card {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    var newer by remember { mutableStateOf<Newer?>(null) }
    val on = settings.follow { updates }
    val installed = remember { installedVersion(context) }
    newer?.let { found -> UpdateQuestion(found, web) { newer = null } }
    Heading(Signs.PHONE, "New versions", said ?: "You have $installed", Ink.good, off = !on)
    Choice("Tell me about new versions", "Looks at the project's page at GitHub about once a day. Nothing about you or your car is sent.", on) { settings.updates = it }
    Quiet("Look now", enabled = said != LOOKING) {
        said = LOOKING
        scope.launch {
            said = try {
                newer = withContext(Dispatchers.IO) { web.look(installed) }
                settings.updateLooked = System.currentTimeMillis()
                newer?.let { "Version ${it.version} is out" } ?: "$installed is the newest"
            } catch (ignored: IOException) {
                "GitHub cannot be reached now"
            }
        }
    }
}

private const val LOOKING = "Looking..."
