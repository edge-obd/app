package com.edge.app

import android.content.Context
import com.edge.core.CarProfile
import com.edge.core.Cars

/** What a dial can show. */
enum class Show(vararg val parts: Show) {
    COOLANT, TRANSMISSION, BOOST, FUEL_RAIL, FUEL_TRIM, BATTERY, ENGINE_SPEED, GEAR, CONVERTER_SLIP, SPARK, INTAKE_AIR,

    /** Shared dials: coolant, transmission and engine oil on one scale, boost inside the slip, and rail pressure inside the fuel trim. */
    TEMPERATURES(COOLANT, TRANSMISSION), SLIP_AND_BOOST(CONVERTER_SLIP, BOOST), FUEL(FUEL_TRIM, FUEL_RAIL),
}

/** What a car must tell before a part of a shared dial counts as shown. The other parts come with every car that has the dial. */
private val TOLD_AS = mapOf(Show.TRANSMISSION to "TFT (°C)", Show.CONVERTER_SLIP to "TC_SLIPACT (1/min)")

/**
 * What the app shows and says about one car: its limits, its dials and which parts to look at. How the car is asked is
 * in its [CarProfile]. A new car needs one of each and nothing else.
 */
class CarGuide(
    val car: CarProfile,
    val limits: Limits,
    /** Has a turbo, so boost is checked. */
    val turbo: Boolean,
    private val parts: Map<Sign, String>,
    /** The car's own readings are known: transmission, converter slip and fuel rail target get their dials and checks. */
    val ownReadings: Boolean = false,
    /** Gives no oil temperature, and [com.edge.core.OilEstimate] is made for its engine. */
    val oilFromOthers: Boolean = false,
    /** Known steps of the automatic: trips say which gears were used. */
    val gearbox: Gearbox? = null,
    /** The dials, the most telling for this car and its known trouble. An even number, so each row is full, or three. */
    val dials: List<Show> = listOf(Show.COOLANT, Show.FUEL_TRIM, Show.BATTERY, if (turbo) Show.BOOST else Show.ENGINE_SPEED),
    /** What the Readings page draws. */
    val graphs: List<Graph> = Graphs.OTHER,
) {
    val gauges = Gauges(limits)

    /** On a dial of its own or on a shared one. */
    fun shows(what: Show) = dials.any { it == what || what in it.parts && (TOLD_AS[what]?.let { header -> told(header) } ?: true) }

    /** The car counts misfires for each cylinder. */
    val misfires: Boolean = ownReadings || told("MISSES_CYL1 (count)")

    /** A V6: each side has a fuel trim of its own. */
    val twoBanks: Boolean = car.cylinders == 6 && told("STFT2 (%)")

    private fun told(header: String) = header in car.columnsByHeader

    /** Where to look first. A hint and not a verdict: one sign can have many causes. */
    fun partsFor(sign: Sign): String? = parts[sign]
}

/** What a trip can show that points at parts. */
enum class Sign { COOLANT_HOT, COOLANT_COLD, TRANS_HOT, VOLTS_LOW, VOLTS_HIGH, LEAN, LEAN_AT_IDLE, LEAN_IN_BOOST, RICH, SHIFT_NOT_FOLLOWED, SHIFT_NOT_ASKED }

/** Provisional limits. They are not proven for any of the cars. */
class Limits(
    val coolantCold: Double = 70.0,
    val coolantOver: Double,
    /** Yellow from here on, red from [coolantOver]. */
    val coolantWatch: Double = coolantOver - 3,
    val transCold: Double = 74.0,
    val transWatch: Double = 96.0,
    val transOver: Double = 105.0,
    /** Engine oil. ASSUMED: no maker's figure was found for this engine. Only the color of its bar goes by them, no warning. */
    val oilCold: Double = 70.0,
    /** ASSUMED too: where the oil has done its warming up. */
    val oilWorking: Double = 80.0,
    val oilWatch: Double = 120.0,
    val oilOver: Double = 130.0,
    /** With the engine on. MEASURED on 2026-12-27: with a full battery the Edge lets it fall to 12.1 V for a while on purpose, so 12.4 warned for nothing. */
    val voltsLow: Double = 12.0,
    val voltsBad: Double = 10.0,
    /** The highest charging voltage any of the factory manuals seen so far gives. */
    val voltsHigh: Double = 15.1,
    /** Either way from zero. Amber from 8 for long-term trim. The owner wanted more room before the red: 15, not 12. */
    val trimWatch: Double = 8.0,
    val trimOver: Double = 15.0,
    /** How far below zero while the engine warms up, see [ColdEngine]. MEASURED on the Edge in 19 cool starts: never below -20 for longer than a second. ASSUMED for other cars. */
    val trimColdWatch: Double = 20.0,
    val trimColdOver: Double = 25.0,
    /** Converter slip while it is to hold, rpm. The same figures as in the check of a finished trip. */
    val slipWatch: Double = 100.0,
    val slipOver: Double = 200.0,
    /** Where a warm engine and transmission usually are. Not limits, see Expected.kt. */
    val coolantUsual: ClosedFloatingPointRange<Double> = 82.0..102.0,
    val transUsual: ClosedFloatingPointRange<Double> = 75.0..92.0,
    /** The end of the scale for the fuel rail, in thousands of PSI. Not a limit. The highest on the Edge was 2.94. */
    val railTop: Double = 4.0,
)

