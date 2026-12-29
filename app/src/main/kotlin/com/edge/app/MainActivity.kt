package com.edge.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.edge.core.simulatedOpener
import kotlinx.coroutines.flow.MutableStateFlow

/** What the screens can ask for. */
interface Actions {
    /** Asks Android for the adapter: the USB device, or Bluetooth. */
    fun allowAdapter()
    /** Another connection was chosen in Settings. */
    fun connectionChanged()
    fun startRecording()
    fun stopRecording()
    fun startDemo()
    fun stopDemo()
    fun askNotifications()
    fun sharingChanged()
    /** Asks for the camera when that is needed, then starts the dashcam if the owner wants it. */
    fun dashcamChanged()

    /** Reads the trouble codes over the running connection. Only reading: the app cannot clear them. */
    fun readCodes()
}

class MainActivity : ComponentActivity(), Actions {
    private val adapter = MutableStateFlow(AdapterStatus.NONE)
    private val sharing by lazy { Sharing(this) }
    private var asked: String? = null // The device we already asked about, so a No is not asked again and again.
    private val notificationAnswer = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val bluetoothAnswer = registerForActivityResult(ActivityResultContracts.RequestPermission()) { checkAdapter() }

    private val cameraAnswer = registerForActivityResult(ActivityResultContracts.RequestPermission()) { DashcamService.start(this) }

    private val usbEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkAdapter()
    }

    private var turned = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        turned = turning
        turning = false
        val dark = SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(dark, dark)
        fullScreen()
        // The page spins its gauges itself: [Glass]. Android's own turn of the whole picture would lie over that.
        window.attributes = window.attributes.apply { rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT }
        val events = IntentFilter(UsbAccess.ACTION_PERMISSION).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED); addAction(BluetoothAdapter.ACTION_STATE_CHANGED) }
        ContextCompat.registerReceiver(this, usbEvents, events, ContextCompat.RECEIVER_NOT_EXPORTED)
        asked = savedInstanceState?.getString(ASKED)
        if (savedInstanceState == null) {
            Runner.recover(TripStore.realFolder(this))
            noteAttached(intent)
            val settings = AppSettings(this)
            if (!settings.askedNotifications) {
                settings.askedNotifications = true
                askNotifications()
            }
        }
        Units.from(AppSettings(this))
        Analysis.load(this)
        val first = savedInstanceState == null && !Runner.live.value.running
        setContent {
            // The app already works underneath. Questions wait, because they would lie on top.
            var loading by rememberSaveable { mutableStateOf(first) }
            EdgeApp(adapter, this, ready = !loading)
            if (loading) LoadScreen { loading = false }
        }
    }

    /** The phone's own bars are hidden. A swipe from the edge brings them back for a moment. */
    private fun fullScreen() = WindowCompat.getInsetsController(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) fullScreen() // A question from Android, such as the one about USB, can bring the bars back.
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(ASKED, asked)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        noteAttached(intent)
    }

    /** Plugging the adapter in means the owner wants a recording, even after an earlier Stop. */
    private fun noteAttached(intent: Intent) {
        val old = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED || old) return
        Runner.stoppedByOwner = false
        checkAdapter() // Behind a locked screen there is no [onResume].
    }

    override fun onResume() {
        super.onResume()
        // Like a dashcam: when the car is switched on, the gauges show without unlocking the phone.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) setShowWhenLocked(AppSettings(this).autoRecord)
        // On the screen now, so Android allows the recording service to start. Not only because the phone was turned, and not over the demo.
        checkAdapter(look = !turned && !Runner.live.value.let { it.running && it.demo && !it.stopping })
        turned = false
        DashcamService.start(this) // The camera too is given only to what starts now.
    }

    override fun dashcamChanged() {
        if (Dashcam.allowed(this)) DashcamService.start(this) else cameraAnswer.launch(Manifest.permission.CAMERA)
    }

    override fun onStart() {
        super.onStart()
        sharing.start()
        UploadJob.schedule(this) // Each time the app comes to the front: Android can drop the job, and the analysis may have an answer.
    }

    override fun onStop() {
        super.onStop()
        sharing.stop()
        turning = isChangingConfigurations
        if (!isChangingConfigurations) stopDemo() // The demo has no service to keep it alive.
    }

    override fun onDestroy() {
        unregisterReceiver(usbEvents)
        super.onDestroy()
    }

    private fun checkAdapter(look: Boolean = true) {
        val status = Adapters.status(this)
        adapter.value = status
        when (status) {
            AdapterStatus.NONE, AdapterStatus.BLUETOOTH_OFF -> asked = null
            AdapterStatus.READY -> if (look && !Runner.stoppedByOwner && !recording()) RecordService.start(this)
            AdapterStatus.NEEDS_PERMISSION -> {
                if (asked != (UsbAccess.find(UsbAccess.manager(this))?.deviceName ?: BLUETOOTH)) allowAdapter()
            }
        }
    }

    private fun recording() = Runner.live.value.let { it.running && !it.demo && !it.stopping }

    override fun connectionChanged() {
        if (!recording()) checkAdapter()
    }

    override fun allowAdapter() {
        val device = UsbAccess.find(UsbAccess.manager(this))
        if (device == null) {
            asked = BLUETOOTH
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) bluetoothAnswer.launch(Manifest.permission.BLUETOOTH_CONNECT)
            return
        }
        asked = device.deviceName
        UsbAccess.ask(this, device)
    }

    override fun startRecording() {
        Runner.stoppedByOwner = false
        checkAdapter()
    }

    override fun stopRecording() = RecordService.stop(this)

    override fun startDemo() {
        val settings = AppSettings(this).run { engine().copy(light = false, car = demoCar, readType = false, codesOnNews = false, recall = false) }
        Runner.start(demo = true, folder = TripStore.demoFolder(this), opener = simulatedOpener(settings.car), settings = settings)
    }

    override fun stopDemo() {
        if (Runner.live.value.demo) Runner.stop()
    }

    override fun askNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val name = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(this, name) != PackageManager.PERMISSION_GRANTED) notificationAnswer.launch(name)
    }

    override fun readCodes() {
        Runner.readCodes()
    }

    override fun sharingChanged() {
        sharing.stop()
        sharing.start()
    }

    private companion object {
        var turning = false // The page is built anew because the phone was turned. The next one asks for it.
        const val ASKED = "asked"
        const val BLUETOOTH = "bluetooth"
    }
}
