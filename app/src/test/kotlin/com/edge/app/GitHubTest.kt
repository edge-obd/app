package com.edge.app

import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.json.JSONObject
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

/** Sending to GitHub, against a SIMULATED GitHub that keeps files the way the real one describes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GitHubTest {
    @get:Rule val temp = TemporaryFolder()
    private val repo = GitHubRepo("me", "trips")
    private val name = "Edge_USB_20261223T120000Z_0123abcd"

    private class FakeGitHub(val private: Any? = true) : GitHubLink {
        val files = HashMap<String, ByteArray>()
        val asked = ArrayList<String>()
        var fail: Answer? = null
        var wrongSum = false

        override fun ask(method: String, path: String, body: String?): Answer {
            asked += "$method $path"
            if (path == "/repos/me/trips") return if (private == null) Answer(404, "{}") else Answer(200, JSONObject().put("private", private).toString())
            fail?.let { return it }
            val place = path.removePrefix("/repos/me/trips/contents/")
            val old = files[place]
            if (method == "GET") return if (old == null) Answer(404, "{}") else Answer(200, JSONObject().put("sha", gitSum(old)).toString())
            val sent = JSONObject(body!!)
            if (old != null && sent.optString("sha") != gitSum(old)) return Answer(422, "{}")
            val bytes = Base64.getDecoder().decode(sent.getString("content"))
            files[place] = bytes
            return Answer(if (old == null) 201 else 200, JSONObject().put("content", JSONObject().put("sha", if (wrongSum) "00" else gitSum(bytes))).toString())
        }
    }

    private fun file(end: String, text: String) = File(temp.root, name + end).apply { writeText(text) }
    private fun GitHubSender.send(file: File) = send(file, File(temp.root, "out.gz"))

    @Test fun repositoryNames() {
        for (good in listOf("me/trips", " https://github.com/me/trips ", "https://github.com/me/trips/", "https://www.github.com/me/trips.git", "HTTPS://GitHub.com/me/trips"))
            assertEquals(good, repo, gitHubRepo(good))
        assertEquals(GitHubRepo("edge-obd", "my.trips_1"), gitHubRepo("edge-obd/my.trips_1"))
        for (bad in listOf("", "trips", "http://github.com/me/trips", "https://github.com.evil.example/me/trips", "https://evil.example/me/trips", "me/trips/issues", "me/..", "me/.", "me/tr ips", "me/trips?x=1", "-me/trips"))
            assertNull(bad, gitHubRepo(bad))
    }

    @Test fun theSameChecksumAsGit() = assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", gitSum("hello\n".toByteArray()))

    @Test fun oneFolderForEachCarAndMonth() {
        assertEquals("trips/edge/2026-12/$name.csv.gz", gitHubPath(File("$name.csv")))
        assertEquals("trips/edge/2026-12/$name.study.json", gitHubPath(File("$name.study.json")))
        assertEquals("trips/edge/no-date/Edge_USB_noclock_0123abcd.csv.gz", gitHubPath(File("Edge_USB_noclock_0123abcd.csv")))
    }

    @Test fun sendsAndUnpacksToTheSame() {
        val hub = FakeGitHub()
        val sender = GitHubSender(repo, hub)
        sender.send(file(".csv", "a,b\n1,2\n"))
        sender.send(file(".json", "{}"))
        assertEquals("a,b\n1,2\n", GZIPInputStream(hub.files.getValue("trips/edge/2026-12/$name.csv.gz").inputStream()).bufferedReader().readText())
        assertEquals("{}", String(hub.files.getValue("trips/edge/2026-12/$name.json")))
        assertEquals("asked once whether it is private", 1, hub.asked.count { it == "GET /repos/me/trips" })
        assertEquals("and before anything is sent", "GET /repos/me/trips", hub.asked.first())
    }

    @Test fun nothingGoesToAPublicRepository() {
        for (answer in listOf<Any?>(false, "true", JSONObject.NULL, null)) {
            val hub = FakeGitHub(answer)
            assertThrows(Refused::class.java) { GitHubSender(repo, hub).send(file(".csv", "x")) }
            assertTrue(hub.asked.none { it.startsWith("PUT") })
        }
    }

    @Test fun aFileThatIsThereIsNotSentTwiceAndAChangedOneReplaces() {
        val hub = FakeGitHub()
        GitHubSender(repo, hub).send(file(".json", "one"))
        GitHubSender(repo, hub).send(file(".json", "one"))
        assertEquals("one", String(hub.files.values.single()))
        GitHubSender(repo, hub).send(file(".json", "two"))
        assertEquals("two", String(hub.files.values.single()))
    }

    @Test fun aWrongChecksumIsNotTakenForSent() {
        val hub = FakeGitHub().apply { wrongSum = true }
        val e = assertThrows(IOException::class.java) { GitHubSender(repo, hub).send(file(".csv", "x")) }
        assertFalse("tried again later", e is Refused)
    }

    @Test fun onlyWhatTheOwnerMustChangeStopsTheTrying() {
        fun ends(answer: Answer): Boolean {
            val hub = FakeGitHub().apply { fail = answer }
            return assertThrows(IOException::class.java) { GitHubSender(repo, hub).send(file(".csv", "x")) } is Refused
        }
        for (code in listOf(301, 401, 403, 404)) assertTrue("$code", ends(Answer(code, "{}")))
        for (code in listOf(409, 422, 500, 503)) assertFalse("$code", ends(Answer(code, "{}")))
        assertFalse("asked to wait", ends(Answer(403, "{}", busy = true)))
        assertFalse("unreadable", ends(Answer(201, "<html>")))
    }

    @Test fun theKeyPageAsksForNoMoreThanNeeded() {
        val page = gitHubKeyPage(GitHubRepo("edge-obd", "receiver"))
        assertTrue(page.startsWith("https://github.com/settings/personal-access-tokens/new?"))
        assertTrue("target_name=edge-obd" in page && page.endsWith("&contents=write"))
    }
}
