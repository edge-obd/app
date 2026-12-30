package com.edge.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.CarProfile
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.demoScene
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.delay

private const val SWIPE_MS = 900L // From one end to the other.

/** Two arrows with a fingertip between them that glides up and down: here a finger brings the next scenario. A tap does it too. */
@Composable
internal fun SwipeSign(narrow: Boolean, go: (Int) -> Unit) {
    val way = remember { mutableFloatStateOf(-.6f) }
    // Not an endless Compose animation: that one keeps the clock of the tests busy for minutes (seen on 2026-12-27).
    val still = LocalInspectionMode.current
    LaunchedEffect(still) {
        while (!still) {
            way.floatValue = -cos(withFrameMillis { it } % (2 * SWIPE_MS) * PI.toFloat() / SWIPE_MS)
            delay(8)
        }
    }
    Canvas(
        Modifier.size(if (narrow) 20.dp else 28.dp, 30.dp).clip(RoundedCornerShape(9.dp)).clickable(role = Role.Button) { go(1) }.semantics { contentDescription = "Swipe up or down for another scenario" },
    ) {
        // Read only while drawing, so that nothing but this small picture is made anew.
        val at = way.floatValue
        val middle = size.width / 2
        fun arrow(up: Boolean) {
            val side = if (up) -1 else 1
            val y = size.height / 2 + side * 12.dp.toPx() + at * 1.dp.toPx()
            val half = 5.dp.toPx()
            // The one it glides to is the darker one.
            val colour = Color.Black.copy(alpha = .62f + .38f * (at * side))
            for (end in listOf(-half, half)) drawLine(colour, Offset(middle + end, y - side * 4.dp.toPx()), Offset(middle, y), 2.5.dp.toPx(), StrokeCap.Round)
        }
        arrow(true)
        arrow(false)
        drawCircle(Color.Black, 3.dp.toPx(), Offset(middle, size.height / 2 + at * 3.dp.toPx()))
    }
}

/** How long the yellow bar says what is simulated, and then that a gauge can be asked. */
private const val SAYS_MS = 5000L
private const val ASKS_MS = 3500L

/** The words of the yellow bar scroll up and make room for the next ones: the owner's wish of 2026-12-29. A new [scene] is said first. */
@Composable
private fun Scrolling(asks: Boolean, scene: String, content: @Composable (Boolean) -> Unit) {
    var second by remember(asks, scene) { mutableStateOf(false) }
    val still = LocalInspectionMode.current
    LaunchedEffect(asks, scene, still) {
        while (asks && !still) {
            delay(if (second) ASKS_MS else SAYS_MS)
            second = !second
        }
    }
    AnimatedContent(
        second, Modifier.clipToBounds(), contentAlignment = Alignment.CenterStart, label = "words",
        transitionSpec = { (slideInVertically(tween(450)) { it } + fadeIn(tween(450)) togetherWith slideOutVertically(tween(450)) { -it } + fadeOut(tween(300))).using(SizeTransform(clip = false)) },
    ) { content(it) }
}

/**
 * The yellow bar of the demo, one thin line upright: the owner's wish of 2026-12-28. [tour] opens the guided tour. With [swipe] it shows that a finger
 * brings another scenario, and with [asks] it says from time to time that a tap on a gauge explains it.
 */
