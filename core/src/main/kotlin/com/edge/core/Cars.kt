package com.edge.core

/*
 * Everything the app knows about one car. The adapter, the recorder and the tests take it from here, so another car is
 * another [CarProfile] in [Cars] plus its limits and advice in the app (CarGuide), and no change elsewhere.
 *
 * A profile is also the safety list: [CarProfile.allowed] is every request that car can ever be sent. There is no
 * write, clear, routine or programming request, and no way to add one from the screen or from a file.
 */

/** One way to reach a car: the kind of connection, the adapter setup for it, and what is read then. */
internal class Way(
    val wire: Wire,
    val setup: List<String>,
    /** Seconds between readings, and which are read then. 0 is every row. */
    val groups: List<Pair<Double, List<String>>>,
    /** Quiet time before this one is tried, in seconds. */
    val restS: Double = 0.0,
)

class CarProfile internal constructor(
    /** Saved in the settings and in every trip. Never change it. */
    val id: String,
    val name: String,
    /** Trips are called <filePrefix>_USB_<time>_<number>, so trips of two cars never mix. */
    val filePrefix: String,
    /** More than one when it is not known which connection the car has: they are tried in turn, until the car answers one. */
    internal val ways: List<Way>,
    /** The maker's own readings (Mode 22). */
    internal val own: Map<String, Ford> = emptyMap(),
    /** Reads trouble codes: 03 stored, 07 pending, 0A permanent. Clearing (04) is not possible. */
    internal val codeRequests: List<String>,
    /** Which saved readings of a freeze frame are asked for (Mode 02). */
    internal val saved: List<String> = emptyList(),
    /** Which of the car's own test results are asked for (Mode 06). Before CAN the answers mean something else on every car. */
    internal val tests: List<String> = emptyList(),
    /** Misfires of each cylinder, read during the drive from the car's own test results. Request and column. */
    internal val cylinderMisfires: Map<String, Sensor> = emptyMap(),
    /** The engine computer does not tell its voltage, so the adapter's own is recorded. */
    internal val plugVolts: Boolean = false,
    /** Lists of the maker's own Mode 01 readings, with the number of bytes in the answer. Asked after the standard ones. */
    internal val ownPages: Map<String, Int> = emptyMap(),
    /** Battery age and charge can be read from the body computer. */
    internal val hasBattery: Boolean = false,
    /** The car tells its own dash by itself how bright to be, and the adapter can listen to that. */
    val hasDimmer: Boolean = false,
    /** What the owner must know before plugging in. */
    val warning: String? = null,
    val cylinders: Int = 4,
    /** We have driven with this car and compared what it says. The app tells the owner of any other one once, where the car type is shown. */
    val tested: Boolean = false,
    /** A turbo petrol engine of Ford's EcoBoost family. */
    val ecoBoost: Boolean = false,
) {
    internal val keys: Set<String> = ways.flatMap { it.groups }.flatMapTo(LinkedHashSet()) { it.second }
    val hasOwn: Boolean get() = own.isNotEmpty()
    val hasTests: Boolean get() = tests.isNotEmpty()

    /**
     * The maker's own readings that may be asked with "1" behind them: the adapter then stops waiting after the first
     * reply, which makes them about three times as fast. All of these answers fit one frame. Left out is every one that
     * the extra digit could turn into something else should the adapter lose the first characters.
     */
    internal val quick: Set<String> = own.keys.filterTo(LinkedHashSet()) { harmful(it + "1").minus(harmful(it)).isEmpty() }

    /**
     * Every permitted request, spelled out in advance. The optional last digit only tells the adapter how many replies
     * to wait for. It is not sent to the car.
     */
    internal val allowed: Set<String> = HashSet<String>().apply {
        add("ATI")
        add("ATRV")
        for (way in ways) addAll(way.setup)
        if ("ATAT0" in this) add(OWN_PACE)
        addAll(PAGES)
        addAll(ownPages.keys)
        addAll(ON_REQUEST.keys)
        addAll(codeRequests)
        if (ways.any { it.wire is CanWire }) add(NUMBER)
        if (saved.isNotEmpty()) addAll(SAVED_PAGES + SAVED_CODE)
        addAll(saved)
        if (hasTests) addAll(TEST_PAGES)
        addAll(tests)
        addAll(cylinderMisfires.keys)
        addAll(keys)
        addAll(own.keys)
        addAll(quick.map { it + "1" })
        if (own.isNotEmpty()) {
            add(WHICH_CHIP)
            addAll((own.keys - quick).map(::directly))
            if (own.keys.containsAll(PACK)) addAll(PACKS)
        }
        if (hasBattery) {
            add(BODY)
            add(BODY_PAIR)
            addAll(ENGINE_PAIR)
            addAll(BATTERY_REQUESTS)
        }
        if (hasDimmer) addAll(EAR + DEFAULTS) // [LISTEN] is no request and never gets in here.
        for (way in ways) for ((_, keys) in way.groups) {
            for (chosen in 1 until (1 shl keys.size)) {
                val some = inOrder(keys.filterIndexed { i, _ -> ((chosen shr i) and 1) == 1 })
                if (some.size > way.wire.perRequest) continue
                val pids = some.joinToString("") { it.substring(2) }
                for (count in listOf("", "1", framesFor(some).toString())) add("01$pids$count")
            }
        }
    }

    /** The readings of one Mode 01 PID, or one of the maker's own, as columns of the CSV. */
    internal fun columns(key: String, interval: Double): List<Sensor> {
        own[key]?.let { return listOf(Sensor(key, it.header, it.name, it.interval, true, it.checked)) }
        val spec = STANDARD.getValue(key)
        if (spec.parts.isEmpty()) return listOf(Sensor(key, spec.header, spec.name, interval, spec.unproven))
        return spec.parts.map { Sensor(it.column, it.header, it.name, interval, false) }
    }

    /** The reading behind each column of this car's trips. The maker's own ones win, as in the recorder. */
    val columnsByHeader: Map<String, Sensor> by lazy { ((keys + own.keys).flatMap { columns(it, 0.0) } + cylinderMisfires.values + listOfNotNull(PLUG_VOLTS.takeIf { plugVolts })).associateBy { it.header } }

    override fun toString() = name
}

