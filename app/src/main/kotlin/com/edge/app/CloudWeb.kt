package com.edge.app

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLConnection
import javax.net.ssl.HttpsURLConnection

/** The requests of [Cloud] on this phone. Only over https, and never on to another address. */
class CloudWeb(private val address: String = CLOUD_ADDRESS, private val open: (URL) -> URLConnection = URL::openConnection) : CloudLink {
    override fun ask(method: String, path: String, headers: Map<String, String>, body: ByteArray?): CloudAnswer {
        if (address.isEmpty()) throw Refused("The cloud is not open yet")
        val link = open(URL(address + path)) as? HttpsURLConnection ?: throw Refused("The cloud must be reached over https")
        try {
            link.instanceFollowRedirects = false
            link.requestMethod = method
            link.connectTimeout = 15_000
            link.readTimeout = 120_000
            link.setRequestProperty("User-Agent", "Edgetastic")
            link.setRequestProperty("Accept-Encoding", "identity") // A trip is packed already and must arrive as it is.
            for ((name, value) in headers) link.setRequestProperty(name, value)
            if (body != null) {
                link.doOutput = true
                link.setFixedLengthStreamingMode(body.size)
                link.outputStream.use { it.write(body) }
            }
            val code = link.responseCode
            val answer = (if (code < 400) link.inputStream else link.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
            return CloudAnswer(code, answer, link.getHeaderField("X-Git-Sum"))
        } finally {
            link.disconnect()
        }
    }
}

/** Null while the cloud is not open, or this phone has no folder there. */
fun cloudOf(context: Context, open: (URL) -> URLConnection = URL::openConnection): Cloud? =
    if (CLOUD_ADDRESS.isEmpty()) null else TokenStore(context, TokenStore.CLOUD).load()?.let { Cloud(CloudWeb(open = open), it) }

/** Sends what is not in the cloud yet, each trip cleaned first. */
internal class CloudSender(private val store: TripStore, private val cloud: Cloud, private val app: String) {
    var sent = 0
        private set

    /** False when it was stopped. */
    fun sendAll(stop: () -> Boolean): Boolean {
        val done = HashSet<String>()
        while (true) { // Looked at again after each round: a trip can end while the others are being sent.
            val waiting = store.list().filter { (it.cloud == null || it.cloud.state == InCloud.WAITING) && done.add(it.id) }
            if (waiting.isEmpty()) return true
            for (trip in waiting) {
                if (stop()) return false
                // The name is written down first. If the answer gets lost, the same trip goes there again and not a second one.
                val name = trip.cloud?.name ?: newCloudName(trip).also { store.markCloud(trip, it, InCloud.WAITING) }
                try {
                    cloud.send(name, cleanedTrip(trip, app))
                    store.markCloud(trip, name, InCloud.SENT)
                    sent++
                } catch (ignored: NotThisTrip) {
                    store.markCloud(trip, name, InCloud.OUT)
                }
            }
        }
    }
}

/** The page of a trip needs a file. It stays in the phone's cache until the next one is fetched. */
internal fun fetchCloudTrip(cloud: Cloud, wanted: CloudTrip, folder: File): Trip {
    folder.deleteRecursively()
    unpackCloudTrip(wanted, cloud.get(wanted.name), folder)
    return TripStore(folder).list().firstOrNull() ?: throw IOException("The trip cannot be read")
}

/** Everything in the folder. What is on the phone stays there and is not sent again. Archived drives come back to the phone first, by way of [spare]. */
internal fun emptyCloud(cloud: Cloud, store: TripStore, spare: File): Int {
    Archive.bringBack(store, cloud, spare)
    val there = cloud.list()
    for (one in there) {
        cloud.delete(one.name)
        store.list().find { it.cloud?.name == one.name }?.let { store.markCloud(it, one.name, InCloud.OUT) }
    }
    return there.size
}
