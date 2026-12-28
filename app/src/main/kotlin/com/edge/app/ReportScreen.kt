package com.edge.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.edge.core.EngineLog
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Loaded(val report: TripReport, val graphs: List<Graph>, val samples: List<History.Sample>, val moments: List<Moment>, val films: List<Film>, val engine: EngineLog?)

/** One trip: what stood out, the video, the drive over time, and each part of the car. [here]: this page is the one in view, so Back belongs to it. */
@Composable
fun ReportScreen(title: String, trip: Trip, here: Boolean = true, demo: Boolean = false, cloudName: String? = trip.cloud?.name, close: () -> Unit) {
    BackHandler(here, close)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { FilmStore.of(context) }
    var result by remember(trip.id) { mutableStateOf<Result<Loaded>?>(null) }
    var films by remember(trip.id) { mutableStateOf<List<Film>>(emptyList()) }
    var stage by remember(trip.id) { mutableStateOf(Stage.CHECKS) }
    LaunchedEffect(trip.id, Units.fahrenheit, Units.miles) {
        result = withContext(Dispatchers.IO) { read(trip, context, store) { stage = it } }
        films = result?.getOrNull()?.films.orEmpty()
    }
    val look = remember(trip.id) { Look() }
    var ai by rememberSaveable(trip.id) { mutableStateOf(false) }
    var sharing by remember(trip.id) { mutableStateOf<Film?>(null) }
    sharing?.let { film -> ShareDialog(trip, films, film) { sharing = null } }
    val settings = remember { AppSettings(context) }
    var sound by remember { mutableStateOf(settings.engineSound) }
    val engine = result?.getOrNull()?.engine
    LaunchedEffect(look.playing && sound, engine) { if (look.playing && sound && engine != null) playEngine(engine, trip.car.cylinders, look) }
    LaunchedEffect(here) { if (!here) look.playing = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { look.playing = false }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Quiet("Back", onClick = close)
            Text(title, Modifier.weight(1f), color = Ink.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (result == null) Disk("Reading the trip")
        }
        val known = result
        when {
            known == null -> Page { StepsCard(Guides.of(trip.car), stage) }
            known.isFailure -> Page { Card { Heading(Signs.WARNING, "This trip cannot be read", known.exceptionOrNull()?.message.orEmpty(), Ink.watch) } }
            else -> known.getOrThrow().let { data ->
                val said = if (demo) remember { demoFeedback().trips.first { it.say == Say.LOOK } } else Analysis.now?.trips?.find { it.trip == cloudName }
                val analysis: (@Composable () -> Unit)? = if (!Analysis.covers(trip.car)) null else ({ AnalysisOfTrip(said, Analysis.isOn(settings), cloudName != null && trip.cloud?.state != InCloud.WAITING, look::go) })
                ReportView(data.report, data.graphs, data.samples, data.moments, films, look, { look.playing = false; ai = true }, { look.playing = false; sharing = it }, sound.takeIf { engine != null }, { sound = it; settings.engineSound = it }, analysis) { film ->
                    scope.launch {
                        withContext(Dispatchers.IO) { store.keep(film, if (film.kept == Kept.OWNER) Kept.NO else Kept.OWNER) }
                        films = withContext(Dispatchers.IO) { store.of(trip.id) }
                    }
                }
            }
        }
    }
    if (ai) AiScreen(here) { ai = false } // Over the trip, which stays below as it is.
}

/** What is done to a trip when it is opened, in this order. */
internal enum class Stage { CHECKS, CODES, GRAPHS, MOMENTS, SOUND }

private class Step(val stage: Stage, val title: String, val note: String)

/** Only what is really looked at for this car. The checks of the first stage are made together, in one go through the trip. */
private fun stepsOf(guide: CarGuide) = listOfNotNull(
    Step(Stage.CHECKS, "Engine heat", "Warm-up time, hottest point, time over the limit"),
    Step(Stage.CHECKS, "Transmission", if (guide.gearbox != null) "Heat, and which gears were used" else "Heat, converter slip").takeIf { guide.ownReadings || guide.gearbox != null },
    Step(Stage.CHECKS, "Fuel", if (guide.ownReadings) "Trim at idle and at speed, air leaks, rail pressure against its target" else "Trim at idle and at speed, signs of an air leak"),
    Step(Stage.CHECKS, "Boost", "Highest boost and how fast it builds").takeIf { guide.turbo },
    Step(Stage.CHECKS, "Battery", "Voltage before the start and while charging"),
    Step(Stage.CODES, "Trouble codes", "Codes and the car's own test results"),
    Step(Stage.GRAPHS, "Graphs", "Every reading over the whole trip"),
    Step(Stage.MOMENTS, "Moments", "Starts, hard pulls, hard stops and what changed together"),
    Step(Stage.SOUND, "Video and sound", "Clips of this trip, and the engine sound from its rpm"),
)

