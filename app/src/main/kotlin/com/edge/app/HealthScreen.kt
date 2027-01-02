package com.edge.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.BATTERY_AH
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.PlugReading
import com.edge.core.drainText
import com.edge.core.plugText
import java.io.File
import java.text.DateFormat
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How the car develops from trip to trip, what service is due, and which trouble codes came and went. */
@Composable
fun HealthScreen(live: Runner.Live) {
    val context = LocalContext.current
    val car = live.car
    if (live.demo) {
        // Made up, in a file of its own. The owner's trips and service list are not even opened.
        val now = remember(car) { System.currentTimeMillis() }
        val log = remember(car) { demoService(File(context.cacheDir, "demo-service.json"), now) }
        HealthView(car, remember(car) { demoTrips(car, now) }, log, remember { CodeBook(context) }, now, demo = true, said = if (Analysis.covers(car)) remember { demoFeedback() } else null, plug = remember(car) { demoPlug(now) }) { LookAtCard(lookAt(live.scenario?.name, car), live.scenario?.name) }
        return
    }
    val settings = remember { AppSettings(context) }
    var trips by remember(car) { mutableStateOf<List<TripSummary>?>(null) }
    var done by remember(car) { mutableStateOf("") }
    var plug by remember { mutableStateOf(emptyList<PlugReading>()) }
    LaunchedEffect(car, live.state.tripId) {
        plug = withContext(Dispatchers.IO) { plugLog(context).all() }
        trips = withContext(Dispatchers.IO) {
            Health(TripStore(TripStore.realFolder(context)), File(context.cacheDir, "health")).summaries(car) { n, all -> done = "Reading trip $n of $all." }
        }
    }
    val known = trips
    if (known == null) Page { Card { Heading(Signs.PULSE, "Reading your trips", done) } }
    else HealthView(car, known, remember(car) { ServiceLog(serviceFile(context, car)) }, remember { CodeBook(context) }, said = Analysis.now?.takeIf { Analysis.covers(car) && Analysis.isOn(settings) }, plug = plug)
}

fun serviceFile(context: Context, car: CarProfile) = File(context.filesDir, "service-${car.id}.json")

@Composable
fun HealthView(car: CarProfile, trips: List<TripSummary>, log: ServiceLog, book: CodeBook, now: Long = System.currentTimeMillis(), demo: Boolean = false, said: Feedback? = null, plug: List<PlugReading> = emptyList(), first: @Composable () -> Unit = {}) {
    val trends = remember(car, trips, Units.fahrenheit) { trendsOf(trips, car) }
    val history = remember(trips) { codeHistoryOf(trips) }
    var changes by remember { mutableIntStateOf(0) } // The service list was changed.
    val miles = remember(changes, trips) { mileageOf(log.odometer, trips) }
    val due = remember(changes, trips, Units.odometer) { log.services.map { dueOf(it, miles?.miles, now) } }
    val eco = remember(car, trips, trends, Units.fahrenheit) { ecoBoostCheck(car, trips, trends) }
    val wear = remember(trends, eco) { wearOf(trends, eco) }
    // Brakes, tires and filters tell nothing: only the mileage of what the owner entered can stand for them.
    val byMiles = remember(changes, trips) { log.services.mapNotNull { service -> usedOf(service, miles?.miles, now)?.let { service.name to it } } }
    val cylinders = remember(trips) { cylindersOf(trips) }
    val (plugs, coils) = remember(changes, trips) { listOf("plug", "coil").map { usedOf(log.services, it, miles?.miles, now) } }
    Page {
        first()
        // Three trips without a count: this car does not tell it.
        if (car.ecoBoost && BY_CYLINDER in car.columnsByHeader && (cylinders != null || trips.count { it.notes != null } < TIMES)) EngineCard(car, cylinders, plugs, coils, said?.health)
        if (wear.isNotEmpty() || byMiles.isNotEmpty()) WearCard(wear, byMiles, said?.health?.worn.orEmpty())
        if (eco.isNotEmpty()) EcoBoostCard(eco, said?.health?.odds.orEmpty())
        if (said != null) AnalysisOverTrips(said, demo)
        Overview(trends, history, due, trips.size)
        ServicePart(log, miles, due, now) { changes++ }
        Section("Trends")
        if (trends.isEmpty()) Card { Dim("Nothing to compare yet. Every recorded trip adds to this.") }
        for (trend in trends.sortedByDescending { it.level }) TrendCard(trend)
        if (trends.isNotEmpty()) Dim("The newest 3 to 5 trips against the first $FIRST_TRIPS. " + (if (car === Cars.ANY) "Trips of different cars are mixed here. " else "") + "It cannot say when a part will fail." + if (trends.any { "*" in it.metric.title }) " * Ford®-only, not verified." else "")
        BatteryCard(trips, plug)
        Section("Trouble codes over time")
        CodesOverTime(history, car, book)
    }
}