object Guides {
    /** For every EcoBoost engine, from the project's failure playbook for the 2.0L: a small turbo engine with direct injection fails in the same places. */
    private val ECOBOOST_PARTS = mapOf(
        Sign.COOLANT_HOT to "coolant level first, engine cold: such an engine can lose coolant into a cylinder without a puddle below. Then thermostat, fans and their relays, water pump, radiator, grille shutters.",
        Sign.COOLANT_COLD to "thermostat, it may stay open.",
        Sign.VOLTS_LOW to "battery, its cables and grounds, then alternator and belt.",
        Sign.VOLTS_HIGH to "alternator and its control, battery sensor and grounds.",
        Sign.LEAN_AT_IDLE to "intake hoses and gaskets, crankcase vent (PCV) hose, brake booster hose, purge valve.",
        Sign.LEAN to "air leaks behind the throttle, low-pressure fuel pump, front O2 sensor.",
        Sign.LEAN_IN_BOOST to "charge pipes and clamps, high-pressure fuel pump and injectors, low-pressure fuel pump. A worn plug or a weak coil that misfires under boost reads as lean too.",
        Sign.RICH to "purge valve stuck open, a leaking injector, fuel in the engine oil.",
    )

    /** Limits from the project's own documents. Parts from the project's failure playbook. */
    val EDGE = edge(Cars.EDGE)

    /** The same engine and transmission in the years around it, so the same limits. MEASURED only on the 2017 one. */
    val EDGE20 = edge(Cars.EDGE20)

    private fun edge(car: CarProfile) = CarGuide(
        // MEASURED on 2026-12-23: warm coolant 82 to 84 °C driving, 93 to 100 standing.
        // Transmission MEASURED on 2026-12-24: levels off near 99 °C at 110 to 120 km/h with 9 °C outside, converter locked. Ford gives no
        // range for this transmission in what was read. ASSUMED: yellow from 104, red from 110 (230 °F). Trim: the owner asked for more room.
        car, Limits(
            coolantOver = 108.0, coolantWatch = 102.0, coolantUsual = 82.0..98.0,
            transWatch = 104.0, transOver = 110.0, transUsual = 80.0..100.0, trimWatch = 10.0, trimOver = 20.0,
        ), turbo = true,
        ECOBOOST_PARTS + mapOf(
            Sign.COOLANT_HOT to "coolant level first, engine cold (this engine is known for coolant leaking into the cylinders). Then thermostat, water pump, fans, radiator, grille shutters.",
            Sign.COOLANT_COLD to "thermostat, it may stay open. Some cars got a cooler type, so compare with earlier trips.",
            Sign.TRANS_HOT to "transmission fluid and its cooler, torque converter clutch.",
            Sign.LEAN_IN_BOOST to "high-pressure fuel pump and injectors, low-pressure fuel pump, charge pipes and clamps.",
        ),
        ownReadings = true,
        oilFromOthers = true,
        // Coolant for the leak into the cylinders, fuel rail for the pressure that was under its target on both rides, slip for a
        // transmission with this many km. The owner chose three shared dials on 2026-12-25. Misfires were 0 to 7 a ride, so they are a number at the bottom and not a dial.
        // The owner's choice of 2026-12-25: the same three beside each other and upright.
        dials = listOf(Show.TEMPERATURES, Show.SLIP_AND_BOOST, Show.FUEL),
        graphs = Graphs.EDGE,
    )

