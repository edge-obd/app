package com.edge.app

import com.edge.core.CarProfile

/**
 * What the demo's Health page gives the owner to look at, in order: cheap and easy first. The owner's wish of 2026-12-27. The app sees a
 * sign, not the part behind it, so these are places to look and never a finding. Sources: 24_Marketing/ECOBOOST_PROBLEMS.md.
 */
internal class LookAt(val sees: String, val steps: List<String>, val level: Level = Level.WATCH)

private val CALM = LookAt("Nothing unusual here. This is how it should look.", emptyList(), Level.NONE)

/** By the name of the scenario. */
private val BY_SCENARIO = mapOf(
    "Cold start" to LookAt("Everything is cold and warms up as it should. Go easy until the blue is gone.", emptyList(), Level.NONE),
    "Healthy pull" to LookAt("Boost and fuel pressure arrive as asked.", emptyList(), Level.NONE),
    "Coolant leak inside" to LookAt(
        "Cylinder 2 misfires after standing, then runs clean. Coolant that seeps into a cylinder can look like this.",
        listOf("Coolant level with the engine cold. Mark it and look again in a week.", "Swap the coil of cylinder 2 with a neighbor. Do the misfires move along?", "Spark plug of cylinder 2: wet, or much cleaner than the others?", "At a shop: a pressure test of the cooling system."),
        Level.OVER,
    ),
    "Worn plug or coil" to LookAt(
        "Cylinder 2 misfires under boost, where the spark has the hardest work.",
        listOf("Age and gap of the spark plugs.", "Swap the coil of cylinder 2 with a neighbor. Do the misfires move along?", "Then the injector of that cylinder."),
        Level.OVER,
    ),
    "Wastegate or leak" to LookAt(
        "The engine asks for boost and gets less.",
        listOf("Charge pipes and clamps: loose, split, oily?", "Wastegate: its rod, clip and hoses.", "Air filter.", "Last the turbo itself."),
    ),
    "Weak fuel pump" to LookAt(
        "Fuel pressure falls behind while the engine works hard.",
        listOf("If you smell fuel, do not drive.", "Fuel level, and the last fill-up.", "The pump in the tank.", "High-pressure pump, its valve, and the rail pressure sensor."),
    ),
    "Coolant loss" to LookAt(
        "The coolant gets too hot on the climb. The app cannot see the coolant level.",
        listOf("Stop, engine off, let it cool. Never open it hot.", "Coolant level with the engine cold.", "Drops under the car, hoses, water pump.", "Fans and thermostat.", "Recalls for your car at nhtsa.gov/recalls."),
        Level.OVER,
    ),
    "Stuck purge valve" to LookAt(
        "The engine adds more and more fuel to keep the mixture right.",
        listOf("Does it start badly after filling up? Then the purge valve first.", "Hoses behind the air filter: air that leaks in.", "Fuel pressure.", "The front O2 sensor."),
        Level.OVER,
    ),
    "Transmission slips" to LookAt(
        "The converter should hold, and the engine turns faster than it should.",
        listOf("Fluid level, color and smell.", "When was the fluid changed last?", "At a shop: the converter clutch."),
        Level.OVER,
    ),
    "Towing uphill" to LookAt(
        "The transmission fluid gets too hot. Heat ages it.",
        listOf("Ease off, or stop and let it cool in Park.", "Fluid level and condition.", "The fluid cooler: clean and free?", "Change the fluid sooner if you tow often."),
        Level.OVER,
    ),
    "Not charging" to LookAt(
        "The voltage falls while the engine runs: the car lives on its battery.",
        listOf("Drive to a safe place. The engine may stop.", "The belt.", "Battery cables and grounds: tight and clean?", "Then the alternator."),
    ),
)

/** In the whole drive it goes with the made-up trips below it on the page. */
private val ECOBOOST_TRIPS = LookAt(
    "Over ten weeks cylinder 2 misfires after cold starts, fuel pressure falls a little behind, and the battery gets weaker.",
    listOf("Coolant level with the engine cold.", "Plug and coil of cylinder 2.", "Fuel pressure: the pump in the tank, then the high-pressure pump.", "A load test of the battery."), Level.OVER,
)
private val OTHER_TRIPS = LookAt(
    "Over ten weeks the engine needs more fuel at idle, and the voltage is a little lower.",
    listOf("Hoses behind the air filter: air that leaks in.", "Battery cables and grounds.", "Belt and alternator."),
)

internal fun lookAt(scenario: String?, car: CarProfile): LookAt = if (scenario == null) (if (car.ecoBoost) ECOBOOST_TRIPS else OTHER_TRIPS) else BY_SCENARIO[scenario] ?: CALM

/** For the test: a scenario without its own words would be called calm. */
internal fun hasWordsFor(scenario: String) = scenario in BY_SCENARIO
