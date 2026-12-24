package com.edge.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Picture size, and bits per second. */
enum class Quality(val label: String, val wide: Int, val high: Int, val bits: Int) {
    /** 480 lines are the least that every phone with a camera has to film. */
    LOW("Small, 720 x 480", 720, 480, 1_200_000),
    HD("Normal, 1280 x 720", 1280, 720, 4_000_000),
    FULL("Sharp, 1920 x 1080", 1920, 1080, 9_000_000);

    fun hours(bytes: Long): Double = bytes * 8.0 / bits / 3600
}

/** A camera of this phone, as the owner would call it. */
data class Lens(val id: String, val label: String, val front: Boolean)

/** The cameras Android lets an app use, those on the back first. Some phones hide their extra ones. */
fun lensesOf(context: Context): List<Lens> = try {
    val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val found = manager.cameraIdList.mapNotNull { id ->
        val about = manager.getCameraCharacteristics(id)
        val front = when (about.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_BACK -> false
            CameraCharacteristics.LENS_FACING_FRONT -> true
            else -> return@mapNotNull null
        }
        val wide = about.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        val focal = about.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
        val angle = if (wide != null && focal != null && focal > 0) Math.toDegrees(2 * atan2(wide / 2.0, focal.toDouble())).roundToInt() else null
        Triple(id, front, angle)
    }.sortedBy { it.second }
    found.map { (id, front, angle) -> Lens(id, lensName(front, angle, found.count { it.second == front } > 1), front) }
} catch (e: Exception) { // Switched off by the owner of the phone, or broken.
    Log.w("EdgeCamera", "The cameras cannot be listed", e)
    emptyList()
}

internal fun lensName(front: Boolean, angle: Int?, several: Boolean): String =
    (if (front) "Screen side, looks into the car" else "Back, looks at the road") + if (several && angle != null) ", $angle° wide" else ""

/** How far the picture has to be turned, in degrees. [turn] is how the phone is held. */
internal fun hintOf(sensor: Int, turn: Int, front: Boolean): Int = (sensor + if (front) 360 - turn else turn) % 360

/** How the phone is held, in quarter turns, from where down is. As Android's own OrientationEventListener counts it. */
internal fun turnOf(x: Float, y: Float, z: Float): Int? {
    if ((x * x + y * y) * 4 < z * z) return null // Lying flat: no telling.
    val degrees = 90 - Math.toDegrees(atan2(y.toDouble(), -x.toDouble())).roundToInt()
    return ((degrees + 45).mod(360)) / 90 * 90
}

/**
 * Films with the chosen camera, in pieces of about a minute, so that little is lost when something goes wrong.
 * No sound. Everything happens on its own thread.
 */
internal class Filmer(private val context: Context) {
    private val thread = HandlerThread("edge-camera").apply { start() }
    private val hands = Handler(thread.looper)
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var take: Take? = null

    /** Set until the next [start]. */
    @Volatile var problem: String? = null
        private set
    @Volatile var filming = false
        private set

    /** [trip] and [at] say where in which trip this begins. */
    fun start(store: FilmStore, trip: String, at: Double, lens: String?, quality: Quality, limit: Long) {
        val asked = SystemClock.elapsedRealtime()
        hands.post {
            if (take != null) return@post
            problem = null
            take = Take(store, trip, at - asked / 1000.0, lens, quality, limit).also { it.prepare() }
        }
    }

    fun stop() = hands.post { finish() }

    /** Something happened: this piece stays, and the one before it when this one has only just begun. */
    fun keep() = hands.post { take?.keep() }

    fun end() {
        stop()
        thread.quitSafely()
    }

    private fun finish() {
        take?.close()
        take = null
        filming = false
    }

    private fun fail(from: Take, text: String, e: Exception? = null) {
        if (from !== take) return
        Log.w(TAG, text, e)
        finish()
        problem = text
    }

