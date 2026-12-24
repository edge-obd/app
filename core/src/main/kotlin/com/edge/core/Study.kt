package com.edge.core

import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * Turns a finished trip into two files made for learning from many trips:
 *   <trip>.study.json    what was read, where it belongs in the car, conditions, events, how readings move together, facts
 *   <trip>.vectors.csv   one row of numbers for each stretch of up to 20 s under one condition, always the same columns
 * The CSV of the trip stays the truth. Both can be made again from it at any time. How and why: DATA.md.
 */

/** Raise it when the numbers mean something else than before. Trips studied with an older one are studied again. */
const val STUDY = 1

/** PULL: throttle open and gaining speed. CLIMB: the same at a steady speed, so a hill, a load or a fast road. DRIVE: everything between. */
internal enum class Condition { OFF, IDLE, PULL, CLIMB, COAST, CRUISE, DRIVE, UNKNOWN }

/** The moments a reading was really read, and what it was. */
internal class Series(var times: DoubleArray = DoubleArray(64), var values: DoubleArray = DoubleArray(64)) {
    var size = 0
        private set

    fun add(time: Double, value: Double) {
        if (size == times.size) {
            times = times.copyOf(size * 2)
            values = values.copyOf(size * 2)
        }
        times[size] = time
        values[size++] = value
    }

    /** The first one at or after [time]. */
    fun from(time: Double): Int {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) / 2
            if (times[mid] < time) low = mid + 1 else high = mid
        }
        return low
    }

    /** The latest one at [time], unless it is older than [age] by then. */
    fun last(time: Double, age: Double): Double? {
        val i = from(time + 1e-6) - 1
        return if (i >= 0 && time - times[i] <= age) values[i] else null
    }

    /** On the straight line between the readings around [time], when those are at most [gap] apart. */
    fun at(time: Double, gap: Double): Double? {
        val i = from(time)
        if (i < size && times[i] == time) return values[i]
        if (i == 0 || i == size || times[i] - times[i - 1] > gap) return null
        return values[i - 1] + (values[i] - values[i - 1]) * (time - times[i - 1]) / (times[i] - times[i - 1])
    }

    /** Seconds between readings, the middle value. */
    val pace: Double? by lazy { if (size < 3) null else DoubleArray(size - 1) { times[it + 1] - times[it] }.also { it.sort() }[(size - 1) / 2] }
}

/** Numbers over some readings. Each counts for the time it stands for, so reading faster for a while does not shift the average. */
internal class Sum {
    var points = 0
        private set
    var seconds = 0.0
        private set
    private var sum = 0.0
    private var squares = 0.0
    private var timeSum = 0.0
    private var timeSquares = 0.0
    private var both = 0.0
    private var base = 0.0
    private var first = 0.0
    var low = Double.POSITIVE_INFINITY
        private set
    var high = Double.NEGATIVE_INFINITY
        private set

    fun add(time: Double, value: Double, weight: Double) {
        if (points == 0) {
            first = time
            base = value // Counted from the first one, so that large numbers lose no digits.
        }
        points++
        val v = value - base
        val t = time - first
        seconds += weight
        sum += v * weight
        squares += v * v * weight
        timeSum += t * weight
        timeSquares += t * t * weight
        both += t * v * weight
        low = min(low, value)
        high = max(high, value)
    }

    val mean get() = base + sum / seconds
    val spread get() = sqrt(max(0.0, squares / seconds - (sum / seconds) * (sum / seconds)))

    /** Change per second, along the best straight line. */
    val slope: Double? get() {
        val across = timeSquares / seconds - (timeSum / seconds) * (timeSum / seconds)
        return if (points >= 3 && across > .05) (both / seconds - timeSum / seconds * sum / seconds) / across else null
    }
}

/** How closely two rows of numbers move together: 1 the same way, -1 opposite, 0 not at all. And how far one goes for each step of the other. */
internal class Together {
    var points = 0
        private set
    private var x = 0.0
    private var y = 0.0
    private var xx = 0.0
    private var yy = 0.0
    private var xy = 0.0

    fun add(a: Double, b: Double) {
        points++
        x += a; y += b; xx += a * a; yy += b * b; xy += a * b
    }

