package com.edge.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The animated explainer of the README: the app's own gauges, each going through what it can show. The numbers are made up.
 * Only runs when EDGE_LESSONS names a folder. tools/MakeGif.java joins the frames.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GaugeLessonsTest {
    /** One thing the gauge shows: from this second on the needle goes to [value] in [over] seconds, and the words beside it. */
    private class Step(val at: Double, val value: Double, val over: Double, val head: String, val words: String, val colour: Color, val target: Double? = null, val level: Level = Level.NONE)

    private class Lesson(
        val file: String, val title: String, val unit: String, val gauge: Gauge, val digits: Int, val seconds: Double, val usual: ClosedFloatingPointRange<Double>?,
        val signed: Boolean, val levelOf: (Double) -> Level, val steps: List<Step>,
    )

    private val limits = Guides.EDGE.limits
    private val gauges = Guides.EDGE.gauges
    private fun level(v: Double, watch: Double, over: Double) = if (v >= over) Level.OVER else if (v >= watch) Level.WATCH else Level.NONE

    private val lessons = listOf(
        Lesson("coolant", "Coolant", "°C", gauges.coolant, 0, 15.0, limits.coolantUsual, false, { level(it, limits.coolantWatch, limits.coolantOver) }, listOf(
            Step(0.0, 48.0, 2.5, "Cold", "Blue: still warming up. Go easy on it.", Ink.cold),
            Step(3.5, 90.0, 2.5, "Just right", "Green lights up: working temperature. No number to read.", Ink.good),
            Step(8.0, 105.0, 1.5, "Getting hot", "Amber: ease off while there is still time.", Ink.watch),
            Step(11.5, 117.0, 1.0, "Too hot", "Red: stop somewhere safe and let it cool.", Ink.over),
        )),
        Lesson("boost", "Boost", "PSI", gauges.boostAtTurbo, 1, 15.5, null, false, { Level.NONE }, listOf(
            Step(0.0, 1.0, .5, "Two in one", "Chrome marker: what the engine asks for. Needle: what the turbo delivers.", Ink.text, 1.0),
            Step(3.5, 16.0, 1.4, "Healthy turbo", "The marker jumps, the needle catches up. All the air arrives.", Ink.good, 16.0),
            Step(7.5, 2.0, .8, "Off the gas", "Both drop back together.", Ink.text, 2.0),
            Step(10.0, 9.5, 1.6, "It falls short", "The gap stays open under load. Air may be leaking out on the way.", Ink.watch, 16.0),
        )),
        Lesson("trim", "Fuel trim", "%", gauges.trim, 1, 15.0, null, true, { level(kotlin.math.abs(it), limits.trimWatch, limits.trimOver) }, listOf(
            Step(0.0, 0.8, .5, "Balanced", "Needle straight up: the engine has nothing to correct.", Ink.good),
            Step(3.5, 11.0, 2.2, "Adding fuel", "Leaning right: too much air or too little fuel. Often an air leak.", Ink.watch),
            Step(8.0, 0.0, 1.0, "Balanced", "Back in the middle.", Ink.good),
            Step(10.5, -12.0, 2.0, "Taking fuel away", "Leaning left: too much fuel. Perhaps a dripping injector or a stuck purge valve.", Ink.watch),
        )),
        Lesson("slip", "Slip", "rpm", gauges.slip, 0, 14.0, 0.0..50.0, false, { Level.NONE }, listOf(
            Step(0.0, 420.0, .8, "Pulling away", "Blue: the converter slips on purpose. That is how the car starts smoothly.", Ink.cold),
            Step(4.0, 12.0, 1.2, "Locked", "Green: engine and wheels turn as one. The needle belongs here.", Ink.good),
            Step(8.5, 170.0, 2.5, "Slipping", "It should be locked but drifts away. Heat and wear start here, long before you feel it.", Ink.watch, level = Level.WATCH),
        )),
        Lesson("rail", "Fuel rail", "K PSI", gauges.rail, 2, 14.0, null, false, { Level.NONE }, listOf(
            Step(0.0, .45, .5, "Idle", "The pump holds just what is asked for.", Ink.text, .45),
            Step(3.0, 2.4, 1.0, "Full load", "Marker and needle climb together: a strong pump.", Ink.good, 2.4),
            Step(7.0, .6, .8, "Easy again", "Down together.", Ink.text, .6),
            Step(9.0, 1.7, 1.3, "Falling behind", "The pump cannot keep up. Worth a look before the engine runs lean.", Ink.watch, 2.5),
        )),
    )

    @Test fun frames() {
        val out = System.getenv("EDGE_LESSONS")
        assumeTrue(out != null)
        for (lesson in lessons) film(File(out!!, lesson.file), lesson)
    }

    private fun value(lesson: Lesson, time: Double): Double {
        val n = lesson.steps.indexOfLast { it.at <= time }
        val step = lesson.steps[n]
        val from = if (n == 0) step.value.coerceAtMost(lesson.gauge.from + 5).let { if (lesson.file == "coolant") 24.0 else step.value } else lesson.steps[n - 1].value
        val part = ((time - step.at) / step.over).coerceIn(0.0, 1.0)
        return from + (step.value - from) * part * part * (3 - 2 * part)
    }

    @Composable private fun Card(lesson: Lesson, time: Float) {
        // Readings arrive five times a second, as from the car.
        val v = value(lesson, kotlin.math.floor(time * 5.0) / 5)
        val step = lesson.steps.last { it.at <= time }
        val level = if (step.level != Level.NONE && v > 100) step.level else lesson.levelOf(v)
        Row(Modifier.fillMaxSize().background(Ink.back).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            Dial(lesson.title, if (lesson.file == "slip" && level != Level.NONE) gauges.slipFault else lesson.gauge, v, show(v, lesson.digits, lesson.signed), lesson.unit, level, true, step.target, Usual.on(lesson.gauge, lesson.usual), Modifier.size(312.dp))
            Crossfade(step, label = "words") { now ->
                Column(Modifier.height(250.dp), verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(54.dp, 6.dp).background(now.colour, RoundedCornerShape(3.dp)))
                    Text(now.head, Modifier.padding(top = 14.dp), color = now.colour, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold)
                    Text(now.words, Modifier.padding(top = 10.dp), color = Ink.text, fontSize = 22.sp, lineHeight = 29.sp)
                }
            }
        }
    }

    private fun film(folder: File, lesson: Lesson) {
        folder.mkdirs()
        RuntimeEnvironment.setQualifiers("w720dp-h340dp-land-mdpi")
        val screen = Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_MAIN)).setup()
        val looper = shadowOf(Looper.getMainLooper())
        val time = mutableFloatStateOf(0f)
        screen.get().setContent { EdgeTheme { Card(lesson, time.floatValue) } }
        repeat(20) { looper.idleFor(Duration.ofMillis(50)) }
        val view = screen.get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var first: Bitmap? = null
        for (n in 0..(lesson.seconds * RATE).toInt()) {
            time.floatValue = n / RATE.toFloat()
            repeat(4) { looper.idleFor(Duration.ofNanos(1_000_000_000L / RATE / 4)) }
            bitmap.eraseColor(0)
            view.draw(Canvas(bitmap))
            if (first == null) first = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            File(folder, "%06d.png".format(n * 1000 / RATE)).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertFalse("${lesson.file}: nothing moved in this film", first!!.sameAs(bitmap))
        screen.pause().stop().destroy()
        repeat(20) { looper.idleFor(Duration.ofMillis(50)) } // Compose keeps its dispatcher: unfinished work would stop the next film.
    }

    private companion object { const val RATE = 12 }
}
