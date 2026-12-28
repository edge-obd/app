package com.edge.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val YEAR_LETTERS = "ABCDEFGHJKLMNPRSTVWXY"

/** The check digit, written out here a second time and not taken from CarType.kt. */
private fun digitOf(number: String): Char {
    val worth = mapOf(1 to "AJ1", 2 to "BKS2", 3 to "CLT3", 4 to "DMU4", 5 to "ENV5", 6 to "FW6", 7 to "GPX7", 8 to "HY8", 9 to "RZ9", 0 to "0")
    val weights = listOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)
    val rest = number.withIndex().sumOf { (at, c) -> weights[at] * worth.entries.first { c in it.value }.key } % 11
    return if (rest == 10) 'X' else '0' + rest
}

/** MADE UP while the test runs, and of no real car: what tells one car from another is all zeros. Never written down anywhere. */
internal fun madeUpNumber(start: String, seventh: Char, engine: Char, year: Int): String {
    val open = start + seventh + engine + "0" + YEAR_LETTERS[year - 2010] + "0".repeat(7)
    return open.replaceRange(8, 9, digitOf(open).toString())
}

/** One line of the table, taken apart. */
private class Kind(val car: CarProfile, val name: String, val start: String, val engine: Char, val years: IntRange, val sevenths: String)

private val KINDS = CAR_TABLE.trim().lines().flatMap { line ->
    val (id, name, keys) = line.split('|')
    keys.split(' ').map { key -> key.split('-').let { Kind(Cars.byId(id), name, it[0], it[1][0], 2000 + it[2].toInt()..2000 + it[3].toInt(), it.getOrElse(4) { "" }) } }
}

private fun numberOf(kind: Kind, year: Int = kind.years.first) = madeUpNumber(kind.start, kind.sevenths.firstOrNull() ?: 'A', kind.engine, year)

/** A made-up number that the table takes for this car. */
internal fun madeUpNumber(car: CarProfile): String = numberOf(KINDS.first { it.car === car })

/** The table of cars, and the question to the car. Simulated car and adapter, made-up numbers. */
class CarTypeTest {
    @get:Rule val temp = TemporaryFolder()
    private val pace = FakePace()
    private val car = Car(pace)

    // ---- the table ---------------------------------------------------------------------------

    @Test fun `every kind of car in the table is found, and only once`() {
        val eco = Cars.ALL.filter { it.ecoBoost }
        assertEquals("each engine is there", eco.toSet(), KINDS.map { it.car }.toSet() - Cars.ANY)
        for (kind in KINDS) for (year in kind.years) {
            val found = CarType.find(numberOf(kind, year))
            assertEquals("${kind.start} ${kind.engine} $year", FoundCar(kind.car, "$year ${kind.name}"), found)
            val others = KINDS.count { it.start == kind.start && it.engine == kind.engine && year in it.years && (it.sevenths.isEmpty() || kind.sevenths.isEmpty() || it.sevenths.any { c -> c in kind.sevenths }) }
            assertEquals("${kind.start} ${kind.engine} $year is there more than once", 1, others)
        }
        println("${KINDS.size} patterns, ${KINDS.map { it.name }.toSet().size} models with an engine")
    }

    @Test fun `the table holds no number of a car and keeps to its form`() {
        for (line in CAR_TABLE.trim().lines()) {
            assertTrue(line, Regex("[a-z0-9]+\\|(Ford|Lincoln) [A-Za-z0-9 /&.-]+\\|[^|]+").matches(line))
            assertTrue(line, line.substringBefore('|') in Cars.ALL.map { it.id })
            for (key in line.substringAfterLast('|').split(' ')) assertTrue(key, Regex("[A-HJ-NPR-Z0-9]{6}-[A-HJ-NPR-Z0-9]-[12][0-9]-[12][0-9](-[A-HJ-NPR-Z0-9]+)?").matches(key))
        }
        assertFalse(Regex("[A-HJ-NPR-Z0-9]{17}").containsMatchIn(CAR_TABLE))
    }

    @Test fun `the years of the Edge get the right profile`() {
        val edges = KINDS.filter { it.name == "Ford Edge 2.0L EcoBoost" }
        fun of(year: Int) = edges.filter { year in it.years }.map { it.car }.toSet()
        assertEquals(setOf(Cars.EDGE), of(2017))
        for (year in listOf(2016, 2018)) assertEquals("$year", setOf(Cars.EDGE20), of(year))
        for (year in 2019..2023) assertEquals("$year", setOf(Cars.ECO20), of(year))
        assertTrue("without a turbo it is any other car", KINDS.filter { it.name == "Ford Edge 3.5L" }.let { all -> all.isNotEmpty() && all.all { it.car === Cars.ANY } })
        assertTrue(KINDS.filter { it.car === Cars.ANY }.none { "EcoBoost" in it.name } && KINDS.filter { it.car !== Cars.ANY }.all { it.name.endsWith("EcoBoost") })
    }