    private val across get() = xx - x * x / points
    private val up get() = yy - y * y / points
    val match: Double? get() = if (points < 5 || across < 1e-9 || up < 1e-9) null else ((xy - x * y / points) / sqrt(across * up)).coerceIn(-1.0, 1.0)
    val gain: Double? get() = if (points < 5 || across < 1e-9) null else (xy - x * y / points) / across
}

internal class Window(val start: Double, val end: Double, val condition: Condition)

internal class Study(csv: File, private val info: Map<String, Any?>, private val car: CarProfile) {
    private val headers: List<String>
    private val all = LinkedHashMap<String, Series>() // By bare name, in the order of the file.
    private val end: Double

    init {
        val rows = csv.bufferedReader()
        rows.use { reader ->
            val head = reader.readLine()?.split(",") ?: throw IOException("The trip is empty.")
            val mask = head.indexOf(FRESH_HEADER)
            headers = head.drop(1).filter { it != FRESH_HEADER }
            val series = headers.map { all.getOrPut(bare(it)) { Series() } }
            var last = 0.0
            while (true) {
                val cells = (reader.readLine() ?: break).split(",")
                if (cells.size != head.size) continue // Cut off in the middle.
                val time = cells[0].toDoubleOrNull() ?: continue
                if (time < last) continue
                last = time
                val fresh = if (mask > 0) cells[mask].toBigIntegerOrNull() ?: continue else null
                for (i in series.indices) {
                    // Without a mask every number counts as read at that moment.
                    if (fresh != null && !fresh.testBit(i)) continue
                    cells[i + 1].toDoubleOrNull()?.takeIf { it.isFinite() }?.let { series[i].add(time, it) }
                }
            }
            end = last
        }
        for (made in DERIVED) {
            val parts = made.from.map { all[it] ?: Series() }
            // At each reading of the one that is read least, so no moment counts twice.
            val lead = parts.minBy { it.size }
            if (lead.size == 0) continue
            val series = Series()
            for (i in 0 until lead.size) {
                val time = lead.times[i]
                val inputs = parts.map { it.last(time, made.apart) ?: it.next(time, made.apart) }
                if (inputs.all { it != null }) made.work(inputs.filterNotNull())?.let { series.add(time, it) }
            }
            if (series.size > 0) all[made.name] = series
        }
        for (pair in RELATED.filter { it.gap }) {
            val leader = all[pair.leader] ?: continue
            val follower = all[pair.follower] ?: continue
            val series = Series()
            // Only when both were read together. An old target says nothing about a new value.
            for (i in 0 until follower.size) leader.near(follower.times[i], TOGETHER_S)?.let { series.add(follower.times[i], follower.values[i] - it) }
            if (series.size > 0) all[gapName(pair)] = series
        }
    }

    private fun Series.next(time: Double, within: Double): Double? = from(time).let { if (it < size && times[it] - time <= within) values[it] else null }
    private fun Series.near(time: Double, within: Double): Double? {
        val i = from(time)
        val after = if (i < size) times[i] - time else 9e9
        val before = if (i > 0) time - times[i - 1] else 9e9
        return if (min(after, before) > within) null else if (after <= before) values[i] else values[i - 1]
    }

    private fun gapName(pair: Related) = pair.leader + ">" + pair.follower
    private fun now(name: String, time: Double, age: Double = 3.0) = all[name]?.last(time, age)

    // ---- conditions ----------------------------------------------------------------------------

    private val pedalRest: Double? = all["ACCEL_PEDAL"]?.let { s -> (0 until s.size).minOfOrNull { s.values[it] } }

    private fun raw(time: Double): Condition {
        val rpm = now("RPM", time) ?: return Condition.UNKNOWN
        if (rpm <= 0) return Condition.OFF
        val speed = now("VSS", time, 6.0) ?: return Condition.UNKNOWN
        if (speed < 2) return Condition.IDLE
        val pressure = now("MAP", time)
        val load = now("LOAD", time)
        val open = pressure?.let { it >= .95 * (now("BARO", time, 90.0) ?: 100.0) } ?: ((load ?: 0.0) >= 75)
        val before = now("VSS", time - 3, 6.0)
        val after = now("VSS", min(end, time + 3), 6.0)
        val steady = speed >= 50 && before != null && after != null && abs(after - before) < 5
        if (open && speed >= 5) return if (steady) Condition.CLIMB else Condition.PULL
        val pedal = now("ACCEL_PEDAL", time, 2.0)
        val off = if (pedal != null && pedalRest != null) pedal < pedalRest + 1.5 else (load ?: 100.0) < 20
        if (off && speed > 10) return Condition.COAST
        return if (steady) Condition.CRUISE else Condition.DRIVE
    }

