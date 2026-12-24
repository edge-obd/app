package com.edge.app

import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The same protocol as 19_Windows_App/tests/test_link.py, seen from the phone. On this computer only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareTest {
    @get:Rule val temp = TemporaryFolder()
    private val code = "ABCDEFGHIJKLMNOP"
    private val here = InetAddress.getByName("127.0.0.1")
    private val trip = "Edge_USB_20261223T075508Z_f25be5af"
    private lateinit var server: TripServer

    @Before fun start() {
        File(temp.root, "$trip.csv").writeText("Time (s),RPM\r\n0,800\r\n")
        File(temp.root, "Edge_USB_20261223T085508Z_aaaaaaaa.csv.partial").writeText("still recording")
        File(temp.root, "secret.txt").writeText("no")
        server = TripServer(TripStore(temp.root), code, here, udpPort = 0)
    }

    @After fun stop() = server.close()

    /** Port and session, as the laptop finds them. */
    private fun find(): Pair<Int, String> = DatagramSocket().use { udp ->
        udp.soTimeout = 3000
        val nonce = "00112233445566778899aabbccddeeff"
        val ask = "EDGE-TRIPS? $nonce".toByteArray()
        udp.send(DatagramPacket(ask, ask.size, here, server.findPort))
        val packet = DatagramPacket(ByteArray(512), 512)
        udp.receive(packet)
        val (word, port, session, proof) = String(packet.data, 0, packet.length).split(" ")
        assertEquals("EDGE-TRIPS", word)
        assertEquals(shareProof(code, "here", nonce, port, session), proof)
        port.toInt() to session
    }

    private fun get(path: String, withCode: String = code): HttpURLConnection {
        val (port, session) = find()
        val link = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        link.setRequestProperty("X-Edge-Auth", shareProof(withCode, "get", session, path))
        return link
    }

    @Test fun listsAndSendsOnlyFinishedTrips() {
        val list = get("/trips").inputStream.reader().readText()
        assertTrue(list, list.contains("$trip.csv"))
        assertTrue(list, !list.contains("partial") && !list.contains("secret"))
        val file = get("/file/$trip.csv")
        assertEquals("Time (s),RPM\r\n0,800\r\n", file.inputStream.reader().readText())
        assertEquals(64, file.getHeaderField("X-Edge-Sum").length)
    }

    @Test fun nothingElseCanBeRead() {
        for (path in listOf("/file/secret.txt", "/file/../secret.txt", "/file/Edge_USB_20261223T085508Z_aaaaaaaa.csv.partial", "/")) {
            assertEquals(path, 404, get(path).responseCode)
        }
    }

    @Test fun aWrongCodeGetsNothing() = assertEquals(401, get("/trips", withCode = "PPPPPPPPPPPPPPPP").responseCode)

    /** test_link.py checks the same line, so both sides stay alike. */
    @Test fun theSameProofAsTheLaptop() = assertEquals(
        "b96d21c5f6a8bc2199843f1bbfd8237918204e9a60a3434a4ae41221ef0b158c",
        shareProof(code, "get", "0123456789abcdef0123456789abcdef", "/trips"),
    )

    @Test fun codesFitTheLaptop() = repeat(50) { assertTrue(Regex("[A-Z2-7]{16}").matches(newShareCode())) }
}
