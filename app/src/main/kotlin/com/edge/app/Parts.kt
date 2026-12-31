package com.edge.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/* What the pages are built from, so that they look like one app: matt dark cards, line icons, one blue for what can be tapped. */

private val EDGE_LINE = Color(0xFF2B333B)
private val RAISED = Color(0xFF262D34)

@Composable
fun EdgeTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        background = Ink.back, surface = Ink.back, onBackground = Ink.text, onSurface = Ink.text,
        primary = Color(0xFF58C1F0), onPrimary = Color(0xFF06202D), surfaceContainer = RAISED, surfaceContainerHigh = RAISED,
        surfaceContainerHighest = RAISED, outline = Color(0xFF6B7680), onSurfaceVariant = Ink.dim,
    ),
    content = content,
)

/** Drawn for this app as simple lines on a field of 24. */
object Signs {
    val THERMO = sign("M14 14.8V5a2 2 0 0 0-4 0v9.8a4 4 0 1 0 4 0z M12 10v7.5")
    val DROP = sign("M12 3c3.5 4.2 6 7 6 10.4a6 6 0 0 1-12 0C6 10 8.5 7.2 12 3z")
    val BATTERY = sign("M3 8h18v11H3z M6.5 8V5h3v3 M14.500 8V5h3v3 M6.500 13.500h4 M13.500 13.500h4 M15.500 11.500v4")
    val GAUGE = sign("M5 18.500a9.500 9.500 0 1 1 14 0 M12 13l4-4.500 M12 13v.01")
    val WRENCH = sign("M20.200 7a5 5 0 0 1-6.700 5.600L7 19.200a1.900 1.900 0 0 1-2.700-2.700L10.900 9.900A5 5 0 0 1 16.500 3.300L13.700 6.200l.6 3 3 .6z")
    val WARNING = sign("M12 4L2.800 20h18.400z M12 10v4.500 M12 17.200v.01")
    val CHECK = sign("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z M8 12.300l2.800 2.800L16 9.500")
    val CLOCK = sign("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z M12 7v5.200l3.300 2")
    val ENGINE = sign("M7 10h2.500l2-2.500h4l2 2.500H19v-1.500h2v9h-2V16h-1.500l-1.500 2.500H9.500L7 16z M3 10v6 M3 13h4 M10.500 4.500h6 M13.500 4.500v3")
    val CAR = sign("M5.500 16.500H3v-4l2.500-1.500 2-4h8.500l3 4 2.500 1v4.500H19 M9.500 16.500h5.500 M7.500 14.500a2 2 0 1 0 0 4a2 2 0 1 0 0-4z M17 14.500a2 2 0 1 0 0 4a2 2 0 1 0 0-4z M6 11h12")
    val PLUG = sign("M9 3v5 M15 3v5 M6 8h12v3a6 6 0 0 1-12 0z M12 17v4")
    val PHONE = sign("M7 2.500h10v19H7z M11 18.500h2")
    val LAPTOP = sign("M5 5h14v10.500H5z M2.500 19h19")
    val CLOUD = sign("M7 18.500a4.500 4.500 0 0 1-.500-9A6 6 0 0 1 18 10.500a4 4 0 0 1-.500 8 M12 20.500v-7.500 M9 15.500l3-3 3 3")
    val CLOUD_DONE = sign("M7 18.500a4.500 4.500 0 0 1-.500-9A6 6 0 0 1 18 10.500a4 4 0 0 1-.500 8z M9 13.500l2.300 2.300 4-4.300")
    val CLOUD_OFF = sign("M7 18.500a4.500 4.500 0 0 1-.500-9A6 6 0 0 1 18 10.500a4 4 0 0 1-.500 8z M4 4.500l16 16")
    val DOWN = sign("M6 9.500l6 6 6-6")
    val PULSE = sign("M3 12.500h4l2.500-6.500 4.500 12 2.500-5.500H21")
    val BOLT = sign("M13 3L5 13.500h6L10 21l9-11h-6z")
    val LEAF = sign("M6 18.500C2.500 10 9 4.500 20 4.500c0 11-5.500 17-14 14z M4 21c1.500-5 5-9 10-11")
    val LIST = sign("M9 6h12 M9 12h12 M9 18h12 M4 6v.01 M4 12v.01 M4 18v.01")
    val FLAKE = sign("M12 3v18 M4.200 7.500l15.600 9 M19.800 7.500l-15.600 9")
    val RECORD = sign("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z M12 9.500a2.500 2.500 0 1 0 0 5a2.500 2.500 0 1 0 0-5z")
    val CAMERA = sign("M3.500 7.500h4l1.500-2.500h6l1.500 2.500h4v11.500h-17z M12 9.500a3.500 3.500 0 1 0 0 7a3.500 3.500 0 1 0 0-7z")
    val VIDEO = sign("M3 7h12v10h-12z M15 10.800l6-3.300v9l-6-3.300")
    val SPARK = sign("M11 3.500l1.800 5.200L18 10.500l-5.200 1.800L11 17.500l-1.800-5.200L4 10.500l5.200-1.800z M18 15.500v5 M15.500 18h5")
    val MAIL = sign("M3 6h18v12.500H3z M3.500 6.500l8.500 6.500 8.500-6.500")
    val BOOK = sign("M12 6.500C9.500 4.800 6.500 4.500 3 5v13.500c3.500-.500 6.500-.200 9 1.500c2.500-1.700 5.500-2 9-1.500V5c-3.500-.500-6.500-.200-9 1.500z M12 6.500V20")
    val PLAY = sign("M8 5l11 7-11 7z")
    val COG = sign("M12 6.500a5.500 5.500 0 1 0 0 11a5.500 5.500 0 1 0 0-11z M12 10.500a1.500 1.500 0 1 0 0 3a1.500 1.500 0 1 0 0-3z M12 3v3.500 M12 17.500V21 M3 12h3.500 M17.500 12H21 M5.600 5.600l2.500 2.500 M15.900 15.900l2.500 2.500 M18.400 5.600l-2.500 2.500 M8.100 15.900l-2.500 2.500")
    val FUEL = sign("M4.500 21V4h8.500v17 M3 21h11.500 M7 7.500h3.500v4H7z M13 12h2.500v5a2 2 0 0 0 4 0V9l-3-3")
    val ROAD = sign("M8 3L4 21 M16 3l4 18 M12 4v2.500 M12 10.500v3 M12 17.500V20")
    val SHARE = sign("M12 15V3.500 M8 7.500l4-4 4 4 M7 11H5v9.500h14V11h-2")
    val CHART = sign("M4 4v16h16 M7.500 15.500l4-5 3 3 5-6.500")