    /** Stretches of one condition. Shorter ones than [SHORTEST_S] belong to the one before. */
    private val stretches: List<Window> = ArrayList<Window>().apply {
        val steps = (end / GRID_S).toInt()
        var from = 0.0
        var held = raw(0.0)
        var next = held
        var since = 0.0
        for (k in 1..steps) {
            val time = k * GRID_S
            val seen = raw(time)
            if (seen != next) {
                next = seen
                since = time
            }
            if (next != held && time - since >= SHORTEST_S) {
                if (since > from) add(Window(from, since, held))
                from = since
                held = next
            }
        }
        if (end > from) add(Window(from, end, held))
    }

    private fun conditionAt(time: Double): Condition {
        var low = 0
        var high = stretches.size - 1
        while (low < high) {
            val mid = (low + high) / 2
            if (stretches[mid].end <= time) low = mid + 1 else high = mid
        }
        return stretches.getOrNull(low)?.condition ?: Condition.UNKNOWN
    }

    private fun warm(time: Double): Boolean = (now("ECT", time, 60.0) ?: 0.0) >= WARM

    val windows: List<Window> = stretches.flatMap { s ->
        val parts = max(1, kotlin.math.ceil((s.end - s.start) / WINDOW_S - .25).toInt())
        val length = (s.end - s.start) / parts
        List(parts) { Window(s.start + it * length, s.start + (it + 1) * length, s.condition) }
    }

    // ---- averages ------------------------------------------------------------------------------

    /** Each reading counts from half way to the one before until half way to the next, inside the stretch and never for long. */
    private fun sum(series: Series, from: Double, to: Double, into: Sum = Sum(), fits: (Double) -> Boolean = { true }): Sum {
        val cap = max(1.0, 2.5 * (series.pace ?: 1.0))
        var i = series.from(from)
        while (i < series.size && series.times[i] < to) {
            val time = series.times[i]
            if (fits(time)) {
                val before = if (i > 0) (time + series.times[i - 1]) / 2 else time
                val after = if (i + 1 < series.size) (time + series.times[i + 1]) / 2 else time
                val weight = min(cap, min(to, after) - max(from, before))
                into.add(time, series.values[i], max(weight, .02))
            }
            i++
        }
        return into
    }

    private fun kind(name: String): Kind {
        val header = headers.firstOrNull { bare(it) == name } ?: return Kind.VALUE
        return when {
            header.endsWith("(count)") -> Kind.COUNT
            header.endsWith("(code)") -> Kind.CODE
            else -> Kind.VALUE
        }
    }

    private enum class Kind(val parts: List<String>) {
        VALUE(listOf("mean", "low", "high", "spread", "slope", "jump")),
        COUNT(listOf("added")),
        CODE(listOf("most", "changes")),
    }

    private val fast = RELATED.filter { it.step <= 1.0 && it.leader in all && it.follower in all }
    val columns: List<String> = listOf("start_s", "end_s", "condition", "warm") +
        all.keys.flatMap { name -> kind(name).parts.map { "$name|$it" } } + fast.map { "${gapName(it)}|match" }

    private fun row(w: Window): List<String> {
        val out = ArrayList<String>(columns.size)
        out += listOf(short(w.start), short(w.end), w.condition.name.lowercase(), if (warm(w.end)) "1" else "0")
        for ((name, series) in all) {
            val from = series.from(w.start)
            val to = series.from(w.end)
            when (kind(name)) {
                Kind.VALUE -> {
                    val s = if (to > from) sum(series, w.start, w.end) else null
                    // The largest change between two readings, for each second. A blank is never filled: it was not read.
                    var jump: Double? = null
                    for (i in from + 1 until to) {
                        val step = (series.values[i] - series.values[i - 1]) / max(.25, series.times[i] - series.times[i - 1])
                        if (jump == null || abs(step) > abs(jump)) jump = step
                    }
                    out += listOf(short(s?.mean), short(s?.low), short(s?.high), short(s?.spread), short(s?.slope), short(jump))
                }
                Kind.COUNT -> out += if (to > from) short(added(series, from, to)) else ""
                Kind.CODE -> {
                    val seen = (from until to).map { series.values[it] }
                    out += short(seen.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key)
                    out += if (seen.isEmpty()) "" else seen.zipWithNext().count { (a, b) -> a != b }.toString()
                }
            }
        }
        for (pair in fast) out += short(together(pair, 0.0, w.start, w.end).takeIf { it.points >= 12 }?.match)
        return out
    }

