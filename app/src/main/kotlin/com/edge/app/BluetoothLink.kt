package com.edge.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.edge.core.LinkNotAllowed
import com.edge.core.LinkOpener
import com.edge.core.LinkProblem
import com.edge.core.SerialLink
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A Bluetooth adapter the owner has paired in the phone's own settings and chosen here. */
data class Paired(val name: String, val address: String)

/** Only adapters that are already paired. The app never searches, so it needs no location permission. Sends nothing. */
object BluetoothAccess {
    /** The serial port service every Classic Bluetooth OBD adapter offers. */
    val SERIAL_PORT: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    fun adapter(context: Context): BluetoothAdapter? = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun allowed(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun looksRight(name: String?): Boolean = listOf("OBD", "LINKER", "ELM", "VEEPEAK", "VGATE", "VLINK").any { name.orEmpty().contains(it, ignoreCase = true) }

    @SuppressLint("MissingPermission") // Checked by [allowed].
    fun paired(context: Context): List<Paired> = if (!allowed(context)) emptyList() else try {
        adapter(context)?.bondedDevices.orEmpty().filter { looksRight(it.name) && it.type != BluetoothDevice.DEVICE_TYPE_LE }
            .map { Paired(it.name, it.address) }.sortedBy { it.name }
    } catch (e: SecurityException) { // Taken back a moment ago.
        emptyList()
    }

    @SuppressLint("MissingPermission")
    fun status(context: Context, chosen: Paired?): AdapterStatus = when {
        chosen == null || adapter(context) == null -> AdapterStatus.NONE
        !allowed(context) -> AdapterStatus.NEEDS_PERMISSION
        adapter(context)?.isEnabled != true -> AdapterStatus.BLUETOOTH_OFF
        else -> AdapterStatus.READY
    }
}

/** Raw bytes over a Bluetooth serial connection. Answers come late and in lumps. */
class BluetoothLink(private val input: InputStream, private val output: OutputStream, val address: String, private val shutSocket: () -> Unit) :
    WaitingLink("edge-bluetooth", "Bluetooth connection lost") {
    override val lagMs get() = LAG_MS

    init { begin() }

    override fun receive(buffer: ByteArray): Int = input.read(buffer).also { if (it < 0) throw IOException("The adapter ended the connection") }

    override fun send(bytes: ByteArray) {
        output.write(bytes)
        output.flush()
    }

    override fun shut() = shutSocket()

    companion object {
        /** Longer than an answer normally hangs in the air. */
        const val LAG_MS = 150
    }
}

/** Does [work]. When it takes longer than [ms], [cut] is called from another thread and must end it. What comes too late does not count. */
internal fun <T> cutAfter(ms: Long, cut: () -> Unit, work: () -> T): T {
    val over = CountDownLatch(1)
    val decided = AtomicBoolean(false)
    Thread({
        if (!over.await(ms, TimeUnit.MILLISECONDS) && decided.compareAndSet(false, true)) {
            Log.w("EdgeBluetooth", "No connection after $ms ms, given up")
            try { cut() } catch (ignored: Exception) { }
        }
    }, "edge-connect-watch").apply { isDaemon = true }.start()
    try {
        val result = work()
        if (!decided.compareAndSet(false, true)) throw IOException("Took too long")
        return result
    } finally {
        decided.set(true)
        over.countDown()
    }
}

/**
 * Opens the chosen adapter for the engine, which closes and opens its link between waiting and recording. Many Bluetooth
 * adapters refuse a quick reconnect, so the connection is kept and handed out again. That is safe: the engine sends
 * nothing to the car before a newly opened adapter has answered ATI and the whole setup.
 */
class BluetoothOpener(private val context: Context) {
    @Volatile private var link: BluetoothLink? = null
    @Volatile private var trying: AutoCloseable? = null
    @Volatile private var ended = false