/** Clear, control, reset, session, security, write, routine and programming, by any of the standards. */
private val HARMFUL = setOf(0x04, 0x08, 0x10, 0x11, 0x14, 0x27, 0x28, 0x2C, 0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x34, 0x35, 0x36, 0x37, 0x3B, 0x3D, 0x83, 0x85, 0x87)

/** What can be left of a request that starts with such a service, if its first characters get lost. An odd last digit is the adapter's. */
internal fun harmful(request: String): Set<String> = (1 until request.length).map { request.drop(it) }
    .map { it.dropLast(it.length % 2) }.filterTo(HashSet()) { it.isNotEmpty() && it.take(2).toInt(16) in HARMFUL }

/** How many CAN frames the answer to a group takes. The first holds 6 bytes, the rest 7. */
internal fun framesFor(keys: List<String>): Int {
    val size = 1 + keys.sumOf { 1 + STANDARD.getValue(it).size }
    return if (size <= 7) 1 else 1 + (size - 6 + 6) / 7
}

/**
 * A group never starts with a reading from 40 on if it can be helped: "0142" without its first character is 14, clear codes.
 * Nor may such a reading follow one that ends in 0: what is left of 1042 can be 04, the older clear codes.
 */
internal fun inOrder(keys: List<String>): List<String> =
    if (keys.firstOrNull()?.get(2) != '4') keys else keys.firstOrNull { it[2] != '4' && it[3] != '0' }?.let { listOf(it) + (keys - it) } ?: keys

internal val PAGES = listOf("0100", "0120", "0140", "0160")

/** Warning light, and how many codes are stored. */
internal const val LAMP = "0101"

/** Distance driven with the warning light on, warm-ups since the codes were cleared, and distance since then. */
internal const val LAMP_KM = "0121"
internal const val WARM_UPS = "0130"
internal const val CLEARED = "0131"

/** Whether some readings use another scale than the standard one. All zero on most cars. Asked once, never on the Edge. */
internal const val RANGES = "014F"

/** Not part of the recording, with the number of bytes in the answer. All but the last only when the owner reads the codes. */
internal val ON_REQUEST = mapOf(LAMP to 4, LAMP_KM to 2, WARM_UPS to 1, CLEARED to 2, RANGES to 4)

/**
 * The car's own number, to tell the type from. Nothing else of Mode 09, and never a count digit behind it. What is left of it after
 * lost characters is 90 or 02, which reads nothing. Only on CAN: every car in the table has it, so an older one is not asked for
 * something nobody would use. See [Adapter.readNumber].
 */
internal const val NUMBER = "0902"

/**
 * The freeze frame: which code it belongs to, which readings it has, and the readings. The last 00 is the frame number.
 *
 * Left out on purpose, because of what would be left if the first characters got lost: load (020400 leaves 04, clear
 * codes), short trim of bank 2 (020800, 08 switches parts on), air flow (021000, 10 changes the session), throttle
 * (021100, 11 is a reset) and fuel level (022F00, 2F switches parts on). ProtocolTest checks every request for this.
 */
internal const val SAVED_CODE = "020200"
internal val SAVED_PAGES = listOf("020000", "022000", "024000")
internal val SAVED = listOf("020C00", "020D00", "020500", "020F00", "020B00", "020E00", "020300", "020600", "020700", "022300", "021F00", "023300", "024200", "024400")

/** The car's own test results: which it has, and those that Ford's public tables name for a four-cylinder with one bank. */
internal val TEST_PAGES = listOf("0600", "0620", "0640", "0660", "0680", "06A0")
internal val TESTS = listOf("0601", "0602", "0621", "0635", "0639", "063A", "063B", "063C", "063D", "0641", "0642", "0681", "06A1", "06A2", "06A3", "06A4", "06A5")

