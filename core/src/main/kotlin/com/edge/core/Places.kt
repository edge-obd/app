package com.edge.core

/* Where in the car each reading belongs, which readings belong together, and what is worked out from several. Data only: a new car adds lines here. */

/** The name without its unit: "TCBP (kPa)" is TCBP. */
internal fun bare(header: String): String = header.substringBefore(" (")

internal val PLACES: Map<String, String> = linkedMapOf(
    "engine" to "Engine: cylinders and crankshaft",
    "head" to "Cylinder head",
    "ignition" to "Spark plugs and coils",
    "timing" to "Camshafts and their adjusters",
    "cooling" to "Coolant, radiator, thermostat, pump and grille shutter",
    "oil" to "Engine oil and crankcase ventilation",
    "turbo" to "Turbo, wastegate, intercooler and charge pipes",
    "intake" to "Throttle, intake manifold and valves",
    "low_fuel" to "Tank pump and low-pressure fuel line",
    "high_fuel" to "High-pressure pump, fuel rail and injectors",
    "mixture" to "Air and fuel mixture, front O2 sensor",
    "exhaust" to "Catalyst and rear O2 sensor",
    "evap" to "Fuel tank vapor: canister and purge valve",
    "converter" to "Torque converter and its clutch",
    "transmission" to "Transmission",
    "electrical" to "Battery and alternator",
    "climate" to "Air conditioning",
    "outside" to "Outside air",
    "driver" to "Pedal, speed and distance",
)

private val PLACE_OF: Map<String, String> = HashMap<String, String>().apply {
    fun of(place: String, names: String) { for (name in names.split(' ')) this[name] = place }
    of("engine", "RPM LOAD LOAD_ABS TORQUE_ACT RUNTIME ROUGH_CYL1 ROUGH_CYL2 ROUGH_CYL3 ROUGH_CYL4")
    of("head", "CHT2")
    of("ignition", "SPARKADV OCTADJ KNOCK_CYL1 KNOCK_CYL2 KNOCK_CYL3 KNOCK_CYL4 IGN_CORR1 MISSES MISSES_CYL1 MISSES_CYL2 MISSES_CYL3 MISSES_CYL4 MISFIRE_RPM MISFIRE_LOAD MISFIRE_TP MISFIRE_RUN MISFIRE_SOAK MISFIRE_DRIVES MISFIRE_READY")
    of("timing", "CAMIN_ACT CAMIN_DSD CAMEX_ACT CAMEX_DSD CAMIN_ERR CAMEX_ERR CAMIN_DUTY CAMEX_DUTY")
    of("cooling", "ECT SHUTTER SHUTTER_DSD")
    of("oil", "EOT OILLIFE CRANKCASE")
    of("turbo", "TCBP TCBP_DSD BOOST_DES BOOST_ACT WGDC WG_PRESS CHARGETEMP")
    of("intake", "MAP TP TP_REL TPLEARN ETC_DSD ETC_ACT IAT MAF")
    of("low_fuel", "LPFP_DUTY LPFP_ACT LPFP_DSD FUEL_P FUEL_LEVEL")
    of("high_fuel", "FRP FRP_DSD FUEL_RATE")
    of("mixture", "STFT1 STFT2 LTFT1 LTFT2 EQ_RAT11 LAMBDA_CMD LAMBDA_CORR FUEL_SYS O2S11 O2S21")
    of("exhaust", "CATEMP11 O2S12 O2S22")
    of("evap", "EVAP_PCT TANK_VP")
    of("converter", "TC_SLIPACT SLIP_DSD")
    of("transmission", "TFT GEARCODE GEAR_RATIO GEAR_MEAS TRANSP_DSD LINE_PC NT SHIFT_ST GEAR_CMD SOL_ST NC0 NC2 NC SELECT_ST")
    of("electrical", "VPWR VBAT GENDUTY ALT_AMPS HYBRID_SOC BATT_AGE BATT_SOC")
    of("climate", "ACPRESS ACON")
    of("outside", "AAT BARO")
    of("driver", "VSS ACCEL_PEDAL ODO")
}

/** Null when nobody has said yet where a reading belongs. */
internal fun placeOf(header: String): String? = PLACE_OF[bare(header)]

