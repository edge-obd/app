package com.edge.core

import java.io.File
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Made-up trips with known answers, and the real ones where this computer has them. */
class StudyTest {
    @get:Rule val temp = TemporaryFolder()

    private fun trip(columns: List<String>, rows: List<List<Double?>>, name: String = "Edge_USB_20261223T000000Z_0000000a"): File =
        temp.root.resolve("$name.csv").apply {
            writeText((listOf("Time (s)") + columns).joinToString(",", postfix = ",FRESHMASK (bits)\r\n") + rows.joinToString("") { row ->
                val mask = row.drop(1).foldIndexed(0) { i, all, v -> if (v != null) all or (1 shl i) else all }
                row.joinToString(",") { it?.toString() ?: "" } + ",$mask\r\n"
            })
        }

    private fun study(csv: File) = Study(csv, emptyMap(), Cars.EDGE)
    private fun Map<String, Any?>.list(key: String) = (this[key] as List<*>).map { @Suppress("UNCHECKED_CAST") (it as Map<String, Any?>) }
    private fun Any?.num() = toString().toDouble()

    @Test fun `reading faster for a while does not shift the average`() {
        // 10 s at 100, read each second. Then 10 s at 200, read ten times a second. The plain average would be 191.
        val rows = (0 until 10).map { listOf<Double?>(it.toDouble(), 1500.0, 0.0, 100.0) } + (0..100).map { listOf<Double?>(10 + it / 10.0, 1500.0, 0.0, 200.0) }
        val s = study(trip(listOf("RPM", "VSS (km/h)", "FRP (kPa)"), rows))
        val text = StringBuilder().also { s.writeVectors(it) }.lines()
        assertEquals(1, s.windows.size)
        assertEquals(150.0, text[1].split(",")[s.columns.indexOf("FRP|mean")].toDouble(), 4.0)
        assertEquals("low and high stay", listOf("100", "200"), listOf("low", "high").map { text[1].split(",")[s.columns.indexOf("FRP|$it")] })
        assertEquals("the jump is not averaged away", "100", text[1].split(",")[s.columns.indexOf("FRP|jump")])
    }

    @Test fun `finds the delay and the size of one reading following another`() {
        // The follower does half of what the leader does, 1.5 s later. Read 4 times a second.
        val lead = { t: Double -> 200 + 40 * sin(t * 1.1) + 25 * sin(t * .37) }
        val rows = (0..1200).map { val t = it / 4.0; listOf<Double?>(t, 2000.0, 60.0, lead(t), lead(t - 1.5) / 2) }
        val found = study(trip(listOf("RPM", "VSS (km/h)", "TCBP_DSD (kPa)", "TCBP (kPa)"), rows)).tags("x").list("relations").first { it["from"] == "TCBP_DSD" && it["during"] == "engine on" }
        assertEquals(1.0, found["match"].num(), .01)
        assertEquals(1.5, found["lag_s"].num(), .01)
        assertEquals(.5, found["gain"].num(), .02)
        assertTrue("without the delay it looks looser", found["match_without_lag"].num() < .6)
    }

    @Test fun `an old target is never compared with a new value`() {
        val rows = (0..200).map { val t = it / 2.0; listOf<Double?>(t, 2000.0, 60.0, if (it % 20 == 0) 0.0 else null, if (it % 20 == 10) 400.0 else null) }
        val s = study(trip(listOf("RPM", "VSS (km/h)", "SLIP_DSD (1/min)", "TC_SLIPACT (1/min)"), rows))
        assertTrue(s.columns.none { it.startsWith("SLIP_DSD>TC_SLIPACT|mean") })
        assertTrue(s.tags("x").list("events").none { it["what"].toString().startsWith("converter slips") })
    }

    @Test fun `each stretch is one condition, and what happens is tagged with its place`() {
        val rows = (0..480).map {
            val t = it / 4.0
            val (speed, map) = when { t < 30 -> 0.0 to 35.0; t < 60 -> 70.0 to 50.0; t < 66 -> 70 + (t - 60) * 5 to 180.0; else -> 100.0 to 50.0 }
            val rail = if (t in 61.0..64.0) 10000.0 else 15000.0
            listOf<Double?>(t, if (t < 2) 0.0 else 1800.0, speed, map, 60 + t / 2, 15000.0, rail, if (t > 62) 3.0 else 0.0)
        }
        val tags = study(trip(listOf("RPM", "VSS (km/h)", "MAP (kPa)", "ECT (°C)", "FRP_DSD (kPa)", "FRP (kPa)", "MISSES (count)"), rows)).tags("x")
        @Suppress("UNCHECKED_CAST") val lasts = tags["conditions_s"] as Map<String, Any?>
        assertEquals(28.0, lasts["idle"].num(), 1.0)
        assertEquals(6.0, lasts["pull"].num(), 1.0)
        assertTrue(lasts["cruise"].num() > 70)
        val events = tags.list("events")
        assertEquals(listOf("engine starts", "engine warm", "pull", "rail pressure below target", "misfire counted"), events.map { it["what"] })
        assertEquals(listOf("high_fuel", "low_fuel"), events[3]["places"])
        assertEquals("pull", (events[3]["around"] as Map<*, *>)["condition"])
        assertTrue(events.flatMap { it["places"] as List<*> }.all { it in PLACES })
    }

    @Test fun `every reading of every car has a place in the car`() {
        val headers = STANDARD.values.flatMap { s -> listOf(s.header) + s.parts.map { it.header } } + Cars.ALL.flatMap { it.own.values.map { own -> own.header } } + listOf("VBAT (V)")
        for (header in headers.filter { it.isNotEmpty() }) assertNotNull(header, placeOf(header))
        for (header in headers) placeOf(header)?.let { assertTrue(it, it in PLACES) }
        val names = headers.map(::bare) + DERIVED.map { it.name } + RELATED.filter { it.gap }.map { "${it.leader}>${it.follower}" }
        for (name in DERIVED.flatMap { it.from } + RELATED.flatMap { listOf(it.leader, it.follower) } + FACTS.map { it.reading }) assertTrue(name, name in names)
        for (place in DERIVED.map { it.place } + RELATED.map { it.place } + FACTS.flatMap { it.places }) assertTrue(place, place in PLACES)
    }

    @Test fun `a trip is studied once, again after a new version, and never changed`() {
        val csv = trip(listOf("RPM", "VSS (km/h)"), (0..100).map { listOf<Double?>(it / 4.0, 800.0, 0.0) })
        val before = csv.readBytes()
        val (tags, vectors) = studyTrip(csv)
        assertTrue(tags.isFile && vectors.isFile)
        vectors.writeText("kept")
        studyTrip(csv)
        assertEquals("kept", vectors.readText())
        tags.writeText(tags.readText().replace("\"study\": $STUDY", "\"study\": 0"))
        studyTrip(csv)
        assertTrue(vectors.readText().startsWith("start_s,end_s,condition,warm,RPM|mean"))
        assertTrue(csv.readBytes().contentEquals(before))
        assertTrue("not listed as trips", listOf(tags, vectors).none { Cars.TRIP_NAME.matches(it.name) })
    }

    @Test fun `short, empty and odd trips do no harm`() {
        for (rows in listOf(emptyList(), listOf(listOf<Double?>(0.0, 800.0, null)), listOf(listOf<Double?>(0.0, null, null), listOf<Double?>(9.0, null, null)))) {
            val s = study(trip(listOf("RPM", "VSS (km/h)"), rows))
            s.writeVectors(StringBuilder())
            assertEquals(emptyList<Any>(), s.tags("x")["relations"])
        }
        assertNull(Together().match)
    }
}