/**
 * What a V6 has besides: O2 sensors, their heaters, catalyst and fuel system of the second bank, and cylinders 5 and 6. The numbers
 * are the standard's. Cam timing of that bank (0636) is left out: without its first characters it is 36, a service that writes.
 */
private val SECOND_BANK = listOf("0605", "0606", "0622", "0645", "0646", "0682", "06A6", "06A7")

private fun testsFor(cylinders: Int) = when (cylinders) { 3 -> TESTS - "06A5"; 6 -> TESTS + SECOND_BANK; else -> TESTS }

/** The owner on 2026-12-26: the app "should be looking at which cylinder misfires". For up to six cylinders, see [misfiresFor]. */
internal val CYLINDER_MISFIRES: Map<String, Sensor> = (1..6).associate { "06A${it + 1}" to Sensor("06A${it + 1}", "MISSES_CYL$it (count)", "Misfires, cylinder $it", 20.0, true) }

private fun misfiresFor(cylinders: Int): Map<String, Sensor> = CYLINDER_MISFIRES.entries.take(cylinders).associate { it.toPair() }

/** The list that says which of them the car has. */
internal const val CYLINDER_PAGE = "06A0"

/** In a misfire result: counted on this drive, or on the last one while this one has none yet. The same number on every car. */
internal const val THIS_DRIVE = 0x0C

object Cars {
    /** Read on the real car since 2026-12-23. */
    val EDGE = edge("edge", "2017 Ford Edge 2.0L", "Edge", GROUPS, tested = true)

    /**
     * The same car and engine in the years around it: the same requests, and what one of them does not answer is left out. Only engine
     * load (0104) is not asked, as of no car we have not driven: without its first characters it is 04, clear codes. It has 0143 instead.
     */
    val EDGE20 = edge("edge20", "Ford Edge 2.0L EcoBoost, 2015 to 2018", "Edge20", GROUPS.map { (interval, keys) -> interval to keys - "0104" })

    private fun edge(id: String, name: String, filePrefix: String, groups: List<Pair<Double, List<String>>>, tested: Boolean = false) = CarProfile(
        id = id,
        name = name,
        filePrefix = filePrefix,
        ways = listOf(Way(Can, SETUP, groups)),
        own = FORD,
        codeRequests = listOf("03", "07", "0A"),
        saved = SAVED,
        tests = TESTS,
        cylinderMisfires = misfiresFor(4),
        hasBattery = true,
        hasDimmer = true,
        tested = tested,
        ecoBoost = true,
    )

    // One profile for each engine, whatever it is built into. Only what the standards define: Ford's own readings stay out until a car with that engine has answered them.
    val ECO10 = eco("10", "1.0L EcoBoost", 3)
    val ECO15T3 = eco("15t3", "1.5L EcoBoost, 3 cylinders", 3)
    val ECO15 = eco("15", "1.5L EcoBoost, 4 cylinders", 4)
    val ECO16 = eco("16", "1.6L EcoBoost", 4)
    val ECO20 = eco("20", "2.0L EcoBoost", 4)
    val ECO23 = eco("23", "2.3L EcoBoost", 4)
    val ECO27 = eco("27", "2.7L EcoBoost V6", 6)
    val ECO30 = eco("30", "3.0L EcoBoost V6", 6)
    val ECO35 = eco("35", "3.5L EcoBoost V6", 6)

    private fun eco(id: String, name: String, cylinders: Int) = CarProfile(
        id = "eco$id",
        name = "Ford $name",
        filePrefix = "Eco$id",
        ways = listOf(Way(Can, SETUP, MODERN)),
        codeRequests = listOf("03", "07", "0A"),
        saved = SAVED,
        tests = testsFor(cylinders),
        cylinderMisfires = misfiresFor(cylinders),
        cylinders = cylinders,
        ecoBoost = true,
    )

    /** The V6 (2.7 L), with two banks of cylinders. J1850 VPW according to the factory manual. What the car does not answer is left out. */
    val SEBRING = CarProfile(
        id = "sebring06",
        name = "2006 Chrysler Sebring V6",
        cylinders = 6,
        filePrefix = "Sebring",
        ways = listOf(Way(J1850, olderSetup("ATTP2") + WAIT, BASIC)),
        codeRequests = listOf("03", "07"), // 0A came with CAN.
        saved = SAVED + "020900",
        plugVolts = true,
    )

    /**
     * 2.4 L (2AZ-FE), one bank, air flow meter. One wire: the factory diagram shows CAN in the plug, but only for the
     * brakes, so the connection is named and never searched for. Which of the three dialects is not certain, so they are
     * tried in turn. Opening it takes 2 to 3 s, and the standard wants 55 ms between an answer and the next request.
     */
    val RAV4 = CarProfile(
        id = "rav404",
        name = "2004 Toyota RAV4 2.4L",
        filePrefix = "RAV4",
        ways = kLine(PLAIN_TOYOTA),
        codeRequests = listOf("03", "07"),
        saved = SAVED,
        plugVolts = true,
        ownPages = TOYOTA_PAGES,
        warning = "First time: parked, key on, engine off. Watch the ABS light. If a light comes on that was not on before, unplug the adapter.",
    )