/** Only in the demo: what the owner of a car like the one on the Drive page would look at, the first thing first. */
@Composable
internal fun LookAtCard(look: LookAt, scenario: String?) {
    val colour = colourOf(look.level)
    Card(colour.takeIf { look.steps.isNotEmpty() }) {
        val many = look.steps.size
        Heading(if (many == 0) Signs.CHECK else Signs.WRENCH, if (many == 0) "Nothing to look at" else "$many things to look at", "Demo: ${scenario ?: "the whole drive"}", colour)
        Text(look.sees, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp)
        look.steps.forEachIndexed { i, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${i + 1}", Modifier.width(16.dp), color = colour, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                Text(step, Modifier.weight(1f), color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp)
            }
        }
        Dim("Yours could be different.") // Nothing else: the owner's wish of 2026-12-29. The yellow bar above says that all of it is simulated.
    }
}

/** How far each part has moved from the first trips of this car. The owner's wish of 2026-12-27: to see the wear of the parts. */
@Composable
internal fun WearCard(parts: List<PartWear>, byMiles: List<Pair<String, Float>>, worn: Map<WearPart, Int> = emptyMap()) {
    val worst = parts.maxOfOrNull { it.level } ?: Level.NONE
    Card(colourOf(worst).takeIf { worst != Level.NONE }) {
        Heading(Signs.WRENCH, "Wear of the parts", if (parts.isEmpty()) "By mileage" else wearSummary(parts), if (parts.all { it.share == null }) Ink.cold else colourOf(worst))
        for (one in parts) WearRow(one, worn[one.part])
        for ((name, used) in byMiles) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            WearLine(signOf(name), name, "${(used * 100).roundToInt()} % of its interval", if (used >= 1) Ink.over else Ink.grey)
            Bar(used, if (used >= 1) Ink.over else Ink.grey)
        }
        Dim("Compared with your own first trips. Not the life that is left. Brakes, tires and filters: enter them under Service.")
    }
}

