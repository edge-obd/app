package com.edge.app

import com.edge.core.BatteryWatch
import com.edge.core.Drain
import com.edge.core.PlugReading
import com.edge.core.drainOf
import com.edge.core.CarProfile
import com.edge.core.TroubleCodes
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * One number per trip that can be compared from trip to trip. [step] is how far the newest trips must move to be called
 * a change: fuel trim and voltage as other projects use them (see RESEARCH.md), the rest is a provisional choice.
 */
enum class Metric(
    val title: String,
    val unit: String,
    val decimals: Int,
    val step: Double,
    /** Which way is worse. Null when both ways away from zero are. */
    val upIsWorse: Boolean?,
    val hint: String,
) {
    IDLE_TRIM("Fuel trim at idle", "%", 1, 5.0, null, "Away from zero: air leaks, fuel pressure or sensors."),
    CRUISE_TRIM("Fuel trim at steady speed", "%", 1, 5.0, null, "Away from zero: fuel pressure, injectors or sensors."),
    WARM_UP("Warm-up from cold", "min", 1, 3.0, true, "Longer: thermostat. Cold weather and short stops do it too."),
    COOLANT_TOP("Highest coolant", "°C", 0, 5.0, true, "Higher: coolant level, thermostat, fans, water pump. Hot days do it too."),
    /** The best minute and not the mean: the car lowers it on purpose. MEASURED on 17 drives of the Edge: 13.2 to 14.3, so only a large step counts. */
    VOLTS("Best charging voltage", "V", 1, .6, false, "Lower: battery, cables or alternator. The car also lowers it on purpose to save fuel."),
    KEY_VOLTS("Key on, engine off", "V", 1, .3, false, "Lower: battery getting weak. Cold does it too."),
    BOOST_RISE("Boost rise time", "s", 1, .5, true, "Longer: charge pipes, wastegate or turbo."),
    TRANS_TOP("Highest transmission fluid", "°C", 0, 8.0, true, "Higher: fluid, cooler or converter. Hot days and long climbs do it too."),
    RAIL_SHORT("Fuel rail under its target", "%", 1, 3.0, true, "More: high-pressure pump, its valve or the low-pressure pump."),
    TURNS("Engine turns per road speed, in gear", "", 1, 1.0, true, "More: the transmission slips. Worn or smaller tires do it too."),
    MISFIRE_RATE("Misfires per 1000 turns*", "", 2, 2.0, true, "More: spark plugs, coils or injectors."),
    MISSES("Misfires*", "", 0, 20.0, true, "More: spark plugs, coils or injectors."),
}

/** What one trip adds to the picture. */
class TripSummary(val id: String, val startMillis: Long?, val km: Double, val odometerKm: Double?, val values: Map<Metric, Double>, val codes: TroubleCodes?, val battery: BatteryWatch? = null, val notes: TurboNotes? = null, val seconds: Double = 0.0)

/** How one [metric] developed. [level] is WATCH only when the newest trips are clearly worse than the ones before. */
class MetricTrend(
    val metric: Metric, val points: List<Double>, val text: String, val level: Level,
    /** The newest trips and the first ones, each as one number. Null until there are enough trips. */
    val now: Double? = null, val before: Double? = null, val word: String = "Learning",
    /** Up to here the reading is usual for this car, whatever it was before. Null when the guide does not say. */
    val usualTo: Double? = null,
) {
    /** The newest five trips against the five before them: 1 worse, 0 no clear change, -1 better. Null while there are too few. */
    val lately: Int? get() {
        if (points.size < 2 * NEWEST_OF_MANY) return null
        val newest = middle(points.takeLast(NEWEST_OF_MANY))
        val worse = worseBy(metric, newest, middle(points.dropLast(NEWEST_OF_MANY).takeLast(NEWEST_OF_MANY)))
        return if (worse >= metric.step && (usualTo == null || newest > usualTo)) 1 else if (worse <= -metric.step) -1 else 0
    }

    /** What sets off its warning. */
    val warns: String get() {
        val step = "${show(Units.size(metric.unit, metric.step), metric.decimals)} ${Units.name(metric.unit)}".trim()
        val how = if (metric.upIsWorse == false) "$step less than on your first trips" else if (metric.upIsWorse == null) "$step further from zero than on your first trips" else "$step more than on your first trips"
        return if (usualTo == null) "$how." else "$how, and over ${Units.text(metric.unit, usualTo, metric.decimals)}."
    }
}

