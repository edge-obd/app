package com.edge.app

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/** Opens Android's share sheet for one trip. */
fun shareTrip(context: Context, trip: Trip) {
    val files = trip.files.map { FileProvider.getUriForFile(context, context.packageName + ".files", it) }
    val send = Intent(Intent.ACTION_SEND_MULTIPLE)
        .setType("*/*")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share trip"))
}

/**
 * Copies trips to the folder the owner picked. Call off the main thread. Returns the number of files written.
 * A file that is already there with the same size is skipped. One of another size, from a copy that was cut short, is written again.
 */
fun copyToFolder(context: Context, tree: Uri, trips: List<Trip>): Int {
    val resolver = context.contentResolver
    try {
        val folderId = DocumentsContract.getTreeDocumentId(tree)
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, folderId)
        val present = filesIn(resolver, tree, folderId)
        var written = 0
        for (file in trips.flatMap { it.files }) {
            val old = present[file.name]
            if (old != null && old.second == file.length()) continue
            val target = old?.first
                ?: DocumentsContract.createDocument(resolver, folder, mimeOf(file), file.name)
                ?: throw IOException("The folder did not accept ${file.name}")
            val copied = resolver.openOutputStream(target, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
            if (copied != file.length()) throw IOException("${file.name} was not copied completely")
            written++
        }
        return written
    } catch (e: RuntimeException) { // Folder removed, or permission taken back.
        throw IOException("The folder cannot be used. Pick it again.", e)
    }
}

/** Name to address and size. */
private fun filesIn(resolver: ContentResolver, tree: Uri, folderId: String): Map<String, Pair<Uri, Long>> {
    val columns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_SIZE,
    )
    val found = HashMap<String, Pair<Uri, Long>>()
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
    resolver.query(children, columns, null, null, null)?.use { row ->
        while (row.moveToNext()) {
            val name = row.getString(1) ?: continue
            val size = if (row.isNull(2)) -1L else row.getLong(2)
            found[name] = DocumentsContract.buildDocumentUriUsingTree(tree, row.getString(0)) to size
        }
    }
    return found
}

/** Android adds a second ending when the type does not match the name, so ask it which type it expects. */
private fun mimeOf(file: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: "application/octet-stream"
