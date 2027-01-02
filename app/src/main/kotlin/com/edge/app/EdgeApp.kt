package com.edge.app

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edge.core.Phase
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch

object Ink {
    val back = Color(0xFF0E1114)
    val tile = Color(0xFF191E23)
    val text = Color(0xFFE8EDF2)
    val dim = Color(0xFF9AA5AF)
    val grey = Color(0xFFC3CBD2)
    val watch = Color(0xFFFFB300)
    val over = Color(0xFFFF5449)
    val good = Color(0xFF3DDC84)
    val cold = Color(0xFF4FA8FF)
}

/** The pages, in the order they lie beside each other. */
internal enum class Screen(val label: String) {
    DRIVE("Drive"), READINGS("Readings"), TRIPS("Trips"), HEALTH("Health"), CODES("Codes"), SETTINGS("Settings")
}

/** No news from the engine for this long while recording: every value turns into a dash. An adapter that has to be set up again takes some seconds. */
private const val STALE_MS = 8000L

/** The latest at most four times a second. More could not be read, and the needles need the time between to move without a hitch. */
internal fun <T> calm(news: Flow<T>): Flow<T> = news.conflate().transform { emit(it); delay(250) }

@Composable
fun EdgeApp(adapterStatus: StateFlow<AdapterStatus>, actions: Actions, ready: Boolean = true) {
    val context = LocalContext.current
    val calm = remember { Runner.live.value to calm(Runner.live) }
    val newest by calm.second.collectAsStateWithLifecycle(calm.first)
    // Nothing is running: show the dials of the car that is chosen.
    val chosen = AppSettings(context).car
    val live = if (newest.running || newest.car === chosen) newest else Runner.Live(car = chosen, resting = newest.resting)
    val adapter by adapterStatus.collectAsStateWithLifecycle()
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(500)
            value = SystemClock.elapsedRealtime()
        }
    }
    val age = now - live.receivedAt
    val stale = live.state.phase == Phase.RECORDING && age > STALE_MS
    val shown = if (stale) live.copy(state = live.state.copy(latest = emptyMap()), drive = if (age < Holding.STAYS_S * 1000) live.drive.aged() else DriveView(past = live.drive.past)) else live
    // Nothing to tap while moving. If the engine goes silent for long, give the buttons back.
    val moving = live.drive.moving && !live.demo && age < 15_000
    EdgeTheme {
        Surface(Modifier.fillMaxSize(), color = Ink.back, contentColor = Ink.text) { Pages(live, shown, stale, moving, adapter, actions) }
        val settings = remember { AppSettings(context) }
        var asking by remember { mutableStateOf(settings.useTerms != USE_TERMS || settings.cloudAsked != CLOUD_TERMS) }
        var thanks by remember { mutableStateOf(false) }
        // Whoever sends to a place of their own already keeps that.
        val offer = remember { !settings.uploadOn || settings.sendTo == SendTo.CLOUD }
        if (ready && asking && !moving) UseQuestion(offer, first = settings.cloudAsked.isEmpty() || settings.uploadOn) { share ->
            settings.useTerms = USE_TERMS
            settings.cloudAsked = CLOUD_TERMS
            asking = false
            if (share) thanks = agreeToCloud(context) else if (offer) settings.uploadOn = false
        }
        if (ready && !asking) UpdateWatch(free = !thanks && quietNow(live, moving))
        if (thanks && !moving) DataDialog(ask = false) { yes ->
            thanks = false
            if (!yes) {
                settings.uploadOn = false
                settings.lastUpload = "Sharing is off."
                UploadJob.cancel(context)
            }
        }
    }
}

/** A finger that goes up or to the left asks for the next one, 1, and the other way for the one before, -1. */
@Composable
internal fun Modifier.slides(along: Orientation, go: (Int) -> Unit): Modifier {
    var way by remember { mutableFloatStateOf(0f) }
    val enough = with(LocalDensity.current) { 48.dp.toPx() }
    return draggable(
        rememberDraggableState { way += it }, along, onDragStarted = { way = 0f },
        onDragStopped = { if (way < -enough) go(1) else if (way > enough) go(-1) },
    )
}