/** The newest trips are taken together, so that one odd trip is no trend. Five once there are enough: fewer false alarms. */
private const val NEWEST = 3
private const val NEWEST_OF_MANY = 5
const val TRIPS_FOR_TREND = 2 * NEWEST

/** Compared with the first trips and not with all before: a slow change would drag that average along and hide. */
const val FIRST_TRIPS = 10

internal fun middle(values: List<Double>): Double = values.sorted().let { (it[it.size / 2] + it[(it.size - 1) / 2]) / 2 }

/** The newest trips and the first ones of [points], which are in order. Null while there are too few. */
internal fun nowAndBefore(points: List<Double>): Pair<Double, Double>? {
    if (points.size < TRIPS_FOR_TREND) return null
    val newest = if (points.size >= FIRST_TRIPS + NEWEST_OF_MANY) NEWEST_OF_MANY else NEWEST
    return middle(points.takeLast(newest)) to middle(points.dropLast(newest).take(FIRST_TRIPS))
}

/** How much worse [now] is than [before], in the unit of the [metric]. Below zero it got better. */
internal fun worseBy(metric: Metric, now: Double, before: Double): Double = when (metric.upIsWorse) {
    null -> abs(now) - abs(before)
    true -> now - before
    false -> before - now
}

/**
 * Compares the newest trips with the first ones. It says nothing about when a part will fail. With the [car] a temperature that rose but is still
 * usual is no warning: after short first trips, which stay cool, every normal trip would set one off.
 */
fun trendsOf(trips: List<TripSummary>, car: CarProfile? = null): List<MetricTrend> {
    val limits = car?.let { Guides.of(it).limits }
    val inOrder = trips.sortedBy { it.id.substringAfter("_USB_") }
    return Metric.entries.mapNotNull { metric ->
        val points = inOrder.mapNotNull { it.values[metric] }
        if (points.isEmpty()) return@mapNotNull null
        fun say(value: Double) = Units.text(metric.unit, value, metric.decimals, signed = metric.upIsWorse == null)
        val both = nowAndBefore(points)
        if (both == null) {
            val trips1 = if (points.size == 1) "1 trip" else "${points.size} trips"
            return@mapNotNull MetricTrend(metric, points, "Last ${say(points.last())}. $trips1 so far, a trend needs $TRIPS_FOR_TREND.", Level.NONE)
        }
        val (now, before) = both
        val worse = worseBy(metric, now, before)
        val changed = abs(now - before) >= metric.step
        // From lean to rich or back: no further from zero, and still a big change.
        val jumped = metric.upIsWorse == null && now * before < 0 && abs(now - before) >= 2 * metric.step
        val usualTo = when (metric) {
            Metric.COOLANT_TOP -> limits?.coolantUsual?.endInclusive
            Metric.TRANS_TOP -> limits?.transUsual?.endInclusive
            else -> null
        }
        val usual = usualTo != null && now <= usualTo
        val word = when {
            !changed -> "Steady."
            usual && worse >= metric.step -> "Still usual. Higher than on the first trips, which were shorter or cooler."
            worse >= metric.step -> "Worse than before. ${metric.hint}"
            worse <= -metric.step -> "Better than before."
            jumped -> "Changed to the other side. ${metric.hint}"
            else -> "Changed."
        }
        MetricTrend(metric, points, "Now ${say(now)}, before ${say(before)}. $word", if (!usual && (changed && worse >= metric.step || jumped && worse > -metric.step)) Level.WATCH else Level.NONE, now, before, word.substringBefore('.').substringBefore(" than").substringBefore(" to"), usualTo)
    }
}