    /**
     * 2.0 L turbo, four cylinders, one bank, Trionic 8 engine computer. MEASURED on 2026-02-04 with this adapter and the
     * owner's own flash program: that computer answers at 7E0 and 7E8, 11 bits, as the Edge's does. Only the standard
     * readings are asked for. Its own ones, and anything that writes, stay in the separate tuning project.
     */
    val SAAB = CarProfile(
        id = "saab93",
        name = "2006 Saab 9-3 2.0T",
        filePrefix = "Saab93",
        ways = listOf(Way(Can, SETUP, MODERN)),
        codeRequests = listOf("03", "07"), // 0A came with 2010.
        saved = SAVED,
        tests = SMART_TESTS + "06A5",
        warning = "First time: parked, key on, engine off.",
    )

    /** The petrol fortwo (451). CAN, no turbo, one bank. */
    val SMART451 = CarProfile(
        id = "smart451",
        name = "Smart fortwo 2008 to 2015, petrol",
        filePrefix = "Smart451",
        ways = listOf(Way(Can, SETUP, MODERN), Way(LongCan, LONG_SETUP, MODERN)),
        codeRequests = listOf("03", "07", "0A"),
        saved = SAVED,
        tests = SMART_TESTS,
        warning = NOT_ELECTRIC,
    )

    /** The petrol fortwo (453), with a turbo. */
    val SMART453 = CarProfile(
        id = "smart453",
        name = "Smart fortwo 2016 to 2017, petrol turbo",
        filePrefix = "Smart453",
        ways = listOf(Way(Can, SETUP, MODERN), Way(LongCan, LONG_SETUP, MODERN)),
        codeRequests = listOf("03", "07", "0A"),
        saved = SAVED,
        tests = SMART_TESTS,
        warning = NOT_ELECTRIC,
    )

    /**
     * Any other car with the OBD plug: only what the standards define. The connections are tried in turn, each with a
     * read and nothing else. CAN at 250k is left out: trying it on a car that runs at 500k disturbs its network.
     */
    val ANY = CarProfile(
        id = "any",
        name = "Any other car",
        filePrefix = "Car",
        ways = listOf(
            Way(Can, SETUP, MODERN), Way(LongCan, LONG_SETUP, MODERN),
            Way(PWM, olderSetup("ATTP1") + WAIT, PLAIN), Way(J1850, olderSetup("ATTP2") + WAIT, PLAIN, restS = 1.0),
        ) + kLine(PLAIN),
        codeRequests = listOf("03", "07", "0A"),
        plugVolts = true,
        warning = "$NOT_ELECTRIC First time: parked, key on, engine off. Finding the connection can take half a minute.",
    )

    val ALL: List<CarProfile> = listOf(EDGE, EDGE20, ECO10, ECO15T3, ECO15, ECO16, ECO20, ECO23, ECO27, ECO30, ECO35, SEBRING, RAV4, SAAB, SMART451, SMART453, ANY)

    fun byId(id: String?): CarProfile = ALL.firstOrNull { it.id == id } ?: EDGE

    /** The car a trip file belongs to. */
    fun ofFile(name: String): CarProfile = ALL.firstOrNull { name.startsWith(it.filePrefix + "_USB_") } ?: EDGE

    /** File names of finished trips, of any car. */
    val TRIP_NAME = Regex("(?:${ALL.joinToString("|") { it.filePrefix }})_USB_[A-Za-z0-9]{1,32}_[0-9a-f]{8}\\.csv")
}

// ---- cars before CAN -------------------------------------------------------------------------

/** The adapter knows the right request address of each of these connections itself. */
private fun olderSetup(connection: String) = listOf("ATE0", "ATM0", connection, "ATH1")

/** 136 ms instead of 102: these cars may take 100 ms to answer. */
private const val WAIT = "ATST22"

private val J1850 = Older(null, 0.0, check = Older::crc)

/** Older Fords. Told to stop waiting early, the adapter would leave answers unconfirmed and the car would send them again. */
private val PWM = Older(null, .1, counts = false, check = Older::crc)
private val ONE_WIRE = Older(6000, .055, check = Older::sum)

/** ISO 9141-2, and ISO 14230 with its slow and its fast start. After a failed start the standard wants 300 ms of rest. */
private fun kLine(groups: List<Pair<Double, List<String>>>): List<Way> =
    listOf("ATTP3", "ATTP4", "ATTP5").map { Way(ONE_WIRE, olderSetup(it), groups, restS = .3) }