    @Test fun `anything that is not a genuine number of a known car is nothing`() {
        val good = madeUpNumber(Cars.EDGE)
        assertEquals(Cars.EDGE, CarType.find(good)?.car)
        for (digit in "0123456789X") if (digit != good[8]) assertNull("wrong check digit", CarType.find(good.replaceRange(8, 9, digit.toString())))
        for (wrong in listOf("", good.dropLast(1), good.drop(1), good + "0", good.lowercase(), " " + good.drop(1), good.dropLast(1) + "O", good.dropLast(1) + "I", good.dropLast(1) + "Q", good.dropLast(1) + "\u0000"))
            assertNull("${wrong.length} places", CarType.find(wrong))
        // One place changed is noticed, but for letters and digits that count the same.
        for (at in 10 until 17) assertFalse("place ${at + 1}", CarType.genuine(good.replaceRange(at, at + 1, "5")))
        // Genuine, and of a car nobody put into the table.
        val stranger = madeUpNumber("ZZZZZZ", 'A', 'A', 2017)
        assertTrue(CarType.genuine(stranger))
        assertNull(CarType.find(stranger))
        // Before 2010 the letters for the year meant others, and place 7 was a digit.
        val old = good.replaceRange(6, 7, "4").let { it.replaceRange(8, 9, digitOf(it).toString()) }
        assertTrue(CarType.genuine(old))
        assertNull(CarType.find(old))
        assertEquals("seventeen ones, the well-known example", '1', CarType.checkDigit("1".repeat(17)))
    }

    @Test fun `only a whole answer counts`() {
        val good = madeUpNumber(Cars.ECO15)
        val data = intArrayOf(0x49, 2, 1) + good.map { it.code }.toIntArray()
        assertEquals(good, numberOf(data))
        assertNull(numberOf(data.copyOf(19)))
        assertNull(numberOf(data + 0))
        assertNull(numberOf(IntArray(0)))
        assertNull("another request", numberOf(data.clone().also { it[1] = 4 }))
        assertEquals("a computer that was never told its number", "", numberOf(intArrayOf(0x49, 2, 1) + IntArray(17) { 0xFF }))
    }

    // ---- asking the car ----------------------------------------------------------------------

    private fun lines(number: String) = frames(intArrayOf(0x49, 2, 1) + number.map { it.code }.toIntArray())

    private fun bench(chosen: CarProfile, readType: Boolean = true) = Bench(temp.root, car, EngineSettings(minFreeBytes = 0, engineOffMinutes = .05, car = chosen, readType = readType))

    /** What must hold for every trip here: the usual rule after trouble, and no trace of a number. */
    private fun check(b: Bench, vararg numbers: String) {
        assertEquals("sent while out of step", emptyList<String>(), car.broken)
        assertTrue(car.seen.filter { it.startsWith("09") }.all { it == "0902" })
        for (number in numbers) for (form in listOf(number, number.reversed(), number.map { "%02X".format(it.code) }.joinToString(""), number.takeLast(8))) {
            assertTrue("in a file", temp.root.walk().filter { it.isFile }.none { form in it.readText() || form in it.name })
            assertTrue("in what the screen gets", b.states.none { form in it.toString() })
        }
    }

    private fun Bench.trip() = files(".csv").single().name.substringBefore("_USB_")
    private val Bench.last get() = states.last { it.phase == Phase.RECORDING }

    @Test fun `the car says what it is and the trip gets its name from that`() {
        val number = madeUpNumber(Cars.ECO27)
        car.number = { lines(number) }
        val b = bench(Cars.EDGE)
        b.run(20.0)
        assertEquals("Eco27", b.trip())
        assertEquals("eco27", b.info()["car"])
        assertTrue(b.last.car === Cars.ECO27 && !b.last.typeUnknown)
        assertEquals(CarType.find(number)!!.name, b.last.foundName)
        assertTrue("from connecting on", b.states.filter { it.phase == Phase.CONNECTING }.all { it.car != null })
        assertEquals("twice the same, and not again", 2, car.seen.count { it == "0902" })
        assertTrue("none of Ford's own readings after that", car.seen.none { it.startsWith("22") })
        assertTrue(b.rows().size > 20)
        check(b, number)
    }

    @Test fun `the car that was chosen needs no second connection`() {
        car.number = { lines(madeUpNumber(Cars.EDGE)) }
        val b = bench(Cars.EDGE)
        b.run(20.0)
        assertEquals("Edge", b.trip())
        assertTrue(b.last.car === Cars.EDGE && b.last.foundName!!.startsWith("2017 "))
        val asked = car.seen.lastIndexOf("0902")
        assertEquals("set up once", 1, car.seen.take(asked).count { it == SETUP.last() })
        assertTrue("and goes on at once", "ATI" !in car.seen.drop(asked + 1).take(4))
        check(b, madeUpNumber(Cars.EDGE))

        val other = Car(FakePace())
        val plain = Bench(temp.newFolder("plain"), other, EngineSettings(minFreeBytes = 0, car = Cars.EDGE))
        plain.run(20.0)
        assertTrue("not asked unless told to", other.seen.none { it.startsWith("09") })
        assertTrue(plain.last.run { this.car === Cars.EDGE && foundName == null && !typeUnknown })
    }

