package com.edge.core

import java.io.File
import java.io.IOException

/** The interface between :core (protocol, recording) and :app (USB, service, screen). Do not change it without agreement. */

/** Raw bytes to and from the adapter. :app implements it over USB; tests implement it with a simulated car. */
interface SerialLink : AutoCloseable {
    /** How long an answer can hang on the way, in ms. 0 over a cable. */
    val lagMs: Int get() = 0
    /** Sends all bytes or throws [IOException]. */
    fun write(bytes: ByteArray)
    /** Waits up to [timeoutMs] for at least one byte. Returns an empty array on timeout. Throws [IOException] when unplugged. */
    fun read(timeoutMs: Int): ByteArray
    /** Drops everything received so far. */
    fun discardInput()
}

/** The adapter is there but the phone may not use it yet. The message is for the owner. */
class LinkNotAllowed(message: String) : LinkProblem(message)

/** The adapter cannot be reached. The message is for the owner and says all there is to say. */
open class LinkProblem(message: String) : java.io.IOException(message)

/** Opens the adapter at a baud rate. Null when no adapter is present or permission is missing. */
fun interface LinkOpener {
    fun open(baud: Int): SerialLink?
    /** The speeds to try, likeliest first. An OBDLink SX powers up at 115200. */
    // A function, not a value: a clean build made a class that could not be loaded out of a lambda with a value beside it.
    fun speeds(): List<Int> = listOf(115200, 38400, 9600, 57600)
}

data class Sensor(
    val id: String,          // "010C", "22033E"
    val header: String,      // CSV header exactly as in edge_obd.py, e.g. "RPM", "TFT (°C)"
    val name: String,        // plain words for the screen
    val intervalSeconds: Double,
    val ford: Boolean,       // true = Ford-only code
    val checked: Boolean = false, // A Ford-only code that showed the same as FORScan on this car
)

enum class Phase { NO_ADAPTER, WAITING, CONNECTING, RECORDING, ERROR }

/** Trouble codes as the engine computer gave them, such as "P0171". A null list was not given: that is not the same as empty. */
data class TroubleCodes(
    /** The engine warning light is switched on. */
    val lamp: Boolean? = null,
    /** How many stored codes the car says it has. */
    val announced: Int? = null,
    val stored: List<String>? = null,
    val pending: List<String>? = null,
    val permanent: List<String>? = null,
    /** Distance driven since the codes were last cleared. The car stops counting at [CLEARED_MAX_KM]. */
    val clearedKm: Int? = null,
    /** Distance driven with the warning light on. */
    val lampKm: Int? = null,
    /** Times the engine warmed up since the codes were last cleared. The car stops counting at 255. */
    val warmUps: Int? = null,
    /** The car's own checks: true when finished, false when still to do. Checks it does not have are left out. */
    val checks: Map<String, Boolean>? = null,
    /** What the car saved when a fault was stored. Null when it did not tell. */
    val freeze: FreezeFrame? = null,
    /** Results of the car's own tests, with misfires per cylinder. Null when it did not tell. */
    val tests: SelfTests? = null,
)

const val CLEARED_MAX_KM = 65535

/** What the car's own battery watch says, read from the body computer. */
data class BatteryWatch(
    /** Days since a new battery was made known to the car. */
    val days: Int?,
    val chargePercent: Int?,
    /** The same once more after the engine was switched off: what the battery had when the car was left. Null when that was not read. */
    val lastPercent: Int? = null,
    /** How far into the trip [chargePercent] was read, in seconds. Null when that was not noted. */
    val chargeAt: Double? = null,
)

/** The charge the car told on an earlier trip, and when. Only for the screen: on this trip nothing was read yet. */
data class ChargeBefore(val percent: Int, val utcMillis: Long)

/** The newest reading of the trouble codes, asked for with [DriveEngine.readCodes]. */
data class CodeState(
    val busy: Boolean = false,
    val codes: TroubleCodes? = null,
    val utcMillis: Long = 0,
    /** Why it did not work, in plain words. */
    val problem: String = "",
    /** Read by itself: the saved readings and the test results were not asked for. */
    val short: Boolean = false,
)

data class LiveState(
    val phase: Phase = Phase.NO_ADAPTER,
    val message: String = "",
    val volts: Double? = null,
    val sensors: List<Sensor> = emptyList(),
    /** Newest value per sensor id. A value that stopped arriving is absent, never frozen. */
    val latest: Map<String, Double> = emptyMap(),
    /** When each of them was read, in seconds since the trip began. Two readings can only be compared when these are close. */
    val readAt: Map<String, Double> = emptyMap(),
    val rows: Int = 0,
    val seconds: Double = 0.0,
    val tripId: String? = null,
    val codes: CodeState = CodeState(),
    /** How full the car's own sensor says its battery is, in percent. Read on this trip, once, while the car stands. */
    val charge: Int? = null,
    /** What it said on an earlier trip, until [charge] is there. Null when that is too long ago, or was another car. */
    val chargeBefore: ChargeBefore? = null,
    /** How bright the car's own dash is: 1 to [NightLight.CAR_NIGHT] with the lamps on, above that by day. Null when it did not tell, or nobody listened. */
    val dash: Int? = null,
    /** The profile in use, from [Phase.CONNECTING] on. With [EngineSettings.readType] it can change until the trip begins. */
    val car: CarProfile? = null,
    /** What the car said it is, such as "2019 Ford Escape 1.5L EcoBoost". Null when it did not tell, or was not asked. */
    val foundName: String? = null,
    /** The car was asked what it is, and it did not tell or is not in the table: ask the owner. */
    val typeUnknown: Boolean = false,
)

data class EngineSettings(
    val fordReads: Boolean = true,
    /** Asks the car less: only what the dials, the health page and the analysis use, and at most two rows a second. */
    val light: Boolean = false,
    val runVolts: Double = 13.2,
    val voltStep: Double = 0.25,
    val engineOffMinutes: Double = 10.0,
    val minFreeBytes: Long = 50_000_000,
    val car: CarProfile = Cars.EDGE,
    /** Asks the car what it is before each trip, and goes on with the profile found. */
    val readType: Boolean = false,
    /**
     * Asks every two minutes whether the engine light is on and how many codes are stored, one short question. Only when that is
     * news the codes are read by themselves, at the next stop, without the saved readings and test results.
     */
    /** Start with what the last trips learned about this car and adapter, instead of asking everything anew. */
    val recall: Boolean = false,
    val codesOnNews: Boolean = false,
    /** Whether the brightness of the car's dash is of use right now. Only then the adapter listens for it, about a second each time. */
    val dash: () -> Boolean = { false },
)

/**
 * Runs until [stop]. Call [run] on its own thread. Port of edge_logger.Logger, same file names and formats:
 * folder/<car>_USB_<UTC stamp>_<8 hex>.csv + .json, written as .csv.partial while recording.
 * [onState] is called at most about 5 times a second, from the engine thread.
 */
interface DriveEngine {
    fun run()
    fun stop()
    /** True when a trip is being recorded and the mark was saved. */
    fun mark(note: String): Boolean
    /** Reads the trouble codes at the next chance. The answer comes in [LiveState.codes]. Codes are never cleared. */
    fun readCodes()
}

/** Implemented in :core as `fun createEngine(...)` in Engine.kt. */
fun interface EngineFactory {
    fun create(folder: File, opener: LinkOpener, settings: EngineSettings, onState: (LiveState) -> Unit): DriveEngine
}
