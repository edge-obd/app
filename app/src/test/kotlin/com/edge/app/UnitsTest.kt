package com.edge.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UnitsTest {
    @get:Rule val temp = TemporaryFolder()

    @After fun back() { Units.fahrenheit = false; Units.miles = null }

    @Test fun `without a choice all is as it was`() {
        assertEquals("90 °C", Units.heat(90.0))
        assertEquals("100 km/h", Units.text("km/h", 100.0))
        assertEquals("2,000 mi", Units.ofMiles(2000.0))
        assertEquals("ECT (°C)", Units.header("ECT (°C)"))
    }

    @Test fun `readings, differences and names change together`() {
        Units.fahrenheit = true; Units.miles = true
        assertEquals("212 °F", Units.heat(100.0))
        assertEquals("-- °F", Units.heat(null))
        assertEquals("a difference has no 32", 18.0, Units.size("°C", 10.0), 1e-9)
        assertEquals("62 mph", Units.text("km/h", 100.0))
        assertEquals("ECT (°F)", Units.header("ECT (°C)"))
        assertEquals("212.0 °F", valueText("ECT (°C)", 100.0) { show(it, 1) })
        assertEquals("fuel pressure stays in PSI", "1.44 K PSI", valueText("FRP (kPa)", 9900.0) { show(it) })
        assertEquals("%", Units.name("%"))
    }

    @Test fun `the dial keeps its colors and its needle in place`() {
        Units.fahrenheit = true
        val dial = Guides.EDGE.gauges.coolant
        for (celsius in listOf(20.0, 69.0, 71.0, 95.0, 104.0, 125.0)) {
            assertEquals(dial.fraction(celsius), dial.heat.fraction(Units.value("°C", celsius)!!), 1e-4f)
            assertEquals(dial.band(celsius).zone, dial.heat.band(Units.value("°C", celsius)!!).zone)
        }
        assertTrue("made once", dial.heat === dial.heat)
    }

    @Test fun `the report of a trip follows, its numbers for the comparison do not`() {
        val csv = TripReportTest.madeUp(temp.newFile())
        val before = reportOf(csv)
        Units.fahrenheit = true; Units.miles = true
        val after = reportOf(csv)
        assertEquals("10:00, engine on 10:00, 3.7 mi, top speed 22 mph", after.findings.first { it.title == "Trip" }.text)
        assertTrue(after.findings.first { it.title == "Coolant" }.text.startsWith("Highest 230 °F. Reached 158 °F after 05:33. At 216 °F or more"))
        assertEquals(before.values, after.values)
        assertEquals(before.km, after.km, 0.0)
        assertEquals(before.findings.map { it.level }, after.findings.map { it.level })
    }

    @Test fun `the odometer is typed in the unit that is shown`() {
        Units.miles = false
        assertEquals("km", Units.odometer)
        assertEquals("5,000 km", Units.ofMiles(Units.toMiles(5000.0)))
        assertEquals(3106.86, Units.toMiles(5000.0), .01)
        Units.miles = true
        assertEquals(5000.0, Units.toMiles(5000.0), 0.0)
    }
}
