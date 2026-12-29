package com.edge.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import com.edge.core.studyTrip
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Sends finished real trips to the cloud, or to the owner's own server or private GitHub repository, when Android finds the right network. */
class UploadJob : JobService() {
    private var cancelled = AtomicBoolean()

    override fun onStartJob(params: JobParameters): Boolean {
        val stop = AtomicBoolean()
        if (params.jobId != LOOK) cancelled = stop
        val given = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) params.network else null
        Thread({
            val again = try {
                if (params.jobId == LOOK) false.also { lookAgain(given, params.extras.getInt(LEFT)) } else sendAll(given, stop)
            } catch (e: Exception) { // Whatever a server or a damaged file brings. Never a crash.
                Log.w("EdgeUpload", "Sending failed", e)
                true
            }
            if (!stop.get()) jobFinished(params, again)
        }, "edge-upload").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId != LOOK) cancelled.set(true)
        return true // Try again later.
    }

    /** True when it should be tried again later. */
    private fun sendAll(given: Network?, stop: AtomicBoolean): Boolean {
        val settings = AppSettings(this)
        if (!settings.sending) return false
        val token = keys(this, settings).load()
        if (token == null) {
            settings.lastUpload = "Not sent: enter the key again."
            return false
        }
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = given ?: connectivity.activeNetwork ?: return true
        if (!mayUse(settings.wifiOnly, isWifi(connectivity, network))) return true

        val store = TripStore(TripStore.realFolder(this))
        if (settings.sendTo == SendTo.CLOUD) return sendToCloud(settings, store, network, stop)
        val packed = File(cacheDir, "upload.gz")
        val toGitHub = settings.sendTo == SendTo.GITHUB
        val repo = if (toGitHub) gitHubRepo(settings.gitHub) else null
        if (toGitHub && repo == null) return false
        val gitHub = repo?.let { GitHubSender(it, GitHubWeb(token, network::openConnection)) }
        var sent = 0
        try {
            // In any order, so that one trip the server refuses cannot hold back the others for good.
            // Looked at again after each round: a trip can end while the others are being sent.
            val done = HashSet<String>()
            while (true) {
                val waiting = store.list().filter { !it.uploaded && done.add(it.id) }.shuffled()
                if (waiting.isEmpty()) break
                for (trip in waiting) {
                    for (file in trip.files + studyTrip(trip.csv)) {
                        if (stop.get()) return true
                        if (gitHub != null) gitHub.send(file, packed) else sendFile(network, settings.serverAddress, token, file, packed)
                    }
                    store.markUploaded(trip)
                    sent++
                }
            }
            settings.lastUpload = if (sent == 0) "Nothing left to send." else "Sent $sent ${if (sent == 1) "trip" else "trips"}."
            return false
        } catch (e: IOException) {
            settings.lastUpload = "Sent $sent, then stopped: ${e.message ?: "no connection"}."
            return e !is Refused
        } finally {
            packed.delete()
        }
    }

    private fun sendToCloud(settings: AppSettings, store: TripStore, network: Network, stop: AtomicBoolean): Boolean {
        val sender = CloudSender(store, cloudOf(this, network::openConnection) ?: return false, packageManager.getPackageInfo(packageName, 0).versionName.orEmpty())
        try {
            if (!sender.sendAll { stop.get() || !settings.sending || settings.sendTo != SendTo.CLOUD }) return stop.get()
            look(network, LOOKS)
            if (settings.clearing) try {
                Archive.clear(store, Health(store, File(cacheDir, "health")), cloudOf(this, network::openConnection) ?: return false) { stop.get() || !settings.clearing }
            } catch (e: IOException) {
                Log.w("EdgeArchive", "Older drives stay for now", e)
            }
            settings.lastUpload = if (sender.sent == 0) "Nothing left to send." else "Sent ${sender.sent} ${if (sender.sent == 1) "trip" else "trips"}."
            return false
        } catch (e: CloudClosed) {
            settings.lastUpload = e.message.orEmpty()
            return true // Android waits longer after each try.
        } catch (e: IOException) {
            settings.lastUpload = "Sent ${sender.sent}, then stopped: ${e.message ?: "no connection"}."
            return e !is Refused
        }
    }

    private fun isWifi(connectivity: ConnectivityManager, network: Network) =
        connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

    /** Android 8 has no job for "any Wi-Fi", so the network is looked at here too. */
    private fun lookAgain(given: Network?, left: Int) {
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = given ?: connectivity.activeNetwork
        val wifiOnly = AppSettings(this).wifiOnly
        if (network != null && mayUse(wifiOnly, isWifi(connectivity, network))) look(network, left) else if (left > 0) lookLater(this, wifiOnly, left - 1)
    }

    /** Fetches what the analysis says. It needs some minutes after a trip has arrived, so it is asked again up to [left] times. */
    private fun look(network: Network?, left: Int) {
        val settings = AppSettings(this)
        if (!Analysis.isOn(settings)) return
        val complete = try {
            Analysis.fetch(this, (if (network == null) cloudOf(this) else cloudOf(this, network::openConnection)) ?: return, TripStore(TripStore.realFolder(this)))
        } catch (e: IOException) {
            Log.w("EdgeAnalysis", "No answer", e)
            false
        }
        if (complete || left <= 0) return
        lookLater(this, settings.wifiOnly, left - 1)
    }

    companion object {
        private const val ID = 1
        internal const val LOOK = 2
        private const val LEFT = "left"
        private const val LOOKS = 5
        private const val SETTLE_MS = 10_000L
        private const val LOOK_AGAIN_MS = 4 * 60_000L

        private fun keys(context: Context, settings: AppSettings) = TokenStore(context, if (settings.sendTo == SendTo.CLOUD) TokenStore.CLOUD else TokenStore.OWN)

        fun mayUse(wifiOnly: Boolean, isWifi: Boolean) = isWifi || !wifiOnly

        /**
         * "Wi-Fi only" means any Wi-Fi, also a phone's hotspot. Android calls that one metered, so a job that asks for an
         * unmetered network never ran there: on 2026-12-26 the trips went out and the answer never came back.
         */
        private fun jobOn(context: Context, id: Int, wifiOnly: Boolean): JobInfo.Builder {
            val job = JobInfo.Builder(id, ComponentName(context, UploadJob::class.java))
            if (!wifiOnly || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            return job.setRequiredNetwork(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build(),
            )
        }

        internal fun lookLater(context: Context, wifiOnly: Boolean, left: Int) {
            val job = jobOn(context, LOOK, wifiOnly).setMinimumLatency(LOOK_AGAIN_MS).setExtras(PersistableBundle().apply { putInt(LEFT, left) })
            (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).schedule(job.build())
        }

        /** Does nothing unless the owner has turned sending on. [now] also restarts a wait after a failed try. */
        fun schedule(context: Context, now: Boolean = false) {
            val settings = AppSettings(context)
            if (!settings.sending || !keys(context, settings).exists) return
            if (settings.sendTo == SendTo.CLOUD && CLOUD_ADDRESS.isEmpty()) return // Nowhere to send to yet.
            val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (!now && jobs.getPendingJob(ID) != null) return
            val job = jobOn(context, ID, settings.wifiOnly)
            // Not while the app is still opening: on a slow phone Android gave the job up after 18 seconds, seen on 2026-12-25.
            if (!now) job.setMinimumLatency(SETTLE_MS)
            jobs.schedule(job.build())
        }

        fun cancel(context: Context) {
            val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            jobs.cancel(ID)
            jobs.cancel(LOOK)
        }
    }
}
