package com.edge.app

import android.content.Context
import android.content.Intent
import com.edge.core.Cars
import com.edge.core.CarProfile
import com.edge.core.DriveEngine
import com.edge.core.EngineFactory
import com.edge.core.EngineSettings
import com.edge.core.LiveState
import com.edge.core.Phase
import com.edge.core.createEngine
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which car it is: what the settings keep, and how a running recording follows. SIMULATED: no car is asked, the engine is told what to say. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CarTypeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val saved get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val asked = mutableListOf<EngineSettings>()

    @After fun off() {
        Runner.stop()
        until("ended") { !Runner.live.value.running }
        Runner.engines = EngineFactory { folder, opener, settings, onState -> createEngine(folder, opener, settings, onState) }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    private fun told(car: CarProfile, name: String? = null) = LiveState(Phase.RECORDING, tripId = "a", car = car, foundName = name, typeUnknown = name == null)

    /** Tells these states, then waits for the stop. */
    private fun engineTells(vararg states: LiveState) {
        Runner.engines = EngineFactory { _, _, settings, onState ->
            asked += settings
            object : DriveEngine {
                @Volatile private var stopped = false
                override fun run() {
                    states.forEach(onState)
                    while (!stopped) Thread.sleep(5)
                }
                override fun stop() { stopped = true }
                override fun mark(note: String) = false
                override fun readCodes() = Unit
            }
        }
    }

    private fun start(demo: Boolean = false, settings: EngineSettings = EngineSettings(car = Cars.ANY, readType = true)) =
        Runner.start(demo, File(context.cacheDir, "car-type"), { null }, settings)

    @Test fun aNewPhoneAsksTheCarAndShowsAnyCarUntilThen() {
        val settings = AppSettings(context)
        assertTrue(settings.autoCar)
        assertSame(Cars.ANY, settings.car)
        assertSame("the demo is the Edge until there is a car", Cars.EDGE, settings.demoCar)
        assertNull(settings.foundName)
        assertFalse(settings.carUnknown)
        assertTrue(settings.engine().readType && settings.engine().car === Cars.ANY)
        settings.askedNotifications = true
        assertSame("still a new phone the next time", Cars.ANY, AppSettings(context).car)
    }

    @Test fun aPhoneInUseKeepsItsCarAsTheStart() {
        saved.edit().putBoolean("asked_notifications", true).commit()
        assertSame("never picked: it was the Edge", Cars.EDGE, AppSettings(context).car)
        assertTrue(AppSettings(context).autoCar)
        saved.edit().clear().putString("car", "saab93").commit()
        assertSame(Cars.SAAB, AppSettings(context).car)
        assertSame(Cars.SAAB, AppSettings(context).demoCar)
    }

    @Test fun theFoundCarIsKeptAndOnlyNewsIsWritten() {
        val settings = AppSettings(context)
        settings.learn(LiveState(Phase.CONNECTING, car = Cars.ANY))
        assertFalse("nothing known yet", saved.contains("car"))
        settings.learn(told(Cars.EDGE, "2017 Ford Edge 2.0L"))
        assertSame(Cars.EDGE, settings.car)
        assertEquals("2017 Ford Edge 2.0L", settings.foundName)
        settings.learn(told(Cars.EDGE))
        assertFalse("one missed answer is no reason to ask the owner", settings.carUnknown)
        assertEquals("2017 Ford Edge 2.0L", settings.foundName)
        settings.learn(told(Cars.ANY))
        assertTrue("another car", settings.carUnknown)
        assertSame(Cars.ANY, settings.car)
        assertNull(settings.foundName)
        settings.learn(told(Cars.ECO15, "2019 Ford Escape 1.5L EcoBoost"))
        assertFalse(settings.carUnknown)
        assertSame(Cars.ECO15, settings.car)
    }

    @Test fun theOwnersPickStays() {
        val settings = AppSettings(context)
        settings.learn(told(Cars.ANY))
        settings.pick(Cars.ECO27)
        assertFalse(settings.autoCar || settings.carUnknown || settings.engine().readType)
        settings.learn(told(Cars.EDGE, "2017 Ford Edge 2.0L"))
        assertSame(Cars.ECO27, settings.car)
        settings.autoCar = true
        assertSame("the start until the car was asked", Cars.ECO27, settings.engine().car)
        assertTrue(settings.engine().readType)
    }

    @Test fun theRecordingFollowsTheCar() {
        val seen = mutableListOf<CarProfile?>()
        engineTells(LiveState(Phase.CONNECTING, car = Cars.ANY), told(Cars.ECO27, "2018 Ford Edge 2.7L"), told(Cars.ECO27, "2018 Ford Edge 2.7L"))
        assertTrue(Runner.start(false, File(context.cacheDir, "car-type"), { null }, EngineSettings(car = Cars.ANY, readType = true), onState = { synchronized(seen) { seen += it.car } }))
        until("told") { synchronized(seen) { seen.size == 3 } }
        val live = Runner.live.value
        assertSame(Cars.ECO27, live.car)
        assertSame("the graphs of that car", Guides.of(Cars.ECO27).graphs, live.history!!.graphs)
        assertEquals("and only its own readings in them", 1, live.history!!.all().size)
        assertTrue(asked.single().readType)
        Runner.stop()
        until("ended") { !Runner.live.value.running }
        assertSame("its graphs stay after the drive", Cars.ECO27, Runner.live.value.car)
    }

    @Test fun theDemoNeverAsksTheCar() {
        engineTells(LiveState(Phase.RECORDING, car = Cars.EDGE))
        assertTrue(start(demo = true, settings = EngineSettings(car = Cars.EDGE, readType = true)))
        assertFalse(asked.single().readType)
    }

    /** On the engine's thread, so with the screen off too. */
    @Test fun theServiceKeepsWhatWasFound() {
        val service = Robolectric.buildService(RecordService::class.java, Intent(context, RecordService::class.java)).create()
        service.get().onState(told(Cars.ECO20, "2020 Ford Escape 2.0L EcoBoost"))
        assertSame(Cars.ECO20, AppSettings(context).car)
        assertEquals("2020 Ford Escape 2.0L EcoBoost", AppSettings(context).foundName)
        service.destroy()
    }
}