    /** A counter that starts again at zero, or runs round, has not gone back. */
    private fun added(series: Series, from: Int, to: Int): Double {
        var total = 0.0
        for (i in max(1, from) until to) total += max(0.0, series.values[i] - series.values[i - 1])
        return total
    }

    // ---- moving together -----------------------------------------------------------------------

    private fun together(pair: Related, lag: Double, from: Double, to: Double, into: Together = Together(), fits: (Double) -> Boolean = { true }): Together {
        val a = all.getValue(pair.leader)
        val b = all.getValue(pair.follower)
        val gap = max(GAP_STEPS * pair.step, 2.5)
        val every = pair.step / 4
        var time = from
        while (time + pair.step + lag <= to) {
            if (fits(time)) {
                val a0 = a.at(time, gap)
                val a1 = a.at(time + pair.step, gap)
                val b0 = b.at(time + lag, gap)
                val b1 = b.at(time + pair.step + lag, gap)
                if (a0 != null && a1 != null && b0 != null && b1 != null) into.add(a1 - a0, b1 - b0)
            }
            time += every
        }
        return into
    }

    private fun relation(pair: Related, only: Condition?): Map<String, Any?>? {
        fun at(lag: Double): Together {
            val into = Together()
            // Within one condition only, so that a change from one to another is not taken for a connection.
            if (only == null) together(pair, lag, 0.0, end, into) { conditionAt(it) !in setOf(Condition.OFF, Condition.UNKNOWN) }
            else for (s in stretches) if (s.condition == only) together(pair, lag, s.start, s.end, into)
            return into
        }
        val tries = (0..6).map { it * pair.step / 2 }.map { it to at(it) }.filter { it.second.match != null }
        // Four looks in each step, so four of them count as one. Fewer than 15 real ones prove nothing.
        val enough = tries.filter { it.second.points >= 60 }
        val closest = enough.maxByOrNull { abs(it.second.match!!) } ?: return null
        // Out of seven delays one always fits best by chance. Only a clear match may name a delay.
        val clear = abs(closest.second.match!!) >= CLEAR
        val (lag, best) = if (clear) closest else enough.first()
        return linkedMapOf(
            "from" to pair.leader, "to" to pair.follower, "place" to pair.place, "about" to pair.why,
            "during" to (only?.name?.lowercase() ?: "engine on"), "step_s" to pair.step,
            "match" to round(best.match), "lag_s" to if (clear) round(lag) else null, "gain" to round(best.gain),
            "match_without_lag" to round(tries.firstOrNull { it.first == 0.0 }?.second?.match), "comparisons" to best.points / 4,
        )
    }

    // ---- events --------------------------------------------------------------------------------

    private val events = ArrayList<LinkedHashMap<String, Any?>>()

    private fun event(at: Double, what: String, places: List<String>, seconds: Double? = null, vararg values: Pair<String, Double?>) {
        val around = linkedMapOf<String, Any?>("condition" to conditionAt(at).name.lowercase())
        for (name in listOf("VSS", "RPM", "MAP", "ECT", "AAT")) now(name, at, 90.0.takeIf { name == "AAT" } ?: 10.0)?.let { around[name] = round(it) }
        events += linkedMapOf<String, Any?>("at" to round(at), "what" to what, "places" to places).apply {
            if (seconds != null) put("seconds", round(seconds))
            val known = values.filter { it.second != null }
            if (known.isNotEmpty()) put("values", known.associate { it.first to round(it.second) })
            put("around", around)
        }
    }

    /** Calls [found] for each time [fits] holds without a break for at least [least] seconds and 3 readings. */
    private fun runs(series: Series?, least: Double, fits: (Double, Double) -> Boolean, found: (Double, Double, Double) -> Unit) {
        series ?: return
        var since: Double? = null
        var worst = 0.0
        var points = 0
        fun close(at: Double) {
            since?.let { if (at - it >= least && points >= 3) found(it, at, worst) }
            since = null
            points = 0
        }
        for (i in 0 until series.size) {
            val time = series.times[i]
            if (i > 0 && time - series.times[i - 1] > max(3.0, 3 * (series.pace ?: 1.0))) close(series.times[i - 1])
            if (fits(time, series.values[i])) {
                if (since == null) {
                    since = time
                    worst = series.values[i]
                }
                points++
                if (abs(series.values[i]) > abs(worst)) worst = series.values[i]
            } else close(time)
        }
        if (series.size > 0) close(series.times[series.size - 1])
    }

