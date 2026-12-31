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
import com.edge.core.PlugReading
import com.edge.core.RESTING_BELOW

/** Keeps the real recording going with the screen off. The demo never runs here. */
class RecordService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var opener: AdapterOpener
    internal lateinit var wakeLock: PowerManager.WakeLock
    @Volatile private var phase: Phase? = null
    private var waitingSince: Long? = null // This and the next one: engine thread only.
    private var wasAbsent = false
    private var lastStart = 0
    private var shown = ""
    private var destroyed = false
    private val settings by lazy { AppSettings(this) }
    internal lateinit var wakeups: Wakeups
    internal lateinit var looks: ParkedLooks
    private var resting = false // Main thread only, as the wakeups are.
    @Volatile private var woken = false // By [wakeups], and no trip since.
    @Volatile private var driven = false // A trip ended since [watch] began, and no new one started.
    private val giveUp: Runnable = object : Runnable {
        override fun run() {
            // Plugged in but not usable now, because another app has it or the owner has not allowed it yet: keep trying.
            if (settings.autoRecord && settings.bluetooth != null) return // Out of reach for now. [patience] ends that.
            if (Adapters.status(this@RecordService) !in setOf(AdapterStatus.NONE, AdapterStatus.BLUETOOTH_OFF)) main.postDelayed(this, GIVE_UP_MS) else stopReal()
        }
    }

    /** A Bluetooth adapter stays in the car, and asking for the voltage keeps it awake. A parked car must not feed that for hours. */
    private val letGo = Runnable { if (!settings.autoRecord && Adapters.overBluetooth(this)) stopReal() }

    /** [patience] is over, also when the engine hangs in a call and tells nothing any more. */
    private val overtime = Runnable { if (settings.autoRecord) rest() }
    private var idle = false // Engine thread only.
    @Volatile private var arrival: Arrival? = null // What the stop before this drive took.
    private var carOff = false // Engine thread only. The car was seen off after a drive.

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
        wakeups = Wakeups(this) { sure ->
            // Whoever looks at the demo has the phone in the hand. That is no car.
            if (!sure && Runner.live.value.let { it.running && it.demo }) wakeups.on() else watch(woken = !sure)
        }
        looks = ParkedLooks(this) { reading -> main.post { if (resting && !destroyed) notifications().notify(NOTIFICATION, notification(STANDBY, parkedNote(reading))) } }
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
            // Nothing is being recorded: the owner only wants the phone to be quiet. The next drive still counts.
            if (settings.autoRecord && realRunning() && phase != Phase.RECORDING) {
                rest()
                return START_STICKY
            }
            Runner.stoppedByOwner = true
            endRest()
            stopReal()
            leave(startId)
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
        watch(woken = false)
        return START_STICKY // If Android kills us for memory, it may start us again. The cut trip is then recovered.
    }

    /** The recording may belong to a service before this one, which is told of its end instead of this one. Nothing would end this one then. */
    private fun leave(startId: Int) {
        if (realRunning()) main.postDelayed({ leave(startId) }, 1_000) else stopSelf(startId) // Does nothing when it was started again since.
    }

    /** Looks for the car, and records as long as its engine computer answers. Does nothing when that is going on already. */
    private fun watch(woken: Boolean) {
        endRest()
        shown = ""
        if (!realRunning() || Runner.live.value.stopping) {
            this.woken = woken
            driven = false
            waitingSince = SystemClock.elapsedRealtime()
            idle = false
            carOff = false
            holdAwake(true) // The phone was asleep a moment ago.
            main.removeCallbacks(overtime)
            if (settings.autoRecord) main.postDelayed(overtime, patience(Phase.NO_ADAPTER)) // The very first connect can hang.
        }
        Runner.start(
            demo = false, folder = TripStore.realFolder(this), opener = opener, settings = settings.engine(),
            onState = this::onState, onEnd = { main.post { finishUp() } },
        )
    }

    /** The car is parked. Lets go of the adapter and of the phone, so that both can sleep. [wakeups] goes on from here. */
    private fun rest() {
        if (!realRunning() || Runner.live.value.state.phase == Phase.RECORDING) return
        resting = true
        Runner.stop() // The rest follows in [finishUp].
    }

    private fun endRest() {
        resting = false
        wakeups.off()
        looks.off()
        Runner.rest(false)
    }

    /**
     * How long to watch a car that does not answer. The car is off soon after a trip, so phone and adapter sleep then, on a charger too:
     * each question keeps the adapter awake, and that takes from the car's battery. Being woken can be a false alarm. Without the adapter
     * in reach the phone is not in the car.
     */
    private fun patience(phase: Phase): Long {
        val near = phase == Phase.WAITING || phase == Phase.CONNECTING
        return when {
            driven -> AFTER_TRIP_MS
            woken -> if (near) WOKEN_MS else WOKEN_ALONE_MS
            else -> if (near) GIVE_UP_MS else ALONE_MS
        }
    }

    /** On the engine thread, so the wake lock is taken before the processor can go to sleep. */
    internal fun onState(state: LiveState) {
        settings.learn(state) // Here and not on a page, so that it is kept with the screen off too.
        val before = phase
        phase = state.phase
        if (state.phase == Phase.RECORDING) {
            woken = false
            driven = true
            idle = false
            main.removeCallbacks(letGo)
            if (before != Phase.RECORDING) {
                if (settings.autoRecord) lightUp()
                carOff = false
                arrive(state)
            }
            arrival?.look(state)?.let { Notice.say(newsOf(it)) }
        } else if (!idle) {
            idle = true
            main.postDelayed(letGo, GIVE_UP_MS)
        }
        val auto = settings.autoRecord
        val now = SystemClock.elapsedRealtime()
        val limit = if (auto) patience(state.phase) else WAIT_AWAKE_MS
        val awake = stayAwake(state.phase, now, limit)
        main.removeCallbacks(overtime)
        if (auto && awake && state.phase != Phase.RECORDING) {
            val left = limit - (now - (waitingSince ?: now))
            main.postDelayed(overtime, if (state.phase == Phase.CONNECTING) maxOf(left, STARTING_MS) else left) // A car that answers is not cut off.
        }
        if (awake || !auto) holdAwake(awake) else main.post(::rest) // Awake until that is done.
        if (before != state.phase) {
            main.removeCallbacks(giveUp)
            if (state.phase == Phase.NO_ADAPTER) main.postDelayed(giveUp, GIVE_UP_MS)
            if (before == Phase.RECORDING) {
                Thread({ TripStore(TripStore.realFolder(this)).study() }, "edge-study").start()
                UploadJob.schedule(this)
            }
        }
        // After a drive the voltage falls once the engine and its generator stand still. The adapter alone tells it.
        if (state.phase == Phase.WAITING && driven && !carOff && state.volts?.let { it < RESTING_BELOW } == true) {
            carOff = true
            plugLog(this).add(PlugReading(System.currentTimeMillis(), state.volts!!))
            if (settings.autoRecord) Notice.say(Notice.CAR_OFF)
        }
        val (title, text) = if (carOff && settings.autoRecord && state.phase == Phase.WAITING) Notice.CAR_OFF.title to "Going into standby." else notificationText(state)
        main.post {
            if (shown != title + text && realRunning()) {
                shown = title + text
                // Without notification permission Android simply does not show it.
                notifications().notify(NOTIFICATION, notification(title, text))
            }
        }
    }

    /** A drive begins: looks up when the last one ended and what the battery had then. */
    private fun arrive(state: LiveState) {
        Notice.clear()
        arrival = null
        val now = System.currentTimeMillis()
        val known = state.charge
        Thread({ arrival = Arrival(leftOf(TripStore(TripStore.realFolder(this)), now), now, known, plugLog(this).all()) }, "edge-arrival").start()
    }

    /** The car drives: the gauges come up by themselves, see [MainActivity]. */
    @Suppress("DEPRECATION") // The newer ways need an activity, and Android lets a service open none.
    private fun lightUp() = (getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "Edgetastic:gauges").acquire(3_000)

    /** A sleeping phone would miss the engine starting, so short stops count too. A parked car must not empty the battery. */
    internal fun stayAwake(phase: Phase, now: Long, limit: Long = WAIT_AWAKE_MS): Boolean {
        val absent = phase == Phase.NO_ADAPTER
        // A new wait starts after a trip, and when the cable is plugged in again. Bluetooth comes and goes by itself in a parked car.
        if (phase == Phase.RECORDING || (wasAbsent && !absent && !woken && !Adapters.overBluetooth(this))) waitingSince = null
        wasAbsent = absent
        if (phase == Phase.RECORDING) return true
        // Without an adapter too: a loose plug may be back in a moment. [giveUp] ends that wait sooner.
        val since = waitingSince ?: now.also { waitingSince = it }
        return now - since < limit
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
        if (realRunning()) return // Started again in the meantime.
        main.removeCallbacks(overtime)
        holdAwake(false)
        if (destroyed) return
        UploadJob.schedule(this)
        // After a fault too: the next drive is worth another try.
        if (settings.autoRecord && !Runner.stoppedByOwner && (resting || Runner.live.value.state.phase == Phase.ERROR)) {
            resting = true
            opener.end() // A Bluetooth adapter stays awake as long as it is connected.
            opener = AdapterOpener(this)
            Runner.rest(true)
            wakeups.on()
            looks.on()
            Notice.clear(Notice.CAR_OFF) // The Drive page says it now.
            notifications().notify(NOTIFICATION, notification(STANDBY, parkedNote(null)))
            return
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStart) // Not a plain stopSelf: that would also cancel a start still on its way.
    }

    override fun onDestroy() {
        wakeups.off()
        looks.off()
        Notice.clear()
        Runner.rest(false)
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
            .apply { if (running) addAction(0, if (settings.autoRecord && title !in STOPS) "Sleep now" else "Stop", stop) }
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.edge.app.STOP"
        private const val TAG = "EdgeService"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION = 1
        internal const val STANDBY = "Car off, in standby"
        private val STOPS = setOf("Recording", STANDBY) // Here the button ends it for good. Else the phone goes to sleep and wakes with the car.
        private const val WAIT_AWAKE_MS = 30 * 60_000L
        private const val GIVE_UP_MS = 10 * 60_000L // No adapter for this long: nothing left to do.
        private const val AFTER_TRIP_MS = 2 * 60_000L
        private const val WOKEN_MS = 5 * 60_000L
        private const val WOKEN_ALONE_MS = 60_000L
        private const val ALONE_MS = 2 * 60_000L
        private const val STARTING_MS = 2 * 60_000L // Asking the car everything takes about half a minute and tells nothing meanwhile.

        /** On the screen always allowed. From [StartReceiver] too, on most phones. False when Android refuses. */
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
