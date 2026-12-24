package com.edge.app

import android.content.Context
import android.net.Uri
import com.edge.core.CarProfile
import com.edge.core.Cars
import com.edge.core.EngineSettings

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

    var uploadOn: Boolean
        get() = saved.getBoolean("upload_on", false)
        set(value) = saved.edit().putBoolean("upload_on", value).apply()

    var wifiOnly: Boolean
        get() = saved.getBoolean("wifi_only", true)
        set(value) = saved.edit().putBoolean("wifi_only", value).apply()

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

    fun engine() = EngineSettings(fordReads = fordReads, car = car)
}