    val MOON = sign("M19.500 14.500A8 8 0 1 1 9.500 4.500a6.500 6.500 0 0 0 10 10z")

    private fun sign(path: String): ImageVector = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.White), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()
}

internal fun colourOf(level: Level) = when (level) {
    Level.NONE -> Ink.good
    Level.WATCH -> Ink.watch
    Level.OVER -> Ink.over
}

/** A page to scroll. On a wide screen it stays a readable width. */
@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

private val ROUND = RoundedCornerShape(16.dp)

private fun Modifier.card(edge: Color = EDGE_LINE) = fillMaxWidth().clip(ROUND)
    .background(Brush.verticalGradient(listOf(Color(0xFF1E242A), Ink.tile))).border(1.dp, edge, ROUND)

@Composable
fun Card(edge: Color? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.card(edge?.copy(alpha = .55f) ?: EDGE_LINE).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

/** An icon on a soft patch of its own color. */
@Composable
fun Badge(sign: ImageVector, colour: Color, size: Dp = 40.dp, off: Boolean = false) = Box(
    Modifier.size(size).background((if (off) Ink.grey else colour).copy(alpha = if (off) .08f else .15f), RoundedCornerShape(size * .3f)), contentAlignment = Alignment.Center,
) {
    Icon(sign, if (off) "Off" else null, Modifier.size(size * .58f), tint = if (off) Ink.dim else colour)
    // A line through it, with a dark edge so that it stands out from the icon.
    if (off) Canvas(Modifier.size(size * .58f)) {
        val end = Offset(this.size.width * .94f, this.size.height * .94f)
        val start = Offset(this.size.width * .06f, this.size.height * .06f)
        drawLine(Color(0xFF1C2126), start, end, this.size.width * .24f, StrokeCap.Round)
        drawLine(Ink.grey, start, end, this.size.width * .09f, StrokeCap.Round)
    }
}

@Composable
fun Pill(text: String, colour: Color) = Text(
    text, Modifier.background(colour.copy(alpha = .15f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 3.dp),
    color = colour, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
)

/** For names that come out of the lists and the car's own answer, such as "2017 Ford Edge 2.0L". They stay plain where they are kept, sent and compared. */
internal fun String.marked() = replace(Regex("\\bFord\\b(?!®| Motor Company)"), "Ford®")

/** Under the terms. EcoBoost is registered too. "Edge" is not marked: that was not confirmed. */
internal const val BRANDS = "Ford® and EcoBoost® are registered trademarks of Ford Motor Company, the US car maker. Edgetastic and EDGE-OBD are independent: not affiliated with, authorized, endorsed or sponsored by Ford Motor Company."

@Composable
fun Section(text: String) = Text(text, Modifier.padding(start = 4.dp, top = 10.dp), color = Ink.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)

@Composable
fun Dim(text: String) = Text(text, color = Ink.dim, fontSize = 13.sp, lineHeight = 18.sp)

/** Title and one line below it, beside the icon. */
@Composable
fun Heading(sign: ImageVector, title: String, note: String = "", colour: Color = Ink.cold, off: Boolean = false, end: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(sign, colour, off = off)
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink.text, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
            if (note.isNotEmpty()) Text(note, color = Ink.dim, fontSize = 13.sp, lineHeight = 17.sp)
        }
        end()
    }

/** Opens on a tap. Closed it says the most important in one line. [always] stays in sight below that. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Fold(
    sign: ImageVector, title: String, note: String, colour: Color = Ink.cold, start: Boolean = false, edge: Color? = null, value: String = "",
    pills: List<Pair<String, Color>> = emptyList(), always: (@Composable ColumnScope.() -> Unit)? = null, off: Boolean = false, content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(title) { mutableStateOf(start) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "turn")
    Column(Modifier.card(edge?.copy(alpha = .55f) ?: EDGE_LINE)) {
        Column(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) "Open" else "Closed" }.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Heading(sign, title, note, colour, off) {
                if (value.isNotEmpty()) Text(value, color = Ink.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Icon(Signs.DOWN, null, Modifier.size(22.dp).rotate(turn), tint = Ink.dim)
            }
            if (pills.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { for ((text, ink) in pills) Pill(text, ink) }
            always?.invoke(this)
        }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

/** A name on the left, what it says on the right. */
@Composable
fun Line(name: String, value: String, colour: Color = Ink.text, sign: ImageVector? = null) = Row(
    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    if (sign != null) Icon(sign, null, Modifier.size(18.dp), tint = colour)
    Text(name, Modifier.weight(1f), color = if (sign == null) Ink.dim else Ink.text, fontSize = 14.sp, lineHeight = 18.sp)
    if (value.isNotEmpty()) Text(value, color = colour, fontSize = 14.sp, fontWeight = FontWeight.Medium)
}

/** How much of something is used up. */
@Composable
fun Bar(part: Float, colour: Color, high: Dp = 7.dp) = Box(Modifier.fillMaxWidth().height(high).clip(RoundedCornerShape(50)).background(Color(0xFF30383F))) {
    Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(colour, RoundedCornerShape(50)))
}

