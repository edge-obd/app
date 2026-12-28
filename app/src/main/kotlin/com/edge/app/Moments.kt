package com.edge.app

import androidx.compose.ui.graphics.vector.ImageVector
import com.edge.core.studyTrip
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** Something that happened at one time of a trip. Not a verdict: that is what the findings are for. */
data class Moment(val at: Double, val title: String, val text: String, val sign: ImageVector, val count: Int = 1)

/** The same thing again within this time is one moment. */
private const val TOGETHER_S = 30.0

/** From the tags of a studied trip, in the owner's words. What happens all the time, such as each shift, is left out. */
internal fun momentsOf(study: JSONObject, stops: List<Pair<Double, Double>>): List<Moment> {
    val found = ArrayList<Moment>()
    val events = study.optJSONArray("events")
    for (i in 0 until (events?.length() ?: 0)) {
        val event = events!!.optJSONObject(i) ?: continue
        val at = event.optDouble("at").takeUnless { it.isNaN() } ?: continue
        val values = event.optJSONObject("values")
        fun value(name: String) = values?.optDouble(name)?.takeUnless { it.isNaN() }
        fun words(vararg parts: String?) = parts.filterNotNull().joinToString(", ")
        val time = event.optDouble("seconds").takeUnless { it.isNaN() }?.let { "${show(it)} s" }
        val worst = value("worst")
        when (val what = event.optString("what")) {
            "engine starts" -> found += Moment(at, "Engine started", words(value("coolant")?.let { "coolant ${Units.heat(it)}" }), Signs.ENGINE)
            "engine stops" -> found += Moment(at, "Engine off", "", Signs.ENGINE)
            "engine warm" -> found += Moment(at, "Engine warm", words(value("from")?.let { "from ${Units.heat(it)}" }), Signs.THERMO)
            "pull" -> found += Moment(at, "Strong acceleration", words(time, value("boost")?.let { "boost up to ${show(psi(it), 1)} PSI" }, value("rpm")?.let { "${show(it)} rpm" }), Signs.GAUGE)
            "boost below target" -> found += Moment(at, "Boost under its target", words(worst?.let { "by ${show(psi(-it), 1)} PSI at most" }, time), Signs.GAUGE)
            "rail pressure below target" -> found += Moment(at, "Fuel rail under its target", words(worst?.let { "by ${show(kpsi(-it), 2)} $K_PSI at most" }, time), Signs.FUEL)
            "tank pump below target" -> found += Moment(at, "Tank pump under its target", words(worst?.let { "by ${show(psi(-it))} PSI at most" }, time), Signs.FUEL)
            "converter slips while it should hold" -> found += Moment(at, "Converter slipped", words(worst?.let { "${show(it)} rpm at most" }, time), Signs.COG)
            "large fuel correction" -> found += Moment(at, "Large fuel correction", words(worst?.let { "${show(it, 1, signed = true)} %" }, time), Signs.FUEL)
            "misfire counted" -> found += Moment(at, "Misfire counted", words(value("added")?.let { "${show(it)} more" }), Signs.BOLT)
            else -> if (what.startsWith("knock counted")) found += Moment(at, what.replaceFirstChar(Char::uppercase), words(value("added")?.let { "${show(it)} more" }), Signs.BOLT)
        }
    }
    stops.mapTo(found) { (at, lost) -> Moment(at, "Hard stop", "${Units.text("km/h", lost)} slower each second", Signs.CAR) }
    found.sortBy { it.at }
    val joined = ArrayList<Moment>()
    val latest = HashMap<String, Pair<Int, Double>>() // Where in [joined], and when it last happened.
    for (one in found) {
        val before = latest[one.title]
        if (before != null && one.at - before.second <= TOGETHER_S) {
            joined[before.first] = joined[before.first].let { it.copy(count = it.count + 1) }
            latest[one.title] = before.first to one.at
        } else {
            joined += one
            latest[one.title] = joined.lastIndex to one.at
        }
    }
    return joined
}

/** Slow the first time: the trip is studied then. */
internal fun momentsOf(csv: File, stops: List<Pair<Double, Double>>): List<Moment> = try {
    momentsOf(JSONObject(studyTrip(csv).first().readText()), stops)
} catch (ignored: IOException) {
    momentsOf(JSONObject(), stops)
} catch (ignored: JSONException) {
    momentsOf(JSONObject(), stops)
}