    /**
     * The other EcoBoost engines, by the standard readings alone. The same three dials as the Edge: where that one has transmission and
     * slip, these have spark timing and intake air, which say how hard the engine computer has to hold back.
     * No figures from Ford for each engine here: the limits are the wide ones used for the other cars, and the rail scale is ASSUMED.
     */
    private val ECOBOOST = Cars.ALL.filter { it.ecoBoost && it !== Cars.EDGE && it !== Cars.EDGE20 }.map { car ->
        CarGuide(
            car, Limits(coolantOver = 110.0, railTop = 6.0), turbo = true, ECOBOOST_PARTS,
            dials = listOf(Show.TEMPERATURES, Show.SLIP_AND_BOOST, Show.FUEL),
            graphs = listOf(Graph("Boost", "PSI", 1, 6.0, Trace("Boost") { _, d -> psi(d.boost) }), Graph("Fuel rail", K_PSI, 2, .6, Trace("Pressure") { _, d -> kpsi(d.rail.value) })) +
                Graphs.SAAB.filter { it.title != "Boost" && it.title != "Throttle and load" } +
                listOfNotNull(Graph("Fuel trim, bank 2", "%", 1, 10.0, Trace("Short and long") { _, d -> d.trimBank2 }).takeIf { car.cylinders == 6 }),
        )
    }

    private val BASIC_PARTS = mapOf(
        Sign.COOLANT_HOT to "coolant level first, engine cold. Then radiator fans and their relays, thermostat, water pump, radiator.",
        Sign.COOLANT_COLD to "thermostat, it may stay open.",
        Sign.VOLTS_LOW to "battery, its cables and grounds, then alternator and belt.",
        Sign.VOLTS_HIGH to "alternator and its regulator, battery and grounds.",
        Sign.LEAN_AT_IDLE to "intake hoses and gaskets, crankcase vent (PCV) hose, brake booster hose, purge valve.",
        Sign.LEAN to "air leaks behind the throttle, fuel pressure and filter, front O2 or air-fuel sensor.",
        Sign.RICH to "purge valve stuck open, a leaking injector, front O2 or air-fuel sensor.",
    )

    /**
     * The 2.7 L V6. Factory manual: thermostat holds 88 to 93 °C, fans on at 104 °C and at full speed from 110 °C, charging
     * 13.5 to 14.7 V. The water pump inside the engine is from repair guides and owners, not from a Chrysler bulletin.
     */
    val SEBRING = CarGuide(
        Cars.SEBRING, Limits(coolantOver = 110.0, coolantUsual = 88.0..104.0), turbo = false,
        BASIC_PARTS + mapOf(
            Sign.COOLANT_HOT to "coolant level first, engine cold, and the oil: this V6 has its water pump inside, driven by the timing chain, and a worn one can leak coolant into the oil (milky). Then fans and their relays, thermostat, radiator.",
            Sign.LEAN to "air leaks behind the throttle (both banks lean), fuel pressure and filter, the front O2 sensor of the lean bank.",
        ),
    )

    /** Owner's manual and factory manual figures for the 2.4 L. Its front sensor is an air-fuel sensor: its voltage hardly swings, and that is normal. */
    val RAV4 = CarGuide(
        Cars.RAV4, Limits(coolantOver = 105.0), turbo = false,
        BASIC_PARTS + mapOf(
            Sign.COOLANT_HOT to "coolant level first, engine cold. Losing coolant at the back of the engine: head bolt threads (Toyota bulletin SB-0015-11). Then fans and their relays, thermostat, water pump.",
            Sign.LEAN to "air flow sensor (clean it first), air leaks behind the throttle, fuel pressure, front air-fuel sensor.",
            Sign.TRANS_HOT to "transmission fluid level, color and smell, its cooler, a slipping converter or worn clutches.",
            Sign.SHIFT_NOT_FOLLOWED to "transmission fluid first (Type T-IV). Then measure the shift solenoid coils at the transmission plug, cold and hot. Then valve body and clutches. A bad output of the engine computer looks the same here: measure the voltage at the plug before buying any of them.",
            Sign.SHIFT_NOT_ASKED to "what the engine computer goes by: coolant temperature, throttle, input and gear shaft speed sensors, selector and overdrive switch. Then its power and grounds. The computer itself last.",
        ),
        // U140F and U241E have the same steps. Top gear is about 21.6 rpm per km/h with front-wheel drive and 24.2 with four-wheel drive, CALCULATED.
        gearbox = Gearbox(listOf(3.87, 2.15, 1.39, 1.0), 19.5..26.5),
        // For the shift that goes wrong. Fuel trim, because the codes it has now are about the fuel vapor system.
        dials = listOf(Show.COOLANT, Show.TRANSMISSION, Show.GEAR, Show.CONVERTER_SLIP, Show.ENGINE_SPEED, Show.FUEL_TRIM),
        graphs = Graphs.RAV4,
    )

