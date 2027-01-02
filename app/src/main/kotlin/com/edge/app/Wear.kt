package com.edge.app

/** Parts whose wear shows in the readings. [first]: what can give the same signs without the part being worn. */
enum class WearPart(val title: String, internal val metrics: List<Metric>, internal val topic: EcoTopic?, val shows: String, val first: String) {
    PLUGS("Spark plugs and coils", listOf(Metric.MISFIRE_RATE, Metric.MISSES), EcoTopic.MISFIRES, "Worn plugs and tired coils miss more often.", "Coolant in a cylinder and an injector do it too."),
    TURBO("Turbo and charge pipes", listOf(Metric.BOOST_RISE), EcoTopic.BOOST, "A worn turbo or a leaking pipe needs longer to build boost.", "Check pipes and clamps before the turbo."),
    PUMP("High-pressure fuel pump", listOf(Metric.RAIL_SHORT), EcoTopic.RAIL, "A worn pump stays further under the pressure the engine asks for.", "A weak pump in the tank and an almost empty tank do it too."),
    INJECTORS("Injectors and air leaks", listOf(Metric.IDLE_TRIM, Metric.CRUISE_TRIM), null, "The engine has to correct its fuel more.", "One tank of poor gas does it too. Then it goes back by itself."),
    COOLING("Cooling system", listOf(Metric.COOLANT_TOP, Metric.WARM_UP), EcoTopic.HEAT, "A weak water pump or thermostat makes it run hotter or warm up later.", "Hot days, cold days and a low coolant level do it too. The level itself is not told."),
    TRANSMISSION("Transmission", listOf(Metric.TURNS, Metric.TRANS_TOP), EcoTopic.TRANSMISSION, "Worn clutches or a worn converter slip more and run hotter.", "Old fluid, long climbs and worn tires do it too."),
    BATTERY("Battery", listOf(Metric.KEY_VOLTS), EcoTopic.BATTERY, "An aging battery holds less voltage while the engine is off.", "Cold and short trips do it too."),
    ALTERNATOR("Alternator and belt", listOf(Metric.VOLTS), null, "A weak alternator or a slipping belt charges with less voltage.", "The car also lowers it on purpose to save fuel."),
}

/**
 * How far the readings of a part have moved from the car's own first trips. [share] is 0 for no change, a half where a change begins to count,
 * 1 at twice that. Null while there are too few trips. It is a sign of wear, never a measure of the life that is left.
 */
class PartWear(val part: WearPart, val share: Float?, val level: Level, val words: String, val text: String)

private const val COUNTS = .5f

/** The most a reading can say that moved but is still usual for the car. */
private const val STILL_USUAL = .2f

/** The parts this car tells something about, the most worn first. [eco] is the EcoBoost check of the same trips: the two must not contradict each other. */
fun wearOf(trends: List<MetricTrend>, eco: List<EcoLine> = emptyList()): List<PartWear> = WearPart.entries.mapNotNull { part ->
    val own = trends.filter { it.metric in part.metrics }
    if (own.isEmpty()) return@mapNotNull null
    val known = own.mapNotNull { trend -> trend.now?.let { now -> trend to (worseBy(trend.metric, now, trend.before!!) / trend.metric.step / 2).toFloat().coerceIn(0f, if (trend.usualTo != null && now <= trend.usualTo) STILL_USUAL else 1f) } }
    val worst = known.maxByOrNull { it.second }
    val check = part.topic?.let { topic -> eco.firstOrNull { it.topic == topic && it.state < EcoState.FINE } }
    val floor = when (check?.state) { EcoState.LOOK -> 1f; EcoState.WATCH -> COUNTS; else -> 0f }
    if (worst == null && check == null) {
        val most = own.maxOf { it.points.size }
        return@mapNotNull PartWear(part, null, Level.NONE, "Learning", "${if (most == 1) "1 trip" else "$most trips"} so far, a comparison needs $TRIPS_FOR_TREND.")
    }
    val share = worst?.second ?: 0f
    if (check != null && share < floor) return@mapNotNull PartWear(part, floor, if (floor >= 1f) Level.OVER else Level.WATCH, check.state.words, check.text)
    val (trend, _) = worst!!
    fun say(value: Double) = Units.text(trend.metric.unit, value, trend.metric.decimals, signed = trend.metric.upIsWorse == null)
    PartWear(
        part, share, if (share >= 1f) Level.OVER else if (share >= COUNTS) Level.WATCH else Level.NONE,
        if (share >= 1f) "Far from before" else if (share >= COUNTS) "Drifting" else if (share >= COUNTS / 2) "Slight change" else "No change seen",
        "${trend.metric.title.removeSuffix("*")}: now ${say(trend.now!!)}, on the first trips ${say(trend.before!!)}.",
    )
}.sortedByDescending { it.share ?: -1f }

/** One line over all of them. */
fun wearSummary(parts: List<PartWear>): String {
    val moved = parts.count { it.level != Level.NONE }
    return when {
        parts.all { it.share == null } -> "Learning what is normal for your car"
        moved == 0 -> "No part has moved far from your first trips"
        moved == 1 -> "1 part has moved away from your first trips"
        else -> "$moved parts have moved away from your first trips"
    }
}
