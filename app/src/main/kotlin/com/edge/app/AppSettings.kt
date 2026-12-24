package com.edge.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.EngineSettings

/** Where finished trips go. */
enum class SendTo { CLOUD, GITHUB, SERVER }

/** The owner's choices. The server token is not here, see [TokenStore]. */
class AppSettings(context: Context) {
    private val saved = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The car the adapter is plugged into. */
    var car: CarProfile
        get() = Cars.byId(saved.getString("car", null))
        set(value) = saved.edit().putString("car", value.id).apply()

    /** The paired Bluetooth adapter to use when no cable is in. Null: cable only. */
    var bluetooth: Paired?
        get() = saved.getString("bluetooth_address", null)?.let { Paired(saved.getString("bluetooth_name", null).orEmpty(), it) }
        set(value) = saved.edit().putString("bluetooth_address", value?.address).putString("bluetooth_name", value?.name).apply()

    var fordReads: Boolean
        get() = saved.getBoolean("ford_reads", true)
        set(value) = saved.edit().putBoolean("ford_reads", value).apply()

    /** Goes on watching for the car after it was parked, and after the phone was restarted. */
    var autoRecord: Boolean
        get() = saved.getBoolean("auto_record", true)
        set(value) = saved.edit().putBoolean("auto_record", value).apply()

    var dashcam: Boolean
        get() = saved.getBoolean("dashcam", false)
        set(value) = saved.edit().putBoolean("dashcam", value).apply()

    /** Null: the first one on the back. */
    var filmCamera: String?
        get() = saved.getString("film_camera", null)
        set(value) = saved.edit().putString("film_camera", value).apply()

    var filmQuality: Quality
        get() = Quality.entries.find { it.name == saved.getString("film_quality", null) } ?: Quality.LOW
        set(value) = saved.edit().putString("film_quality", value.name).apply()

    /** Engine sound made from the log while a video is played. */
    var engineSound: Boolean
        get() = saved.getBoolean("engine_sound", true)
        set(value) = saved.edit().putBoolean("engine_sound", value).apply()

    /** The room all films may take together, without those the owner keeps. */
    var filmBytes: Long
        get() = saved.getLong("film_bytes", 4_000_000_000)
        set(value) = saved.edit().putLong("film_bytes", value).apply()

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

    fun engine() = EngineSettings(fordReads = fordReads, car = car)
}
