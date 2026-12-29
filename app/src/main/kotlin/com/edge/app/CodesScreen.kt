package com.edge.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.CLEARED_MAX_KM
import com.edge.core.CarProfile
import com.edge.core.CodeState
import com.edge.core.Fault
import com.edge.core.FreezeFrame
import com.edge.core.Phase
import com.edge.core.SelfTests
import com.edge.core.TestResult
import com.edge.core.TroubleCodes
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private val MEANING = mapOf(
    "stored" to "Stored: the fault was confirmed.", "pending" to "Pending: seen, but not often enough yet. An early warning.",
    "permanent" to "Permanent: goes away only when the car itself finds the fault gone.",
)

/** Every code once, with the lists it is in. */
private fun kindsOf(codes: TroubleCodes): Map<String, List<String>> = listOf("stored" to codes.stored, "pending" to codes.pending, "permanent" to codes.permanent)
    .flatMap { (kind, list) -> list.orEmpty().map { it to kind } }.groupBy({ it.first }, { it.second })

/** Trouble codes, read when the owner asks. There is no button to clear them and no way for the app to do it. [here]: this page is the one in view. */
@Composable
fun CodesScreen(live: Runner.Live, actions: Actions, here: Boolean = true) {
    val context = LocalContext.current
    val book = remember { CodeBook(context) }
    val state = live.state.codes
    // In the demo nothing is asked of a car, so the made-up codes come by themselves. A real car is asked only on the button.
    val askAlone = here && live.demo && live.state.phase == Phase.RECORDING && !live.stopping && !state.busy && state.codes == null
    LaunchedEffect(askAlone) { if (askAlone) actions.readCodes() }
    // Made up in the demo: the owner's trips are not even opened then. A finished trip brings its own readings along.
    val kept by produceState<List<CodeReading>?>(null, live.car, live.demo, live.state.tripId, live.running) {
        value = if (live.demo) demoReadings(System.currentTimeMillis(), live.car) else withContext(Dispatchers.IO) { TripStore(TripStore.realFolder(context)).let { codeReadingsOf(it.list() + it.archived(), live.car) } }
    }
    Page {
        Head(live, state, book, actions::readCodes)
        val history: @Composable () -> Unit = { kept?.let { CodeLog(withNewest(it, state.codes, state.utcMillis), live.demo, live.car, book) } }
        val codes = state.codes
        if (codes == null) history() else CodeLists(codes, state.busy, live.car, book, state.short, AppSettings(context).fordReads, history)
    }
}

/** What came up over time and how each code ended. */
@Composable
private fun CodeLog(readings: List<CodeReading>, demo: Boolean, car: CarProfile, book: CodeBook) {
    val spells = remember(readings) { codeSpellsOf(readings) }
    Section("Code history")
    if (demo) Dim("SIMULATED: made-up codes. Your own history comes back when the demo stops.")
    if (readings.isEmpty()) return Card { Dim("Nothing yet. The app reads the codes when you ask, and by itself when the engine light comes on or a new code is stored. Every answer shows up here.") }
    val times = if (readings.size == 1) "1 reading" else "${readings.size} readings"
    if (spells.isEmpty()) Card(Ink.good) { Line("No codes in $times since ${dayOf(readings.first().millis)}", "", Ink.good, Signs.CHECK) }
    for (one in spells) key(one.code, one.first) {
        val colour = when (one.end) {
            CodeEnd.THERE -> Ink.watch
            CodeEnd.ITSELF -> Ink.good
            CodeEnd.CLEARED -> Ink.cold
            CodeEnd.UNKNOWN -> Ink.grey
        }
        Fold(
            if (one.end == CodeEnd.THERE) Signs.WARNING else if (one.end == CodeEnd.ITSELF) Signs.CHECK else Signs.CLOCK, one.code, book.of(car, one.code).title, colour,
            pills = listOfNotNull(one.end.words to colour, if (one.again) "Came back" to Ink.watch else null),
        ) {
            Line("First seen", dayOf(one.first))
            Line("Last seen", dayOf(one.last))
            one.gone?.let { Line("Gone on", dayOf(it)) }
            Line("Seen as", one.kinds.joinToString())
            Line("In", if (one.times == 1) "1 reading" else "${one.times} readings")
            Dim(one.end.why)
        }
    }
    if (spells.isNotEmpty()) Dim("From $times since ${dayOf(readings.first().millis)}. What came and went between two readings is not seen. Pending codes do not switch the light on: only your own reading finds them.")
}

private fun dayOf(millis: Long?): String = millis?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) } ?: "unknown date"

