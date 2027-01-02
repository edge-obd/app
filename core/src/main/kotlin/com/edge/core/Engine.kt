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
): DriveEngine = Engine(folder, opener, settings, onState, paceFor(opener), Storage())

/** Only the opener of the simulated car carries another speed, so nothing can ever ask a real car faster by it. */
internal fun paceFor(opener: LinkOpener) = RealPace((opener as? SimulatedOpener)?.speed ?: 1.0)

/** Finishes trips that were cut short. Not while an engine is using this folder. */
fun recoverTrips(folder: File) = recoverPartials(folder, Storage())

private const val LOGGER = "android 0.10.1"
private const val MIN_ROW_S = .04
private const val GAP_ROW_S = 1.0
private const val SHOW_S = .25 // The screen gets at most 4 updates a second.
private const val SYNC_S = 5.0
private const val FORD_PER_ROW = 3
/**
 * Seconds a reading stays on the screen without a new one, from how long the last one took to come round. MEASURED on
 * 2026-12-27: asked less, the outside air pressure came every 84 to 88 s instead of 30, was dropped after 75, and boost with it.
 * Over Bluetooth a whole round took two minutes and more. What is asked for every 10 s or less often changes slowly, so it may wait longer.
 */
internal fun keptFor(waited: Double, interval: Double): Double = 2.5 * maxOf(minOf(waited, if (interval < 10) maxOf(10.0, 2 * interval) else 4 * interval), interval, .4)

private const val LIGHT_ROW_S = .7 // Between two rows when the car is asked less.
private const val LIGHT_PER_ROW = 2
private const val LIGHT_MOST = 7.5 // Never more requests a second than this, however quick the adapter is.
private const val LIGHT_REST = .25 // Rest after a row, as a part of the time it took. Slow answers, from the car or the adapter, so mean fewer requests.
private const val CALM = .1 // Below this stir nothing on the dials moves much: longer rows and a longer rest.
private const val CALM_ROW_S = 1.2
private const val CALM_REST = .8
private const val CALM_AFTER_S = 60.0 // Not before everything had its first turn.
private const val HURRY = .6 // From this stir on boost comes in every row, and the others share what is left.
private const val HURRY_BOOST_S = .55
private const val HURRY_SLOW_S = .9
private const val AGAIN_S = 3.0
private const val AGAIN_LATE = 2.0
private const val SILENT_S = 8.0
private const val EMPTY_LIMIT = 10
private const val RECALL_MOST = 20 // After so many trips everything is asked anew: the car or the app may have learned something.
private const val RECALL_ROWS = 60 // So many rows show that a trip works.
private const val NEVER = 4
private val SAME = listOf("adapter", "air", "offers", "wanted", "asked", "own", "cylinders")
private const val LAMP_AFTER_S = 30.0
private const val LAMP_EVERY_S = 120.0
private const val SLOW_ROW_S = .6 // What a row takes over Bluetooth, on average. Over the cable it is about half of that.
private const val SLOW_ROOM = .16 // Requests a second for the readings that explain a trouble code.
private const val QUICK_ROOM = .35
private const val STOOD_S = 4.0 // The recording pauses while codes are read, so only at a real stop.
private const val LEFT_AFTER_S = 20.0 // Longer than the engine rests at a traffic light most times. Read once in a trip.
/** Into the trip, and only while the car stands: most trips begin so. The speed comes round again only after everything had its first turn, so the dials have their values by then. */
private const val BATTERY_AFTER_S = 5.0
private val BATTERY_AGAIN_S = listOf(60.0, 60.0, 120.0) // After each try without a charge. From then on [BATTERY_LATER_S].
private const val BATTERY_LATER_S = 300.0
private const val BATTERY_PAUSE_S = 3.0 // Between the two ways of asking, so that the dials never wait for both.
private const val CHARGE_KEPT_MS = 7 * 86_400_000L // An older charge says nothing about today.
private const val ENGINE_OFF = "engine off"

/** The dash light: the recording waits for it each time, so seldom, but soon again while somebody turns the wheel. Never while the engine works hard. */
private const val DASH_AFTER_S = 8.0
private const val DASH_EVERY_S = 30.0
private const val DASH_AGAIN_S = 5.0
private const val DASH_LISTEN_S = 1.2 // The car tells it twice a second.
private const val DASH_MISSES = 3 // In a row. Then this trip goes on without.
private const val RUNNING_RPM = 400.0 // While it cranks the adapter may restart.
private const val JUST_PARKED_S = 600.0 // An answer of a car that parked this short a time ago is no new trip while its engine is off.

/** What the car says without a list: the engine light, and how many codes are stored. */
internal data class Lamp(val on: Boolean, val count: Int)

