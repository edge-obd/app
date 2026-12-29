package com.edge.core

import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Whole trips against a simulated adapter and car, in simulated time. Port of the cases in the tests of an earlier recorder. */
class EngineTest {
    @get:Rule val temp = TemporaryFolder()

    private val pace = FakePace()
    private val good = "Time (s),RPM,FRESHMASK (bits)\r\n" + (0 until 9).joinToString("") { "$it,900,1\r\n" }

    private fun bench(car: Car, storage: Storage = Storage(), settings: EngineSettings = EngineSettings(minFreeBytes = 0)) =
        Bench(temp.root, car, settings, storage)

    /** True for every request that is on the list, or is what is left of a cut "ATI", which does nothing. */
    private fun assertOnlyAllowed(car: Car) {
        assertEquals(emptyList<String>(), car.seen.filter { it !in ALLOWED && it !in setOf("TI", "I", "") })
        assertEquals("sent while out of step", emptyList<String>(), car.broken)
    }

    // ---- normal drives -----------------------------------------------------------------------

    @Test fun `trip is complete and only reads are sent`() {
        val car = Car(pace)
        val b = bench(car)
        var marked = false
        assertFalse(b.engine.mark("too early"))
        pace.after(10.0) { marked = b.engine.mark("  Hard pull ") }
        b.run(20.0)
        assertTrue(marked)
        val rows = b.rows()
        val last = rows.last()
        assertEquals("900.0", last["RPM"])
        assertEquals("50.0", last["TFT (°C)"])
        assertEquals(191.4, last["TCBP_DSD (kPa)"]!!.toDouble(), .1)
        assertEquals("90.0", last["CHT2 (°C)"])
        assertEquals("-10.0", last["TC_SLIPACT (1/min)"])
        assertEquals("3000", last["FRP_DSD (kPa)"])
        assertEquals("-5.5", last["CAMIN_ACT (deg)"])
        assertEquals(99.93, last["TCBP (kPa)"]!!.toDouble(), .1)
        assertFalse("CHARGETEMP (°C)" in last) // Refused by the car, so no empty column.
        assertTrue(rows.map { it["FRESHMASK (bits)"] }.toSet().size > 3)
        val info = b.info()
        assertEquals("Hard pull", ((info["marks"] as List<*>).single() as Map<*, *>)["note"])
        assertEquals(rows.size.toString(), info["rows"].toString())
        assertEquals("logger stopped", info["ended"])
        assertTrue(Regex("Edge_USB_\\d{8}T\\d{6}Z_[0-9a-f]{8}\\.csv").matches(b.files(".csv").single().name))
        assertEquals(emptyList<File>(), b.files(".partial") + b.files(".tmp"))
        assertOnlyAllowed(car)
    }

    @Test fun `the adapter may restart at any moment without a request going out before its setup`() {
        // Every 7 ms through finding the adapter, setup, finding the sensors and the first rows.
        for (step in 0..300) {
            val pace = FakePace()
            val car = Car(pace)
            val folder = temp.newFolder()
            pace.after(step * .007) { car.say("\r\n\r\nELM327 v1.3a\r\n\r\n>") }
            val b = Bench(folder, car)
            b.run(12.0)
            assertEquals("restart after ${step * 7} ms", emptyList<String>(), car.broken)
            assertOnlyAllowed(car)
            assertTrue("restart after ${step * 7} ms: no trip", b.files(".csv").isNotEmpty())
        }
    }

    @Test fun `an adapter that stops answering leaves no old voltage on the screen`() {
        val car = Car(pace, volts = "12.6V", awake = false)
        val b = bench(car)
        var before: Double? = null
        pace.after(30.0) { before = b.live.volts; car.mute = true }
        b.run(60.0)
        assertEquals(12.6, before!!, .01)
        assertEquals(Phase.WAITING, b.live.phase)
        assertEquals(null, b.live.volts)
    }

    @Test fun `screen gets at most five updates a second while recording`() {
        val b = bench(Car(pace))
        val times = ArrayList<Double>()
        pace.poll(8.0) { times.add(b.states.count { it.phase == Phase.RECORDING }.toDouble()); times.size == 6 }
        b.run(16.0)
        assertTrue(times.zipWithNext { a, c -> c - a }.all { it in 1.0..5.0 })
        val live = b.states.last { it.phase == Phase.RECORDING }
        assertEquals(50.0, live.latest["221E1C"]!!, 0.0)
        assertEquals(b.files(".csv").single().name, live.tripId + ".csv")
        assertTrue(live.sensors.single { it.id == "221E1C" }.ford)
    }