@Composable
private fun WearLine(sign: ImageVector, name: String, words: String, colour: Color) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Badge(sign, colour, 28.dp)
    Text(name, Modifier.weight(1f), color = Ink.text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
    Text(words, color = colour, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
}

/** Opens on a tap. */
@Composable
private fun WearRow(one: PartWear, chance: Int?) {
    var open by rememberSaveable(one.part) { mutableStateOf(false) }
    val colour = if (one.share == null) Ink.cold else colourOf(one.level)
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        WearLine(signOf(one.part), one.part.title, one.words, colour)
        Bar(one.share ?: 0f, colour)
        if (open) {
            Dim(one.text)
            if (chance != null) Line("Chance that it is worn, estimate", "$chance %", if (chance >= 50) Ink.watch else Ink.text)
            Text("${one.part.shows} ${one.part.first}", color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}

private fun signOf(part: WearPart): ImageVector = when (part) {
    WearPart.PLUGS -> Signs.SPARK
    WearPart.TURBO -> Signs.GAUGE
    WearPart.PUMP -> Signs.FUEL
    WearPart.INJECTORS -> Signs.DROP
    WearPart.COOLING -> Signs.THERMO
    WearPart.TRANSMISSION -> Signs.COG
    WearPart.BATTERY -> Signs.BATTERY
    WearPart.ALTERNATOR -> Signs.BOLT
}

/** What matters for a small turbo engine, the most urgent first. The states come from [ecoBoostCheck]. */
@Composable
internal fun EcoBoostCard(lines: List<EcoLine>, odds: Map<EcoTopic, List<Odds>> = emptyMap(), open: EcoTopic? = null) {
    val worst = lines.minOf { it.state }
    Card(colourOf(worst).takeIf { worst < EcoState.FINE }) {
        Heading(Signs.ENGINE, "EcoBoost check", ecoSummary(lines), colourOf(worst))
        for (line in lines) EcoRow(line, odds[line.topic].orEmpty(), line.topic == open)
        Dim("Early signs, not a diagnosis. Tap a line for the details.")
    }
}

/** One short line: its state and, when something is up, the first thing to look at. A tap opens why. */
@Composable
private fun EcoRow(line: EcoLine, odds: List<Odds>, start: Boolean) {
    var open by rememberSaveable(line.topic) { mutableStateOf(start) }
    val colour = colourOf(line.state)
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Badge(signOf(line.topic), colour, 28.dp)
            Column(Modifier.weight(1f)) {
                Text(if (open) line.topic.title else line.name, color = Ink.text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                if (line.state < EcoState.FINE && !open) Dim(likelyOf(odds) ?: "First: ${line.topic.first.substringBefore(',').substringBefore('.')}")
            }
            Text(line.short, color = colour, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
            Icon(Signs.DOWN, null, Modifier.size(18.dp).rotate(if (open) 180f else 0f), tint = Ink.dim)
        }
        if (open) {
            Text(line.text, color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp)
            if (odds.isNotEmpty()) {
                Part("Likely cause, estimate")
                OddsBars(odds)
            }
            if (line.clues.isNotEmpty()) Part(if (line.state < EcoState.FINE) "What speaks for it, and against" else "What was compared")
            for (clue in line.clues.sortedByDescending { it.speaks }) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (clue.speaks) Signs.WARNING else Signs.CHECK, if (clue.speaks) "For" else "Against", Modifier.size(16.dp), tint = if (clue.speaks) Ink.watch else Ink.good)
                Dim(clue.text)
            }
            when (line.lately) {
                1 -> Dim("Got worse over the last 10 trips.")
                0 -> Dim("Not getting worse over the last 10 trips.")
                -1 -> Dim("Got better over the last 10 trips.")
                else -> Unit
            }
            if (line.warns.isNotEmpty()) {
                Part("What sets off the warning")
                Dim(line.warns)
            }
            Part("What it means")
            Dim(line.topic.means)
            Part("Look first")
            Dim(line.topic.first.replaceFirstChar(Char::uppercase))
        }
    }
}

/** The likeliest cause. A second one that is nearly as likely is named too: alone, the first would look surer than it is. */
internal fun likelyOf(odds: List<Odds>): String? {
    val most = odds.maxByOrNull { it.percent } ?: return null
    val close = odds.filter { it !== most && most.percent - it.percent < CLOSE }.maxByOrNull { it.percent }
    return listOfNotNull(most, close).joinToString { "${it.name}\u00A0${it.percent}\u00A0%" }.replaceFirstChar(Char::uppercase)
}

private const val CLOSE = 15

@Composable
internal fun Part(text: String) = Text(text, color = Ink.text, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)

/** Chances in percent, each as a bar. In the order they came: the order is no ranking where they lie close together. */
@Composable
internal fun OddsBars(odds: List<Odds>) {
    for (one in odds) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Text(one.name, Modifier.weight(.45f), color = Ink.text, fontSize = 13.sp, lineHeight = 17.sp)
        Column(Modifier.weight(.4f)) { Bar(one.percent / 100f, Ink.cold) }
        Text("${one.percent} %", Modifier.weight(.15f), color = Ink.text, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.End)
    }
}

