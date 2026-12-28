package com.edge.app

import com.edge.core.Cars
import com.edge.core.TroubleCodes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How a trouble code came, went and ended. */
@RunWith(RobolectricTestRunner::class)
class CodeLogTest {
    @get:Rule val temp = TemporaryFolder()

    private fun read(at: Long, km: Int? = null, stored: List<String>? = emptyList(), pending: List<String>? = emptyList(), permanent: List<String>? = emptyList(), warmUps: Int? = null, announced: Int? = null) =
        CodeReading(at, TroubleCodes(stored?.isNotEmpty(), announced, stored, pending, permanent, km, null, warmUps))

    private fun said(vararg readings: CodeReading) = codeSpellsOf(readings.toList()).map { "${it.code} ${it.end} ${it.times}" }

    private val lean = listOf("P0171")

    @Test fun `each way a code can end`() {
        assertEquals(listOf("P0171 THERE 1"), said(read(1, 100, lean)))
        assertEquals(listOf("P0171 ITSELF 1"), said(read(1, 100, lean), read(2, 180)))
        assertEquals(listOf("P0171 CLEARED 2"), said(read(1, 100, lean), read(2, 110, lean), read(3, 5)))
        assertEquals(listOf("P0171 UNKNOWN 1"), said(read(1, null, lean), read(2, 180)))
        assertEquals("the other counter tells it too", listOf("P0171 ITSELF 1"), said(read(1, null, lean, warmUps = 255), read(2, null, warmUps = 255)))
        assertEquals("one counter back is enough", listOf("P0171 CLEARED 1"), said(read(1, 3, lean, warmUps = 40), read(2, 9, warmUps = 1)))
        assertEquals("cleared, but the car keeps it", listOf("P0171 THERE 2"), said(read(1, 100, lean, permanent = lean), read(2, 5, permanent = lean)))
    }

    @Test fun `a list the car did not give proves nothing`() {
        assertEquals(listOf("P0171 THERE 1"), said(read(1, 100, lean), read(2, 120, stored = null)))
        assertEquals(listOf("P0171 THERE 1"), said(read(1, 100, pending = lean), read(2, 120, pending = null)))
        assertEquals("the car says there are more", listOf("P0171 THERE 1"), said(read(1, 100, lean), read(2, 120, announced = 1)))
        val late = codeSpellsOf(listOf(read(1, 100, lean), read(2, 5, stored = null), read(3, 60))).single()
        assertEquals("cleared before the reading that proves it", CodeEnd.CLEARED, late.end)
        assertEquals(3L, late.gone)
        assertEquals(1L, late.last)
        assertEquals("in between nothing was told", CodeEnd.UNKNOWN, codeSpellsOf(listOf(read(1, 100, lean), read(2, null, stored = null), read(3, 160))).single().end)
    }

    @Test fun `a code that comes back is told once more`() {
        val all = codeSpellsOf(listOf(read(1, 100, pending = lean), read(2, 150), read(3, 200, lean, lean), read(4, 220, lean)))
        assertEquals(listOf(CodeEnd.THERE to true, CodeEnd.ITSELF to false), all.map { it.end to it.again })
        assertEquals(listOf("stored", "pending"), all[0].kinds)
        assertEquals(3L to 4L, all[0].first to all[0].last)
        assertNull(all[0].gone)
        assertEquals(2L, all[1].gone)
        assertTrue(codeSpellsOf(emptyList()).isEmpty())
    }

    @Test fun `readings come out of the trips, also several of one trip`() {
        val folder = temp.newFolder()
        fun trip(name: String, info: String) { File(folder, "$name.csv").writeText("Time (s)\r\n0\r\n"); File(folder, "$name.json").writeText(info) }
        trip("Edge_USB_20261223T075508Z_f25be5af", """{"start_utc": 1798012508.0, "codes": {"t": 600.0, "stored": [], "pending": [], "permanent": null, "clearedKm": 130, "before": [{"t": 30.0, "stored": ["P0171"], "pending": [], "permanent": null, "clearedKm": 120}]}}""")
        trip("Edge_USB_20261224T075508Z_f25be5a0", """{"rows": 5}""")
        trip("Edge_USB_20261225T075508Z_f25be5a1", """{"codes": {"sto""")
        trip("Edge_USB_20261226T075508Z_f25be5a2", """{"start_utc": 1798271708.0, "codes": {"t": 5.0, "stored": ["P0456"], "pending": [], "permanent": null, "clearedKm": 300}}""")
        val trips = TripStore(folder).list()
        assertEquals(4, trips.size)
        val all = codeReadingsOf(trips, Cars.EDGE)
        assertEquals(listOf(lean, emptyList(), listOf("P0456")), all.map { it.codes.stored })
        assertEquals("their place in the trip", 570_000L, all[1].millis!! - all[0].millis!!)
        assertEquals(listOf("P0456 THERE 1", "P0171 ITSELF 1"), said(*all.toTypedArray()))
        assertTrue(codeReadingsOf(trips, Cars.RAV4).isEmpty())

        val last = all.last()
        assertEquals("already with its trip", 3, withNewest(all, last.codes, last.millis!! + 1500).size)
        assertEquals(4, withNewest(all, TroubleCodes(stored = emptyList()), last.millis!! + 3_600_000).size)
        assertEquals("nothing was told", 3, withNewest(all, TroubleCodes(lamp = false), last.millis!! + 3_600_000).size)
    }

    @Test fun `the demo shows every way a code can end`() {
        for (car in Cars.ALL) {
            val made = demoReadings(1_800_000_000_000, car)
            val all = codeSpellsOf(withNewest(made, TroubleCodes(true, 1, listOf("P0456"), lean, emptyList(), 1234), 1_800_000_000_000))
            assertEquals(car.name, CodeEnd.entries.toSet(), all.map { it.end }.toSet())
            assertTrue(all.filter { it.end == CodeEnd.THERE }.all { it.again })
        }
        for (end in CodeEnd.entries) assertFalse("\u2014" in end.words + end.why)
    }
}
