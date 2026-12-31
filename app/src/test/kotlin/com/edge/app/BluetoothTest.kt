package com.edge.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.edge.core.LinkNotAllowed
import com.edge.core.LinkProblem
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.util.ReflectionHelpers

/** SIMULATED: Robolectric's imitation of Bluetooth. No real adapter, and no proof of how a real one behaves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class BluetoothTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val radio: BluetoothAdapter get() = BluetoothAccess.adapter(context)!!
    private val lx = Paired("OBDLink LX", "00:04:3E:00:00:01")

    @Before fun on() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(radio).setEnabled(true)
        pair(lx.name to lx.address, "Car audio" to "00:04:3E:00:00:02")
    }

    @After fun off() {
        AppSettings(context).bluetooth = null
    }

    private fun pair(vararg devices: Pair<String, String>) {
        shadowOf(radio).setBondedDevices(
            devices.map { (name, address) ->
                ShadowBluetoothDevice.newInstance(address).also { shadowOf(it).setName(name); shadowOf(it).setType(BluetoothDevice.DEVICE_TYPE_CLASSIC) }
            }.toSet(),
        )
    }

    private fun refuse() = shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)

    private fun cable() {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "/dev/bus/usb/2")
        ReflectionHelpers.setField(device, "mVendorId", UsbAccess.FTDI_VENDOR)
        shadowOf(context.getSystemService(Context.USB_SERVICE) as UsbManager).addOrUpdateUsbDevice(device, true)
    }

    // ---- the link ----

    private class Air {
        val toPhone = PipedOutputStream()
        val sent = ByteArrayOutputStream()
        var shut = 0
        val link = BluetoothLink(PipedInputStream(toPhone), sent, "a") { shut++; toPhone.close() }

        fun say(text: String) {
            toPhone.write(text.toByteArray())
            toPhone.flush()
        }
    }

    @Test fun `bytes come through in order, late or not`() {
        val air = Air()
        assertEquals(0, air.link.read(50).size)
        air.link.write("ATI\r".toByteArray())
        air.say("ELM327")
        air.say(" v1.4b\r>")
        val got = StringBuilder()
        while (!got.endsWith(">")) got.append(String(air.link.read(3000).also { assertTrue(it.isNotEmpty()) }))
        assertEquals("ELM327 v1.4b\r>", got.toString())
        assertEquals("ATI\r", air.sent.toString())
        assertTrue("the engine must know that answers hang", air.link.lagMs > 0)
        air.link.end()
        assertEquals(1, air.shut)
    }

    @Test fun `a lost connection reaches the engine and nothing more is sent`() {
        val air = Air()
        air.toPhone.close()
        assertThrows(IOException::class.java) { repeat(20) { air.link.read(500) } }
        assertFalse(air.link.alive)
        assertThrows(IOException::class.java) { air.link.write("0104\r".toByteArray()) }
        assertEquals("", air.sent.toString())
    }

    // ---- which adapter ----

    @Test fun `only paired adapters that look like one are offered`() {
        assertEquals(listOf(lx), BluetoothAccess.paired(context))
        refuse()
        assertEquals(emptyList<Paired>(), BluetoothAccess.paired(context))
    }

    @Test fun `the status follows the choice, the permission and the radio`() {
        assertEquals("nothing chosen", AdapterStatus.NONE, Adapters.status(context))
        AppSettings(context).bluetooth = lx
        assertEquals(lx, AppSettings(context).bluetooth)
        assertEquals(AdapterStatus.READY, Adapters.status(context))
        shadowOf(radio).setEnabled(false)
        assertEquals(AdapterStatus.BLUETOOTH_OFF, Adapters.status(context))
        refuse()
        assertEquals(AdapterStatus.NEEDS_PERMISSION, Adapters.status(context))
        AppSettings(context).bluetooth = null
        assertEquals(AdapterStatus.NONE, Adapters.status(context))
    }

    @Test fun `a cable always goes first`() {
        AppSettings(context).bluetooth = lx
        assertTrue(Adapters.overBluetooth(context))
        assertEquals("no speeds to try over the air", 1, AdapterOpener(context).speeds().size)
        cable()
        assertFalse(Adapters.overBluetooth(context))
        assertEquals(AdapterStatus.READY, Adapters.status(context))
        assertTrue(AdapterOpener(context).speeds().size > 1)
    }

    // ---- the kept connection ----

    private fun device(): BluetoothDevice = radio.getRemoteDevice(lx.address)

    /** Every socket the app opens to the adapter. */
    private fun sockets(): List<BluetoothSocket> = shadowOf(device()).let { shadow ->
        @Suppress("UNCHECKED_CAST")
        (ReflectionHelpers.getField<Any?>(shadow, "bluetoothSocket") as? BluetoothSocket)?.let { listOf(it) }.orEmpty()
    }

    @Test fun `the connection is kept between uses and ends with the service`() {
        AppSettings(context).bluetooth = lx
        val opener = AdapterOpener(context)
        val first = opener.open(115200)!!
        val socket = sockets().single()
        assertTrue(socket.isConnected)
        shadowOf(socket).inputStreamFeeder.apply { write("ELM327>".toByteArray()); flush() }
        assertEquals("ELM327>", String(first.read(3000)))
        first.close()
        assertThrows("a closed use sends nothing", IOException::class.java) { first.write("0104\r".toByteArray()) }
        assertTrue("kept", socket.isConnected)
        val second = opener.open(115200)!!
        second.write("ATI\r".toByteArray())
        opener.end()
        assertFalse(socket.isConnected)
        assertThrows(IOException::class.java) { second.write("ATI\r".toByteArray()) }
        assertThrows("not again after the end", LinkProblem::class.java) { opener.open(115200) }
    }

    @Test fun `a connection that said nothing is not kept`() {
        AppSettings(context).bluetooth = lx
        val opener = AdapterOpener(context)
        val use = opener.open(115200)!!
        val socket = sockets().single()
        assertEquals(0, use.read(20).size)
        use.close()
        assertFalse(socket.isConnected)
        opener.end()
    }

    @Test fun `a connect that hangs is cut, and one that is in time is not`() {
        val closed = java.util.concurrent.CountDownLatch(1)
        val hung = assertThrows(IOException::class.java) { cutAfter<Unit>(50, { closed.countDown() }) { closed.await(); throw IOException("socket closed") } }
        assertEquals("socket closed", hung.message)
        val again = java.util.concurrent.CountDownLatch(1)
        assertThrows("too late does not count", IOException::class.java) { cutAfter(50, { again.countDown() }) { again.await() } }
        val cuts = java.util.concurrent.atomic.AtomicInteger()
        assertEquals(7, cutAfter(200, { cuts.incrementAndGet() }) { 7 })
        Thread.sleep(400)
        assertEquals(0, cuts.get())
    }

    @Test fun `a hanging adapter is let go and a second connect waits for the first`() {
        AppSettings(context).bluetooth = lx
        val real = BluetoothOpener.dial
        val usual = BluetoothOpener.connectMs
        val running = java.util.concurrent.atomic.AtomicInteger()
        val most = java.util.concurrent.atomic.AtomicInteger()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val told = java.util.Collections.synchronizedList(ArrayList<String>())
        BluetoothOpener.connectMs = 200
        BluetoothOpener.dial = { socket ->
            val now = running.incrementAndGet()
            if (now > most.get()) most.set(now)
            try {
                if (calls.incrementAndGet() == 1) {
                    socket.connect() // From here on it hangs until somebody closes it.
                    val end = System.currentTimeMillis() + 10_000
                    while (socket.isConnected && System.currentTimeMillis() < end) Thread.sleep(5)
                    if (!socket.isConnected) told.add("closed")
                }
                Thread.sleep(100)
                throw IOException("socket closed")
            } finally {
                running.decrementAndGet()
            }
        }
        try {
            val openers = List(2) { AdapterOpener(context) }
            val threads = openers.map { opener -> Thread { try { opener.open(115200) } catch (e: LinkProblem) { told.add(e.message.orEmpty()) } }.apply { start() } }
            threads.forEach { it.join(20_000) }
            assertEquals("both came back: $told", 3, told.size)
            assertEquals("closed", told[0])
            assertTrue("$told", told.drop(1).all { "does not answer" in it })
            assertEquals("never two at once", 1, most.get())
        } finally {
            BluetoothOpener.dial = real
            BluetoothOpener.connectMs = usual
        }
    }

    @Test fun `what is wrong is said in words, and never as a cable`() {
        val opener = AdapterOpener(context)
        assertNull("no cable and nothing chosen", opener.open(115200))
        AppSettings(context).bluetooth = lx
        shadowOf(radio).setEnabled(false)
        val off = assertThrows(LinkNotAllowed::class.java) { opener.open(115200) }
        assertEquals("Bluetooth is off on this phone.", off.message)
        val shown = statusText(Runner.Live(running = true, state = LiveState(Phase.NO_ADAPTER, message = off.message!!)), false, AdapterStatus.BLUETOOTH_OFF)
        assertTrue(shown, shown.contains("Bluetooth is off"))
        assertFalse(shown, shown.contains("cable") || shown.contains("USB"))
        shadowOf(radio).setEnabled(true)
        refuse()
        assertTrue(assertThrows(LinkNotAllowed::class.java) { opener.open(115200) }.message!!.contains("your OK"))
        opener.end()
    }

    // 34 as in ServiceTest: below 33 the imitation lacks a permission that a real phone gives the app at installation.
    @Config(sdk = [34])
    @Test fun `a parked car is let go after ten minutes over Bluetooth, and not over the cable`() {
        fun stoppedAfter(minutes: Long, vararg phases: Phase): Boolean {
            val folder = java.io.File(context.filesDir, "park")
            assertTrue(Runner.start(demo = false, folder = folder, opener = { null }, settings = com.edge.core.EngineSettings()))
            val service = org.robolectric.Robolectric.buildService(RecordService::class.java).create()
            for (phase in phases) {
                service.get().onState(com.edge.core.LiveState(phase))
                shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(minutes))
            }
            val stopped = Runner.live.value.stopping || !Runner.live.value.running
            Runner.stop()
            val end = System.currentTimeMillis() + 10_000
            while (Runner.live.value.running && System.currentTimeMillis() < end) Thread.sleep(20)
            service.destroy()
            return stopped
        }
        pair(lx.name to lx.address)
        AppSettings(context).bluetooth = lx
        AppSettings(context).autoRecord = false // With it on, see AutoRecordTest.
        assertFalse("still time", stoppedAfter(9, Phase.WAITING))
        assertTrue("parked", stoppedAfter(11, Phase.WAITING))
        assertFalse("driving", stoppedAfter(30, Phase.RECORDING))
        assertFalse("a drive starts the time again", stoppedAfter(6, Phase.WAITING, Phase.RECORDING, Phase.WAITING))
        AppSettings(context).bluetooth = null
        assertFalse("the cable is pulled out by hand", stoppedAfter(30, Phase.WAITING))
    }

    @Test fun `common adapters are listed by the names they give themselves`() {
        for (name in listOf("OBDLink LX", "OBDII", "vLinker FD", "ELM327", "VEEPEAK", "V-LINKER", "Android-Vlink", "IOS-Vlink")) assertTrue(name, BluetoothAccess.looksRight(name))
        for (name in listOf("SYNC", "Car audio", "", null)) assertFalse(name.orEmpty(), BluetoothAccess.looksRight(name))
    }

    @Test fun `the app asks for no search and no location`() {
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in asked)
        assertFalse(asked.any { it.contains("LOCATION") || it.contains("BLUETOOTH_SCAN") || it.contains("BLUETOOTH_ADMIN") })
    }
}
