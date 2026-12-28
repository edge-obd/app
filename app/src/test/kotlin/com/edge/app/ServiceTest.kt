package com.edge.app

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.edge.core.EngineSettings
import com.edge.core.LinkNotAllowed
import com.edge.core.LinkOpener
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.util.ReflectionHelpers

/** Service and permission rules, on Robolectric's imitation of Android. Not proof of how a real phone behaves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun stopEngine() {
        Runner.stop()
        val end = System.currentTimeMillis() + 10_000
        while (Runner.live.value.running && System.currentTimeMillis() < end) Thread.sleep(20)
        Runner.stoppedByOwner = false
    }

    private fun usb(name: String, vendor: Int, product: String? = null): UsbDevice {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", name)
        ReflectionHelpers.setField(device, "mVendorId", vendor)
        ReflectionHelpers.setField(device, "mProductId", 0x1234) // Not one of FTDI's own ids, on purpose.
        ReflectionHelpers.setField(device, "mProductName", product)
        return device
    }

    private fun plugIn(device: UsbDevice, allowed: Boolean) {
        shadowOf(context.getSystemService(Context.USB_SERVICE) as UsbManager).addOrUpdateUsbDevice(device, allowed)
    }

    @Test fun adapterStatusFollowsPermission() {
        assertEquals(AdapterStatus.NONE, UsbAccess.status(context))
        plugIn(usb("/dev/bus/usb/1", 0x1D6B), allowed = true)
        assertEquals("not FTDI", AdapterStatus.NONE, UsbAccess.status(context))
        plugIn(usb("/dev/bus/usb/2", UsbAccess.FTDI_VENDOR), allowed = false)
        assertEquals(AdapterStatus.NEEDS_PERMISSION, UsbAccess.status(context))
        plugIn(usb("/dev/bus/usb/2", UsbAccess.FTDI_VENDOR), allowed = true)
        assertEquals("any FTDI product id", AdapterStatus.READY, UsbAccess.status(context))
    }

    @Test fun aDeviceThatNamesItselfObdLinkGoesFirst() {
        plugIn(usb("/dev/bus/usb/1", UsbAccess.FTDI_VENDOR, "USB Serial"), allowed = true)
        plugIn(usb("/dev/bus/usb/2", UsbAccess.FTDI_VENDOR, "OBDLink SX"), allowed = true)
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        assertEquals("/dev/bus/usb/2", UsbAccess.find(manager)?.deviceName)
    }

    @Test fun nothingIsOpenedWithoutPermission() {
        assertNull(UsbOpener(context).open(115200))
        plugIn(usb("/dev/bus/usb/2", UsbAccess.FTDI_VENDOR), allowed = false)
        val told = assertThrows(LinkNotAllowed::class.java) { UsbOpener(context).open(115200) }
        assertTrue(told.message, "needs your OK" in told.message!!)
    }

    @Test fun startingShowsANotificationWithSleepNow() {
        val service = Robolectric.buildService(RecordService::class.java, Intent(context, RecordService::class.java))
            .create().startCommand(0, 1)
        val notification = shadowOf(service.get()).lastForegroundNotification
        assertNotNull(notification)
        assertEquals("nothing is recorded yet", "Sleep now", notification.actions.single().title.toString())
        service.destroy()
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld)
    }

    @Test fun thePhoneStaysAwakeForADriveAndAShortStopButNotForAParkedCar() {
        val service = Robolectric.buildService(RecordService::class.java).create().get()
        val minute = 60_000L
        assertTrue(service.stayAwake(Phase.WAITING, 0))
        assertTrue(service.stayAwake(Phase.CONNECTING, 29 * minute))
        assertFalse(service.stayAwake(Phase.WAITING, 30 * minute))
        assertFalse(service.stayAwake(Phase.ERROR, 31 * minute))
        assertTrue(service.stayAwake(Phase.RECORDING, 40 * minute))
        assertTrue("a new stop counts from its own start", service.stayAwake(Phase.WAITING, 200 * minute))
        assertFalse(service.stayAwake(Phase.WAITING, 230 * minute))
        assertFalse(service.stayAwake(Phase.NO_ADAPTER, 231 * minute))
        assertTrue("plugged in again", service.stayAwake(Phase.WAITING, 240 * minute))
        assertTrue(service.stayAwake(Phase.RECORDING, 250 * minute))
        assertTrue("a loose plug while driving", service.stayAwake(Phase.NO_ADAPTER, 251 * minute))
    }

    @Test fun anAdapterThatCannotBeOpenedIsNotCalledUnplugged() {
        plugIn(usb("/dev/bus/usb/2", UsbAccess.FTDI_VENDOR), allowed = true)
        val e = assertThrows(IOException::class.java) { UsbOpener(context).open(115200) }
        val state = LiveState(Phase.NO_ADAPTER, message = e.message!!)
        assertTrue(RecordService.notificationText(state).second.contains("Another app"))
        assertTrue(statusText(Runner.Live(running = true, state = state), false, AdapterStatus.READY).contains("Another app"))
    }

    @Test fun aCutTripIsFinishedWithoutTheAdapter() {
        val folder = TripStore.realFolder(context).apply { mkdirs() }
        File(folder, "Edge_USB_20261223T010203Z_0123abcd.csv.partial").writeText("Time (s),RPM\r\n0.0,900\r\n0.1,901\r\n0.2,902\r\n0.3,9")
        Runner.recover(folder)
        val end = System.currentTimeMillis() + 10_000
        while (TripStore(folder).list().isEmpty() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals("Time (s),RPM\r\n0.0,900\r\n0.1,901\r\n0.2,902\r\n", TripStore(folder).list().single().csv.readText())
    }

    @Test fun aNewStartMayFollowAStopAtOnce() {
        val nothing = LinkOpener { null }
        val folder = File(context.filesDir, "again")
        assertTrue(Runner.start(demo = false, folder = folder, opener = nothing, settings = EngineSettings()))
        assertFalse(Runner.start(demo = false, folder = folder, opener = nothing, settings = EngineSettings()))
        Runner.stop()
        assertTrue(Runner.live.value.stopping || !Runner.live.value.running)
        assertTrue(Runner.start(demo = false, folder = folder, opener = nothing, settings = EngineSettings()))
        assertTrue(Runner.live.value.running && !Runner.live.value.stopping)
    }

    @Test fun stopWithNothingRunningEndsTheService() {
        val stop = Intent(context, RecordService::class.java).setAction(RecordService.ACTION_STOP)
        val service = Robolectric.buildService(RecordService::class.java, stop).create().startCommand(0, 1)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        assertTrue("must not start again by itself", Runner.stoppedByOwner)
        service.destroy()
    }

    @Test fun notificationSaysWhatIsHappening() {
        assertEquals("Recording" to "12 min", RecordService.notificationText(LiveState(Phase.RECORDING, seconds = 725.0)))
        assertEquals("No adapter", RecordService.notificationText(LiveState(Phase.NO_ADAPTER)).first)
    }

    @Test fun manifestAsksForNoLocationAndNamesTheServiceType() {
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toList()
        assertTrue(asked.none { it.contains("LOCATION") })
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE in asked)
        val service = context.packageManager.getServiceInfo(ComponentName(context, RecordService::class.java), 0)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, service.foregroundServiceType)
        assertFalse(service.exported)
    }

    @Test fun aStoppedTextNeverClaimsToRecord() {
        assertEquals("Not recording.", statusText(Runner.Live(), false, AdapterStatus.READY))
        val live = Runner.Live(running = true, demo = true, state = LiveState(Phase.RECORDING))
        assertEquals("Demo recording. No new readings.", statusText(live, true, AdapterStatus.NONE))
    }
}