    private fun changes(name: String, step: Double, found: (time: Double, before: Double, after: Double) -> Unit) {
        val series = all[name] ?: return
        var held: Double? = null
        for (i in 0 until series.size) {
            val value = series.values[i]
            if (held == null) held = value
            if (abs(value - held) >= step) {
                found(series.times[i], held, value)
                held = value
            }
        }
    }

    private fun findEvents() {
        all["RPM"]?.let { rpm ->
            for (i in 1 until rpm.size) {
                if (rpm.values[i - 1] <= 0 && rpm.values[i] > 0) event(rpm.times[i], "engine starts", listOf("engine", "electrical"), null, "coolant" to now("ECT", rpm.times[i], 60.0), "voltage" to now("VPWR", rpm.times[i], 10.0))
                if (rpm.values[i - 1] > 0 && rpm.values[i] <= 0) event(rpm.times[i], "engine stops", listOf("engine"))
            }
        }
        all["ECT"]?.let { ect ->
            if (ect.size > 0 && ect.values[0] < WARM) (0 until ect.size).firstOrNull { ect.values[it] >= WARM }?.let {
                val minutes = (ect.times[it] - ect.times[0]) / 60
                event(ect.times[it], "engine warm", listOf("cooling"), null, "from" to ect.values[0], "K_per_min" to if (minutes > .5) (ect.values[it] - ect.values[0]) / minutes else null)
            }
        }
        for (s in stretches.filter { it.condition == Condition.PULL }) {
            fun peak(name: String) = all[name]?.let { series -> (series.from(s.start) until series.from(s.end)).maxOfOrNull { series.values[it] } }
            fun before(name: String) = now(name, s.start, 12.0)
            val after = all["CHT2"]?.let { c -> (c.from(s.start) until c.from(s.end + 20)).maxOfOrNull { c.values[it] } }
            event(s.start, "pull", listOf("engine", "turbo", "high_fuel"), s.end - s.start, "boost" to peak("BOOST"), "rpm" to peak("RPM"), "rail" to peak("FRP"),
                "head_rise" to before("CHT2")?.let { b -> after?.minus(b) }, "charge_rise" to before("CHARGETEMP")?.let { b -> peak("CHARGETEMP")?.minus(b) })
        }
        val working = { time: Double -> conditionAt(time).let { it == Condition.PULL || it == Condition.CLIMB } }
        runs(all["TCBP_DSD>TCBP"], 1.0, { t, v -> v < -15 && working(t) }) { from, to, worst -> event(from, "boost below target", listOf("turbo"), to - from, "worst" to worst) }
        runs(all["FRP_DSD>FRP"], 1.0, { t, v -> v < -.12 * (now("FRP_DSD", t) ?: 1e9) }) { from, to, worst -> event(from, "rail pressure below target", listOf("high_fuel", "low_fuel"), to - from, "worst" to worst) }
        runs(all["LPFP_DSD>LPFP_ACT"], 2.0, { _, v -> v < -60 }) { from, to, worst -> event(from, "tank pump below target", listOf("low_fuel"), to - from, "worst" to worst) }
        runs(all["SLIP_DSD>TC_SLIPACT"], 2.0, { t, v -> v > 100 && (now("SLIP_DSD", t, 1.0) ?: 999.0) < 100 && (now("VSS", t) ?: 0.0) > 20 }) { from, to, worst ->
            event(from, "converter slips while it should hold", listOf("converter"), to - from, "worst" to worst)
        }
        runs(all["TRIM"], 5.0, { t, v -> abs(v) > 12 && warm(t) && now("FUEL_SYS", t, 10.0).let { it == null || it == 2.0 } }) { from, to, worst -> event(from, "large fuel correction", listOf("mixture"), to - from, "worst" to worst) }
        // The gear code follows the shifts, but which code is which gear is not known for sure.
        changes("GEARCODE", 1.0) { t, a, b -> if ((now("VSS", t) ?: 0.0) > 5) event(t, "gear changes", listOf("transmission"), null, "from" to a, "to" to b) }
        all["SLIP_DSD"]?.let { asked ->
            for (i in 1 until asked.size) {
                val was = asked.values[i - 1] < 100
                val holds = asked.values[i] < 100
                if (was != holds && (now("VSS", asked.times[i]) ?: 0.0) > 5) event(asked.times[i], if (holds) "converter told to hold" else "converter released", listOf("converter"))
            }
        }
        changes("SHUTTER", 25.0) { t, a, b -> event(t, "grille shutter moves", listOf("cooling"), null, "from" to a, "to" to b) }
        changes("ACON", 1.0) { t, a, b -> event(t, if (b > a) "air conditioning on" else "air conditioning off", listOf("climate", "engine")) }
        changes("MISSES", 1.0) { t, a, b -> if (b > a) event(t, "misfire counted", listOf("ignition", "engine"), null, "added" to b - a) }
        for (n in 1..4) changes("KNOCK_CYL$n", 1.0) { t, a, b -> if (b > a) event(t, "knock counted, cylinder $n", listOf("ignition", "head"), null, "added" to b - a, "spark" to now("SPARKADV", t)) }
        events.sortBy { it["at"].toString().toDouble() }
    }

