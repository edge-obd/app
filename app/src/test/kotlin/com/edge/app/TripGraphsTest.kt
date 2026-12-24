package com.edge.app

import com.edge.core.Cars
import com.edge.core.simulatedTrip
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** SIMULATED trips only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripGraphsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun graphs(car: com.edge.core.CarProfile) = Graphs.ofTrip(Guides.of(car))

    private fun place(graphs: List<Graph>, title: String, trace: Int = 0) = graphs.takeWhile { it.title != title }.sumOf { it.traces.size } + trace

    @Test fun everyGraphOfEveryCarMovesInTheSimulatedTrip() {
        for (car in Cars.ALL) {
            val graphs = graphs(car)
            val samples = samplesOf(simulatedTrip(File(temp.root, "demo"), car, 300), car, graphs)
            assertEquals(car.name, 601, samples.size)
            for (graph in graphs) {
                val seen = samples.mapNotNull { it.values[place(graphs, graph.title)] }
                assertTrue("${car.name}: ${graph.title}", seen.size > 100 && seen.max() > seen.min())
            }
        }
    }

    @Test fun theyAreThoseOfTheReadingsPageAndAFewMore() {
        for (car in Cars.ALL) {
            val titles = graphs(car).map { it.title }
            assertEquals(Guides.of(car).graphs.map { it.title }, titles.take(Guides.of(car).graphs.size))
            assertEquals("none twice", titles.size, titles.toSet().size)
        }
        assertTrue(graphs(Cars.EDGE).map { it.title }.containsAll(listOf("Converter slip", "Voltage")))
    }

    @Test fun theGraphsShowWhatIsInTheFile() {
        val csv = simulatedTrip(File(temp.root, "demo"), Cars.EDGE, 300)
        val lines = csv.readLines()
        val coolant = lines[0].split(",").indexOf("ECT (°C)")
        val graphs = graphs(Cars.EDGE)
        val samples = samplesOf(csv, Cars.EDGE, graphs)
        for (at in listOf(0, 100, 250)) assertEquals(lines[1 + at * 2].split(",")[coolant].toDouble(), nearest(samples, at.toDouble())!!.values[place(graphs, "Temperatures")]!!, 0.0)
        assertTrue("the target of the boost comes along", samples.any { (it.values[place(graphs, "Boost", 1)] ?: 0.0) > 8 })
        assertTrue("and that of the slip", samples.any { it.values[place(graphs, "Converter slip", 1)] != null })
    }

    @Test fun theSimulatedTripCanBeAnalyzed() {
        val csv = simulatedTrip(File(temp.root, "demo"), Cars.EDGE)
        val trip = TripStore(csv.parentFile!!).list().single()
        assertEquals(480.0, trip.seconds!!, 0.0)
        assertNull("no made-up date", trip.startMillis)
        assertTrue(reportOf(csv).km > 5)
        assertTrue(momentsOf(csv, emptyList()).any { it.title == "Strong acceleration" })
    }

    @Test fun whatDidNotArriveIsAGap() {
        val csv = File(temp.newFolder(), "Edge_USB_20270101T000000Z_00000001.csv")
        csv.writeText("Time (s),RPM,ECT (°C),FRESHMASK (bits)\n" + (0..60).joinToString("\n") { if (it in 20..39) "$it,,,0" else "$it,900,80,3" } + "\n61,90")
        val graphs = graphs(Cars.EDGE)
        val samples = samplesOf(csv, Cars.EDGE, graphs)
        val coolant = place(graphs, "Temperatures")
        assertEquals(80.0, nearest(samples, 10.0)!!.values[coolant]!!, 0.0)
        assertNull(nearest(samples, 30.0)!!.values[coolant])
        assertNull("long after the end", nearest(samples, 90.0))
        assertEquals("the cut-off row is left out", 60.0, samples.last().at, 0.0)
    }

    @Test fun aLongTripStaysSmall() {
        val csv = simulatedTrip(File(temp.root, "demo"), Cars.EDGE, 600)
        val graphs = graphs(Cars.EDGE)
        val all = samplesOf(csv, Cars.EDGE, graphs)
        val few = samplesOf(csv, Cars.EDGE, graphs, most = 200)
        assertTrue(few.size in 100..200)
        assertEquals(all.last().at, few.last().at, 6.0)
        assertEquals(all.first { it.at == few[50].at }.values, few[50].values)
    }

    @Test fun thinnedLinesKeepTheirPeaksAndGaps() {
        val samples = (0 until 5000).map { History.Sample(it / 2.0, listOf(if (it == 3333) 99.0 else if (it in 1000..1003) null else it % 7.0, -1.0)) }
        val thin = thin(samples, 0..0)
        assertTrue(thin.size <= THIN * 5)
        assertTrue(thin.any { it.values[0] == 99.0 })
        assertTrue(thin.any { it.values[0] == null })
        assertEquals(samples.first(), thin.first())
        assertEquals(samples.last(), thin.last())
        assertEquals(thin.sortedBy { it.at }, thin)
        assertEquals("a short one is left as it is", 100, thin(samples.take(100), 0..1).size)
    }

    @Test fun theWindowIsMovedAndPulled() {
        val whole = Stretch(0.0, 480.0)
        assertEquals("nowhere to go", whole, dragged(Grip.ALL, whole, 50.0, 480.0))
        assertEquals(Stretch(100.0, 380.0), dragged(Grip.LEFT, whole, 100.0, 480.0))
        assertEquals(Stretch(0.0, 380.0), dragged(Grip.RIGHT, whole, -100.0, 480.0))
        val part = Stretch(100.0, 60.0)
        assertEquals(Stretch(130.0, 60.0), dragged(Grip.ALL, part, 30.0, 480.0))
        assertEquals("not before the start", Stretch(0.0, 60.0), dragged(Grip.ALL, part, -500.0, 480.0))
        assertEquals("not past the end", Stretch(420.0, 60.0), dragged(Grip.ALL, part, 900.0, 480.0))
        assertEquals("the other end stays", Stretch(150.0, 10.0), dragged(Grip.LEFT, part, 300.0, 480.0))
        assertEquals("never gone", Stretch(100.0, 10.0), dragged(Grip.RIGHT, part, -300.0, 480.0))
        assertEquals("up to the end", Stretch(100.0, 380.0), dragged(Grip.RIGHT, part, 900.0, 480.0))
        assertEquals("a trip of eight seconds is all there is", Stretch(0.0, 8.0), dragged(Grip.RIGHT, Stretch(0.0, 8.0), -5.0, 8.0))
        assertEquals("two hours", 120.0, shortest(7200.0), 0.0)
    }

    @Test fun aNarrowWindowCanStillBeHeld() {
        assertEquals(100f to 200f, frame(100f, 200f, 32f, 16f, 344f))
        assertEquals(94f to 126f, frame(109f, 111f, 32f, 16f, 344f))
        assertEquals("inside the bar", 16f to 48f, frame(16f, 18f, 32f, 16f, 344f))
        assertEquals("inside the bar", 312f to 344f, frame(342f, 344f, 32f, 16f, 344f))
        val narrow = 94f to 126f
        assertEquals(listOf(null, Grip.LEFT, Grip.LEFT, Grip.ALL, Grip.RIGHT, Grip.RIGHT, null), listOf(60f, 70f, 98f, 110f, 122f, 150f, 160f).map { gripAt(it, narrow, 30f) })
    }

    @Test fun theWindowFollowsTheMoment() {
        assertEquals("still inside", 100.0, windowFor(130.0, 100.0, 60.0, 480.0), 0.0)
        assertEquals("ran out of it", 146.0, windowFor(161.0, 100.0, 60.0, 480.0), 0.0)
        assertEquals("never before the start", 0.0, windowFor(5.0, 100.0, 60.0, 480.0), 0.0)
        assertEquals("nor past the end", 420.0, windowFor(479.0, 0.0, 60.0, 480.0), 0.0)
        assertEquals("the whole trip", 0.0, windowFor(300.0, 0.0, 480.0, 480.0), 0.0)
    }
}