/** The answer to "is something wrong?" and the button. */
@Composable
private fun Head(live: Runner.Live, state: CodeState, book: CodeBook, read: () -> Unit) {
    val codes = state.codes
    val found = codes?.let(::kindsOf).orEmpty()
    val level = if (found.isEmpty()) if (codes?.lamp == true) Level.WATCH else Level.NONE else maxOf(Level.WATCH, found.keys.maxOf { levelOf(book.of(live.car, it).urgency) })
    val unsure = codes != null && found.isEmpty() && codes.stored == null
    val colour = if (codes == null || unsure) Ink.cold else colourOf(level)
    Card(if (codes == null) null else colour) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(if (codes == null || unsure) Signs.ENGINE else if (level == Level.NONE) Signs.CHECK else Signs.WARNING, colour, 56.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        state.busy -> "Reading codes"
                        codes == null -> "Trouble codes"
                        unsure -> "The car gave no list"
                        found.isEmpty() -> "No codes found"
                        found.size == 1 -> "1 code found"
                        else -> "${found.size} codes found"
                    },
                    color = Ink.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                )
                Dim(if (codes == null) "What the engine computer has noticed." else "Read ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.utcMillis))}")
            }
        }
        if (state.problem.isNotEmpty()) Text(state.problem, color = Ink.watch, fontSize = 15.sp)
        Main(if (state.busy) "Reading" else if (codes == null) "Read codes" else "Read again", Signs.ENGINE, live.running && !live.stopping && !state.busy, onClick = read)
        Dim(if (!live.running) "Connect the adapter and start recording first." else "Do it parked: the recording pauses for a few seconds. This app only reads codes, it cannot clear them.")
    }
}

@Composable
private fun CodeLists(codes: TroubleCodes, busy: Boolean, car: CarProfile, book: CodeBook, short: Boolean, watched: Boolean, history: @Composable () -> Unit) {
    val found = kindsOf(codes)
    // As the recording does it: the first two kinds of the stored and then the pending ones.
    val first = Fault.all(codes.stored.orEmpty() + codes.pending.orEmpty())
    // The most urgent first, and that one is open.
    found.entries.sortedByDescending { levelOf(book.of(car, it.key).urgency) }.forEachIndexed { i, (code, kinds) -> CodeCard(book.of(car, code), kinds, i == 0, if (car.hasOwn && watched) Fault.of(code)?.takeIf { it in first }?.words else null) }
    val said = codes.announced
    if (said != null && codes.stored != null && said != codes.stored!!.size) Card(Ink.watch) { Text("The car says it has $said stored, so this list may not be complete. Read again.", color = Ink.watch, fontSize = 14.sp) }
    val untold = listOf("stored" to codes.stored, "pending" to codes.pending, "permanent" to codes.permanent).filter { it.second == null }.map { it.first }
    if (untold.isNotEmpty()) Dim("The car gave no list of ${untold.joinToString(" or ")} codes.")

    history()

    Section("At a glance")
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Fact(Signs.ENGINE, "Engine light", when (codes.lamp) { true -> "On"; false -> "Off"; null -> "Not told" }, if (codes.lamp == true) Ink.watch else if (codes.lamp == false) Ink.good else Ink.dim)
        Fact(Signs.ROAD, "Since codes were cleared", sinceCleared(codes.clearedKm), Ink.cold)
    }
    if (codes.warmUps != null || codes.lampKm != null) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Fact(Signs.THERMO, "Warm-ups since then", codes.warmUps?.let { if (it >= 255) "255 or more" else "$it" } ?: "Not told", Ink.cold)
        Fact(Signs.WARNING, "Driven with the light on", sinceCleared(codes.lampKm), if ((codes.lampKm ?: 0) > 0) Ink.watch else Ink.cold)
    }
    if (codes.clearedKm != null) Dim("A scan tool clears codes. A disconnected battery can do it too.")

    Section("More from the car")
    readinessOf(codes).let {
        Fold(Signs.LEAF, "Emissions test", it.text.split(':', '.').first(), if (it.level != Level.NONE) Ink.watch else if (it.text.startsWith("Cannot")) Ink.dim else Ink.good) {
            Text(it.text, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp)
            Dim("By the published rules for gasoline cars from 2001 on. States differ and the station decides.")
        }
    }
    if (short) Card { Dim("The app read the codes by itself, in short. Tap Read again for the readings saved with a fault and the car's own test results.") }
    else {
        SavedReadings(codes, busy, car, book)
        if (car.hasTests) TestResults(codes.tests, busy, car, book)
    }
    codes.checks?.let { OwnChecks(it) }
    if (car.id == "edge" || car.id == "edge20") Dim("Only the engine computer is asked. Brakes, airbags and the body have their own codes.")
}

