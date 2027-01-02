package com.edge.app

import com.edge.core.Cars
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The answer of the analysis on its way to the screen. The numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedbackTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val folder by lazy { File(context.cacheDir, "feedback-trips").apply { deleteRecursively(); mkdirs() } }

    @After fun clean() { folder.deleteRecursively(); File(context.filesDir, "feedback.json").delete(); Analysis.load(context) }

    @Test fun everythingInTheAnswerIsRead() {
        val said = feedbackOf(ANSWER)
        assertEquals(Say.LEARNING, said.say)
        assertEquals("7 of 20", "${said.judged} of ${said.needed}")
        assertEquals(setOf(Driving.IDLE, Driving.ROAD), said.expect.keys)
        assertEquals(-8.7, said.expect.getValue(Driving.IDLE).low, 0.0)
        val trip = said.trips.first()
        assertEquals(93, trip.inside)
        assertEquals("two stretches", listOf(true, false), trip.outside.map { it.high })
        assertEquals(516.0, trip.outside[0].from, 0.0)
        assertEquals(listOf(true, null), trip.parts.map { it.odd })
        assertNull("not enough trips to say what is usual", trip.parts[1].usual)
        assertNull("too short to judge", said.trips[1].gap)
        assertEquals(listOf(4.0, null), said.exam.map { it.from })
    }

    @Test fun aStrangeAnswerIsRefusedAndNeverACrash() {
        for (bad in listOf("", "[]", "null", "{}", "{\"format\":2}", ANSWER.dropLast(9), ANSWER.replace("[516,527,\"high\"]", "[516]"), " ".repeat(2_000_001))) assertThrows(IOException::class.java) { feedbackOf(bad) }
        val long = feedbackOf(ANSWER.replace("Like your other trips", "x\n".repeat(5000)))
        assertTrue(long.trips[0].title.length <= 80 && '\n' !in long.trips[0].title)
        assertEquals("a word this app does not know says nothing", Say.NONE, feedbackOf(ANSWER.replace("\"learning\",\"title\"", "\"alarm\",\"title\"")).say)
        assertTrue(feedbackOf("{\"format\":1}").trips.isEmpty())
    }

    @Test fun drivingIsToldApartLikeInTheAnalysis() {
        assertEquals(Driving.IDLE, Driving.of(750.0, 0.0))
        assertNull("revving while parked", Driving.of(2500.0, 0.0))
        assertNull("engine off", Driving.of(0.0, 0.0))
        assertEquals(Driving.TOWN, Driving.of(1500.0, 59.0))
        assertEquals(Driving.ROAD, Driving.of(1500.0, 60.0))
        assertNull(Driving.of(null, 60.0))
    }

    private fun trip(name: String, state: InCloud) {
        val id = "Edge_USB_20270115T1000${name}Z_0000000$name".take(34)
        File(folder, "$id.csv").writeText("Time (s),RPM\n0,800\n600,900\n")
        File(folder, "$id.json").writeText("{\"seconds\":600,\"rows\":2}")
        TripStore(folder).let { store -> store.markCloud(store.list().first { it.id == id }, "edge-2027-01-15-00000000000000$name", state) }
    }

    @Test fun itIsKeptOnThePhoneAndAskedAgainUntilTheNewestTripIsIn() {
        var code = 200
        var body = ANSWER
        val cloud = Cloud({ method, path, headers, _ ->
            assertEquals("GET /v1/feedback", "$method $path")
            assertTrue(headers.getValue("Authorization").startsWith("Bearer "))
            CloudAnswer(code, body.toByteArray())
        }, newCloudSecret())
        val store = TripStore(folder)
        assertTrue("nothing was sent, nothing to wait for", Analysis.fetch(context, cloud, store))
        trip("11", InCloud.SENT)
        assertTrue(Analysis.fetch(context, cloud, store))
        trip("22", InCloud.WAITING)
        assertTrue("one that was not sent is not waited for", Analysis.fetch(context, cloud, store))
        trip("33", InCloud.SENT)
        assertFalse("the newest is not in the answer yet", Analysis.fetch(context, cloud, store))

        Analysis.load(context)
        assertEquals("kept as a file", 2, Analysis.now!!.trips.size)
        body = "<html>"
        assertThrows(IOException::class.java) { Analysis.fetch(context, cloud, store) }
        code = 503
        assertThrows(IOException::class.java) { Analysis.fetch(context, cloud, store) }
        Analysis.load(context)
        assertEquals("a bad answer leaves the old one", 2, Analysis.now!!.trips.size)
        code = 404
        assertFalse(Analysis.fetch(context, cloud, store))
        assertNull("all trips were taken out of the cloud", Analysis.now)
        assertFalse(File(context.filesDir, "feedback.json").exists())
    }

    @Test fun onlyTheCarThatWasLearnedIsCovered() {
        assertTrue(Analysis.covers(Cars.EDGE))
        assertFalse(Analysis.covers(Cars.SAAB) || Analysis.covers(Cars.ANY))
    }

    companion object {
        val ANSWER = """{"format":1,"car":"edge","learning":true,"trips judged":7,"trips needed":20,"level":"learning","title":"Still learning your car: 7 of 20 trips",
            "text":"Fuel trim runs 1.6 points below what the model expects on your last 3 trips.","expect":{"idle":{"low":-8.7,"middle":-3.1,"high":2.5},"road":{"low":-9.8,"middle":1.4,"high":11.9}},
            "trips":[{"trip":"edge-2027-01-15-0000000000000011","minutes":17.5,"judged s":900,"inside %":93,"mean gap":-1.9,"outside":[[516,527,"high"],[620,658,"low"]],
            "parts":[{"name":"Air past the throttle","gap":2.6,"unit":"g/s","usual":0.45,"odd":true},{"name":"Engine heat","gap":2.2,"unit":"C","usual":null,"odd":null}],
            "level":"learning","title":"Like your other trips","text":"Your fuel trim was -2%. Expected for this drive: -10 to +11%."},
            {"trip":"edge-2027-01-15-0000000000000044","minutes":0.3,"judged s":19,"parts":[],"level":"none","title":"Too short to judge","text":""}],
            "exam":{"simulated":true,"healthy drives":8,"false alarms":1,"checks":35,"faults":[{"fault":"Vacuum leak","unit":"mm hole","noticed from":4,"seen":[]},{"fault":"Slipping converter","unit":"rpm","noticed from":null,"seen":[]}]}}"""
    }

    @Test fun chancesForThisCarAreReadAndNothingIsTrusted() {
        assertNull("an answer without them", feedbackOf(ANSWER).health)
        fun health(json: String) = feedbackOf("{\"format\":1,\"health\":$json}").health!!
        val said = health("""{"date":"2027-01-02","cylinder":{"number":2,"parts":[{"name":"Spark plug","percent":47.6}],"next":[{"name":"Cylinder 1","percent":30}],"text":"Too close to call."},"odds":{"HEAT":[{"name":"Thermostat","percent":60}],"SOMETHING":[{"name":"x","percent":1}]},"worn":{"TURBO":12,"WHEEL":50}}""")
        assertEquals(48, said.cylinder!!.parts.single().percent)
        assertEquals("Cylinder 1", said.cylinder!!.next.single().name)
        assertEquals(setOf(EcoTopic.HEAT), said.odds.keys)
        assertEquals(mapOf(WearPart.TURBO to 12), said.worn)
        val bad = health("""{"cylinder":{"parts":[{"name":"Coil","percent":140},{"name":"","percent":5},{"percent":5},"x"],"next":7},"odds":[],"worn":{"TURBO":-3}}""")
        assertTrue(bad.cylinder!!.parts.isEmpty() && bad.cylinder!!.next.isEmpty() && bad.odds.isEmpty() && bad.worn.isEmpty())
    }
}
