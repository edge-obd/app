package com.edge.app

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import com.edge.core.Cars
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.simulatedOpener
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSensor

/** A phone that stays in the car. SIMULATED: no real car, adapter or motion. The engine is held still so that only the service is tested. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoRecordTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val lx = Paired("OBDLink LX", "00:04:3E:00:00:01")
    private var service: ServiceController<RecordService>? = null

    @Before fun adapterInTheCar() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val radio = BluetoothAccess.adapter(context)!!
        shadowOf(radio).setEnabled(true)
        shadowOf(radio).setBondedDevices(setOf(ShadowBluetoothDevice.newInstance(lx.address).also { shadowOf(it).setName(lx.name); shadowOf(it).setType(BluetoothDevice.DEVICE_TYPE_CLASSIC) }))
        AppSettings(context).bluetooth = lx
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        shadowOf(sensors).addSensor(ShadowSensor.newInstance(Sensor.TYPE_SIGNIFICANT_MOTION))
    }

    @After fun off() {
        service?.destroy()
        Runner.stop()
        until("ended") { !Runner.live.value.running }
        Runner.stoppedByOwner = false
        AppSettings(context).bluetooth = null
        AppSettings(context).autoRecord = true
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(what, System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun later(minutes: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(minutes))

    private fun begin(): RecordService = Robolectric.buildService(RecordService::class.java, Intent(context, RecordService::class.java)).also { service = it }.create().startCommand(0, 1).get()

    /** The lock that keeps the phone awake, and not the short one that lights up the screen. */
    private fun awake() = service!!.get().wakeLock.isHeld

    /** What the engine tells every few seconds while it waits. */
    private fun RecordService.waits(phase: Phase = Phase.WAITING) {
        onState(LiveState(phase))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun aParkedCarIsLeftAloneAndWatchedAgainWhenPowerComesBack() {
        val it = begin()
        it.waits()
        assertTrue(awake())
        later(11)
        it.waits()
        until("rests") { Runner.live.value.resting }
        assertFalse("the phone may sleep", awake())
        assertFalse(Runner.live.value.running)
        assertFalse("the service stays", shadowOf(it).isStoppedBySelf)
        assertEquals("Car off, in standby. Records when it drives.", statusText(Runner.live.value, false, AdapterStatus.READY))

        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(Runner.live.value.running)
        assertFalse(Runner.live.value.resting)
        assertTrue(awake())

        it.waits()
        later(4) // Power means the car was switched on. It may take a while until it is started.
        it.waits()
        assertTrue(awake() && !Runner.live.value.resting)
        later(7)
        it.waits()
        until("rests again") { Runner.live.value.resting }
        assertFalse(awake())
    }

    @Suppress("DEPRECATION")
    @Test fun theGaugesLightUpWhenTheCarDrives() {
        fun lit() = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()?.let { shadowOf(it).tag == "Edgetastic:gauges" } == true
        val it = begin()
        it.waits()
        assertFalse(lit())
        it.onState(LiveState(Phase.RECORDING))
        assertTrue(lit())
    }

    @Test fun aTripIsNeverEndedByTheRest() {
        val it = begin()
        it.onState(LiveState(Phase.RECORDING))
        later(600)
        it.onState(LiveState(Phase.RECORDING))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(Runner.live.value.running && !Runner.live.value.stopping)
        it.waits()
        assertTrue("a stop counts from its own start", awake())
        later(1)
        it.waits()
        assertFalse(Runner.live.value.resting || Runner.live.value.stopping)
    }

    /** The owner on 2026-12-28: when the car is off, stop, go to sleep, and wake with the car. */
    @Test fun twoMinutesAfterATripPhoneAndAdapterSleep() {
        val it = begin()
        it.onState(LiveState(Phase.RECORDING))
        it.waits()
        later(2)
        it.waits()
        until("rests") { Runner.live.value.resting }
        assertFalse(awake())
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        it.waits()
        later(4)
        it.waits()
        assertTrue("a new look is not cut short by the trip before it", awake() && !Runner.live.value.resting)
    }

    /** The owner on 2026-12-29: say that the car is off and that it goes into standby, look at the battery now and then, and tell the drain on the next drive. */
    @Test fun aParkedCarIsToldAndItsBatteryLookedAt() {
        plugLog(context).let { java.io.File(context.filesDir, "parked.csv").delete() }
        val folder = TripStore.realFolder(context).apply { mkdirs() }
        val start = System.currentTimeMillis() - 15 * 3_600_000L
        val name = "Edge_USB_" + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(start)) + "_00000001"
        val files = listOf(java.io.File(folder, "$name.csv").apply { writeText("t\n") }, java.io.File(folder, "$name.json").apply { writeText("""{"start_utc":${start / 1000.0},"seconds":3600,"battery":{"days":700,"charge":88,"last":90}}""") })
        val real = ParkedLooks.read
        var asked = 0
        ParkedLooks.read = { asked++; 12.6 }
        try {
            val it = begin()
            it.onState(LiveState(Phase.RECORDING, seconds = 1.0))
            assertEquals(null, Notice.now.value)
            until("a drive after a long stop tells the drain") { it.onState(LiveState(Phase.RECORDING, seconds = 30.0, charge = 86)); Notice.now.value != null }
            assertEquals("Parked 14 h: about 4 % of the battery lost (90 % to 86 %). Vampire load about 200 mA. Estimate.", Notice.now.value!!.text)
            it.onState(LiveState(Phase.WAITING, volts = 14.0))
            assertTrue("the engine still runs", Notice.now.value !== Notice.CAR_OFF)
            it.onState(LiveState(Phase.WAITING, volts = 12.9))
            assertEquals(Notice.CAR_OFF, Notice.now.value)
            assertEquals(listOf(12.9), plugLog(context).all().map { one -> one.volts })
            later(2)
            it.waits()
            until("rests") { Runner.live.value.resting }
            assertEquals("the page says it now", null, Notice.now.value)
            assertEquals("Car off, in standby. Records when it drives.", statusText(Runner.live.value, false, AdapterStatus.READY))
            val alarms = shadowOf(context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager)
            assertEquals("one look is planned", 1, alarms.scheduledAlarms.size)
            java.io.File(context.filesDir, "parked.csv").delete() // The last one was a moment ago.
            it.looks.look()
            until("looked") { asked == 1 && plugLog(context).all().size == 1 }
            assertFalse("no drive, and the phone may sleep on", Runner.live.value.running || awake())
            assertEquals("and the next one", 1, alarms.scheduledAlarms.size)
            context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("the car is back", 0, alarms.scheduledAlarms.size)
            it.looks.look()
            Thread.sleep(100)
            assertEquals(1, asked)
        } finally {
            ParkedLooks.read = real
            files.forEach { it.delete() }
        }
    }

    @Test fun theDrainIsToldOnceAndNotTooEarly() {
        val hour = 3_600_000L
        fun state(seconds: Double, charge: Int?) = LiveState(Phase.RECORDING, seconds = seconds, charge = charge)
        val usual = Arrival(Left(0, 90), 14 * hour, null, emptyList())
        assertEquals(null, usual.look(state(30.0, null)))
        assertEquals(4.0, usual.look(state(40.0, 86))!!.lost!!, 0.0)
        assertEquals("once", null, usual.look(state(41.0, 86)))
        val kept = Arrival(Left(0, 90), 14 * hour, 90, emptyList())
        assertEquals("what the last drive told is no news", null, kept.look(state(30.0, 90)))
        assertEquals(86, kept.look(state(40.0, 86))!!.after)
        assertEquals("a short stop", null, Arrival(Left(0, 90), hour / 2, null, emptyList()).look(state(900.0, 80)))
        assertEquals("the first drive of all", null, Arrival(null, hour, null, emptyList()).look(state(900.0, 80)))
        val silent = Arrival(Left(0, 90), 14 * hour, null, emptyList())
        assertEquals(null, silent.look(state(300.0, null)))
        assertEquals(null, silent.look(state(601.0, null))!!.lost)
    }

    @Test fun withoutTheAdapterInReachItLooksOnlyForAShortTime() {
        val it = begin()
        it.waits(Phase.NO_ADAPTER)
        later(1)
        it.waits(Phase.NO_ADAPTER)
        assertTrue(awake())
        later(1)
        it.waits(Phase.NO_ADAPTER)
        until("rests") { Runner.live.value.resting }
        assertFalse(awake())
    }

    @Test fun stopWhileNothingIsRecordedOnlySendsThePhoneToSleep() {
        val it = begin()
        it.waits()
        val stop = Intent(context, RecordService::class.java).setAction(RecordService.ACTION_STOP)
        it.onStartCommand(stop, 0, 2)
        until("rests") { Runner.live.value.resting }
        assertFalse(Runner.stoppedByOwner || shadowOf(it).isStoppedBySelf || awake())
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the next drive counts", Runner.live.value.running)
        it.onState(LiveState(Phase.RECORDING))
        it.onStartCommand(stop, 0, 3)
        assertTrue("on a drive it is a real stop", Runner.stoppedByOwner)
        until("ended") { !Runner.live.value.running }
        assertFalse(Runner.live.value.resting)
    }

    @Test fun theCarsOwnBluetoothWakesAndOtherThingsDoNot() {
        var sure: Boolean? = null
        val wakeups = Wakeups(context) { sure = it }
        fun connects(kind: Int) {
            val device = ShadowBluetoothDevice.newInstance("00:11:22:33:44:55")
            shadowOf(device).setBluetoothClass(BluetoothClass::class.java.getDeclaredConstructor(Int::class.java).apply { isAccessible = true }.newInstance(kind))
            context.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_CONNECTED).putExtra(BluetoothDevice.EXTRA_DEVICE, device))
            shadowOf(Looper.getMainLooper()).idle()
        }
        wakeups.on()
        connects(BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES)
        connects(BluetoothClass.Device.COMPUTER_UNCATEGORIZED)
        assertEquals(null, sure)
        connects(BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE)
        assertEquals(true, sure)
        wakeups.off()
    }

    /** Seen on the owner's phone on 2026-12-28: turning the phone ended the demo. */
    @Test fun turningThePhoneNeitherEndsTheDemoNorWakesTheApp() {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        fun looks() = generateSequence { app.nextStartedService }.count { it.component?.className == RecordService::class.java.name }
        val page = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertTrue("opening the app looks for the car", looks() > 0)
        page.recreate()
        assertEquals("only turned", 0, looks())
        page.pause().resume()
        assertTrue("opened again", looks() > 0)
        page.get().startDemo()
        page.recreate()
        page.pause().resume()
        assertTrue(Runner.live.value.running && Runner.live.value.demo && !Runner.live.value.stopping)
        assertEquals(0, looks())
        page.pause().stop().destroy()
        assertTrue("leaving ends it", Runner.live.value.stopping || !Runner.live.value.running)
    }

    @Test fun aPhoneInTheHandDoesNotEndTheDemoButTheCarDoes() {
        val it = begin()
        it.waits()
        it.onStartCommand(Intent(context, RecordService::class.java).setAction(RecordService.ACTION_STOP), 0, 2)
        until("rests") { Runner.live.value.resting }
        later(2)
        Runner.start(demo = true, folder = TripStore.demoFolder(context), opener = simulatedOpener(Cars.EDGE), settings = AppSettings(context).engine())
        it.wakeups.handled("Tilt")
        assertTrue("still the demo", Runner.live.value.demo && !Runner.live.value.stopping)
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the car goes first", Runner.live.value.running && !Runner.live.value.demo)
    }

    @Test fun aPhoneThatIsCarriedAboutLooksOnceAndThenKeepsQuiet() {
        var looks = 0
        val wakeups = Wakeups(context) { looks++ }
        wakeups.handled("Tilt")
        assertEquals("not asleep, nothing to wake", 0, looks)
        repeat(5) { wakeups.on(); later(1); wakeups.handled("Tilt") }
        assertEquals(1, looks)
        later(10)
        wakeups.on()
        wakeups.handled("Tilt")
        assertEquals(2, looks)
        wakeups.off()
    }

    /** SEEN on 2026-12-30: a tilt woke the phone 2 s after it went to sleep. */
    @Test fun puttingThePhoneAwayDoesNotWakeItButPowerDoes() {
        val looks = ArrayList<Boolean>()
        val wakeups = Wakeups(context) { looks.add(it) }
        wakeups.on()
        wakeups.handled("Tilt")
        wakeups.driven()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(59))
        wakeups.handled("Tilt")
        wakeups.driven()
        assertEquals("only put away", emptyList<Boolean>(), looks)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        wakeups.driven()
        assertEquals("driving off", listOf(false), looks)
        wakeups.on()
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("at once", listOf(false, true), looks)
        wakeups.on()
        later(1)
        wakeups.handled("Tilt")
        assertEquals("what was ignored does not count as a look", listOf(false, true, false), looks)
        wakeups.off()
    }

    /** SEEN on 2026-12-30: a connect hung for about 155 s, and no state came to end the wait. */
    @Test fun theWaitEndsByTimeAloneWhenTheEngineTellsNothing() {
        val it = begin()
        later(1)
        assertTrue(awake() && !Runner.live.value.stopping)
        later(1)
        until("rests") { Runner.live.value.resting }
        assertFalse(awake())
        later(1)
        it.wakeups.handled("Tilt")
        assertTrue("woken", Runner.live.value.running && awake())
        it.waits(Phase.NO_ADAPTER)
        later(1)
        until("rests after a minute") { Runner.live.value.resting }
        assertFalse(awake())
    }

    @Test fun aCarThatAnswersIsNotCutOffWhileItIsAsked() {
        val it = begin()
        it.onState(LiveState(Phase.RECORDING))
        it.waits()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(110))
        it.waits(Phase.CONNECTING)
        later(1)
        assertFalse(Runner.live.value.resting || Runner.live.value.stopping)
        it.onState(LiveState(Phase.RECORDING))
        later(10)
        assertFalse(Runner.live.value.resting || Runner.live.value.stopping)
    }

    @Test fun anAdapterThatComesAndGoesDoesNotKeepThePhoneAwake() {
        val it = begin()
        for (minute in 1..11) {
            if (Runner.live.value.resting) break // The engine has ended, so it tells nothing any more.
            it.onState(LiveState(if (minute % 2 == 0) Phase.NO_ADAPTER else Phase.WAITING))
            later(1)
        }
        until("rests") { Runner.live.value.resting }
        assertFalse(awake())
    }

    @Test fun stopEndsTheRestToo() {
        val it = begin()
        it.waits()
        later(11)
        it.waits()
        until("rests") { Runner.live.value.resting }
        it.onStartCommand(Intent(context, RecordService::class.java).setAction(RecordService.ACTION_STOP), 0, 2)
        assertFalse(Runner.live.value.resting)
        assertTrue(shadowOf(it).isStoppedBySelf)
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("the owner said stop", Runner.live.value.running)
    }

    @Test fun afterThePhoneRestartsOnlyWithAnAdapterAndTheOwnersWish() {
        fun started(action: String): Boolean {
            StartReceiver().onReceive(context, Intent(action))
            return shadowOf(RuntimeEnvironment.getApplication()).nextStartedService?.component?.className == RecordService::class.java.name
        }
        assertTrue(started(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(started(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertFalse(started(Intent.ACTION_TIME_CHANGED))
        AppSettings(context).autoRecord = false
        assertFalse(started(Intent.ACTION_BOOT_COMPLETED))
        AppSettings(context).autoRecord = true
        AppSettings(context).bluetooth = null
        assertFalse("no adapter", started(Intent.ACTION_BOOT_COMPLETED))
    }

    @Test fun oneWakeIsEnough() {
        var woken = 0
        val wakeups = Wakeups(context) { woken++ }
        wakeups.on()
        wakeups.on()
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        context.sendBroadcast(Intent(Intent.ACTION_POWER_CONNECTED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, woken)
        wakeups.off()
    }
}
