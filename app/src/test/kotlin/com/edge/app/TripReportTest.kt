package com.edge.app

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Made-up trips with known answers. */
class TripReportTest {
    @get:Rule val temp = TemporaryFolder()

    companion object {
        const val HEADER = "Time (s),RPM,VSS (km/h),ECT (°C),TFT (°C),VPWR (V),MAP (kPa),BARO (kPa),TCBP (kPa),TCBP_DSD (kPa),STFT1 (%),LTFT1 (%),FRESHMASK (bits)"

        /** Ten minutes at 36 km/h: coolant 20 to 110 °C, a boost pull of 10 s every minute that takes 2 s to build. */
        fun madeUp(file: File): File = file.apply {
            writeText(HEADER + "\r\n" + (0..1200).joinToString("") { i ->
                val t = i * .5
                val pull = t % 60 in 40.0..50.0
                val built = t % 60 >= 42
                val ect = 20 + t * .15
                val pressure = if (pull && built) 180 else if (pull) 130 else 100
                "$t,1500,36,$ect,90,14.1,${if (pull) 170 else 50},100,$pressure,${if (pull) 180 else 100},1,${if (pull) 13 else -4},0\r\n"
            })
        }
    }

    private fun TripReport.finding(title: String) = findings.first { it.title.startsWith(title) }

    @Test fun saysWhatHappened() {
        val report = reportOf(madeUp(temp.newFile("a.csv")))
        assertEquals("10:00, engine on 10:00, 6.0 km, top speed 36 km/h", report.finding("Trip").text)
        val coolant = report.finding("Coolant")
        assertTrue(coolant.text, coolant.text.startsWith("Highest 110 °C. Reached 70 °C after 05:33. At 102 °C or more for 00:5"))
        assertEquals(Level.OVER, coolant.level)
        assertEquals("Highest 90 °C.", report.finding("Transmission").text)
        assertEquals("Highest 11.6 PSI above outside air. Boost rises timed: 10, typical 2.0 s, slowest 2.0 s.", report.finding("Boost").text)
        assertEquals("Warm average -3.0 % at light load, +14.0 % in boost.", report.finding("Fuel trim").text)
        assertEquals("red only from 15 % since 0.7.0", Level.WATCH, report.finding("Fuel trim").level)
        assertEquals(Level.NONE, report.finding("Battery").level)
        assertTrue(coolant.parts, coolant.parts!!.startsWith("coolant level first"))
        assertTrue("lean only under load", report.finding("Fuel trim").parts!!.startsWith("high-pressure fuel pump"))
        assertEquals("nothing is wrong with it", null, report.finding("Battery").parts)
        assertEquals(6, report.charts.size)
    }

    /** Made up: from 20 °C, warm after 200 s. Cylinder 2 misfires 3 times cold and once warm, cylinder 1 starts to count anew and then once. */
    @Test fun notesWhatMattersForATurboEngine() {
        fun trip(guide: CarGuide) = reportOf(temp.newFile().apply {
            writeText("Time (s),RPM,VSS (km/h),ECT (°C),MISSES_CYL1 (count),MISSES_CYL2 (count),MISSES_CYL3 (count),MISSES_CYL4 (count),FUEL_LEVEL (%),OCTADJ (ratio),KNOCK_CYL1 (count),AAT (°C),CHARGETEMP (°C)\r\n" +
                (0..300).joinToString("") { t ->
                    val first = if (t < 10) 2 else if (t < 100) 0 else 1
                    val second = if (t < 50) 0 else if (t < 250) 3 else 4
                    "$t,2000,80,${20 + t * .25},$first,$second,0,0,${if (t < 150) 40 else 90},-0.4,${if (t < 120) 0 else 5},10,25\r\n"
                })
        }, guide).notes
        val notes = trip(Guides.EDGE)!!
        assertEquals(true, notes.coldStart)
        assertEquals(listOf(1, 4, 0, 0), notes.misfires)
        assertEquals(listOf(1, 3, 0, 0), notes.misfiresCold)
        assertEquals(40.0, notes.fuelFrom!!, 0.0)
        assertEquals(90.0, notes.fuelTo!!, 0.0)
        assertEquals(-.4, notes.octane!!, 0.0)
        assertEquals(5, notes.knocks)
        assertEquals(15.0, notes.chargeOver!!, .001)
        assertNull("this car does not tell", notes.oilTop)
        assertTrue("OCTADJ (ratio)" in notes.told && "EOT (°C)" !in notes.told)
        assertNull("no such engine", trip(Guides.ANY))
    }

