package com.edge.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/*
 * Waits for the car, records each trip, and finishes trips that were cut short.
 * Port of the recording parts of an earlier recorder for the Raspberry Pi. What only a Pi needs is left out:
 * napping, the power file, the web page and guessing the date (a phone has a real clock).
 */

fun createEngine(
    folder: File,
    opener: LinkOpener,
    settings: EngineSettings,
    onState: (LiveState) -> Unit,
): DriveEngine = Engine(folder, opener, settings, onState, RealPace(), Storage())

/** Finishes trips that were cut short. Not while an engine is using this folder. */
fun recoverTrips(folder: File) = recoverPartials(folder, Storage())

private const val LOGGER = "android 0.10.0"
private const val MIN_ROW_S = .04
private const val GAP_ROW_S = 1.0
private const val SHOW_S = .25 // The screen gets at most 4 updates a second.
private const val SYNC_S = 5.0
private const val FORD_PER_ROW = 3
private const val EMPTY_LIMIT = 10
private const val BATTERY_AFTER_S = 20.0 // Into the trip, and only while the car stands.
private const val ENGINE_OFF = "engine off"

/** Measured by the adapter at the plug, for cars whose engine computer does not tell its voltage. */
internal val PLUG_VOLTS = Sensor("ATRV", "VBAT (V)", "Voltage at the plug", 5.0, false)
private val STAMP: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