/** The six pages beside each other, to be slid with a finger or chosen on a button. While the car moves only the dials are there. */
@Composable
internal fun Pages(
    live: Runner.Live, shown: Runner.Live, stale: Boolean, moving: Boolean, adapter: AdapterStatus, actions: Actions,
    pager: PagerState = rememberPagerState { Screen.entries.size },
) {
    val scope = rememberCoroutineScope()
    val go: (Screen) -> Unit = { scope.launch { pager.animateScrollToPage(it.ordinal) } }
    LaunchedEffect(moving) {
        // A finger on the screen can stop the way back, so this asks again until the dials are there.
        while (moving && (pager.currentPage != 0 || pager.currentPageOffsetFraction != 0f)) {
            try {
                pager.scrollToPage(0)
            } catch (e: CancellationException) {
                ensureActive()
            }
            delay(50)
        }
    }
    BackHandler(enabled = pager.targetPage != 0) { go(Screen.DRIVE) }
    var touring by rememberSaveable { mutableStateOf(false) }
    // A real recording took the demo's place, or it was stopped.
    LaunchedEffect(live.demo) { if (!live.demo) touring = false }
    if (touring && live.demo) {
        Box(Modifier.fillMaxSize().safeDrawingPadding()) { TourScreen(live.car) { touring = false } }
        return
    }
    val drive = pager.settledPage == Screen.DRIVE.ordinal
    // While all about a gauge lies over the page too: that is still the Drive page.
    val dash = live.state.dash.takeIf { !live.demo }
    NightDim(drive, warns(shown.drive, Guides.of(shown.car)), dash)
    val byHand = dimsByHand(dash)
    val tour = { touring = true }
    // Only where a finger does it: on the Drive page.
    val swipe: ((Int) -> Unit)? = if (live.scenes > 1 && pager.targetPage == 0) Runner::slide else null
    // In the demo a tap on a gauge lights it up and then opens all about it.
    var askedFor by rememberSaveable(live.car) { mutableIntStateOf(-1) }
    var telling by remember { mutableStateOf(askedFor >= 0) }
    val asking = remember(live.car) { Asking { askedFor = it.code } }.takeIf { live.demo && pager.settledPage == 0 }
    LaunchedEffect(live.demo) { if (!live.demo) askedFor = -1 }
    LaunchedEffect(askedFor, asking) {
        asking?.chosen = Ask.of(askedFor)
        if (askedFor >= 0 && !telling) delay(CHOSEN_MS)
        telling = askedFor >= 0
    }
    val glass = remember { Glass() }
    LaunchedEffect(glass.turns) { if (glass.turns > 0) glass.spin() }
    LaunchedEffect(pager.settledPage) { if (pager.settledPage != 0) glass.forget() }
    CompositionLocalProvider(LocalTurn provides phoneTurn(), LocalGlass provides glass, LocalAsking provides asking) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val sideways = maxWidth > maxHeight
            val single = inOneRow(Guides.of(shown.car), maxWidth - SIDE, maxHeight)
            val usual = with(LocalDensity.current) { TABS.roundToPx() }
            var tabs by rememberSaveable { mutableIntStateOf(usual) }
            val high = with(LocalDensity.current) { tabs.toDp() }
            val keep = roomForTabs(Guides.of(shown.car), maxWidth, maxHeight, high)
            val pages: @Composable (Modifier) -> Unit = { modifier ->
                HorizontalPager(pager, modifier, userScrollEnabled = !moving, key = { Screen.entries[it] }) { page ->
                    // The page next to this one is already built during a slide. It must not act until it is the one in view.
                    val here by remember(page) { derivedStateOf { pager.settledPage == page } }
                    Box(Modifier.fillMaxSize().then(if (Screen.entries[page] == Screen.DRIVE) byHand else Modifier).then(if (live.demo && Screen.entries[page] == Screen.DRIVE) Modifier.slides(Orientation.Vertical, Runner::slide).then(asking?.let { Modifier.listens(it) } ?: Modifier) else Modifier)) {
                        when (Screen.entries[page]) {
                            Screen.DRIVE -> DriveScreen(shown, stale, adapter, actions, strip = !sideways) { go(Screen.SETTINGS) }
                            Screen.TRIPS -> TripsScreen(live, here)
                            Screen.HEALTH -> HealthScreen(live)
                            Screen.CODES -> CodesScreen(shown, actions, here)
                            Screen.READINGS -> ReadingsScreen(shown, analysisFor(shown))
                            Screen.SETTINGS -> SettingsScreen(live, adapter, actions)
                        }
                    }
                }
            }
            if (!sideways) Column(Modifier.fillMaxSize()) {
                if (live.demo) SimulatedBanner(false, sceneOf(live), tour, swipe, asks = pager.targetPage == 0)
                pages(Modifier.weight(1f).fillMaxWidth())
                if (!moving) Box(Modifier.onSizeChanged { tabs = it.height }) { BottomTabs(pager, go) }
                // At each stop the names come back. Their room is kept, or the dials would jump each time.
                else if (keep) Spacer(Modifier.height(high))
            } else Row(Modifier.fillMaxSize()) {
                // What is below the dials upright stays at the lower end of the phone: to the right, or to the left when its top is on the right.
                val before = topToTheRight()
                val strip = @Composable {
                    // The strip stands still while the pages slide.
                    Column(Modifier.width(SIDE).fillMaxHeight()) {
                        if (live.demo) SimulatedBanner(true, sceneOf(live), tour, swipe, asks = pager.targetPage == 0)
                        if (pager.targetPage == 0) DriveStrip(shown, stale, adapter, actions, Modifier.weight(1f), !single) { go(Screen.SETTINGS) } else Spacer(Modifier.weight(1f))
                        if (!moving) SideTabs(Screen.entries[pager.targetPage], go)
                    }
                }
                if (before) strip()
                key("pages") { pages(Modifier.weight(1f).fillMaxHeight()) }
                if (!before) strip()
            }
            // It fades away with what it said last.
            var last by remember { mutableStateOf<Ask?>(null) }
            Ask.of(askedFor)?.let { last = it }
            AnimatedVisibility(telling && live.demo && askedFor >= 0, enter = fadeIn(tween(220)) + scaleIn(tween(220), .92f), exit = fadeOut(tween(160))) {
                last?.let { ExplainScreen(it, Guides.of(live.car)) { askedFor = -1 } }
            }
        }
    }
}