    @Test fun anEngineThatStaysColdPointsAtTheThermostat() {
        fun trip(minutes: Int, ect: Int) = reportOf(temp.newFile().apply {
            writeText("Time (s),RPM,ECT (°C)\r\n" + (0..minutes * 60).joinToString("") { "$it,1500,$ect\r\n" })
        }).finding("Coolant")
        assertEquals(Level.WATCH, trip(20, 55).level)
        assertTrue(trip(20, 55).parts!!.startsWith("thermostat"))
        assertEquals("too short to tell", Level.NONE, trip(10, 55).level)
        assertEquals("warm from the start", Level.NONE, trip(20, 85).level)
    }

    /** Made-up seconds: idle for 100 s, then 200 s at 90 km/h. */
    private fun drive(idleTrim: Int, cruiseTrim: Int, volts: Double = 14.0, ectLate: Int = 85, more: String = ""): TripReport = reportOf(temp.newFile().apply {
        writeText("Time (s),RPM,VSS (km/h),ECT (°C),VPWR (V),MAP (kPa),STFT1 (%),LTFT1 (%),FUEL_SYS (code),ODO (km),FRESHMASK (bits)\r\n" +
            (0..310).joinToString("") { t ->
                val running = t >= 10
                val fast = t >= 110
                "$t,${if (!running) 0 else if (fast) 2000 else 750},${if (fast) 90 else 0},${if (t > 250) ectLate else 85},${if (running) volts else 12.3},${if (fast) 60 else 35}," +
                    "${if (fast) cruiseTrim else idleTrim},0,2,${if (t > 60) "100000" else ""},0\r\n"
            })
    })

    @Test fun leanAtIdleOnlyIsAnAirLeak() {
        val leak = drive(16, 2)
        val trim = leak.finding("Fuel trim")
        assertTrue(trim.text, trim.text.endsWith("Idle +16.0 %, steady speed +2.0 %. Lean at idle and better at speed is the usual pattern of an air leak."))
        assertEquals(Level.WATCH, trim.level)
        assertTrue(trim.parts!!, trim.parts!!.startsWith("intake hoses"))
        assertTrue("lean everywhere is something else", "air leak." !in drive(16, 14).finding("Fuel trim").text)
        assertEquals(Level.NONE, drive(3, 2).finding("Fuel trim").level)
    }

    @Test fun coolantThatFallsWhileDrivingPointsAtTheThermostat() {
        val fell = drive(0, 0, ectLate = 62).finding("Coolant")
        assertEquals(Level.WATCH, fell.level)
        assertTrue(fell.text, "Fell back under 70 °C while driving" in fell.text)
        assertTrue(fell.parts!!.startsWith("thermostat"))
        assertEquals(Level.NONE, drive(0, 0).finding("Coolant").level)
    }

    @Test fun tooMuchVoltageIsSaid() {
        val high = drive(0, 0, volts = 15.6).finding("Battery")
        assertEquals(Level.WATCH, high.level)
        assertTrue(high.parts!!, high.parts!!.startsWith("alternator"))
        assertTrue(high.text, "12.3 V before the start, key on." in high.text)
    }

    @Test fun aTripGivesNumbersToCompare() {
        val report = drive(4, 2)
        assertEquals(100000.0, report.odometerKm!!, 0.0)
        assertEquals(5.0, report.km, .1)
        val values = report.values
        assertEquals(setOf(Metric.IDLE_TRIM, Metric.CRUISE_TRIM, Metric.COOLANT_TOP, Metric.VOLTS, Metric.KEY_VOLTS), values.keys)
        assertEquals(4.0, values.getValue(Metric.IDLE_TRIM), .01)
        assertEquals(2.0, values.getValue(Metric.CRUISE_TRIM), .01)
        assertEquals(14.0, values.getValue(Metric.VOLTS), .01)
        assertEquals(12.3, values.getValue(Metric.KEY_VOLTS), .01)
        assertEquals("cold start: 333 s to 70 °C", 5.6, reportOf(madeUp(temp.newFile())).values.getValue(Metric.WARM_UP), .1)
    }

