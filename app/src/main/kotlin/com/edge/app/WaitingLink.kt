package com.edge.app

import android.os.Process
import com.edge.core.SerialLink
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Raw bytes from an adapter, over the cable or the air. Used by the engine thread only, except [end] and [fail].
 *
 * A thread of its own reads without a time limit and the engine waits on [arrived]. Android can lose bytes when a USB
 * read is cut off by a short time limit (the library saw this up to 200 ms), and the engine listens for as little as
 * 50 ms to be sure the adapter has gone quiet before anything goes to the car.
 */
abstract class WaitingLink(threadName: String, private val trouble: String) : SerialLink {
    private val arrived = LinkedBlockingQueue<ByteArray>()
    @Volatile private var fault: IOException? = null
    private val reader = Thread(::listen, threadName).apply { isDaemon = true }

    /** False after any fault. Such a link stays unusable. */
    val alive: Boolean get() = fault == null

    /** Waits for bytes without a time limit. [shut] must end the wait. */
    protected abstract fun receive(buffer: ByteArray): Int
    protected abstract fun send(bytes: ByteArray)
    protected abstract fun shut()

    /** Forgets what the adapter's chip still holds, where that is possible. */
    protected open fun purge() = Unit

    /** To be called at the end of the constructor, when everything [receive] needs is there. */
    protected fun begin() = reader.start()

    private fun listen() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) // As the library's own reader: a late one can lose bytes.
        } catch (ignored: RuntimeException) {
            // Normal priority then. Nothing may end this thread before it reads.
        }
        val buffer = ByteArray(4096)
        try {
            while (fault == null) {
                val count = receive(buffer)
                if (count > 0) arrived.add(buffer.copyOf(count))
                if (arrived.size > MAX_WAITING) fail(IOException("Adapter does not stop sending"))
            }
        } catch (e: Exception) { // Gone or closed. Android's calls can also throw runtime exceptions then.
            fail(IOException(trouble, e))
        }
    }

    protected fun fail(e: IOException) {
        if (fault == null) fault = e
        arrived.add(NOTHING) // Wakes the engine if it is waiting.
    }

    private fun check() {
        fault?.let { throw IOException(it.message, it) }
    }

    override fun write(bytes: ByteArray) {
        check()
        try {
            send(bytes)
        } catch (e: RuntimeException) {
            throw IOException(trouble, e)
        }
    }

    override fun read(timeoutMs: Int): ByteArray {
        check()
        val data = arrived.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        check()
        return data ?: NOTHING
    }

    override fun discardInput() {
        check()
        // First what the chip still holds, then what was already on its way to the phone.
        try {
            purge()
        } catch (e: RuntimeException) {
            throw IOException(trouble, e)
        }
        var reads = 0
        while (read(DRAIN_MS + lagMs).isNotEmpty()) {
            if (++reads >= MAX_DRAIN_READS) throw IOException("Adapter does not stop sending")
        }
    }

    /** Closes for good. May be called from any thread, and more than once. */
    fun end() {
        fail(IOException("Closed"))
        try {
            shut()
        } catch (ignored: Exception) { // Already closed, or already gone.
        }
        reader.join(CLOSE_MS) // So the next link never shares the adapter with this one.
    }

    override fun close() = end()

    private companion object {
        val NOTHING = ByteArray(0)
        const val DRAIN_MS = 6 // A little more than the USB chip may hold a reply.
        const val MAX_DRAIN_READS = 200
        const val MAX_WAITING = 1000
        const val CLOSE_MS = 1000L
    }
}
