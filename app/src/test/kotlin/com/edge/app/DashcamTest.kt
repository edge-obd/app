package com.edge.app

import android.content.Intent
import android.net.Uri
import com.edge.core.LiveState
import com.edge.core.Phase
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The rules of the dashcam. SIMULATED: no camera here, the files are empty of video. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DashcamTest {
    @get:Rule val temp = TemporaryFolder()
    private var clock = 1_000_000_000_000L
    private var free = Long.MAX_VALUE
    private val store by lazy { FilmStore(temp.newFolder()) { free } }

    private fun film(from: Double, to: Double, kept: Kept = Kept.NO, trip: String = TRIP, bytes: Int = 100): Film {
        val made = store.add(store.begin().apply { writeBytes(ByteArray(bytes)) }, trip, from, to, kept)!!
        clock += 60_000
        made.file.setLastModified(clock)
        return made
    }

    @Test fun theFirstPictureIsSmallAndTheOwnersChoiceStays() {
        val settings = AppSettings(org.robolectric.RuntimeEnvironment.getApplication())
        assertEquals(Quality.LOW, settings.filmQuality)
        assertTrue("half a gigabyte an hour", 1 / Quality.LOW.hours(1_000_000_000) in .5.. .6)
        settings.filmQuality = Quality.FULL
        assertEquals(Quality.FULL, AppSettings(org.robolectric.RuntimeEnvironment.getApplication()).filmQuality)
    }

    @Test fun theOwnerChoosesWhatIsShared() {
        val films = listOf(film(60.0, 120.0), film(0.0, 60.0))
        val csv = temp.newFile("$TRIP.csv")
        val info = temp.newFile("$TRIP.json")
        val trip = Trip(csv, info, null, 120.0, 240, "key off", false)
        val videos = films.sortedBy { it.from }.map { it.file }
        assertEquals("in the order of the drive", videos, filesFor(What.VIDEO, trip, films))
        assertEquals(videos + trip.files, filesFor(What.BOTH, trip, films))
        assertEquals("no video by accident", trip.files, filesFor(What.DATA, trip, films))

        val address = { file: File -> Uri.parse("content://test/${file.name}") }
        val one = sendIntent(videos.take(1), address)
        assertEquals(Intent.ACTION_SEND to "video/mp4", one.action to one.type)
        val two = sendIntent(videos, address)
        assertEquals(Intent.ACTION_SEND_MULTIPLE to "video/mp4", two.action to two.type)
        val both = sendIntent(videos + csv, address)
        assertEquals(Intent.ACTION_SEND_MULTIPLE to "*/*", both.action to both.type)
        assertTrue(listOf(one, two, both).all { it.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 })
    }

    @Test fun aFilmKnowsItsTripAndItsPlaceInIt() {
        film(12.5, 72.25)
        film(72.25, 130.0, Kept.JOLT)
        film(0.0, 60.0, trip = "Other_USB_20261224T000000Z_00000000")
        assertEquals(listOf(12.5 to 72.25, 72.25 to 130.0), store.of(TRIP).map { it.from to it.to })
        assertEquals(listOf(Kept.NO, Kept.JOLT), store.of(TRIP).map { it.kept })
        assertEquals(300, store.used())
        val kept = store.keep(store.of(TRIP)[0], Kept.OWNER)!!
        assertEquals(kept, store.of(TRIP)[0])
        store.deleteOf(TRIP)
        assertEquals("the other trip keeps its film", 1, store.list().size)
    }

    @Test fun whatWasCutOffIsNotListedAndIsCleanedAway() {
        val part = store.begin()
        assertTrue(store.list().isEmpty())
        store.clean()
        assertFalse(part.exists())
    }

    @Test fun theOldestGoesFirstAndTheOwnersFilmsNever() {
        film(0.0, 60.0, Kept.OWNER)
        for (i in 1..5) film(i * 60.0, i * 60.0 + 60, if (i == 2) Kept.JOLT else Kept.NO)
        store.makeRoom(300)
        assertEquals(listOf(0.0, 120.0, 240.0, 300.0), store.list().map { it.from })
        store.makeRoom(100)
        assertEquals("a jolt goes when it alone fills half the room", listOf(0.0), store.list().map { it.from })
    }

    @Test fun aFullPhoneMakesTheFilmsGoToo() {
        film(0.0, 60.0, Kept.OWNER)
        film(60.0, 120.0)
        free = 0
        store.makeRoom(Long.MAX_VALUE)
        assertEquals(listOf(Kept.OWNER), store.list().map { it.kept })
        assertTrue(store.full())
    }

    /** Seen on the car on 2026-12-24: a folder that is not there yet has no free room, so nothing was filmed. */
    @Test fun aPhoneThatNeverFilmedIsNotFull() {
        val folder = File(temp.newFolder(), "films")
        assertFalse(folder.exists())
        assertFalse(FilmStore(folder).full())
        assertTrue(FilmStore(folder).begin().exists())
    }

    @Test fun filmsOnlyAMovingCar() {
        val moving = Runner.Live(running = true, state = LiveState(Phase.RECORDING, tripId = TRIP), drive = DriveView(moving = true))
        assertEquals(Wish.FILM, wishOf(moving, 100, hot = false, full = false))
        assertEquals("stands", Wish.STANDS, wishOf(moving.copy(drive = DriveView(moving = false)), 100, false, false))
        assertEquals("the car went silent", Wish.STANDS, wishOf(moving, 16_000, false, false))
        assertEquals("engine off", Wish.STANDS, wishOf(moving.copy(state = LiveState(Phase.WAITING)), 100, false, false))
        assertEquals("parked, but watching", Wish.STANDS, wishOf(Runner.Live(resting = true), 100, false, false))
        assertEquals(Wish.OFF, wishOf(moving.copy(demo = true), 100, false, false))
        assertEquals(Wish.OFF, wishOf(Runner.Live(), 100, false, false))
        assertEquals(Wish.HOT, wishOf(moving, 100, hot = true, full = false))
        assertEquals(Wish.FULL, wishOf(moving, 100, hot = false, full = true))
    }

    @Test fun hardStopsAreFoundAndNormalBrakingIsNot() {
        fun drive(lost: Double, step: Double = .5): List<Double> = HardStops().let { stops -> (0..40).mapNotNull { i -> stops.add(i * step, maxOf(0.0, 90 - maxOf(0, i - 10) * step * lost)) } }
        assertTrue(drive(8.0).isEmpty())
        assertEquals("told once", 1, drive(20.0).size)
        assertEquals(1, drive(20.0, step = 1.0).size)
        assertTrue("a gap in the readings is not a stop", HardStops().let { listOfNotNull(it.add(0.0, 90.0), it.add(6.0, 0.0)) }.isEmpty())
        assertTrue("the same reading again", HardStops().let { listOfNotNull(it.add(0.0, 90.0), it.add(0.0, 90.0)) }.isEmpty())
    }

    @Test fun thePictureStandsUprightHoweverThePhoneIsHeld() {
        assertEquals(0, turnOf(0f, 9.8f, 0f))
        assertEquals(270, turnOf(9.8f, 0f, 0f))
        assertEquals(180, turnOf(0f, -9.8f, 0f))
        assertEquals(90, turnOf(-9.8f, 0f, 1f))
        assertNull("lies flat", turnOf(0f, 0f, 9.8f))
        assertEquals("on its left side, as in a holder: the sensor's own way", 0, hintOf(90, 270, front = false))
        assertEquals(90, hintOf(90, 0, front = false))
        assertEquals(270, hintOf(270, 0, front = true))
        assertEquals(0, hintOf(270, 270, front = true))
    }

    @Test fun camerasHaveNamesAnOwnerUnderstands() {
        assertEquals("Back, looks at the road", lensName(front = false, angle = 70, several = false))
        assertEquals("Back, looks at the road, 120° wide", lensName(front = false, angle = 120, several = true))
        assertEquals("Screen side, looks into the car", lensName(front = true, angle = 60, several = false))
    }

    @Test fun videoGoesOnFromPieceToPieceButNotOverAStop() {
        val films = listOf(film(0.0, 60.0), film(60.0, 120.0), film(300.0, 360.0))
        assertEquals(films[1], filmAt(films, 60.0))
        assertNull(filmAt(films, 200.0))
        assertEquals(films[1], nextFilm(films, films[0]))
        assertNull(nextFilm(films, films[1]))
    }

    /** Seen on the phone on 2026-12-24: a try from 1.079 to 11.505 s was filmed well, and the page said "No video at this moment". */
    @Test fun aVideoIsShownFromItsOwnBeginning() {
        val films = listOf(Film(File("try@1079-11505.mp4"), "try", 1.079, 11.505, Kept.NO))
        val look = Look()
        assertNull(filmAt(films, look.at))
        look.toFirst(films)
        assertEquals(films[0], filmAt(films, look.at))
        assertFalse("the graphs still show how the trip ended", look.picked)
        look.go(5.0)
        look.toFirst(films)
        assertEquals("what the owner picked stays", 5.0, look.at, 0.0)
        Look().toFirst(emptyList())
    }

    @Test fun momentsComeFromTheStudyAndRepeatsAreOne() {
        val study = JSONObject("""{"events":[
            {"at":0,"what":"engine starts","values":{"coolant":12}},
            {"at":50,"what":"gear changes","values":{"from":1,"to":2}},
            {"at":100,"what":"pull","seconds":6,"values":{"boost":98,"rpm":4200}},
            {"at":200,"what":"misfire counted","values":{"added":1}},
            {"at":215,"what":"misfire counted","values":{"added":2}},
            {"at":900,"what":"misfire counted","values":{"added":1}}]}""")
        val moments = momentsOf(study, listOf(150.0 to 16.4))
        assertEquals(listOf("Engine started", "Strong acceleration", "Hard stop", "Misfire counted", "Misfire counted"), moments.map { it.title })
        assertEquals(listOf(1, 1, 1, 2, 1), moments.map { it.count })
        assertEquals("6 s, boost up to 14.2 PSI, 4200 rpm", moments[1].text)
        assertTrue(momentsOf(JSONObject(), emptyList()).isEmpty())
    }

    @Test fun aTripWithAHardStopTellsItsTime() {
        val csv = File(temp.newFolder(), "a.csv")
        csv.writeText("Time (s),RPM,VSS (km/h)\n" + (0..60).joinToString("\n") { "$it,1500,${if (it < 40) 80 else maxOf(0, 80 - (it - 39) * 20)}" })
        val report = reportOf(csv)
        assertEquals(1, report.hardStops.size)
        assertEquals(40.5, report.hardStops[0].first, 1.0)
        assertEquals(60.0, report.seconds, 0.0)
        assertEquals(80.0, report.topSpeed!!, 0.0)
    }

    private companion object { const val TRIP = "Edge_USB_20261224T101112Z_0123abcd" }
}
