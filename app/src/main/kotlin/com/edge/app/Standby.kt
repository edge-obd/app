package com.edge.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.edge.core.Drain
import com.edge.core.LiveState
import com.edge.core.PlugLog
import com.edge.core.PlugReading
import com.edge.core.drainOf
import com.edge.core.drainText
import com.edge.core.plugVolts
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A few words over the Drive page. One that [stays] goes when something new happens, the others after a while or with a tap. */
data class News(val title: String, val text: String, val stays: Boolean = false)

/** What the recording has to tell whoever looks at the phone. The owner's wishes of 2026-12-29: car off, and what the stop took from the battery. */
object Notice {
    private val _now = MutableStateFlow<News?>(null)
    val now: StateFlow<News?> = _now.asStateFlow()

    fun say(news: News) { _now.value = news }

    /** Only when it is still this one, or whatever it is. */
    fun clear(news: News? = null) { if (news == null) _now.value = null else _now.compareAndSet(news, null) }

    val CAR_OFF = News("Car is off", "Going into standby. The next drive is recorded by itself.", stays = true)
}

private const val SHOWN_MS = 20_000L

@Composable
internal fun NewsCard(news: News, modifier: Modifier = Modifier, small: Boolean = false) {
    LaunchedEffect(news) {
        if (news.stays) return@LaunchedEffect
        delay(SHOWN_MS)
        Notice.clear(news)
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.widthIn(max = if (small) 208.dp else 420.dp).fillMaxWidth().padding(if (small) 4.dp else 8.dp).background(Ink.tile, shape).border(1.dp, Ink.cold.copy(alpha = .6f), shape)
            .clickable { Notice.clear(news) }.padding(horizontal = if (small) 10.dp else 14.dp, vertical = if (small) 6.dp else 10.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        Arrangement.spacedBy(if (small) 1.dp else 3.dp),
    ) {
        Text(news.title, color = Ink.text, fontSize = if (small) 14.sp else 17.sp, fontWeight = FontWeight.Bold)
        Text(news.text, color = Ink.text, fontSize = if (small) 13.sp else 15.sp, lineHeight = if (small) 17.sp else 20.sp)
    }
}

/** The voltages of the parked car. Only on this phone. */
internal fun plugLog(context: Context) = PlugLog(File(context.filesDir, "parked.csv"))

/** The end of the newest drive and the charge the car told last, for the stop that ends with a drive that begins at [now]. */
internal class Left(val millis: Long, val charge: Int?)

internal fun leftOf(store: TripStore, now: Long): Left? = (store.list() + store.archived()).filter { it.startMillis != null && it.startMillis < now }.maxByOrNull { it.startMillis!! }?.let { trip ->
    Left(trip.startMillis!! + ((trip.seconds ?: 0.0) * 1000).toLong(), batteryOf(trip.info)?.let { it.lastPercent ?: it.chargePercent })
}

/** Finds out at the start of a drive what the stop before it took. It speaks once. [chargeBefore] is what an engine that kept running still knows from the last drive. */
internal class Arrival(private val left: Left?, private val at: Long, private val chargeBefore: Int?, private val plug: List<PlugReading>) {
    private var said = left == null

    /** Null while there is nothing to say, or not yet: the car tells its charge at the first moment it stands. */
    fun look(state: LiveState): Drain? {
        if (said || left == null) return null
        val charge = state.charge.takeIf { it != chargeBefore || state.seconds > LAST_S }
        val drain = drainOf(left.millis, at, left.charge, charge, plug)
        val ready = when {
            drain == null -> { said = true; return null } // Too short a stop.
            drain.byCar -> true
            state.seconds > LAST_S -> true
            else -> drain.lost != null && state.seconds > (if (left.charge == null) FIRST_S else SOON_S)
        }
        if (!ready) return null
        said = true
        return drain
    }

    private companion object {
        const val FIRST_S = 15.0
        const val SOON_S = 120.0 // The car's own count is better, so it gets some time.
        const val LAST_S = 600.0
    }
}

internal fun newsOf(drain: Drain) = News("Battery while parked", drainText(drain))

/**
 * Looks at the battery of the parked car about once an hour: a few seconds of Bluetooth or cable with the adapter alone. Nothing goes to
 * the car, so it is not woken. Out of the adapter's reach there is simply no reading. Android may move the time a little, so that the phone can sleep.
 */
internal class ParkedLooks(private val context: Context, private val told: (PlugReading) -> Unit) {
    private val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val lock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Edgetastic:battery").apply { setReferenceCounted(false) }
    private val log = plugLog(context)
    @Volatile private var on = false
    @Volatile private var opener: AdapterOpener? = null
    private val due = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = look()
    }
    private val alarm get() = PendingIntent.getBroadcast(context, 2, Intent(ACTION).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun on() {
        if (on) return
        on = true
        ContextCompat.registerReceiver(context, due, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        next()
    }

    /** The car is back, or it is over. A look that is going on lets go of the adapter at once. */
    fun off() {
        if (!on) return
        on = false
        alarms.cancel(alarm)
        context.unregisterReceiver(due)
        opener?.end()
    }

    private fun next() = alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY_MS, alarm)

    internal fun look() {
        if (!on) return
        next()
        if (Adapters.status(context) != AdapterStatus.READY) return
        lock.acquire(LONGEST_MS)
        val mine = AdapterOpener(context)
        opener = mine
        val began = Runner.aside {
            try {
                val volts = if (on) read(mine) else null
                if (volts != null) PlugReading(System.currentTimeMillis(), volts).let { if (log.add(it)) told(it) }
            } finally {
                mine.end()
                opener = null
                if (lock.isHeld) lock.release()
            }
        }
        if (!began) { opener = null; lock.release() }
    }

    companion object {
        private const val ACTION = "com.edge.app.LOOK_AT_BATTERY"
        const val EVERY_MS = 60 * 60_000L
        private const val LONGEST_MS = 60_000L
        internal var read: (AdapterOpener) -> Double? = { plugVolts(it) } // Tests have no adapter.
    }
}

/** For the notification of the parked car. */
internal fun parkedNote(last: PlugReading?): String {
    val seen = last?.let { "Battery ${it.volts} V at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.millis))}. " } ?: ""
    return seen + "Records by itself when the car drives."
}