    @SuppressLint("MissingPermission") // Checked by status.
    fun open(chosen: Paired): SerialLink {
        if (ended) throw LinkProblem("Not recording.")
        link?.let { if (it.address == chosen.address && it.alive) return Lent(it) }
        drop()
        when (BluetoothAccess.status(context, chosen)) {
            AdapterStatus.NEEDS_PERMISSION -> throw LinkNotAllowed("The phone needs your OK to use Bluetooth. Open Edgetastic.")
            AdapterStatus.BLUETOOTH_OFF -> throw LinkNotAllowed("Bluetooth is off on this phone.")
            AdapterStatus.NONE -> throw LinkNotAllowed("This phone has no Bluetooth.")
            AdapterStatus.READY -> Unit
        }
        var tried: AutoCloseable? = null
        try {
            val device = BluetoothAccess.adapter(context)!!.getRemoteDevice(chosen.address)
            val socket = device.createRfcommSocketToServiceRecord(BluetoothAccess.SERIAL_PORT)
            tried = socket
            trying = socket
            synchronized(ONE) { // A second one waits until the first has really ended.
                if (ended) throw IOException("Closed")
                cutAfter(connectMs, { socket.close() }) { dial(socket) } // Usually up to about 12 seconds. [end] cuts it short.
            }
            return Lent(BluetoothLink(socket.inputStream, socket.outputStream, chosen.address) { socket.close() }.also { link = it; if (ended) it.end() })
        } catch (e: Exception) { // Out of reach, switched off, or permission taken back.
            Log.w("EdgeBluetooth", "Adapter could not be reached", e)
            try { tried?.close() } catch (ignored: IOException) { }
            throw LinkProblem("${chosen.name} does not answer. Is the car near?")
        } finally {
            trying = null
        }
    }

    /** Lets go of the adapter, for example because the cable is in now. */
    fun drop() {
        link?.end()
        link = null
    }

    /** The recording service is over. */
    fun end() {
        ended = true
        try { trying?.close() } catch (ignored: Exception) { }
        drop()
    }

    /** One use of the kept connection. Closing it keeps the connection, unless the adapter said nothing at all in this use. */
    private class Lent(private val link: BluetoothLink) : SerialLink {
        private var open = true
        private var heard = false
        override val lagMs get() = link.lagMs

        private fun check() { if (!open) throw IOException("Closed") }
        override fun write(bytes: ByteArray) { check(); link.write(bytes) }
        override fun read(timeoutMs: Int): ByteArray { check(); return link.read(timeoutMs).also { if (it.isNotEmpty()) heard = true } }
        override fun discardInput() { check(); link.discardInput() }
        override fun close() {
            if (open && !heard) link.end()
            open = false
        }
    }

    companion object {
        private val ONE = Any() // Held while connecting, by whichever opener.
        internal var connectMs = 15_000L // SEEN on 2026-12-30: one hung for about 155 s. Tests make it shorter.

        @SuppressLint("MissingPermission")
        internal var dial: (BluetoothSocket) -> Unit = { it.connect() } // Tests have no adapter.
    }
}

/** The one place that knows whether the adapter is on the cable or in the air. A plugged-in cable always wins. */
object Adapters {
    fun status(context: Context): AdapterStatus {
        val cable = UsbAccess.status(context)
        return if (cable != AdapterStatus.NONE) cable else BluetoothAccess.status(context, AppSettings(context).bluetooth)
    }

    fun overBluetooth(context: Context): Boolean = UsbAccess.status(context) == AdapterStatus.NONE && AppSettings(context).bluetooth != null
}

class AdapterOpener(private val context: Context) : LinkOpener {
    private val usb = UsbOpener(context)
    private val bluetooth = BluetoothOpener(context)

    /** Over Bluetooth there is no speed to find. */
    override fun speeds(): List<Int> = if (Adapters.overBluetooth(context)) super.speeds().take(1) else super.speeds()

    override fun open(baud: Int): SerialLink? {
        val chosen = AppSettings(context).bluetooth
        if (chosen != null && Adapters.overBluetooth(context)) return bluetooth.open(chosen)
        bluetooth.drop()
        return usb.open(baud)
    }

    fun unplugged(deviceName: String) = usb.unplugged(deviceName)

    fun end() = bluetooth.end()
}