/** What stays of an earlier reading of the codes on the same trip. */
private val EARLIER = listOf("t", "lamp", "announced", "stored", "pending", "permanent", "clearedKm", "warmUps")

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

    /** The profile in use. With [EngineSettings.readType] the car itself may name another one, before the trip begins. */
    private var car = settings.car
    private var known: FoundCar? = null // What the car told last. It stays when a later trip gets no answer.
    private var stranger = false // It told, but it is not in the table.
    private val ways = HashMap<String, Int>() // The connection that worked last for each profile, so a car with an unknown one is searched only once.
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
                chargeTry = if (stillParked) pace.now() + 20 else if (engineOff) pace.now() + 900 else 0.0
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
                        message = if (absent) "No adapter. Plug it in, or pick a Bluetooth one in Settings." else if (e is LinkProblem) e.message.orEmpty() else "Adapter or storage problem: ${e.message}",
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
        told(codes)
        // The codes are shown and kept at once. Should the cable come out during the rest, they are not lost.
        val at = pace.utcMillis()
        show(live.copy(codes = CodeState(true, codes, at)))
        keepEarlier()
        keep(codes)
        val all = adapter.readMore(codes)
        codesWanted = false
        show(live.copy(codes = CodeState(false, all, at)))
        keep(all)
    }

    /** Without being asked, after news from [lampNow]. Nobody waits for it, so trouble is not told. */
    private fun codesAlone(adapter: Adapter) {
        codesTries--
        codesDue = pace.now() + 60
        val codes = try {
            adapter.readCodes()
        } catch (e: AdapterError) {
            return
        }
        if (codes.stored == null && codes.pending == null) return
        show(live.copy(codes = CodeState(false, codes, pace.utcMillis(), short = true)))
        keepEarlier()
        keep(codes)
        told(codes)
    }

    /** Has a code appeared? It counts only when the answer comes twice the same: a wrong letter would be news too. */
    private fun lampNow(adapter: Adapter) {
        lampDue = pace.now() + LAMP_EVERY_S
        fun ask() = try { adapter.readLamp() } catch (e: AdapterError) { null }
        val now = ask() ?: return
        val known = lampKnown ?: lastLamp()
        if (now != known && ask() != now) return
        codesNews = now.on && known?.on != true || now.count > (known?.count ?: 0)
        // News counts as known only once its codes are read, or an engine switched off before that would swallow it.
        if (codesNews) lampKnown = known else keepLamp(now)
    }

    private fun told(codes: TroubleCodes) {
        codesNews = false
        look(codes.stored.orEmpty() + codes.pending.orEmpty())
        if (codes.lamp != null && codes.announced != null) keepLamp(Lamp(codes.lamp, codes.announced))
    }

    /** From now on the readings that explain these codes come first. */
    private fun look(codes: List<String>) {
        knownCodes = codes.distinct()
        val now = Fault.all(codes)
        if (now == faults) return
        faults = now
        synchronized(lock) { if (trip != null) keep("watched", watchedNow()) }
    }

    private fun watchedNow() = linkedMapOf<String, Any?>("codes" to knownCodes.orEmpty(), "about" to faults.map { it.name.lowercase() })

    private fun lastCodes(): List<String> = lastInfos().firstNotNullOfOrNull { info ->
        val lamp = info["lamp"] as? Map<*, *>
        val codes = info["codes"] as? Map<*, *>
        fun list(name: String) = (codes?.get(name) as? List<*>)?.map { it.toString() }
        // A later trip that says nothing is stored any more ends it.
        if (codes != null) list("stored").orEmpty() + list("pending").orEmpty() else if (lamp?.get("on") == false && (lamp["count"] as? Number)?.toInt() == 0) emptyList() else null
    }.orEmpty()

    private fun lastInfos() = folder.listFiles().orEmpty().filter { it.name.startsWith("${car.filePrefix}_USB_") && it.name.endsWith(".json") }
        .sortedByDescending { it.name }.take(30).asSequence().map(::readJson)

    private fun keepLamp(lamp: Lamp) {
        if (!lamp.on && lamp.count == 0 && lampKnown?.let { it.on || it.count > 0 } == true) look(emptyList())
        lampKnown = lamp
        synchronized(lock) {
            val kept = trip?.get("lamp") as? Map<*, *>
            if (kept == null || kept["on"] != lamp.on || kept["count"] != lamp.count) keep("lamp", linkedMapOf("t" to rounded(pace.now() - began, 2), "on" to lamp.on, "count" to lamp.count))
        }
    }

    /** What the last trips of this car knew, after the app was started anew. */
    private fun lastLamp(): Lamp? = lastInfos().firstNotNullOfOrNull { info ->
        fun of(name: String, on: String, count: String) = (info[name] as? Map<*, *>)?.let { kept -> (kept[on] as? Boolean)?.let { lit -> (kept[count] as? Number)?.let { Lamp(lit, it.toInt()) } } }
        of("lamp", "on", "count") ?: of("codes", "lamp", "announced")
    }

    /** An earlier reading on the same trip stays too, in short: a code can be gone by now. */
    private fun keepEarlier() = synchronized(lock) {
        val last = trip?.get("codes") as? Map<*, *>
        earlierCodes = if (last == null) emptyList() else (earlierCodes + EARLIER.associateWith { last[it] }).takeLast(20)
    }

    /** How to ask this car, from the newest trip that knew. A trip that only tried an old answer and ended early makes it void. */
    private fun lastLearned(): Map<*, *>? = lastInfos().mapNotNull { it["learned"] }.firstOrNull() as? Map<*, *>

    private fun sure(kept: Map<*, *>) = kept["sure"] == true && (kept["uses"] as? Number)?.toInt()?.let { it < RECALL_MOST } == true

    /** The same readings answered, in the same groups. Which of two equally quick ways asks for a group may differ. */
    private fun sameAnswers(one: Map<*, *>, other: Map<*, *>): Boolean {
        fun groups(of: Map<*, *>) = (of["groups"] as? List<*>)?.map { group -> (group as? Map<*, *>)?.let { it["keys"] to (it["ask"] == null) } }
        return SAME.all { one[it] == other[it] } && groups(one) == groups(other)
    }

    private var doubt = false
    private var trying = false
    private var learnedNow: ((without: Set<String>) -> Map<String, Any?>?)? = null

    private var lampKnown: Lamp? = null
    private var lampDue = 0.0
    private var codesNews = false
    private var codesOf: CarProfile? = null // The car that all of this is about.
    private var knownCodes: List<String>? = null // Null until the last trips were looked at.
    private var faults: List<Fault> = emptyList()
    private var parkedAt: Double? = null // When a trip with a running engine ended with the engine off.
    private var stillParked = false
    private var codesTries = 0
    private var codesDue = 0.0
    private var earlierCodes: List<Map<String, Any?>> = emptyList() // Guarded by lock.

    private var batteryWanted = false // Until the car told its charge on this trip.
    private var batteryMisses = 0
    private var batteryPaired = false // The way the car answered last.
    private var batteryOther = false // The other way is still to be tried.
    private var batteryDue = 0.0
    private var batteryRead: Map<String, Any?>? = null
    private var dashDue = 0.0
    private var dashMisses = 0
    private var dashHeard = 0
    private var dashLongest = 0.0
    private var leftRead = false

    private var chargeOf: CarProfile? = null // The car that [chargeTold] is about.
    private var chargeTold: ChargeBefore? = null

    /** What this car told last, also before the app was started anew. */
    private fun chargeBefore(): ChargeBefore? {
        if (!car.hasBattery) return null
        if (chargeOf !== car) {
            chargeOf = car
            chargeTold = lastCharge()
        }
        return chargeTold?.takeIf { pace.utcMillis() - it.utcMillis in 0..CHARGE_KEPT_MS }
    }

    /** From the newest trip that knew. */
    private fun lastCharge(): ChargeBefore? = lastInfos().firstNotNullOfOrNull { info ->
        val battery = info["battery"] as? Map<*, *> ?: return@firstNotNullOfOrNull null
        val start = (info["start_utc"] as? Number)?.toDouble() ?: return@firstNotNullOfOrNull null
        fun of(name: String, at: String) = (battery[name] as? Number)?.let { ChargeBefore(it.toInt(), ((start + ((battery[at] as? Number)?.toDouble() ?: 0.0)) * 1000).toLong()) }
        of("last", "lastT") ?: of("charge", "t")
    }

    /** The car told it now. */
    private fun charged(percent: Int) {
        batteryWanted = false
        chargeOf = car
        chargeTold = ChargeBefore(percent, pace.utcMillis())
        show(live.copy(charge = percent, chargeBefore = null))
    }

    /** Until the car told its charge once on this trip. After each miss the next try comes later. The days alone are no charge. */
    private fun batteryNow(adapter: Adapter) {
        val paired = batteryPaired != batteryOther
        val battery = adapter.readBattery(listOf(paired))
        batteryOther = battery == null && !batteryOther
        batteryDue = pace.now() + if (batteryOther) BATTERY_PAUSE_S else BATTERY_AGAIN_S.getOrElse(batteryMisses++) { BATTERY_LATER_S }
        if (battery == null) return
        batteryPaired = paired
        val read: Map<String, Any?> = linkedMapOf("t" to rounded(pace.now() - began, 2), "days" to (battery.days ?: batteryRead?.get("days")), "charge" to battery.chargePercent)
        batteryRead = read
        keep("battery", read)
        battery.chargePercent?.let(::charged)
    }

    /** Once more when the engine was switched off, so that two trips tell what the battery lost while the car was parked. */
    private fun batteryLeft(adapter: Adapter) {
        leftRead = true
        val battery = adapter.readBattery() ?: return
        keep("battery", LinkedHashMap(batteryRead ?: linkedMapOf("days" to battery.days)).apply { put("lastT", rounded(pace.now() - began, 2)); put("last", battery.chargePercent) })
        battery.chargePercent?.let(::charged)
    }

    /** Listens to how bright the car's own dash is. What it costs goes into the trip's .json. */
    private fun dashNow(adapter: Adapter) {
        val began = pace.now()
        val level = adapter.hearDash(DASH_LISTEN_S)
        val now = pace.now()
        dashLongest = maxOf(dashLongest, now - began)
        if (level == null) dashMisses++ else { dashMisses = 0; dashHeard++ }
        val news = level != null && level != live.dash
        dashDue = if (dashMisses >= DASH_MISSES) Double.MAX_VALUE else now + if (news) DASH_AGAIN_S else DASH_EVERY_S
        val shown = level ?: live.dash.takeIf { dashMisses < DASH_MISSES }
        synchronized(lock) { trip?.put("dash", linkedMapOf("level" to shown, "heard" to dashHeard, "missed" to dashMisses, "longest" to rounded(dashLongest, 2))) }
        if (shown != live.dash) show(live.copy(dash = shown))
    }

    private fun keep(codes: TroubleCodes) {
        synchronized(lock) {
            trip ?: return
            val all = linkedMapOf<String, Any?>(
                "t" to rounded(pace.now() - began, 2), "lamp" to codes.lamp, "announced" to codes.announced,
                "stored" to codes.stored, "pending" to codes.pending, "permanent" to codes.permanent, "clearedKm" to codes.clearedKm,
                "lampKm" to codes.lampKm, "warmUps" to codes.warmUps, "checks" to codes.checks,
                "freeze" to codes.freeze?.let { linkedMapOf("code" to it.code, "values" to it.values, "unread" to it.unread) },
                // Raw numbers, six per result: monitor, test, unit, value, lowest, highest allowed.
                "tests" to codes.tests?.let { all -> linkedMapOf("results" to all.results.map { listOf(it.monitor, it.test, it.unit, it.value, it.low, it.high) }, "unread" to all.unread) },
            )
            if (earlierCodes.isNotEmpty()) all["before"] = earlierCodes
            keep("codes", all)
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
        car = best()
        stillParked = false
        // While the car is asked what it is, the screen stays with what it was last time.
        show(live.copy(phase = Phase.CONNECTING, message = "Asking the car which sensors it has.", car = live.car ?: car))
        val ended = connected { adapter ->
            if (settings.readType) askType(adapter)
            // Another profile has another list of requests, and an adapter keeps to one.
            if (adapter.car === car) recordWith(adapter) else null
        } ?: connected(this::recordWith)
        // Key is on but the engine has stopped. Leave the car alone until something changes.
        if (ended == ENGINE_OFF) show(live.copy(message = "Engine off. Trip saved."))
        return ended == ENGINE_OFF
    }

    /** Opens the adapter for the profile in use and sets it up. */
    private fun <T> connected(work: (Adapter) -> T): T {
        val asked = car
        return openAdapter(opener, pace, asked, ways[asked.id] ?: 0).use { adapter ->
            try {
                adapter.configure()
                adapter.timeoutMs = 3000
                work(adapter)
            } finally {
                adapter.foundWay?.let { ways[asked.id] = it }
            }
        }
    }

    /**
     * Asks the car what it is and changes [car] to that. Without a usable answer the recording goes on all the same, with what the car
     * told before, or else with the one chosen. The number is not kept: only the profile, the model and the year leave this function.
     */
    private fun askType(adapter: Adapter) {
        if (adapter.readPage(PAGES[0]) == null) throw silentCar() // Finds the connection first. A car that does not answer this cannot be recorded either.
        val number = adapter.readNumber()
        if (pace.stopped) return
        // A whole number that is not in the table is that of some other car, also than the one that told before.
        if (number != null) {
            known = CarType.find(number)
            stranger = known == null
        }
        car = best()
        show(live.copy(car = car, foundName = known?.name, typeUnknown = known == null))
    }

    /** What the car told, or the profile the owner chose. An EcoBoost is in the table, so a stranger is none. */
    private fun best(): CarProfile = known?.car ?: if (stranger && settings.car.ecoBoost) Cars.ANY else settings.car

    private fun silentCar() = AdapterError(
        "No supported PCM readings. Check ignition and HS-CAN switch. " +
            "If another scan app was used, unplug the adapter, then reconnect it.",
    )

    private fun recordWith(adapter: Adapter): String {
        val keys = adapter.supported()
        if (keys.isEmpty()) throw silentCar()
        adapter.timeoutMs = 1500
        val kept = if (settings.recall && !doubt) lastLearned() else null
        val learned = kept?.takeIf { sure(it) }?.let { adapter.recall(it, keys) }
        doubt = learned != null // Until this trip has shown that it works.
        val groups = learned?.groups ?: adapter.plan(keys)
        val lead = groups.firstOrNull() ?: throw AdapterError("The car lists sensors but answers none of them.")
        chargeMisses = 0 // It is awake. A bad connection from here on is no reason to stay away for long.
        // Key off and doors make a parked car go silent and answer again. Seen on 2026-12-28: a second trip of two minutes with nothing in it.
        if (!codesWanted && parkedAt.let { it != null && pace.now() - it < JUST_PARKED_S } && adapter.readGroup(lead).let { now -> now["010C"] == 0.0 && (now["010D"] ?: 0.0) == 0.0 }) {
            doubt = false // It answered.
            stillParked = true
            return ENGINE_OFF
        }
        parkedAt = null
        if (codesOf !== car) { // Another car: what the last one had is not its own.
            codesOf = car
            lampKnown = null
            knownCodes = null
            codesNews = false
        }
        faults = Fault.all(knownCodes ?: lastCodes().also { knownCodes = it })
        val watched = watched(faults)
        val wanted = if (settings.fordReads && car.hasOwn) car.own.keys.filter { !settings.light || it in LIGHT || it in watched } else emptyList()
        val ford = if (wanted.isEmpty()) wanted
        else if (learned == null) adapter.fordSupported(wanted.toSet())
        else (learned.own + adapter.fordSupported((wanted - learned.asked.toSet()).toSet())).toSet().let { has -> wanted.filter { it in has } }

        val cylinders = if (settings.fordReads) learned?.cylinders ?: adapter.misfiresSupported() else emptyList()

        val faster = if (ford.isNotEmpty() && learned == null) adapter.tryFaster(ford) else null
        val asked = if (learned == null) wanted else (learned.asked + wanted).distinct()
        val own = if (learned == null) ford else (learned.own + ford).distinct()
        learnedNow = if (!settings.recall) null else { without ->
            // Ford's own that are left out count as never asked, so the next trip asks for them once more. A group is read one at a time then.
            val left = groups.mapNotNull { group -> if (group.keys.none { it in without }) group else if (group.command != null) Group(group.interval, group.keys, null) else null }
            adapter.learnedNow(keys, left, asked - without, own - without, if (settings.fordReads) cylinders - without else null, learned?.uses ?: 0)?.let { now ->
                // Complete, or the same found twice: a reading that was only missed once must not stay away for good.
                val whole = groups.all { it.command != null } && own.size == asked.size
                now + ("sure" to (whole || learned != null || kept != null && sameAnswers(kept, now)))
            }
        }
        // Stands until this trip has shown that it works. A start that fails so leads to asking everything anew.
        trying = learned != null

        fun calm(key: String) = if (settings.light) LIGHT[key] ?: watched[key]?.let { maxOf(it, car.own.getValue(key).interval) } else null
        val fordSensors = ford.flatMap { key -> car.columns(key, 0.0).map { it.copy(intervalSeconds = calm(key) ?: it.intervalSeconds) } }
        val fordHeaders = fordSensors.map { it.header }.toSet()
        // When both sources have a reading, the Ford one is kept.
        val sensors = groups.flatMap { group -> group.keys.flatMap { car.columns(it, group.interval) } }
            .filter { it.header !in fordHeaders } + fordSensors + cylinders.map(car.cylinderMisfires::getValue) + listOfNotNull(PLUG_VOLTS.takeIf { car.plugVolts })
        val slower = groups.drop(1).map { group -> Slower(group.interval, keys = group.keys, need = if (settings.light) Need.of(group.keys, group.interval) else null) { adapter.readGroup(group) } }
        val slowKeys = slower.flatMap { it.keys } + ford
        val fordSlower = ford.map { key ->
            val spec = car.own.getValue(key)
            Slower(calm(key) ?: spec.interval, calm(key) ?: spec.hard, listOf(key), spec.beside?.takeIf { it in slowKeys }, if (settings.light && spec.beside !in slowKeys) Need.of(listOf(key), calm(key) ?: spec.interval) else null) {
                val value = adapter.readFord(key)
                if (value == null) emptyMap() else mapOf(key to value)
            }
        } + cylinders.map { request ->
            Slower(car.cylinderMisfires.getValue(request).intervalSeconds, keys = listOf(request)) { adapter.readMisfires(request)?.let { mapOf(request to it) } ?: emptyMap() }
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
                        if (!settings.light && spec.hard != spec.interval) put("every_hard", spec.hard)
                        spec.beside?.takeIf { it in slowKeys }?.let { put("beside", it) }
                    }
                },
                "marks" to newMarks,
            )
            faster?.let { info["faster"] = it }
            if (settings.light) info["light"] = true
            if (trying) info["learned"] = "tried"
            if (faults.isNotEmpty()) info["watched"] = watchedNow()
            batteryWanted = settings.fordReads && car.hasBattery
            batteryMisses = 0
            batteryOther = false
            batteryDue = start + BATTERY_AFTER_S
            batteryRead = null
            leftRead = !(settings.fordReads && car.hasBattery)
            dashDue = if (car.hasDimmer) start + DASH_AFTER_S else Double.MAX_VALUE
            dashMisses = 0
            dashHeard = 0
            dashLongest = 0.0
            lampDue = if (settings.codesOnNews) start + LAMP_AFTER_S else Double.MAX_VALUE
            codesTries = 3
            codesDue = start
            writeJson(jsonFile(info), info, storage)
            synchronized(lock) {
                began = start
                marks = newMarks
                trip = info
            }
            show(LiveState(Phase.RECORDING, "", live.volts, sensors, rows = 0, seconds = 0.0, tripId = id, codes = live.codes, chargeBefore = chargeBefore(), car = car, foundName = live.foundName, typeUnknown = live.typeUnknown))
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
        /** Set when the car is asked less. What belongs beside another reading comes with that one. */
        val need: Need? = null,
        val read: () -> Map<String, Double>,
    ) {
        private var asked: Double? = null
        val misfires = keys.any { it == "220345" || it in CYLINDER_MISFIRES }

        /** 1 and more: it is time. How late it is for its own pace, so that the quick ones stay quick and the slow ones get their turn. */
        fun late(now: Double, working: Boolean, stir: Double = 0.0): Double {
            if (dead) return 0.0
            val usual = if (working) hard else interval
            val every = quick?.let { minOf(it, usual) } ?: usual
            val waited = now - (asked ?: return 1e6)
            if (guest) return maxOf(waited / (wanted ?: (interval * Need.LATEST)), if (again?.let { now >= it } == true) AGAIN_LATE else 0.0)
            // Boost and slip while the engine works hard, and whatever explains what happens now: never less often than the usual time.
            val due = (if (need == null) waited / every else maxOf(need.due(waited, stir), if (working && need.first || quick != null) waited / every else 0.0)).let { due -> wanted?.let { maxOf(due, waited / it) } ?: due }
            return if (again?.let { now >= it } == true) maxOf(due, AGAIN_LATE) else due
        }

        fun ask(now: Double) { asked = now; again = null }

        private var again: Double? = null
        private var failures = 0

        /** An answer that was lost once is asked for again soon. One that fails twice in a row waits for its usual time. */
        fun lost(now: Double, readable: Boolean) {
            if (!readable) garbled = true
            if (++failures == 1) again = now + AGAIN_S
            if (!answered && failures >= NEVER) dead = mayDie
        }

        fun came() { failures = 0; answered = true }

        private var answered = false

        /** Only for what was taken over from an earlier trip: it never answered on this one. */
        var mayDie = false
        var dead = false
            private set

        /** A reply was missed or not readable, and not a clear "no". */
        var garbled = false
            private set

        /** Nothing was heard for long: the last answer is no longer shown, and it is asked for as if it never was. */
        fun forget() { reading = null; asked = null; again = null; failures = 0 }

        fun waited(now: Double): Double = asked?.let { now - it } ?: 1e6

        /** Set while something happens that this reading explains, see [Focus]. */
        var quick: Double? = null

        /** Set while a trouble code is there that this reading explains, see [Fault]. */
        var wanted: Double? = null

        /** Only on the list because of a trouble code. */
        var guest = false

        /** What it costs to read this every [seconds] instead of as usual, in requests a second. The count of one cylinder takes as long as some others. */
        fun extra(seconds: Double) = (if (keys.any { it in CYLINDER_MISFIRES }) 2.5 else 1.0) * maxOf(0.0, 1 / seconds - if (guest) 0.0 else 1 / (interval * if (need == null) 1.0 else Need.LATEST))

        var seen = 0.0
        var lifetime = 0.0
        var reading: Map<String, Double>? = null
    }

    private fun namesOf(items: List<Slower>) = items.joinToString(" ") { item -> item.keys.joinToString(" ").ifEmpty { PLUG_VOLTS.id } }

    /** What this row reads after the first group: one slower group and about [FORD_PER_ROW] others, each with what belongs beside it. */
    private fun turn(slower: List<Slower>, ford: List<Slower>, now: Double, working: Boolean, stir: Double, wide: Boolean): List<Slower> {
        val chosen = ArrayList<Slower>()
        fun take(item: Slower) {
            chosen.add(item)
            for (other in ford) if (other.beside in item.keys && other !in chosen && other.late(now, working) >= 1) take(other)
        }
        fun waiting(items: List<Slower>) = items.filter { it.beside == null && it.late(now, working, stir) >= 1 }.sortedByDescending { it.late(now, working, stir) }
        if (settings.light) {
            // Boost changes within a second and is what the driver looks at then. Short rows: boost in each, one other in every second.
            val boost = if (stir >= HURRY) ford.firstOrNull { "22033E" in it.keys } else null
            if (boost != null) {
                // The other one goes first: a slow adapter cuts the end of a row off. Misfires do not wait for the second row.
                val others = waiting(slower + ford).filter { it !== boost }
                val one = others.firstOrNull { it.misfires } ?: others.firstOrNull().takeIf { wide }
                one?.let(::take)
                if (boost.waited(now) >= HURRY_BOOST_S && boost !in chosen) take(boost)
                if (wide) others.firstOrNull { it !== one && it !in chosen }?.let(::take) // Only when there is time left.
                return chosen
            }
            // The latest first, whatever it is: a slow adapter cuts the row short, and the end of the list would never get its turn.
            for (item in waiting(slower + ford).take(if (ford.any { it.quick != null }) LIGHT_PER_ROW + 2 else LIGHT_PER_ROW + 1)) if (item !in chosen) take(item)
            return chosen
        }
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
        var ran = false
        var syncedAt = start
        var shownAt = start
        var heardAt = start
        val effort = Effort()
        val focus = if (settings.light) Focus() else null
        val stir = Stir()
        var wide = false
        var took = 0.0
        val readAt = HashMap<String, Double>()
        var stoodSince: Double? = null
        if (settings.light) for (item in ford) item.guest = item.keys.isNotEmpty() && item.keys.none { it in LIGHT || it in CYLINDER_MISFIRES }
        for (item in slower + ford) item.mayDie = trying
        var gone = 0
        var watching: List<Fault>? = null
        var spare = QUICK_ROOM
        var pacing = 0.0
        while (!pace.stopped) {
            codesNow(adapter)
            // What a trouble code adds may only cost so much, or the dials would wait. A slow adapter has room for less.
            pacing += .05 * (took - pacing)
            val room = if (pacing > SLOW_ROW_S) SLOW_ROOM else if (pacing < SLOW_ROW_S * .8) QUICK_ROOM else spare
            if (watching != faults || room != spare) {
                watching = faults
                spare = room
                val every = watched(faults)
                val asked = (slower + ford).associateWith { item -> item.keys.mapNotNull { every[it] }.minOrNull() }
                var patience = 1.0
                while (patience < 10 && asked.entries.sumOf { (item, seconds) -> seconds?.let { item.extra(it * patience) } ?: 0.0 } > room) patience *= 1.1
                for ((item, seconds) in asked) item.wanted = seconds?.let { it * patience }
            }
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
            var requests = 1
            var calm = false
            var aside = 0.0 // Not the work of a row, so no row is to rest longer for it.
            if (values.isNotEmpty()) {
                var fresh = BigInteger.ZERO
                for (id in values.keys) bit[id]?.let { fresh = fresh.setBit(it) }
                for (id in values.keys) readAt[id] = elapsed
                val working = effort.add(now, values["010C"], values["0104"] ?: values["0143"])
                stir.add(values["010C"], values["010B"])
                val looking = focus?.subjects.orEmpty()
                calm = settings.light && elapsed > CALM_AFTER_S && !working && stir.now < CALM && looking.isEmpty()
                wide = !wide || took > HURRY_SLOW_S // With a slow adapter every row has room for one other, or the rest would starve.
                // While it misfires, that comes first.
                for (item in turn(slower, ford, now, working, if (Focus.Subject.MISFIRE in looking) minOf(stir.now, HURRY / 2) else stir.now, wide)) {
                    if (pace.stopped || !adapter.ready) break
                    // A slow adapter: the rest waits for the next row, so that the dials stay quick. A reading and its target stay together.
                    if (settings.light && requests > 2 && item.beside == null && pace.now() - before > LIGHT_ROW_S) break
                    requests++
                    item.ask(now)
                    val reading = try {
                        item.read()
                    } catch (e: AdapterError) {
                        emptyMap<String, Double>()
                    }
                    if (reading.isEmpty()) {
                        item.lost(now, adapter.ready)
                        missed = true // The adapter may still be busy. Get back in step before the next request.
                        break
                    }
                    val waited = now - (if (item.reading == null) start else item.seen) // The first one: how long it took to get its turn.
                    item.seen = now
                    item.came()
                    item.need?.read(now, reading)
                    item.lifetime = keptFor(if (item.need == null) waited else maxOf(waited, Need.LATEST * item.interval), item.interval)
                    item.reading = reading
                    for (id in reading.keys) bit[id]?.let { fresh = fresh.setBit(it) }
                    for (id in reading.keys) readAt[id] = elapsed
                }
                // Slower readings repeat between refreshes, but not for long. FRESHMASK says which were read in this row.
                for (item in slower + ford) {
                    val reading = item.reading
                    if (reading != null && now - item.seen <= item.lifetime) values.putAll(reading)
                }
                focus?.let {
                    it.add(now, values)
                    for (item in ford) item.quick = item.keys.firstNotNullOfOrNull(it::every)
                }
                empty = 0
                heardAt = now
                rows++
                if (rows >= RECALL_ROWS && rows >= 4 * gone && learnedNow != null) {
                    // It works. Kept for the next trip without what the car clearly refused each time. After bad replies the next one asks everything anew.
                    val silent = (slower + ford).filter { it.dead }
                    val bad = silent.filter { it.garbled }
                    if (bad.isNotEmpty()) LOG.info("Learned plan given up, never answered and replies missed or not readable: ${namesOf(bad)}")
                    else {
                        if (silent.isNotEmpty()) LOG.info("Learned plan kept without what never answered: ${namesOf(silent)}")
                        learnedNow?.invoke(silent.flatMap { it.keys }.toSet())?.let { synchronized(lock) { keep("learned", it) } }
                    }
                    learnedNow = null
                    doubt = false
                }
                val cells = ids.map { id ->
                    val value = values[id]
                    if (value == null) "" else cell(id, value)
                }
                stream.write(csvLine(listOf(numberText(elapsed)) + cells + fresh.toString()))
                // A hybrid drives with its engine stopped.
                val still = listOf("010C", "010D").all { (values[it] ?: 0.0) == 0.0 }
                offSince = if (still) offSince ?: now else null
                if (values["010C"]?.let { it > 0 } == true) ran = true
                if (now - shownAt >= SHOW_S) {
                    shownAt = now
                    val latest = LinkedHashMap<String, Double>()
                    for (id in ids) values[id]?.let { latest[id] = it }
                    show(live.copy(message = "", volts = values["0142"] ?: values[PLUG_VOLTS.id], latest = latest, readAt = latest.keys.associateWith { readAt[it] ?: elapsed }, rows = rows, seconds = elapsed))
                }
                stoodSince = if (values["010D"] == 0.0) stoodSince ?: now else null
                // The speed must be of this very row: one that is only kept can still say 0 when the car has driven off.
                if (batteryWanted && now >= batteryDue && !missed && adapter.ready && values["010D"] == 0.0 && readAt["010D"] == elapsed) batteryNow(adapter)
                else if (ran && !leftRead && !missed && adapter.ready && offSince.let { it != null && now - it >= LEFT_AFTER_S }) batteryLeft(adapter)
                else if (now >= lampDue && !missed && adapter.ready) lampNow(adapter)
                else if (codesNews && codesTries > 0 && now >= codesDue && !missed && adapter.ready && stoodSince != null && now - stoodSince >= STOOD_S) codesAlone(adapter)
                else if (now >= dashDue && !missed && adapter.ready && !working && stir.now < HURRY && (values["010C"] ?: 0.0) > RUNNING_RPM && settings.dash()) {
                    val from = pace.now()
                    dashNow(adapter)
                    aside = pace.now() - from
                }
                if (offSince != null && now - offSince > settings.engineOffMinutes * 60) {
                    if (ran) parkedAt = now
                    return ENGINE_OFF
                }
            } else {
                empty++
                gone++
                if (rows > 0) stream.write(csvLine(listOf(numberText(elapsed)) + ids.map { "" } + "0"))
                if (empty >= EMPTY_LIMIT) {
                    if (ran) parkedAt = now
                    return "car went to sleep"
                }
                // One answer that could not be read says nothing about the other readings. After some seconds of silence they are gone.
                if (now - heardAt > SILENT_S) {
                    for (item in slower + ford) item.forget()
                    show(live.copy(message = "The car is not answering.", volts = null, latest = emptyMap(), seconds = elapsed))
                }
            }
            if (missed || !adapter.ready) adapter.recover()
            if (now - syncedAt > SYNC_S) {
                syncedAt = now
                storage.sync(stream.fd)
            }
            val spent = pace.now() - before - aside
            took = spent
            val row = if (values.isEmpty()) GAP_ROW_S else if (settings.light) maxOf(if (calm) CALM_ROW_S else LIGHT_ROW_S, requests / LIGHT_MOST, spent * (1 + if (calm) CALM_REST else LIGHT_REST)) else MIN_ROW_S
            pace.pause(row - spent)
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
                dash = null,
                rows = rows,
                seconds = seconds,
                tripId = null,
            ),
        )
    }
}
