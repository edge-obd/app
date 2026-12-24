package com.edge.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.util.Log
import com.edge.core.LinkNotAllowed
import com.edge.core.LinkOpener
import com.edge.core.SerialLink
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException

enum class AdapterStatus { NONE, NEEDS_PERMISSION, READY, BLUETOOTH_OFF }

/** Finding the adapter and asking for it. Sends nothing to it. */
object UsbAccess {
    const val FTDI_VENDOR = 0x0403
    const val ACTION_PERMISSION = "com.edge.app.USB_PERMISSION"

    fun manager(context: Context): UsbManager? = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    /** Any FTDI device will do, whatever its product id, but one that names itself an OBDLink goes first. */
    fun find(manager: UsbManager?): UsbDevice? {
        val found = manager?.deviceList?.values.orEmpty().filter { it.vendorId == FTDI_VENDOR }
        return found.firstOrNull { isObdLink(it.productName, it.manufacturerName) } ?: found.firstOrNull()
    }

    fun isObdLink(product: String?, maker: String?): Boolean =
        product.orEmpty().contains("OBD", ignoreCase = true) || maker.orEmpty().contains("ScanTool", ignoreCase = true)

    fun status(context: Context): AdapterStatus {
        val manager = manager(context)
        val device = find(manager) ?: return AdapterStatus.NONE
        return if (manager?.hasPermission(device) == true) AdapterStatus.READY else AdapterStatus.NEEDS_PERMISSION
    }

    /** Shows Android's question. The answer comes back as [ACTION_PERMISSION]: check hasPermission then, not the extras. */
    fun ask(context: Context, device: UsbDevice) {
        val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
        val answer = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager(context)?.requestPermission(device, answer)
    }
}

/** Opens the adapter for the engine. */
class UsbOpener(context: Context) : LinkOpener {
    private val manager = UsbAccess.manager(context)
    @Volatile private var link: UsbLink? = null

    override fun open(baud: Int): SerialLink? {
        val device = UsbAccess.find(manager) ?: return null
        // Android forgets a one-time OK when the plug comes out. "No adapter" would send the owner looking for the wrong thing.
        if (manager?.hasPermission(device) != true) throw LinkNotAllowed("The phone needs your OK to use the adapter. Open Edgetastic.")
        var opened: UsbSerialPort? = null
        return try {
            // The driver is made directly. The library's own search knows only FTDI's standard product ids.
            val port = FtdiSerialDriver(device).ports.first() as FtdiSerialDriver.FtdiSerialPort
            opened = port
            port.open(manager.openDevice(device) ?: throw IOException("Android gave no access"))
            port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            port.setLatencyTimer(LATENCY_MS)
            // The laptop driver raises both lines when it opens the port. Do the same here.
            port.setDTR(true)
            port.setRTS(true)
            UsbLink(port, device.deviceName).also { link = it }
        } catch (e: Exception) { // Unplugged half way, or a chip that refuses a setting.
            Log.w("EdgeUsb", "Adapter could not be opened", e)
            opened?.let(::closeQuietly)
            throw IOException("The adapter is plugged in but cannot be opened. Another app may be using it.", e)
        }
    }

    /** Android says this device was unplugged. */
    fun unplugged(deviceName: String) {
        link?.let { if (it.deviceName == deviceName) it.unplugged() }
    }

    private companion object {
        // How long the chip may hold a short reply. Its own 16 ms slows every request. At 1 ms it would wake the phone
        // a thousand times a second, because the chip also reports that often when it has nothing to say.
        const val LATENCY_MS = 4
    }
}

/** Raw bytes over USB. */
class UsbLink(private val port: UsbSerialPort, val deviceName: String) : WaitingLink("edge-usb", "USB error") {
    init { begin() }

    override fun receive(buffer: ByteArray): Int = port.read(buffer, 0) // Zero: no time limit. Closing the port ends the wait.
    override fun send(bytes: ByteArray) = port.write(bytes, WRITE_TIMEOUT_MS)
    override fun purge() = port.purgeHwBuffers(false, true)
    override fun shut() = closeQuietly(port)

    /** Android says the adapter is gone. */
    fun unplugged() = fail(IOException("Adapter unplugged"))

    private companion object { const val WRITE_TIMEOUT_MS = 1000 }
}

private fun closeQuietly(port: UsbSerialPort) {
    try {
        port.close()
    } catch (ignored: Exception) { // Already closed, or already unplugged.
    }
}
