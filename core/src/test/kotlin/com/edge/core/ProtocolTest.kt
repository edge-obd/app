package com.edge.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What may be sent, and when. Simulated adapter and car. */
class ProtocolTest {
    private val pace = FakePace()
    private val car = Car(pace)

    private fun ready(): Adapter {
        val adapter = openAdapter(car.opener, pace)
        adapter.configure()
        return adapter
    }

    private val lead = Group(0.0, GROUPS[0].second, "01" + GROUPS[0].second.joinToString("") { it.substring(2) })

    @Test fun `anything else is refused and never reaches the adapter`() {
        val adapter = ready()
        car.seen.clear()
        val others = listOf(
            "04", "14FFFFFF", "2EDD0100", "31010203", "3101", "2F033E03", "10 03", "1101", "2701", "22F190", "ATMA",
            "ATPP0CSV68", "", "0", "01", "010c", "010C ", "010C\r04", "0C", "AT", "ati", "041", "4", "05", "08", "09", "0900", "09021", "0904", "0906", "090A", "ATZ", "ATSP0", "ATSH7DF", "STPX D:04,R:1", "STPX H:726,D:224027,R:1", "STPX D:2E4028FF,R:1", "ATSH000726", "2240271", "224029", "STP53",
            "06", "0604", "0606", "0610", "0611", "0614", "02", "0202", "020400", "020800", "021000", "021100", "022E00", "022F00", "020C01",
        )
        for (cmd in others) assertThrows(cmd, IllegalArgumentException::class.java) { adapter.exchange(cmd) }
        assertEquals(emptyList<String>(), car.seen)
    }

    @Test fun `the list holds only adapter setup, Mode 01, the fixed Mode 22 reads and reading trouble codes`() {
        val adapterOnly = setOf("ATI", "ATRV", "ATAT1", "STI", "ATSH726", "STCAFCP726,72E", "STCCFCP", "STCAFCP7E0,7E8", "ATCAF0", "ATCSM1", "ATCRA3B3", "ATD") + SETUP
        val long = FORD.keys.map { "STPX D:$it,R:1" } + listOf("224027", "224028", "STPX D:224027,R:1", "STPX D:224028,R:1") + PACKS
        for (cmd in ALLOWED) {
            assertTrue(cmd, cmd in adapterOnly || cmd in long || cmd in FORD || (cmd.length == 7 && cmd.endsWith("1") && cmd.dropLast(1) in FORD) || cmd in setOf("03", "07", "0A", "0902") || Regex("02[0-9A-F]{2}00|06[0-9A-F]{2}").matches(cmd) || Regex("01([0-9A-F]{2}){1,6}[1-4]?").matches(cmd))
        }
    }

    @Test fun `the Ford reads are exactly the ones the owner agreed to`() {
        val agreed = "22033E 220466 2203DC 221E14 221E12 220318 2203BC 220319 2203BB 220307 220548 220462 2203BD 22041F 2205FC 2203CA 221E1C 2203E8"
        // 220334, 2203B9, 22099F, 2203F3 and 2205BE were on the lists too. This car refused them on 2026-12-23.
        // 2026-12-23: "allow the phone to read as many as practical".
        val added = "220345 2205AC 2205AD 2205AE 2205AF 2203EC 221E35 221E1A 22031A 22031B 220316 220317 220338 220393 22099B 220378 220707 220580 22054B 22DD01 " +
            // The same day, from what FORScan reads: "see what other data we can gather".
            "221E19 220551 2205B3 22091A 22093C 22062A 221E0A 2216D3 2216D4 2203B1 2216D8 2216D7 " +
            // From owners' lists for related Fords.
            "221E16 2216DC 2216DD 220382 220388 22038A 22038B"
        assertEquals(agreed.split(" ") + added.split(" "), FORD.keys.toList())
        // Should all the spare spaces be lost too: what is left must not clear, reset or change anything.
        for (request in added.split(" ")) for (lost in 1..5) {
            val left = request.drop(lost).chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
            if (left.isEmpty()) continue
            assertFalse("$request can become ${request.drop(lost)}", left[0] in setOf(0x04, 0x08, 0x11, 0x14))
            assertFalse("$request can become ${request.drop(lost)}", left.size > 1 && left[0] in setOf(0x10, 0x27, 0x28, 0x2E, 0x2F, 0x31, 0x34, 0x35, 0x36, 0x37, 0x3B, 0x3D, 0x85))
        }
    }