internal fun colourOf(state: EcoState): Color = when (state) {
    EcoState.LOOK -> Ink.over
    EcoState.WATCH -> Ink.watch
    EcoState.FINE -> Ink.good
    EcoState.FEW -> Ink.cold
    EcoState.UNTOLD -> Ink.dim
}

private fun signOf(topic: EcoTopic): ImageVector = when (topic) {
    EcoTopic.BOOST -> Signs.GAUGE
    EcoTopic.RAIL -> Signs.DROP
    EcoTopic.MISFIRES -> Signs.BOLT
    EcoTopic.FUEL -> Signs.FUEL
    EcoTopic.KNOCK -> Signs.SPARK
    EcoTopic.HEAT -> Signs.THERMO
    EcoTopic.TRANSMISSION -> Signs.COG
    EcoTopic.BATTERY -> Signs.BATTERY
}

/** Is anything asking for attention? */
@Composable
private fun Overview(trends: List<MetricTrend>, history: CodeHistory, due: List<Due>, trips: Int) {
    val open = history.seen.filter { it.inNewest }
    val asks = due.filter { it.level != Level.NONE }.map { Triple(signOf(it.service.name), "${it.service.name}: ${it.text.replaceFirstChar(Char::lowercase)}", it.level) } +
        trends.filter { it.level != Level.NONE }.map { Triple(signOf(it.metric), "${it.metric.title}: ${it.word.lowercase()}", it.level) } +
        if (open.isEmpty()) emptyList() else listOf(Triple(Signs.ENGINE, if (open.size == 1) "Trouble code ${open[0].code}" else "Trouble codes ${open.joinToString { it.code }}", Level.WATCH))
    val level = asks.maxOfOrNull { it.third } ?: Level.NONE
    val unsure = asks.isEmpty() && trends.none { it.now != null }
    val colour = if (unsure) Ink.cold else colourOf(level)
    Card(colour) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(if (unsure) Signs.PULSE else if (level == Level.NONE) Signs.CHECK else Signs.WARNING, colour, 56.dp)
            Column(Modifier.weight(1f)) {
                Text(if (unsure) "Getting to know your car" else if (asks.isEmpty()) "All steady" else if (asks.size == 1) "1 thing to look at" else "${asks.size} things to look at", color = Ink.text, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                Dim(if (trips == 1) "From 1 recorded trip." else "From $trips recorded trips.")
            }
        }
        for ((sign, text, how) in asks.sortedByDescending { it.third }) Line(text, "", colourOf(how), sign)
    }
}

private fun signOf(metric: Metric): ImageVector = when (metric) {
    Metric.IDLE_TRIM, Metric.CRUISE_TRIM, Metric.RAIL_SHORT -> Signs.FUEL
    Metric.WARM_UP -> Signs.CLOCK
    Metric.COOLANT_TOP -> Signs.THERMO
    Metric.VOLTS, Metric.KEY_VOLTS -> Signs.BATTERY
    Metric.BOOST_RISE -> Signs.GAUGE
    Metric.TRANS_TOP, Metric.TURNS -> Signs.COG
    Metric.MISFIRE_RATE, Metric.MISSES -> Signs.BOLT
}

/** By what the owner called it. */
private fun signOf(service: String): ImageVector = service.lowercase().let { name ->
    when {
        "trans" in name || "gear" in name -> Signs.COG
        "oil" in name -> Signs.DROP
        "coolant" in name || "antifreeze" in name || "thermostat" in name -> Signs.THERMO
        "spark" in name || "plug" in name || "coil" in name -> Signs.BOLT
        "battery" in name -> Signs.BATTERY
        "fuel" in name -> Signs.FUEL
        "tire" in name || "wheel" in name -> Signs.CAR
        else -> Signs.WRENCH
    }
}

private fun day(millis: Long?): String = millis?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) } ?: "unknown date"