/** Worked out from several readings: CALCULATED, never measured. Only from readings taken within [apart] seconds. */
internal class Derived(val name: String, val unit: String, val place: String, val from: List<String>, val apart: Double, val how: String, val work: (List<Double>) -> Double?)

internal val DERIVED: List<Derived> = listOf(
    Derived("HEAD_OVER_COOLANT", "K", "cooling", listOf("CHT2", "ECT"), 6.0, "CHT2 - ECT") { (head, coolant) -> head - coolant },
    Derived("FLUID_OVER_COOLANT", "K", "transmission", listOf("TFT", "ECT"), 6.0, "TFT - ECT") { (fluid, coolant) -> fluid - coolant },
    Derived("OIL_OVER_COOLANT", "K", "oil", listOf("EOT", "ECT"), 6.0, "EOT - ECT") { (oil, coolant) -> oil - coolant },
    Derived("BOOST", "kPa", "turbo", listOf("TCBP", "BARO"), 90.0, "TCBP - BARO") { (pressure, outside) -> pressure - outside },
    Derived("CHARGE_OVER_OUTSIDE", "K", "turbo", listOf("CHARGETEMP", "AAT"), 90.0, "CHARGETEMP - AAT") { (charge, outside) -> charge - outside },
    Derived("THROTTLE_DROP", "kPa", "intake", listOf("TCBP", "MAP"), .6, "TCBP - MAP") { (before, after) -> before - after },
    // How much air each stroke takes for the pressure in the manifold. Speed, cam position and temperature move it too.
    Derived("BREATHING", "%/kPa", "intake", listOf("LOAD_ABS", "MAP"), .6, "LOAD_ABS / MAP") { (air, pressure) -> if (pressure > 15) air / pressure else null },
    Derived("TRIM", "%", "mixture", listOf("STFT1", "LTFT1"), 3.0, "STFT1 + LTFT1") { (short, long) -> short + long },
    Derived("TRIM2", "%", "mixture", listOf("STFT2", "LTFT2"), 3.0, "STFT2 + LTFT2") { (short, long) -> short + long },
    // Air per stroke times engine speed stands for the heat the engine makes. No unit of its own.
    Derived("WORK", "", "engine", listOf("LOAD_ABS", "RPM"), .6, "LOAD_ABS x RPM / 100000") { (air, rpm) -> air * rpm / 1e5 },
    Derived("WORK_MAP", "", "engine", listOf("MAP", "RPM"), .6, "MAP x RPM / 100000") { (pressure, rpm) -> pressure * rpm / 1e5 },
    Derived("REVS_PER_KMH", "rpm/(km/h)", "transmission", listOf("RPM", "VSS"), .6, "RPM / VSS, above 15 km/h") { (rpm, speed) -> if (speed > 15 && rpm > 0) rpm / speed else null },
)

/**
 * [follower] ought to follow [leader]. [gap]: both are the same quantity, so their difference means something by itself.
 * [step]: over how many seconds the changes are compared. Pressures need about 1, heat needs a minute.
 */
internal class Related(val leader: String, val follower: String, val place: String, val step: Double, val gap: Boolean, val why: String)