/** One trouble code over all trips on which the codes were read. */
class CodeSeen(val code: String, val firstMillis: Long?, val lastMillis: Long?, val times: Int, val inNewest: Boolean)

class CodeHistory(val seen: List<CodeSeen>, val readings: Int, /** Times when the distance since clearing went back. */ val clearedBefore: List<Long>)

fun codeHistoryOf(trips: List<TripSummary>): CodeHistory {
    val read = trips.filter { it.codes?.stored != null }.sortedBy { it.id.substringAfter("_USB_") }
    val byCode = LinkedHashMap<String, MutableList<TripSummary>>()
    for (trip in read) {
        val codes = trip.codes!!
        for (code in (codes.stored.orEmpty() + codes.pending.orEmpty() + codes.permanent.orEmpty()).distinct()) byCode.getOrPut(code) { ArrayList() }.add(trip)
    }
    val known = read.filter { it.codes?.clearedKm != null }
    val cleared = known.zipWithNext().filter { (a, b) -> b.codes!!.clearedKm!! < a.codes!!.clearedKm!! }.mapNotNull { it.second.startMillis }
    return CodeHistory(
        byCode.map { (code, on) -> CodeSeen(code, on.first().startMillis, on.last().startMillis, on.size, on.last() === read.last()) }
            .sortedWith(compareByDescending<CodeSeen> { it.inNewest }.thenByDescending { it.lastMillis ?: 0 }),
        read.size, cleared,
    )
}

/** What the body computer said about the battery on this trip. */
fun batteryOf(info: File?): BatteryWatch? = try {
    info?.let { JSONObject(it.readText()).optJSONObject("battery") }?.let { told ->
        fun number(name: String) = if (told.has(name) && !told.isNull(name)) told.getInt(name) else null
        BatteryWatch(number("days"), number("charge"), number("last"), told.optDouble("t").takeIf { !it.isNaN() }).takeIf { it.days != null || it.chargePercent != null }
    }
} catch (ignored: IOException) {
    null
} catch (ignored: JSONException) {
    null
}

/** Newest first, one line each. It says nothing about when the battery will fail. */
fun batteryLines(trips: List<TripSummary>, day: (Long?) -> String): List<String> =
    trips.filter { it.battery != null }.sortedByDescending { it.id.substringAfter("_USB_") }.take(5).map { trip ->
        val charge = trip.battery!!.chargePercent?.let { "$it % charged" } ?: "charge not told"
        "${day(trip.startMillis)}: $charge, ${trip.battery.days?.let { "$it days in the car" } ?: "age not told"}."
    }

/** Read later than this into a drive, the generator has already filled some of what the stop took. */
private const val FRESH_S = 180.0

/** When this drive ended. */
private val TripSummary.endMillis get() = startMillis!! + (seconds * 1000).toLong()

/** The newest stop of an hour or more that says what it took from the battery. [plug] are the voltages of the parked car. */
fun parkedOf(trips: List<TripSummary>, plug: List<PlugReading> = emptyList()): Drain? {
    val told = trips.filter { it.startMillis != null }.sortedBy { it.startMillis }
    return told.zipWithNext().reversed().firstNotNullOfOrNull { (left, back) ->
        drainOf(left.endMillis, back.startMillis!!, left.battery?.let { it.lastPercent ?: it.chargePercent }, back.battery?.takeIf { (it.chargeAt ?: 0.0) <= FRESH_S }?.chargePercent, plug)?.takeIf { it.lost != null }
    }
}

/** The voltages of the newest stop with two of them or more: the one that is still going on, or an earlier one. */
fun standingOf(trips: List<TripSummary>, plug: List<PlugReading>): List<PlugReading> {
    val ends = trips.filter { it.startMillis != null }.map { it.endMillis }.sorted()
    return plug.sortedBy { it.millis }.groupBy { one -> ends.lastOrNull { it <= one.millis } }.values.lastOrNull { it.size > 1 }.orEmpty()
}