    @Test fun `no car and sleeping car are left alone`() {
        val car = Car(pace, volts = "0.0V", awake = false)
        val b = bench(car)
        b.run(30.0)
        assertTrue(b.states.any { it.message.contains("No car") })
        assertEquals(setOf("ATI", "ATRV"), car.seen.toSet())
        assertEquals(emptyList<File>(), b.folder.listFiles().orEmpty().toList())
    }

    @Test fun `no adapter is reported and found later`() {
        val car = Car(pace)
        car.present = false
        val b = bench(car)
        pace.after(10.0) {
            assertEquals(Phase.NO_ADAPTER, b.live.phase)
            car.present = true
        }
        b.run(25.0)
        assertEquals(1, b.files(".csv").size)
    }

    @Test fun `engine off ends the trip and a restart begins another`() {
        val car = Car(pace)
        val b = bench(car, settings = EngineSettings(minFreeBytes = 0, engineOffMinutes = .05))
        var asked = 0
        pace.after(10.0) { car.volts = "12.4V"; car.rpm = 0 }
        pace.after(30.0) {
            assertEquals(1, b.files(".csv").size)
            asked = car.carRequests().size
        }
        pace.after(90.0) {
            assertEquals("a parked car is not polled", asked, car.carRequests().size)
            car.volts = "14.2V"
            car.rpm = 900
        }
        b.run(110.0)
        assertEquals(listOf("engine off", "logger stopped"), b.files(".csv").map { b.info(it)["ended"] })
        assertOnlyAllowed(car)
    }

    /** As on 2026-12-28: key off, silence, and some seconds later the car answers again with its engine off. */
    @Test fun `a parked car that answers again is no new trip until its engine runs`() {
        val car = Car(pace)
        val b = bench(car, settings = EngineSettings(minFreeBytes = 0, engineOffMinutes = 2.0))
        pace.after(20.0) { car.volts = "12.5V"; car.rpm = 0; car.awake = false }
        pace.after(31.0) { car.awake = true }
        var asked = 0
        pace.after(80.0) { asked = car.carRequests().size }
        pace.after(300.0) {
            assertEquals("one trip", 1, b.files(".csv").size)
            assertEquals("nothing begun", 0, b.files(".partial").size)
            assertTrue("it is not polled: ${car.carRequests().size - asked}", car.carRequests().size - asked < 10)
            car.volts = "14.2V"
            car.rpm = 900
        }
        b.run(330.0)
        assertEquals(listOf("car went to sleep", "logger stopped"), b.files(".csv").map { b.info(it)["ended"] })
        assertTrue("the next drive is there within seconds", (b.info(b.files(".csv")[1])["rows"] as Number).toInt() > 15)
        assertOnlyAllowed(car)
    }

    /** Started again right after the look that found the engine off: the high voltage alone must bring it back. */
    @Test fun `an engine started right after parking is not missed`() {
        val car = Car(pace)
        val b = bench(car, settings = EngineSettings(minFreeBytes = 0, engineOffMinutes = 2.0))
        pace.after(20.0) { car.rpm = 0; car.awake = false }
        var asked = 0
        pace.after(31.0) { car.awake = true; asked = car.carRequests().size }
        pace.after(40.0) {
            assertTrue("it was looked at", car.carRequests().size > asked)
            assertEquals("and no trip begun", 1, b.files(".csv").size + b.files(".partial").size)
            car.rpm = 900
        }
        b.run(100.0)
        assertEquals(2, b.files(".csv").size)
        val seconds = (b.info(b.files(".csv")[1])["seconds"] as Number).toDouble()
        assertTrue("$seconds s of the second drive", seconds > 30)
    }

