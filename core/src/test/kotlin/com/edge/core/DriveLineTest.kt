package com.edge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveLineTest {
    @Test fun `the owner's Edge`() {
        assertEquals("2.0L EcoBoost, turbo inline 4, second generation", DriveLine.engine("2017 Ford Edge 2.0L EcoBoost"))
        assertEquals("6F35, 6-speed automatic", DriveLine.gearbox("2017 Ford Edge 2.0L EcoBoost"))
        assertEquals("8F35, 8-speed automatic", DriveLine.gearbox("2020 Ford Edge 2.0L EcoBoost"))
        assertEquals("2.0L EcoBoost, turbo inline 4, first generation", DriveLine.engine("2013 Ford Edge 2.0L EcoBoost"))
    }

    @Test fun `others, and nothing where nobody can know`() {
        assertEquals("1.5L EcoBoost, turbo inline 4", DriveLine.engine("2018 Ford Escape 1.5L EcoBoost"))
        assertEquals("1.5L EcoBoost, turbo inline 3", DriveLine.engine("2021 Ford Escape 1.5L EcoBoost"))
        assertEquals("3.5L EcoBoost, twin-turbo V6", DriveLine.engine("2018 Ford F-150 3.5L EcoBoost"))
        assertEquals("5.0L, V8", DriveLine.engine("2018 Ford Mustang 5.0L"))
        assertNull("manual or automatic", DriveLine.gearbox("2018 Ford Mustang 2.3L EcoBoost"))
        assertNull(DriveLine.gearbox("2018 Ford Fiesta 1.6L EcoBoost"))
        assertNull(DriveLine.engine("something else"))
    }

    /** The cylinders in words must be those the dials count. */
    @Test fun `every car of the table has an engine in words that fits its profile`() {
        for (line in CAR_TABLE.lineSequence().filter { it.count { c -> c == '|' } == 2 }) {
            val (id, name, keys) = line.split('|')
            for (key in keys.split(' ')) for (year in key.split('-').let { listOf(it[2], it[3]) }) {
                val said = DriveLine.engine("20$year $name")
                assertNotNull("20$year $name", said)
                val car = Cars.byId(id)!!
                if (car.ecoBoost) assertTrue("20$year $name: $said, but ${car.cylinders} dashes", said!!.substringBefore(", first").substringBefore(", second").endsWith(car.cylinders.toString()))
            }
        }
    }

    @Test fun `gears are told by their ratio`() {
        assertEquals(1, DriveLine.gearOf6F35(4.584))
        assertEquals(6, DriveLine.gearOf6F35(.7458))
        assertNull(DriveLine.gearOf6F35(1.2))
        assertNull(DriveLine.gearOf6F35(0.0))
    }
}
