package com.edge.app

import com.edge.core.Cars
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.roundToInt

/** SIMULATED drives of a four-speed automatic, with road speed in whole km/h and shaft speed in steps of 50, as the car sends them. */
class ShiftTest {
    private class Fault(
        /** The gear engaged when this one is asked for. */
        val engaged: (Int) -> Int = { it },
        val asks: (Int) -> Int = { it },
        /** How far the shaft runs up in the middle of the shift from 2nd to 3rd. */
        val runUp: Double = 1.0,
        val says: (Int) -> Int = { it },
        val scale: Double = 1.0,
    )

    private fun drive(fault: Fault = Fault(), top: Double = 24.2, own: Boolean = true, minutes: Int = 12, warm: Boolean = true, seed: Long = 1): Finding {
        val random = Random(seed)
        val checks = ShiftChecks(Guides.RAV4.gearbox!!)
        val steps = listOf(3.87, 2.15, 1.39, 1.0)
        var speed = 0.0
        var target = 50.0
        var wait = 0.0
        var time = 0.0
        var gear = 1
        var since = 99.0
        while (time < minutes * 60) {
            val step = .55 + random.nextDouble() * .15
            time += step
            if (Math.abs(speed - target) < 1) { wait += step; if (wait > 25) { wait = 0.0; target = listOf(0.0, 30.0, 50.0, 60.0, 95.0, 100.0)[random.nextInt(6)] } }
            else speed += (target - speed).coerceIn(-6 * step, 4 * step)
            val wanted = fault.asks(if (speed < 20) 1 else if (speed < 40) 2 else if (speed < 70) 3 else 4)
            val before = gear
            val next = fault.engaged(wanted)
            since = if (next != gear) 0.0 else since + step
            gear = next
            var input = top * steps[gear - 1] * speed
            if (since == 0.0 && before == 2 && gear == 3) input = top * steps[1] * speed * fault.runUp // On its way.
            val slip = if (gear == 4 && since > 3) 1.0 else 1.04 + random.nextDouble() * .12
            val rpm = maxOf(750.0, input * slip)
            val said = mapOf("NT (rpm)" to Math.floor(input * fault.scale / 50) * 50, "SHIFT_ST (code)" to fault.says(wanted).toDouble())
            checks.add(time, step, (rpm * 4).roundToInt() / 4.0, Math.floor(speed), warm) { if (own) said[it] else null }
        }
        return checks.findings(Guides.RAV4).single().also { if (seed <= 3) println("SIMULATED ${it.level} ${it.text}") }
    }

    private val follow = Guides.RAV4.partsFor(Sign.SHIFT_NOT_FOLLOWED)
    private val ask = Guides.RAV4.partsFor(Sign.SHIFT_NOT_ASKED)

    @Test fun `a healthy one gives no warning, with either axle`() {
        for (seed in 1L..400L) for (top in listOf(21.6, 24.2)) {
            val found = drive(top = top * (.97 + .06 * (seed % 7) / 6), seed = seed)
            assertEquals("$seed $top ${found.text}", Level.NONE, found.level)
            assertTrue(found.text, "100 %" in found.text || "9" in found.text.substringAfter("engaged for ").take(1))
            assertTrue(found.text, "not verified on this car" in found.text)
            assertNull(found.parts)
        }
    }

    @Test fun `without Toyota's readings it says what it cannot tell`() {
        for (seed in 1L..400L) {
            val found = drive(own = false, seed = seed)
            assertEquals(found.text, Level.NONE, found.level)
            assertTrue(found.text, "could not be told apart" in found.text || "cannot tell the computer from the transmission" in found.text && "from engine speed" in found.text)
        }
    }

    @Test fun `a gear that is asked for and does not come points at the transmission`() {
        for (seed in 1L..40L) {
            val found = drive(Fault(engaged = { if (it == 3) 2 else it }), seed = seed)
            if ("asked for 3rd and 2nd was engaged" !in found.text) { println("seed $seed too short in 3rd"); continue }
            assertEquals(found.text, Level.WATCH, found.level)
            assertEquals(follow, found.parts)
        }
        val found = drive(Fault(engaged = { if (it == 3) 2 else it }), minutes = 30)
        assertTrue(found.text, "asked for 3rd and 2nd was engaged" in found.text)
        assertTrue(found.parts!!, "looks the same here" in found.parts!!)
    }

    @Test fun `a gear that is never asked for points at the computer and what it goes by`() {
        val found = drive(Fault(asks = { minOf(it, 3) }), minutes = 30)
        assertTrue(found.text, "4th was never asked for" in found.text)
        assertEquals(Level.WATCH, found.level)
        assertEquals(ask, found.parts)
        assertFalse("cold, 4th is held back on purpose", "never asked" in drive(Fault(asks = { minOf(it, 3) }), minutes = 30, warm = false).text)
        val blind = drive(Fault(asks = { minOf(it, 3) }), minutes = 30, own = false)
        if (blind.level == Level.WATCH) assertTrue(blind.parts!!, follow!! in blind.parts!! && ask!! in blind.parts!!)
    }

    @Test fun `stuck in third`() {
        val found = drive(Fault(engaged = { 3 }), minutes = 30)
        assertTrue(found.text, "It stayed in 3rd whatever was asked for" in found.text)
        assertEquals(Level.WATCH, found.level)
        assertEquals(follow, found.parts)
    }

    @Test fun `the shaft running up between two gears`() {
        val found = drive(Fault(runUp = 1.3), minutes = 30)
        assertTrue(found.text, "Between 2nd and 3rd the shaft ran up" in found.text)
        assertEquals(Level.WATCH, found.level)
        assertEquals(follow, found.parts)
    }

    @Test fun `numbers that are not what the list says are not used`() {
        val gear = drive(Fault(says = { 5 - it }), minutes = 30)
        assertTrue(gear.text, "does not fit the gears driven" in gear.text && gear.level == Level.NONE)
        val speed = drive(Fault(scale = .5), minutes = 30)
        assertTrue(speed.text, "input speed does not fit" in speed.text && "from engine speed" in speed.text)
        assertEquals(Level.NONE, speed.level)
    }

    @Test fun `a short trip says so`() = assertTrue("Not enough driving" in drive(minutes = 1).text)

    @Test fun `only the RAV4 has it`() = assertEquals(listOf(Cars.RAV4), Cars.ALL.filter { Guides.of(it).gearbox != null })
}
