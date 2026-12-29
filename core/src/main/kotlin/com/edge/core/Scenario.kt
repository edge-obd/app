package com.edge.core

/** Seconds, and what holds then. In between it goes evenly. */
internal typealias Course = List<Pair<Double, Double>>

private val NOTHING: Course = listOf(0.0 to 0.0)

/**
 * What happens on a made-up stretch of road. The road and the fault are given, all readings follow from them in [DemoDrive]. SIMULATED.
 * Only the fault is in a hurry: what takes minutes or weeks in a car comes within half a minute. The needles move as fast as in a car.
 */
internal class Plot(
    /** Seconds and km/h. */
    val road: Course,
    /** The hill: metres up for each metre. */
    val slope: Course = NOTHING,
    /** What the engine is when it begins, °C. Below 60 it is a cold start. */
    val coolant: Double = 86.0,
    val trans: Double = 80.0,
    /** Long-term fuel trim when it begins, and what a fault adds to it, %. */
    val learned: Double = 1.6,
    val drift: Course = NOTHING,
    /** Heat on top of what the work makes, °C. */
    val hotter: Course = NOTHING,
    val transHotter: Course = NOTHING,
    /** How many times faster heat and learning go than in the demo's long drive. */
    val hurry: Double = 1.0,
    /** The share of the boost asked for that arrives. */
    val boost: Double = 1.0,
    /** How far the rail stays under its target, as a share. */
    val railShort: Course = NOTHING,
    /** What a closed converter slips, 1/min. */
    val slip: Course = NOTHING,
    /** 1: the alternator charges as it should. 0: the battery alone. */
    val charged: Course = listOf(0.0 to 1.0),
    /** When cylinder 2 misses. */
    val misses: List<Double> = emptyList(),
)

