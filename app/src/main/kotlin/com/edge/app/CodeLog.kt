package com.edge.app

import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.TroubleCodes
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** One reading of the trouble codes and when it was. */
class CodeReading(val millis: Long?, val codes: TroubleCodes)

/** How a trouble code ended, as far as the readings show it. The app itself cannot clear a code. */
enum class CodeEnd(val words: String, val why: String) {
    THERE("Still there", "It was in the newest reading."),
    ITSELF("Went away by itself", "The car's count since codes were last cleared kept running, so nobody cleared them. The car stopped seeing the fault. It can come back."),
    CLEARED("Codes were cleared", "The car's count since codes were cleared began anew. A scan tool does that, and a disconnected battery can do it too. That alone does not mean it is repaired."),
    UNKNOWN("Gone, not known how", "This car did not tell how long ago codes were cleared, so it could be either."),
}

/** One code from its first reading to the reading in which it was gone. A code that comes back gets a new one with [again]. */
class CodeSpell(val code: String, val kinds: List<String>, val first: Long?, val last: Long?, val times: Int, val end: CodeEnd, val gone: Long?, val again: Boolean)

/** Whether the codes were cleared between two readings, by the two counters the car starts anew at every clearing. Null when it told neither twice. */
internal fun clearedBetween(before: TroubleCodes, after: TroubleCodes): Boolean? {
    val counts = listOf(before.clearedKm to after.clearedKm, before.warmUps to after.warmUps).mapNotNull { (a, b) -> if (a == null || b == null) null else b < a }
    return if (counts.isEmpty()) null else counts.any { it }
}

private fun listsOf(codes: TroubleCodes) = listOf("stored" to codes.stored, "pending" to codes.pending, "permanent" to codes.permanent)

/** The course of every code over [readings], which are in order. Those still there come first, then the newest. */
fun codeSpellsOf(readings: List<CodeReading>): List<CodeSpell> {
    class Open(val code: String, val first: CodeReading, val again: Boolean) {
        val kinds = LinkedHashSet<String>()
        var last = first
        var times = 0
        var cleared: Boolean? = false
    }
    val open = LinkedHashMap<String, Open>()
    val done = ArrayList<CodeSpell>()
    fun close(one: Open, end: CodeEnd, gone: Long?) { done += CodeSpell(one.code, one.kinds.toList(), one.first.millis, one.last.millis, one.times, end, gone, one.again) }
    var before: CodeReading? = null
    for (reading in readings) {
        val lists = listsOf(reading.codes)
        val here = lists.flatMap { (kind, codes) -> codes.orEmpty().map { it to kind } }.groupBy({ it.first }, { it.second })
        val between = before?.let { clearedBetween(it.codes, reading.codes) }
        for (one in open.values.toList()) {
            if (one.code in here) continue
            // Several readings can lie between the last one with it and the one that proves it gone.
            one.cleared = if (one.cleared == true || between == true) true else if (one.cleared == null || between == null) null else false
            // A list that was not given, or not whole, proves nothing.
            val stored = reading.codes.stored
            val told = stored != null && (reading.codes.announced ?: stored.size) <= stored.size && listsOf(one.last.codes).all { (kind, codes) -> one.code !in codes.orEmpty() || lists.first { it.first == kind }.second != null }
            if (!told) continue
            close(one, when (one.cleared) { true -> CodeEnd.CLEARED; false -> CodeEnd.ITSELF; null -> CodeEnd.UNKNOWN }, reading.millis)
            open.remove(one.code)
        }
        for ((code, kinds) in here) {
            val one = open.getOrPut(code) { Open(code, reading, done.any { it.code == code }) }
            one.kinds += kinds
            one.last = reading
            one.times++
            one.cleared = false
        }
        before = reading
    }
    for (one in open.values) close(one, CodeEnd.THERE, null)
    return done.sortedWith(compareByDescending<CodeSpell> { it.end == CodeEnd.THERE }.thenByDescending { it.last ?: 0 })
}

/** All readings kept with the trips of [car], in order. Slow: it opens a file for each trip. */
internal fun codeReadingsOf(trips: List<Trip>, car: CarProfile): List<CodeReading> =
    trips.filter { it.car === car }.sortedBy { it.id.substringAfter("_USB_") }.flatMap { trip -> readingsIn(trip.info, trip.startMillis) }

/** Those of one trip: the last one, and the earlier ones when the codes were read several times. */
internal fun readingsIn(info: File?, start: Long?): List<CodeReading> = try {
    val kept = info?.let { JSONObject(it.readText()).optJSONObject("codes") }
    val before = kept?.optJSONArray("before")
    val all = List(before?.length() ?: 0) { before!!.getJSONObject(it) } + listOfNotNull(kept)
    all.mapNotNull { one ->
        val at = if (one.has("t") && !one.isNull("t")) one.getDouble("t") else 0.0
        codesIn(one)?.takeIf { it.stored != null || it.pending != null || it.permanent != null }?.let { CodeReading(start?.plus((at * 1000).toLong()), it) }
    }
} catch (ignored: IOException) {
    emptyList()
} catch (ignored: JSONException) {
    emptyList()
}

/** [kept] and the reading on the screen, which is not with a finished trip yet or is there already. */
internal fun withNewest(kept: List<CodeReading>, codes: TroubleCodes?, millis: Long): List<CodeReading> {
    if (codes == null || codes.stored == null && codes.pending == null && codes.permanent == null) return kept
    return if (kept.any { it.millis != null && it.millis > millis - SAME_MS }) kept else kept + CodeReading(millis, codes)
}

private const val SAME_MS = 60_000L

private const val DAY_MS = 24 * 3600_000L

/** SIMULATED: readings of the codes over half a year, one for each way a code can end. The newest is the one the demo reads itself. */
internal fun demoReadings(now: Long, car: CarProfile = Cars.EDGE): List<CodeReading> {
    fun read(days: Int, km: Int?, stored: List<String> = emptyList(), pending: List<String> = emptyList()) =
        CodeReading(now - days * DAY_MS, TroubleCodes(stored.isNotEmpty(), stored.size, stored, pending, emptyList(), km))
    return listOf(
        read(170, null, pending = listOf("P0562")),
        read(160, null),
        read(120, 5200, pending = listOf(if (car.ecoBoost) "P0302" else "P0300")),
        read(112, 5610),
        read(64, 7900, stored = listOf("P0171"), pending = listOf("P0171")),
        read(61, 8040, stored = listOf("P0171")),
        read(52, 40),
        read(20, 380, pending = listOf("P0456")),
        read(13, 560),
    )
}
