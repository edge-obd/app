package com.edge.app

import android.net.Network
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import javax.net.ssl.HttpsURLConnection
import org.json.JSONException
import org.json.JSONObject

// For a small server of your own, still a draft. The request is the same as in an earlier recorder's upload script, with one checksum more.

/** Trying again later will not help. The owner has to change something. */
open class Refused(message: String) : IOException(message)

/** Null unless it is a plain https address, so the token is never sent in the clear. */
fun uploadAddress(server: String, fileName: String): URL? {
    val base = server.trim().trimEnd('/')
    val uri = try {
        URI(base)
    } catch (ignored: URISyntaxException) {
        return null
    }
    val plain = uri.userInfo == null && uri.query == null && uri.fragment == null
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrEmpty() || !plain) return null
    return URL("$base/upload/$fileName")
}

/** The receiver wants at least 24 characters. Spaces and line ends do not fit in the request. */
fun tokenLooksRight(token: String): Boolean = token.length >= 24 && token.all { it in '!'..'~' }

/** SHA-256 of the file as it was, and of what is sent. The receiver checks the second: unpacking there would cost too much. */
data class Sums(val whole: String, val packed: String)

private fun MessageDigest.text() = digest().joinToString("") { "%02x".format(it) }

/** Writes [file] compressed to [packed]. */
fun pack(file: File, packed: File): Sums {
    val digest = MessageDigest.getInstance("SHA-256")
    val sent = MessageDigest.getInstance("SHA-256")
    GZIPOutputStream(DigestOutputStream(packed.outputStream(), sent)).use { out ->
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                out.write(buffer, 0, count)
            }
        }
    }
    return Sums(digest.text(), sent.text())
}

/** True only when the server names the same checksum. */
fun isConfirmed(reply: String, sha: String): Boolean = try {
    JSONObject(reply).optString("sha256") == sha
} catch (ignored: JSONException) {
    false
}

/** Sends one file over [network] only, so it cannot move to mobile data half way. Throws unless the server confirms it. */
fun sendFile(network: Network, server: String, token: String, file: File, packed: File) {
    val address = uploadAddress(server, file.name) ?: throw Refused("The server address must start with https://")
    val sums = pack(file, packed)
    val link = network.openConnection(address) as? HttpsURLConnection ?: throw Refused("The server address must be https")
    try {
        link.instanceFollowRedirects = false // Never carry the token to another address.
        link.requestMethod = "POST"
        link.connectTimeout = 15_000
        link.readTimeout = 120_000
        link.doOutput = true
        link.setRequestProperty("Authorization", "Bearer $token")
        link.setRequestProperty("X-SHA256", sums.whole)
        link.setRequestProperty("X-Packed-SHA256", sums.packed)
        link.setRequestProperty("Content-Type", "application/gzip")
        link.setFixedLengthStreamingMode(packed.length()) // The receiver needs the length and does not take chunks.
        link.outputStream.use { out -> packed.inputStream().use { it.copyTo(out) } }
        when (val code = link.responseCode) {
            200 -> Unit
            401 -> throw Refused("The server did not accept the token")
            in 300..399 -> throw Refused("The server points to another address. Enter that one instead")
            else -> throw IOException("The server answered $code")
        }
        val reply = link.inputStream.bufferedReader().use { it.readText() }
        if (!isConfirmed(reply, sums.whole)) throw IOException("The server did not confirm the file")
    } finally {
        link.disconnect()
    }
}
