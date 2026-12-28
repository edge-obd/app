package com.edge.app

import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What the analysis is ready to say. LEARNING: it compares, but knows this car too little to call anything right or wrong. */
enum class Say { NONE, LEARNING, OK, LOOK }

class TrimRange(val low: Double, val middle: Double, val high: Double)

/** One thing compared with the car's other trips. [odd]: null while there are too few of them. */
class PartSaid(val name: String, val gap: Double, val unit: String, val usual: Double?, val odd: Boolean?)

/** Seconds of the trip during which fuel trim was outside of what the model expected. */
class Outside(val from: Double, val to: Double, val high: Boolean)

class TripSaid(
    val trip: String, val say: Say, val title: String, val text: String, val inside: Int? = null, val gap: Double? = null,
    val outside: List<Outside> = emptyList(), val parts: List<PartSaid> = emptyList(),
)

/** SIMULATED faults put into the car's own drives: from which size on it was noticed. */
class ExamFault(val fault: String, val unit: String, val from: Double?)

/** The answer of the analysis about this phone's trips. Worked out far away, after a trip was sent. The phone only shows it. */
class Feedback(
    val say: Say, val title: String, val text: String, val judged: Int, val needed: Int, val expect: Map<Driving, TrimRange>,
    /** Newest first. */
    val trips: List<TripSaid>, val exam: List<ExamFault>,
)

enum class Driving(val key: String, val words: String) {
    IDLE("idle", "while idling"), TOWN("town", "at town speed"), ROAD("road", "on the road");

    companion object {
        /** The same limits as in the analysis. */
        fun of(rpm: Double?, speed: Double?): Driving? = when {
            rpm == null || speed == null || rpm < 400 -> null
            speed < 2 -> if (rpm < 1100) IDLE else null
            speed < 60 -> TOWN
            else -> ROAD
        }
    }
}

private const val MOST_CHARS = 2_000_000

/** Nothing in [json] is trusted to be there, or to be short. */
fun feedbackOf(json: String): Feedback = try {
    if (json.length > MOST_CHARS) throw IOException("The analysis is too long")
    val all = JSONObject(json)
    if (all.optInt("format") != 1) throw IOException("The analysis needs a newer version of the app")
    Feedback(
        sayOf(all), all.words("title", 80), all.words("text", 400), all.optInt("trips judged"), all.optInt("trips needed"),
        all.optJSONObject("expect")?.let { ranges -> Driving.entries.mapNotNull { how -> ranges.optJSONObject(how.key)?.let { how to TrimRange(it.getDouble("low"), it.getDouble("middle"), it.getDouble("high")) } }.toMap() }.orEmpty(),
        all.optJSONArray("trips").each().take(500).map { trip ->
            TripSaid(
                trip.getString("trip"), sayOf(trip), trip.words("title", 80), trip.words("text", 600), trip.number("inside %")?.toInt(), trip.number("mean gap"),
                trip.optJSONArray("outside").let { list -> (0 until (list?.length() ?: 0)).map { list!!.getJSONArray(it) } }.take(12).map { Outside(it.getDouble(0), it.getDouble(1), it.getString(2) == "high") },
                trip.optJSONArray("parts").each().take(30).mapNotNull { part -> part.number("gap")?.let { PartSaid(part.words("name", 40), it, part.words("unit", 12), part.number("usual"), if (part.isNull("odd")) null else part.optBoolean("odd")) } },
            )
        },
        all.optJSONObject("exam")?.optJSONArray("faults").each().take(20).map { ExamFault(it.words("fault", 40), it.words("unit", 30), it.number("noticed from")) },
    )
} catch (e: JSONException) {
    throw IOException("The analysis cannot be read", e)
}

private fun sayOf(from: JSONObject) = Say.entries.find { it.name.equals(from.optString("level"), ignoreCase = true) } ?: Say.NONE
private fun JSONObject.words(name: String, most: Int) = optString(name).filter { !it.isISOControl() }.take(most)
private fun JSONObject.number(name: String) = optDouble(name).takeUnless { it.isNaN() || isNull(name) }
private fun JSONArray?.each(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** SIMULATED, for the demo. The same story as in [demoTrips]: four trips on one tank of gas stand out, the trips after it do not. */
fun demoFeedback(): Feedback {
    val gaps = listOf(.4, -.6, .2, .9, 5.8, 6.4, 6.1, 5.5, .6, -.3, .5, .2)
    return Feedback(
        Say.OK, "Fuel trim is back to usual", "SIMULATED: fuel trim ran about 6 points above what the model expects on 4 trips in a row, right after a fill-up. Since the next fill-up it is as expected.", 24, 20,
        mapOf(Driving.IDLE to TrimRange(-5.0, .5, 6.0), Driving.TOWN to TrimRange(-7.0, .8, 8.0), Driving.ROAD to TrimRange(-6.0, 1.0, 7.0)),
        gaps.reversed().mapIndexed { i, gap ->
            if (gap > 5) TripSaid(
                "demo-$i", Say.LOOK, "Something changed", "Your fuel trim was +7%. Expected for this drive: -5 to +6%. Inside for 71% of the time. The rest was as on your other trips.", 71, gap,
                listOf(Outside(62.0, 88.0, true)), listOf(PartSaid("Air past the throttle", .5, "g/s", .4, false), PartSaid("Fuel pressure", -.8, "%", -1.0, false), PartSaid("Converter slip", 1.0, "rpm", 1.1, false)),
            )
            else TripSaid("demo-$i", Say.OK, "As expected", "", 90, gap)
        },
        listOf(ExamFault("Vacuum leak", "mm hole", 3.0), ExamFault("Weak fuel supply", "% less pressure", 15.0), ExamFault("Boost leak", "% of the boost", 20.0), ExamFault("Slipping converter", "rpm", null)),
    )
}
