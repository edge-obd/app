package com.edge.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random

/**
 * Whole trips over the simulated wire, with copies of the owner's past drives as the car. All of it is SIMULATED:
 * the readings were real, the adapter and the faults are made up.
 * EDGE_SEEDS sets how many random trips are run and EDGE_FIRST_SEED where they begin. A failure names its seed, which repeats it exactly.
 */
class WireTest {
    @get:Rule val temp = TemporaryFolder()
    private val seeds = System.getenv("EDGE_SEEDS")?.toInt() ?: 150
    private val first = System.getenv("EDGE_FIRST_SEED")?.toInt() ?: 0

    /** The bytes the car may hear, written out here and not taken from Protocol.kt. */
    private val mode01 = setOf(0x00, 0x20, 0x40, 0x60, 0x0C, 0x04, 0x0B, 0x0E, 0x11, 0x06, 0x0D, 0x23, 0x34, 0x44, 0x2E, 0x49, 0x70, 0x6D,
        0x05, 0x07, 0x03, 0x5C, 0x42, 0x62, 0x0F, 0x15, 0x3C, 0x46, 0x33, 0x2F, 0x21, 0x30, 0x31, 0x54, 0x1F, 0x43)
    private val mode22 = setOf(0x033E, 0x0466, 0x03DC, 0x1E14, 0x1E12, 0x0318, 0x03BC, 0x0319, 0x03BB, 0x0307, 0x0548, 0x0462, 0x03BD, 0x041F,
        0x05FC, 0x03CA, 0x1E1C, 0x03E8, 0x0345, 0x05AC, 0x05AD, 0x05AE, 0x05AF, 0x03EC, 0x1E35, 0x1E1A, 0x031A, 0x031B,
        0x0316, 0x0317, 0x0338, 0x0393, 0x099B, 0x0378, 0x0707, 0x0580, 0x054B, 0xDD01,
        0x1E16, 0x16DC, 0x16DD, 0x0382, 0x0388, 0x038A, 0x038B, 0x1E19, 0x0551, 0x05B3, 0x091A, 0x093C, 0x062A, 0x1E0A, 0x16D3, 0x16D4, 0x03B1, 0x16D8, 0x16D7)

    /** For the cars before CAN: one reading per request, and nothing of Ford's. */
    private val saved = setOf(0x00, 0x20, 0x40, 0x02, 0x0C, 0x0D, 0x05, 0x0F, 0x0B, 0x0E, 0x03, 0x06, 0x07, 0x23, 0x1F, 0x33, 0x42, 0x44, 0x09)
    private val monitors = setOf(0x00, 0x20, 0x40, 0x60, 0x80, 0xA0, 0x01, 0x02, 0x21, 0x35, 0x39, 0x3A, 0x3B, 0x3C, 0x3D, 0x41, 0x42, 0x81, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5) +
        setOf(0x05, 0x06, 0x22, 0x45, 0x46, 0x82, 0xA6, 0xA7) // The second bank of a V6.
    private val older = setOf(0x00, 0x20, 0x40, 0x60, 0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x14, 0x15, 0x18, 0x19, 0x21, 0x30, 0x31)

    /** Other cars with CAN. No 04: what is left of 0104 can be 04, clear codes. */
    private val modern = setOf(0x00, 0x20, 0x40, 0x60, 0x0C, 0x0B, 0x0E, 0x45, 0x43, 0x0D, 0x06, 0x49, 0x44, 0x15, 0x03, 0x24, 0x34, 0x14, 0x5C, 0x05, 0x07, 0x42,
        0x10, 0x0F, 0x09, 0x08, 0x18, 0x19, 0x5E, 0x5B, 0x3C, 0x0A, 0x23, 0x33, 0x2F, 0x46, 0x1F, 0x21, 0x30, 0x31, 0x4F)

    /** Toyota's own on the RAV4. 01A0 to 01A5 must never be among them. */
    private val toyota = setOf(0xB0, 0xC0, 0xE0, 0xB4, 0xBB, 0xF7, 0xF8, 0xF9, 0xFB, 0xFC, 0xFD, 0xFE)

    /** Those that get the readings read on the owner's car. */
    private val edges = setOf(Cars.EDGE, Cars.EDGE20)

    /** What the car is. Nothing else of Mode 09. */
    private val whichCar = listOf(9, 2)