    @Test fun `readings that stop arriving disappear from the row and the screen`() {
        val car = Car(pace)
        val b = bench(car)
        pace.after(10.0) { car.awake = false }
        pace.after(13.0) { assertTrue("a short gap keeps the last values", b.recording && "010C" in b.live.latest) }
        pace.after(19.0) { assertTrue("silence does not", b.recording && b.live.latest.isEmpty()) }
        pace.after(19.2) { car.awake = true }
        b.run(32.0)
        val rows = b.rows()
        val blank = rows.filter { it["RPM"] == "" }
        assertTrue("${blank.size}", blank.size in 6..12) // The recording never claims a value it did not get.
        assertTrue(blank.all { row -> row.filterKeys { it != "Time (s)" && it != "FRESHMASK (bits)" }.values.all { it == "" } && row["FRESHMASK (bits)"] == "0" })
        assertEquals("900.0", rows.last()["RPM"])
        assertOnlyAllowed(car)
    }

    @Test fun `one slow reading that is refused does not stay on the last value`() {
        val car = Car(pace)
        val b = bench(car)
        pace.after(10.0) { car.garble = { if (it.startsWith("221E1C")) "NO DATA\r\n>" else null } }
        b.run(40.0)
        val rows = b.rows()
        assertTrue(rows.any { it["TFT (°C)"] == "50.0" })
        assertEquals("", rows.last()["TFT (°C)"])
        assertEquals("900.0", rows.last()["RPM"])
    }

    // ---- the rule: out of step means nothing goes to the car ---------------------------------

    @Test fun `one late answer does not end the trip`() {
        for (which in listOf("010C", "22")) {
            val car = Car(FakePace())
            val folder = temp.newFolder()
            val b = Bench(folder, car)
            car.pace.after(10.0) { car.hold = which to 2.0 }
            b.run(25.0)
            assertEquals(null, car.hold)
            assertTrue(b.rows().last()["Time (s)"]!!.toDouble() > 18)
            assertOnlyAllowed(car)
        }
    }

    @Test fun `a busy adapter never turns a request into another`() {
        // "010C040B..." with four characters lost is "040B...": Mode 04 clears the car's codes.
        val car = Car(pace)
        val b = bench(car)
        listOf(1, 2, 3, 4, 5).forEachIndexed { i, lose ->
            for ((j, which) in listOf("22", "01").withIndex()) {
                pace.after(10.0 + 10 * i + 5 * j) { car.lose = lose; car.hold = which to 5.0 }
            }
        }
        b.run(70.0)
        assertOnlyAllowed(car)
        assertTrue(b.files(".csv").isNotEmpty())
    }

    @Test fun `any bad reply while sensors are being listed is followed by a full setup`() {
        val normal = Car(FakePace())
        Bench(temp.newFolder(), normal).run(8.0)
        val asked = normal.carRequests().distinct()
        assertTrue(asked.size > 20)
        for (target in asked) {
            for (trouble in listOf("?", "STOPPED", "late", "cut")) {
                val car = Car(FakePace())
                var done = false
                when (trouble) {
                    "late" -> car.hold = target to 5.0
                    "cut" -> { car.hold = target to 5.0; car.lose = 2 }
                    else -> car.garble = { if (it == target && !done) { done = true; "$trouble\r\n>" } else null }
                }
                val b = Bench(temp.newFolder(), car)
                b.run(25.0)
                assertOnlyAllowed(car)
                assertTrue("$trouble at $target", b.files(".csv").isNotEmpty())
                // Nothing may be lost for the whole drive because of one bad reply.
                val header = b.files(".csv").last().readText().substringBefore("\r\n").split(",").size
                assertEquals("$trouble at $target", 1 + 22 + 8 + 1, header) // Time, standard, Ford, FRESHMASK.
            }
        }
    }

    @Test fun `silent adapter gets only ATI`() {
        for (last in listOf("0120", "010C040B0E11", "2203DC", "2203E81")) {
            val car = Car(FakePace())
            car.muteAt = last
            Bench(temp.newFolder(), car).run(60.0)
            val after = car.seen.drop(car.seen.indexOf(last) + 1)
            assertEquals(setOf("ATI"), after.toSet())
        }
    }

