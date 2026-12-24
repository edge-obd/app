package com.edge.app

import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.LinkedBlockingQueue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/** The link against a pretend USB port. No real adapter is involved. */
class UsbLinkTest {
    private val incoming = LinkedBlockingQueue<Any>()
    private val limits = LinkedBlockingQueue<Int>()
    private val written = ArrayList<String>()

    @get:Rule val limit: Timeout = Timeout.seconds(30)

    private val port = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(UsbSerialPort::class.java)) { _, method, args ->
        when (method.name) {
            "read" -> {
                limits.add(args[args.size - 1] as Int)
                val next = incoming.take()
                if (next is Exception) throw next
                val bytes = next as ByteArray
                bytes.copyInto(args[0] as ByteArray)
                bytes.size
            }
            "write" -> { written.add(String(args[0] as ByteArray)); null }
            "close" -> { incoming.add(IOException("closed")); null }
            else -> null
        }
    } as UsbSerialPort

    private fun send(text: String) = incoming.add(text.toByteArray())
    private fun edgeThreads() = Thread.getAllStackTraces().keys.count { it.name == "edge-usb" && it.isAlive }

    @Test fun everyPieceArrivesInOrderAndNoReadHasATimeLimit() {
        val link = UsbLink(port, "a")
        val sent = (1..300).map { "piece $it;" }
        sent.forEach { send(it) }
        val got = StringBuilder()
        while (got.length < sent.sumOf { it.length }) got.append(String(link.read(2000).also { assertTrue(it.isNotEmpty()) }))
        assertEquals(sent.joinToString(""), got.toString())
        assertTrue(limits.all { it == 0 })
        link.close()
    }

    @Test fun silenceGivesNothingAndALateReplyIsNotLost() {
        val link = UsbLink(port, "a")
        assertEquals(0, link.read(50).size)
        send("late>")
        assertArrayEquals("late>".toByteArray(), link.read(2000))
        link.close()
    }

    @Test fun oldInputIsThrownAwayBeforeARequest() {
        val link = UsbLink(port, "a")
        repeat(5) { send("old") }
        Thread.sleep(100)
        link.discardInput()
        link.write("ATI\r".toByteArray())
        send("new")
        assertEquals("new", String(link.read(2000)))
        assertEquals(listOf("ATI\r"), written)
        link.close()
    }

    @Test fun anAdapterThatNeverStopsIsAFault() {
        val link = UsbLink(port, "a")
        repeat(1500) { send("x") }
        assertThrows(IOException::class.java) { while (true) link.discardInput() }
        link.close()
    }

    @Test fun unpluggingWakesTheEngineAtOnceAndNothingMoreIsSent() {
        val link = UsbLink(port, "a")
        Thread { Thread.sleep(100); link.unplugged() }.start()
        val began = System.nanoTime()
        assertThrows(IOException::class.java) { link.read(10_000) }
        assertTrue((System.nanoTime() - began) / 1e9 < 5)
        assertThrows(IOException::class.java) { link.write("0104\r".toByteArray()) }
        assertThrows(IOException::class.java) { link.discardInput() }
        assertTrue(written.isEmpty())
        link.close()
    }

    @Test fun aUsbErrorReachesTheEngine() {
        val link = UsbLink(port, "a")
        incoming.add(NullPointerException("gone"))
        assertThrows(IOException::class.java) { link.read(2000) }
        link.close()
    }

    @Test fun closingEndsTheReader() {
        val before = edgeThreads()
        val link = UsbLink(port, "a")
        assertEquals(before + 1, edgeThreads())
        link.close()
        assertEquals(before, edgeThreads())
        assertFalse(incoming.any { it is ByteArray })
    }
}