/** One code: what it is, how urgent, and opened up where to look. */
@Composable
private fun CodeCard(text: CodeText, kinds: List<String>, open: Boolean, watched: String? = null) {
    val level = levelOf(text.urgency)
    val colour = if (level == Level.NONE) Ink.grey else colourOf(level)
    val pills = listOfNotNull(text.urgency.takeIf { it.isNotEmpty() }?.let { "Urgency: ${it.lowercase()}" to colour }) + kinds.map { it.replaceFirstChar(Char::uppercase) to Ink.cold }
    Fold(Signs.WARNING, text.code, text.title, colour, open, colour, pills = pills) {
        val parts = text.parts.split("; ").filter { it.isNotBlank() }
        if (parts.isNotEmpty()) {
            Text("Look here first", color = Ink.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            for (part in parts) Line(part.replaceFirstChar(Char::uppercase), "", Ink.cold, Signs.WRENCH)
        }
        for (kind in kinds) Dim(MEANING.getValue(kind))
        if (watched != null) Dim("While it is there, the app looks more closely at $watched.")
    }
}

@Composable
private fun RowScope.Fact(sign: ImageVector, name: String, value: String, colour: Color) = Box(Modifier.weight(1f).fillMaxHeight()) {
    Card(modifier = Modifier.fillMaxHeight()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(sign, colour, 28.dp)
            Text(name, color = Ink.dim, fontSize = 12.sp, lineHeight = 15.sp)
        }
        Text(value, color = Ink.text, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
    }
}

/** What the car's own checks have got to. Useful before an emissions test and to notice cleared codes. */
@Composable
private fun OwnChecks(checks: Map<String, Boolean>) {
    val done = checks.count { it.value }
    Fold(Signs.CHECK, "The car's own checks", if (checks.isEmpty()) "The car lists none" else "$done of ${checks.size} finished", if (done == checks.size) Ink.good else Ink.watch, always = if (checks.isEmpty()) null else ({ Bar(done / checks.size.toFloat(), if (done == checks.size) Ink.good else Ink.watch) })) {
        for ((name, finished) in checks.entries.sortedBy { it.value }) Line(checkName(name).replaceFirstChar(Char::uppercase), if (finished) "Finished" else "Not yet", if (finished) Ink.good else Ink.watch, if (finished) Signs.CHECK else Signs.CLOCK)
        if (done < checks.size) Dim("After codes were cleared or the battery was off, they take days of normal driving. Until then a fault may not show yet.")
    }
}

/** The freeze frame: what the car saved when a fault was stored. */
@Composable
private fun SavedReadings(codes: TroubleCodes, busy: Boolean, car: CarProfile, book: CodeBook) {
    val freeze = codes.freeze
    val code = freeze?.code
    Fold(Signs.FLAKE, "Saved when the fault happened", if (freeze == null) if (busy) "Reading" else "The car did not tell" else if (code == null) "Nothing is saved" else "Readings of that moment, for $code") {
        if (freeze == null || code == null) return@Fold Dim("When a fault is stored, the car keeps what its sensors read at that moment. Here it gave none.")
        Text("$code  ${book.of(car, code).title}", color = Ink.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        val lists = listOf(codes.stored, codes.pending, codes.permanent)
        if (lists.all { it != null } && lists.none { code in it!! }) Dim("This code is in none of the lists above. The car kept only this record of it.")
        for ((name, value) in savedLines(freeze)) Line(name, value)
    }
}

/** Misfires per cylinder, then every result with its limit, those outside first. */
@Composable
private fun TestResults(tests: SelfTests?, busy: Boolean, car: CarProfile, book: CodeBook) {
    val misfires = tests?.let(::misfiresOf).orEmpty()
    if (misfires.isNotEmpty()) {
        val most = misfires.maxOf { maxOf(it.latest ?: 0, it.average ?: 0) }
        Fold(Signs.BOLT, "Misfires per cylinder", if (most == 0) "None counted" else "$most at most. A few are normal") {
            for (one in misfires) {
                Line("Cylinder ${one.cylinder}", "${one.latest ?: DASH}, average ${one.average ?: DASH}")
                Bar((one.latest ?: 0) / maxOf(most, 20).toFloat(), Ink.cold)
            }
            Dim("Counted by the car on this or the last drive, and its average of the last ten drives.")
        }
    }
    val (idle, ran) = tests?.results.orEmpty().filterNot { it.isMisfireCount }.partition { it.notRun }
    val bad = ran.count { it.passed == false }
    val note = if (tests == null) if (busy) "Reading" else "The car did not tell" else if (ran.isEmpty()) "No result yet" else if (bad == 0) "${ran.size} results, none outside its limit" else "$bad of ${ran.size} outside the limit"
    Fold(Signs.LIST, "The car's own test results", note, if (bad > 0) Ink.watch else if (ran.isEmpty()) Ink.cold else Ink.good) {
        if (tests == null) return@Fold Dim("Some cars give their test results only after a longer drive.")
        for (one in ran.sortedBy { it.passed }) {
            val out = one.passed == false
            Line(testName(car, one), "", if (out) Ink.watch else if (one.passed == null) Ink.dim else Ink.good, if (out) Signs.WARNING else if (one.passed == null) Signs.LIST else Signs.CHECK)
            Text(resultText(one) + if (out) ". Outside its limit" else "", Modifier.padding(start = 28.dp), color = if (out) Ink.watch else Ink.dim, fontSize = 13.sp)
            if (out) codeOfTest(car, one)?.let { book.of(car, it) }?.let { Text("Goes with ${it.code}" + if (it.parts.isEmpty()) "" else ". Look at: ${it.parts}", Modifier.padding(start = 28.dp), color = Ink.dim, fontSize = 13.sp) }
        }
        if (idle.isNotEmpty()) Dim("Not run since the car's memory was cleared: ${idle.joinToString { testName(car, it) }}.")
        if (tests.unread.isNotEmpty()) Dim("Asked, but no readable answer: ${tests.unread.joinToString(transform = ::monitorName)}.")
        Dim("Names from Ford's public tables for other model years. A result outside its limit is not yet a trouble code.")
    }
}

/** In km and miles, because the dash of a US car counts miles. */
fun sinceCleared(km: Int?): String = when {
    km == null -> "not told"
    Units.miles == true -> "${show(km / KM_PER_MILE)} mi${if (km >= CLEARED_MAX_KM) " or more" else ""}"
    km >= CLEARED_MAX_KM -> "$km km or more"
    else -> "$km km (${show(km / KM_PER_MILE)} mi)"
}

private fun levelOf(urgency: String) = when (urgency) {
    "Stop Safely", "Urgent" -> Level.OVER
    "High", "Medium" -> Level.WATCH
    else -> Level.NONE
}

/** The codes kept with a trip, or null when none were read on it. */
fun codesOf(info: File?): TroubleCodes? = try {
    info?.let { JSONObject(it.readText()).optJSONObject("codes") }?.let(::codesIn)
} catch (ignored: JSONException) {
    null
} catch (ignored: IOException) {
    null
}

/** One reading as it was kept. */
internal fun codesIn(kept: JSONObject): TroubleCodes {
    fun number(name: String) = if (kept.isNull(name)) null else kept.getInt(name)
    fun list(name: String) = kept.optJSONArray(name)?.let { all -> List(all.length()) { all.getString(it) } }
    return kept.let {
        TroubleCodes(
            if (it.isNull("lamp")) null else it.getBoolean("lamp"), if (it.isNull("announced")) null else it.getInt("announced"),
            list("stored"), list("pending"), list("permanent"), number("clearedKm"),
            number("lampKm"), number("warmUps"), it.optJSONObject("checks")?.let { all -> all.keys().asSequence().associateWith(all::getBoolean) },
            it.optJSONObject("freeze")?.let { all ->
                val values = all.getJSONObject("values")
                FreezeFrame(if (all.isNull("code")) null else all.getString("code"), values.keys().asSequence().associateWith(values::getDouble), all.getJSONArray("unread").each { getString(it) })
            },
            it.optJSONObject("tests")?.let { all ->
                val results = all.getJSONArray("results").each { getJSONArray(it) }.map { six ->
                    TestResult(six.getInt(0), six.getInt(1), six.getInt(2), six.getInt(3), six.getInt(4), six.getInt(5))
                }
                SelfTests(results, all.getJSONArray("unread").each { getInt(it) })
            },
        )
    }
}

private fun <T> JSONArray.each(one: JSONArray.(Int) -> T) = List(length()) { one(it) }

fun codeFinding(codes: TroubleCodes, car: CarProfile, book: CodeBook): Finding {
    val all = kindsOf(codes)
    val cleared = codes.clearedKm?.let { "\nDriven since codes were last cleared: ${sinceCleared(it)}" }.orEmpty()
    if (all.isEmpty()) return Finding("Trouble codes", (if (codes.stored == null) "The car gave no list." else "None stored.") + cleared)
    val texts = all.map { (code, kinds) -> book.of(car, code) to kinds }
    return Finding(
        "Trouble codes",
        texts.joinToString("\n") { (text, kinds) -> "${text.code} (${kinds.joinToString()}): ${text.title}" } + cleared,
        maxOf(Level.WATCH, texts.maxOf { levelOf(it.first.urgency) }),
        texts.flatMap { it.first.parts.split("; ") }.filter { it.isNotEmpty() }.distinct().joinToString("; ").ifEmpty { null },
    )
}