    /** What is left of the chip's own commands after lost characters is no request, but for the address at the end of one. */
    @Test fun `the long commands leave nothing the adapter could send`() {
        val hex = Regex("[0-9A-F]{2,}")
        for (command in ALLOWED.filter { it.startsWith("ST") }) for (lost in 1 until command.length) {
            val left = command.drop(lost).trim()
            if (!hex.matches(left)) continue
            // 72 and 7E are answers and no requests, E8 is nothing. 2E writes, but a write of nothing is refused by every computer.
            assertTrue("$command can become $left", command.startsWith("STCAFCP") && left in setOf("72E", "2E", "7E8", "E8"))
        }
        assertEquals("three codes at once", emptySet<String>(), harmful("22" + PACK.joinToString("") { it.drop(2) }))
        // 27 and 28 without anything behind them: security access and communication control, which every computer refuses then.
        for (key in BATTERY.keys) assertTrue(key, harmful(key).all { it == "27" || it == "28" })
        for (car in Cars.ALL) if (car !== Cars.EDGE && car !== Cars.EDGE20) assertTrue(car.name, car.allowed.none { it.startsWith("ST") || it in BATTERY_REQUESTS || it == BODY })
    }

    @Test fun `the body computer is never asked an engine reading, nor the other way round`() {
        val adapter = ready()
        car.seen.clear()
        assertThrows(AdapterError::class.java) { adapter.exchange("224027") }
        assertEquals(emptyList<String>(), car.seen)
        adapter.exchange("ATSH726")
        car.seen.clear()
        for (request in listOf("0100", "010C", "03", "22033E")) assertThrows(request, AdapterError::class.java) { adapter.exchange(request) }
        assertEquals(emptyList<String>(), car.seen)
        assertTrue(adapter.recover())
        adapter.exchange("0100")
        assertThrows(AdapterError::class.java) { adapter.exchange("224028") }
    }

    /** The digit that ends the wait must not turn a remainder into anything it could not already be. */
    @Test fun `the count digit adds no new danger to a Ford read`() {
        val never = setOf(0x04, 0x08, 0x10, 0x11, 0x14, 0x27, 0x28, 0x2C, 0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x34, 0x35, 0x36, 0x37, 0x3B, 0x3D, 0x83, 0x85, 0x87)
        fun left(request: String) = (1 until request.length).map { request.drop(it).chunked(2).filter { b -> b.length == 2 } }.filter { it.isNotEmpty() && it[0].toInt(16) in never }.toSet()
        val quick = FORD.keys.filter { it + "1" in ALLOWED }
        for (key in quick) assertEquals(key, emptySet<List<String>>(), left(key + "1") - left(key))
        assertTrue("22031A1 can become 31A1", "22031A" !in quick && "220318" !in quick && "22DD01" !in quick)
        assertTrue("$quick", quick.containsAll(listOf("22033E", "220466", "221E14", "221E1C", "2205FC")))
    }

    @Test fun `an adapter that does not know the count digit still gives the Ford readings`() {
        val adapter = ready()
        car.garble = { if (it.length == 7 && it.startsWith("22")) "?\r\n>" else null }
        assertEquals(8, adapter.fordSupported().size)
        car.seen.clear()
        assertTrue(adapter.readFord("22033E")!! > 90)
        assertEquals(listOf("22033E"), car.carRequests())
        assertEquals(emptyList<String>(), car.broken)
    }