/** What is being looked at right now. A step is ticked off when it is done, not by a clock. */
@Composable
internal fun StepsCard(guide: CarGuide, now: Stage) = Card {
    Heading(Signs.CHART, "Analyzing this trip", "Takes longest the first time.")
    for (step in stepsOf(guide)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            if (step.stage < now) Icon(Signs.CHECK, "Done", Modifier.size(22.dp), tint = Ink.good)
            else if (step.stage == now) Disk("Now", 22.dp)
            else Box(Modifier.size(8.dp).background(Ink.grey.copy(alpha = .4f), CircleShape))
        }
        Column(Modifier.weight(1f)) {
            Text(step.title, color = if (step.stage > now) Ink.dim else Ink.text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
            Dim(step.note)
        }
    }
}

private fun read(trip: Trip, context: Context, store: FilmStore, at: (Stage) -> Unit): Result<Loaded> = try {
    val report = reportOf(trip.csv)
    at(Stage.CODES)
    val codes = codesOf(trip.info)?.let { CodeBook(context).let { book -> listOfNotNull(codeFinding(it, trip.car, book), testFinding(it, trip.car, book)) } }.orEmpty()
    val graphs = Graphs.ofTrip(Guides.of(trip.car))
    at(Stage.GRAPHS)
    val samples = samplesOf(trip.csv, trip.car, graphs)
    at(Stage.MOMENTS)
    val moments = momentsOf(trip.csv, report.hardStops)
    at(Stage.SOUND)
    Result.success(Loaded(report.with(codes), graphs, samples, moments, store.of(trip.id), EngineLog.of(trip.csv)))
} catch (e: IOException) {
    Result.failure(e)
}

/** Seconds of road before the moment itself, to see how it came to it. */
private const val LEAD_S = 5.0
private const val FEW = 6

@Composable
fun ReportView(
    report: TripReport, graphs: List<Graph>, samples: List<History.Sample>, moments: List<Moment> = emptyList(), films: List<Film> = emptyList(),
    look: Look = remember { Look() }, analyze: () -> Unit = {}, share: (Film) -> Unit = {}, sound: Boolean? = null, setSound: (Boolean) -> Unit = {},
    analysis: (@Composable () -> Unit)? = null, keep: (Film) -> Unit = {},
) = Page {
    val parts = report.findings.filter { it.title != "Trip" }
    analysis?.invoke()
    Overview(report, parts)
    if (films.isNotEmpty()) FilmCard(films, look, share, sound, setSound, keep)
    if (moments.isNotEmpty()) MomentsCard(moments, films, look)
    if (samples.size > 1) TripGraphs(graphs, samples, films, moments, look)
    if (analysis == null) AiCard(analyze) // Cars the model has not learned yet.
    Section("The car")
    for (finding in parts.sortedByDescending { it.level }) FindingCard(finding)
    Dim("Limits are provisional. Parts are hints where to look first, not a verdict." + if (parts.any { "*" in it.title }) " * Ford-only, not verified." else "")
}

/** The same graphs as on the Readings page, over the part of the trip that lies in the window. */
@Composable
private fun TripGraphs(graphs: List<Graph>, samples: List<History.Sample>, films: List<Film>, moments: List<Moment>, look: Look) {
    val end = samples.last().at
    var window by remember(end) { mutableStateOf(Stretch(0.0, end)) }
    // Goes along with the video and with what was picked. In between the owner may move it anywhere.
    LaunchedEffect(look.at, look.jumps, look.playing) { if (look.picked || look.playing) window = window.copy(start = windowFor(look.at, window.start, window.length, end)) }
    val shown = remember(samples, window) { samples.filter { it.at in window.start..window.stop } }
    val at = look.at.takeIf { look.picked || look.playing }
    val pick = { time: Double -> look.playing = false; look.go(time) }
    val speed = remember(graphs) { graphs.takeWhile { it.title != "Road speed" }.takeIf { it.size < graphs.size }?.sumOf { it.traces.size } ?: 0 }

    TripWindow(window, end, samples, speed, films, moments, at, { look.playing = false; window = it }, pick)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (at != null) Chip("${showTime(at)}  ✕", true) { look.letGo() } else Dim("Tap a graph to see all values at that moment.")
    }
    var first = 0
    for (graph in graphs) {
        val from = first
        first += graph.traces.size
        if (samples.any { sample -> graph.traces.indices.any { sample.values[from + it] != null } })
            GraphTile(graph, from, shown, window.stop, window.length, at?.takeIf { it in window.start..window.stop }, showTime(window.start), showTime(window.stop), pick)
    }
}