    private inner class Take(val store: FilmStore, val trip: String, val offset: Double, val lens: String?, val quality: Quality, val limit: Long) : SensorEventListener {
        private var closed = false
        private var recorder: MediaRecorder? = null
        private var camera: CameraDevice? = null
        private var session: CameraCaptureSession? = null
        private var part: File? = null
        private var next: File? = null
        private var from = 0.0
        private var jolt = false
        private var before: Film? = null
        private var turn = 0

        private fun now() = SystemClock.elapsedRealtime() / 1000.0 + offset

        fun prepare() {
            sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, hands) }
            hands.postDelayed({ if (!closed) open() }, 300) // By then it is known how the phone is held.
        }

        @SuppressLint("MissingPermission") // Asked for in the first line.
        private fun open() {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return fail(this, "The app may not use the camera.")
            try {
                val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val lenses = lensesOf(context)
                val chosen = lenses.find { it.id == lens } ?: lenses.firstOrNull() ?: return fail(this, "This phone has no camera to use.")
                val id = chosen.id
                val about = manager.getCameraCharacteristics(id)
                part = store.begin()
                recorder = recorder(part!!, hintOf(about.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90, turn, chosen.front))
                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (closed) return device.close()
                        camera = device
                        attempt { film(device, about) }
                    }
                    override fun onDisconnected(device: CameraDevice) {
                        device.close()
                        fail(this@Take, "Another app uses the camera.")
                    }
                    override fun onError(device: CameraDevice, error: Int) {
                        device.close()
                        fail(this@Take, "The camera does not work now (error $error).")
                    }
                }, hands)
            } catch (e: Exception) { // Camera and recorder report faults in a dozen ways. None may end a recording of the car.
                fail(this, "The camera cannot be used now.", e)
            }
        }

        private fun attempt(work: () -> Unit) = try {
            work()
        } catch (e: Exception) {
            fail(this, "The camera cannot be used now.", e)
        }

        private fun recorder(file: File, hint: Int): MediaRecorder {
            @Suppress("DEPRECATION") val made = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            return made.apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(file)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(quality.wide, quality.high)
                setVideoFrameRate(FRAMES)
                setVideoEncodingBitRate(quality.bits)
                setMaxFileSize(quality.bits / 8L * PIECE_S)
                setOrientationHint(hint)
                setOnInfoListener { _, what, _ -> if (!closed) attempt { told(what) } }
                setOnErrorListener { _, what, _ -> fail(this@Take, "Filming stopped (error $what).") }
                prepare()
            }
        }

        /** The next piece follows without a gap. */
        private fun told(what: Int) {
            when (what) {
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> if (next == null) next = store.begin().also { recorder?.setNextOutputFile(it) }
                MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED -> {
                    val at = now()
                    save(at)
                    part = next
                    next = null
                    from = at
                    store.makeRoom(limit)
                }
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> fail(this, "Filming starts again.") // The next piece was not taken in time.
            }
        }

        @Suppress("DEPRECATION") // The newer way needs Android 9.
        private fun film(device: CameraDevice, about: CameraCharacteristics) {
            val surface = recorder!!.surface
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(ready: CameraCaptureSession) {
                    if (closed) return
                    attempt {
                        session = ready
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(surface)
                            // Slower pictures in the dark are brighter.
                            about.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
                                .filter { it.upper == FRAMES && it.lower >= 15 }.minByOrNull { it.lower }?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.lower, it.upper)) }
                            if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in (about.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)))
                                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                        }
                        ready.setRepeatingRequest(request.build(), null, hands)
                        recorder!!.start()
                        from = now()
                        filming = true
                    }
                }
                override fun onConfigureFailed(refused: CameraCaptureSession) = fail(this@Take, "The camera does not take this picture size.")
            }, hands)
        }

        private fun save(at: Double) {
            val file = part ?: return
            before = if (at - from < 1) null.also { file.delete() } else store.add(file, trip, from, at, if (jolt) Kept.JOLT else Kept.NO)
            jolt = false
            part = null
        }

        fun keep() {
            jolt = true
            if (now() - from < LEAD_S) before = before?.let { if (it.kept == Kept.NO) store.keep(it, Kept.JOLT) else it }
        }

        fun close() {
            closed = true
            sensors?.unregisterListener(this)
            val at = now()
            try {
                if (filming) recorder?.stop()
            } catch (e: RuntimeException) { // Not one picture arrived.
                Log.w(TAG, "Nothing was filmed", e)
                part?.delete()
                part = null
            }
            if (filming) save(at)
            part?.delete()
            next?.delete()
            try {
                recorder?.release()
                camera?.close()
            } catch (e: RuntimeException) {
                Log.w(TAG, "The camera did not close well", e)
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            val (x, y, z) = event.values
            turnOf(x, y, z)?.let { if (!filming) turn = it }
            if (filming && abs(sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH) > JOLT) keep()
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private companion object {
        const val TAG = "EdgeCamera"
        const val FRAMES = 30
        const val PIECE_S = 60
        const val LEAD_S = 20
        const val JOLT = 12f // m/s². PROVISIONAL: a phone in a holder shakes over a bad road too.
    }
}