    /** Should all the spare spaces be lost too. Checked for every car, for what the owner agreed to on 2026-12-23. */
    @Test fun `no freeze frame or test result request can become a dangerous one`() {
        val new = Cars.ALL.flatMap { it.allowed }.filter { it.startsWith("02") || it.startsWith("06") }.toSet()
        assertEquals("freeze frame, tests of a four-cylinder, and what a V6 has besides", 19 + 23 + 8, new.size)
        // Clear, control, reset, session, security, write, routine, programming, by any of the standards.
        val never = setOf(0x04, 0x08, 0x10, 0x11, 0x14, 0x27, 0x28, 0x2E, 0x2F, 0x31, 0x34, 0x36, 0x37, 0x83, 0x85, 0x87)
        // These need more bytes than are left here before an engine computer does anything.
        val incomplete = setOf(0x30, 0x35, 0x3B, 0x3D)
        for (request in new) for (lost in 1 until request.length) {
            val left = request.drop(lost).chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
            if (left.isEmpty()) continue
            assertFalse("$request can become ${request.drop(lost)}", left[0] in never)
            assertFalse("$request can become ${request.drop(lost)}", left[0] in incomplete && left.size > 1)
        }
    }

    /** Allowed by the owner on 2026-12-27, to tell the type of the car from. Nothing else of Mode 09. */
    @Test fun `what the car is can be asked in one way only, and leaves nothing dangerous`() {
        for (car in Cars.ALL) {
            val older = car === Cars.SEBRING || car === Cars.RAV4 // Before CAN. Nothing in the table is that old.
            assertEquals(car.name, if (older) emptyList<String>() else listOf("0902"), car.allowed.filter { it.startsWith("09") })
        }
        // 90 is no service and 02 asks for a freeze frame without saying of what.
        assertEquals(listOf("902", "02", "2"), (1 until 4).map { "0902".drop(it) })
        assertEquals(emptySet<String>(), harmful("0902"))
    }

    @Test fun `every new engine is asked only what the standards define`() {
        val eco = Cars.ALL.filter { it.id.startsWith("eco") }
        assertEquals(9, eco.size)
        for (car in eco) {
            assertTrue(car.name, car.own.isEmpty() && !car.hasBattery && !car.tested && car.ecoBoost && car.allowed.none { it.startsWith("22") || it.startsWith("0104") })
            assertEquals(car.name, car.cylinders, car.cylinderMisfires.size)
            assertTrue(car.name, car.tests.containsAll(car.cylinderMisfires.keys) && "06A${car.cylinders + 2}" !in car.tests)
        }
        assertEquals(listOf(3, 3, 4, 4, 4, 4, 6, 6, 6), eco.map { it.cylinders })
        assertEquals("only the car we drove", listOf(Cars.EDGE), Cars.ALL.filter { it.tested })
        assertEquals(listOf(Cars.EDGE, Cars.EDGE20) + eco, Cars.ALL.filter { it.ecoBoost })
        assertTrue(Cars.ALL.last() === Cars.ANY)
        for (car in Cars.ALL) {
            assertTrue(car.name, Cars.byId(car.id) === car && Cars.ofFile("${car.filePrefix}_USB_20270101T000000Z_00000001.csv") === car)
            assertTrue(car.name, Cars.TRIP_NAME.matches("${car.filePrefix}_USB_20270101T000000Z_00000001.csv"))
        }
    }

    /** Only for the RAV4, and none that can become one of the services that write, clear, control or are Toyota's own (A0 to A5). */
    @Test fun `Toyota's own readings are a fixed list and leave nothing dangerous`() {
        val own = listOf("01B0", "01C0", "01E0", "01B4", "01BB", "01F7", "01F8", "01F9", "01FB", "01FC", "01FD", "01FE")
        val high = Cars.ALL.associateWith { car -> car.allowed.filter { it.startsWith("01") && it.length >= 4 && it.substring(2, 4).toInt(16) >= 0x80 }.map { it.take(4) }.toSet() }
        assertEquals(own.toSet(), high.getValue(Cars.RAV4))
        for ((car, asked) in high) if (car !== Cars.RAV4) assertEquals(car.name, emptySet<String>(), asked)
        // 1B, 1C, 1E and 1F are no service of the old standard. 01 and 41 to BB are a read without a subject or no request at all.
        val left = setOf(0x01, 0x1B, 0x1C, 0x1E, 0x1F, 0xB0, 0xC0, 0xE0, 0xB4, 0xBB, 0xF7, 0xF8, 0xF9, 0xFB, 0xFC, 0xFD, 0xFE, 0x41, 0xB1, 0x71, 0x81, 0x91, 0xC1, 0xD1, 0xE1)
        for (request in Cars.RAV4.allowed) if (request.take(4) in own) {
            assertTrue(request, request.length == 4 || request.length == 5 && request.endsWith("1"))
            for (lost in 1 until request.length) {
                val rest = request.drop(lost).chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
                if (rest.isNotEmpty()) assertTrue("$request can become ${request.drop(lost)}", rest[0] in left)
            }
        }
        assertTrue(Cars.RAV4.allowed.none { it.startsWith("21") || it.startsWith("13") || it.startsWith("01A") })
    }