/** What is null is left out. */
internal fun keptNotes(notes: TurboNotes): JSONObject = JSONObject().put("cold", notes.coldStart).put("misfires", notes.misfires?.let { JSONArray(it) }).put("misfiresCold", notes.misfiresCold?.let { JSONArray(it) }).put("misfiresHard", notes.misfiresHard?.let { JSONArray(it) }).put("misfiresCool", notes.misfiresCool?.let { JSONArray(it) })
    .put("fuelFrom", notes.fuelFrom).put("fuelTo", notes.fuelTo).put("octane", notes.octane).put("knocks", notes.knocks)
    .put("chargeOver", notes.chargeOver).put("oilTop", notes.oilTop).put("told", JSONArray(notes.told.sorted()))

internal fun notesOf(kept: JSONObject): TurboNotes {
    fun number(name: String) = if (kept.has(name)) kept.getDouble(name) else null
    fun counts(name: String) = kept.optJSONArray(name)?.let { all -> List(all.length()) { all.getInt(it) } }
    return TurboNotes(
        if (kept.has("cold")) kept.getBoolean("cold") else null, counts("misfires"), counts("misfiresCold"), counts("misfiresHard"), counts("misfiresCool"), number("fuelFrom"), number("fuelTo"), number("octane"),
        number("knocks")?.toInt(), number("chargeOver"), number("oilTop"), kept.getJSONArray("told").let { all -> (0 until all.length()).mapTo(HashSet()) { all.getString(it) } },
    )
}

/** Trips do not change once finished, so the slow reading of each is done once and kept in [cache]. */
class Health(private val store: TripStore, private val cache: File) {
    /** Slow the first time. [progress] is told how many of the trips are done. */
    fun summaries(car: CarProfile, progress: (Int, Int) -> Unit = { _, _ -> }): List<TripSummary> {
        cache.mkdirs()
        val all = store.list()
        // What is kept about a deleted trip goes too.
        val names = all.map { it.id + KEPT }.toSet() // An archived one is remembered beside its details and not in here.
        cache.listFiles().orEmpty().filter { it.name !in names }.forEach { it.delete() }
        val trips = (all + store.archived()).filter { it.car === car }.sortedByDescending { it.order }
        return trips.mapIndexedNotNull { i, trip -> summary(trip).also { progress(i + 1, trips.size) } }
    }

    /** Writes down what is needed of [trip] for good, before its readings are cleared. False when that did not work. */
    fun remember(trip: Trip): Boolean = try {
        cache.mkdirs()
        val kept = File(cache, trip.id + KEPT)
        if (summary(trip) == null) false else {
            val text = kept.readText()
            store.memory(trip.id).writeText(text)
            JSONObject(store.memory(trip.id).readText()).getJSONObject("values")
            true
        }
    } catch (ignored: IOException) {
        false
    } catch (ignored: JSONException) {
        false
    }

    private fun summary(trip: Trip): TripSummary? {
        val kept = if (trip.archived) store.memory(trip.id) else File(cache, trip.id + KEPT)
        val told = try {
            JSONObject(kept.readText())
        } catch (ignored: IOException) {
            null
        } catch (ignored: JSONException) {
            null
        } ?: if (trip.archived) return null else try {
            val report = reportOf(trip.csv)
            JSONObject().put("km", report.km).put("seconds", report.seconds).put("odometer", report.odometerKm ?: JSONObject.NULL)
                .put("values", JSONObject(report.values.mapKeys { it.key.name })).put("notes", report.notes?.let(::keptNotes)).also { kept.writeText(it.toString()) }
        } catch (e: IOException) {
            return null // Not readable, or the storage is full. The other trips still count.
        }
        val values = told.getJSONObject("values")
        return TripSummary(
            trip.id, trip.startMillis, told.getDouble("km"), if (told.isNull("odometer")) null else told.getDouble("odometer"),
            Metric.entries.filter { values.has(it.name) }.associateWith { values.getDouble(it.name) }, codesOf(trip.info), batteryOf(trip.info), told.optJSONObject("notes")?.let(::notesOf), told.optDouble("seconds", 0.0),
        )
    }

    private companion object {
        /** A new number here makes every trip be read again. */
        const val KEPT = ".health5.json"
    }
}