@Composable
internal fun SimulatedBanner(narrow: Boolean, scene: String = "", tour: (() -> Unit)? = null, swipe: ((Int) -> Unit)? = null, asks: Boolean = false) {
    val button: @Composable () -> Unit = {
        if (tour != null) Text(
            if (narrow) "▶ How it\nworks" else "▶ How this works",
            Modifier.clip(RoundedCornerShape(11.dp)).background(Color(0xFF14181C)).clickable(role = Role.Button, onClick = tour).padding(horizontal = if (narrow) 4.dp else 10.dp, vertical = if (narrow) 2.dp else 5.dp),
            color = Ink.watch, fontSize = if (narrow) 10.sp else 12.sp, lineHeight = if (narrow) 12.sp else 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, letterSpacing = 0.sp, maxLines = 2,
        )
    }
    val bar = Modifier.fillMaxWidth().background(Ink.watch)
    if (narrow) Column(bar.padding(vertical = 2.dp), Arrangement.spacedBy(1.dp), Alignment.CenterHorizontally) {
        // Both are as high, or what is below would jump each time.
        var lines by remember(scene) { mutableIntStateOf(2) }
        Scrolling(asks, scene) { second ->
            Text(
                if (second) "Tap a gauge\nto learn\nmore".let { if (lines < 3) "Tap gauge\nto learn" else it } else if (scene.isEmpty()) "Simulated,\nnot your car" else "Simulated:\n$scene", Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                color = Color.Black, fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, letterSpacing = 0.sp, maxLines = 3, onTextLayout = { if (!second) lines = it.lineCount },
            )
        }
        // Beside each other: below them the names of the pages and what to look at need the height.
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { swipe?.let { SwipeSign(true, it) }; button() }
    }
    else Row(bar.padding(horizontal = 8.dp, vertical = 1.dp).heightIn(min = 28.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        // On the left, beside the name of the scenario.
        swipe?.let { SwipeSign(false, it) }
        BoxWithConstraints(Modifier.weight(1f), if (tour == null) Alignment.Center else Alignment.CenterStart) {
            val room = maxWidth
            Scrolling(asks, scene) { second -> Fit(if (second) "Tap any gauge to learn more" else if (scene.isEmpty()) "Simulated, not your car" else "Simulated: ${scene.lowercase()}", room, 14f, Color.Black, FontWeight.Bold) }
        }
        button()
    }
}

/** What the running demo is showing. Empty before it shows anything. */
internal fun sceneOf(live: Runner.Live) = if (!live.demo || live.state.phase != Phase.RECORDING) "" else live.scenario?.name ?: demoScene(live.state.seconds, troubles = true)

/** The part of a stop in which the gauge moves. Then it rests while the words are read. */
private const val MOVES = .62f

/**
 * One gauge after the other, large, each with several slides. It plays by itself and can be stopped, skipped, and moved by hand. After the last one the
 * demo drive goes on. The gauges are the app's own with made-up readings. [from] and [at] are for the pictures of the tests.
 */
@Composable
internal fun TourScreen(car: CarProfile, from: Int = 0, at: Float = 0f, plays: Boolean = true, close: () -> Unit) {
    val own = Guides.of(car)
    // The words are about the three shared dials. A car with others is shown those of the Edge.
    val guide = if (fitsTour(own)) own else Guides.EDGE
    var page by rememberSaveable { mutableIntStateOf(from) }
    val leaf = LEAVES[page]
    val now = leaf.slide
    var time by rememberSaveable { mutableFloatStateOf(at * now.seconds * MOVES) }
    var playing by rememberSaveable { mutableStateOf(plays) }
    val last = page == LEAVES.lastIndex
    fun open(which: Int) { page = which; time = 0f }
    fun next() { if (last) close() else open(page + 1) }

    BackHandler(onBack = close)
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(playing, page) {
        var before = withFrameNanos { it }
        while (playing && time < now.seconds) {
            delay(80) // Often enough for the gauges, which glide between two of these.
            val at1 = withFrameNanos { it }
            time += ((at1 - before) / 1e9f).coerceAtMost(.5f)
            before = at1
        }
        if (playing) { if (last) playing = false else open(page + 1) }
    }
    val part = (time / (now.seconds * MOVES)).coerceIn(0f, 1f)

    val chips: @Composable (Int) -> Unit = { perRow ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.spacedBy(4.dp)) {
            TOUR.withIndex().chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                    for ((i, one) in row) Text(
                        one.name, Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (i == leaf.stop) Color(0xFF2B4B66) else Ink.tile).selectable(i == leaf.stop, role = Role.Tab) { open(LEAVES.indexOfFirst { it.stop == i }) }.padding(vertical = 7.dp),
                        color = if (i == leaf.stop) Color.White else Ink.grey, fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, letterSpacing = 0.sp,
                    )
                }
            }
        }
    }
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.verticalScroll(remember(now) { ScrollState(0) }).padding(horizontal = 16.dp), Arrangement.spacedBy(5.dp)) {
            // Where one is among the slides of this gauge.
            Row(Modifier.semantics { contentDescription = "Slide ${leaf.at + 1} of ${leaf.gauge.slides.size}" }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                for (i in leaf.gauge.slides.indices) Spacer(Modifier.size(if (i == leaf.at) 22.dp else 8.dp, 8.dp).clip(RoundedCornerShape(4.dp)).background(if (i == leaf.at) Ink.cold else Ink.dim.copy(alpha = .5f)))
            }
            Text(now.head, color = Ink.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            Text(now.words, color = Ink.grey, fontSize = 16.sp, lineHeight = 22.sp)
        }
    }
    val controls: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text("Move it\nyourself", color = Ink.dim, fontSize = 11.sp, lineHeight = 13.sp)
            Slider(
                part, { playing = false; time = it * now.seconds * MOVES }, Modifier.weight(1f).height(36.dp).semantics { contentDescription = "Move the gauge yourself" },
                colors = SliderDefaults.colors(thumbColor = Color(0xFFE3EAF0), activeTrackColor = Ink.cold, inactiveTrackColor = Color(0xFF2A3138)),
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.SpaceBetween) {
            Quiet("Back", enabled = page > 0) { open(page - 1) }
            Quiet(if (playing) "Pause" else "Play") {
                if (!playing && time >= now.seconds) time = 0f // Once more.
                playing = !playing
            }
            Quiet(if (last) "Done" else "Next", Ink.good) { next() }
        }
    }
    // A finger to the left brings the next slide too.
    Column(Modifier.fillMaxSize().background(Ink.back).slides(Orientation.Horizontal) { way -> if (way > 0 && !last) open(page + 1) else if (way < 0 && page > 0) open(page - 1) }) {
        Row(Modifier.fillMaxWidth().background(Ink.watch).padding(start = 12.dp, end = 6.dp, top = 3.dp, bottom = 3.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text("Simulated, not your car", color = Color.Black, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
            Text("Close", Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF14181C)).clickable(role = Role.Button, onClick = close).padding(horizontal = 14.dp, vertical = 6.dp), color = Ink.watch, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
                TourStage(leaf, part, guide, Modifier.weight(.9f).fillMaxHeight().padding(vertical = 6.dp))
                Column(Modifier.weight(1f).fillMaxHeight().padding(top = 6.dp), Arrangement.spacedBy(8.dp)) { chips(8); words(Modifier.weight(1f).fillMaxWidth()); Column { controls() } }
            } else Column(Modifier.fillMaxSize().padding(top = 6.dp), Arrangement.spacedBy(6.dp)) {
                chips(4)
                // The same room at every stop, so that the gauge does not jump with the length of the words.
                TourStage(leaf, part, guide, Modifier.weight(1.45f).fillMaxWidth())
                words(Modifier.weight(1f).fillMaxWidth())
                Column { controls() }
            }
        }
    }
}