    /**
     * What can be left of a group. In the later standard "clear codes" is 14 with three more bytes, and in the older one 04.
     * Only 0104, engine load, can leave 04: it is asked of the Edge and the Sebring, and of no car we have not driven.
     */
    @Test fun `no group can become clear codes, except through 0104`() {
        for (car in Cars.ALL) for (request in car.allowed) if (request.startsWith("01")) for (lost in 1 until request.length) {
            val left = request.drop(lost).chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
            if (left.isEmpty()) continue
            assertFalse("${car.name}: $request can become ${request.drop(lost)}", left[0] == 0x14 && left.size > 3)
            if (left[0] == 0x04) assertTrue("${car.name}: $request", "04" in request.drop(2).chunked(2) && car in setOf(Cars.EDGE, Cars.SEBRING))
        }
    }

    /** Real answers of other makes, from public logs: engine computers do not all answer from 10. */
    @Test fun `answers of other cars`() {
        fun read(connection: String, vararg lines: String) = Cars.ANY.ways.first { connection in it.setup }.wire.payload(lines.toList(), 0).toList()
        assertEquals(listOf(0x41, 0x34, 0x7B, 0xD1, 0x7F, 0xCC), read("ATTP3", "48 6B 09 41 34 7B D1 7F CC C8"))
        assertEquals(listOf(0x41, 0, 0xBE, 0x1F, 0xB8, 0x11), read("ATTP3", "48 6B 13 41 00 BE 1F B8 11 AD"))
        assertEquals(listOf(0x41, 0x0C, 0x1F, 0x40), read("ATTP3", "48 6B 11 41 0C 1F 40 70"))
        assertEquals(listOf(0x41, 0x0C, 8, 0x3C), read("ATTP5", "84 F1 10 41 0C 08 3C 16"))
        assertEquals("the transmission is not taken for the engine", listOf(0x41, 0, 0xBE, 0x3E, 0xB8, 0x11), read("ATTP2", "48 6B 18 41 00 80 10 80 00 C0", "48 6B 10 41 00 BE 3E B8 11 FA"))
        assertEquals(emptyList<Int>(), read("ATTP2", "48 6B 18 41 00 80 10 80 00 C0"))
        assertEquals("no header, though the sum fits", emptyList<Int>(), read("ATTP3", "4101000765AE"))
        assertEquals("made up from the standard", listOf(0x41, 0x0C, 0x1A, 0xF8), read("ATTP1", "41 6B 10 41 0C 1A F8 3D"))
        assertEquals(listOf(0x41, 0x0C, 0x0A, 0x3B), read("ATTP7", "18 DA F1 11 04 41 0C 0A 3B"))
        assertEquals(listOf(0x41, 0x0C, 0x0A, 0x3B), read("ATTP6", "7EA 04 41 0C 11 11", "7E8 04 41 0C 0A 3B"))
        for (word in listOf("BUS BUSY", "FB ERROR", "BUS INIT: BUS BUSY", "BUS INIT: ...ERROR", "NO DATA", "CAN ERROR")) assertTrue(word, Cars.ANY.ways[4].wire.nobody(listOf(word)))
        assertFalse("asked too early is not nobody", Cars.ANY.ways[4].wire.nobody(listOf("BUS INIT: STOPPED")))
    }