private fun signOf(finding: String): ImageVector = when (finding.trimEnd('*')) {
    "Coolant" -> Signs.THERMO
    "Warm-up" -> Signs.CLOCK
    "Transmission", "Converter clutch", "Shifting" -> Signs.COG
    "Battery", "Alternator control" -> Signs.BATTERY
    "Boost", "Boost control" -> Signs.GAUGE
    "Fuel trim", "Fuel rail pressure" -> Signs.FUEL
    "Misfires", "Knock learning" -> Signs.BOLT
    else -> Signs.ENGINE
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Overview(report: TripReport, parts: List<Finding>) {
    val asks = parts.filter { it.level != Level.NONE }.sortedByDescending { it.level }
    val colour = colourOf(asks.firstOrNull()?.level ?: Level.NONE)
    Card(colour) {
        Heading56(if (asks.isEmpty()) Signs.CHECK else Signs.WARNING, if (asks.isEmpty()) "Nothing stood out" else if (asks.size == 1) "1 thing to look at" else "${asks.size} things to look at", colour)
        for (one in asks) Line(one.title, "", colourOf(one.level), signOf(one.title))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Number(showTime(report.seconds), "recorded")
            Number(show(Units.value("km", report.km), 1), Units.name("km"))
            Number(show(Units.value("km/h", report.topSpeed)), Units.name("km/h") + " at most")
        }
        val more = report.findings.firstOrNull { it.title == "Trip" }?.text.orEmpty().substringAfter(Units.name("km/h"), "").trimStart('.', ' ')
        if (more.isNotEmpty()) Dim(more)
    }
}

@Composable
private fun Heading56(sign: ImageVector, title: String, colour: Color) =
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(sign, colour, 56.dp)
        Text(title, Modifier.weight(1f), color = Ink.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
    }

@Composable
private fun Number(value: String, what: String) = Column {
    Text(value, color = Ink.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    Text(what, color = Ink.dim, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1)
}

/** [sound]: null when the trip has no engine speed to make it from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilmCard(films: List<Film>, look: Look, share: (Film) -> Unit, sound: Boolean?, setSound: (Boolean) -> Unit, keep: (Film) -> Unit) = Card {
    FilmView(films, look)
    val film = filmAt(films, look.at)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet(if (look.playing) "Pause" else "Play", enabled = film != null) { look.playing = !look.playing }
        Quiet("- 10 s", Ink.grey) { look.go(look.at - 10) }
        Quiet("+ 10 s", Ink.grey) { look.go(look.at + 10) }
        if (sound != null) Quiet(if (sound) "Sound on" else "Sound off", if (sound) Ink.good else Ink.grey) { setSound(!sound) }
    }
    if (film != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Quiet("Share") { share(film) }
        Quiet(if (film.kept == Kept.OWNER) "Kept" else "Keep", if (film.kept == Kept.OWNER) Ink.good else Ink.grey) { keep(film) }
    }
    if (sound == true) Dim("Engine sound made from the recorded engine speed, load and boost. The camera records no sound.")
    Dim(
        when (film?.kept) {
            null -> "Tap a moment, or a blue stretch of the bar below."
            Kept.OWNER -> "You keep this minute. It is never removed to make room."
            Kept.JOLT -> "Kept by itself because of a hard stop or a jolt. Tap Keep so that it always stays."
            Kept.NO -> "The oldest video goes when the room for it is full. Tap Keep to hold on to this minute."
        },
    )
}

@Composable
private fun MomentsCard(moments: List<Moment>, films: List<Film>, look: Look) {
    var all by remember { mutableStateOf(false) }
    Card {
        Heading(Signs.LIST, "Moments", if (films.isEmpty()) "Tap one to see all readings at that time." else "Tap one to see the road and all readings at that time.")
        for (one in if (all) moments else moments.take(FEW)) Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) {
                val start = maxOf(0.0, one.at - LEAD_S)
                val film = filmAt(films, start) ?: filmAt(films, one.at)
                look.go(if (film == null) one.at else maxOf(start, film.from))
                look.playing = film != null
            }.padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Badge(one.sign, Ink.cold, 32.dp)
            Column(Modifier.weight(1f)) {
                Text(one.title + if (one.count > 1) ", ${one.count} times" else "", color = Ink.text, fontSize = 15.sp, lineHeight = 19.sp)
                if (one.text.isNotEmpty()) Dim(one.text)
            }
            if (filmAt(films, one.at) != null) Icon(Signs.PLAY, "With video", tint = Ink.cold)
            Text(showTime(one.at), color = Ink.dim, fontSize = 14.sp, maxLines = 1)
        }
        if (moments.size > FEW) Quiet(if (all) "Show fewer" else "Show all ${moments.size}") { all = !all }
    }
}

@Composable
private fun FindingCard(finding: Finding) {
    val colour = if (finding.level != Level.NONE) colourOf(finding.level) else if ("Not " in finding.text || "not be told" in finding.text) Ink.grey else Ink.good
    // The first sentence says the most important. A point inside a number does not end it.
    val first = finding.text.substringBefore(". ").trimEnd('.')
    val rest = finding.text.removePrefix(first).trimStart('.', ' ')
    val pills = when (finding.level) {
        Level.NONE -> emptyList()
        Level.WATCH -> listOf("Watch this" to colour)
        Level.OVER -> listOf("Over the limit" to colour)
    }
    if (rest.isEmpty() && finding.parts == null) Card { Heading(signOf(finding.title), finding.title, first, colour) }
    else Fold(signOf(finding.title), finding.title, first, colour, start = finding.level != Level.NONE, edge = colour.takeIf { finding.level != Level.NONE }, pills = pills) {
        if (rest.isNotEmpty()) Text(rest, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp)
        finding.parts?.let { Line("Look at: $it", "", Ink.watch, Signs.WRENCH) }
    }
}