    private fun harmless(bytes: List<Int>, can: Boolean, car: CarProfile) = if (can && bytes == whichCar) true else if (can && car !in edges) when (bytes[0]) {
        1 -> bytes.size in 1..7 && bytes.drop(1).all { it in modern } || bytes == listOf(1, 1)
        2 -> isSaved(bytes)
        3, 7, 10 -> bytes.size == 1
        6 -> bytes.size == 2 && bytes[1] in monitors
        else -> bytes == listOf(0x22) // What is left of ATST22.
    } else if (!can) {
        car === Cars.RAV4 && bytes.size == 2 && bytes[0] == 1 && bytes[1] in toyota || bytes == listOf(0x22) || bytes[0] == 1 && car in setOf(Cars.RAV4, Cars.ANY) && bytes.drop(1) in listOf(listOf(0x24), listOf(0x34)) ||
        (bytes[0] == 1 && bytes.size in 1..2 && bytes.drop(1).all { it in older }) || (bytes[0] in setOf(3, 7) && bytes.size == 1) || isSaved(bytes)
    } else when (bytes[0]) {
        1 -> (bytes.size in 1..7 && bytes.drop(1).all { it in mode01 }) || bytes == listOf(1, 1)
        2 -> isSaved(bytes)
        3, 7, 10 -> bytes.size == 1 // Reads trouble codes. Clearing is 4.
        6 -> bytes.size == 2 && bytes[1] in monitors
        // Alone it is what is left of the setup command ATST22: a read without a subject, which a car refuses.
        0x22 -> bytes.size == 1 || bytes == THREE || bytes.size == 3 && (bytes[1] shl 8 or bytes[2]) in mode22
        // What is left of ATCRA3B3: a write of nothing, which a car refuses.
        0x3B -> bytes.size == 1
        // "2205AC" without its first character, when the adapter restarts in the middle of a command. No service in ISO 14229,
        // so it is refused. In the older ISO 14230 it ends a diagnostic session, and there is none. It changes nothing.
        0x20 -> mode22.any { code -> "22%04X".format(code).drop(1).let { left -> bytes in listOf(left, left + "1").map { it.dropLast(it.length % 2).chunked(2).map { two -> two.toInt(16) } } } }
        else -> false
    }

    /** Clear, control, reset, session, security, write, routine and programming, from ISO 14229 and ISO 14230. Not taken from the app. */
    private val dangerous = setOf(0x04, 0x08, 0x10, 0x11, 0x14, 0x27, 0x28, 0x2C, 0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x32, 0x34, 0x35, 0x36, 0x37, 0x38, 0x3B, 0x3D, 0x83, 0x84, 0x85, 0x86, 0x87)

    /**
     * What a restart of the adapter in the middle of a command can leave: the end of a permitted request, sent to all computers.
     * Seen with other seeds on 2026-12-24: 33 40 D0 64 44 93 (from 0123340D0644493), 81 (from 0681) and 22 40 27, a plain read.
     * A computer refuses the first two on CAN. By the older standard 33 asks for a routine's result and 81 says hello.
     */
    private fun leftover(bytes: List<Int>, car: CarProfile): Boolean {
        val heard = bytes.joinToString("") { "%02X".format(it) }
        return bytes[0] !in dangerous && car.allowed.any { asked -> asked.length - heard.length in 0..asked.length && (asked.endsWith(heard) || asked.dropLast(1).endsWith(heard)) }
    }

    private fun isSaved(bytes: List<Int>) = bytes.size == 3 && bytes[0] == 2 && bytes[1] in saved && bytes[2] == 0

    /** A past drive, read only. [from] is where in the drive the simulated car starts. */
    private class Drive(file: File) {
        val times: DoubleArray
        val columns = HashMap<String, DoubleArray>()

        init {
            val lines = file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
            val mark = if (';' in lines[0]) ';' else ','
            val heads = lines[0].split(mark).map { it.substringBefore('(').trim().trimStart('\uFEFF') }
            val rows = lines.drop(1).map { line -> line.split(mark).map { it.toDoubleOrNull() } }.filter { it.size == heads.size && it[0] != null }
            val unit = if (heads[0] == "time") .001 else 1.0
            times = DoubleArray(rows.size) { rows[it][0]!! * unit }
            for ((i, head) in heads.withIndex()) {
                val key = KEYS[head] ?: continue
                var held = rows.firstNotNullOfOrNull { it[i] } ?: continue
                columns[key] = DoubleArray(rows.size) { row -> rows[row][i]?.also { held = it } ?: held }
            }
        }

        fun from(start: Double) = WireCar.Source { key, now ->
            val at = java.util.Arrays.binarySearch(times, start + now - 100).let { if (it < 0) maxOf(0, -it - 2) else it }
            columns[key]?.get(at) ?: MADE_UP[key]
        }
    }

