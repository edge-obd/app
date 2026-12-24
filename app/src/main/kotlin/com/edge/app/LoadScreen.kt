package com.edge.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val SHOW_MS = 1500
private const val FADE_MS = 250
private const val TICKS = 46

/** The logo while the app starts: a dial fills up around it and a light sweeps over it. A tap ends it. The app is not waiting for it. */
@Composable
internal fun LoadScreen(done: () -> Unit) {
    val part = remember { Animatable(0f) }
    val shown = remember { Animatable(1f) }
    LaunchedEffect(Unit) { // With animations turned off in Android both are over at once.
        part.animateTo(1f, tween(SHOW_MS, easing = LinearEasing))
        shown.animateTo(0f, tween(FADE_MS))
        done()
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.pointerInput(Unit) { detectTapGestures { done() } }) { Logo { part.value } }
}

/** [part]: 0 at the start, 1 when everything is lit. */
@Composable
internal fun Logo(part: () -> Float) = BoxWithConstraints(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF1B242C), Ink.back))), Alignment.Center) {
    val size = min(maxWidth * 1.08f, maxHeight * .94f)
    Box(Modifier.requiredSize(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val lit = FastOutSlowInEasing.transform((part() / .8f).coerceAtMost(1f)) * TICKS
            for (i in 0 until TICKS) {
                val angle = (135 + 270f * i / (TICKS - 1)) * PI.toFloat() / 180
                val way = Offset(cos(angle), sin(angle))
                val on = (lit - i).coerceIn(0f, 1f)
                val color = when { i >= TICKS - 5 -> Ink.over; i >= TICKS - 11 -> Ink.watch; else -> Ink.cold }
                val from = center + way * (this.size.width * .405f)
                val to = center + way * (this.size.width * .435f)
                drawLine(Color(0xFF2A333B), from, to, 3.dp.toPx(), StrokeCap.Round)
                if (on > 0) {
                    drawLine(color.copy(alpha = .22f * on), from, to, 8.dp.toPx(), StrokeCap.Round)
                    drawLine(color.copy(alpha = on), from, to, 3.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        // Android's own start shows the same logo smaller, so it grows from there.
        Image(
            painterResource(R.drawable.ic_app_front), null,
            Modifier.fillMaxSize().graphicsLayer {
                val grow = .74f + .34f * FastOutSlowInEasing.transform((part() / .45f).coerceAtMost(1f))
                scaleX = grow
                scaleY = grow
            }.drawWithContent {
                // On a layer of its own, or the light would also fall on what lies behind the logo.
                drawContext.canvas.saveLayer(Rect(Offset.Zero, this.size), Paint())
                drawContent()
                val w = this.size.width
                val x = w * (-.1f + 1.4f * ((part() - .3f) / .6f)) // The light lies slanted and only on the logo itself.
                drawRect(
                    Brush.linearGradient(
                        0f to Color.Transparent, .5f to Color.White.copy(alpha = .95f), 1f to Color.Transparent,
                        start = Offset(x - w * .13f, 0f), end = Offset(x + w * .13f, w * .10f),
                    ),
                    blendMode = BlendMode.SrcAtop,
                )
                drawContext.canvas.restore()
            },
        )
        Column(Modifier.align(Alignment.BottomCenter).offset(y = -size * .045f).graphicsLayer { alpha = ((part() - .2f) / .3f).coerceIn(0f, 1f) }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Edgetastic", color = Ink.text, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Text("by EDGE-OBD", color = Ink.cold, fontSize = 13.sp, lineHeight = 17.sp)
        }
    }
}
