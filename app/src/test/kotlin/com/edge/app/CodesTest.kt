package com.edge.app

import com.edge.core.Cars
import com.edge.core.FreezeFrame
import com.edge.core.SelfTests
import com.edge.core.TestResult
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
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class CodesTest {
    @get:Rule val temp = TemporaryFolder()
    private val book by lazy { CodeBook(RuntimeEnvironment.getApplication()) }

    @Test fun `a known code has a title and parts, an unknown one says so`() {
        val lean = book.of(Cars.EDGE, "P0171")
        assertTrue(lean.title, lean.title.contains("Lean"))
        assertTrue(lean.parts, lean.parts.contains("PCV"))
        assertEquals("No description here. Area: ignition or misfire.", book.of(Cars.EDGE, "P034D").title)
        assertEquals("No description here. Area: the maker's own code.", book.of(Cars.EDGE, "P1FFF").title)
        assertEquals("", book.of(Cars.EDGE, "P1FFF").parts)
    }

    @Test fun `a standard code outside our own list has the public title and no parts`() {
        val asked = book.of(Cars.EDGE, "P0776")
        assertEquals("Pressure Control Solenoid B Performance/Stuck Off" to "", asked.title to asked.parts)
        assertTrue("ours goes first", book.of(Cars.ANY, "P0171").parts.isNotEmpty())
        assertTrue(book.of(Cars.ANY, "P077").title.startsWith("No description")) // Not a whole code.
    }

    @Test fun `each car has its own texts and falls back to the common ones`() {
        assertTrue(book.of(Cars.SMART453, "P2610").parts.contains("battery"))
        assertTrue(book.of(Cars.SEBRING, "P0174").parts.contains("18-028-08"))
        assertTrue(book.of(Cars.SEBRING, "P0420").title.startsWith("Catalyst"))
        assertFalse("the Edge's parts are not another car's", book.of(Cars.EDGE, "P0171").parts == book.of(Cars.RAV4, "P0171").parts)
        assertTrue(book.of(Cars.SMART451, "P0171").parts.startsWith("Vacuum"))
        assertTrue(book.of(Cars.RAV4, "P2238").parts.contains("03604"))
        assertTrue("an unknown car gets the common text", book.of(Cars.ANY, "P0171").parts.startsWith("Vacuum"))
        assertTrue("no description for the Edge", book.of(Cars.EDGE, "P1457").title.startsWith("No description"))
    }

    @Test fun `every car has its own guide and file names`() {
        assertEquals(Cars.ALL.size, Cars.ALL.map { it.filePrefix }.distinct().size)
        assertEquals(Cars.ALL.size, Cars.ALL.map { it.id }.distinct().size)
        for (car in Cars.ALL) {
            assertTrue(car.name, Guides.of(car).car === car)
            val file = "${car.filePrefix}_USB_20261223T075508Z_f25be5af.csv"
            assertTrue(file, Cars.TRIP_NAME.matches(file) && Guides.ofTrip(file).car === car)
        }
    }

    @Test fun `what the codes mean for an emissions test`() {
        fun checks(vararg open: String) = listOf("Misfire", "Fuel system", "Components", "Catalyst", "O2 sensors", "Fuel vapor leaks").associateWith { it !in open }
        fun said(codes: TroubleCodes) = readinessOf(codes).let { it.text to it.level }
        val good = TroubleCodes(false, 0, emptyList(), emptyList(), emptyList(), 5000, 0, 80, checks())
        assertEquals("Ready: every check that counts is finished." to Level.NONE, said(good))
        assertEquals("It would fail now: the warning light is on." to Level.WATCH, said(good.copy(lamp = true)))
        assertEquals("It would fail now: a code is stored." to Level.WATCH, said(good.copy(stored = listOf("P0420"))))
        assertEquals("Cannot tell. The car did not give everything." to Level.NONE, said(good.copy(checks = null)))
        assertEquals("Cannot tell. The car did not give everything." to Level.NONE, said(good.copy(stored = null)))
        assertEquals("Probably ready: one check is open (fuel vapor leaks), and most states allow one." to Level.NONE, said(good.copy(checks = checks("Fuel vapor leaks", "Misfire"))))
        assertTrue(said(good.copy(checks = checks("Catalyst"))).first.contains("California would not take it"))
        assertEquals(Level.WATCH, said(good.copy(checks = checks("Catalyst", "O2 sensors"))).second)
        assertTrue(said(good.copy(permanent = listOf("P0420"), clearedKm = 10)).first.endsWith("California would fail it for the permanent code."))
        assertFalse("driven enough since", said(good.copy(permanent = listOf("P0420"))).first.contains("California"))
    }

    @Test fun `codes kept with a trip come back the same`() {
        val info = File(temp.root, "a.json")
        info.writeText("""{"codes": {"t": 5.0, "lamp": true, "announced": 1, "stored": ["P0171"], "pending": [], "permanent": null}}""")
        assertEquals(TroubleCodes(true, 1, listOf("P0171"), emptyList(), null), codesOf(info))
        info.writeText("""{"rows": 5}""")
        assertNull(codesOf(info))
        info.writeText("""{"codes": {"sto""")
        assertNull(codesOf(info))
        assertNull(codesOf(null))
    }

    @Test fun `distance since clearing comes back and shows km and miles`() {
        val info = File(temp.root, "b.json")
        info.writeText("""{"codes": {"lamp": false, "announced": 0, "stored": [], "pending": [], "permanent": [], "clearedKm": 1609}}""")
        val codes = codesOf(info)!!
        assertEquals(1609, codes.clearedKm)
        assertEquals("None stored.\nDriven since codes were last cleared: 1609 km (1000 mi)", codeFinding(codes, Cars.EDGE, book).text)
        assertEquals("not told", sinceCleared(null))
        assertEquals("0 km (0 mi)", sinceCleared(0))
        assertEquals("65535 km or more", sinceCleared(65535))
    }

    @Test fun `the car's own checks and counters come back`() {
        val info = File(temp.root, "c.json")
        info.writeText("""{"codes": {"stored": [], "lampKm": 0, "warmUps": 12, "checks": {"Catalyst": false, "Misfire": true}}}""")
        val codes = codesOf(info)!!
        assertEquals(0, codes.lampKm)
        assertEquals(12, codes.warmUps)
        assertEquals(mapOf("Catalyst" to false, "Misfire" to true), codes.checks)
    }

    private val catalyst = TestResult(0x21, 0x81, 0x20, 74, 0, 256)
    private val leak = TestResult(0x3C, 0x83, 0x20, 271, 0, 256)
    private fun misfire(cylinder: Int, latest: Int, average: Int) = listOf(TestResult(0xA1 + cylinder, 0x0B, 0x24, average, 0, 65535), TestResult(0xA1 + cylinder, 0x0C, 0x24, latest, 0, 65535))

    @Test fun `freeze frame and test results come back`() {
        val info = File(temp.root, "d.json")
        info.writeText("""{"codes": {"stored": ["P0456"], "freeze": {"code": "P0456", "values": {"010C": 1700.0, "0103": 2}, "unread": ["0105"]},
            "tests": {"results": [[33, 129, 32, 74, 0, 256]], "unread": [1]}}}""")
        val codes = codesOf(info)!!
        assertEquals(FreezeFrame("P0456", mapOf("010C" to 1700.0, "0103" to 2.0), listOf("0105")), codes.freeze)
        assertEquals(SelfTests(listOf(catalyst), listOf(1)), codes.tests)
        assertEquals(listOf("Engine speed" to "1700 rpm", "Fuel loop status" to "closed loop, normal", "Coolant" to "--"), savedLines(codes.freeze!!))
        info.writeText("""{"codes": {"stored": [], "freeze": {"code": null, "values": {}, "unread": []}, "tests": null}}""")
        assertEquals(FreezeFrame(null), codesOf(info)!!.freeze)
        assertNull(codesOf(info)!!.tests)
    }

    @Test fun `a test result says its number and limit in plain words`() {
        assertEquals("Catalyst, oxygen storage: 0.29 (at most 1)", "${testName(Cars.EDGE, catalyst)}: ${resultText(catalyst)}")
        assertEquals("120 Pa (at least -4096)", resultText(TestResult(0x3A, 0x80, 0xFE, 480, 0xC000, 0x7FFF)))
        assertEquals("14 (no limit)", resultText(TestResult(0xA2, 0x0C, 0x24, 14, 0, 65535)))
        assertEquals("5 (1 to 9, raw numbers)", resultText(TestResult(1, 0x90, 0x7E, 5, 1, 9)))
        assertEquals("Front O2 sensor, test 90", testName(Cars.EDGE, TestResult(1, 0x90, 0x7E, 5, 1, 9)))
    }

    @Test fun `misfires per cylinder, and zeros without a limit are not a count`() {
        val tests = SelfTests(misfire(2, 14, 6) + misfire(1, 0, 0) + TestResult(0xA4, 0x0C, 0x24, 0, 0, 0))
        assertEquals(listOf("Cylinder 1: 0, average 0", "Cylinder 2: 14, average 6", "Cylinder 3: --, average --"), misfiresOf(tests).map { it.text })
    }

    @Test fun `a trip shows what failed and where to look`() {
        assertNull(testFinding(TroubleCodes(true, 0, emptyList()), Cars.EDGE, book))
        assertNull("nothing saved is not news", testFinding(TroubleCodes(freeze = FreezeFrame(null)), Cars.EDGE, book))
        val good = testFinding(TroubleCodes(tests = SelfTests(listOf(catalyst))), Cars.EDGE, book)!!
        assertEquals("Results within their limits: 1", good.text)
        assertEquals(Level.NONE, good.level)
        val bad = testFinding(TroubleCodes(tests = SelfTests(listOf(catalyst, leak) + misfire(2, 14, 6))), Cars.EDGE, book)!!
        assertEquals("Misfires on this or the last drive: cylinder 2: 14\nVery small vapor leak, average: 1.06 (at most 1). Outside its limit\nResults within their limits: 1", bad.text)
        assertEquals(Level.WATCH, bad.level)
        assertTrue(bad.parts, bad.parts!!.contains("EVAP Purge Valve"))
    }

    @Test fun `a trip never says none when the car gave no list`() {
        assertEquals("None stored.", codeFinding(TroubleCodes(false, 0, emptyList(), emptyList(), null), Cars.EDGE, book).text)
        assertEquals("The car gave no list.", codeFinding(TroubleCodes(), Cars.EDGE, book).text)
    }

    @Test fun `a trip names each code once with what it means and where to look`() {
        val finding = codeFinding(TroubleCodes(true, 1, listOf("P0456"), listOf("P0171"), listOf("P0456")), Cars.EDGE, book)
        assertEquals(2, finding.text.lines().size)
        assertTrue(finding.text, finding.text.startsWith("P0456 (stored, permanent): "))
        assertEquals(Level.WATCH, finding.level)
        assertTrue(finding.parts, finding.parts!!.contains("EVAP Purge Valve"))
    }
}