    private val ownColumns = listOf(
        "RPM", "VSS (km/h)", "ECT (°C)", "AAT (°C)", "BARO (kPa)", "FUEL_SYS (code)", "FRP (kPa)", "FRP_DSD (kPa)", "TCBP (kPa)", "TCBP_DSD (kPa)", "WGDC (%)", "GENDUTY (%)",
        "TC_SLIPACT (1/min)", "SLIP_DSD (1/min)", "GEARCODE (code)", "GEAR_RATIO (ratio)", "TFT (°C)", "ACCEL_PEDAL (%)", "MISSES (count)", "OCTADJ (ratio)",
    )

    /** SIMULATED: a warm drive of 20 minutes at 60 km/h, a row each half second, healthy except for what [change] says from minute 10 on. */
    private fun ownDrive(name: String = "Edge_USB_20261223T075508Z_f25be5a", fresh: Boolean = true, change: (Double) -> Map<String, Any> = { emptyMap() }): TripReport {
        val well = mapOf(
            "RPM" to 1526, "VSS (km/h)" to 60, "ECT (°C)" to 85, "AAT (°C)" to 10, "BARO (kPa)" to 98, "FUEL_SYS (code)" to 2, "FRP (kPa)" to 9900, "FRP_DSD (kPa)" to 10000, "TCBP (kPa)" to 100,
            "TCBP_DSD (kPa)" to 101, "WGDC (%)" to 50, "GENDUTY (%)" to 36, "TC_SLIPACT (1/min)" to 26, "SLIP_DSD (1/min)" to 20, "GEARCODE (code)" to 6, "GEAR_RATIO (ratio)" to 1,
            "TFT (°C)" to 80, "ACCEL_PEDAL (%)" to 25, "MISSES (count)" to 2, "OCTADJ (ratio)" to -.45,
        )
        return reportOf(File(temp.newFolder(), "${name}0.csv").apply {
            writeText("Time (s),${ownColumns.joinToString(",")},FRESHMASK (bits)\r\n" + (0..2400).joinToString("") { i ->
                val now = if (i >= 1200) well + change(i * .5) else well
                "${i * .5},${ownColumns.joinToString(",") { now[it].toString() }},${if (fresh) (1 shl ownColumns.size) - 1 else 0}\r\n"
            })
        })
    }

    @Test fun theEdgesOwnReadingsOfAHealthyDrive() {
        val report = ownDrive()
        assertEquals("Typically 1.0 % under its target.", report.finding("Fuel rail").text)
        assertEquals("Slipped 26 rpm typically and 26 rpm at most while it should hold.", report.finding("Converter").text)
        assertTrue(report.finding("Misfires").text, report.finding("Misfires").text.startsWith("0 counted, 0.00 per 1000 turns"))
        assertEquals(1.0, report.values.getValue(Metric.RAIL_SHORT), .01)
        assertEquals(25.0, report.values.getValue(Metric.TURNS), .01)
        assertEquals(setOf(Level.NONE), report.findings.map { it.level }.toSet())
        assertTrue("another car has no such readings", ownDrive("RAV4_USB_20261223T075508Z_f25be5a").findings.none { it.title.startsWith("Fuel rail") || it.title.startsWith("Converter") })
    }

    /** SIMULATED trouble, each on its own, and short enough to be nothing. */
    @Test fun troubleInTheEdgesOwnReadingsIsNoticed() {
        fun level(title: String, seconds: Double, bad: Map<String, Any>) =
            ownDrive { if (it < 600 + seconds) bad else emptyMap() }.findings.firstOrNull { it.title.startsWith(title) }?.level ?: Level.NONE
        val rail = mapOf("FRP (kPa)" to 7000)
        assertEquals(Level.WATCH, level("Fuel rail", 10.0, rail))
        assertEquals(Level.NONE, level("Fuel rail", 3.0, rail))
        val boost = mapOf("TCBP_DSD (kPa)" to 150, "WGDC (%)" to 100)
        assertEquals(Level.WATCH, level("Boost control", 10.0, boost))
        assertEquals("the wastegate still has room", Level.NONE, level("Boost control", 10.0, boost + ("WGDC (%)" to 60)))
        assertEquals(Level.WATCH, level("Alternator", 40.0, mapOf("GENDUTY (%)" to 100)))
        assertEquals(Level.NONE, level("Alternator", 20.0, mapOf("GENDUTY (%)" to 100)))
        assertEquals(Level.WATCH, level("Converter", 60.0, mapOf("TC_SLIPACT (1/min)" to 150)))
        assertEquals(Level.OVER, level("Converter", 60.0, mapOf("TC_SLIPACT (1/min)" to 263)))
        assertEquals("not asked to hold", Level.NONE, level("Converter", 60.0, mapOf("TC_SLIPACT (1/min)" to 263, "SLIP_DSD (1/min)" to 1020)))
        assertEquals("repeated readings are not new ones", Level.NONE, ownDrive(fresh = false) { mapOf("TC_SLIPACT (1/min)" to 263) }.findings.firstOrNull { it.title.startsWith("Converter") }?.level ?: Level.NONE)
        assertEquals(Level.WATCH, level("Misfires", 700.0, mapOf("MISSES (count)" to 802)))
        assertEquals(Level.WATCH, level("Knock learning", 700.0, mapOf("OCTADJ (ratio)" to .3)))
    }

