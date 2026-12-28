package com.edge.app

import android.app.job.JobScheduler
import android.net.NetworkCapabilities
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Trips on disk and the upload rules. Nothing here goes on a network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilesTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var store: TripStore
    private val id = "Edge_USB_20261223T120000Z_0123abcd"

    @Before fun setUp() {
        store = TripStore(temp.root)
    }

    private fun file(name: String, text: String = "x") = File(temp.root, name).apply { writeText(text) }

    @Test fun listsOnlyFinishedTrips() {
        file("$id.csv")
        file("$id.json", """{"start_utc": 1798027200.5, "seconds": 61.0, "rows": 900, "ended": "engine off"}""")
        file("Edge_USB_20261223T130000Z_0123abcd.csv.partial")
        file("notes.csv")
        val trip = store.list().single()
        assertEquals(id, trip.id)
        assertEquals(1798027200500L, trip.startMillis)
        assertEquals(900, trip.rows)
        assertEquals("engine off", trip.ended)
        assertFalse(trip.uploaded)
    }

    @Test fun aDamagedDetailsFileDoesNotHideTheTrip() {
        file("$id.csv")
        file("$id.json", "{")
        val trip = store.list().single()
        assertNull(trip.startMillis)
        assertNull(trip.seconds)
    }

    @Test fun sendingKeepsTheTripAndDeletingRemovesAllOfIt() {
        file("$id.csv")
        file("$id.json", "{}")
        store.study()
        assertEquals("only the trip is listed", 1, store.list().size)
        assertEquals("tags and number rows next to it", 4, temp.root.listFiles()!!.size)
        store.markUploaded(store.list().single())
        assertTrue(store.list().single().uploaded)
        assertTrue(store.delete(store.list().single()))
        assertEquals(0, temp.root.listFiles()!!.size)
    }

    /** Works on every computer. The next test needs one that writes paths with "/". */
    @Test fun onlyRealTripsAndTheirVideoAreOpenForSharing() {
        val context = RuntimeEnvironment.getApplication()
        val open = ArrayList<String>()
        context.resources.getXml(R.xml.shared_files).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name != "paths") open.add(xml.name + ":" + xml.getAttributeValue(null, "path"))
            }
        }
        assertEquals("the last one holds only a newer version of the app, on its way to Android", listOf("files-path:trips/", "files-path:films/", "cache-path:updates/"), open)
        assertEquals(File(context.filesDir, "trips"), TripStore.realFolder(context))
        assertEquals(File(context.filesDir, "demo"), TripStore.demoFolder(context))
    }

    @Test fun demoFilesCannotBeShared() {
        // FileProvider itself compares paths with "/", as on Android, so it refuses every file on Windows.
        assumeTrue(File.separatorChar == '/')
        val context = RuntimeEnvironment.getApplication()
        val authority = context.packageName + ".files"
        val real = File(TripStore.realFolder(context).apply { mkdirs() }, "$id.csv").apply { writeText("x") }
        val demo = File(TripStore.demoFolder(context).apply { mkdirs() }, "$id.csv").apply { writeText("x") }
        assertNotNull(FileProvider.getUriForFile(context, authority, real))
        assertThrows(IllegalArgumentException::class.java) { FileProvider.getUriForFile(context, authority, demo) }
    }

    @Test fun onlyPlainHttpsAddressesAreAccepted() {
        assertEquals("https://trips.example/upload/a.csv", uploadAddress(" https://trips.example/ ", "a.csv").toString())
        assertEquals("https://example.com/edge/upload/a.csv", uploadAddress("https://example.com/edge", "a.csv").toString())
        for (bad in listOf("", "trips.example", "http://trips.example", "https://", "https://a:b@trips.example", "https://trips.example?x=1", "not an address")) {
            assertNull(bad, uploadAddress(bad, "a.csv"))
        }
    }

    @Test fun tokenRules() {
        assertTrue(tokenLooksRight("a".repeat(24)))
        assertFalse(tokenLooksRight("a".repeat(23)))
        assertFalse(tokenLooksRight("a".repeat(24) + "\n"))
    }

    @Test fun packedFileUnpacksToTheSameBytes() {
        val source = file("in.csv", "abc")
        val packed = File(temp.root, "out.gz")
        val sums = pack(source, packed)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sums.whole)
        val sent = java.security.MessageDigest.getInstance("SHA-256").digest(packed.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(sent, sums.packed)
        assertEquals("abc", GZIPInputStream(packed.inputStream()).bufferedReader().readText())
    }

    @Test fun theServerMustNameTheSameChecksum() {
        assertTrue(isConfirmed("""{"ok": true, "sha256": "ab"}""", "ab"))
        assertFalse(isConfirmed("""{"ok": true, "sha256": "cd"}""", "ab"))
        assertFalse(isConfirmed("""{"ok": true}""", "ab"))
        assertFalse(isConfirmed("<html>", "ab"))
    }

    @Test fun mobileDataOnlyWhenTheOwnerAllowsIt() {
        assertTrue(UploadJob.mayUse(wifiOnly = true, isWifi = true))
        assertFalse(UploadJob.mayUse(wifiOnly = true, isWifi = false))
        assertTrue(UploadJob.mayUse(wifiOnly = false, isWifi = false))
    }

    /** A hotspot is Wi-Fi that Android calls metered. The answer of the analysis must come there too, but not over mobile data. */
    @Test fun theAnswerIsFetchedOnAnyWifiAndAHotspotToo() {
        val app = RuntimeEnvironment.getApplication()
        val jobs = app.getSystemService(JobScheduler::class.java)
        UploadJob.lookLater(app, wifiOnly = true, left = 3)
        val asked = jobs.getPendingJob(UploadJob.LOOK)!!.requiredNetwork!!
        assertTrue(asked.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        assertFalse(asked.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        UploadJob.lookLater(app, wifiOnly = false, left = 3)
        val any = jobs.getPendingJob(UploadJob.LOOK)!!.requiredNetwork!!
        assertFalse(any.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    @Test fun sendingIsOffAndWifiOnlyFromTheStart() {
        val settings = AppSettings(RuntimeEnvironment.getApplication())
        assertFalse(settings.uploadOn)
        assertTrue(settings.wifiOnly)
    }
}