@Composable
private fun TrendCard(trend: MetricTrend) {
    val metric = trend.metric
    val colour = if (trend.level != Level.NONE) colourOf(trend.level) else if (trend.now == null) Ink.cold else Ink.good
    val value = Units.text(metric.unit, trend.now ?: trend.points.last(), metric.decimals, signed = metric.upIsWorse == null)
    val points = trend.points.takeLast(40)
    Fold(signOf(metric), metric.title, trend.word, colour, false, colour.takeIf { trend.level != Level.NONE }, value, always = if (points.size < 2 || trend.level == Level.NONE) null else ({ Curve(points, trend, colour) })) {
        if (points.size > 1 && trend.level == Level.NONE) Curve(points, trend, colour)
        Text(trend.text, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp)
        if (trend.level == Level.NONE) Dim(metric.hint)
        if (trend.before != null) Dim("Warns at ${trend.warns}" + when (trend.lately) { 1 -> " Got worse over the last 10 trips."; 0 -> " Not getting worse over the last 10 trips."; -1 -> " Got better over the last 10 trips."; else -> "" })
        if (trend.before != null) Dim("The band is where it was on the first trips.")
    }
}

/** One dot per trip, the newest one larger, over the band of the first trips. */
@Composable
private fun Curve(points: List<Double>, trend: MetricTrend, colour: Color) = Canvas(Modifier.fillMaxWidth().height(56.dp)) {
    // At least two steps high, so that small ups and downs look small.
    val step = trend.metric.step
    val all = points + listOfNotNull(trend.before?.let { it - step }, trend.before?.let { it + step })
    val centre = (all.max() + all.min()) / 2
    val half = maxOf((all.max() - all.min()) / 2, step)
    fun y(value: Double) = ((centre + half - value) / (2 * half) * (size.height - 16) + 8).toFloat()
    val spots = points.mapIndexed { i, value -> Offset(8 + i * (size.width - 16) / (points.size - 1), y(value)) }
    trend.before?.let { drawRoundRect(Ink.good.copy(alpha = .10f), Offset(0f, y(it + step)), Size(size.width, y(it - step) - y(it + step)), CornerRadius(6.dp.toPx())) }
    val line = Path().apply { spots.forEachIndexed { i, spot -> if (i == 0) moveTo(spot.x, spot.y) else lineTo(spot.x, spot.y) } }
    drawPath(line, Ink.dim, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    spots.forEachIndexed { i, spot -> drawCircle(if (i == spots.lastIndex) colour else Ink.grey, (if (i == spots.lastIndex) 5.dp else 2.5.dp).toPx(), spot) }
}

@Composable
internal fun BatteryCard(trips: List<TripSummary>, plug: List<PlugReading>) {
    val newest = trips.filter { it.battery != null }.maxByOrNull { it.id.substringAfter("_USB_") }?.battery
    val standing = remember(trips, plug) { standingOf(trips, plug) }
    val stop = remember(trips, plug) { parkedOf(trips, plug) }
    if (newest == null && standing.isEmpty() && stop == null) return
    Section("Battery")
    if (newest != null) Fold(Signs.BATTERY, "Charge", newest.days?.let { "$it days in the car" } ?: "Age not told", Ink.good, value = newest.chargePercent?.let { "$it %" } ?: DASH, always = newest.chargePercent?.let { { Bar(it / 100f, Ink.good) } }) {
        for (line in batteryLines(trips, ::day)) Text(line, color = Ink.text, fontSize = 14.sp)
        Dim("As the car's body computer counts it. The days start over only when a new battery is made known to the car.")
    }
    if (standing.isEmpty() && stop == null) return
    val load = stop?.let { it.milliamps?.let { all -> "$all mA" } ?: it.under?.let { all -> "< $all mA" } }
    Fold(Signs.PLUG, "Vampire drain", if (load == null) "What the parked car takes" else "Estimate for the parked car", Ink.cold, true, value = load ?: "") {
        stop?.let { Text(drainText(it), color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp) }
        if (standing.isNotEmpty()) {
            PlugCurve(standing)
            Text(plugText(standing), color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp)
        }
        Dim("About once an hour the phone asks the adapter for the voltage, when it is near the car. The car is not asked. The load is reckoned for a battery of $BATTERY_AH Ah, which is assumed. In the first hours after a drive the voltage falls by itself.")
    }
}

/** The voltage of the parked car over the hours, a dot for each reading. At least half a volt high, so that one step of the adapter looks small. */
@Composable
private fun PlugCurve(all: List<PlugReading>) = Canvas(Modifier.fillMaxWidth().height(64.dp)) {
    val centre = (all.maxOf { it.volts } + all.minOf { it.volts }) / 2
    val half = maxOf((all.maxOf { it.volts } - all.minOf { it.volts }) / 2, .25)
    val (from, span) = all.first().millis to maxOf(1L, all.last().millis - all.first().millis).toDouble()
    val spots = all.map { Offset((8 + (it.millis - from) / span * (size.width - 16)).toFloat(), ((centre + half - it.volts) / (2 * half) * (size.height - 16) + 8).toFloat()) }
    val line = Path().apply { spots.forEachIndexed { i, spot -> if (i == 0) moveTo(spot.x, spot.y) else lineTo(spot.x, spot.y) } }
    drawPath(line, Ink.dim, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    spots.forEachIndexed { i, spot -> drawCircle(if (i == spots.lastIndex) Ink.cold else Ink.grey, (if (i == spots.lastIndex) 5.dp else 2.5.dp).toPx(), spot) }
}

@Composable
private fun CodesOverTime(history: CodeHistory, car: CarProfile, book: CodeBook) {
    if (history.readings == 0) return Card { Dim("No codes read yet. The app reads them when a new one is stored, or when you tap Read codes on the Codes page.") }
    if (history.seen.isEmpty()) Card(Ink.good) { Line("None on ${history.readings} readings", "", Ink.good, Signs.CHECK) }
    for (one in history.seen) {
        val colour = if (one.inNewest) Ink.watch else Ink.grey
        Fold(if (one.inNewest) Signs.WARNING else Signs.CLOCK, one.code, book.of(car, one.code).title, colour, pills = listOf((if (one.inNewest) "Still there" else "Not on the newest reading") to colour)) {
            Line("First seen", day(one.firstMillis))
            Line("Last seen", day(one.lastMillis))
            Line("Readings with this code", "${one.times} of ${history.readings}")
        }
    }
    for (millis in history.clearedBefore) Card { Line("Codes were cleared some time before ${day(millis)}", "", Ink.watch, Signs.CLOCK) }
}

// ---- service ---------------------------------------------------------------------------------

@Composable
private fun ServicePart(log: ServiceLog, mileage: Mileage?, due: List<Due>, now: Long, changed: () -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) } // -1 is a new one.
    var asking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val services = due.map { it.service }
    fun keep(next: List<Service> = log.services, odometer: Odometer? = log.odometer) {
        message = if (log.save(next, odometer)) "" else "Could not save it."
        changed()
    }

    Section("Service")
    if (log.damaged) return Card(Ink.watch) { Text("The service log cannot be read, so it is left as it is.", color = Ink.watch, fontSize = 15.sp) }
    Card {
        Heading(Signs.ROAD, mileage?.let { "About ${Units.ofMiles(it.miles)}" } ?: "Odometer not known", mileage?.let { "Odometer, ${it.source}" } ?: "Needed to say when a service is due") { Quiet("Enter") { asking = true } }
    }
    due.forEachIndexed { i, one ->
        val service = one.service
        val used = usedOf(service, mileage?.miles, now)
        val colour = if (used == null && one.level == Level.NONE) Ink.cold else colourOf(one.level)
        Fold(signOf(service.name), service.name, one.text, colour, false, colour.takeIf { one.level != Level.NONE }, always = used?.let { { Bar(it, colour) } }) {
            val every = listOfNotNull(service.everyMiles?.let { Units.ofMiles(it) }, service.everyMonths?.let { "$it months" })
            if (every.isNotEmpty()) Line("Every", every.joinToString(" or "))
            val last = listOfNotNull(service.doneMiles?.let { Units.ofMiles(it) }, service.doneMillis?.let { day(it) })
            Line("Last done", if (last.isEmpty()) "Not known" else last.joinToString(", "))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Quiet("Done today") { keep(log.services.toMutableList().also { it[i] = service.copy(doneMiles = mileage?.miles, doneMillis = now) }) }
                Quiet("Edit") { editing = i }
            }
        }
    }
    if (services.isEmpty()) Dim("Add what gets done on the car, with the interval from the owner's manual. The app then says when it is due.")
    if (message.isNotEmpty()) Text(message, color = Ink.watch, fontSize = 15.sp)
    Quiet("+  Add service") { editing = -1 }

    if (asking) OdometerDialog({ asking = false }) { miles ->
        asking = false
        keep(odometer = Odometer(miles, now))
    }
    editing?.let { i ->
        val old = services.getOrNull(i)
        ServiceDialog(old, { editing = null }, remove = { editing = null; keep(log.services.filterIndexed { n, _ -> n != i }) }) { new ->
            editing = null
            keep(if (old == null) log.services + new else log.services.toMutableList().also { it[i] = new })
        }
    }
}

