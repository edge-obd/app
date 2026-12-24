package com.edge.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/** Our own manuals. They come with the app, so they open without a network. */
internal enum class Manual(val title: String, val file: String) {
    GUIDE("User guide (PDF)", "Edgetastic_User_Guide.pdf"), INSTALL("Install guide (PDF)", "Edgetastic_Install_Guide.pdf"), LEGAL("Terms and privacy (PDF)", "Edgetastic_Terms_and_Privacy.pdf")
}

/** Null when it worked, otherwise what to tell the owner. */
internal fun openManual(context: Context, manual: Manual): String? = try {
    val copy = File(context.cacheDir, "manuals/${manual.file}").apply { parentFile!!.mkdirs() }
    context.assets.open("manuals/${manual.file}").use { from -> copy.outputStream().use { from.copyTo(it) } }
    val place = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(place, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    null
} catch (ignored: ActivityNotFoundException) {
    "This phone has no app for PDF files. The same texts are on the project's page."
} catch (e: IOException) {
    "The manual could not be opened: ${e.message}."
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HelpCard() {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    val say = { problem: String? -> message = problem.orEmpty() }
    Card {
        Heading(Signs.BOOK, "Help and manuals", "They open without a network.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in Manual.entries) Quiet(one.title) { say(openManual(context, one)) }
            Quiet("Report a problem", Ink.grey) { say(if (openPage(context, "$APP_PAGE/issues")) null else "This phone has no browser.") }
        }
        if (message.isNotEmpty()) Dim(message)
    }
}
