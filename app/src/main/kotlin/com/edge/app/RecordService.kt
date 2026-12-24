package com.edge.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.edge.core.LiveState
import com.edge.core.Phase

/** Keeps the real recording going with the screen off. The demo never runs here. */
class RecordService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var opener: AdapterOpener
    private lateinit var wakeLock: PowerManager.WakeLock
    @Volatile private var phase: Phase? = null
    private var waitingSince: Long? = null // This and the next one: engine thread only.
    private var wasAbsent = false
    private var lastStart = 0
    private var shown = ""
    private var destroyed = false
    private val giveUp: Runnable = object : Runnable {
        override fun run() {
            // Plugged in but not usable now, because another app has it or the owner has not allowed it yet: keep trying.
            if (Adapters.status(this@RecordService) !in setOf(AdapterStatus.NONE, AdapterStatus.BLUETOOTH_OFF)) main.postDelayed(this, GIVE_UP_MS) else stopReal()
        }
    }

    /** A Bluetooth adapter stays in the car, and asking for the voltage keeps it awake. A parked car must not feed that for hours. */
    private val letGo = Runnable { if (Adapters.overBluetooth(this)) stopReal() }
    private var idle = false // Engine thread only.

    private val detached = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                ?.let { opener.unplugged(it.deviceName) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        opener = AdapterOpener(this)
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Edgetastic:recording")
        wakeLock.setReferenceCounted(false)
        val channel = NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW)
        notifications().createNotificationChannel(channel)
        ContextCompat.registerReceiver(
            this, detached, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (intent?.action == ACTION_STOP) {
            Runner.stoppedByOwner = true
            stopReal()
            if (!realRunning()) stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION, notification("Edgetastic", "Looking for the adapter."),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } catch (e: RuntimeException) {
            // Android refuses when we are in the background, or when there is no adapter we may use.
            Log.w(TAG, "Not allowed to record in the background now", e)
            // No intent: Android ended us during a drive and has now started us again. The driver must know.
            if (intent == null && Adapters.status(this) != AdapterStatus.NONE) {
                val text = "Android stopped the recording. Open Edgetastic to go on."
                notifications().notify(NOTIFICATION, notification("Not recording", text, running = false))
            }
            if (!realRunning()) stopSelf(startId)
            return START_NOT_STICKY
        }
        shown = ""
        Runner.start(
            demo = false, folder = TripStore.realFolder(this), opener = opener, settings = AppSettings(this).engine(),
            onState = this::onState, onEnd = { main.post { finishUp() } },
        )
        return START_STICKY // If Android kills us for memory, it may start us again. The cut trip is then recovered.
    }

    /** On the engine thread, so the wake lock is taken before the processor can go to sleep. */
    internal fun onState(state: LiveState) {
        val before = phase
        phase = state.phase
        if (state.phase == Phase.RECORDING) {
            idle = false
            main.removeCallbacks(letGo)
        } else if (!idle) {
            idle = true
            main.postDelayed(letGo, GIVE_UP_MS)
        }
        holdAwake(stayAwake(state.phase, SystemClock.elapsedRealtime()))
        if (before != state.phase) {
            main.removeCallbacks(giveUp)
            if (state.phase == Phase.NO_ADAPTER) main.postDelayed(giveUp, GIVE_UP_MS)
            if (before == Phase.RECORDING) {
                Thread({ TripStore(TripStore.realFolder(this)).study() }, "edge-study").start()
                UploadJob.schedule(this)
            }
        }
        val (title, text) = notificationText(state)
        main.post {
            if (shown != title + text && realRunning()) {
                shown = title + text
                // Without notification permission Android simply does not show it.
                notifications().notify(NOTIFICATION, notification(title, text))
            }
        }
    }

    /** A sleeping phone would miss the engine starting, so short stops count too. A parked car must not empty the battery. */
    internal fun stayAwake(phase: Phase, now: Long): Boolean {
        val absent = phase == Phase.NO_ADAPTER
        if (phase == Phase.RECORDING || (wasAbsent && !absent)) waitingSince = null // A new wait starts now.
        wasAbsent = absent
        if (phase == Phase.RECORDING) return true
        // Without an adapter too: a loose plug may be back in a moment. [giveUp] ends that wait sooner.
        val since = waitingSince ?: now.also { waitingSince = it }
        return now - since < WAIT_AWAKE_MS
    }

    @Synchronized
    private fun holdAwake(wanted: Boolean) {
        if (wanted && !destroyed && !wakeLock.isHeld) wakeLock.acquire()
        if (!wanted && wakeLock.isHeld) wakeLock.release()
    }

    private fun realRunning() = Runner.live.value.let { it.running && !it.demo }

    private fun stopReal() {
        if (realRunning()) Runner.stop()
    }

    private fun finishUp() {
        holdAwake(false)
        if (realRunning()) return // Started again in the meantime.
        UploadJob.schedule(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStart) // Not a plain stopSelf: that would also cancel a start still on its way.
    }

    override fun onDestroy() {
        stopReal()
        opener.end()
        main.removeCallbacksAndMessages(null)
        unregisterReceiver(detached)
        synchronized(this) { destroyed = true } // The engine may need a moment to stop. It must not take the lock again.
        holdAwake(false)
        super.onDestroy()
    }

    private fun notifications() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notification(title: String, text: String, running: Boolean = true): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(running)
            .setAutoCancel(!running)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { if (running) addAction(0, "Stop", stop) }
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.edge.app.STOP"
        private const val TAG = "EdgeService"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION = 1
        private const val WAIT_AWAKE_MS = 30 * 60_000L
        private const val GIVE_UP_MS = 10 * 60_000L // No adapter for this long: nothing left to do.

        /** Call only while the app is on the screen. False when Android refuses. */
        fun start(context: Context): Boolean = try {
            // Not startForegroundService: Android then ends the whole app if the adapter is pulled out before the
            // service has shown its notification. On the screen a plain start is allowed and does the same.
            context.startService(Intent(context, RecordService::class.java))
            true
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Android refused to start recording", e)
            false
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordService::class.java).setAction(ACTION_STOP))
        }

        /** Title and text. Changes at most once a minute while recording. */
        fun notificationText(state: LiveState): Pair<String, String> = when (state.phase) {
            Phase.RECORDING -> "Recording" to "${(state.seconds / 60).toInt()} min"
            Phase.CONNECTING -> "Connecting" to state.message
            Phase.WAITING -> "Waiting for the car" to state.message
            Phase.NO_ADAPTER -> "No adapter" to state.message.ifEmpty { "Looking for the adapter." }
            Phase.ERROR -> "Problem" to state.message
        }
    }
}