    @Test fun `no answer, a damaged one or two different ones never prevent a recording`() {
        val one = madeUpNumber(Cars.ECO27)
        val two = madeUpNumber(Cars.ECO35)
        val wrong = one.replaceRange(8, 9, if (one[8] == '1') "2" else "1")
        var asked = 0
        val answers = mapOf<String, () -> List<String>>(
            "silent" to { listOf("NO DATA") }, "refused" to { listOf("7E8037F0911") }, "not known to the adapter" to { listOf("?") },
            "a frame is missing" to { lines(one).dropLast(1) }, "characters are missing" to { lines(one).let { listOf(it[0].dropLast(3)) + it.drop(1) } },
            "cut off by an error" to { lines(one) + "CAN ERROR" }, "two different ones" to { lines(if (asked++ % 2 == 0) one else two) }, "wrong check digit" to { lines(wrong) },
        )
        for ((what, answer) in answers) {
            val pace = FakePace()
            val car = Car(pace)
            car.number = answer
            val folder = temp.newFolder()
            val b = Bench(folder, car, EngineSettings(minFreeBytes = 0, car = Cars.ECO15, readType = true))
            b.run(30.0)
            assertEquals(what, "Eco15", b.trip())
            assertTrue(what, b.last.run { this.car === Cars.ECO15 && typeUnknown && foundName == null })
            assertTrue(what, b.rows().size > 20)
            assertEquals("$what: sent while out of step", emptyList<String>(), car.broken)
            assertTrue(what, car.seen.count { it == "0902" } in 1..6)
            for (number in listOf(one, two, wrong)) assertTrue(what, folder.walk().filter { it.isFile }.none { number in it.readText() } && b.states.none { number in it.toString() })
        }
    }

    @Test fun `the adapter that falls silent at the question is set up again first`() {
        car.number = { lines(madeUpNumber(Cars.ECO16)) }
        car.hold = "0902" to 4.0
        val b = bench(Cars.ANY)
        b.run(40.0)
        assertTrue(b.trip() in setOf("Eco16", "Car"))
        check(b, madeUpNumber(Cars.ECO16))
    }

    @Test fun `a genuine number that is not in the table means some other car`() {
        val stranger = madeUpNumber("ZZZZZZ", 'A', 'A', 2017)
        car.number = { lines(stranger) }
        val b = bench(Cars.EDGE)
        b.run(40.0)
        assertEquals("Car", b.trip())
        assertTrue(b.last.run { this.car === Cars.ANY && typeUnknown && foundName == null })
        check(b, stranger)

        val other = Car(FakePace())
        other.number = { lines(stranger) }
        val saab = Bench(temp.newFolder("saab"), other, EngineSettings(minFreeBytes = 0, car = Cars.SAAB, readType = true))
        saab.run(20.0)
        assertEquals("the owner's word stands for a car that is no EcoBoost", "Saab93", saab.trip())
        assertTrue(saab.last.typeUnknown)
    }

    /** Found on a new phone, where the profile chosen is that of any other car. */
    @Test fun `what the car said stays when a later trip gets no answer, until it says something else`() {
        val first = madeUpNumber(Cars.ECO20)
        val other = madeUpNumber(Cars.ECO35)
        car.number = { lines(first) }
        val b = bench(Cars.ANY)
        val seen = ArrayList<LiveState>()
        fun stop(at: Double) = pace.after(at) { seen.add(b.last); car.volts = "12.4V"; car.rpm = 0 }
        fun go(at: Double, answer: () -> List<String>) = pace.after(at) { car.number = answer; car.volts = "14.2V"; car.rpm = 900 }
        stop(20.0)
        go(100.0) { listOf("NO DATA") }
        stop(130.0)
        go(200.0) { listOf("?") }
        stop(240.0)
        go(300.0) { lines(other) }
        b.run(330.0)
        seen.add(b.last)
        assertEquals(listOf("Eco20", "Eco20", "Eco20", "Eco35"), b.files(".csv").sortedBy { b.info(it)["start_utc"].toString().toDouble() }.map { it.name.substringBefore("_USB_") })
        assertEquals(listOf(Cars.ECO20, Cars.ECO20, Cars.ECO20, Cars.ECO35), seen.map { it.car })
        assertEquals(List(3) { CarType.find(first)!!.name } + CarType.find(other)!!.name, seen.map { it.foundName })
        assertTrue("the owner is not asked again", b.states.none { it.typeUnknown })
        check(b, first, other)
    }

    @Test fun `the demo is not asked what it is`() {
        val pace = FakePace()
        val b = Bench(File(temp.root, "demo"), { SimulatedLink(pace::now, pace::pause, Cars.ECO35, touring = true) }, pace, EngineSettings(minFreeBytes = 0, car = Cars.ECO35))
        b.run(30.0)
        assertTrue(b.last.run { car === Cars.ECO35 && foundName == null && !typeUnknown })
        assertTrue("fuel trims of both banks and six cylinders", b.last.sensors.map { it.header }.containsAll(listOf("STFT2 (%)", "LTFT2 (%)", "MISSES_CYL6 (count)")))
    }
}
