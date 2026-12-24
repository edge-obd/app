package com.edge.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Time, waiting and the stop request in one place, so tests can run hours in seconds. */
internal interface Pace {
    val stopped: Boolean
    fun stop()
    /** Seconds on a clock that only goes forward. Never negative. */
    fun now(): Double
    /** The phone's date and time, in milliseconds since 1970. */
    fun utcMillis(): Long
    /** Waits. Returns early when [stop] is called. */
    fun pause(seconds: Double)
}

/** On Android this clock halts while the phone sleeps deeply, so the app must hold a wake lock while recording. */
internal class RealPace : Pace {
    private val origin = System.nanoTime()
    private val stopSignal = CountDownLatch(1)

    override val stopped: Boolean get() = stopSignal.count == 0L

    override fun stop() = stopSignal.countDown()

    override fun now(): Double = (System.nanoTime() - origin) / 1e9

    override fun utcMillis(): Long = System.currentTimeMillis()

    override fun pause(seconds: Double) {
        if (seconds <= 0) return
        try {
            stopSignal.await((seconds * 1e9).toLong(), TimeUnit.NANOSECONDS)
        } catch (e: InterruptedException) {
            stop()
        }
    }
}