/** A whole number above zero, with or without commas. Null for an empty or unreadable field. */
fun numberIn(text: String): Double? = text.replace(",", "").trim().toIntOrNull()?.takeIf { it > 0 }?.toDouble()

/** Year-month-day, or null. */
fun dateIn(text: String): Long? {
    val clean = text.trim()
    val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
    val at = ParsePosition(0)
    return format.parse(clean, at)?.takeIf { at.index == clean.length && Regex("\\d{4}-\\d{2}-\\d{2}").matches(clean) }?.time
}

@Composable
private fun OdometerDialog(close: () -> Unit, done: (Double) -> Unit) {
    var text by remember { mutableStateOf("") }
    val miles = numberIn(text)?.let(Units::toMiles)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Odometer now") },
        text = { Field(if (Units.odometerInKm) "Kilometers on the dash" else "Miles on the dash", text, KeyboardType.Number) { text = it } },
        confirmButton = { TextButton({ miles?.let(done) }, enabled = miles != null) { Text("Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun ServiceDialog(old: Service?, close: () -> Unit, remove: () -> Unit, done: (Service) -> Unit) {
    val unit = if (Units.odometerInKm) "kilometers" else "miles"
    fun text(value: Double?) = value?.let { String.format(Locale.US, "%.0f", Units.fromMiles(it)) }.orEmpty()
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var lastMiles by remember { mutableStateOf(text(old?.doneMiles)) }
    var lastDate by remember { mutableStateOf(old?.doneMillis?.let { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it)) }.orEmpty()) }
    var miles by remember { mutableStateOf(text(old?.everyMiles)) }
    var months by remember { mutableStateOf(old?.everyMonths?.toString().orEmpty()) }
    var sure by remember { mutableStateOf(false) }
    // Something typed that cannot be read must not be dropped without a word.
    val good = name.isNotBlank() && listOf(lastMiles, miles, months).all { it.isBlank() || numberIn(it) != null } && (lastDate.isBlank() || dateIn(lastDate) != null)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (old == null) "Add service" else "Edit service") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("What, such as Engine oil", name) { name = it }
                Field("Every how many $unit", miles, KeyboardType.Number) { miles = it }
                Field("Or every how many months", months, KeyboardType.Number) { months = it }
                Field("Last done at, $unit", lastMiles, KeyboardType.Number) { lastMiles = it }
                Field("Last done on, 2026-06-30", lastDate) { lastDate = it }
                Dim("Leave empty what you do not know.")
                if (old != null) TextButton({ if (sure) remove() else sure = true }) { Text(if (sure) "Press again to remove it" else "Remove from the list", color = Ink.over) }
            }
        },
        confirmButton = {
            TextButton({ done(Service(name.trim(), numberIn(lastMiles)?.let(Units::toMiles), dateIn(lastDate), numberIn(miles)?.let(Units::toMiles), numberIn(months)?.toInt())) }, enabled = good) { Text("Save") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun Field(label: String, value: String, keyboard: KeyboardType = KeyboardType.Text, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard))
