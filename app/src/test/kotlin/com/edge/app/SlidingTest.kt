package com.edge.app

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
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

/** A finger on the real pages. All values are SIMULATED. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SlidingTest {
    private val pager = PagerState { Screen.entries.size }
    private val live = mutableStateOf(Runner.Live())
    private val moving = mutableStateOf(false)
    private var asked = 0 // How often the codes were asked for.
    private lateinit var screen: ActivityController<MainActivity>
    private val view: View get() = screen.get().window.decorView
    private val page get() = Screen.entries[pager.settledPage]

    private fun open(size: String = UPRIGHT) {
        RuntimeEnvironment.setQualifiers(size)
        screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val actions = object : Actions by screen.get() { override fun readCodes() { asked++ } }
        screen.get().setContent {
            EdgeTheme { Surface(color = Ink.back, contentColor = Ink.text) { Pages(live.value, live.value, false, moving.value, AdapterStatus.NONE, actions, pager) } }
        }
        rest()
    }

    /** Compose's dispatcher outlives a test. Work left in it here would keep the next test from ever moving, so it is let run out.
     *  Other threads hand it work in real time, so it also waits a moment: on 2026-12-26 five tests in a row stood still on the build machine. */
    @After fun close() { screen.pause().stop().destroy(); repeat(5) { Thread.sleep(20); rest(100) } }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun rest(ms: Long = 1500) {
        for (i in 0 until ms / 16) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots(view).forEach { it.measureAndLayoutForTest() } // A phone does this with every picture it shows.
    }

    private fun roots(v: View): List<RootForTest> = listOfNotNull(v as? RootForTest) + if (v is ViewGroup) (0 until v.childCount).flatMap { roots(v.getChildAt(it)) } else emptyList()

    private var down = 0L
    private fun touch(what: Int, x: Float, y: Float) {
        if (what == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), what, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle() }
        rest(16)
    }

    /** Down, along in small steps, and up unless [stay]. [hold] is how long the finger rests before it moves. */
    private fun stroke(from: Offset, to: Offset, hold: Long = 0, stay: Boolean = false) {
        touch(MotionEvent.ACTION_DOWN, from.x, from.y)
        for (i in 0 until hold / 16) { Thread.sleep(16); rest(16) } // Compose measures the holding in real time.
        for (i in 1..10) (from + (to - from) * (i / 10f)).let { touch(MotionEvent.ACTION_MOVE, it.x, it.y) }
        if (!stay) { touch(MotionEvent.ACTION_UP, to.x, to.y); rest() }
    }

    private fun slide(forward: Boolean, y: Float = view.height * .4f, stay: Boolean = false) {
        val (right, left) = Offset(view.width * .75f, y) to Offset(view.width * .15f, y)
        if (forward) stroke(right, left, stay = stay) else stroke(left, right, stay = stay)
    }

    private fun tap(at: Offset) { touch(MotionEvent.ACTION_DOWN, at.x, at.y); touch(MotionEvent.ACTION_UP, at.x, at.y); rest() }

    private fun nodes(): List<SemanticsNode> = roots(view).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }

    /** The middle of what carries these words, inside the window. */
    private fun find(words: String): Offset? = nodes().firstOrNull { node ->
        val said = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val spot = node.boundsInWindow
        said.any { it.startsWith(words) } && spot.width > 0 && spot.left >= 0 && spot.right <= view.width
    }?.boundsInWindow?.center

    private fun back() { screen.get().onBackPressedDispatcher.onBackPressed(); rest() }

    private fun throughAll() {
        slide(false)
        assertEquals("nothing before the first", Screen.DRIVE, page)
        for (next in Screen.entries.drop(1)) { slide(true); assertEquals(next, page) }
        slide(true)
        assertEquals("nothing after the last", Screen.SETTINGS, page)
        for (next in Screen.entries.dropLast(1).reversed()) { slide(false); assertEquals(next, page) }
    }

    /** The bar of a trip lies on a page that itself follows a finger to the side. */
    @Test fun `the window of a trip moves and the page stays`() {
        open()
        val end = 480.0
        val samples = (0..480).map { History.Sample(it.toDouble(), listOf(it % 60.0)) }
        val window = mutableStateOf(Stretch(0.0, end))
        var tapped = -1.0
        val outer = PagerState { 3 }
        screen.get().setContent {
            EdgeTheme { androidx.compose.foundation.pager.HorizontalPager(outer) { Page { if (it == 0) TripWindow(window.value, end, samples, 0, emptyList(), emptyList(), null, { window.value = it }, { tapped = it }) } } }
        }
        rest()
        val bar = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { said -> said.startsWith("Part of the trip") } }.boundsInWindow
        fun x(share: Float) = Offset(bar.left + bar.width * share, bar.center.y)
        stroke(x(.985f), x(.5f)) // Pulls the right end to the middle.
        assertEquals(240.0, window.value.length, 25.0)
        assertEquals(0.0, window.value.start, 0.0)
        val length = window.value.length
        stroke(x(.25f), x(.55f)) // Moves it on.
        assertEquals(length, window.value.length, .001)
        assertEquals(150.0, window.value.start, 25.0)
        stroke(x(.9f), x(.7f)) // Beside it: it comes to the finger, then back with it.
        assertEquals(length, window.value.length, .001)
        assertEquals("from around the finger, and not from where it was", 150.0, window.value.start, 25.0)
        tap(x(.5f))
        assertEquals(240.0, tapped, 10.0)
        window.value = Stretch(235.0, 10.0)
        rest()
        stroke(x(.5f), x(.6f)) // Held in its middle, a narrow one moves too, and is not pulled longer.
        assertEquals(10.0, window.value.length, .001)
        assertEquals(265.0, window.value.start, 15.0)
        assertEquals("the page stayed", 0 to 0f, outer.currentPage to outer.currentPageOffsetFraction)
    }

    @Test fun `a finger goes through every page and back`() { open(); throughAll() }

    @Test fun `also when the phone lies on its side`() { open(SIDEWAYS); throughAll() }

    @Test fun `the buttons and Back still work`() {
        for (size in listOf(UPRIGHT, SIDEWAYS)) {
            open(size)
            for (goal in listOf(Screen.SETTINGS, Screen.READINGS, Screen.CODES, Screen.DRIVE, Screen.HEALTH)) {
                // The last one with this word is the button: a page may use the same word above it.
                val button = nodes().last { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == goal.label } }
                tap(button.boundsInWindow.center)
                assertEquals(size, goal, page)
            }
            back()
            assertEquals(Screen.DRIVE, page)
            if (size == UPRIGHT) close()
        }
    }

    @Test fun `while the car moves only the dials are there`() {
        open()
        slide(true); slide(true)
        assertEquals(Screen.TRIPS, page)
        // Even with a finger in the middle of a slide.
        slide(true, stay = true)
        moving.value = true
        wait { page == Screen.DRIVE && pager.currentPageOffsetFraction == 0f }
        touch(MotionEvent.ACTION_UP, view.width * .15f, view.height * .4f)
        rest()
        assertEquals(Screen.DRIVE, page)
        assertEquals(0f, pager.currentPageOffsetFraction, 0f)
        slide(true)
        assertEquals("no sliding on the road", Screen.DRIVE, page)
        assertNull("no buttons on the road", find("Settings"))
        moving.value = false
        rest()
        assertNotNull(find("Settings"))
        slide(true)
        assertEquals(Screen.READINGS, page)
    }

    @Test fun `sideways every scenario of the demo is told in full`() {
        val all = com.edge.core.Scenario.of(com.edge.core.Cars.EDGE)
        live.value = Runner.Live(running = true, demo = true, state = LiveState(Phase.RECORDING), scenario = all[0], scene = 1, scenes = all.size + 1)
        open("w800dp-h360dp-land-xhdpi")
        for ((i, one) in all.withIndex()) {
            live.value = live.value.copy(scenario = one, scene = i + 1)
            rest(200)
            for (words in listOf("Simulated:", one.look, "▶ How", "Drive")) {
                val node = nodes().first { n -> n.boundsInWindow.left > view.width / 2 && n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.startsWith(words) } }
                assertEquals("${one.name}: $words is cut off", node.size.height.toFloat(), node.boundsInWindow.height, 1f)
                val laid = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
                assertTrue("${one.name}: $words ends in dots", laid.none { l -> l.multiParagraph.didExceedMaxLines || (0 until l.lineCount).any { l.isLineEllipsized(it) } })
            }
        }
    }

    @Test fun `the dials stand still when the names of the pages come and go`() {
        live.value = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING))
        open("w360dp-h800dp-port-mdpi") // The owner's phone.
        val parked = listOf("Load", "Misfires", "Battery").map { find(it)!! }
        moving.value = true
        rest()
        assertNull(find("Settings"))
        assertEquals(parked, listOf("Load", "Misfires", "Battery").map { find(it)!! })
        moving.value = false
        rest()
        assertEquals(parked, listOf("Load", "Misfires", "Battery").map { find(it)!! })
        // A short phone needs the room of the names for its dials.
        val room = { high: Int -> roomForTabs(Guides.EDGE, 360.dp, high.dp, 48.dp) }
        assertEquals(listOf(false, true), listOf(room(600), room(800)))
    }

    @Test fun `on a graph a quick stroke slides and a held finger looks back`() {
        val history = History(Guides.EDGE.graphs)
        for (i in 0 until 600) history.add(LiveState(Phase.RECORDING), DriveView(boost = i % 90.0, boostTarget = 80.0, coolant = Reading(80.0), trans = Reading(70.0), rpm = 1500.0, load = 30.0), i / 2.0)
        live.value = Runner.Live(running = true, history = history)
        open()
        slide(true)
        val graph = find("Graph of")!!
        stroke(Offset(view.width * .8f, graph.y), Offset(view.width * .3f, graph.y), hold = 700)
        assertEquals("the page stays", Screen.READINGS, page)
        assertNull(find("Tap to look back"))
        // Where the finger was lifted: about two thirds of the window ago.
        assertTrue(nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text.matches(Regex("\\d[\\d.]* min ago  ✕")) } })
        slide(true, graph.y)
        assertEquals(Screen.TRIPS, page)
    }

    @Test fun `an opened trip is still open after sliding away and back`() {
        val folder = TripStore.realFolder(RuntimeEnvironment.getApplication()).apply { mkdirs() }
        val csv = TripReportTest.madeUp(File(folder, "Edge_USB_20270115T080000Z_0123abcd.csv"))
        try {
            open()
            slide(true); slide(true)
            wait { find("Open") != null }
            tap(find("Open")!!)
            wait { find("Back") != null && find("Reading the trip") == null } // Reading left over would hold up the next test.
            slide(false, find("Back")!!.y) // Further down is the window of the graphs, which keeps the finger to itself.
            assertEquals(Screen.READINGS, page)
            back()
            assertEquals("Back belongs to the page in view", Screen.DRIVE, page)
            slide(true); slide(true)
            wait { find("Back") != null && find("Reading the trip") == null } // Reading left over would hold up the next test.
            back()
            assertEquals("and here to the report", Screen.TRIPS, page)
            wait { find("Open") != null }
        } finally {
            csv.delete()
        }
    }

    /** For what takes real time: reading files, and pauses in the app. */
    private fun wait(seconds: Int = 0, done: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        var round = 0
        while (round++ < 100 || System.nanoTime() < end) { rest(48); if (done()) return; Thread.sleep(20) }
        throw AssertionError("did not come. On the page: " + nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString(" | "))
    }

    @Test fun `the page next door does not ask for codes`() {
        live.value = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING))
        open()
        repeat(3) { slide(true) }
        assertEquals(Screen.HEALTH, page)
        slide(true, stay = true) // Half way, with the codes already to be seen.
        assertEquals(0, asked)
        touch(MotionEvent.ACTION_UP, view.width * .15f, view.height * .4f)
        rest()
        assertEquals(Screen.CODES, page)
        assertEquals(1, asked)
    }

    @Test fun `the sign for swiping stands on the Drive page of the demo only`() {
        for (size in listOf(UPRIGHT, SIDEWAYS)) {
            live.value = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING), scenes = 12)
            open(size)
            assertTrue(size, find("Swipe up or down for another") != null)
            assertTrue("$size: the bar still opens the tour", find("▶") != null)
            slide(true)
            assertEquals(size, Screen.READINGS, page)
            assertTrue("$size: not beside the graphs", find("Swipe up or down for another") == null)
            slide(false)
            live.value = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING))
            rest()
            assertTrue("$size: not on a real drive", find("Swipe up or down for another") == null)
            if (size == UPRIGHT) close()
        }
    }

    @Test fun `in the demo a tap on a gauge explains it, and a stroke still changes the page`() {
        for (size in listOf(UPRIGHT, SIDEWAYS)) {
            live.value = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING), scenes = 12)
            open(size)
            for ((words, title) in listOf("Fuel Trim" to "Fuel", "Coolant" to "Temperatures", "Misfires" to "Misfires", "Load" to "Load", "Battery" to "Battery")) {
                tap(find(words)!!)
                wait(10) { find("What you see") != null } // First the gauge lights up, for a moment of real time.
                rest(500)
                assertTrue("$size: $title", nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == title } })
                if (words == "Load") back() else tap(find("Close")!!)
                wait(10) { find("What you see") == null }
                assertEquals(Screen.DRIVE, page)
            }
            slide(true)
            assertEquals(size, Screen.READINGS, page)
            slide(false)
            // On a real drive a tap does nothing.
            live.value = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING))
            rest()
            tap(find("Load")!!)
            Thread.sleep(800)
            rest()
            assertNull(size, find("What you see"))
            if (size == UPRIGHT) close()
        }
    }

    @Test fun `the yellow bar says by turns what is simulated and that a gauge can be tapped`() {
        live.value = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING), scenes = 12)
        open()
        assertNotNull(find("Simulated"))
        wait(20) { find("Tap any gauge") != null && find("Simulated") == null }
        wait(20) { find("Simulated") != null && find("Tap any gauge") == null }
        slide(true)
        Thread.sleep(5500) // The pauses of the app take real time.
        rest()
        assertNotNull("not on the other pages", find("Simulated"))
        assertNull(find("Tap any gauge"))
    }

    @Test fun `the yellow bar opens the tour and it goes through every gauge`() {
        for (size in listOf(UPRIGHT, SIDEWAYS)) {
            live.value = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING))
            open(size)
            tap(find("▶")!!)
            tap(find("Pause")!!)
            for ((i, leaf) in LEAVES.withIndex()) {
                assertTrue("$size: ${leaf.gauge.name}, ${leaf.slide.head}", find(leaf.slide.head) != null)
                tap(find(if (i < LEAVES.lastIndex) "Next" else "Done")!!)
            }
            assertTrue("back to the demo", find("▶") != null)
            tap(find("▶")!!)
            tap(find("Battery")!!)
            assertTrue("a gauge can be tapped", find("Is it charging?") != null)
            back()
            assertTrue(find("▶") != null)
            tap(find("▶")!!)
            // The tour rests by the real clock and counts by that of the pictures, so both have to go on here.
            for (i in 0 until 160) { if (find(LEAVES[1].slide.head) != null) break; Thread.sleep(90); rest(480) }
            assertTrue("it goes on by itself", find(LEAVES[1].slide.head) != null)
            live.value = Runner.Live(running = true, state = LiveState(phase = Phase.RECORDING))
            rest()
            assertTrue("a real recording has no tour and no yellow bar", find("Close") == null && find("▶") == null)
            if (size == UPRIGHT) close()
        }
    }

    private companion object {
        const val UPRIGHT = "w411dp-h891dp-port-mdpi"
        const val SIDEWAYS = "w891dp-h411dp-land-mdpi"
    }
}
