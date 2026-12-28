package com.edge.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.hardware.usb.UsbManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * What ends the rest of a parked car: the phone moves away with the car, its charger gets power, or a cable is plugged in.
 * The motion sensor watches by itself while the phone sleeps, needs no permission and tells no place.
 */
internal class Wakeups(private val context: Context, private val onWake: (power: Boolean) -> Unit) {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val motion: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private var armed = false

    private val moved = object : TriggerEventListener() { // Android calls it once, then it has to be set again.
        override fun onTrigger(event: TriggerEvent?) = wake(MOTION)
    }
    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = wake(intent.action.orEmpty())
    }

    private fun wake(why: String) {
        if (!armed) return
        Log.i("EdgeWakeups", "Looking for the car: $why")
        off()
        onWake(why != MOTION)
    }

    fun on() {
        if (armed) return
        armed = true
        val events = IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED) }
        ContextCompat.registerReceiver(context, power, events, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (motion == null || sensors?.requestTriggerSensor(moved, motion) != true) Log.w("EdgeWakeups", "No motion sensor to wake this phone")
    }

    fun off() {
        if (!armed) return
        armed = false
        context.unregisterReceiver(power)
        motion?.let { sensors?.cancelTriggerSensor(moved, it) }
    }

    private companion object { const val MOTION = "motion" }
}

/** After the phone has started, or the app was updated: watch for the car again without anybody touching the phone. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        // Bluetooth may still be starting. A cable that needs an OK again is for the owner.
        if (AppSettings(context).autoRecord && Adapters.status(context) in setOf(AdapterStatus.READY, AdapterStatus.BLUETOOTH_OFF)) RecordService.start(context)
    }
}