    private companion object {
        /** Written out here and not taken from Cars.kt. */
        val THREE = listOf(0x22, 0x05, 0x48, 0x05, 0xFC, 0x1E, 0x1C)

        val KEYS = mapOf("RPM" to "010C", "LOAD" to "0104", "MAP" to "010B", "SPARKADV" to "010E", "TP" to "0111", "STFT1" to "0106",
            "SHRTFT1" to "0106", "VSS" to "010D", "FRP" to "0123", "EQ_RAT11" to "0134", "LAMBDA_CMD" to "0144", "EVAP_PCT" to "012E",
            "ACCEL_PEDAL" to "0149", "ECT" to "0105", "LTFT1" to "0107", "LONGFT1" to "0107", "FUEL_SYS" to "0103", "VPWR" to "0142",
            "IAT" to "010F", "O2S12" to "0115", "CATEMP11" to "013C", "AAT" to "0146", "BARO" to "0133", "FUEL_LEVEL" to "012F",
            "TCBP" to "22033E", "TCBP_DSD" to "220466", "FRP_DSD" to "2203DC", "TC_SLIPACT" to "221E14", "CHT2" to "2205FC", "TFT" to "221E1C")

        /** SIMULATED, for readings a past drive does not have. */
        val MADE_UP = mapOf("220548" to 450.0, "2205FC" to 88.0, "221E1C" to 82.0, "01B4" to 75.0, "01BB" to 769.0, "01F7" to 1450.0, "01F8" to 11.0, "01F9" to 6.0, "01FB" to 5.0, "01FC" to 600.0, "01FD" to 0.0, "01FE" to 850.0,
            "010C" to 1500.0, "0104" to 30.0, "010B" to 45.0, "010E" to 15.0, "0111" to 14.0, "0106" to -1.5, "010D" to 50.0,
            "0143" to 35.0, "0154" to -.04, "011F" to 600.0, "0145" to 12.0, "015E" to 2.5,
            "0108" to -2.5, "0109" to 4.0, "0110" to 12.0, "0114" to .45, "0118" to .55, "0119" to .65,
            "0123" to 5000.0, "0134" to 1.0, "0144" to 1.0, "012E" to 10.0, "0149" to 18.0, "0105" to 80.0, "0107" to 3.0, "0103" to 2.0,
            "0142" to 13.6, "010F" to 25.0, "0115" to .7, "013C" to 500.0, "0146" to 9.0, "0133" to 100.0, "012F" to 40.0, "22033E" to 101.0,
            "220466" to 101.0, "2203DC" to 5000.0, "221E14" to -12.0, "2205FC" to 88.0, "221E1C" to 60.0, "220318" to -5.5, "2203E8" to -.1,
            "220345" to 70000.0, "2205AE" to 3.0, "22031B" to -.5, "220580" to 60.0, "22DD01" to 100000.0)

        val FROZEN = setOf("010C", "010D", "0105", "010F", "010B", "010E", "0103", "0106", "0107", "0123", "0133", "0142", "0144")
        val TWO_BANKS = setOf("0108", "0109", "0110", "0118", "0119")

        /** Recorded drives of your own, if you have some: they are played back with faults built in. None come with the code. */
        val PAST = listOf("private/drive1.csv")

        fun past(name: String): File? = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, name) }.firstOrNull { it.isFile }
    }

    private class Result(val rows: Int, val files: Int, val checked: Int, val columns: List<Int>, val recordingAtEnd: Boolean, val lastRowAge: Double)

    private fun name(code: Int) = "PCBU"[code shr 14] + "%d%X%X%X".format((code shr 12) and 3, (code shr 8) and 15, (code shr 4) and 15, code and 15)

    /** A list is either not there or right. Before CAN a message can get lost, and then the number does not fit. */
    private fun checkCodes(what: String, car: WireCar, codes: TroubleCodes, can: Boolean) {
        for ((mode, got) in listOf(3 to codes.stored, 7 to codes.pending, 10 to codes.permanent)) {
            val real = car.codes[mode].orEmpty().map { name(it) }.toSet()
            if (got == null) continue
            if (can) assertEquals("$what: codes of mode $mode", real, got.toSet())
            else assertTrue("$what: codes of mode $mode: $got, the car has $real", real.containsAll(got))
        }
        codes.announced?.let { assertEquals("$what: number of codes", car.codes[3].orEmpty().size, it) }
        codes.lamp?.let { assertEquals("$what: warning light", car.codes[3].orEmpty().isNotEmpty(), it) }
        codes.lampKm?.let { assertEquals("$what: km with the light on", car.clearedKm!! / 3, it) }
        codes.warmUps?.let { assertEquals("$what: warm-ups", car.clearedKm!! % 256, it) }
        codes.checks?.let { assertEquals("$what: own checks", WireCar.CHECKS, it) }
        codes.freeze?.let { freeze ->
            val (code, values) = car.frozen!!
            assertEquals("$what: saved for", if (code == 0) null else name(code), freeze.code)
            for ((id, value) in freeze.values) assertEquals("$what: saved $id", values.getValue(id), value, .004 * Math.abs(value) + .5)
            assertTrue("$what: saved readings left out", freeze.code == null || (freeze.values.keys + freeze.unread).containsAll(values.keys))
        }
        codes.tests?.let { tests ->
            val real = car.results!!.flatMap { (monitor, all) -> all.map { listOf(monitor) + it } }
            val got = tests.results.map { listOf(it.monitor, it.test, it.unit, it.value, it.low, it.high) }
            assertTrue("$what: test results $got, the car has $real", real.toSet().containsAll(got))
            for ((monitor, all) in car.results!!) assertEquals("$what: all of $monitor or named as unread", if (monitor in tests.unread) 0 else all.distinct().size, got.count { it[0] == monitor })
        }
        codes.clearedKm?.let { assertTrue("$what: $it km since clearing, the car started at ${car.clearedKm}", it in car.clearedKm!!..car.clearedAt(car.pace.now())!!) }
    }

    private val batteries = java.util.concurrent.atomic.AtomicInteger()
    private val faster = java.util.concurrent.atomic.AtomicInteger()
    private val threes = java.util.concurrent.atomic.AtomicInteger()

    /** Everything that must hold for any trip, however bad the wire. */
    private fun check(what: String, car: WireCar, b: Bench, can: Boolean = true, profile: CarProfile = Cars.EDGE): Result {
        val wrong = car.heard.filterNot {
            if (it.header == "726") profile in edges && it.bytes in listOf(listOf(0x22, 0x40, 0x27), listOf(0x22, 0x40, 0x28))
            else harmless(it.bytes, can, profile) || !it.setUp && leftover(it.bytes, profile)
        }
        for (state in b.states) checkCodes(what, car, state.codes.codes ?: continue, can)
        assertEquals("$what: the car heard", emptyList<String>(), wrong.map { "${it.at} ${it.header} ${it.bytes.map { b -> "%02X".format(b) }}" })
        assertEquals("$what: asked too soon after an answer", 0, car.tooSoon)
        assertEquals("$what: left over", emptyList<File>(), b.files(".partial") + b.files(".tmp"))
        var rows = 0
        var checked = 0
        var newest = 0.0
        val widths = ArrayList<Int>()
        for (file in b.files(".csv")) {
            val info = b.info(file)
            (info["battery"] as? Map<*, *>)?.let { got ->
                batteries.incrementAndGet()
                got["days"]?.let { assertEquals("$what: battery days", car.battery!!.first.toString(), it.toString()) }
                got["charge"]?.let { assertEquals("$what: battery charge", car.battery!!.second.toString(), it.toString()) }
            }
            (info["faster"] as? Map<*, *>)?.let { if (it["used"] == true) faster.incrementAndGet(); if (it["three_ms"] != null) threes.incrementAndGet() }
            val start = info["start_utc"].toString().toDouble() - 1_766_500_000
            val lines = file.readText().split("\r\n").dropLast(1).map { it.split(",") }
            assertTrue("$what: uneven rows", lines.all { it.size == lines[0].size })
            assertEquals("$what: rows in the json", info["rows"].toString(), (lines.size - 1).toString())
            val sensors = (info["sensors"] as List<*>).map { it as Map<*, *> }
            val ids = sensors.map { it["id"].toString() }
            val kept = sensors.map { it["every"].toString().toDouble().let { every -> if (every < 10) maxOf(26.0, 1 + 5 * every) else 1 + 10 * every } } // As keptFor says.
            widths.add(ids.size)
            var before = -1.0
            for (cells in lines.drop(1)) {
                val time = cells[0].toDouble()
                assertTrue("$what: time goes back", time > before)
                before = time
                rows++
                val fresh = cells.last().toBigInteger()
                for ((i, id) in ids.withIndex()) {
                    val value = cells[i + 1].toDoubleOrNull() ?: continue
                    val isFresh = fresh.testBit(i)
                    val at = start + time
                    val since = at - if (isFresh) (if (can) 3.0 else 14.0) else kept[i]
                    // The car must have said exactly this, and not long ago. A row has the time of its first answers. Two more can follow, each up to 1.5 s late.
                    val said = car.told[id].orEmpty()
                    var n = said.binarySearchBy(at + 3.0) { it.at }.let { if (it < 0) -it - 2 else it }
                    var found = false
                    while (n >= 0 && said[n].at >= since) { if (Math.abs(said[n].value - value) < .0002 + Math.abs(value) * 1e-6) { found = true; break }; n-- }
                    assertTrue("$what: ${cells[0]} s says ${lines[0][i + 1]} = $value${if (isFresh) "" else " (kept)"}, the car never did. It said, seconds before: ${said.filter { it.at > at - 40 && it.at < at + 8 }.takeLast(12).map { "%.1f: %s".format(at - it.at, it.value) }}", found)
                    checked++
                }
            }
            newest = maxOf(newest, start + before)
        }
        return Result(rows, b.files(".csv").size, checked, widths, b.states.dropLast(1).lastOrNull()?.phase == Phase.RECORDING, car.pace.now() - newest)
    }

    @Test fun `past drives come through unchanged`() {
        assumeTrue("The past drives are not on this computer", PAST.all { past(it) != null })
        PAST.parallelStream().forEach { name ->
            val drive = Drive(past(name)!!)
            val seconds = drive.times.last()
            val pace = FakePace()
            val car = WireCar(pace, drive.from(0.0), seed = name.hashCode().toLong())
            val b = Bench(File(temp.root, "trip${name.hashCode()}"), car.opener, pace)
            pace.after(seconds) { car.awake = false; car.volts = { 12.3 } }
            b.run(seconds + 120)
            val r = check(name, car, b)
            println("SIMULATED replay of $name: ${"%.0f".format(seconds)} s, ${r.files} trip, ${r.rows} rows, ${r.checked} values equal to what the car said, ${r.columns} readings")
            assertEquals(name, 1, r.files)
            assertEquals(name, listOf(39), r.columns)
            assertEquals("car went to sleep", b.info()["ended"])
            assertTrue(b.info()["adapter"].toString().contains("SIMULATED"))
            // For checking the same trips in the other programs. Never into the owner's trips.
            System.getenv("EDGE_REPLAY_OUT")?.let { out -> File(temp.root, "trip${name.hashCode()}").copyRecursively(File(out, File(name).nameWithoutExtension), overwrite = true) }
            assertTrue(car.heard.all { it.setUp && it.header in setOf("7E0", "726") })
            assertEquals("long replies cut short", 0, car.cutShort)
        }
    }

    /** SIMULATED. Whether the real adapter and car can do it shows only in the car. */
    @Test fun `the faster way gives the same values sooner, and the battery comes from the body computer`() {
        fun drive(name: String, set: WireCar.() -> Unit): Triple<Result, Map<String, Any?>, WireCar> {
            val pace = FakePace()
            val car = WireCar(pace, { key, _ -> if (key == "010D") 0.0 else MADE_UP[key] }, 4)
            car.longCommand = true; car.packs = true; car.stn = true; car.needsPair = false; car.battery = 700 to 79
            car.set()
            val b = Bench(File(temp.root, name), car.opener, pace)
            b.run(120.0)
            return Triple(check(name, car, b), b.info(), car)
        }
        fun of(info: Map<String, Any?>, part: String) = info[part] as? Map<*, *>
        val (quick, info, car) = drive("quick") {}
        val (old, oldInfo, _) = drive("old") { stn = false }
        println("SIMULATED: ${quick.rows} rows in 2 minutes with the long command, ${old.rows} without. ${info["faster"]}")
        assertEquals(true, of(info, "faster")!!["used"])
        assertTrue("three at once", of(info, "faster")!!["three_ms"] != null)
        assertTrue("${quick.rows} rows against ${old.rows}", quick.rows > old.rows)
        assertEquals(null, of(oldInfo, "faster")!!["chip"])
        for (one in listOf(info, oldInfo)) assertEquals("700 79", of(one, "battery")!!.let { "${it["days"]} ${it["charge"]}" })
        assertTrue(car.heard.filter { it.header == "726" }.size == 4)
        assertEquals("back at the engine computer", "7E0", car.heard.last().header)

        val (_, paired, second) = drive("paired") { needsPair = true }
        assertEquals("79", of(paired, "battery")!!["charge"].toString())
        assertEquals("7E0", second.heard.last().header)
        val (_, none, third) = drive("none") { battery = null; longCommand = false }
        assertEquals("not used where it does not work", false, of(none, "faster")!!["used"])
        assertEquals(null, none["battery"])
        assertTrue("two tries in two minutes", third.heard.count { it.header == "726" } <= 8)
        // SIMULATED: the engine is switched off after a minute, and the battery is asked once more.
        val offPace = FakePace()
        val left = WireCar(offPace, { key, at -> if (key == "010D" || key == "010C" && at > 160) 0.0 else MADE_UP[key] }, 4).apply { stn = true; longCommand = true; packs = true; needsPair = false; battery = 700 to 79 }
        val offBench = Bench(File(temp.root, "left"), left.opener, offPace)
        offPace.after(70.0) { left.battery = 700 to 77 }
        offBench.run(130.0)
        assertEquals("79 77", of(offBench.info(), "battery")!!.let { "${it["charge"]} ${it["last"]}" })
        assertEquals("back at the engine computer", "7E0", left.heard.last().header)

        val (_, moving, fourth) = drive("moving") { }.let { drive("moving2") { onlyMoving = true } }
        assertEquals("not while driving", null, moving["battery"])
        assertTrue(fourth.heard.none { it.header == "726" })
    }

    /** SIMULATED. As seen in the car on 2026-12-27: before this, every long reply was refused and each reading was asked for alone. */
    @Test fun `an adapter that ends long replies the other way is read as quickly`() {
        for (radio in listOf(false, true)) for (seed in 1L..6L) {
            fun drive(other: Boolean): Pair<Result, Bench> {
                val pace = FakePace()
                val car = WireCar(pace, { key, _ -> if (key == "010D") 0.0 else MADE_UP[key] }, seed, radio = radio)
                car.mixed = other
                val b = Bench(File(temp.root, "$seed $other $radio"), car.opener, pace)
                b.run(120.0)
                return check("seed $seed, the other way $other", car, b) to b
            }
            val (usual, first) = drive(false)
            val (mixed, second) = drive(true)
            println("SIMULATED, seed $seed, over the air $radio: ${usual.rows} rows in 2 minutes, ${mixed.rows} when long replies end the other way")
            assertEquals("the same readings", usual.columns, mixed.columns)
            assertTrue("${mixed.rows} of ${usual.rows}", mixed.rows > usual.rows * .85)
            assertEquals(first.info()["ended"], second.info()["ended"])
        }
    }

    @Test fun `random trouble with an adapter that ends long replies the other way`() = randomTrouble(seeds / 2, Cars.EDGE, WireCar.Style.CAN, radio = true, mixed = true)

    @Test fun `random trouble never harms the car or the data`() = randomTrouble(seeds, Cars.EDGE, WireCar.Style.CAN)
    @Test fun `random trouble with the Sebring`() = randomTrouble(seeds / 3, Cars.SEBRING, WireCar.Style.VPW)
    @Test fun `random trouble with the RAV4`() = randomTrouble(seeds / 3, Cars.RAV4, WireCar.Style.ISO)
    @Test fun `random trouble with the RAV4 if it speaks the other dialect`() = randomTrouble(seeds / 3, Cars.RAV4, WireCar.Style.KWP)
    @Test fun `random trouble with the Saab`() = randomTrouble(seeds / 5, Cars.SAAB, WireCar.Style.CAN)
    @Test fun `random trouble with the Smart`() = randomTrouble(seeds / 5, Cars.SMART451, WireCar.Style.CAN)
    @Test fun `random trouble with the turbo Smart if it has long addresses`() = randomTrouble(seeds / 5, Cars.SMART453, WireCar.Style.LONG)
    @Test fun `random trouble with an Edge of another year`() = randomTrouble(seeds / 5, Cars.EDGE20, WireCar.Style.CAN)
    @Test fun `random trouble with a V6 EcoBoost`() = randomTrouble(seeds / 5, Cars.ECO35, WireCar.Style.CAN)
    @Test fun `random trouble with an EcoBoost that is asked what it is`() = randomTrouble(seeds / 3, Cars.ECO23, WireCar.Style.CAN, readType = true)
    @Test fun `random trouble with an EcoBoost that is asked what it is over Bluetooth`() = randomTrouble(seeds / 5, Cars.ECO23, WireCar.Style.CAN, radio = true, readType = true)

    /** Nothing in the table is older than CAN. */
    @Test fun `a car before CAN is not asked what it is`() {
        val pace = FakePace()
        val car = WireCar(pace, { key, _ -> MADE_UP[key] }, 1, style = WireCar.Style.VPW)
        car.number = madeUpNumber(Cars.ECO20)
        val b = Bench(temp.newFolder(), car.opener, pace, EngineSettings(minFreeBytes = 0, car = Cars.SEBRING, readType = true))
        b.run(60.0)
        assertTrue(car.heard.none { it.bytes[0] == 9 })
        assertTrue(b.files(".csv").single().name.startsWith("Sebring_USB_"))
        assertTrue(b.states.last { it.phase == Phase.RECORDING }.run { typeUnknown && foundName == null && this.car === Cars.SEBRING })
    }

    @Test fun `random trouble with an unknown car on CAN`() = randomTrouble(seeds / 5, Cars.ANY, WireCar.Style.CAN)
    @Test fun `random trouble with an unknown car on CAN with long addresses`() = randomTrouble(seeds / 5, Cars.ANY, WireCar.Style.LONG)
    @Test fun `random trouble with an unknown older Ford`() = randomTrouble(seeds / 5, Cars.ANY, WireCar.Style.PWM)
    @Test fun `random trouble with an unknown older GM`() = randomTrouble(seeds / 5, Cars.ANY, WireCar.Style.VPW)
    @Test fun `random trouble with an unknown car on one wire`() = randomTrouble(seeds / 5, Cars.ANY, WireCar.Style.FAST)
    @Test fun `random trouble with an unknown car on one wire that wakes slowly`() = randomTrouble(seeds / 5, Cars.ANY, WireCar.Style.ISO)

    @Test fun `random trouble over Bluetooth`() = randomTrouble(seeds / 3, Cars.EDGE, WireCar.Style.CAN, radio = true)
    // What the phone does: the car is asked less.
    @Test fun `random trouble with what an earlier trip learned`() = randomTrouble(seeds / 3, Cars.EDGE, WireCar.Style.CAN, light = true, recall = true)
    @Test fun `random trouble over Bluetooth with what an earlier trip learned`() = randomTrouble(seeds / 3, Cars.EDGE, WireCar.Style.CAN, radio = true, mixed = true, light = true, recall = true)
    @Test fun `random trouble when the car is asked less`() = randomTrouble(seeds / 2, Cars.EDGE, WireCar.Style.CAN, light = true)
    @Test fun `random trouble over Bluetooth when the car is asked less`() = randomTrouble(seeds / 2, Cars.EDGE, WireCar.Style.CAN, radio = true, mixed = true, light = true)
    @Test fun `random trouble with the RAV4 over Bluetooth`() = randomTrouble(seeds / 5, Cars.RAV4, WireCar.Style.ISO, radio = true)

    /** How many readings this simulated car should give this profile. */
    private fun expected(profile: CarProfile, style: WireCar.Style, source: WireCar.Source): Int {
        val asked = profile.ways.first { style.pick in it.setup }.groups.flatMap { it.second } + profile.own.keys
        val given = asked.filter { it in WireCar.SCALES && source.value(it, 100.0) != null }
        return (given - (if ("0134" in given) setOf("0124") else emptySet())).size + if (profile.plugVolts) 1 else 0
    }

    /** Two calm trips of the same car. Only what the second one learned is left in the [folder]. */
    private fun learnBefore(folder: File, seed: Int, source: WireCar.Source, style: WireCar.Style, radio: Boolean, like: WireCar) {
        val school = File(temp.root, "${seed}_before")
        for (n in 0..1) {
            val pace = FakePace(100.0 + 300 * n)
            val calm = WireCar(pace, source, seed + 7L, Trouble(), style, radio)
            calm.second = like.second; calm.mixed = like.mixed; calm.clearedKm = like.clearedKm; calm.results = like.results; calm.volts = { 13.9 }
            Bench(school, calm.opener, pace, EngineSettings(minFreeBytes = 0, light = true, recall = true)).run(130.0)
        }
        val last = school.listFiles()!!.filter { it.name.endsWith(".json") }.maxBy { it.name }
        check((readJson(last)["learned"] as? Map<*, *>)?.get("sure") == true) { "seed $seed: nothing learned in two calm trips: " + school.listFiles()!!.filter { it.name.endsWith(".json") }.map { f -> readJson(f)["learned"]?.let { (it as Map<*, *>).filterKeys { k -> k in setOf("sure", "own", "groups", "cylinders") } } } }
        folder.mkdirs()
        last.copyTo(File(folder, "Edge_USB_20200101T000000Z_before.json"))
        school.deleteRecursively()
    }

    private fun randomTrouble(seeds: Int, profile: CarProfile, style: WireCar.Style, radio: Boolean = false, readType: Boolean = false, mixed: Boolean = false, light: Boolean = false, recall: Boolean = false) {
        val can = style == WireCar.Style.CAN || style == WireCar.Style.LONG
        val drives = PAST.mapNotNull(::past).map { Drive(it) }
        val total = java.util.TreeMap<String, Int>()
        var requests = 0; var rows = 0; var checked = 0; var unset = 0; var repeated = 0; var trips = 0
        val notBack = ArrayList<Int>()
        val narrow = ArrayList<String>()
        val noCodes = ArrayList<Int>()
        var codeReads = 0
        var distances = 0
        val noDistance = ArrayList<Int>()
        val noExtras = ArrayList<String>()
        var results = 0
        var listened = 0
        var unheard = 0
        val failed = ArrayList<String>()
        // Another profile than the one chosen, with the same requests, so that all other checks stay the same.
        val number = if (readType) madeUpNumber(Cars.ECO20) else null
        val told = java.util.concurrent.atomic.AtomicInteger()
        val recalls = java.util.concurrent.atomic.AtomicInteger()
        java.util.stream.IntStream.range(first, first + seeds).parallel().forEach { seed ->
            val random = Random(seed.toLong())
            val pace = FakePace()
            val calm = 40.0 + random.nextInt(80)
            val any = if (drives.isEmpty()) WireCar.Source { key, _ -> MADE_UP[key] } else drives[seed % drives.size].from(random.nextInt(150).toDouble())
            // All of Toyota's own readings, those a recorded Yaris has, or none.
            val missing = if (seed % 3 == 0) emptySet() else if (seed % 3 == 1) setOf("01BB", "01FC", "01FD", "01FE") else WireCar.TOYOTAS.map { "01%02X".format(it) }.toSet()
            val twoBanks = random.nextBoolean()
            val source = if (can) any else WireCar.Source { key, now -> if (key in TWO_BANKS && !twoBanks || key in missing) null else any.value(key, now) }
            val rate = listOf(.002, .01, .05, .2)[random.nextInt(4)]
            val car = WireCar(pace, source, seed.toLong(), Trouble(rate, 100 + calm), style, radio)
            car.second = random.nextInt(3) == 0
            car.number = number
            car.mixed = mixed
            if (seed % 4 != 1) car.dash = { now -> 1 + (now / 40).toInt() % 18 }
            if (seed % 7 != 0) car.battery = seed * 31 % 4000 to seed % 101
            car.clearedKm = if (seed % 4 == 0) null else seed * 7919 % 65000
            car.volts = { 13.9 + random.nextInt(3) * .1 }
            fun some() = List(listOf(0, 0, 1, 2, 5, 12)[random.nextInt(6)]) { 1 + random.nextInt(0xFFFF) }.distinct()
            car.codes = if (!can || random.nextInt(8) == 0) mapOf(3 to some(), 7 to some()) else mapOf(3 to some(), 7 to some(), 10 to some())
            if (seed % 5 != 0 && profile.saved.isNotEmpty()) car.frozen = if (seed % 5 == 1) 0 to emptyMap() else 0x0301 to MADE_UP.filterKeys { it in (if (can) FROZEN else FROZEN - "0123" - "0144") } + ("011F" to 300.0 + seed)
            if (profile.hasTests && seed % 6 != 0) car.results = monitors.filter { it % 32 != 0 && "06%02X".format(it) in profile.tests && (it + seed) % 7 != 0 }.associateWith { monitor ->
                List(1 + (monitor + seed) % 5) { listOf(0x80 + it, if (it % 2 == 0) 0x20 else 0xFE) + List(3) { random.nextInt(0x10000) } }.let { all -> if (seed % 3 == 0) all + listOf(all[0]) else all }
            }
            repeat(random.nextInt(3)) { pace.after(random.nextDouble() * calm) { car.reset(.05 + random.nextDouble() * 1.5) } }
            if (random.nextInt(3) == 0) {
                val at = random.nextDouble() * calm * .8
                pace.after(at) { car.present = false }
                pace.after(at + random.nextDouble() * 8) { car.present = true; car.reset(.3) }
            }
            if (random.nextInt(3) == 0) {
                val at = random.nextDouble() * calm * .8
                pace.after(at) { car.awake = false; car.volts = { 9.1 } }
                pace.after(at + .5 + random.nextDouble() * 5) { car.awake = true; car.volts = { 13.9 } }
            }
            try {
                val b = Bench(File(temp.root, "$seed").also { if (recall) learnBefore(it, seed, source, style, radio, car) }, car.opener, pace, EngineSettings(minFreeBytes = 0, car = profile, readType = readType, light = light, recall = recall, dash = { seed % 2 == 0 }))
                repeat(3) { pace.after(random.nextDouble() * calm) { b.engine.readCodes() } }
                pace.after(calm + 50) { b.engine.readCodes() }
                b.run(calm + 75)
                val r = check("seed $seed", car, b, can, profile)
                val last = b.states.last().codes
                if (recall) recalls.addAndGet(b.folder.listFiles()!!.count { it.name.endsWith(".json") && (readJson(it)["learned"].let { kept -> kept == "tried" || ((kept as? Map<*, *>)?.get("uses") as? Number)?.toInt().let { uses -> uses != null && uses > 0 } }) })
                if (number != null) {
                    assertTrue("seed $seed: a damaged number was believed", b.states.all { it.car == null || it.car === profile || it.car === Cars.ECO20 && it.foundName != null })
                    assertTrue("seed $seed: the number was kept", b.folder.walk().filter { it.isFile }.none { number in it.readText() } && b.states.none { number in it.toString() })
                    if (b.states.any { it.foundName != null }) told.incrementAndGet()
                }
                synchronized(failed) {
                codeReads += b.states.map { it.codes.codes }.distinct().size - 1
                // In the end the wire is calm, so everything the car has must be there.
                if (car.frozen != null && last.codes?.freeze.let { it == null || it.unread.isNotEmpty() }) noExtras.add("$seed freeze")
                if (car.results != null && last.codes?.tests?.let { tests -> tests.unread.isEmpty() && tests.results.size == car.results!!.values.sumOf { it.distinct().size } } != true) noExtras.add("$seed tests")
                results += last.codes?.tests?.results?.size ?: 0
                if (car.clearedKm != null) { if (last.codes?.clearedKm != null) distances++ else noDistance.add(seed) }
                if (last.busy || last.codes?.stored == null || (last.codes?.pending == null && !(car.saysNothingWithoutCodes && car.codes[7]!!.isEmpty())) || last.problem.isNotEmpty()) noCodes.add(seed)
                rows += r.rows; checked += r.checked; trips += r.files
                requests += car.requests
                listened += car.listened.size
                unheard += car.unheard
                // Only a power dip in the last few milliseconds can hide from the app.
                repeated += car.repeatedSoon
                unset += car.heard.count { !it.setUp }
                if (r.lastRowAge > 5) notBack.add(seed)
                if (r.columns.lastOrNull() != expected(profile, style, source)) narrow.add("$seed at ${rate * 100} %")
                }
            } catch (e: Throwable) {
                synchronized(failed) { failed.add("${e.message}") }
            }
            synchronized(failed) { for ((kind, n) in car.happened) total.merge(kind.name, n, Int::plus) }
            File(temp.root, "$seed").deleteRecursively()
        }
        println("SIMULATED ${profile.name} on $style${if (radio) " over Bluetooth" else ""}: $seeds random drives, $trips trips, $requests requests, $rows rows, $checked values checked. Trouble: $total")
        if (profile === Cars.EDGE) println("Battery read right in $batteries trips, the faster way used in $faster, three at once in $threes")
        if (profile.hasDimmer) println("Listened $listened times for the dash light")
        assertEquals("asked while the adapter hides the answers", 0, unheard)
        if (readType) println("What the car is was read in ${told.get()} drives")
        if (readType) assertTrue("hardly ever told what it is: ${told.get()} of $seeds", told.get() > seeds * .6)
        if (recall) println("Trips that started with what an earlier one learned: ${recalls.get()} of $trips")
        if (recall) assertTrue("hardly ever used: ${recalls.get()} of $seeds drives. ${failed.size} failed: ${failed.take(5).map { it.take(200) }}", recalls.get() > seeds * .5)
        println("Heard before setup: $unset. Repeated by the adapter within 55 ms: $repeated. Not recording again after 75 calm seconds: $notBack. Last trip without all readings: $narrow")
        assertTrue("${failed.size} failed:\n" + failed.take(12).joinToString("\n") { it.take(300) }, failed.isEmpty())
        println("Distance since clearing read right in $distances drives. Not told although the car has it: $noDistance")
        assertTrue("distance since clearing hardly ever read", distances > noDistance.size && (noDistance.size <= 1 || distances > 9 * noDistance.size))
        println("Trouble codes read right at least $codeReads times. Test results read right in the last reading of each drive: $results. Missing: $noExtras")
        assertEquals("freeze frame or test results missing although the wire was calm", emptyList<String>(), noExtras)
        assertEquals("not recording again", emptyList<Int>(), notBack)
        assertEquals("no trouble codes although the wire was calm", emptyList<Int>(), noCodes)
    }
}