internal val RELATED: List<Related> = listOf(
    Related("TCBP_DSD", "TCBP", "turbo", 1.0, true, "boost follows its target"),
    Related("BOOST_DES", "BOOST_ACT", "turbo", 1.0, true, "boost follows its target"),
    Related("WGDC", "TCBP", "turbo", 1.0, false, "the wastegate steers boost"),
    Related("TCBP", "MAP", "intake", 1.0, false, "what passes the throttle"),
    Related("ACCEL_PEDAL", "TP", "driver", 1.0, false, "the throttle follows the pedal"),
    Related("ETC_DSD", "ETC_ACT", "intake", 1.0, true, "the throttle plate follows its target"),
    Related("FRP_DSD", "FRP", "high_fuel", 1.0, true, "rail pressure follows its target"),
    Related("LPFP_DSD", "LPFP_ACT", "low_fuel", 1.0, true, "the tank pump follows its target"),
    Related("LPFP_ACT", "FRP", "high_fuel", 1.0, false, "the high-pressure pump depends on the tank pump"),
    Related("LAMBDA_CMD", "EQ_RAT11", "mixture", 1.0, true, "the mixture follows its target"),
    Related("LOAD", "STFT1", "mixture", 1.0, false, "whether load pushes the fuel correction"),
    Related("EVAP_PCT", "STFT1", "evap", 1.0, false, "whether purging pushes the fuel correction"),
    Related("EQ_RAT11", "O2S12", "exhaust", 1.0, false, "a good catalyst hides the front sensor from the rear one"),
    Related("SLIP_DSD", "TC_SLIPACT", "converter", 1.0, true, "converter slip follows its target"),
    Related("CAMIN_DSD", "CAMIN_ACT", "timing", 5.0, true, "the intake cam follows its target"),
    Related("CAMEX_DSD", "CAMEX_ACT", "timing", 5.0, true, "the exhaust cam follows its target"),
    Related("TRANSP_DSD", "LINE_PC", "transmission", 5.0, true, "transmission pressure follows its target"),
    Related("SHUTTER_DSD", "SHUTTER", "cooling", 30.0, true, "the grille shutter follows its target"),
    Related("GENDUTY", "VPWR", "electrical", 30.0, false, "voltage follows the alternator control"),
    Related("ALT_AMPS", "VPWR", "electrical", 10.0, false, "voltage against current"),
    Related("WORK_MAP", "CHT2", "head", 30.0, false, "work heats the head"),
    Related("WORK_MAP", "ECT", "cooling", 60.0, false, "work heats the coolant"),
    Related("CHT2", "ECT", "cooling", 30.0, false, "the coolant takes the heat from the head"),
    Related("VSS", "ECT", "cooling", 60.0, false, "speed cools the radiator"),
    Related("ECT", "EOT", "oil", 60.0, false, "oil follows coolant"),
    Related("TC_SLIPACT", "TFT", "converter", 60.0, false, "slip heats the fluid"),
    Related("WORK_MAP", "CHARGETEMP", "turbo", 10.0, false, "boost heats the charge air"),
    Related("SPARKADV", "KNOCK_CYL1", "ignition", 30.0, false, "timing against knock"),
)

/** One number worth following from trip to trip, taken only while [during] holds, so that like is compared with like. */
internal class Fact(
    val name: String, val reading: String, val places: List<String>, val during: Set<Condition>, val worse: String, val mayMean: String,
    val take: Take = Take.MEAN, val rpm: ClosedFloatingPointRange<Double>? = null, val warm: Boolean = true, val points: Int = 8,
    /** Only this many seconds after the engine started. */
    val after: Double = 0.0,
)

internal enum class Take { MEAN, SPREAD }

private val DRIVING = setOf(Condition.CRUISE, Condition.CLIMB, Condition.DRIVE, Condition.PULL)
private val LOADED = setOf(Condition.PULL, Condition.CLIMB)