    /** SIMULATED: warms up to [top] and stays there. */
    @Test fun aThermostatThatOpensEarlyIsNoticed() {
        fun trip(top: Int, outside: Int = 10, kmh: Int = 60) = reportOf(File(temp.newFolder(), "Edge_USB_20261223T075508Z_f25be5a0.csv").apply {
            writeText("Time (s),RPM,VSS (km/h),ECT (°C),AAT (°C),BARO (kPa)\r\n" + (0..1200).joinToString("") { "$it,1500,${if (it < 60) 0 else kmh},${minOf(top, 20 + it / 5)},$outside,98\r\n" })
        })
        assertEquals(Level.WATCH, trip(74).finding("Warm-up").level)
        for ((why, report) in listOf("warm enough" to trip(82), "freezing" to trip(74, outside = -15), "only standing" to trip(74, kmh = 0))) assertTrue(why, report.findings.none { it.title == "Warm-up" })
        assertTrue(trip(82).finding("Trip").text.endsWith("The general conditions for the car's own checks were met"))
        assertTrue("too cold for them", "general" !in trip(82, outside = -15).finding("Trip").text)
        assertTrue(trip(82, kmh = 0).finding("Trip").text, "Stood with the engine on for 20:00" in trip(82, kmh = 0).finding("Trip").text)
    }

    @Test fun missingReadingsAreSaidToBeMissing() {
        val file = temp.newFile("b.csv")
        file.writeText("Time (s),RPM,VPWR (V)\r\n0,0,12.1\r\n1,0,12.0\r\n2,,\r\n3,0,12.")
        val report = reportOf(file)
        assertEquals("Not recorded.", report.finding("Coolant").text)
        assertEquals("Not recorded.", report.finding("Transmission").text)
        assertEquals("Not recorded.", report.finding("Boost").text)
        assertEquals("Not enough warm driving to judge.", report.finding("Fuel trim").text)
        // Engine off: a battery at 12.0 V is not a finding.
        assertEquals("Not recorded with the engine on.", report.finding("Battery").text)
        assertEquals(listOf("Battery"), report.charts.map { it.title })
    }

    @Test fun otherFilesAreRefused() {
        for (text in listOf("", "a,b\r\n1,2\r\n")) {
            assertThrows(IOException::class.java) { reportOf(temp.newFile().apply { writeText(text) }) }
        }
    }
}

/** SIMULATED trouble: does the analysis notice it? */
class TroubleReportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun levels(ect: Int, tft: Int, volts: Double, seconds: Int): Map<String, Level> {
        val file = temp.newFile()
        file.writeText(TripReportTest.HEADER + "\r\n" + (0..600).joinToString("") { t ->
            val bad = t in 300 until 300 + seconds
            "$t,1500,50,${if (bad) ect else 88},${if (bad) tft else 80},${if (bad) volts else 14.1},50,100,100,100,1,-2,0\r\n"
        })
        return reportOf(file).findings.associate { it.title to it.level }
    }

    @Test fun overheatingAndALowBatteryAreNoticed() {
        val bad = levels(ect = 108, tft = 111, volts = 11.9, seconds = 60)
        assertEquals(Level.OVER, bad["Coolant"])
        assertEquals(Level.OVER, bad["Transmission"])
        assertEquals(Level.WATCH, bad["Battery"])
        assertEquals(Level.WATCH, levels(ect = 88, tft = 105, volts = 14.0, seconds = 60)["Transmission"])
    }

    @Test fun oneOddReadingIsNoFinding() =
        assertEquals(setOf(Level.NONE), levels(ect = 108, tft = 111, volts = 11.9, seconds = 2).values.toSet())
}