@Composable
fun Main(text: String, sign: ImageVector? = null, enabled: Boolean = true, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) =
    Button(onClick, modifier, enabled, shape = RoundedCornerShape(12.dp)) {
        if (sign != null) Icon(sign, null, Modifier.padding(end = 8.dp).size(18.dp))
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }

/** Less loud than [Main]. */
@Composable
fun Quiet(text: String, colour: Color = MaterialTheme.colorScheme.primary, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, Modifier.height(38.dp), enabled, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 14.dp),
    colors = ButtonDefaults.buttonColors(containerColor = RAISED, contentColor = colour, disabledContainerColor = RAISED.copy(alpha = .5f)),
) { Text(text, fontSize = 14.sp, maxLines = 1) }

/** A brake disc that turns while something is being worked on. */
@Composable
fun Disk(what: String, size: Dp = 30.dp) {
    val turn = if (LocalInspectionMode.current) remember { mutableFloatStateOf(40f) } else rememberInfiniteTransition(label = "disk").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "disk")
    Canvas(Modifier.size(size).semantics { contentDescription = what }.graphicsLayer { rotationZ = turn.value }) {
        val r = this.size.minDimension / 2
        drawCircle(Brush.sweepGradient(listOf(Color(0xFF2A333B), Ink.cold, Color(0xFFEAFAFF), Color(0xFF2A333B))), r * .74f, style = Stroke(r * .5f))
        drawCircle(Ink.grey, r * .30f, style = Stroke(r * .1f))
        for (i in 0 until 8) {
            val angle = i * PI.toFloat() / 4
            drawCircle(Ink.back, r * .09f, center + Offset(cos(angle), sin(angle)) * (r * .74f))
        }
    }
}

/** A choice that drops down. */
@Composable
fun <T> Pick(options: List<T>, chosen: T, name: (T) -> String, enabled: Boolean, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.back).border(1.dp, EDGE_LINE, RoundedCornerShape(12.dp))
                .clickable(enabled, role = Role.DropdownList) { open = true }.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name(chosen), Modifier.weight(1f), color = if (enabled) Ink.text else Ink.dim, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Signs.DOWN, null, Modifier.size(22.dp), tint = Ink.dim)
        }
        DropdownMenu(open, { open = false }) {
            for (one in options) DropdownMenuItem(
                { Text(name(one), color = if (one == chosen) MaterialTheme.colorScheme.primary else Ink.text, fontSize = 16.sp) },
                { open = false; onPick(one) },
            )
        }
    }
}