    /** Some cars, mostly diesels, use another scale for a few readings and say so. */
    @Test fun `a reading with another scale is left out`() {
        for ((top, gone) in listOf("00000000" to emptySet(), "02000000" to setOf("0144"), "00000028" to setOf("010B"))) {
            val pace = FakePace()
            val link = object : SerialLink {
                var reply = ""
                override fun write(bytes: ByteArray) {
                    val said = String(bytes, Charsets.US_ASCII).trim()
                    reply = (when (said) { "ATI" -> "ELM327 v1.3a"; "ATRV" -> "14.1V"; "0100" -> "7E8064100003A0001"; "0120" -> "7E8064120000000 01".replace(" ", ""); "0140" -> "7E8064140" + "10020000"; "014F" -> "7E806414F$top"; else -> if (said.startsWith("AT")) "OK" else "NO DATA" }) + "\r\n>"
                }
                override fun read(timeoutMs: Int): ByteArray { if (reply.isEmpty()) pace.moveTo(pace.now() + timeoutMs / 1000.0); return reply.toByteArray(Charsets.US_ASCII).also { reply = "" } }
                override fun discardInput() { reply = "" }
                override fun close() {}
            }
            val adapter = Adapter(link, pace, Cars.ANY)
            adapter.identify(); adapter.configure()
            val all = setOf("010B", "010C", "010D", "010F", "0144")
            assertEquals(top, all - gone, adapter.supported().toSet())
        }
    }

    /** Layout and examples from public descriptions of SAE J1979. */
    @Test fun `test results are taken apart and judged`() {
        val one = intArrayOf(0x46, 0x21, 0x81, 0x20, 0, 74, 0, 0, 1, 0)
        val catalyst = testsOf(one, 0x21)!!.single()
        assertEquals(TestResult(0x21, 0x81, 0x20, 74, 0, 256), catalyst)
        assertEquals(.289, catalyst.shown(catalyst.value), .001)
        assertEquals(1.0, catalyst.shown(catalyst.high), 0.0)
        assertTrue(catalyst.passed!! && !catalyst.hasLow && catalyst.hasHigh)
        assertEquals("sent twice, counted once", 1, testsOf(one + one.drop(1), 0x21)!!.size)
        assertNull("another test", testsOf(one, 0x22))
        assertNull("not whole", testsOf(one.copyOf(9), 0x21))
        assertNull("one byte too many", testsOf(one + 0, 0x21))
        assertNull("mixed", testsOf(one + intArrayOf(0x22, 0x81, 0x20, 0, 1, 0, 0, 1, 0), 0x21))
        assertEquals("zeros are not a pass", null, TestResult(0x21, 0x81, 0x20, 0, 0, 0).passed)
        assertEquals(false, TestResult(0x21, 0x81, 0x20, 257, 0, 256).passed)
        val vacuum = TestResult(0x3A, 0x80, 0xFE, 0xE000, 0x8000, 0xF000) // -8192, no lower limit, at most -4096, in quarters of a Pa.
        assertEquals(-2048.0, vacuum.shown(vacuum.value), 0.0)
        assertTrue(vacuum.passed!! && !vacuum.hasLow && vacuum.hasHigh)
        assertEquals(false, vacuum.copy(value = 5).passed)
        assertFalse(TestResult(0xA2, 0x0C, 0x24, 3, 0, 0xFFFF).hasHigh)
        assertNull("an unknown unit is not guessed", TestResult(1, 1, 0x7E, 1, 0, 9).unitName)
    }

    /** Bits as in SAE J1979, from public descriptions. */
    @Test fun `the car's own checks`() {
        assertEquals(mapOf("Misfire" to true, "Fuel system" to true, "Components" to true), checksOf(intArrayOf(0, 7, 0, 0)))
        assertEquals(mapOf("Misfire" to false, "Catalyst" to true, "Fuel vapor leaks" to false), checksOf(intArrayOf(0x81, 0x11, 5, 4)))
        assertEquals("a bit without a clear meaning is left out", emptyMap<String, Boolean>(), checksOf(intArrayOf(0, 0, 0x10, 0x10)))
        assertEquals("a diesel", null, checksOf(intArrayOf(0, 0x0F, 5, 4)))
    }