/** The gauge of a stop, as large as there is room. */
@Composable
private fun TourStage(leaf: Leaf, part: Float, guide: CarGuide, modifier: Modifier) = BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val drive = leaf.slide.view(part)
    when (val sight = leaf.sight) {
        // The pointer on the rim reaches out of it, also at the top.
        is Sight.Dial -> (maxHeight - 10.dp).let { high -> Dials(drive, guide, listOf(sight.what), 1, 0.dp, Modifier.padding(horizontal = 14.dp, vertical = 5.dp).size(minOf(maxWidth, high), high), 0.dp) }
        is Sight.Small -> {
            val live = Runner.Live(running = true, demo = true, state = LiveState(phase = Phase.RECORDING, seconds = 754.0 + part * 20), drive = drive, car = guide.car)
            val radius = minOf(maxHeight / 2, maxWidth * .62f)
            // Everything in it larger, words and lines too.
            val usual = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(usual.density * LARGER, usual.fontScale)) {
                EdgeDial(extras(live)[sight.which], if (sight.right) Edge.RIGHT else Edge.LEFT, Modifier.align(if (sight.right) Alignment.CenterEnd else Alignment.CenterStart).size(radius / LARGER, radius * 2 / LARGER))
            }
        }
    }
}

/** How much larger a small dial is drawn there. */
internal const val LARGER = 1.7f