internal class Engine(
    private val folder: File,
    private val opener: LinkOpener,
    private val settings: EngineSettings,
    private val onState: (LiveState) -> Unit,
    private val pace: Pace,
    private val storage: Storage,
) : DriveEngine {
    private var live = LiveState()

    private val lock = Any()
    private var trip: LinkedHashMap<String, Any?>? = null // What goes in the .json. Guarded by lock.
    private var marks = ArrayList<Any?>() // The list inside trip. Guarded by lock.
    private var began = 0.0 // Guarded by lock.

    // Times to ask the car without a voltage reason: a few after the start, then only after a change.
    private var tries = 7

    // A battery charger can hold a high voltage for days. After each miss the next ask comes later.
    internal var chargeTry = 0.0
    internal var chargeMisses = 0
        private set

    private val car = settings.car
    private var way = 0 // The connection that worked last, so a car with an unknown one is searched only once.
    @Volatile private var codesWanted = false

    override fun stop() = pace.stop()

    override fun readCodes() {
        codesWanted = true
    }

    /** Saves to storage before it returns, so do not call it from the screen's own thread. */
    override fun mark(note: String): Boolean {
        synchronized(lock) {
            val current = trip ?: return false
            val mark = linkedMapOf<String, Any?>(
                "t" to rounded(pace.now() - began, 2),
                "note" to note.trim().ifEmpty { "mark" }.take(80),
            )
            marks.add(mark)
            try {
                writeJson(jsonFile(current), current, storage)
            } catch (e: IOException) {
                marks.remove(mark)
                return false
            }
            return true
        }
    }

    private fun jsonFile(current: Map<String, Any?>) = File(folder, "${current["id"]}.json")

    private fun show(next: LiveState) {
        live = next
        onState(next)
    }

    /** True when there is room for a trip. Nothing is deleted to make room: only the owner deletes trips. */
    private fun spaceOk(): Boolean = storage.freeBytes(folder) >= settings.minFreeBytes

    // ---- waiting -----------------------------------------------------------------------------

    /** Watches battery voltage without waking the car. True means the PCM is worth asking. */
    internal fun waitForCar(first: Boolean): Boolean {
        openAdapter(opener, pace, car).use { adapter ->
            var rest: Double? = null
            while (!pace.stopped) {
                val volts = adapter.voltage()
                val powered = volts != null && volts > 6
                val message = if (powered) "Adapter OK. Waiting for the car." else "Adapter OK. No car connected."
                show(live.copy(phase = Phase.WAITING, message = message, volts = volts, latest = emptyMap()))
                if (!powered) codesFailed("The adapter is not connected to a car.")
                if (volts != null && volts > 6) {
                    if (volts < settings.runVolts - settings.voltStep) { // Not just below: a battery maintainer hovers around it.
                        chargeTry = 0.0
                        chargeMisses = 0
                    }
                    val before = rest
                    val changed = before != null && Math.abs(volts - before) >= settings.voltStep
                    if (changed) tries = 4 // Cranking can swallow the first ask, and not every alternator then shows 13.2 V.
                    if (codesWanted || first || changed || (volts >= settings.runVolts && pace.now() >= chargeTry)) return true
                    rest = if (before == null) volts else .9 * before + .1 * volts
                }
                pace.pause(2.0)
            }
        }
        return false
    }

    override fun run() {
        folder.mkdirs()
        recoverPartials(folder, storage)
        while (!pace.stopped) {
            var asked = false
            try {
                if (!waitForCar(tries > 0)) continue
                asked = true
                if (!spaceOk()) {
                    codesFailed("Phone storage is nearly full.")
                    show(live.copy(phase = Phase.ERROR, message = "Phone storage is nearly full. Not recording."))
                    pace.pause(60.0)
                    continue
                }
                tries--
                recoverPartials(folder, storage) // A trip that could not be closed when the storage was full.
                val engineOff = record()
                recoverPartials(folder, storage) // And one that was still waiting for room when this trip began.
                tries = if (engineOff) 0 else 4 // A loose plug can end a trip while driving.
                // Key on, engine off, on a charger: the high voltage alone is no reason to ask again at once.
                chargeTry = if (engineOff) pace.now() + 900 else 0.0
                chargeMisses = 0
            } catch (e: AdapterError) {
                countChargeMiss(asked)
                codesFailed("The car did not answer. Key on, then try again.")
                show(live.copy(phase = Phase.WAITING, message = e.message.orEmpty(), volts = null, latest = emptyMap(), tripId = null))
                pace.pause(2.0)
            } catch (e: IOException) {
                countChargeMiss(asked)
                codesFailed("The adapter is not there.")
                val absent = e is NoAdapter
                show(
                    live.copy(
                        phase = Phase.NO_ADAPTER,
                        message = if (absent) "Plug the OBDLink into the phone." else if (e is LinkProblem) e.message.orEmpty() else "Adapter or storage problem: ${e.message}",
                        volts = null,
                        latest = emptyMap(),
                        tripId = null,
                    ),
                )
                pace.pause(3.0)
            }
        }
    }

    /** The owner waits for an answer, so a "no" is told too. */
    private fun codesFailed(why: String) {
        if (!codesWanted) return
        codesWanted = false
        show(live.copy(codes = live.codes.copy(busy = false, problem = why)))
    }

    /** Between two rows of a trip. The answer is kept with the trip. */
    private fun codesNow(adapter: Adapter) {
        if (!codesWanted) return
        show(live.copy(codes = live.codes.copy(busy = true, problem = "")))
        val codes = try {
            adapter.readCodes()
        } catch (e: AdapterError) {
            return codesFailed("The car did not answer. Key on, then try again.")
        }
        if (codes == TroubleCodes()) return codesFailed("The car gave no readable answer. Try again.")
        // The codes are shown and kept at once. Should the cable come out during the rest, they are not lost.
        val at = pace.utcMillis()
        show(live.copy(codes = CodeState(true, codes, at)))
        keep(codes)
        val all = adapter.readMore(codes)
        codesWanted = false
        show(live.copy(codes = CodeState(false, all, at)))
        keep(all)
    }

    private var batteryTries = 0
    private var batteryDue = 0.0

    /** Once per trip, and once more a minute later if it did not work. */
    private fun batteryNow(adapter: Adapter) {
        batteryTries--
        batteryDue = pace.now() + 60
        val battery = adapter.readBattery() ?: return
        batteryTries = 0
        keep("battery", linkedMapOf("t" to rounded(pace.now() - began, 2), "days" to battery.days, "charge" to battery.chargePercent))
    }

    private fun keep(codes: TroubleCodes) {
        synchronized(lock) {
            trip ?: return
            keep("codes", linkedMapOf<String, Any?>(
                "t" to rounded(pace.now() - began, 2), "lamp" to codes.lamp, "announced" to codes.announced,
                "stored" to codes.stored, "pending" to codes.pending, "permanent" to codes.permanent, "clearedKm" to codes.clearedKm,
                "lampKm" to codes.lampKm, "warmUps" to codes.warmUps, "checks" to codes.checks,
                "freeze" to codes.freeze?.let { linkedMapOf("code" to it.code, "values" to it.values, "unread" to it.unread) },
                // Raw numbers, six per result: monitor, test, unit, value, lowest, highest allowed.
                "tests" to codes.tests?.let { all -> linkedMapOf("results" to all.results.map { listOf(it.monitor, it.test, it.unit, it.value, it.low, it.high) }, "unread" to all.unread) },
            ))
        }
    }

    private fun keep(name: String, what: Map<String, Any?>) {
        synchronized(lock) {
            val current = trip ?: return
            current[name] = what
            try {
                writeJson(jsonFile(current), current, storage)
            } catch (e: IOException) {
                // Written again when the trip ends.
            }
        }
    }

    /** A miss at key-on or while cranking does not count: the engine is about to run. */
    private fun countChargeMiss(asked: Boolean) {
        if (!asked || (live.volts ?: 0.0) < settings.runVolts) return
        chargeMisses++
        chargeTry = pace.now() + minOf(900, 5 * (1 shl minOf(chargeMisses, 8)))
    }

    // ---- recording ---------------------------------------------------------------------------

    /** One trip. True when it ended because the engine stayed off. */
    internal fun record(): Boolean {
        show(live.copy(phase = Phase.CONNECTING, message = "Asking the car which sensors it has."))
        val ended = openAdapter(opener, pace, car, way).use { adapter ->
            try { recordWith(adapter) } finally { adapter.foundWay?.let { way = it } }
        }
        // Key is on but the engine has stopped. Leave the car alone until something changes.
        if (ended == ENGINE_OFF) show(live.copy(message = "Engine off. Trip saved."))
        return ended == ENGINE_OFF
    }

    private fun recordWith(adapter: Adapter): String {
        adapter.configure()
        adapter.timeoutMs = 3000
        val keys = adapter.supported()
        if (keys.isEmpty()) {
            throw AdapterError(
                "No supported PCM readings. Check ignition and HS-CAN switch. " +
                    "If another scan app was used, unplug the adapter, then reconnect it.",
            )
        }
        adapter.timeoutMs = 1500
        val groups = adapter.plan(keys)
        val lead = groups.firstOrNull() ?: throw AdapterError("The car lists sensors but answers none of them.")
        chargeMisses = 0 // It is awake. A bad connection from here on is no reason to stay away for long.
        val ford = if (settings.fordReads && car.hasOwn) adapter.fordSupported() else emptyList<String>()

        val faster = if (ford.isNotEmpty()) adapter.tryFaster(ford) else null

        val fordSensors = ford.flatMap { car.columns(it, 0.0) }
        val fordHeaders = fordSensors.map { it.header }.toSet()
        // When both sources have a reading, the Ford one is kept.
        val sensors = groups.flatMap { group -> group.keys.flatMap { car.columns(it, group.interval) } }
            .filter { it.header !in fordHeaders } + fordSensors + listOfNotNull(PLUG_VOLTS.takeIf { car.plugVolts })
        val slower = groups.drop(1).map { group -> Slower(group.interval, keys = group.keys) { adapter.readGroup(group) } }
        val slowKeys = slower.flatMap { it.keys } + ford
        val fordSlower = ford.map { key ->
            val spec = car.own.getValue(key)
            Slower(spec.interval, spec.hard, listOf(key), spec.beside?.takeIf { it in slowKeys }) {
                val value = adapter.readFord(key)
                if (value == null) emptyMap() else mapOf(key to value)
            }
        } + listOfNotNull(PLUG_VOLTS.takeIf { car.plugVolts }).map { sensor ->
            Slower(sensor.intervalSeconds) { adapter.voltage()?.let { mapOf(sensor.id to it) } ?: emptyMap() }
        }

        val utc = pace.utcMillis()
        val id = "${car.filePrefix}_USB_${STAMP.format(Instant.ofEpochMilli(utc))}_${UUID.randomUUID().toString().take(8)}"
        val part = File(folder, "$id.csv.partial")
        if (!part.createNewFile()) throw IOException("${part.name} already exists")
        return FileOutputStream(part).use { stream ->
            stream.write(csvLine(listOf("Time (s)") + sensors.map { it.header } + "FRESHMASK (bits)"))
            val start = pace.now()
            val newMarks = ArrayList<Any?>()
            val info = linkedMapOf<String, Any?>(
                "id" to id,
                "car" to car.id,
                "logger" to LOGGER,
                "adapter" to adapter.identity, // Says SIMULATED in demo mode.
                "clock_ok" to true,
                "start_utc" to utc / 1000.0,
                "sensors" to sensors.map { sensor ->
                    describe(sensor).apply {
                        val spec = car.own[sensor.id] ?: return@apply
                        if (spec.hard != spec.interval) put("every_hard", spec.hard)
                        spec.beside?.takeIf { it in slowKeys }?.let { put("beside", it) }
                    }
                },
                "marks" to newMarks,
            )
            faster?.let { info["faster"] = it }
            batteryTries = if (settings.fordReads && car.hasBattery) 2 else 0
            batteryDue = start + BATTERY_AFTER_S
            writeJson(jsonFile(info), info, storage)
            synchronized(lock) {
                began = start
                marks = newMarks
                trip = info
            }
            show(LiveState(Phase.RECORDING, "", live.volts, sensors, rows = 0, seconds = 0.0, tripId = id, codes = live.codes))
            var ended = "stopped"
            try {
                ended = loop(adapter, lead, slower, fordSlower, sensors.map { it.id }, stream, start)
            } catch (e: AdapterError) {
                ended = "connection lost: ${e.message}"
            } catch (e: IOException) {
                ended = "connection lost: ${e.message}"
            } finally {
                finish(part, ended, stream)
            }
            ended
        }
    }

    private fun describe(sensor: Sensor): LinkedHashMap<String, Any?> {
        val every: Any = if (sensor.intervalSeconds % 1.0 == 0.0) sensor.intervalSeconds.toLong() else sensor.intervalSeconds
        val described = linkedMapOf<String, Any?>("id" to sensor.id, "header" to sensor.header, "name" to sensor.name, "every" to every)
        if (sensor.ford) described["ford"] = true
        if (sensor.checked) described["checked"] = true
        return described
    }

    // Python's csv module ends lines this way. No header or value here needs quotes.
    private fun csvLine(cells: List<String>): ByteArray = (cells.joinToString(",") + "\r\n").toByteArray()

    /** A group or Ford code that is read less often than every row, with its last answer. */
    private class Slower(
        val interval: Double,
        val hard: Double = interval,
        val keys: List<String> = emptyList(),
        val beside: String? = null,
        val read: () -> Map<String, Double>,
    ) {
        private var asked: Double? = null

        /** 1 and more: it is time. How late it is for its own pace, so that the quick ones stay quick and the slow ones get their turn. */
        fun late(now: Double, working: Boolean): Double {
            val every = if (working) hard else interval
            return (asked?.let { now - it } ?: 1e6) / every
        }

        fun ask(now: Double) { asked = now }

        var seen = 0.0
        var lifetime = 0.0
        var reading: Map<String, Double>? = null
    }

    /** What this row reads after the first group: one slower group and about [FORD_PER_ROW] others, each with what belongs beside it. */
    private fun turn(slower: List<Slower>, ford: List<Slower>, now: Double, working: Boolean): List<Slower> {
        val chosen = ArrayList<Slower>()
        fun take(item: Slower) {
            chosen.add(item)
            for (other in ford) if (other.beside in item.keys && other !in chosen && other.late(now, working) >= 1) take(other)
        }
        fun waiting(items: List<Slower>) = items.filter { it.beside == null && it.late(now, working) >= 1 }.sortedByDescending { it.late(now, working) }
        waiting(slower).firstOrNull()?.let(::take)
        val before = chosen.size
        for (item in waiting(ford)) if (chosen.size - before < FORD_PER_ROW) take(item)
        return chosen
    }

    private fun loop(
        adapter: Adapter,
        lead: Group,
        slower: List<Slower>,
        ford: List<Slower>,
        ids: List<String>,
        stream: FileOutputStream,
        start: Double,
    ): String {
        val bit = HashMap<String, Int>() // More readings than a Long has bits.
        ids.forEachIndexed { i, id -> bit[id] = i }
        var rows = 0
        var empty = 0
        var offSince: Double? = null
        var syncedAt = start
        var shownAt = start
        val effort = Effort()
        val readAt = HashMap<String, Double>()
        while (!pace.stopped) {
            codesNow(adapter)
            val before = pace.now()
            val values = LinkedHashMap<String, Double>()
            if (adapter.ready) {
                try {
                    values.putAll(adapter.readGroup(lead))
                } catch (e: AdapterError) {
                    // An empty row. The adapter is brought back in step below.
                }
            }
            val now = pace.now()
            val elapsed = rounded(now - start, 3)
            var missed = values.isEmpty()
            if (values.isNotEmpty()) {
                var fresh = BigInteger.ZERO
                for (id in values.keys) bit[id]?.let { fresh = fresh.setBit(it) }
                for (id in values.keys) readAt[id] = elapsed
                val working = effort.add(now, values["010C"], values["0104"] ?: values["0143"])
                for (item in turn(slower, ford, now, working)) {
                    if (pace.stopped || !adapter.ready) break
                    item.ask(now)
                    val reading = try {
                        item.read()
                    } catch (e: AdapterError) {
                        emptyMap<String, Double>()
                    }
                    if (reading.isEmpty()) {
                        missed = true // The adapter may still be busy. Get back in step before the next request.
                        break
                    }
                    val wait = if (item.reading == null) 1.0 else minOf(10.0, now - item.seen)
                    item.seen = now
                    item.lifetime = 2.5 * maxOf(wait, item.interval, .4)
                    item.reading = reading
                    for (id in reading.keys) bit[id]?.let { fresh = fresh.setBit(it) }
                    for (id in reading.keys) readAt[id] = elapsed
                }
                // Slower readings repeat between refreshes, but not for long. FRESHMASK says which were read in this row.
                for (item in slower + ford) {
                    val reading = item.reading
                    if (reading != null && now - item.seen <= item.lifetime) values.putAll(reading)
                }
                empty = 0
                rows++
                val cells = ids.map { id ->
                    val value = values[id]
                    if (value == null) "" else cell(id, value)
                }
                stream.write(csvLine(listOf(numberText(elapsed)) + cells + fresh.toString()))
                // A hybrid drives with its engine stopped.
                val still = listOf("010C", "010D").all { (values[it] ?: 0.0) == 0.0 }
                offSince = if (still) offSince ?: now else null
                if (now - shownAt >= SHOW_S) {
                    shownAt = now
                    val latest = LinkedHashMap<String, Double>()
                    for (id in ids) values[id]?.let { latest[id] = it }
                    show(live.copy(message = "", volts = values["0142"] ?: values[PLUG_VOLTS.id], latest = latest, readAt = latest.keys.associateWith { readAt[it] ?: elapsed }, rows = rows, seconds = elapsed))
                }
                if (batteryTries > 0 && now >= batteryDue && !missed && adapter.ready && values["010D"] == 0.0) batteryNow(adapter)
                if (offSince != null && now - offSince > settings.engineOffMinutes * 60) return ENGINE_OFF
            } else {
                empty++
                if (rows > 0) stream.write(csvLine(listOf(numberText(elapsed)) + ids.map { "" } + "0"))
                if (empty >= EMPTY_LIMIT) return "car went to sleep"
                for (item in slower + ford) item.reading = null
                show(live.copy(message = "The car is not answering.", volts = null, latest = emptyMap(), seconds = elapsed))
            }
            if (missed || !adapter.ready) adapter.recover()
            if (now - syncedAt > SYNC_S) {
                syncedAt = now
                storage.sync(stream.fd)
            }
            pace.pause((if (values.isEmpty()) GAP_ROW_S else MIN_ROW_S) - (pace.now() - before))
        }
        return "logger stopped"
    }

    private fun finish(part: File, ended: String, stream: FileOutputStream) {
        val (done, seconds) = synchronized(lock) {
            val current = trip!!
            trip = null
            current to rounded(pace.now() - began, 1)
        }
        storage.sync(stream.fd)
        stream.close() // Windows cannot rename an open file.
        val rows = countLines(part) - 1
        done["ended"] = ended
        done["rows"] = rows
        done["seconds"] = seconds
        val kept = rows >= 3
        if (kept) {
            writeJson(jsonFile(done), done, storage)
            if (!part.renameTo(File(folder, part.name.removeSuffix(".partial")))) throw IOException("Could not finish ${part.name}")
        } else {
            part.delete()
            jsonFile(done).delete()
        }
        show(
            live.copy(
                phase = Phase.WAITING,
                message = if (kept) "Trip saved: $ended." else "Too short to keep: $ended.",
                latest = emptyMap(),
                rows = rows,
                seconds = seconds,
                tripId = null,
            ),
        )
    }
}
