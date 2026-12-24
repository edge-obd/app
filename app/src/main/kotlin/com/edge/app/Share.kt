package com.edge.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

// The other side is 19_Windows_App/phone_link.py. The protocol is written down there.

const val SHARE_PORT = 8747

/** 16 letters and numbers, 80 bits. No 0, 1, 8 or 9, so nothing looks alike. */
fun newShareCode(): String {
    val random = SecureRandom()
    return String(CharArray(16) { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[random.nextInt(32)] })
}

/** Shows that this side knows the code, without sending it. */
fun shareProof(code: String, vararg parts: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(code.toByteArray(), "HmacSHA256"))
    return hex(mac.doFinal(parts.joinToString("\n").toByteArray()))
}

private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

/** Hands finished trips to the laptop that knows the code. It can only list and read them, never change or delete. */
class TripServer(private val store: TripStore, private val code: String, address: InetAddress, udpPort: Int = SHARE_PORT) : Closeable {
    private val session = hex(ByteArray(16).also { SecureRandom().nextBytes(it) })
    private val web = ServerSocket(0, 8, address) // This address only, so never over mobile data.
    private val udp = try {
        DatagramSocket(udpPort)
    } catch (e: IOException) {
        web.close()
        throw e
    }
    val findPort: Int get() = udp.localPort

    init {
        Thread({ untilClosed(::answerSearch) }, "edge-share-find").start()
        Thread({ untilClosed { web.accept().use(::answer) } }, "edge-share").start()
    }

    private fun untilClosed(step: () -> Unit) {
        while (!web.isClosed) {
            try {
                step()
            } catch (e: IOException) {
                // A caller that hung up, or closed by us.
                if (udp.isClosed) return
            } catch (e: RuntimeException) {
                Log.w("EdgeShare", "Odd request", e)
            }
        }
    }

    private fun answerSearch() {
        val packet = DatagramPacket(ByteArray(128), 128)
        udp.receive(packet)
        val nonce = SEARCH.matchEntire(String(packet.data, 0, packet.length, Charsets.US_ASCII))?.groupValues?.get(1) ?: return
        val port = web.localPort.toString()
        val reply = "EDGE-TRIPS $port $session ${shareProof(code, "here", nonce, port, session)}".toByteArray()
        udp.send(DatagramPacket(reply, reply.size, packet.socketAddress))
    }

    private fun answer(caller: Socket) {
        caller.soTimeout = 5000
        val lines = readHead(caller.getInputStream())
        val path = REQUEST.matchEntire(lines.first())?.groupValues?.get(1) ?: return refuse(caller, "400 Bad Request")
        val given = lines.firstOrNull { it.startsWith("X-Edge-Auth:", ignoreCase = true) }?.substringAfter(':')?.trim().orEmpty()
        if (!MessageDigest.isEqual(given.toByteArray(), shareProof(code, "get", session, path).toByteArray())) {
            return refuse(caller, "401 Unauthorized")
        }
        val files = store.list().flatMap { it.files }
        if (path == "/trips") {
            val list = JSONArray(files.map { JSONObject().put("name", it.name).put("size", it.length()) })
            val body = JSONObject().put("files", list).toString().toByteArray()
            send(caller, path, body.size.toLong()) { body.inputStream() }
        } else {
            // Only names from the list of finished trips, so a path cannot lead anywhere else.
            val file = files.firstOrNull { path == "/file/${it.name}" } ?: return refuse(caller, "404 Not Found")
            send(caller, path, file.length()) { file.inputStream() }
        }
    }

    private fun readHead(input: InputStream): List<String> {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0 || head.length > 8000) throw IOException("No proper request")
            head.append(next.toChar())
        }
        return head.split("\r\n")
    }

    private fun send(caller: Socket, path: String, size: Long, open: () -> InputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        open().use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val sum = shareProof(code, "body", session, path, hex(digest.digest()))
        val out = caller.getOutputStream()
        out.write("HTTP/1.1 200 OK\r\nContent-Length: $size\r\nX-Edge-Sum: $sum\r\nConnection: close\r\n\r\n".toByteArray())
        open().use { it.copyTo(out) }
        out.flush()
    }

    private fun refuse(caller: Socket, status: String) {
        caller.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
    }

    override fun close() {
        web.close()
        udp.close()
    }

    private companion object {
        val SEARCH = Regex("EDGE-TRIPS\\? ([0-9a-f]{32})")
        val REQUEST = Regex("GET (/[A-Za-z0-9_./]*) HTTP/1\\.[01]")
    }
}

/** Runs the server while the app is open, sharing is on and the phone is on Wi-Fi. */
class Sharing(context: Context) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var watching: ConnectivityManager.NetworkCallback? = null
    private var server: TripServer? = null
    private var at: InetAddress? = null

    @Synchronized
    fun start() {
        val settings = AppSettings(app)
        if (!settings.shareOn || watching != null) return
        val watcher = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) =
                serve(this, link.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address }, settings.shareCode)

            override fun onLost(network: Network) = serve(this, null, "")
        }
        watching = watcher
        connectivity.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), watcher)
    }

    @Synchronized
    private fun serve(from: ConnectivityManager.NetworkCallback, address: InetAddress?, code: String) {
        if (watching !== from || (address == at && server != null)) return
        server?.close()
        server = null
        at = address
        if (address == null) return
        try {
            server = TripServer(TripStore(TripStore.realFolder(app)), code, address)
        } catch (e: IOException) {
            Log.w("EdgeShare", "Could not start sharing", e)
        }
    }

    @Synchronized
    fun stop() {
        watching?.let(connectivity::unregisterNetworkCallback)
        watching = null
        server?.close()
        server = null
        at = null
    }
}
