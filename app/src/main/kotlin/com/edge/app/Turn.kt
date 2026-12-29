package com.edge.app

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import com.edge.core.OnGlass
import com.edge.core.TurnedPage
import com.edge.core.Shift
import com.edge.core.between

/** Which way the phone is turned, for all below it: [Surface.ROTATION_0] to [Surface.ROTATION_270]. Tests and pictures say it themselves. */
internal val LocalTurn = staticCompositionLocalOf<Int?> { null }

/** The gauges of the page and where they stand on the glass. Without it nothing spins. */
internal val LocalGlass = staticCompositionLocalOf<Glass?> { null }

/**
 * Which way the phone is turned. Every gauge stays at its place on the glass when the phone is turned and only turns level, the owner's wish of
 * 2026-12-28, so the page has to know which way it went. From one side straight to the other nothing else tells the app: the page is as wide as before.
 */
@Composable
internal fun phoneTurn(): Int {
    LocalTurn.current?.let { return it }
    val view = LocalView.current
    var changes by remember(view) { mutableIntStateOf(0) }
    DisposableEffect(view) {
        val displays = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) { changes++ }
        }
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        changes++
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    // The page can have its new size before the listener is told.
    val page = LocalConfiguration.current
    return remember(view, changes, page) { view.display?.rotation ?: Surface.ROTATION_0 }
}

/** The phone lies on its side with its top to the right. */
@Composable
internal fun topToTheRight() = phoneTurn() == Surface.ROTATION_270

/**
 * Lets every gauge spin level when the phone is turned: the owner's wish of 2026-12-29, for all four ways to hold it. The page is drawn anew at once, and
 * each gauge begins as it stood on the glass before.
 */
@Stable
internal class Glass {
    private class Spot(var page: TurnedPage, var rest: OnGlass, var from: OnGlass? = null)

    private val spots = HashMap<Any, Spot>()
    private var turn = -1
    private var done by mutableFloatStateOf(1f)

    /** How often the phone was turned. */
    var turns by mutableIntStateOf(0)
        private set

    /** The dials are no longer in view. When they come back they stand level at once. */
    fun forget() {
        spots.clear()
        turn = -1
        done = 1f
    }

    suspend fun spin() = animate(0f, 1f, animationSpec = tween(SPIN, easing = FastOutSlowInEasing)) { value, _ -> done = value }

    /** Told each time the page puts the gauge [name] somewhere. */
    fun put(name: Any, page: TurnedPage, rest: OnGlass) = Snapshot.withoutReadObservation {
        val spot = spots[name]
        if (turn < 0) turn = page.turn
        when {
            spot == null -> spots[name] = Spot(page, rest)
            spot.page.turn == page.turn -> { spot.page = page; spot.rest = rest }
            // For a moment the page has its new size and not yet its new turn, or the other way round.
            spot.page.glass != page.glass -> Unit
            else -> {
                if (turn != page.turn) {
                    // Turned again on the way: it goes on from where it is seen now.
                    for (one in spots.values) one.from = one.from?.let { between(it, one.rest, done) } ?: one.rest
                    turn = page.turn
                    done = 0f
                    turns++
                } else if (done >= 1f) spot.from = null // It was not in view while the phone was turned.
                spot.page = page
                spot.rest = rest
            }
        }
    }

    fun seen(name: Any): Shift {
        val part = done
        val spot = spots[name] ?: return Shift.NONE
        val from = spot.from ?: return Shift.NONE
        return if (part >= 1f || spot.page.turn != turn) Shift.NONE else spot.page.shift(spot.rest, between(from, spot.rest, part))
    }

    private companion object { const val SPIN = 650 }
}

/** A gauge that spins level about its middle when the phone is turned. Words that are arranged anew keep their size: [grows] is false. */
@Composable
internal fun Modifier.spinsLevel(name: Any, grows: Boolean = true): Modifier {
    val glass = LocalGlass.current ?: return this
    val turn = phoneTurn()
    return layout { inside, space ->
        val gauge = inside.measure(space)
        layout(gauge.width, gauge.height) {
            coordinates?.let { here ->
                val root = here.findRootCoordinates()
                val middle = root.localPositionOf(here, Offset(gauge.width / 2f, gauge.height / 2f))
                val page = TurnedPage(turn, root.size.width.toFloat(), root.size.height.toFloat())
                glass.put(name, page, page.level(middle.x, middle.y, if (grows) minOf(gauge.width, gauge.height).toFloat() else 0f))
            }
            gauge.placeWithLayer(0, 0) {
                val seen = glass.seen(name)
                translationX = seen.x
                translationY = seen.y
                scaleX = seen.scale
                scaleY = seen.scale
                rotationZ = seen.angle
            }
        }
    }
}

/** Where a dial stands when the phone lies on its side: which one it is from the left, and whether it stands high. */
internal class Lying(val from: Int, val high: Boolean)

/**
 * The three dials stand left, right, left when the phone is upright. The left edge becomes the lower one when its top goes to the left, and the
 * upper one when it goes to the right, and then the first dial is the last from the left.
 */
internal fun lying(which: Int, topRight: Boolean) = Lying(if (topRight) 2 - which else which, (which % 2 == 1) != topRight)