    @Test fun `cranking while sensors are listed loses none`() {
        val car = Car(pace)
        val b = bench(car)
        var quiet = -1.0
        car.garble = {
            if (it == "2203DC" && quiet < 0) quiet = pace.now() + 1
            if (quiet > pace.now() && !it.startsWith("AT")) "NO DATA\r\n>" else null
        }
        b.run(30.0)
        val ids = b.states.last { it.phase == Phase.RECORDING }.sensors.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf("22033E", "2203DC", "221E14", "221E1C", "220318", "2203E8")))
    }

    // ---- unplugging, killing, full storage ---------------------------------------------------

    @Test fun `unplugging ends the trip, not the logger`() {
        val car = Car(pace)
        val b = bench(car)
        pace.after(10.0) { car.present = false }
        pace.after(16.0) {
            assertEquals(1, b.files(".csv").size)
            assertEquals(Phase.NO_ADAPTER, b.live.phase)
            assertEquals(null, b.live.tripId)
            car.present = true
        }
        b.run(35.0)
        assertEquals(2, b.files(".csv").size)
        assertTrue(b.info(b.files(".csv").first())["ended"].toString().startsWith("connection lost"))
    }

    @Test fun `a killed app loses at most the last line`() {
        val car = Car(pace)
        val b = bench(car)
        val later = temp.newFolder()
        pace.after(12.0) { // What a kill would leave behind, plus a torn last line.
            for (file in b.files(".partial") + b.files(".json")) file.copyTo(File(later, file.name))
            later.listFiles().orEmpty().single { it.name.endsWith(".partial") }.appendBytes("999.9,12,3".toByteArray() + ByteArray(50))
        }
        b.run(15.0)
        recoverPartials(later, Storage())
        val trip = later.listFiles().orEmpty().single { it.name.endsWith(".csv") }
        val lines = trip.readText().split("\r\n").dropLast(1).map { it.split(",") }
        assertEquals(1, lines.map { it.size }.toSet().size)
        val info = readJson(File(later, trip.name.replace(".csv", ".json")))
        assertEquals("power lost", info["ended"])
        assertEquals((lines.size - 1).toString(), info["rows"].toString())
        assertEquals(lines.last()[0].toDouble(), info["seconds"].toString().toDouble(), 0.0)
        assertTrue((info["sensors"] as List<*>).size > 20)
    }

    @Test fun `damaged trip info does not stop recovery`() {
        for (damage in listOf(ByteArray(300), "{\"id\": \"x\", \"sens".toByteArray(), "[]".toByteArray())) {
            val folder = temp.newFolder()
            for (name in listOf("a", "b")) File(folder, "Edge_USB_${name}_00000001.csv.partial").writeText(good)
            File(folder, "Edge_USB_a_00000001.json").writeBytes(damage)
            File(folder, "Edge_USB_c_00000001.csv.partial").writeBytes(good.toByteArray() + byteArrayOf(-1, -2) + ",1,1\r\n".toByteArray())
            File(folder, "Edge_USB_d_00000001.csv.partial").writeText("Time (s),RPM\r\n0,900\r\n")
            recoverPartials(folder, Storage())
            val names = folder.listFiles().orEmpty().map { it.name }
            assertEquals(3, names.count { it.endsWith(".csv") })
            assertEquals(1, names.count { it.endsWith(".csv.empty") })
            assertEquals(0, names.count { it.endsWith(".partial") })
            assertEquals("Edge_USB_a_00000001", readJson(File(folder, "Edge_USB_a_00000001.json"))["id"])
            assertEquals(null, readJson(File(folder, "Edge_USB_c_00000001.json"))["seconds"])
        }
    }

    private class FaultyStorage(var broken: Boolean = false, var free: Long = 1_000_000_000) : Storage() {
        override fun sync(file: FileDescriptor) {
            if (broken) throw IOException("No space left on device")
            super.sync(file)
        }

        override fun freeBytes(folder: File) = free
    }

    @Test fun `storage filling up mid-trip keeps the trip`() {
        val storage = FaultyStorage()
        val car = Car(pace)
        val b = bench(car, storage)
        pace.after(12.0) { storage.broken = true }
        pace.after(22.0) {
            assertTrue(b.files(".partial").isNotEmpty())
            storage.broken = false
        }
        b.run(50.0)
        assertTrue(b.files(".csv").size >= 2)
        val saved = b.files(".csv").first()
        assertEquals("power lost", b.info(saved)["ended"])
        assertTrue(b.rows(saved).size > 40)
    }

    @Test fun `storage that cannot be written does not keep asking a parked car`() {
        val car = Car(pace, volts = "12.4V")
        car.rpm = 0
        val b = bench(car, FaultyStorage(broken = true))
        var count = 0
        pace.after(300.0) { count = car.carRequests().size }
        b.run(600.0)
        assertTrue(count > 0 && car.seen.count { it == "0120" } <= 7)
        assertEquals(count, car.carRequests().size)
    }

    @Test fun `low space stops recording and never deletes a trip`() {
        val names = listOf("a", "b")
        for (name in names) for (ending in listOf(".csv", ".json")) File(temp.root, "Edge_USB_$name$ending").writeText("x")
        File(temp.root, "Edge_USB_a.sent").writeText("")
        val b = bench(Car(pace), FaultyStorage(free = 1000), EngineSettings())
        b.run(20.0)
        assertTrue(b.states.any { it.phase == Phase.ERROR })
        assertEquals(listOf("Edge_USB_a.csv", "Edge_USB_a.json", "Edge_USB_a.sent", "Edge_USB_b.csv", "Edge_USB_b.json"), b.folder.listFiles().orEmpty().map { it.name }.sorted())
    }

    // ---- when to ask the car -----------------------------------------------------------------

    @Test fun `a battery charger does not keep waking the car`() {
        val car = Car(pace, volts = "13.6V", awake = false)
        val b = bench(car)
        b.run(3600.0)
        assertTrue(b.engine.chargeMisses >= 2)
        assertTrue(car.seen.count { it == "0100" } < 60)
        assertTrue(b.engine.chargeTry > pace.now())
    }

    @Test fun `a maintainer near the threshold keeps the long pause`() {
        val b = bench(Car(pace, volts = "13.1V", awake = false))
        val pause = pace.now() + 900
        b.engine.chargeTry = pause
        pace.after(10.0) { b.engine.stop() }
        assertFalse(b.engine.waitForCar(false))
        assertEquals(pause, b.engine.chargeTry, 0.0)
    }

    @Test fun `drive is recorded when the first ask hits cranking and the voltage stays low`() {
        val car = Car(pace, volts = "12.6V", awake = false)
        val b = bench(car)
        var asked = 0
        pace.after(120.0) { // The asks after the start are over.
            asked = car.carRequests().size
            car.volts = "12.2V"
        }
        pace.poll(121.0) {
            if (car.carRequests().size > asked) pace.after(1.0) { car.volts = "12.9V"; car.awake = true }
            car.carRequests().size > asked
        }
        b.run(150.0)
        assertEquals(1, b.files(".csv").size)
    }

    @Test fun `silent adapter does not delay the next drive`() {
        val car = Car(pace, volts = "12.4V")
        car.rpm = 0
        val b = bench(car, settings = EngineSettings(minFreeBytes = 0, engineOffMinutes = .02))
        pace.after(30.0) {
            assertEquals(1, b.files(".csv").size)
            car.mute = true
        }
        pace.after(60.0) { car.mute = false; car.volts = "14.2V"; car.rpm = 900 }
        pace.after(80.0) { assertTrue(b.recording) }
        b.run(81.0)
    }

    @Test fun `unreadable voltage is not a reason to ask the car`() {
        val car = Car(pace, volts = "?", awake = false)
        val b = bench(car)
        b.run(30.0)
        assertEquals(emptyList<String>(), car.carRequests())
        assertTrue(b.states.all { it.volts == null })
    }

    // ---- demo --------------------------------------------------------------------------------

    @Test fun `simulated opener records a labelled trip`() {
        val engine = Engine(temp.root, { SimulatedLink(pace::now, pace::pause) }, EngineSettings(minFreeBytes = 0), {}, pace, Storage())
        pace.after(200.0) { engine.stop() }
        engine.run()
        val csv = temp.root.listFiles().orEmpty().single { it.name.endsWith(".csv") }
        assertTrue(readJson(File(temp.root, csv.name.replace(".csv", ".json")))["adapter"].toString().contains("SIMULATED"))
        val lines = csv.readText().split("\r\n").dropLast(1).map { it.split(",") }
        assertTrue(lines.size > 1000)
        fun column(header: String) = lines.drop(1).mapNotNull { it[lines[0].indexOf(header)].toDoubleOrNull() }
        assertTrue(column("RPM").all { it in 600.0..5500.0 })
        assertTrue(column("MAP (kPa)").max() > 170) // The boost pull.
        assertTrue(column("ECT (°C)").last() > column("ECT (°C)").first() + 15) // The warm-up.
        assertTrue(column("TFT (°C)").all { it in 15.0..80.0 })
        assertEquals(0, column("VSS (km/h)").min().toInt())
    }
}
