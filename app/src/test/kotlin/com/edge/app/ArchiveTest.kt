package com.edge.app

import com.edge.core.Cars
import com.edge.core.simulatedTrip
import com.edge.core.studyFiles
import com.edge.core.studyTrip
import java.io.File
import java.io.IOException
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Clearing drives from the phone is the one thing that cannot be taken back, so every way to lose one is tried here. All drives are SIMULATED. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var folder: File
    private lateinit var store: TripStore
    private lateinit var health: Health
    private val link = StandIn()
    private val cloud = Cloud(link, newCloudSecret())

    private class StandIn : CloudLink {
        val kept = HashMap<String, ByteArray>()
        var offline = false
        override fun ask(method: String, path: String, headers: Map<String, String>, body: ByteArray?): CloudAnswer {
            if (offline) throw IOException("no connection")
            val name = path.removePrefix("/v1/trips").trim('/')
            return when (method) {
                "PUT" -> Base64.getDecoder().decode(body).let { kept[name] = it; CloudAnswer(200, "{\"sha\":\"${gitSum(it)}\"}".toByteArray()) }
                "DELETE" -> CloudAnswer(if (kept.remove(name) == null) 404 else 200, "{}".toByteArray())
                else -> if (name.isEmpty()) CloudAnswer(200, JSONObject().put("trips", JSONArray(kept.map { (trip, bytes) -> JSONObject().put("trip", trip).put("bytes", bytes.size) })).toString().toByteArray())
                else kept[name]?.let { CloudAnswer(200, it, gitSum(it)) } ?: CloudAnswer(404, ByteArray(0))
            }
        }
    }

    /** Fourteen drives on fourteen days, all sent. */
    @Before fun drives() {
        val one = File(temp.root, "one")
        simulatedTrip(one, Cars.EDGE, 90)
        val made = TripStore(one).list().single()
        folder = File(temp.root, "trips").apply { mkdirs() }
        for (day in 1..14) {
            val name = "%s_USB_202612%02dT080000Z_%08x".format(Cars.EDGE.filePrefix, day, day)
            made.csv.copyTo(File(folder, "$name.csv"))
            File(folder, "$name.json").writeText(JSONObject(made.info!!.readText()).put("start_utc", 1796112000.0 + day * 86400).toString())
        }
        store = TripStore(folder)
        health = Health(store, File(temp.root, "health"))
        for (trip in store.list()) studyTrip(trip.csv)
        assertTrue(CloudSender(store, cloud, "x").sendAll { false })
        assertEquals(14, link.kept.size)
    }

    @After fun closed() { Archive.open = null }

    private fun clear() = Archive.clear(store, health, cloud) { false }

    @Test fun `only what is older than the newest ten goes, and it opens again`() {
        val before = store.list()
        val summaries = health.summaries(Cars.EDGE)
        val oldest = before.last()
        val rows = oldest.csv.readLines().size
        val told = reportOf(oldest.csv)
        assertEquals(4, clear())
        assertEquals("the newest ten", before.take(10).map { it.id }, store.list().map { it.id })
        val gone = store.archived()
        assertEquals(before.drop(10).map { it.id }, gone.map { it.id })
        assertTrue("the details stay", gone.all { it.info != null && it.startMillis != null && it.archived && it.cloud?.state == InCloud.SENT })
        assertTrue("the large files are gone", gone.none { it.csv.exists() || studyFiles(it.csv).any(File::exists) })
        assertEquals("nothing more to do", 0, clear())
        // Android may empty the cache at any time.
        File(temp.root, "health").deleteRecursively()
        val after = health.summaries(Cars.EDGE)
        assertEquals(summaries.map { listOf(it.id, it.startMillis, it.km, it.values, it.codes) }, after.map { listOf(it.id, it.startMillis, it.km, it.values, it.codes) })
        // And back.
        val back = Archive.fetch(cloud, gone.last(), File(temp.root, "cloud"))
        assertEquals("its own name, so that its video is found", oldest.id, back.id)
        assertEquals(oldest.startMillis, back.startMillis)
        assertEquals("every row", rows, back.csv.readLines().size)
        assertEquals(told.findings.size, reportOf(back.csv).findings.size)
        assertEquals("the phone stays cleared", 4, store.archived().size)
    }

    @Test fun `what is not safe there stays`() {
        val old = store.list().drop(10)
        link.kept.remove(old[0].cloud!!.name) // Deleted there from another phone.
        val cut = cleanedTrip(old[1], "x").let { java.util.zip.GZIPInputStream(it.inputStream()).bufferedReader().readLines().dropLast(3) }
        link.kept[old[1].cloud!!.name] = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).bufferedWriter().use { w -> cut.forEach { w.write(it + "\n") } } }.toByteArray()
        store.markCloud(old[2], old[2].cloud!!.name, InCloud.WAITING)
        Archive.open = old[3].id // Somebody looks at it.
        assertEquals(0, clear())
        assertEquals(14, store.list().size)
        Archive.open = null
        assertEquals("only the last one is safe", 1, clear())
        assertEquals(old[3].id, store.archived().single().id)
    }

    @Test fun `without a connection, or told to stop, nothing goes`() {
        assertEquals(0, Archive.clear(store, health, cloud) { true })
        link.offline = true
        try { clear(); fail("it must not go on") } catch (expected: IOException) { }
        assertEquals(14, store.list().size)
    }

    @Test fun `a trip that was only sent to a place of the owner's own is hidden but never cleared`() {
        val old = store.list().drop(10)
        for (trip in old) { store.markCloud(trip, trip.cloud!!.name, InCloud.OUT); store.markUploaded(trip) }
        assertEquals(old.map { it.id }, Archive.older(store.list()).map { it.id })
        assertEquals(0, clear())
        assertEquals(14, store.list().size)
    }

    @Test fun `emptying the cloud brings them back first`() {
        clear()
        val names = store.archived().map { it.id }.toSet()
        link.offline = true
        try { emptyCloud(cloud, store, File(temp.root, "spare")); fail("not without a connection") } catch (expected: IOException) { }
        link.offline = false
        assertEquals("nothing lost", 14, link.kept.size)
        assertEquals(14, emptyCloud(cloud, store, File(temp.root, "spare")))
        assertEquals(0, link.kept.size)
        assertEquals(14, store.list().size)
        assertEquals(0, store.archived().size)
        assertTrue("and are not sent again", store.list().filter { it.id in names }.all { it.cloud?.state == InCloud.OUT })
        assertTrue(health.summaries(Cars.EDGE).size == 14)
    }

    @Test fun `deleting an archived one leaves nothing behind`() {
        clear()
        val trip = store.archived().first()
        assertTrue(store.delete(trip))
        assertTrue(folder.listFiles().orEmpty().none { it.name.startsWith(trip.id) })
        assertEquals(3, store.archived().size)
        assertNotNull(health.summaries(Cars.EDGE).size.takeIf { it == 13 })
    }

    @Test fun `nothing is cleared before a yes to the terms, or without sharing`() {
        val settings = AppSettings(RuntimeEnvironment.getApplication())
        assertTrue("on from the start", settings.archive)
        assertFalse(settings.clearing)
        settings.uploadOn = true
        settings.cloudTerms = CLOUD_TERMS
        settings.useTerms = "1" // The ones before, which said nothing about it.
        assertFalse(settings.clearing)
        settings.useTerms = USE_TERMS
        assertTrue(settings.clearing)
        settings.sendTo = SendTo.GITHUB
        assertFalse(settings.clearing)
        settings.sendTo = SendTo.CLOUD
        settings.archive = false
        assertFalse(settings.clearing)
    }
}
