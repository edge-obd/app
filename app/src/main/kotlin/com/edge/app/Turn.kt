package com.edge.app

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/** For tests and pictures: which way the phone was turned, whatever its screen says. */
internal val LocalTurn = staticCompositionLocalOf<Boolean?> { null }

/**
 * Whether the phone lies on its side with its top to the right. Every gauge stays at its place on the glass when the phone is turned and only
 * turns level, the owner's wish of 2026-12-28, so the page has to know which way it went. From one side straight to the other nothing else
 * tells the app: the page is as wide as before, so Android does not make it anew.
 */
@Composable
internal fun topToTheRight(): Boolean {
    LocalTurn.current?.let { return it }
    val view = LocalView.current
    var turn by remember(view) { mutableIntStateOf(view.display?.rotation ?: Surface.ROTATION_0) }
    DisposableEffect(view) {
        val displays = view.context.getSystemService(DisplayManager::class.java)
        fun look() { turn = view.display?.rotation ?: turn }
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) {}
            override fun onDisplayRemoved(id: Int) {}
            override fun onDisplayChanged(id: Int) = look()
        }
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        look()
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    return turn == Surface.ROTATION_270
}

/** Where a dial stands when the phone lies on its side: which one it is from the left, and whether it stands high. */
internal class Lying(val from: Int, val high: Boolean)

/**
 * The three dials stand left, right, left when the phone is upright. The left edge becomes the lower one when its top goes to the left, and the
 * upper one when it goes to the right, and then the first dial is the last from the left.
 */
internal fun lying(which: Int, topRight: Boolean) = Lying(if (topRight) 2 - which else which, (which % 2 == 1) != topRight)
