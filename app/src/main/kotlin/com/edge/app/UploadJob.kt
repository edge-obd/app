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
        cancelled = stop
        val given = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) params.network else null
        Thread({
            val again = try {
                sendAll(given, stop)
            } catch (e: Exception) { // Whatever a server or a damaged file brings. Never a crash.
                Log.w("EdgeUpload", "Sending failed", e)
                true
            }
            if (!stop.get()) jobFinished(params, again)
        }, "edge-upload").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        cancelled.set(true)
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
        val wifi = connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        if (!mayUse(settings.wifiOnly, wifi)) return true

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

    companion object {
        private const val ID = 1

        private fun keys(context: Context, settings: AppSettings) = TokenStore(context, if (settings.sendTo == SendTo.CLOUD) TokenStore.CLOUD else TokenStore.OWN)

        fun mayUse(wifiOnly: Boolean, isWifi: Boolean) = isWifi || !wifiOnly

        /** Does nothing unless the owner has turned sending on. [now] also restarts a wait after a failed try. */
        fun schedule(context: Context, now: Boolean = false) {
            val settings = AppSettings(context)
            if (!settings.sending || !keys(context, settings).exists) return
            if (settings.sendTo == SendTo.CLOUD && CLOUD_ADDRESS.isEmpty()) return // Nowhere to send to yet.
            val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (!now && jobs.getPendingJob(ID) != null) return
            val job = JobInfo.Builder(ID, ComponentName(context, UploadJob::class.java))
            if (settings.wifiOnly && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                job.setRequiredNetwork(
                    NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .build(),
                )
            } else {
                job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            }
            jobs.schedule(job.build())
        }

        fun cancel(context: Context) {
            (context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).cancel(ID)
        }
    }
}