    @Test fun `there is one transmit site in the source`() {
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.map { it.readText() }.toList()
        assertTrue("Run from the core folder", sources.size >= 6)
        assertEquals(1, sources.sumOf { it.split("link.write(").size - 1 })
        assertEquals(1, sources.sumOf { it.split("opener.open(").size - 1 }) // Every link ends up inside an Adapter.
    }

    @Test fun `nothing goes to the car before the whole setup is accepted`() {
        val adapter = openAdapter(car.opener, pace)
        assertThrows(AdapterError::class.java) { adapter.exchange("0100") }
        assertThrows(AdapterError::class.java) { adapter.readFord("22033E") }
        car.garble = { if (it == "ATH1") "?\r\n>" else null }
        assertThrows(AdapterError::class.java) { adapter.configure() }
        assertThrows(AdapterError::class.java) { adapter.exchange("0100") }
        assertEquals(emptyList<String>(), car.carRequests())
    }

    @Test fun `every kind of bad reply closes the way to the car until the setup is repeated`() {
        val bad = listOf(
            "?\r\n>", "STOPPED\r\n>", ">", "CAN ERROR\r\n>", "BUFFER FULL\r\n>", "7E8037F0178\r\n>",
            "7E8037F2231\r\n>", // A "no" to some other request.
            "7E804410D5A\r\n>", // The answer to some other request.
            "7E8101041\r\n>", "410C0E10\r\n>", "010C\r\n410C0E10\r\n>",
            "7E8", "", // No prompt: too late or cut off.
        )
        for (reply in bad) {
            val adapter = ready()
            car.garble = { if (it.startsWith("01")) reply else null }
            try {
                assertEquals(reply, emptyMap<String, Double>(), adapter.readGroup(lead))
            } catch (e: AdapterError) {
                assertFalse(reply, reply.endsWith(">"))
            }
            car.garble = { null }
            assertFalse(reply, adapter.ready)
            val sent = car.seen.size
            assertThrows(reply, AdapterError::class.java) { adapter.readGroup(lead) }
            assertThrows(reply, AdapterError::class.java) { adapter.exchange("ATRV") }
            assertEquals(reply, sent, car.seen.size)
            assertTrue(reply, adapter.recover())
            assertEquals(listOf("ATI") + SETUP, car.seen.drop(sent))
            assertEquals(5, adapter.readGroup(lead).size)
        }
        assertEquals(emptyList<String>(), car.broken)
    }

    @Test fun `a readable no is not a missed reply`() {
        for (reply in listOf("NO DATA\r\n>", "7E8037F0112\r\n>", "7E8 03 7F 01 31 AA AA AA AA\r\n>", "7E8037F0178\r\n7E8037F0131\r\n>")) {
            val adapter = ready()
            car.garble = { if (it.startsWith("01")) reply else null }
            assertEquals(reply, emptyMap<String, Double>(), adapter.readGroup(lead))
            assertTrue(reply, adapter.ready)
            car.garble = { null }
        }
    }

    @Test fun `a value that comes with a complaint is thrown away and the adapter must be set up again`() {
        val adapter = ready()
        car.garble = { "7E804410C0E10\r\nSTOPPED\r\n>" }
        assertEquals(emptyMap<String, Double>(), adapter.readGroup(Group(0.0, listOf("010C"), "010C")))
        assertFalse(adapter.ready)
    }

    @Test fun `an adapter that restarted by itself is set up again before the next request`() {
        for (banner in listOf("\r\n\r\nELM327 v1.3a\r\n\r\n>", "\r\nLV RESET\r\n>", ">", "ELM")) {
            val adapter = ready()
            assertEquals(5, adapter.readGroup(lead).size)
            car.say(banner)
            car.seen.clear()
            assertThrows(banner, AdapterError::class.java) { adapter.readGroup(lead) }
            assertThrows(banner, AdapterError::class.java) { adapter.readFord("22033E") }
            assertEquals("nothing at all was sent", emptyList<String>(), car.seen)
            assertTrue(adapter.recover())
            assertEquals(5, adapter.readGroup(lead).size)
        }
        assertEquals(emptyList<String>(), car.broken)
    }