/** What a change over months may mean is a rule of thumb to look closer, not a finding. */
internal val FACTS: List<Fact> = listOf(
    Fact("head over coolant, cruising", "HEAD_OVER_COOLANT", listOf("cooling", "head"), setOf(Condition.CRUISE), "up", "heat leaves the head more slowly: low coolant, weak pump, blocked passage"),
    Fact("head over coolant, pulling", "HEAD_OVER_COOLANT", listOf("cooling", "head"), setOf(Condition.PULL), "up", "heat leaves the head more slowly: low coolant, weak pump, blocked passage", points = 4),
    Fact("coolant, cruising", "ECT", listOf("cooling"), setOf(Condition.CRUISE), "both", "up: radiator, fan, coolant. Down: thermostat stays open"),
    Fact("coolant after 5 minutes", "ECT", listOf("cooling"), DRIVING, "down", "warms up too slowly: thermostat stays open. Compare only at a like outside temperature and coolant at the start", warm = false, after = 300.0),
    Fact("head over coolant, climbing", "HEAD_OVER_COOLANT", listOf("cooling", "head"), setOf(Condition.CLIMB), "up", "heat leaves the head more slowly: low coolant, weak pump, blocked passage"),
    Fact("coolant, climbing", "ECT", listOf("cooling"), setOf(Condition.CLIMB), "up", "radiator, fan, shutter or coolant cannot keep up with steady hard work"),
    Fact("oil over coolant, cruising", "OIL_OVER_COOLANT", listOf("oil"), setOf(Condition.CRUISE), "up", "oil runs hotter: level, age, cooler"),
    Fact("breathing, cruising at 1500 to 2500 rpm", "BREATHING", listOf("intake"), setOf(Condition.CRUISE), "down", "less air for the same pressure: deposits on the intake valves, cam timing, exhaust back pressure", rpm = 1500.0..2500.0),
    Fact("fuel correction, idling", "TRIM", listOf("mixture", "intake"), setOf(Condition.IDLE), "both", "up at idle only: air leak behind the throttle. Down: purge valve leaks, injector drips"),
    Fact("fuel correction, cruising", "TRIM", listOf("mixture"), setOf(Condition.CRUISE), "both", "up everywhere: fuel supply, air leak, sensor"),
    Fact("fuel correction, pulling", "TRIM", listOf("mixture", "high_fuel"), LOADED, "up", "only under load: fuel supply, or a leak in the charge pipes", points = 4),
    Fact("boost short of target, pulling", "TCBP_DSD>TCBP", listOf("turbo"), LOADED, "down", "leak in the charge pipes, wastegate, turbo", points = 6),
    Fact("wastegate duty, pulling", "WGDC", listOf("turbo"), LOADED, "up", "more help for the same boost: a small leak, or a tired turbo", points = 6),
    Fact("charge air above outside, pulling", "CHARGE_OVER_OUTSIDE", listOf("turbo"), setOf(Condition.PULL), "up", "intercooler dirty or blocked", points = 4),
    Fact("rail short of target, pulling", "FRP_DSD>FRP", listOf("high_fuel"), LOADED, "down", "high-pressure pump, its cam lobe, or low supply from the tank", points = 6),
    Fact("tank pump short of target, driving", "LPFP_DSD>LPFP_ACT", listOf("low_fuel"), DRIVING, "down", "tank pump, filter or its voltage"),
    Fact("tank pump duty, driving", "LPFP_DUTY", listOf("low_fuel"), DRIVING, "up", "the pump works harder for the same pressure"),
    Fact("converter slip above target, steady speed", "SLIP_DSD>TC_SLIPACT", listOf("converter"), setOf(Condition.CRUISE, Condition.CLIMB), "up", "converter clutch or fluid"),
    Fact("converter slip, cruising", "TC_SLIPACT", listOf("converter"), setOf(Condition.CRUISE), "up", "converter clutch or fluid. The car lets it slip on purpose at times"),
    Fact("converter slip, climbing", "TC_SLIPACT", listOf("converter"), setOf(Condition.CLIMB), "up", "converter clutch or fluid: it slips under load first"),
    Fact("fluid over coolant, climbing", "FLUID_OVER_COOLANT", listOf("transmission", "converter"), setOf(Condition.CLIMB), "up", "slip or a cooler that does not cool"),
    Fact("fluid over coolant, cruising", "FLUID_OVER_COOLANT", listOf("transmission", "converter"), setOf(Condition.CRUISE), "up", "slip or a cooler that does not cool"),
    Fact("intake cam off target, driving", "CAMIN_DSD>CAMIN_ACT", listOf("timing"), DRIVING, "both", "oil control valve, oil, adjuster", Take.SPREAD),
    Fact("exhaust cam off target, driving", "CAMEX_DSD>CAMEX_ACT", listOf("timing"), DRIVING, "both", "oil control valve, oil, adjuster", Take.SPREAD),
    Fact("rear O2 swing, cruising", "O2S12", listOf("exhaust"), setOf(Condition.CRUISE), "up", "the catalyst evens out less than it did", Take.SPREAD),
    Fact("voltage, driving", "VPWR", listOf("electrical"), DRIVING, "down", "alternator, belt, wiring. The car lowers it on purpose at times", points = 20),
    Fact("alternator current, driving", "ALT_AMPS", listOf("electrical"), DRIVING, "up", "a battery that no longer fills, or more in use"),
    Fact("idle speed swing", "RPM", listOf("engine", "ignition", "intake"), setOf(Condition.IDLE), "up", "rough idle: misfire, air leak, dirty throttle", Take.SPREAD, points = 40),
    Fact("crankcase pressure, cruising", "CRANKCASE", listOf("oil", "engine"), setOf(Condition.CRUISE), "up", "ventilation blocked, or piston rings"),
)