/** The standard readings of such cars. They answer about 4 to 12 requests a second, so the first group is short. */
private val BASIC: List<Pair<Double, List<String>>> = listOf(
    0.0 to listOf("010C", "0104"),
    .5 to listOf("010D", "010B", "0111"),
    1.0 to listOf("0106", "0108", "010E"),
    2.0 to listOf("0107", "0109", "0105"),
    3.0 to listOf("0103", "010F", "0110"),
    3.0 to listOf("0114", "0115", "0118", "0119"),
)

/** The same for cars nobody has tried. Without 0104 and 0108: with two characters lost they are 04, clear codes, and 08. */
private val PLAIN: List<Pair<Double, List<String>>> = listOf(
    0.0 to listOf("010C", "010D"),
    .5 to listOf("010B", "0110", "0106"),
    1.0 to listOf("010E", "0111"),
    2.0 to listOf("0107", "0109", "0105"),
    3.0 to listOf("0103", "010F", "0134", "0124", "0114", "0115", "0118", "0119"),
)

/**
 * With Toyota's own readings. The gear asked for and the transmission input speed come in every row, next to engine and
 * road speed: a value from some seconds ago says nothing about a shift. What the car does not have is left out.
 */
private val PLAIN_TOYOTA: List<Pair<Double, List<String>>> =
    listOf(0.0 to PLAIN[0].second + listOf("01F7", "01F8", "01BB")) + PLAIN.drop(1) +
        listOf(1.0 to listOf("01FB", "01FE", "01FC", "01FD"), 3.0 to listOf("01F9", "01B4"))

/**
 * Which of its own readings a Toyota has: B1 to C0, C1 to E0 and E1 to FF. Never 01A0 to 01A5: with a character lost they
 * can leave A0 to A5, Toyota's own services, and one of those resets memory and registers keys.
 */
internal val TOYOTA_PAGES = linkedMapOf("01B0" to 2, "01C0" to 4, "01E0" to 4)

// ---- other cars with CAN ---------------------------------------------------------------------

private const val NOT_ELECTRIC = "Never on an electric Smart: asking the 2017 and newer one the wrong thing can leave it unable to drive."

/** As the Edge's, but for 29-bit addresses. The adapter's own request address goes to all computers at once. */
private val LONG_SETUP = listOf("ATE0", "ATM0", "ATTP7", "ATCAF1", "ATH1", "ATAT0", "ATST22")

/** The standard's own tests: O2 sensors, catalyst, misfires of three cylinders. */
private val SMART_TESTS = listOf("0601", "0602", "0621", "06A2", "06A3", "06A4")

/**
 * Standard readings of cars with CAN. The order inside each group leaves the least that could be another request if the
 * first characters got lost, and keeps the first answer to two frames.
 */
private val MODERN: List<Pair<Double, List<String>>> = listOf(
    0.0 to listOf("010C", "010B", "010E", "0145", "0143"),
    .5 to listOf("010D", "0106", "0149", "0144", "0115", "0103"),
    .5 to listOf("0124", "0134", "0114"),
    1.0 to listOf("015C", "0105", "0107", "0142", "0110", "010F"),
    2.0 to listOf("0109", "0108", "0118", "0119"),
    2.0 to listOf("015E", "015B", "013C", "010A", "0123"),
    10.0 to listOf("0133", "012F", "0146", "011F"),
)

// ---- 2017 Ford Edge --------------------------------------------------------------------------

// Adapter configuration only. Disable protocol memory, use 11-bit HS-CAN, preserve response
// headers, and request the engine controller explicitly.
// A fixed waiting time of 136 ms: left to itself the adapter waits less and less after quick answers and then ends long
// ones after their first part. Measured on the car on 2026-12-23: 14 of 123 cut, and 0 of 104 with these two. The number
// is chosen for what is left if its first characters get lost: 22 alone is a request without a subject, which reads nothing.
internal val SETUP = listOf("ATE0", "ATM0", "ATTP6", "ATCAF1", "ATH1", "ATSH7E0", "ATAT0", "ATST22")

/** Asks an OBDLink for its chip. Any other adapter says "?". Not a request to the car. */
internal const val WHICH_CHIP = "STI"

/**
 * One of the maker's own readings by the chip's long command, which ends the wait after one reply without a digit behind
 * the code. For the readings that such a digit could turn into something else. What is left of this one after lost
 * characters has a comma or a colon in it, which is no request.
 */
internal fun directly(key: String) = "STPX D:$key,R:1"

/** Three codes in one request, chosen so that nothing left of it could be a service that changes anything. A trial only: their values are not recorded. */
internal val PACK = listOf("220548", "2205FC", "221E1C")

/** It is not known whether the chip counts replies or their frames, of which this answer has two. */
internal val PACKS = listOf(1, 2).map { "STPX D:22${PACK.joinToString("") { key -> key.drop(2) }},R:$it" }

// The body computer, which watches the battery. MEASURED on 2026-12-23: FORScan read these two on this car with this adapter.
/** From here on requests go to the body computer. The full setup afterwards leads back to the engine computer. */
internal const val BODY = "ATSH726"

