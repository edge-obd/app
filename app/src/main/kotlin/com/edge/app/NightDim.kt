package com.edge.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ResolveInfo
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.DimChoice
import com.edge.core.NightLight
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/* The Drive page gets darker at night, as the car's own dash does. Only the brightness of this app's window: the phone's own setting is read and never written. */

/** A gauge that this car has is yellow or red. */
internal fun warns(d: DriveView, guide: CarGuide): Boolean {
    val seen = listOfNotNull(
        d.coolantLevel, d.trimLevel, d.voltsLevel, d.misfireLevels.maxOrNull().takeIf { guide.misfires },
        d.transLevel.takeIf { guide.shows(Show.TRANSMISSION) }, d.slipLevel.takeIf { guide.shows(Show.CONVERTER_SLIP) }, d.gearLevel.takeIf { guide.shows(Show.GEAR) },
    )
    return seen.any { it != Level.NONE }
}

/** Dims the window at night while the Drive page is in view, [on], and gives the brightness back at any other time. */
@Composable
internal fun NightDim(on: Boolean, warns: Boolean) {
    val context = LocalContext.current
    val window = remember(context) { context.windowOf() } ?: return
    val settings = remember(context) { AppSettings(context) }
    val choice = settings.follow { dimChoice }
    val flip = settings.follow { dimFlip }
    val percent = settings.follow { nightPercent }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(LOOK_MS)
            value = System.currentTimeMillis()
        }
    }
    val own = remember(now, on) { phoneLight(context) }
    val goal = if (on) NightLight.brightness(NightLight.night(now, ZoneId.systemDefault(), choice, flip), percent / 100f, own, warns) else null
    LaunchedEffect(window, goal) { window.fade(goal, own) }
    DisposableEffect(window) { onDispose { window.light(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) } }
}

/** Two fingers that tap the Drive page together change between day and night by hand. */
@Composable
internal fun dimsByHand(): Modifier {
    val context = LocalContext.current
    return Modifier.twoFingerTap {
        val settings = AppSettings(context)
        val flip = NightLight.flip(System.currentTimeMillis(), ZoneId.systemDefault(), settings.dimChoice, settings.dimFlip)
        settings.dimFlip = flip
        Toast.makeText(context, if (flip.night) "Dimmed" else "Bright", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Two fingers, down and up again within a moment and without moving. No other gesture of the page needs two. It listens before the page does and
 * takes the touch away from it, so that a gauge of the demo does not open as well. One finger, or a stroke, passes through untouched.
 */
@Composable
private fun Modifier.twoFingerTap(tapped: () -> Unit): Modifier {
    val go by rememberUpdatedState(tapped)
    return pointerInput(Unit) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val began = HashMap<PointerId, Offset>()
            began[first.id] = first.position
            var still = true
            var last = first.uptimeMillis
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                for (finger in event.changes) {
                    if ((finger.position - began.getOrPut(finger.id) { finger.position }).getDistance() > viewConfiguration.touchSlop) still = false
                    last = finger.uptimeMillis
                }
                if (still && began.size == 2) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            if (still && began.size == 2 && last - first.uptimeMillis <= TAP_MS) go()
        }
    }
}

@Composable
internal fun DimCard(settings: AppSettings) = Card {
    val context = LocalContext.current
    val choice = settings.follow { dimChoice }
    var percent by remember { mutableIntStateOf(settings.nightPercent) }
    Heading(Signs.MOON, "Dim at night", "Drive page only. Auto follows the sunset, estimated. By hand: tap the gauges with two fingers.", off = choice == DimChoice.DAY)
    Row {
        for ((one, name) in listOf(DimChoice.AUTO to "Auto", DimChoice.DAY to "Day", DimChoice.NIGHT to "Night")) Chip(name, choice == one) { settings.dimChoice = one }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Text("At night", color = Ink.text, fontSize = 15.sp)
        Slider(
            percent.toFloat(), { percent = it.roundToInt() }, Modifier.weight(1f).height(36.dp).semantics { contentDescription = "Brightness at night" },
            valueRange = 5f..100f, onValueChangeFinished = { settings.nightPercent = percent },
            colors = SliderDefaults.colors(thumbColor = Color(0xFFE3EAF0), activeTrackColor = Ink.cold, inactiveTrackColor = Color(0xFF2A3138)),
        )
        Text("$percent %", Modifier.width(48.dp), color = Ink.text, fontSize = 15.sp)
    }
    for (page in remember { ownPages(context) }) Quiet(page.loadLabel(context.packageManager).toString()) {
        context.startActivity(Intent().setClassName(page.activityInfo.packageName, page.activityInfo.name))
    }
}

/** Pages that only a test build has. Its manifest names them with [OWN_PAGE]. The app itself knows none, so the public one shows and holds nothing of them. */
internal fun ownPages(context: Context): List<ResolveInfo> = context.packageManager.queryIntentActivities(Intent(OWN_PAGE).setPackage(context.packageName), 0)

private const val OWN_PAGE = "com.edge.app.OWN_PAGE"

private tailrec fun Context.windowOf(): Window? = when (this) {
    is Activity -> this.window
    is ContextWrapper -> baseContext.windowOf()
    else -> null
}

/** What the phone is set to, from 0 to 1. Some phones count further than 255: full then. */
private fun phoneLight(context: Context) = (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 255) / 255f).coerceIn(.01f, 1f)

private fun Window.light(value: Float) {
    if (attributes.screenBrightness != value) attributes = attributes.apply { screenBrightness = value }
}

/** Goes to [goal] within a second. Null: back to [own], and then the phone decides again. */
private suspend fun Window.fade(goal: Float?, own: Float) {
    val set = attributes.screenBrightness
    if (goal == null && set < 0) return
    val from = if (set < 0) own else set
    val to = goal ?: own
    if (abs(to - from) > .01f) for (i in 1..STEPS) {
        light(from + (to - from) * i / STEPS)
        delay(FADE_MS / STEPS)
    }
    light(goal ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
}

private const val LOOK_MS = 20_000L
private const val FADE_MS = 1000L
private const val STEPS = 20

/** Longer than this it is a hand that holds the phone. */
private const val TAP_MS = 400L
