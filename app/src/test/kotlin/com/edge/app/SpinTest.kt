package com.edge.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Looper
import android.widget.FrameLayout
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.ComposeView
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.File
import java.time.Duration
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** The phone is turned while the Drive page is open: the owner's wish of 2026-12-29. All values are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpinTest {
    private val looper = shadowOf(Looper.getMainLooper())

    private fun shot(view: ComposeView) = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }

    /** What the owner sees on the glass, whichever way the phone is held: the page turned back by its [turn]. */
    private fun onGlass(page: Bitmap, turn: Int) = Bitmap.createBitmap(page, 0, 0, page.width, page.height, Matrix().apply { postRotate(90f * turn) }, true)

    /** How far two pictures of the glass are apart in the middle of the dial at [x], [y], 0 to 255. */
    private fun apart(a: Bitmap, b: Bitmap, x: Int, y: Int, reach: Int): Double {
        var sum = 0L; var count = 0
        for (i in x - reach..x + reach step 3) for (j in y - reach..y + reach step 3) if ((i - x) * (i - x) + (j - y) * (j - y) < reach * reach) {
            val (p, q) = a.getPixel(i, j) to b.getPixel(i, j)
            for (shift in listOf(0, 8, 16)) sum += abs((p shr shift and 255) - (q shr shift and 255))
            count += 3
        }
        return sum.toDouble() / count
    }

    @Test fun everyGaugeSpinsLevelInAllFourWaysToHoldThePhone() {
        val drive = DriveView(
            coolant = Reading(92.0), trans = Reading(84.0), oil = Reading(95.0), intake = 24.0, warmth = 1.0, engineRunning = true, boostAtTurbo = true, boost = 62.0, boostTarget = 78.0, boostMost = 96.0,
            slip = Reading(14.0), rail = Reading(11000.0), railTarget = Reading(12400.0), trimShort = -1.6, trimLong = -1.5, volts = 14.2, charge = 62, load = 42.0, misfires = Reading(3.0), misfiresBy = listOf(1, 0, 0, 2), misfireLevels = List(4) { Level.NONE },
        )
        val live = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING, seconds = 754.0), drive = drive, receivedAt = android.os.SystemClock.elapsedRealtime())
        RuntimeEnvironment.setQualifiers("w800dp-h800dp-xhdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val turn = mutableIntStateOf(0)
        val (wide, high) = 720 to 1504
        val page = ComposeView(screen.get())
        page.setContent { EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { CompositionLocalProvider(LocalTurn provides turn.intValue) { Pages(live, live, false, false, AdapterStatus.READY, screen.get()) } } } }
        fun hold(way: Int) {
            turn.intValue = way
            page.layoutParams = FrameLayout.LayoutParams(if (way % 2 == 0) wide else high, if (way % 2 == 0) high else wide)
        }
        hold(0)
        screen.get().setContentView(FrameLayout(screen.get()).apply { addView(page, page.layoutParams) })
        fun pass(ms: Long) = repeat((ms / 16).toInt()) { looper.idleFor(Duration.ofMillis(16)); shot(page) }
        pass(1500)
        // Otherwise each picture asked for moves the clock on by itself, and the whole turn is over before the first one.
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        ShadowChoreographer.setPaused(true)
        val folder = File(System.getProperty("edge.screens")!!, "spin").apply { deleteRecursively(); mkdirs() }
        // Roughly the middle of the first dial on the glass, and of the third: the upper and the lower one on the left.
        val spots = listOf(240 to 240, 240 to 1160)
        for ((from, to) in listOf(0 to 1, 1 to 3, 3 to 2, 2 to 0, 0 to 3, 3 to 0, 0 to 2, 2 to 1, 1 to 0)) {
            assertEquals(from, turn.intValue)
            val before = onGlass(shot(page), from)
            hold(to)
            val seen = ArrayList<Bitmap>()
            repeat(60) {
                looper.idleFor(Duration.ofMillis(16))
                val now = shot(page)
                if (now.width == if (to % 2 == 0) wide else high) seen += onGlass(now, to)
            }
            for ((i, one) in seen.withIndex()) if (from == 0 && i % 6 == 0) File(folder, "$from-$to-%02d.png".format(i)).outputStream().use { one.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val last = seen.last()
            for ((x, y) in spots) {
                val way = seen.map { apart(before, it, x, y, 130) }
                println("$from to $to at $x, $y: " + way.filterIndexed { i, _ -> i % 5 == 0 }.joinToString(" ") { "%.1f".format(it) })
                assertTrue("$from to $to begins as it stood: ${way.take(4)}", way[0] < way.max() * .45)
                assertTrue("$from to $to ends elsewhere: ${way.last()}", way.last() > way[0] * 2)
                assertEquals("$from to $to comes to rest", 0.0, apart(seen[seen.size - 8], last, x, y, 130), .3)
            }
        }
        ShadowChoreographer.reset()
        screen.pause().stop().destroy()
    }
}
