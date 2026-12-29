package com.edge.app

import com.edge.core.Cars
import com.edge.core.simulatedTrip
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** All trips here are SIMULATED. The cloud is a stand-in that keeps the rules of worker.js. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudTest {
    @get:Rule val temp = TemporaryFolder()

    private val secretWords = listOf("SECRETNOTE", "ELM327", "android 0", "1FMZZZZZZZZZZ0000", "123456", "1767323045")

    private fun trip(): Trip {
        val csv = File(temp.root, "Edge_USB_20260102T030405Z_0123abcd.csv")
        csv.writeText("Time (s),RPM,ODO (km),VSS (km/h),HOME (text),FRESHMASK (bits)\n1,800,123456,0,x,15\n2,900,123456,10,x,5\n3,,,,,0\n4,1FMZZZZZZZZZZ0000,123456,1,x,1\n5,900\n")
        val info = File(temp.root, "Edge_USB_20260102T030405Z_0123abcd.json")
        val codes = JSONObject().put("stored", JSONArray(listOf("P0036"))).put("clearedKm", 12340).put("lampKm", JSONObject.NULL).put("lamp", false).put("vin", "1FMZZZZZZZZZZ0000")
        info.writeText(JSONObject().put("id", "Edge_USB_20260102T030405Z_0123abcd").put("car", "edge").put("logger", "android 0.9.0").put("adapter", "ELM327 V1.3A").put("clock_ok", true)
            .put("start_utc", 1767323045.486).put("marks", JSONArray(listOf("SECRETNOTE"))).put("ended", "SECRETNOTE").put("rows", 3).put("seconds", 3.5).put("codes", codes).toString())
        return TripStore(temp.root).list().single()
    }

    private fun text(packed: ByteArray) = GZIPInputStream(ByteArrayInputStream(packed)).bufferedReader().readText()

    @Test fun onlyWhatIsOnTheListLeavesThePhone() {
        val text = text(cleanedTrip(trip(), "0.10.0"))
        for (word in secretWords) assertFalse(word, word in text)
        val lines = text.trim().lines()
        val about = JSONObject(lines[0])
        assertEquals(setOf("format", "app", "car", "seconds", "rows", "codes"), about.keys().asSequence().toSet())
        assertEquals(setOf("lamp", "stored", "clearedKm"), about.getJSONObject("codes").keys().asSequence().toSet())
        assertEquals(12000, about.getJSONObject("codes").getInt("clearedKm"))
        assertEquals("Time (s),RPM,VSS (km/h),FRESHMASK (bits)", lines[1])
        // The bits move together with their columns: 15 was all four, 5 was the first and the third.
        assertEquals(listOf("1,800,0,3", "2,900,10,3", "3,,,0"), lines.drop(2))
    }

    @Test fun theNameTellsTheDayAndNothingElse() {
        val name = newCloudName(trip(), ZoneOffset.UTC)
        assertTrue(name, Regex("edge-2026-01-02-[0-9a-f]{16}").matches(name))
        assertTrue(name != newCloudName(trip(), ZoneOffset.UTC))
        assertEquals(LocalDate.of(2026, 1, 2), CloudTrip(name, 1).day)
        val noClock = newCloudName(trip().copy(startMillis = null))
        assertTrue(noClock, noClock.startsWith("edge-2000-01-01-"))
        assertNull(CloudTrip(noClock, 1).day)
    }

    @Test fun aTripFromTheCloudOpensLikeAnyOther() {
        for (car in listOf(Cars.EDGE, Cars.SAAB)) {
            val folder = File(temp.root, car.id)
            simulatedTrip(folder, car, 120)
            val trip = TripStore(folder).list().single()
            val cloud = CloudTrip(newCloudName(trip), 1)
            val back = unpackCloudTrip(cloud, cleanedTrip(trip, "x"), File(temp.root, "back-${car.id}"))
            assertTrue(back.name, Cars.TRIP_NAME.matches(back.name))
            val opened = TripStore(back.parentFile!!).list().single()
            assertEquals(car, opened.car)
            val graphs = Graphs.ofTrip(Guides.of(car))
            val (before, after) = listOf(trip, opened).map { one -> samplesOf(one.csv, car, graphs).map { it.at to it.values } }
            assertTrue("something to compare", before.size > 50 && before.any { (_, values) -> values.count { it != null } > 5 })
            assertEquals("the same graphs", before, after)
            assertEquals(reportOf(trip.csv).findings.size, reportOf(opened.csv).findings.size)
        }
    }

    private inner class StandIn : CloudLink {
        val folders = HashMap<String, HashMap<String, ByteArray>>()
        val news = HashSet<String>()
        var asked = 0
        var damage = false
        var fault: String? = null // What a 503 says, while there is one.
        override fun ask(method: String, path: String, headers: Map<String, String>, body: ByteArray?): CloudAnswer {
            asked++
            fault?.let { if (method == "PUT" || method == "POST") return CloudAnswer(503, it.toByteArray()) }
            if (path == "/v1/news") {
                assertNull("no key with an address", headers["Authorization"])
                JSONObject(String(body!!)).getString("email").let { if (method == "POST") news += it else news -= it }
                return CloudAnswer(200, "{\"ok\":true}".toByteArray())
            }
            val key = headers["Authorization"]!!
            assertTrue(key, Regex("Bearer [A-Za-z0-9_-]{43}").matches(key))
            val folder = folders.getOrPut(key) { HashMap() }
            val name = path.removePrefix("/v1/trips").trim('/')
            return when (method) {
                "PUT" -> if (headers["X-Terms"] != CLOUD_TERMS) CloudAnswer(403, ByteArray(0)) else Base64.getDecoder().decode(body).let {
                    folder[name] = it
                    CloudAnswer(200, "{\"sha\":\"${if (damage) "x" else gitSum(it)}\"}".toByteArray())
                }
                "DELETE" -> CloudAnswer(if (folder.remove(name) == null) 404 else 200, "{}".toByteArray())
                else -> if (name.isEmpty()) CloudAnswer(200, JSONObject().put("trips", JSONArray(folder.map { (trip, bytes) -> JSONObject().put("trip", trip).put("bytes", bytes.size) } + JSONObject().put("trip", "../x"))).toString().toByteArray())
                else folder[name]?.let { CloudAnswer(200, it, if (damage) "x" else gitSum(it)) } ?: CloudAnswer(404, ByteArray(0))
            }
        }
    }

    @Test fun thereAndBackAndGone() {
        val link = StandIn()
        val mine = newCloudSecret()
        assertTrue(cloudSecretLooksRight(mine))
        val cloud = Cloud(link, mine)
        val packed = cleanedTrip(trip(), "x")
        val name = newCloudName(trip())
        cloud.send(name, packed)
        assertEquals(listOf(CloudTrip(name, packed.size.toLong())), cloud.list())
        assertArrayEquals(packed, cloud.get(name))
        assertEquals("another key, another folder", emptyList<CloudTrip>(), Cloud(link, newCloudSecret()).list())
        link.damage = true
        assertThrows(java.io.IOException::class.java) { cloud.send(name, packed) }
        assertThrows(java.io.IOException::class.java) { cloud.get(name) }
        cloud.delete(name)
        cloud.delete(name)
        assertEquals(emptyList<CloudTrip>(), cloud.list())
        assertThrows(Refused::class.java) { cloud.get(name) }
    }

    @Test fun anAddressForNewsGoesAlone() {
        val link = StandIn()
        Cloud.news(link, "someone@example.invalid", true)
        assertEquals(setOf("someone@example.invalid"), link.news)
        Cloud.news(link, "someone@example.invalid", false)
        assertTrue(link.news.isEmpty())
        assertTrue(emailLooksRight("a.b+c@mail.example.invalid"))
        for (bad in listOf("", "a", "a@b", "a@b.c", "a b@example.invalid", "a@example.invalid,b@example.invalid", "a@example.invalid\nx")) assertFalse(bad, emailLooksRight(bad))
    }

    /** The phone and the cloud must agree on the version of the terms, and the pages in the app must be the published ones. */
    @Test fun theTermsAreTheSameEverywhere() {
        fun found(vararg places: String) = places.map(::File).firstOrNull { it.exists() }
        found("../../21_Cloud_Receiver/shared/worker.js", "../cloud/worker.js")?.let { assertTrue("TERMS = \"$CLOUD_TERMS\"" in it.readText()) }
        for (paper in Paper.entries) {
            val name = paper.file.uppercase().replace(".MD", ".md")
            val here = File("src/main/assets/${paper.file}").readText().replace("\r", "")
            val public = found("../../22_EDGE-OBD/app/docs/$name", "../../22_EDGE-OBD/app/$name", "../docs/$name", "../$name")
            assertEquals(paper.title, public!!.readText().replace("\r", ""), here)
            if (paper == Paper.USE || paper == Paper.CLOUD) assertTrue("Version ${if (paper == Paper.USE) USE_TERMS else CLOUD_TERMS}," in here)
            if (paper != Paper.PARTS) assertTrue("the owner is named", "Revapple Labs" in here)
        }
        val pages = File("src/main/kotlin/com/edge/app").listFiles()!!.filter { "Revapple" in it.readText() }
        assertEquals("the company is named only in the papers", emptyList<File>(), pages)
    }

    /** SIMULATED. Sending in rounds, with a trip that is refused and an answer that gets lost. */
    @Test fun everyTripGoesOnceAndARefusedOneHoldsNothingBack() {
        val folder = temp.newFolder()
        for (i in 1..3) File(folder, "Edge_USB_20260102T03040${i}Z_0123abc$i.csv").writeText(if (i == 2) "nonsense\n" else "Time (s),RPM\n1,800\n")
        val store = TripStore(folder)
        val link = StandIn()
        val cloud = Cloud(link, newCloudSecret())
        link.damage = true
        assertThrows(java.io.IOException::class.java) { CloudSender(store, cloud, "x").sendAll { false } }
        val waiting = store.list().mapNotNull { it.cloud }.filter { it.state == InCloud.WAITING }
        assertEquals(1, waiting.size)
        link.damage = false
        val sender = CloudSender(store, cloud, "x")
        assertTrue(sender.sendAll { false })
        assertEquals(2, sender.sent)
        assertEquals("the lost answer did not make a second copy", 2, cloud.list().size)
        assertTrue(waiting.single().name in cloud.list().map { it.name })
        assertEquals(listOf(InCloud.SENT, InCloud.OUT, InCloud.SENT), store.list().map { it.cloud?.state })
        assertFalse("stopped", CloudSender(store, cloud, "x").also { File(folder, "Edge_USB_20260102T030404Z_0123abc4.csv").writeText("Time (s),RPM\n1,800\n") }.sendAll { true })
        assertEquals(2, emptyCloud(cloud, store, File(folder, "spare")))
        assertTrue(cloud.list().isEmpty())
        assertTrue("deleted ones are not sent again", store.list().none { it.cloud?.state == InCloud.SENT })
    }

    /** SIMULATED. The off switch of worker.js: PUT and POST get a 503 that says "closed". */
    @Test fun whileTheCloudIsClosedTheTripsStayOnThePhone() {
        val folder = temp.newFolder()
        for (i in 1..3) File(folder, "Edge_USB_20260102T03040${i}Z_0123abc$i.csv").writeText("Time (s),RPM\n1,800\n")
        val store = TripStore(folder)
        val link = StandIn()
        val cloud = Cloud(link, newCloudSecret())
        link.fault = "{\"error\":\"closed\"}"
        val closed = assertThrows(CloudClosed::class.java) { CloudSender(store, cloud, "x").sendAll { false } }
        assertEquals("EDGE-OBD is not taking trips right now. They stay on your phone.", closed.message)
        assertFalse("worth another try later", Refused::class.java.isInstance(closed))
        assertEquals("the others are not tried as well", 1, link.asked)
        assertTrue("none sent, none given up", store.list().none { it.cloud?.state == InCloud.SENT || it.cloud?.state == InCloud.OUT })
        val news = assertThrows(java.io.IOException::class.java) { Cloud.news(link, "someone@example.invalid", true) }
        assertEquals("Signing up is closed right now", news.message)
        for (other in listOf("{\"error\":\"try again later\"}", "{\"error\":\"not set up\"}", "<html>closed</html>", "")) {
            link.fault = other
            val passing = assertThrows(java.io.IOException::class.java) { CloudSender(store, cloud, "x").sendAll { false } }
            assertEquals(other, "The cloud answered 503", passing.message)
            assertFalse(other, passing is CloudClosed || passing is Refused)
        }
        link.fault = null
        val sender = CloudSender(store, cloud, "x")
        assertTrue(sender.sendAll { false })
        assertEquals("open again: every trip goes once", 3, sender.sent)
        assertEquals(3, cloud.list().size)
        assertTrue(store.list().all { it.cloud?.state == InCloud.SENT })
    }

    @Test fun nothingIsSentWithoutAYesToTheseTerms() {
        val settings = AppSettings(org.robolectric.RuntimeEnvironment.getApplication())
        assertEquals(SendTo.CLOUD, settings.sendTo)
        assertFalse(settings.sending)
        settings.uploadOn = true
        assertFalse("switched on, but never agreed", settings.sending)
        settings.cloudTerms = "0"
        assertFalse("agreed to other terms", settings.sending)
        settings.cloudTerms = CLOUD_TERMS
        assertTrue(settings.sending)
    }

    @Test fun theAiSentencesAreWrittenOutInFull() {
        assertEquals("", aiText(0f))
        AI_SAYS.forEachIndexed { i, text -> assertEquals(text, aiText((i + .8f) / AI_SAYS.size)) }
    }
}