    // ---- facts ---------------------------------------------------------------------------------

    /** When the engine first ran. */
    private val started: Double by lazy { all["RPM"]?.let { s -> (0 until s.size).firstOrNull { s.values[it] > 0 }?.let { s.times[it] } } ?: 0.0 }

    /** What the counters gained, with the engine's turns, so that long and short trips can be compared. */
    private fun counted(): Map<String, Any?> = linkedMapOf<String, Any?>(
        "engine_turns" to all["RPM"]?.let { rpm -> round(sum(rpm, 0.0, end).let { if (it.points == 0) null else it.mean * it.seconds / 60 }) },
    ).apply { for ((name, series) in all) if (kind(name) == Kind.COUNT && series.size > 0) put(name, round(added(series, 0, series.size))) }

    private fun facts(): List<Map<String, Any?>> = FACTS.mapNotNull { fact ->
        val series = all[fact.reading] ?: return@mapNotNull null
        val sum = Sum()
        for (s in stretches) if (s.condition in fact.during) sum(series, s.start, s.end, sum) { t -> (!fact.warm || warm(t)) && t >= started + fact.after && (fact.rpm == null || (now("RPM", t) ?: 0.0) in fact.rpm) }
        if (sum.points < fact.points) return@mapNotNull null
        val value = if (fact.take == Take.MEAN) sum.mean else sum.spread
        linkedMapOf(
            "name" to fact.name, "value" to round(value), "take" to fact.take.name.lowercase(), "spread" to round(sum.spread), "reading" to fact.reading, "unit" to unit(fact.reading),
            "places" to fact.places, "during" to fact.during.map { it.name.lowercase() }, "readings" to sum.points, "seconds" to round(sum.seconds),
            "worse_when_it_goes" to fact.worse, "may_mean" to fact.mayMean,
        )
    }

    private fun unit(name: String): String = if (name == "RPM") "rpm" else headers.firstOrNull { bare(it) == name }?.substringAfter(" (", "")?.removeSuffix(")")
        ?: DERIVED.firstOrNull { it.name == name }?.unit ?: name.substringAfter('>', "").let { if (it.isEmpty()) "" else unit(it) }

    // ---- the two files -------------------------------------------------------------------------