/** How long a chosen gauge is seen lit up before its words lie over it. */
private const val CHOSEN_MS = 380L

/** How high the names of the pages are, until they were seen once. */
private val TABS = 48.dp

@Composable
private fun BottomTabs(pager: PagerState, choose: (Screen) -> Unit) {
    TabRow(
        selectedTabIndex = pager.targetPage, containerColor = Ink.back,
        // The line under the names moves together with the finger. All names have the same width.
        indicator = { places ->
            TabRowDefaults.SecondaryIndicator(
                Modifier.fillMaxWidth().wrapContentSize(Alignment.BottomStart)
                    .offset { IntOffset((places[0].width.toPx() * (pager.currentPage + pager.currentPageOffsetFraction)).roundToInt(), 0) }.width(places[0].width),
            )
        },
    ) {
        Screen.entries.forEach { item ->
            // Without the usual side margins, so that six fit on a narrow phone.
            Tab(selected = item.ordinal == pager.targetPage, onClick = { choose(item) }) {
                Text(item.label, Modifier.padding(vertical = 14.dp), maxLines = 1, fontSize = 12.sp)
            }
        }
    }
}

/** Below each other in the strip at the side. */
@Composable
private fun SideTabs(screen: Screen, choose: (Screen) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Screen.entries.forEach { item ->
            val here = item == screen
            Text(
                item.label,
                Modifier.fillMaxWidth().selectable(here, role = Role.Tab) { choose(item) }
                    .background(if (here) Ink.tile else Ink.back, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 8.dp),
                color = if (here) Ink.text else MaterialTheme.colorScheme.primary, maxLines = 1, fontSize = 13.sp, lineHeight = 15.sp,
            )
        }
    }
}