    /**
     * The 2.0 L turbo (B207) with a Trionic 8 engine computer. No figures from Saab's own manual here: the limits are the
     * wide ones used for the other cars.
     */
    val SAAB = CarGuide(
        Cars.SAAB, Limits(coolantOver = 110.0), turbo = true,
        BASIC_PARTS + mapOf(
            Sign.COOLANT_HOT to "coolant level first, engine cold. Then radiator fans and their relays, thermostat, water pump, radiator.",
            Sign.LEAN to "air leaks behind the throttle, charge air hoses and clamps, air flow sensor, fuel pressure, front O2 sensor.",
            Sign.LEAN_IN_BOOST to "fuel pressure and pump, injectors, charge air hoses and clamps, turbo bypass valve.",
        ),
        // Spark timing and intake air next to boost: how hard the engine computer has to hold back.
        dials = listOf(Show.BOOST, Show.ENGINE_SPEED, Show.SPARK, Show.INTAKE_AIR, Show.COOLANT, Show.FUEL_TRIM),
        graphs = Graphs.SAAB,
    )
    val SMART451 = CarGuide(Cars.SMART451, Limits(coolantOver = 110.0), turbo = false, BASIC_PARTS)
    val SMART453 = CarGuide(Cars.SMART453, Limits(coolantOver = 110.0), turbo = true, BASIC_PARTS + (Sign.LEAN_IN_BOOST to "fuel pressure, injectors, charge pipes and clamps."))

    /** Wide limits: only what is unusual for most cars. */
    val ANY = CarGuide(Cars.ANY, Limits(coolantOver = 118.0, voltsLow = 12.0, voltsHigh = 15.5, trimWatch = 15.0, trimOver = 25.0), turbo = false, BASIC_PARTS)

    private val all = listOf(EDGE, EDGE20) + ECOBOOST + listOf(SEBRING, RAV4, SAAB, SMART451, SMART453, ANY)

    fun of(car: CarProfile): CarGuide = all.firstOrNull { it.car === car } ?: EDGE

    /** The guide for the car a trip file came from. */
    fun ofTrip(fileName: String): CarGuide = of(Cars.ofFile(fileName))
}

/** One trouble code in words. */
data class CodeText(val code: String, val urgency: String, val title: String, val parts: String)

/**
 * The texts in assets/codes.tsv, made by tools/make_codes.py from the project's code list. For standard codes that are not
 * in there, [more] gives the titles of the public OBDex list (tools/make_more_codes.py). Both are searched line by line:
 * there are thousands, and only a handful is ever looked up.
 */
class CodeBook(private val lines: List<String>, more: () -> List<String> = { emptyList() }) {
    constructor(context: Context) : this(read(context, "codes.tsv"), { read(context, "codes_more.tsv") })

    private val more by lazy(more)

    /** Falls back to what the code's first digits say. Nothing is made up. */
    fun of(car: CarProfile, code: String): CodeText = own((if (car === Cars.EDGE20) Cars.EDGE else car).id, code) ?: own("*", code) // The same car, so the same texts.
        ?: more.firstOrNull { it.startsWith("$code\t") }?.let { CodeText(code, "", it.substringAfter('\t'), "") } ?: CodeText(code, "", areaOf(code), "")

    private fun own(car: String, code: String): CodeText? = lines.firstOrNull { it.startsWith("$car\t$code\t") }?.split("\t")
        ?.takeIf { it.size == 5 }?.let { (_, _, urgency, title, parts) -> CodeText(code, urgency, title, parts) }

    private fun areaOf(code: String): String {
        val area = when {
            code.length != 5 -> null
            code[0] == 'C' -> "chassis"
            code[0] == 'B' -> "body"
            code[0] == 'U' -> "communication between computers"
            code[1] == '1' -> "the maker's own code"
            else -> when (code[2]) {
                '0', '1', '2' -> "fuel and air"
                '3' -> "ignition or misfire"
                '4' -> "emission controls"
                '5' -> "speed, idle or inputs"
                '6' -> "engine computer and its outputs"
                '7', '8', '9' -> "transmission"
                else -> null
            }
        }
        return "No description here" + if (area == null) "." else ". Area: $area."
    }

    private companion object {
        fun read(context: Context, name: String) = context.assets.open(name).bufferedReader().use { it.readLines() }
    }
}