    fun tags(trip: String): Map<String, Any?> {
        findEvents()
        val told = (info["sensors"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().associateBy { it["header"].toString() }
        val lasts = Condition.entries.associateWith { c -> stretches.filter { it.condition == c }.sumOf { it.end - it.start } }.filterValues { it > 0 }
        val relations = RELATED.filter { it.leader in all && it.follower in all }.flatMap { pair ->
            listOfNotNull(relation(pair, null)) + if (pair.step > 1) emptyList() else listOf(Condition.IDLE, Condition.PULL, Condition.CLIMB, Condition.CRUISE).mapNotNull { relation(pair, it) }
        }
        return linkedMapOf(
            "study" to STUDY, "trip" to trip, "car" to car.id, "logger" to info["logger"], "adapter" to info["adapter"],
            "start_utc" to info["start_utc"], "clock_ok" to info["clock_ok"], "seconds" to round(end), "simulated" to (info["simulated"] ?: false),
            "conditions_s" to lasts.entries.associate { it.key.name.lowercase() to round(it.value) },
            "context" to linkedMapOf(
                "coolant_at_start" to round(all["ECT"]?.takeIf { it.size > 0 }?.values?.get(0)), "outside_mean" to round(all["AAT"]?.takeIf { it.size > 0 }?.let { sum(it, 0.0, end).mean }),
                "barometer_mean" to round(all["BARO"]?.takeIf { it.size > 0 }?.let { sum(it, 0.0, end).mean }), "odometer_km" to round(all["ODO"]?.takeIf { it.size > 0 }?.let { it.values[it.size - 1] }),
            ),
            "places" to PLACES,
            "sensors" to headers.map { header ->
                val series = all.getValue(bare(header))
                val told = told[header]
                linkedMapOf(
                    "name" to bare(header), "header" to header, "unit" to unit(bare(header)), "label" to told?.get("name"), "place" to placeOf(header), "kind" to kind(bare(header)).name.lowercase(),
                    "id" to told?.get("id"), "asked_every_s" to told?.get("every"), "came_every_s" to round(series.pace), "readings" to series.size, "checked_on_this_car" to told?.get("checked"),
                    "target_for" to RELATED.firstOrNull { it.gap && it.leader == bare(header) }?.follower,
                )
            },
            "calculated" to DERIVED.filter { it.name in all }.map { linkedMapOf("name" to it.name, "unit" to it.unit, "place" to it.place, "how" to it.how) } +
                RELATED.filter { it.gap && gapName(it) in all }.map { linkedMapOf("name" to gapName(it), "unit" to unit(it.follower), "place" to it.place, "how" to "${it.follower} - ${it.leader}, read within $TOGETHER_S s") },
            "counted" to counted(),
            "facts" to facts(),
            "facts_note" to "What a change may mean is a rule of thumb to look closer. It is not a finding.",
            "relations" to relations,
            "events" to events,
            "vectors" to linkedMapOf(
                "file" to "$trip.vectors.csv", "rows" to windows.size, "columns" to columns.size,
                "note" to "One row for each stretch of up to 20 s under one condition. Averages are weighted by time. Blank: not read. slope and jump are per second, match is from -1 to 1.",
            ),
        )
    }

    fun writeVectors(out: Appendable) {
        out.append(columns.joinToString(",")).append("\n")
        for (w in windows) out.append(row(w).joinToString(",")).append("\n")
    }

    private fun round(value: Double?): BigDecimal? = value?.takeIf { it.isFinite() }?.let { BigDecimal(it).round(MathContext(5)).stripTrailingZeros().let { n -> if (n.scale() < 0) n.setScale(0) else n } }
    private fun short(value: Double?): String = round(value)?.toPlainString() ?: ""

    internal fun stretchList() = stretches

    private companion object {
        const val FRESH_HEADER = "FRESHMASK (bits)"
        const val GRID_S = .5
        const val SHORTEST_S = 2.0
        const val WINDOW_S = 20.0
        const val TOGETHER_S = .5
        const val GAP_STEPS = 2.0
        const val WARM = 70.0
        const val CLEAR = .5
    }
}

/** The files a trip is studied into. They stand next to it. */
fun studyFiles(csv: File): List<File> = csv.path.removeSuffix(".csv").let { listOf(File("$it.study.json"), File("$it.vectors.csv")) }

private val oneAtATime = Any()

/** Studies a finished trip unless that has been done. Slow: not for the main thread. The trip itself is only read. */
fun studyTrip(csv: File): List<File> = synchronized(oneAtATime) {
    val (tags, vectors) = studyFiles(csv)
    val done = if (tags.isFile && vectors.isFile) (readJson(tags)["study"] as? BigDecimal)?.toInt() else null
    if (done == STUDY) return@synchronized listOf(tags, vectors)
    val trip = csv.name.removeSuffix(".csv")
    val study = Study(csv, readJson(File(csv.parentFile, "$trip.json")), Cars.ofFile(csv.name))
    val part = File(vectors.path + ".tmp")
    part.bufferedWriter().use { study.writeVectors(it) }
    vectors.delete()
    if (!part.renameTo(vectors)) throw IOException("Could not save the vectors.")
    writeJson(tags, study.tags(trip), Storage()) // Last, so that it is only there when all is.
    listOf(tags, vectors)
}
