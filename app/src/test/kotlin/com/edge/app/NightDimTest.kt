package com.edge.app

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import com.edge.core.Cars
import com.edge.core.DimChoice
import com.edge.core.LiveState
import com.edge.core.NightLight
import com.edge.core.Phase
import java.time.Duration
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The brightness of the window on the real pages. All values are SIMULATED. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NightDimTest {
    private val pager = PagerState { Screen.entries.size }
    private val live = mutableStateOf(Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING)))
    private val moving = mutableStateOf(false)
    private var screen: ActivityController<MainActivity>? = null
    private val app get() = RuntimeEnvironment.getApplication()
    private val settings by lazy { AppSettings(app) }
    private val view: View get() = screen!!.get().window.decorView
    private val light get() = screen!!.get().window.attributes.screenBrightness

    private fun open(choice: DimChoice) {
        RuntimeEnvironment.setQualifiers("w411dp-h891dp-port-mdpi")
        Settings.System.putInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 204)
        settings.dimChoice = choice
        val opened = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        screen = opened
        opened.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { Pages(live.value, live.value, false, moving.value, AdapterStatus.NONE, opened.get(), pager) } }
        }
        rest(1500)
    }

    @After fun close() { screen?.pause()?.stop()?.destroy(); repeat(5) { Thread.sleep(20); rest(100) } }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun rest(ms: Long) {
        for (i in 0 until ms / 16) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        if (screen != null) roots(view).forEach { it.measureAndLayoutForTest() }
    }

    private fun roots(v: View): List<RootForTest> = listOfNotNull(v as? RootForTest) + if (v is ViewGroup) (0 until v.childCount).flatMap { roots(v.getChildAt(it)) } else emptyList()

    private fun find(words: String): Offset? = roots(view).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.lastOrNull { node ->
        node.boundsInWindow.width > 0 && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(words) }
    }?.boundsInWindow?.center

    /** The fade takes real time. */
    private fun waitFor(what: String, wanted: Float) {
        val end = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < end) { rest(48); if (abs(light - wanted) < .002f) return; Thread.sleep(20) }
        throw AssertionError("$what: $light instead of $wanted")
    }

    private var down = 0L

    /** The fingers at [at], of which the last one goes down or up. */
    private fun touch(up: Boolean, at: List<Offset>) {
        if (!up && at.size == 1) down = SystemClock.uptimeMillis()
        val what = if (at.size == 1) (if (up) MotionEvent.ACTION_UP else MotionEvent.ACTION_DOWN)
        else (if (up) MotionEvent.ACTION_POINTER_UP else MotionEvent.ACTION_POINTER_DOWN) or (at.lastIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val names = Array(at.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val spots = Array(at.size) { i -> MotionEvent.PointerCoords().apply { x = at[i].x; y = at[i].y; pressure = 1f; size = 1f } }
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), what, at.size, names, spots, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0).let { view.dispatchTouchEvent(it); it.recycle() }
        rest(16)
    }

    private fun tap(at: Offset) { touch(false, listOf(at)); touch(true, listOf(at)); rest(1500) }

    private fun twoFingers(at: Offset, hold: Long = 0) {
        val other = at + Offset(0f, 90f)
        touch(false, listOf(at)); touch(false, listOf(at, other))
        rest(hold)
        touch(true, listOf(at, other)); touch(true, listOf(at))
        rest(200)
    }

    @Test fun `dimmed at night and given back when leaving Drive`() {
        open(DimChoice.NIGHT)
        waitFor("night", .25f)
        settings.nightPercent = 40
        waitFor("brighter by the owner", .4f)
        tap(find("Trips")!!)
        assertEquals(Screen.TRIPS.ordinal, pager.settledPage)
        waitFor("on another page", NONE)
        tap(find("Drive")!!)
        waitFor("back on Drive", .4f)
        settings.dimChoice = DimChoice.DAY
        waitFor("by day", NONE)
        assertEquals("the phone's own setting", 204, Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS))
    }

    @Test fun `a warning lifts it, for as long as it shows`() {
        settings.nightPercent = 5
        open(DimChoice.NIGHT)
        waitFor("night", .05f)
        for (level in listOf(Level.WATCH, Level.OVER)) {
            live.value = live.value.copy(drive = DriveView(coolantLevel = level))
            waitFor("$level", NightLight.WARNING)
            live.value = live.value.copy(drive = DriveView())
            waitFor("all is well", .05f)
        }
    }

    @Test fun `every warning of the car counts, and none that it cannot show`() {
        val edge = Guides.of(Cars.EDGE)
        assertFalse(warns(DriveView(), edge))
        for (one in listOf(
            DriveView(coolantLevel = Level.WATCH), DriveView(transLevel = Level.OVER), DriveView(trimLevel = Level.WATCH), DriveView(voltsLevel = Level.WATCH),
            DriveView(slipLevel = Level.OVER), DriveView(misfireLevels = listOf(Level.NONE, Level.NONE, Level.WATCH, Level.NONE)),
        )) assertTrue("$one", warns(one, edge))
        assertFalse("the Edge has no dial for the gear", warns(DriveView(gearLevel = Level.WATCH), edge))
    }

    @Test fun `two fingers switch by hand while driving, and one finger does not`() {
        open(DimChoice.DAY)
        moving.value = true
        rest(500)
        val middle = Offset(view.width / 2f, view.height * .4f)
        tap(middle); tap(middle)
        touch(false, listOf(middle)); rest(1000); touch(true, listOf(middle))
        twoFingers(middle, hold = 800) // A hand that takes the phone.
        assertNull(settings.dimFlip)
        assertEquals(NONE, light, 0f)
        twoFingers(middle)
        assertEquals(true, settings.dimFlip?.night)
        waitFor("dimmed by hand", .25f)
        twoFingers(middle)
        assertEquals(false, settings.dimFlip?.night)
        waitFor("and back", NONE)
        settings.dimChoice = DimChoice.NIGHT
        assertNull("a choice in Settings ends it", settings.dimFlip)
    }

    @Test fun `in the demo two fingers open no gauge`() {
        live.value = live.value.copy(demo = true, scenes = 12)
        open(DimChoice.DAY)
        assertNotNull(find("Load"))
        twoFingers(find("Load")!!)
        Thread.sleep(800) // A chosen gauge first lights up, for a moment of real time.
        rest(500)
        assertNull(find("What you see"))
        assertEquals(true, settings.dimFlip?.night)
    }

    private fun dash(level: Int?) { live.value = live.value.copy(state = live.value.state.copy(dash = level)) }

    @Test fun `it follows the dimmer of the car, and says when it wants to know`() {
        open(DimChoice.AUTO)
        rest(200)
        assertTrue(Runner.dashWanted)
        dash(12)
        waitFor("the wheel all the way up", .25f)
        dash(1)
        waitFor("all the way down", NightLight.LEAST)
        dash(17)
        waitFor("lamps off", NONE)
        dash(12)
        waitFor("lamps on again", .25f)
        twoFingers(Offset(view.width / 2f, view.height * .4f))
        assertEquals("the other way round from how it was", false, settings.dimFlip?.night)
        waitFor("by hand comes first", NONE)
        settings.dimChoice = DimChoice.DAY
        rest(200)
        assertFalse("a choice in Settings needs no word of the car", Runner.dashWanted)
        settings.dimChoice = DimChoice.AUTO
        waitFor("followed again", .25f)
        tap(find("Trips")!!)
        assertFalse("not in view", Runner.dashWanted)
        tap(find("Drive")!!)
        assertTrue(Runner.dashWanted)
        screen!!.pause().stop()
        assertFalse("another app, or the screen is off", Runner.dashWanted)
        screen!!.start().resume()
        rest(200)
        assertTrue(Runner.dashWanted)
    }

    @Test fun `the demo does not take the word of a car`() {
        live.value = live.value.copy(demo = true)
        open(DimChoice.NIGHT)
        waitFor("night", .25f)
        dash(17)
        rest(1500)
        assertEquals(.25f, light, .002f)
    }

    private companion object { const val NONE = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
}