/** Tells the chip where the body computer answers from, as FORScan did. Only when it does not work without. */
internal const val BODY_PAIR = "STCAFCP726,72E"

/** Undoes [BODY_PAIR], as FORScan did. */
internal val ENGINE_PAIR = listOf("STCCFCP", "STCAFCP7E0,7E8")

/** Days in service and state of charge, with the number of bytes. */
internal const val BATTERY_DAYS = "224027"
internal const val BATTERY_CHARGE = "224028"
internal val BATTERY = linkedMapOf(BATTERY_DAYS to 2, BATTERY_CHARGE to 1)
internal val BATTERY_REQUESTS: Set<String> = BATTERY.keys + BATTERY.keys.map(::directly)

/**
 * For the dash light, which the body computer sends twice a second to whoever listens (3B3). MEASURED on this car on 2026-12-31: byte 3 is the level.
 * Frames as they are, silent, so that the adapter does not even confirm what it hears, and only that one message.
 * All are for the adapter itself. What is left of the last one after lost characters asks a computer to write nothing, which each of them refuses.
 */
internal val EAR = listOf("ATCAF0", "ATCSM1", "ATCRA3B3")

/** Passes on what it hears, until it is sent any character. Only [Adapter.hearDash] uses it, right after [EAR]. */
internal const val LISTEN = "ATMA"

/** The adapter's own settings. Undoes [EAR], or the adapter would go on hiding every answer of the engine computer. The whole setup follows. */
internal const val DEFAULTS = "ATD"

/** Undoes ATAT0 while codes are read. */
internal const val OWN_PACE = "ATAT1"

// CAN allows six PIDs in one Mode 01 request. Each group has its own refresh interval in
// seconds: 0 is every row, the others are slower-moving readings. Every reading has one place
// here. The first group sets the row rate: its answer just fits two frames, and the car needs 31 ms for each (measured
// 2026-12-23). The order inside a group leaves the least that could be another request if the first characters got lost.
internal val GROUPS: List<Pair<Double, List<String>>> = listOf(
    0.0 to listOf("010C", "0104", "010B", "010E", "0111"),
    .25 to listOf("0123", "0134", "010D", "0106", "0144", "0149"),
    .5 to listOf("0170"),
    1.0 to listOf("016D"),
    1.0 to listOf("015C", "0162", "0105", "0107", "0142", "0103"),
    2.0 to listOf("013C", "010F", "0115", "012E"),
    5.0 to listOf("0154", "011F", "0143"),
    30.0 to listOf("0133", "012F", "0146"),
)

/**
 * One Ford enhanced reading (Mode 22). Codes and scales: OBDb Ford-Edge list and Ford Edge Forum.
 * They are for the Edge in general. Those marked [checked] were compared with FORScan on this car.
 *
 * How often each is read comes from measurements (tools/rank_rates.py, DATA.md). Until 0.6.0 the list asked for 1.5 s of
 * reading in every second, so everything came about four times too late. Now what moves fast comes often while the engine
 * works hard, temperatures every 5 to 10 s, and counters once in minutes.
 */
internal class Ford(
    val header: String,
    val name: String,
    val interval: Double,
    val size: Int = 2,
    val scale: Double = 1.0,
    val offset: Double = 0.0,
    val signed: Boolean = false,
    /** On 2026-12-23 FORScan showed the same number from the same answer of this car, and it was not just a zero. */
    val checked: Boolean = false,
    val used: Int = size, // leading bytes that hold the value, when not all of them
    /** Seconds between readings while the engine works hard, see [Effort]. */
    val hard: Double = interval,
    /**
     * Read right after this reading and never alone. MEASURED on FORScan's fast drives: the changes of the rail pressure and
     * its target agree to 0.96 when read together, 0.53 when read 1 s apart, and not at all from 2 s on.
     */
    val beside: String? = null,
)

/**
 * What is left of the maker's own readings when the car is asked less, and the seconds between two readings, at work too:
 * what the dials, the health page and the analysis use. One that is read beside another has the same time as that one.
 */
internal val LIGHT: Map<String, Double> = mapOf(
    "22033E" to 1.4, "220466" to 1.4, // boost and its target
    "221E14" to 1.3, "221E35" to 1.3, // converter slip and its target
    "2203DC" to 3.0, // rail target
    "221E12" to 3.0, "221E19" to 10.0, "221E1C" to 10.0, // gear and fluid
    // Those of 30 s and more come sooner when [Focus] has a reason: wastegate and knock under boost, the alternator when the voltage is low.
    "220462" to 30.0, "2203CA" to 15.0, "2205FC" to 10.0, "2203E8" to 120.0, // wastegate, charge air, cylinder head, octane
    "220345" to 10.0, "2205AC" to 60.0, "2205AD" to 60.0, "2205AE" to 60.0, "2205AF" to 60.0, // misfires and knock
    "220378" to 60.0, "220551" to 60.0, // alternator
    "22054B" to 600.0, "22DD01" to 300.0, // oil life and odometer
)