    @Test fun `text after the prompt means the replies are out of step`() {
        val adapter = ready()
        car.garble = { "7E804410C0E10\r\n>7E804410C0E10\r\n>" }
        adapter.readGroup(Group(0.0, listOf("010C"), "010C"))
        assertFalse(adapter.ready)
    }

    @Test fun `failed recovery still sends nothing to the car`() {
        val adapter = ready()
        car.mute = true
        car.seen.clear()
        assertThrows(AdapterError::class.java) { adapter.readGroup(lead) }
        assertFalse(adapter.recover())
        assertThrows(AdapterError::class.java) { adapter.readFord("22033E") }
        assertEquals(setOf(lead.command, "ATI"), car.seen.toSet())
        assertEquals(1, car.carRequests().size)
    }

    @Test fun `a late answer to ATI is not taken for the next one`() {
        val adapter = ready()
        car.hold = "ATI" to 1.5 // Comes just after the adapter was asked again.
        assertTrue(adapter.recover())
        assertEquals(5, adapter.readGroup(lead).size)
        assertEquals(emptyList<String>(), car.broken)
    }

    @Test fun `sensors and plan of the simulated car`() {
        val adapter = ready()
        val keys = adapter.supported()
        assertEquals(SIGNALS.keys - setOf("0170", "016D", "015C", "0162"), keys.toSet())
        val groups = adapter.plan(keys)
        assertEquals(5, groups.size) // Boost control and rail target are not answered, so not planned.
        assertTrue(groups[0].command!!.startsWith(lead.command!!)) // A reply count may follow.
        assertEquals(listOf("22033E", "220466", "2203DC", "221E14", "220318", "2205FC", "221E1C", "2203E8"), adapter.fordSupported())
    }

    @Test fun `an adapter that refuses grouped requests is read one at a time`() {
        val adapter = ready()
        car.garble = { if (it.startsWith("01") && it.length > 5) "?\r\n>" else null }
        val groups = adapter.plan(listOf("010C", "0104", "0105"))
        assertEquals(listOf(null, "0105"), groups.map { it.command?.take(4) })
        assertEquals(setOf("010C", "0104"), adapter.readGroup(groups[0]).keys)
        assertEquals(emptyList<String>(), car.broken)
    }

    @Test fun `numbers are written as Python writes them`() {
        assertEquals(listOf("900.0", "-5.5", "0.0", "0.0001", "1.234", "363380.0"), listOf(900.0, -5.5, 0.0, 1e-4, 1.234, 363380.0).map { numberText(it) })
        assertEquals("90", cell("010B", 90.0))
        assertEquals("90.0", cell("0142", 90.0))
        assertEquals(2.0, rounded(2.5, 0), 0.0) // Ties go to the even digit.
        assertEquals(2.67, rounded(2.675, 2), 0.0) // The double is a little under 2.675.
    }

    @Test fun `JSON comes back as it was and damage is noticed`() {
        val value = linkedMapOf<String, Any?>("a" to "5° \"x\"\n\\", "b" to listOf(1L, 2.5, true, null), "c" to emptyList<Any?>())
        val text = toJson(value)
        assertEquals("{\n \"a\": \"5\\u00b0 \\\"x\\\"\\n\\\\\",\n \"b\": [\n  1,\n  2.5,\n  true,\n  null\n ],\n \"c\": []\n}", text)
        assertEquals(text, toJson(parseJson(text)))
        assertNull(parseJson(" null "))
        for (bad in listOf("", "{", "{\"a\": tr", "[1,]", "{} x", "\u0000\u0000", "\"\\u12", "[".repeat(5000))) {
            assertThrows(bad.take(20), IllegalArgumentException::class.java) { parseJson(bad) }
        }
    }
}