/** One thing the demo can show by itself, again and again, until the driver slides on: the owner's wish of 2026-12-27. SIMULATED. */
class Scenario internal constructor(
    /** For the yellow bar. */
    val name: String,
    /** What to look at. */
    val look: String,
    val seconds: Double,
    internal val plot: Plot,
    /** Which cars have the dial for it. */
    internal val shownBy: (CarProfile) -> Boolean = { true },
) {
    companion object {
        /** Onto the highway with the foot down, on a ramp that goes on uphill, and back. */
        private val PULL: Course = listOf(0.0 to 62.0, 4.0 to 62.0, 12.0 to 126.0, 22.0 to 122.0, 31.0 to 62.0, 36.0 to 62.0)
        private val RAMP: Course = listOf(0.0 to 0.0, 4.0 to 0.0, 7.0 to .045, 20.0 to .045, 23.0 to 0.0)
        private val TOWN: Course = listOf(0.0 to 0.0, 5.0 to 0.0, 13.0 to 48.0, 24.0 to 48.0, 31.0 to 0.0, 36.0 to 0.0, 43.0 to 45.0, 50.0 to 45.0)

        private val ownReadings = { car: CarProfile -> car.hasOwn }
        private val turbo = { car: CarProfile -> car.ecoBoost }

        /** Not evenly, as in a car. */
        private fun misses(from: Double, to: Double, every: Double) = generateSequence(from) { it + every * (1 + .5 * kotlin.math.sin(it * 5.3)) }.takeWhile { it < to }.toList()

        /**
         * Troubles that are known on EcoBoost engines, with the sources in 24_Marketing/ECOBOOST_PROBLEMS.md. What they look like on the dials is
         * reasoned, not recorded on a car with that fault. The names say what is often behind it: the app sees the sign, not the part.
         */
        internal val ALL = listOf(
            Scenario("Cold start", "Blue is cold. Coolant warms first.", 60.0, Plot(TOWN + (60.0 to 45.0), coolant = 20.0, trans = 19.0, hurry = 2.5)),
            Scenario("Healthy pull", "Needle: actual. Line: requested.", 36.0, Plot(PULL, RAMP), turbo),
            // Ford's bulletins 19-2346 and 22-2229 for the 2.0L: rough after standing, then it burns clean.
            Scenario("Coolant leak inside", "One cylinder misses after standing.", 60.0, Plot(TOWN + (60.0 to 45.0), coolant = 20.0, trans = 19.0, hurry = 2.5, misses = misses(1.5, 26.0, 1.0)), turbo),
            // High pressure in the cylinder asks most of the spark.
            Scenario("Worn plug or coil", "One cylinder misses under boost.", 40.0, Plot(PULL + (40.0 to 62.0), RAMP, misses = misses(5.0, 21.0, .5)), turbo),
            Scenario("Wastegate or leak", "Boost stays under what is asked.", 36.0, Plot(PULL, RAMP, boost = .3), ownReadings),
            Scenario("Weak fuel pump", "Fuel pressure falls behind the line.", 36.0, Plot(PULL, RAMP, railShort = listOf(0.0 to 0.0, 5.0 to 0.0, 8.0 to .25, 10.0 to .40, 21.0 to .40, 24.0 to 0.0)), ownReadings),
            Scenario(
                "Coolant loss", "The climb is too much for it.", 46.0,
                Plot(listOf(0.0 to 92.0, 34.0 to 92.0, 43.0 to 0.0, 46.0 to 0.0), slope = listOf(0.0 to 0.0, 2.0 to 0.0, 5.0 to .07, 33.0 to .07, 36.0 to 0.0), hotter = listOf(0.0 to 0.0, 3.0 to 0.0, 5.0 to 30.0, 40.0 to 30.0), hurry = 2.0),
            ),
            Scenario("Stuck purge valve", "Fuel trim climbs: yellow, then red.", 48.0, Plot(TOWN, learned = 14.5, drift = listOf(0.0 to 13.0, 16.0 to 13.0, 18.0 to 24.0, 50.0 to 24.0), hurry = 3.0)),
            Scenario(
                "Transmission slips", "It should hold here, and does not.", 44.0,
                Plot(listOf(0.0 to 98.0, 44.0 to 98.0), slope = listOf(0.0 to .03, 44.0 to .03), slip = listOf(0.0 to 0.0, 5.0 to 0.0, 8.0 to 140.0, 20.0 to 150.0, 23.0 to 320.0, 36.0 to 340.0, 39.0 to 0.0)), ownReadings,
            ),
            Scenario(
                "Towing uphill", "The transmission gets too hot.", 48.0,
                Plot(listOf(0.0 to 78.0, 36.0 to 78.0, 45.0 to 0.0, 48.0 to 0.0), slope = listOf(0.0 to 0.0, 2.0 to 0.0, 5.0 to .08, 35.0 to .08, 38.0 to 0.0), trans = 94.0, transHotter = listOf(0.0 to 6.0, 3.0 to 6.0, 5.0 to 34.0, 48.0 to 34.0), hurry = 2.5), ownReadings,
            ),
            Scenario("Not charging", "The car runs on its battery alone.", 50.0, Plot(TOWN, charged = listOf(0.0 to 1.0, 3.0 to 1.0, 5.0 to .30, 10.0 to .06, 50.0 to -.10))),
        )

        fun of(car: CarProfile): List<Scenario> = ALL.filter { it.shownBy(car) }
    }
}

/**
 * What the demo shows now: the whole drive, or one [Scenario]. The simulated adapter goes on below it, so all pages stay as they are. Its
 * readings are put in the place of the drive's, all of them with each row. Used under one lock.
 */
class DemoStage(private val car: CarProfile) {
    private val scenarios = Scenario.of(car)

    /** The whole drive counts too. */
    val count = scenarios.size + 1

    /** 0 is the whole drive. */
    var at = 0
        private set
    val scenario: Scenario? get() = scenarios.getOrNull(at - 1)

    private var drive: DemoDrive? = null
    private var began = 0.0
    private var moved = false

    /** The next one, or the one before. After the last comes the first. */
    fun move(by: Int) {
        at = Math.floorMod(at + by, count)
        drive = null
        moved = true
    }

    /** What the screen gets instead of [state], and whether it begins anew, so that nothing of before stays on the dials. [now] is a steady clock in seconds. */
    fun show(state: LiveState, now: Double): Pair<LiveState, Boolean> {
        val one = scenario
        if (one == null || state.phase != Phase.RECORDING) return (state to moved).also { if (state.phase == Phase.RECORDING) moved = false }
        val again = drive == null || now - began >= one.seconds || now < began
        if (again) {
            drive = DemoDrive(car, scenario = one.plot)
            began = now
        }
        moved = false
        val seconds = now - began
        val values = drive!!.at(seconds).let { it + (PLUG_VOLTS.id to it.getValue("0142")) }
        val latest = state.sensors.mapNotNull { sensor -> values[sensor.id]?.let { sensor.id to it } }.toMap()
        return state.copy(latest = latest, readAt = latest.keys.associateWith { seconds }, seconds = seconds) to again
    }
}
