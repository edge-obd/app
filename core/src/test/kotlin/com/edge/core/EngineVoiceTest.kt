package com.edge.core

import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineVoiceTest {
    @get:Rule val temp = TemporaryFolder()

    private fun second(voice: EngineVoice, now: EngineLog.Now) = ShortArray(voice.rate).also { voice.fill(it, now) }
    private fun loud(sound: ShortArray) = sqrt(sound.sumOf { it.toDouble() * it } / sound.size)

    @Test fun eachCylinderFiresOnceInTwoTurns() {
        for ((cylinders, wanted) in listOf(4 to 100, 6 to 150)) {
            val voice = EngineVoice(cylinders)
            second(voice, EngineLog.Now(3000.0, 40.0, 0.0))
            val before = voice.firings
            second(voice, EngineLog.Now(3000.0, 40.0, 0.0))
            assertEquals(wanted.toDouble(), (voice.firings - before).toDouble(), 1.0)
        }
    }

    @Test fun aStandingEngineIsSilentAndAPullingOneIsLoud() {
        val voice = EngineVoice()
        assertEquals(0.0, loud(second(voice, EngineLog.SILENT)), 0.0)
        second(voice, EngineLog.Now(750.0, 25.0, 0.0))
        val idle = loud(second(voice, EngineLog.Now(750.0, 25.0, 0.0)))
        second(voice, EngineLog.Now(4000.0, 95.0, 100.0))
        val pull = loud(second(voice, EngineLog.Now(4000.0, 95.0, 100.0)))
        assertTrue("idle $idle, pull $pull", idle > 300 && pull > 2 * idle && pull < 25_000)
        second(voice, EngineLog.SILENT)
        second(voice, EngineLog.SILENT)
        assertEquals("nothing rings on", 0.0, loud(second(voice, EngineLog.SILENT)), 1.0)
    }

    @Test fun theLogGoesEvenlyAndIsSilentInGaps() {
        val csv = File(temp.root, "trip.csv")
        csv.writeText("Time (s),RPM,LOAD (%),MAP (kPa),BARO (kPa)\n1,1000,20,40,99\n2,2000,60,149,\n3,,,,\n20,3000,50,90,99\n21,30")
        val log = EngineLog.of(csv)!!
        assertEquals(EngineLog.Now(1500.0, 40.0, 25.0), log.now(1.5))
        assertEquals(EngineLog.SILENT, log.now(.5))
        assertEquals(EngineLog.SILENT, log.now(10.0))
        assertEquals(EngineLog.SILENT, log.now(99.0))
        assertEquals(3000.0, log.now(20.0).rpm, 0.0)
        csv.writeText("Time (s),VSS (km/h)\n1,50\n")
        assertNull(EngineLog.of(csv))
    }

    @Test fun nothingClicksWhenTheEngineRevs() {
        val voice = EngineVoice()
        val piece = ShortArray(voice.rate / 20)
        var last = 0
        var most = 0
        for (i in 0..60) {
            voice.fill(piece, EngineLog.Now(800.0 + i * 80, 30.0 + i, i * 1.5))
            for (one in piece) { most = maxOf(most, abs(one - last)); last = one.toInt() }
        }
        assertTrue("jump of $most", most < 14_000)
    }
}
