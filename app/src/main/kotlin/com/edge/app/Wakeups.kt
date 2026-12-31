package com.edge.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/**
 * What ends the rest of a parked car. Sure signs that the car was switched on: power in the charger, a cable, and the car's own Bluetooth
 * where the owner has paired the phone with it. Signs that it may be: the phone moves away with the car, or somebody takes it in hand.
 * The motion sensors watch by themselves while the phone sleeps, need no permission and tell no place.
 */
internal class Wakeups(private val context: Context, private val onWake: (sure: Boolean) -> Unit) {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val motion: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

    /** Android tells of driving off half a minute late. These are earlier: the phone is lifted or tilted, as when it is put into its mount. */
    private val hands = sensors?.getSensorList(Sensor.TYPE_ALL).orEmpty().filter { it.type in HANDS && it.isWakeUpSensor }
    private var armed = false
    private var quietUntil = 0L
    private var settledAt = 0L // Until then the phone is only being put away.

    private val moved = object : TriggerEventListener() { // Android calls it once, then it has to be set again.
        override fun onTrigger(event: TriggerEvent?) = driven()
    }
    private val handled = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = handled(event.sensor.name)
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = wake(intent.action.orEmpty(), true)
    }
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            // Never the adapter itself: the looks at the battery connect to it.
            if (device != null && device.address != AppSettings(context).bluetooth?.address && isCar(device)) wake("the car's own Bluetooth", true)
        }
    }

    /** A phone that is carried about all day must not look for the car each time. Driving off still wakes it. */
    internal fun handled(name: String) {
        val now = SystemClock.elapsedRealtime()
        if (!armed || now < settledAt || now < quietUntil) return
        quietUntil = now + QUIET_MS
        wake(name, false)
    }

    /** Motion in the first minute does not count, but the next one must. */
    internal fun driven() {
        if (armed && SystemClock.elapsedRealtime() < settledAt) motion?.let { sensors?.requestTriggerSensor(moved, it) } else wake("motion", false)
    }

    private fun wake(why: String, sure: Boolean) {
        if (!armed) return
        Log.i("EdgeWakeups", "Looking for the car: $why")
        off()
        onWake(sure)
    }

    fun on() {
        if (armed) return
        armed = true
        settledAt = SystemClock.elapsedRealtime() + SETTLE_MS
        val events = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED) }
        ContextCompat.registerReceiver(context, power, events, ContextCompat.RECEIVER_NOT_EXPORTED)
        // Bluetooth is a program of its own on the phone, so this one has to be exported. No other app may send this message.
        ContextCompat.registerReceiver(context, radio, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED), ContextCompat.RECEIVER_EXPORTED)
        val drives = motion != null && sensors?.requestTriggerSensor(moved, motion) == true
        val held = hands.count { sensors?.registerListener(handled, it, SensorManager.SENSOR_DELAY_NORMAL) == true }
        Log.i("EdgeWakeups", "Asleep. Motion ${if (drives) "wakes" else "cannot wake"} this phone, $held more sensors listen")
    }

    fun off() {
        if (!armed) return
        armed = false
        context.unregisterReceiver(power)
        context.unregisterReceiver(radio)
        motion?.let { sensors?.cancelTriggerSensor(moved, it) }
        sensors?.unregisterListener(handled)
    }

    companion object {
        /** Tilt, and Samsung's own "wake up motion", which other makers do not have. */
        private val HANDS = setOf(22, 65590)
        internal const val QUIET_MS = 10 * 60_000L

        /** SEEN on 2026-12-30: a tilt woke the phone 2 s after it went to sleep. */
        internal const val SETTLE_MS = 60_000L

        /** The hands-free set or the radio of a car, and not headphones or the adapter. */
        @SuppressLint("MissingPermission")
        internal fun isCar(device: BluetoothDevice): Boolean = try {
            device.bluetoothClass?.deviceClass in setOf(BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE, BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO)
        } catch (e: SecurityException) {
            false
        }
    }
}

/** After the phone has started, or the app was updated: watch for the car again without anybody touching the phone. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // Bluetooth may still be starting. A cable that needs an OK again is for the owner.
        if (AppSettings(context).autoRecord && Adapters.status(context) in setOf(AdapterStatus.READY, AdapterStatus.BLUETOOTH_OFF)) RecordService.start(context)
    }
}
