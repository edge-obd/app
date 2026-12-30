package com.edge.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Made up, to show the idea. */
internal val AI_SAYS = listOf(
    "Boost now builds half a second later than last month. Look at the intake hoses first.",
    "Fuel trim climbs only on hills, together with a falling rail pressure. That points to fuel, not to air.",
    "Coolant, battery and transmission: steady for 40 trips. Nothing to do.",
)
private const val EACH_MS = 7000

/** What has been written of the current line [part] of the way through all of them. It stands complete for the last third. */
internal fun aiText(part: Float): String {
    val at = part.coerceIn(0f, .9999f) * AI_SAYS.size
    val text = AI_SAYS[at.toInt()]
    return text.take((text.length * ((at % 1f) - .12f) / .5f).toInt().coerceIn(0, text.length))
}

private val LAYERS = listOf(5, 7, 7, 4)

/** Readings flow in on the left, light up a network, and come out as a sentence. */
@Composable
internal fun AiShow() = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val still = LocalInspectionMode.current
    val part: State<Float> = if (still) remember { mutableFloatStateOf(.27f) } else rememberInfiniteTransition(label = "ai")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(EACH_MS * AI_SAYS.size, easing = LinearEasing)), label = "ai")
    Canvas(Modifier.fillMaxWidth().height(170.dp).clearAndSetSemantics { contentDescription = "Readings flow into a network and come out as plain words" }) { show(part.value * AI_SAYS.size) }
    val text by remember { derivedStateOf { aiText(part.value) } }
    Text("$text▌", Modifier.fillMaxWidth().heightIn(min = 60.dp).clearAndSetSemantics { contentDescription = AI_SAYS.first() }, color = Ink.good, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace)
    Dim("Made-up example, to show the idea.")
}

/** [at] counts sentences: 1.5 is the middle of the second one. */
private fun DrawScope.show(at: Float) {
    val seconds = at * EACH_MS / 1000
    val inputs = listOf(Ink.cold, Ink.good, Ink.watch, Color(0xFFB48CFF), Ink.over)
    val left = size.width * .30f
    val right = size.width * .90f
    fun node(layer: Int, i: Int) = Offset(left + (right - left) * layer / (LAYERS.size - 1), size.height * (i + 1f) / (LAYERS[layer] + 1f))
    /** A wave of light runs through the network every second and a half. */
    fun light(x: Float): Float {
        val wave = ((seconds / 1.5f) % 1f) * 1.3f - .15f
        val far = (x - left) / (right - left) - wave
        return exp(-far * far * 40)
    }

    // The readings, moving like a paper chart, each into its own node.
    inputs.forEachIndexed { i, colour ->
        val end = node(0, i)
        val line = Path()
        val steps = 48
        for (s in 0..steps) {
            val x = end.x * s / steps
            val calm = 1 - (s / steps.toFloat()).let { it * it * it } // Runs straight into the node.
            val t = s * .16f - seconds * 3f
            val y = end.y + calm * size.height * .055f * (sin(t * (1f + i * .23f)) + .5f * sin(t * (2.3f - i * .17f) + i))
            if (s == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(line, Brush.horizontalGradient(listOf(Color.Transparent, colour), 0f, end.x), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }

    // Every line has a weight of its own, and it changes slowly: the model looks here, then there.
    for (layer in 0 until LAYERS.size - 1) for (a in 0 until LAYERS[layer]) for (b in 0 until LAYERS[layer + 1]) {
        val from = node(layer, a)
        val to = node(layer + 1, b)
        val weight = (.5f + .5f * sin(seconds * .9f + a * 2.1f + b * 3.7f + layer * 5f)).let { it * it }
        val glow = light((from.x + to.x) / 2) * weight
        drawLine(lerp(Ink.grey, Ink.cold, glow).copy(alpha = .10f + .75f * glow), from, to, (.7f + 1.3f * glow).dp.toPx())
        if (weight > .8f) { // A spark that runs along the strong ones.
            val p = (seconds * .8f + a * .31f + b * .17f) % 1f
            drawCircle(Color.White.copy(alpha = .8f * sin(p * PI.toFloat())), 1.5.dp.toPx(), from + (to - from) * p)
        }
    }
    for (layer in LAYERS.indices) for (i in 0 until LAYERS[layer]) {
        val place = node(layer, i)
        val glow = light(place.x) * (.4f + .6f * (.5f + .5f * sin(seconds * 1.7f + i * 2.9f + layer)))
        val colour = if (layer == 0) inputs[i] else lerp(Ink.cold, Color.White, glow)
        drawCircle(Brush.radialGradient(listOf(colour.copy(alpha = .15f + .45f * glow), Color.Transparent), place, 13.dp.toPx()), 13.dp.toPx(), place)
        drawCircle(colour, (3f + 1.6f * glow).dp.toPx(), place)
    }
}
