package com.edge.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.edge.core.DriveLine
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.DimChoice
import com.edge.core.EngineSettings
import com.edge.core.Flip
import com.edge.core.LiveState

/** Where finished trips go. */
enum class SendTo { CLOUD, GITHUB, SERVER }

/** The owner's choices. The server token is not here, see [TokenStore]. */
class AppSettings(context: Context) {
    private val saved = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // Until 0.10.31 the car was only written down when another one was picked. A phone that was in use before keeps the Edge as its start.
        synchronized(AppSettings) {
            if (!saved.contains("car_rule")) saved.edit().apply { if (saved.all.isNotEmpty() && !saved.contains("car")) putString("car", Cars.EDGE.id) }.putInt("car_rule", 1).apply()
        }
    }

    /** The car the adapter is plugged into: the one found or picked last. Before the first one it can be any. */
    var car: CarProfile
        get() = saved.getString("car", null)?.let(Cars::byId) ?: if (autoCar) Cars.ANY else Cars.EDGE
        set(value) = saved.edit().putString("car", value.id).apply()

    /** Asks the car what it is at the start of each trip, see [EngineSettings.readType]. Off once the owner picked one from the list. */
    var autoCar: Boolean
        get() = saved.getBoolean("auto_car", true)
        set(value) = saved.edit().putBoolean("auto_car", value).apply()

    /** Model and year as the car told them, such as "2017 Ford Edge 2.0L". Null: not told, or picked from the list. */
    val foundName: String? get() = saved.getString("found_name", null)

    /** The car was asked and nobody knows yet what it is: the owner is asked to pick it. */
    val carUnknown: Boolean get() = saved.getBoolean("car_unknown", false)

    /** The owner's own pick. It stays until the car is to be asked again. */
    fun pick(one: CarProfile) = saved.edit().putString("car", one.id).putBoolean("auto_car", false).remove("found_name").remove("gears_fit").putBoolean("car_unknown", false).apply()

    /** The gears the car told are those of the transmission we expect. Only the Edge of 2015 to 2018 tells them. */
    val gearsFit: Boolean get() = saved.getBoolean("gears_fit", false)

    private val gears = HashSet<Int>()

    private fun hearGears(state: LiveState) {
        if (gearsFit || foundName?.let(DriveLine::gearbox)?.startsWith("6F35") != true) return
        state.latest["221E19"]?.let(DriveLine::gearOf6F35)?.let(gears::add)
        if (gears.size >= 3) saved.edit().putBoolean("gears_fit", true).apply()
    }

    /** Keeps what the engine found out. It tells the same several times a second, so only news is written. */
    fun learn(state: LiveState) {
        val now = state.car ?: return
        if (!autoCar) return
        val name = state.foundName
        if (name != null) {
            if (car !== now || foundName != name || carUnknown) {
                gears.clear()
                saved.edit().putString("car", now.id).putString("found_name", name).remove("gears_fit").putBoolean("car_unknown", false).apply()
            }
            hearGears(state)
        } else if (state.typeUnknown) {
            if (foundName != null && car === now) return // It told on an earlier drive. One missed answer is no reason to ask the owner.
            if (car !== now || !carUnknown) saved.edit().putString("car", now.id).remove("found_name").remove("gears_fit").putBoolean("car_unknown", true).apply()
        }
    }

    /** What the demo drives. Before the first real car it is the Edge, which shows the most. */
    val demoCar: CarProfile get() = if (saved.contains("car")) car else Cars.EDGE

    /** The paired Bluetooth adapter to use when no cable is in. Null: cable only. */
    var bluetooth: Paired?
        get() = saved.getString("bluetooth_address", null)?.let { Paired(saved.getString("bluetooth_name", null).orEmpty(), it) }
        set(value) = saved.edit().putString("bluetooth_address", value?.address).putString("bluetooth_name", value?.name).apply()

    var fahrenheit: Boolean
        get() = saved.getBoolean("fahrenheit", false)
        set(value) = saved.edit().putBoolean("fahrenheit", value).apply()

    /** Null: never chosen, see [Units]. */
    var miles: Boolean?
        get() = if (saved.contains("miles")) saved.getBoolean("miles", false) else null
        set(value) = saved.edit().apply { if (value == null) remove("miles") else putBoolean("miles", value) }.apply()

    /** When the Drive page is dimmed. A new choice here ends one made by hand on the Drive page. */
    var dimChoice: DimChoice
        get() = DimChoice.entries.find { it.name == saved.getString("dim", null) } ?: DimChoice.AUTO
        set(value) = saved.edit().putString("dim", value.name).remove("dim_flip_until").apply()

    /** How bright the Drive page is at night, in percent. */
    var nightPercent: Int
        get() = saved.getInt("night_percent", 25).coerceIn(5, 100)
        set(value) = saved.edit().putInt("night_percent", value.coerceIn(5, 100)).apply()

    /** Night or day by hand, see [Flip]. Null: never, or a new choice was made since. */
    var dimFlip: Flip?
        get() = if (saved.contains("dim_flip_until")) Flip(saved.getBoolean("dim_flip_night", false), saved.getLong("dim_flip_until", 0)) else null
        set(value) = saved.edit().apply { if (value == null) remove("dim_flip_until") else putBoolean("dim_flip_night", value.night).putLong("dim_flip_until", value.until) }.apply()

    var fordReads: Boolean
        get() = saved.getBoolean("ford_reads", true)
        set(value) = saved.edit().putBoolean("ford_reads", value).apply()

    /** Asks the car less, see [EngineSettings.light]. The owner's wish of 2026-12-27. */
    var light: Boolean
        get() = saved.getBoolean("light", true)
        set(value) = saved.edit().putBoolean("light", value).apply()

    /** Asks GitHub about once a day whether there is a newer version. */
    var updates: Boolean
        get() = saved.getBoolean("updates", true)
        set(value) = saved.edit().putBoolean("updates", value).apply()

    /** When it last looked, by the phone's clock. 0: never. */
    var updateLooked: Long
        get() = saved.getLong("update_looked", 0)
        set(value) = saved.edit().putLong("update_looked", value).apply()

    /** Goes on watching for the car after it was parked, and after the phone was restarted. */
    var autoRecord: Boolean
        get() = saved.getBoolean("auto_record", true)
        set(value) = saved.edit().putBoolean("auto_record", value).apply()

    /** Engine sound made from the log while a video is played. */
    var engineSound: Boolean
        get() = saved.getBoolean("engine_sound", true)
        set(value) = saved.edit().putBoolean("engine_sound", value).apply()

    /** Only the newest drives stand on the Trips page. Older ones that are safe in the cloud are cleared from the phone: [Archive]. */
    var archive: Boolean
        get() = saved.getBoolean("archive", true)
        set(value) = saved.edit().putBoolean("archive", value).apply()

    /** Nothing is cleared before the owner of the phone said yes to the terms that say so. */
    val clearing: Boolean get() = archive && sending && sendTo == SendTo.CLOUD && useTerms == USE_TERMS

    var uploadOn: Boolean
        get() = saved.getBoolean("upload_on", false)
        set(value) = saved.edit().putBoolean("upload_on", value).apply()

    var wifiOnly: Boolean
        get() = saved.getBoolean("wifi_only", true)
        set(value) = saved.edit().putBoolean("wifi_only", value).apply()

    /** Before 0.10 there was no cloud: whoever had chosen something then keeps it. */
    var sendTo: SendTo
        get() = SendTo.entries.find { it.name == saved.getString("send_to", null) } ?: when {
            !saved.getString("server_address", null).isNullOrEmpty() && !saved.getBoolean("to_github", false) -> SendTo.SERVER
            !saved.getString("github", null).isNullOrEmpty() -> SendTo.GITHUB
            else -> SendTo.CLOUD
        }
        set(value) = saved.edit().putString("send_to", value.name).apply()

    /** The version of the terms the owner said yes to, and when. */
    var cloudTerms: String
        get() = saved.getString("cloud_terms", null).orEmpty()
        set(value) = saved.edit().putString("cloud_terms", value).apply()
    var cloudSince: Long
        get() = saved.getLong("cloud_since", 0)
        set(value) = saved.edit().putLong("cloud_since", value).apply()

    /** The version of the terms the owner was asked about, whatever the answer was. */
    var cloudAsked: String
        get() = saved.getString("cloud_asked", null).orEmpty()
        set(value) = saved.edit().putString("cloud_asked", value).apply()

    var useTerms: String
        get() = saved.getString("use_terms", null).orEmpty()
        set(value) = saved.edit().putString("use_terms", value).apply()

    /** Nothing goes to the cloud without a yes to these very terms. */
    val sending: Boolean get() = uploadOn && (sendTo != SendTo.CLOUD || cloudTerms == CLOUD_TERMS)

    var gitHub: String
        get() = saved.getString("github", null).orEmpty()
        set(value) = saved.edit().putString("github", value.trim()).apply()

    var serverAddress: String
        get() = saved.getString("server_address", null).orEmpty()
        set(value) = saved.edit().putString("server_address", value.trim()).apply()

    /** Lets the laptop with the code collect trips while the app is open. Off until the owner turns it on. */
    var shareOn: Boolean
        get() = saved.getBoolean("share_on", false)
        set(value) = saved.edit().putBoolean("share_on", value).apply()

    /** Made on this phone the first time it is needed. */
    var shareCode: String
        get() = saved.getString("share_code", null) ?: newShareCode().also { shareCode = it }
        set(value) = saved.edit().putString("share_code", value).apply()

    /** Result of the last try at sending, in plain words. */
    var lastUpload: String
        get() = saved.getString("last_upload", null).orEmpty()
        set(value) = saved.edit().putString("last_upload", value).apply()

    var exportFolder: Uri?
        get() = saved.getString("export_folder", null)?.let(Uri::parse)
        set(value) = saved.edit().putString("export_folder", value?.toString()).apply()

    var askedNotifications: Boolean
        get() = saved.getBoolean("asked_notifications", false)
        set(value) = saved.edit().putBoolean("asked_notifications", value).apply()

    /** Calls [changed] on the main thread at every change until the result is called. */
    fun watch(changed: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed() }
        saved.registerOnSharedPreferenceChangeListener(listener)
        return { saved.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun engine() = EngineSettings(fordReads = fordReads, light = light, car = car, readType = autoCar, engineOffMinutes = if (autoRecord) 2.0 else 10.0, codesOnNews = true, recall = true) // Long enough for a stop at a pump or a crossing.

    private companion object // Only held while the car of an older version is taken over.
}
