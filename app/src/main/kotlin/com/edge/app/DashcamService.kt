package com.edge.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.edge.core.Phase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Whether to film now, and if not, why. */
internal enum class Wish(val text: String) {
    FILM("Filming the road."),
    STANDS("Films when the car drives."),
    HOT("The phone is too hot to film."),
    FULL("No room for video on this phone."),
    OFF("Off"),
}

/** [age]: milliseconds since the car last answered. */
internal fun wishOf(live: Runner.Live, age: Long, hot: Boolean, full: Boolean): Wish = when {
    live.demo || (!live.running && !live.resting) -> Wish.OFF
    live.state.phase != Phase.RECORDING || live.state.tripId == null || !live.drive.moving || age > 15_000 -> Wish.STANDS
    hot -> Wish.HOT
    full -> Wish.FULL
    else -> Wish.FILM
}

/** What the pages show of the dashcam. */
object Dashcam {
    data class State(val filming: Boolean = false, val text: String = "")

    val state = MutableStateFlow(State())

    /** The film of the last try, for looking whether the phone stands right. Null while there is none. */
    val tried = MutableStateFlow<File?>(null)

    fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
}

/**
 * Films while the trip recorder says that the car moves, and lets go of the camera when it stands.
 *
 * Android gives the camera only to a service that was started with the app on the screen. So this one starts then, waits
 * without using the camera, and goes on with the screen off. After a restart of the phone the app has to be opened once.
 */
class DashcamService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val settings by lazy { AppSettings(this) }
    private val store by lazy { FilmStore.of(this) }
    private lateinit var filmer: Filmer
    private var work: Job? = null
    private var trying: Job? = null
    private var stops = HardStops()
    private var pauseUntil = 0L
    private var idleSince: Long? = null
    private var shown = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        filmer = Filmer(this)
        notifications().createNotificationChannel(NotificationChannel(CHANNEL, "Dashcam", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
            ServiceCompat.startForeground(this, NOTIFICATION, notification(shown.ifEmpty { Wish.STANDS.text }), type)
        } catch (e: RuntimeException) { // No permission, or not on the screen.
            Log.w(TAG, "Android does not allow the dashcam now", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TRY) tryOut()
        if (work == null) {
            store.clean()
            work = scope.launch { while (true) { step(); delay(if (Runner.live.value.resting) REST_MS else STEP_MS) } }
        }
        return START_NOT_STICKY // Started again by Android it would get no camera.
    }

    private fun step() {
        if (trying?.isActive == true) return
        val live = Runner.live.value
        val now = SystemClock.elapsedRealtime()
        val wish = if (settings.dashcam) wishOf(live, now - live.receivedAt, hot(), store.full()) else Wish.OFF
        if (wish == Wish.OFF) {
            filmer.stop()
            tell(Wish.STANDS.text)
            val since = idleSince ?: now.also { idleSince = it } // The recorder may still be starting.
            if (!settings.dashcam || now - since > OFF_MS) stopSelf()
            return
        }
        idleSince = null
        if (wish == Wish.FILM) {
            val problem = filmer.problem
            if (problem != null && !filmer.filming && pauseUntil == 0L) pauseUntil = now + AGAIN_MS
            if (now >= pauseUntil) {
                pauseUntil = 0
                filmer.start(store, live.state.tripId!!, live.state.seconds + (now - live.receivedAt) / 1000.0, settings.filmCamera, settings.filmQuality, settings.filmBytes)
            }
            live.state.sensors.firstOrNull { it.header == "VSS (km/h)" }?.let { speed ->
                val at = live.state.readAt[speed.id]
                if (at != null && stops.add(at, live.state.latest[speed.id]) != null) filmer.keep()
            }
            tell(if (filmer.filming || problem == null) wish.text else problem)
        } else {
            filmer.stop()
            tell(wish.text)
        }
    }

    /** Ten seconds in a folder of its own. Works like the real thing, also with the screen off. */
    private fun tryOut() {
        if (trying?.isActive == true || filmer.filming) return
        trying = scope.launch {
            val folder = File(cacheDir, "try").apply { deleteRecursively() }
            val trial = FilmStore(folder)
            Dashcam.tried.value = null
            tell("Filming for 10 seconds.")
            filmer.start(trial, "try", 0.0, settings.filmCamera, settings.filmQuality, Long.MAX_VALUE)
            delay(11_500)
            filmer.stop()
            delay(1_500)
            Dashcam.tried.value = trial.list().firstOrNull()?.file
            tell(filmer.problem ?: if (Dashcam.tried.value == null) "Nothing was filmed." else "The try is ready.")
            delay(1_000)
        }
    }

    private fun hot() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
        (getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    private fun tell(text: String) {
        Dashcam.state.value = Dashcam.State(filmer.filming, text)
        if (shown == text) return
        shown = text
        notifications().notify(NOTIFICATION, notification(text))
    }

    override fun onDestroy() {
        scope.cancel()
        filmer.end()
        Dashcam.state.value = Dashcam.State()
        super.onDestroy()
    }

    private fun notifications() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notification(text: String): Notification = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification).setContentTitle("Dashcam").setContentText(text)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true).setOnlyAlertOnce(true).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()

    companion object {
        private const val TAG = "EdgeDashcam"
        private const val CHANNEL = "dashcam"
        private const val NOTIFICATION = 2
        private const val ACTION_TRY = "com.edge.app.TRY"
        private const val STEP_MS = 500L
        private const val REST_MS = 5_000L // Parked, with the phone asleep.
        private const val AGAIN_MS = 30_000L
        private const val OFF_MS = 20_000L

        /** Only while the app is on the screen. Does nothing without the owner's wish and Android's permission. */
        fun start(context: Context) {
            if (AppSettings(context).dashcam && Dashcam.allowed(context)) begin(context, Intent(context, DashcamService::class.java))
        }

        fun tryOut(context: Context) {
            if (Dashcam.allowed(context)) begin(context, Intent(context, DashcamService::class.java).setAction(ACTION_TRY))
        }

        private fun begin(context: Context, intent: Intent) = try {
            context.startService(intent)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Android refused the dashcam", e)
        }
    }
}