internal val FORD: Map<String, Ford> = linkedMapOf(
    "22033E" to Ford("TCBP (kPa)", "Throttle inlet pressure", 1.0, scale = .0076285, checked = true, hard = .3),
    "220466" to Ford("TCBP_DSD (kPa)", "Throttle inlet pressure target", 1.0, scale = 1.0 / 128, checked = true, hard = .3, beside = "22033E"),
    "2203DC" to Ford("FRP_DSD (kPa)", "Fuel rail target", 1.0, scale = 10.0, checked = true, hard = .5, beside = "0123"),
    "221E14" to Ford("TC_SLIPACT (1/min)", "Converter slip", 1.0, scale = .25, signed = true, checked = true, hard = .7),
    "221E12" to Ford("GEARCODE (code)", "Gear code", 1.0, size = 1),
    "220318" to Ford("CAMIN_ACT (deg)", "Intake cam", 10.0, scale = 1.0 / 16, signed = true, checked = true),
    "2203BC" to Ford("CAMIN_DSD (deg)", "Intake cam target", 10.0, scale = 1.0 / 16, signed = true, beside = "220318"),
    "220319" to Ford("CAMEX_ACT (deg)", "Exhaust cam", 10.0, scale = 1.0 / 16, signed = true, checked = true),
    "2203BB" to Ford("CAMEX_DSD (deg)", "Exhaust cam target", 10.0, scale = 1.0 / 16, signed = true, beside = "220319"),
    "220307" to Ford("LPFP_DUTY (%)", "Low-pressure fuel pump duty", 10.0, scale = .0030517578, checked = true),
    "220548" to Ford("LPFP_ACT (kPa)", "Low-pressure fuel", 2.0, scale = .5, signed = true, checked = true),
    "220462" to Ford("WGDC (%)", "Wastegate duty", 2.0, scale = .0030517578, hard = 1.0),
    "2203BD" to Ford("LAMBDA_CORR (ratio)", "Closed-loop fuel correction", 10.0, scale = 1.0 / 8192, signed = true, checked = true),
    "22041F" to Ford("LPFP_DSD (kPa)", "Low-pressure fuel target", 10.0, size = 1, scale = 3.0, checked = true, beside = "220548"),
    "2205FC" to Ford("CHT2 (°C)", "Cylinder head, sensor 2", 5.0, scale = 1.0 / 64, signed = true, checked = true),
    "2203CA" to Ford("CHARGETEMP (°C)", "Manifold charge temperature", 5.0, size = 1, offset = -40.0, checked = true, hard = 2.0),
    "221E1C" to Ford("TFT (°C)", "Transmission fluid", 10.0, scale = 1.0 / 16, signed = true, checked = true),
    "2203E8" to Ford("OCTADJ (ratio)", "Octane adjust ratio", 30.0, scale = 1.0 / 16384, signed = true, hard = 10.0),
    // Added 2026-12-23 from the same OBDb lists. Slow, so that the ones above keep their pace. No request here may leave
    // "clear codes" (04) or a reset (11) when its first characters get lost: ProtocolTest checks that.
    "220345" to Ford("MISSES (count)", "Misfires, this drive", 10.0, size = 4),
    "2205AC" to Ford("KNOCK_CYL1 (count)", "Knock counter, cylinder 1", 30.0, size = 1, checked = true, hard = 20.0),
    "2205AD" to Ford("KNOCK_CYL2 (count)", "Knock counter, cylinder 2", 30.0, size = 1, checked = true, hard = 20.0),
    "2205AE" to Ford("KNOCK_CYL3 (count)", "Knock counter, cylinder 3", 30.0, size = 1, checked = true, hard = 20.0),
    "2205AF" to Ford("KNOCK_CYL4 (count)", "Knock counter, cylinder 4", 30.0, size = 1, checked = true, hard = 20.0),
    "2203EC" to Ford("IGN_CORR1 (deg)", "Spark correction, cylinder 1", 5.0, scale = 1.0 / 512, signed = true, hard = 2.0),
    "221E35" to Ford("SLIP_DSD (1/min)", "Converter slip target", 1.0, scale = .25, signed = true, checked = true, hard = .7, beside = "221E14"),
    "221E1A" to Ford("TRANSP_DSD (kPa)", "Transmission pressure target", 10.0, scale = 2.0, signed = true, checked = true, hard = 5.0),
    "22031A" to Ford("CAMIN_ERR (deg)", "Intake cam off target", 60.0, scale = 1.0 / 16, signed = true, checked = true),
    "22031B" to Ford("CAMEX_ERR (deg)", "Exhaust cam off target", 60.0, scale = 1.0 / 16, signed = true, checked = true),
    "220316" to Ford("CAMIN_DUTY (%)", "Intake cam solenoid", 30.0, scale = .0030517578),
    "220317" to Ford("CAMEX_DUTY (%)", "Exhaust cam solenoid", 30.0, scale = .0030517578),
    "220338" to Ford("TPLEARN (deg)", "Throttle, learned correction", 300.0, scale = 1.0 / 512, signed = true, checked = true),
    "220393" to Ford("ACPRESS (kPa)", "Air conditioning pressure", 30.0, scale = 2.0, checked = true),
    "22099B" to Ford("ACON (code)", "Air conditioning compressor", 30.0, used = 1), // 1 is on.
    "220378" to Ford("GENDUTY (%)", "Alternator control", 30.0, scale = .003052, checked = true),
    "220707" to Ford("SHUTTER_DSD (%)", "Grille shutter target", 30.0, size = 1, scale = 100.0 / 255, checked = true),
    "220580" to Ford("SHUTTER (%)", "Grille shutter", 30.0, size = 1, scale = 100.0 / 255, checked = true, beside = "220707"),
    "22054B" to Ford("OILLIFE (%)", "Engine oil life left", 600.0, size = 1, checked = true),
    "22DD01" to Ford("ODO (km)", "Odometer", 300.0, size = 3, checked = true),
    // Found on 2026-12-23 by watching what FORScan asks this car and what it shows. Left out although they work: 220403,
    // 220404 (knock sensors) and 220308 (idle target), which can leave "clear codes" (04) or a control request (08).
    "221E19" to Ford("GEAR_RATIO (ratio)", "Gear ratio", 5.0, scale = 1.0 / 4096, checked = true, hard = 2.0),
    "220551" to Ford("ALT_AMPS (A)", "Alternator current", 10.0, scale = 1.0 / 64, checked = true),
    "2205B3" to Ford("WG_PRESS (kPa)", "Wastegate actuator pressure", 10.0, size = 1, scale = .5, checked = true, hard = 2.0),
    "22091A" to Ford("ETC_DSD (deg)", "Throttle plate target", 10.0, scale = 1.0 / 512, signed = true, checked = true, hard = 5.0),
    "22093C" to Ford("ETC_ACT (deg)", "Throttle plate", 10.0, scale = 1.0 / 512, signed = true, checked = true, hard = 5.0, beside = "22091A"),
    // FORScan rounds it to 0.1 kPa, too coarse to prove the scale.
    "22062A" to Ford("CRANKCASE (kPa)", "Crankcase pressure", 10.0, scale = 1.0 / 512, signed = true, hard = 5.0),
    "221E0A" to Ford("LINE_PC (kPa)", "Transmission line pressure control", 10.0, size = 1, scale = 2.0, checked = true, hard = 5.0, beside = "221E1A"),
    // What the car noted when it last saw a misfire.
    "2216D3" to Ford("MISFIRE_RPM (1/min)", "Last misfire: engine speed", 300.0, scale = .25, checked = true),
    "2216D4" to Ford("MISFIRE_LOAD (%)", "Last misfire: load", 300.0, scale = .0030517578, checked = true),
    "2203B1" to Ford("MISFIRE_TP (%)", "Last misfire: throttle", 300.0, scale = 1.0 / 512, checked = true),
    "2216D8" to Ford("MISFIRE_RUN (s)", "Last misfire: time since the start", 300.0, size = 1, checked = true),
    "2216D7" to Ford("MISFIRE_SOAK (min)", "Last misfire: parked before that start", 300.0, scale = .5, checked = true),
    // Added 2026-12-23 from owners' lists for other Fords with this engine family, and OBDb. Not tried on this car yet: one
    // that it does not know, or whose answer has another length, is left out at the start of the trip.
    "221E16" to Ford("GEAR_MEAS (ratio)", "Gear ratio, measured", 5.0, scale = 1.0 / 4096, hard = 2.0, beside = "221E19"),
    "2216DC" to Ford("MISFIRE_DRIVES (count)", "Drives since the last misfire", 300.0),
    "2216DD" to Ford("MISFIRE_READY (code)", "Misfire check, wheel learned", 300.0, size = 1),
    "220382" to Ford("ROUGH_CYL1 (ratio)", "Cylinder 1 push", 10.0, size = 1, scale = 1.0 / 64, signed = true),
    "220388" to Ford("ROUGH_CYL2 (ratio)", "Cylinder 2 push", 10.0, size = 1, scale = 1.0 / 64, signed = true, beside = "220382"),
    "22038A" to Ford("ROUGH_CYL3 (ratio)", "Cylinder 3 push", 10.0, size = 1, scale = 1.0 / 64, signed = true, beside = "220388"),
    "22038B" to Ford("ROUGH_CYL4 (ratio)", "Cylinder 4 push", 10.0, size = 1, scale = 1.0 / 64, signed = true, beside = "22038A"),
    // Engine oil: 221310 was tried on 2026-12-26 and refused. FORScan has no oil temperature for this car either. See OilEstimate.
)
