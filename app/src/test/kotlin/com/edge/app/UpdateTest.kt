package com.edge.app

import android.content.pm.PackageInfo
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A SIMULATED GitHub. No test asks the real one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateTest {
    @get:Rule val temp = TemporaryFolder()

    private val apk = ByteArray(200_000) { (it * 7).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val page = "https://github.com/edge-obd/app/releases/download/v0.12.0/Edgetastic-0.12.0.apk"
    private val store = "https://release-assets.githubusercontent.com/one?x=1"
    private val asked = ArrayList<String>()

    private fun release(tag: String = "v0.12.0", file: String = page, name: String = "Edgetastic-0.12.0.apk", more: String = "") =
        """{"tag_name":"$tag","draft":false,"prerelease":false,$more"assets":[{"name":"notes.pdf","browser_download_url":"https://github.com/edge-obd/app/releases/download/v0.12.0/notes.pdf","size":5},
           {"name":"$name","browser_download_url":"$file","size":${apk.size},"digest":"sha256:$sum"}]}"""

    private inner class Link(url: URL, private val code: Int, private val body: ByteArray, private val to: String?) : HttpsURLConnection(url) {
        override fun getResponseCode() = code
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun getHeaderField(name: String?) = to.takeIf { name == "Location" }
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate> = emptyArray()
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    private fun web(body: ByteArray = apk, to: String = store, code: Int = 200) = UpdateWeb { url ->
        asked.add(url.toString())
        when (url.toString()) {
            NEWEST_RELEASE -> Link(url, code, release().toByteArray(), null)
            page -> Link(url, 302, ByteArray(0), to)
            else -> Link(url, 200, body, null)
        }
    }

    @Test fun `only a higher number is newer`() {
        assertTrue(isNewer("0.11.0", "0.10.44"))
        assertTrue(isNewer("v0.11.10", "0.11.9"))
        assertTrue(isNewer("1.0.0", "0.99.99"))
        for ((offered, installed) in listOf("0.11.0" to "0.11.0", "0.9.12" to "0.11.0", "0.10.99" to "0.11.0", "nightly" to "0.1.0", "0.12" to "0.11.0", "0.12.0-test" to "0.11.0", "" to "")) assertFalse("$offered after $installed", isNewer(offered, installed))
    }

    @Test fun `the page is read and only the project's own app file counts`() {
        assertEquals(Newer("0.12.0", page, apk.size.toLong(), sum), newerIn(release(), "0.11.0"))
        assertNull("the same", newerIn(release(), "0.12.0"))
        assertNull("a draft", newerIn(release().replace("\"draft\":false", "\"draft\":true"), "0.11.0"))
        assertNull("a try-out", newerIn(release().replace("\"prerelease\":false", "\"prerelease\":true"), "0.11.0"))
        assertNull("no app file", newerIn(release(name = "source.zip"), "0.11.0"))
        val renamed = "https://github.com/edge-obd/Edgetastic-for-Android/releases/download/v0.12.0/Edgetastic-0.12.0.apk"
        assertEquals("the project under its new name", renamed, newerIn(release(file = renamed), "0.11.0")?.file)
        assertNull("a name that only begins like it", newerIn(release(file = renamed.replace("-Android/", "-Android-too/")), "0.11.0"))
        assertNull("from elsewhere", newerIn(release(file = "https://github.com/someone/app/releases/download/v0.12.0/a.apk"), "0.11.0"))
        for (bad in listOf("", "<html>", "[]", "{}", """{"message":"Not Found"}""")) assertNull(bad, newerIn(bad, "0.11.0"))
    }

    @Test fun `only GitHub is asked, over https`() {
        for (good in listOf(NEWEST_RELEASE, page, store, "https://objects.githubusercontent.com/a")) assertTrue(good, mayFetch(URL(good)))
        for (bad in listOf("http://github.com/a", "https://github.com.evil.example/a", "https://evilgithubusercontent.com/a", "https://x@" + "github.com/a", "https://github.com:8443/a", "file:///a")) assertFalse(bad, mayFetch(URL(bad)))
    }

    @Test fun `the file comes whole or not at all`() {
        val to = File(temp.root, "updates/new.apk")
        val newer = web().look("0.11.0")!!
        var last = 0f
        web().fetch(newer, to) { last = it }
        assertArrayEquals(apk, to.readBytes())
        assertEquals(1f, last, 0f)
        assertEquals(listOf(NEWEST_RELEASE, page, store), asked)

        fun refused(why: String, web: UpdateWeb, going: () -> Boolean = { true }) {
            to.writeText("old")
            val e = try { web.fetch(newer, to, going); null } catch (e: IOException) { e }
            assertNotNull(why, e)
            assertFalse("$why leaves nothing", to.exists() && to.readText() != "old")
        }
        refused("too short", web(apk.copyOf(1000)))
        refused("too long", web(apk + 1))
        refused("changed on the way", web(apk.copyOf().also { it[500] = 0; it[501] = 0 }))
        refused("sent elsewhere", web(to = "https://example.com/a.apk"))
        refused("not over https", web(to = "http://github.com/a.apk"))
        refused("in a circle", web(to = page))
        refused("stopped by the owner", web(), going = { false })
    }

    @Test fun `a page that does not answer is no news`() {
        for (code in listOf(403, 404, 500)) assertNotNull("$code", try { web(code = code).look("0.11.0"); null } catch (e: IOException) { e })
    }

    @Suppress("DEPRECATION")
    @Test fun `only a newer one from the same hands is installed`() {
        fun app(name: String, code: Int) = PackageInfo().apply { packageName = name; versionCode = code }
        val ours = app("com.edge.drive", 60)
        val next = app("com.edge.drive", 61)
        assertNull(wrongWith(ours, listOf("a"), next, listOf("a")))
        assertNull("handed over to a new key", wrongWith(ours, listOf("a"), next, listOf("b", "a")))
        assertNotNull("another key", wrongWith(ours, listOf("a"), next, listOf("b")))
        assertNotNull("back to the old key", wrongWith(ours, listOf("b", "a"), next, listOf("a")))
        assertNotNull("not signed", wrongWith(ours, listOf("a"), next, null))
        assertNotNull("we cannot tell who we are", wrongWith(ours, null, next, listOf("a")))
        assertNotNull("the same", wrongWith(ours, listOf("a"), app("com.edge.drive", 60), listOf("a")))
        assertNotNull("another app", wrongWith(ours, listOf("a"), app("com.other", 61), listOf("a")))
        assertNotNull("no app at all", wrongWith(ours, listOf("a"), null, null))
    }

    @Test fun `it never asks during a drive`() {
        fun live(phase: Phase, running: Boolean = true, demo: Boolean = false) = Runner.Live(running = running, demo = demo, state = LiveState(phase = phase))
        for (phase in listOf(Phase.RECORDING, Phase.CONNECTING)) assertFalse("$phase", quietNow(live(phase), moving = false))
        for (phase in listOf(Phase.NO_ADAPTER, Phase.WAITING, Phase.ERROR)) assertTrue("$phase", quietNow(live(phase), moving = false))
        assertFalse("moving", quietNow(live(Phase.WAITING), moving = true))
        assertTrue("nothing runs", quietNow(live(Phase.RECORDING, running = false), moving = false))
    }

    @Test fun `about once a day`() {
        val day = 24 * 3_600_000L
        assertFalse(timeToLook(100 * day, 100 * day - 3_600_000))
        assertTrue(timeToLook(101 * day, 100 * day))
        assertTrue("the clock was set back", timeToLook(100 * day, 101 * day))
    }
}
