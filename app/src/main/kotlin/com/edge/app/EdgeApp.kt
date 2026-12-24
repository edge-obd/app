package com.edge.app

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

/** No news from the engine for this long while recording: every value turns into a dash. */
private const val STALE_MS = 3000L

/** The latest at most four times a second. More could not be read, and the needles need the time between to move without a hitch. */
internal fun <T> calm(news: Flow<T>): Flow<T> = news.conflate().transform { emit(it); delay(250) }

@Composable
fun EdgeApp(adapterStatus: StateFlow<AdapterStatus>, actions: Actions, ready: Boolean = true) {
    val context = LocalContext.current
    val calm = remember { Runner.live.value to calm(Runner.live) }
    val newest by calm.second.collectAsStateWithLifecycle(calm.first)
    // Nothing is running: show the dials of the car that is chosen.
    val chosen = AppSettings(context).car
    val live = if (newest.running || newest.car === chosen) newest else Runner.Live(car = chosen)
    val adapter by adapterStatus.collectAsStateWithLifecycle()
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(500)
            value = SystemClock.elapsedRealtime()
        }
    }
    val age = now - live.receivedAt
    val stale = live.state.phase == Phase.RECORDING && age > STALE_MS
    val shown = if (stale) live.copy(state = live.state.copy(latest = emptyMap()), drive = DriveView()) else live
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
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val sideways = maxWidth > maxHeight
        val pages: @Composable (Modifier) -> Unit = { modifier ->
            HorizontalPager(pager, modifier, userScrollEnabled = !moving, key = { Screen.entries[it] }) { page ->
                // The page next to this one is already built during a slide. It must not act until it is the one in view.
                val here by remember(page) { derivedStateOf { pager.settledPage == page } }
                Box(Modifier.fillMaxSize()) {
                    when (Screen.entries[page]) {
                        Screen.DRIVE -> DriveScreen(shown, stale, adapter, actions, strip = !sideways)
                        Screen.TRIPS -> TripsScreen(live, here)
                        Screen.HEALTH -> HealthScreen(live)
                        Screen.CODES -> CodesScreen(shown, actions, here)
                        Screen.READINGS -> ReadingsScreen(shown)
                        Screen.SETTINGS -> SettingsScreen(live, adapter, actions)
                    }
                }
            }
        }
        if (!sideways) Column(Modifier.fillMaxSize()) {
            if (live.demo) SimulatedBanner(false)
            pages(Modifier.weight(1f).fillMaxWidth())
            if (!moving) BottomTabs(pager, go)
        } else Row(Modifier.fillMaxSize()) {
            pages(Modifier.weight(1f).fillMaxHeight())
            // The strip stands still while the pages slide.
            Column(Modifier.width(SIDE).fillMaxHeight()) {
                if (live.demo) SimulatedBanner(true)
                if (pager.targetPage == 0) DriveStrip(shown, stale, adapter, actions, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                if (!moving) SideTabs(Screen.entries[pager.targetPage], go)
            }
        }
    }
}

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

@Composable
internal fun SimulatedBanner(narrow: Boolean) {
    Text(
        if (narrow) "SIMULATED\nnot your car" else "SIMULATED: not your car",
        Modifier.fillMaxWidth().background(Ink.watch).padding(if (narrow) 2.dp else 6.dp),
        color = Color.Black,
        fontSize = if (narrow) 12.sp else 20.sp,
        lineHeight = if (narrow) 14.sp else 24.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
    )
}
