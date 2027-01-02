package com.edge.app

import android.view.Surface
import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edge.core.Cars
import com.edge.core.Phase
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The dials. Without [strip] only they are drawn, and the app puts the [DriveStrip] beside its pages. [toSettings] opens the page where the car is picked. */
@Composable
fun DriveScreen(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, actions: Actions, strip: Boolean = true, toSettings: () -> Unit = {}) {
    val view = LocalView.current
    // Once the trip is over the screen may go off, or it looks as if the recording went on, and the phone is empty by morning.
    val awake = live.demo || live.state.phase == Phase.RECORDING || live.state.phase == Phase.CONNECTING
    DisposableEffect(view, awake) {
        view.keepScreenOn = awake
        onDispose { view.keepScreenOn = false }
    }
    val d = live.drive
    val guide = Guides.of(live.car)
    val turn = phoneTurn()
    val topRight = turn == Surface.ROTATION_270
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sideways = !strip || maxWidth > maxHeight
        val single = sideways && inOneRow(guide, if (strip) maxWidth - SIDE else maxWidth, maxHeight)
        if (sideways) Row(Modifier.fillMaxSize()) {
            if (single && guide.dials.size == 3) StaggeredSideways(live, guide, Modifier.weight(1f).fillMaxHeight().padding(start = if (topRight) 4.dp else outerEdge(false), end = if (topRight) outerEdge(true) else 4.dp), topRight)
            else if (single) Column(Modifier.weight(1f).fillMaxHeight().padding(start = outerEdge(false), end = APART)) {
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Dials(d, guide, guide.dials, guide.dials.size, APART, Modifier.fillMaxWidth(), 0.dp) }
                // The same small dials as upright, cut by the lower edge of the screen: the owner's wish of 2026-12-27.
                Row(Modifier.height(this@BoxWithConstraints.maxHeight * HILLS).fillMaxWidth(), Arrangement.spacedBy(APART)) {
                    extras(live).let { (battery, misfires, load) -> listOf(load, misfires, battery) }.forEachIndexed { i, one -> EdgeDial(one, Edge.BOTTOM, Modifier.weight(1f).fillMaxHeight().asked(Ask(small = 2 - i), Edge.BOTTOM), i) }
                }
            } else Dials(d, guide, guide.dials, if (guide.dials.size == 3) 3 else guide.dials.size / 2, 0.dp, Modifier.weight(1f).fillMaxHeight())
            if (strip) Column(Modifier.width(SIDE).fillMaxHeight()) {
                if (live.demo) SimulatedBanner(true)
                DriveStrip(live, stale, adapter, actions, Modifier.weight(1f), !single, toSettings)
            }
        } else Column(Modifier.fillMaxSize().padding(PAGE_EDGE), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val three = guide.dials.size == 3
            // On a drive it stands in a free corner. Before one it may need a button and the whole width.
            val aside = three && (live.demo || live.running && adapter != AdapterStatus.NEEDS_PERMISSION)
            if (!aside) StatusLine(live, stale, adapter, actions, 18.sp)
            if (live.state.phase != Phase.RECORDING && !live.demo) Hint(adapter, toSettings)
            if (three) Staggered(live, guide, Modifier.weight(1f).fillMaxWidth(), turn == Surface.ROTATION_180, aside && statusText(live, stale, adapter).length > SHORT) { if (aside) Box(Modifier.padding(top = if (live.demo) 4.dp else 0.dp)) { StatusLine(live, stale, adapter, actions, 14.sp, TextAlign.Center) } }
            else {
                Dials(d, guide, guide.dials, 2, 4.dp, Modifier.weight(1f).fillMaxWidth())
                Extras(live, false)
            }
        }
        val news by Notice.now.collectAsStateWithLifecycle()
        if (!live.demo) news?.let {
            // Sideways it stands small in the free corner over one of the small dials, so that no large dial loses its number.
            NewsCard(it, Modifier.align(if (!sideways) Alignment.BottomCenter else if (topRight) Alignment.BottomEnd else Alignment.TopEnd), small = sideways)
        }
    }
}

/**
 * Three dials upright: left, right, left, each reaching into the gap beside the one above. So they are a third larger than two to a row.
 * What else there is stands on small dials cut in half by the edge of the screen, in the room they leave free, each warning beside its dial. The owner's wish of 2026-12-25.
 * With the phone upside down, [over], the last dial is the upper one and all stand on the other side, so that each stays at its place on the glass.
 */
@Composable
private fun Staggered(live: Runner.Live, guide: CarGuide, modifier: Modifier, over: Boolean, long: Boolean, status: @Composable () -> Unit) = BoxWithConstraints(modifier) {
    // Each dial has a pointer that reaches out of it. The page itself keeps a part of its room free, on both sides.
    val left = POINTER
    // Upside down the upper dial is one whose pointer reaches out at the top.
    val top = if (over) POINTER else 0.dp
    val place = remember(maxWidth, maxHeight, top) { upright(maxWidth.value, (maxHeight - top).value) }
    val side = place.side.dp
    val free = maxWidth - left - side // Also where the right dial begins.
    val (battery, misfires, load) = extras(live)
    fun row(which: Int) = if (over) 2 - which else which
    fun onLeft(which: Int) = (which % 2 == 0) != over
    CompositionLocalProvider(Bare provides true) {
        guide.dials.forEachIndexed { i, what -> CarDial(what, live.drive, guide, Modifier.offset(if (onLeft(i)) left else free, top + (place.step * row(i)).dp).size(side)) }
    }
    // Each stands at the height of the middle of its dial, cut in half by the edge of the screen.
    @Composable
    fun Beside(which: Int, one: Extra) {
        val right = onLeft(which) // Of the dial.
        val above = if (row(which) == 0) status else ({})
        val warning = warningAt(guide.dials[which], live.drive)
        val radius = minOf(free + PAGE_EDGE - FROM_DIAL, side / 2 - FOR_WORDS)
        Box(
            Modifier.offset(if (right) left + side else 0.dp, top + (place.step * row(which)).dp).size(free, side)
                .padding(start = if (right) FROM_DIAL else 0.dp, end = if (right) 0.dp else FROM_DIAL),
        ) {
            // More than a word reaches over the falling side of the dial and stands higher: it must not run into the small dial.
            if (long && row(which) == 0) Box(
                Modifier.align(if (right) Alignment.TopEnd else Alignment.TopStart).offset(y = (-6).dp).wrapContentWidth(if (right) Alignment.End else Alignment.Start, unbounded = true)
                    .width(free + WIDER).padding(start = if (right) 0.dp else 6.dp, end = if (right) 6.dp else 0.dp),
            ) { above() }
            else Box(Modifier.align(Alignment.TopCenter).padding(top = 4.dp)) { above() }
            // Its middle is the very edge of the screen: the page keeps a little free there.
            EdgeDial(one, if (right) Edge.RIGHT else Edge.LEFT, Modifier.align(if (right) Alignment.CenterEnd else Alignment.CenterStart).offset(x = if (right) PAGE_EDGE else -PAGE_EDGE).size(radius, radius * 2).asked(Ask(small = 2 - which), if (right) Edge.RIGHT else Edge.LEFT), which)
        }
        // The pointers of the long-term trim and of the boost asked for reach out of their dials, and can stand low.
        val all = remember(place, radius, over) {
            (0..2).flatMap { i ->
                val middle = top.value + place.step * row(i) + side.value / 2
                val onLeft = onLeft(i)
                listOf(
                    Round((if (onLeft) left else free).value + side.value / 2, middle, side.value / 2 + reachOf(guide.dials[i])),
                    Round((if (onLeft) maxWidth + PAGE_EDGE else -PAGE_EDGE).value, middle, radius.value),
                )
            }
        }
        WarningBeside(warning, all, which * 2, maxWidth.value, maxHeight.value)
    }
    Beside(0, load)
    Beside(1, misfires)
    Beside(2, battery)
}

/** How far the pointer on the rim reaches out of a dial where a warning could stand. */
private fun reachOf(what: Show) = if (what == Show.FUEL || what == Show.SLIP_AND_BOOST) OVER_RIM.value else 0f

/** A warning in two words with its sign, in the free room beside the dial [own] of [all]. It touches none of them. */
@Composable
private fun WarningBeside(warning: Warning, all: List<Round>, own: Int, pageWide: Float, pageHigh: Float) {
    if (warning.text.isEmpty()) return
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    fun letters(scale: Float) = with(density) { (WARNING_LETTERS * scale).toSp() }
    val (name, word) = warning.text.substringBeforeLast(' ') to warning.text.substringAfterLast(' ')
    // The room of the dials is always the same, so this is looked for once and not with each reading.
    val (spot, wide, high) = remember(warning.text, all, density) {
        val both = listOf(name, word).map { measurer.measure(it, TextStyle(fontSize = letters(1f), lineHeight = letters(1.15f), fontWeight = FontWeight.Bold)).size }
        val wide = with(density) { both.maxOf { it.width }.toDp() }.value + WARNING_SIGN.value + 6
        val high = maxOf(with(density) { both.sumOf { it.height }.toDp() }.value, WARNING_SIGN.value)
        Triple(spotFor(wide, high, all[own], all - all[own], pageWide, pageHigh), wide, high)
    }
    val colour = when (warning.level) {
        Level.OVER -> Ink.over
        Level.WATCH -> Ink.watch
        Level.NONE -> Ink.text // Words only, such as a cold engine that warms up.
    }
    Row(
        Modifier.offset((spot.x - wide * spot.scale / 2).dp, (spot.y - high * spot.scale / 2).dp).requiredSize((wide * spot.scale).dp, (high * spot.scale).dp)
            .spinsLevel("warning $own").semantics(mergeDescendants = true) {},
        Arrangement.spacedBy((4 * spot.scale).dp), Alignment.CenterVertically,
    ) {
        Icon(warning.sign, null, Modifier.size(WARNING_SIGN * spot.scale), tint = colour)
        Column { for (one in listOf(name, word)) Text(one, color = colour, fontSize = letters(spot.scale), lineHeight = letters(spot.scale * 1.15f), fontWeight = FontWeight.Bold, letterSpacing = 0.sp, maxLines = 1, softWrap = false) }
    }
}

/**
 * The same with the phone sideways. Every dial stays at its place on the glass and only turns level, and so do the small ones at the edges of the screen:
 * [lying]. With the phone's top to the left that is low, high, low, and with its top to the right the third comes first: high, low, high. The owner's wish of 2026-12-28.
 */
@Composable
private fun StaggeredSideways(live: Runner.Live, guide: CarGuide, modifier: Modifier, topRight: Boolean) = BoxWithConstraints(modifier) {
    // The pointers that reach out of the high dials need room at the upper edge. To the outer side the page keeps it free.
    val top = OVER_RIM
    val low = 4.dp
    val place = remember(maxWidth, maxHeight) { Stagger((maxHeight - top - low).value, maxWidth.value, Stagger.MOST_SIDEWAYS) }
    val side = place.side.dp
    val free = maxHeight - top - low - side
    val radius = minOf(maxHeight * HILLS, free - FROM_DIAL + low)
    val (battery, misfires, load) = extras(live)
    val spots = remember(topRight) { List(3) { lying(it, topRight) } }
    CompositionLocalProvider(Bare provides true) {
        guide.dials.forEachIndexed { i, what -> CarDial(what, live.drive, guide, Modifier.offset((place.step * spots[i].from).dp, if (spots[i].high) top else top + free).size(side)) }
    }
    // Cut in half by the edge of the screen above a low dial and below a high one: the same edge of the phone as upright.
    for ((i, one) in listOf(load, misfires, battery).withIndex()) {
        val middle = (place.step * spots[i].from).dp + side / 2
        EdgeDial(one, if (spots[i].high) Edge.BOTTOM else Edge.TOP, Modifier.offset(middle - radius, if (spots[i].high) maxHeight - radius else 0.dp).size(radius * 2, radius).asked(Ask(small = 2 - i), if (spots[i].high) Edge.BOTTOM else Edge.TOP), i)
    }
    val all = remember(place, radius, spots) {
        spots.flatMapIndexed { i, spot ->
            val middle = place.step * spot.from + side.value / 2
            listOf(Round(middle, (if (spot.high) top else top + free).value + side.value / 2, side.value / 2 + reachOf(guide.dials[i])), Round(middle, if (spot.high) maxHeight.value else 0f, radius.value))
        }
    }
    guide.dials.forEachIndexed { i, what -> WarningBeside(warningAt(what, live.drive), all, i * 2, maxWidth.value, maxHeight.value) }
}

/** The dials upright on a page [wide] and [high]. As large as if only the left ones had a pointer: the room for the right one's comes from the gap between them. */
internal fun upright(wide: Float, high: Float): Stagger {
    val one = wide - POINTER.value
    val both = one - POINTER.value
    return Stagger(both, high, Stagger.MOST * one / both)
}

/**
 * The largest three dials that fit into a room of [width] and [height] when they stand left, right, left. [side] is how wide each is, and
 * each stands [step] lower than the one above. None touches another.
 */
internal class Stagger(private val width: Float, private val height: Float, most: Float = MOST) {
    val side: Float
    val step: Float

    init {
        var fits = 0f
        var tooLarge = width * most
        if (height(tooLarge) <= height) fits = tooLarge
        else for (i in 1..20) {
            val middle = (fits + tooLarge) / 2
            if (height(middle) <= height) fits = middle else tooLarge = middle
        }
        side = fits
        step = maxOf(least(side), (height - side) / 2) // What is left over goes between them.
    }

    private fun height(side: Float) = 2 * least(side) + side

    /** How much lower the next one has to stand at least. */
    private fun least(side: Float): Float {
        val (reach, aside) = side + GAP to width - side
        return maxOf(sqrt((reach * reach - aside * aside).coerceAtLeast(0f)), reach / 2) // The first and the third are on the same side.
    }

    companion object {
        /** More of the width would leave no room for words beside a dial. */
        const val MOST = .68f

        /** Sideways the words stand in a strip of their own, and only the small dials need room. */
        const val MOST_SIDEWAYS = .75f

        /** So much that the pointer that reaches out of a dial does not touch the next one. */
        const val GAP = 10f
    }
}

/** Whether the three dials are as large with the names of the pages below them, [tabs] high, as without. A short phone needs that room for the dials. */
internal fun roomForTabs(guide: CarGuide, width: Dp, height: Dp, tabs: Dp): Boolean {
    val (wide, high) = (width - PAGE_EDGE * 2).value to (height - PAGE_EDGE * 2).value
    return guide.dials.size == 3 && upright(wide, high - tabs.value).side == upright(wide, high).side
}

/** The room between dials in one row, and beside the outer ones. */
private val APART = 12.dp

/** How far the small dials stand from a dial, and the room above and below them for a line of words. */
private val FROM_DIAL = 10.dp
private val FOR_WORDS = 34.dp

/** How much further a longer message reaches to the left than the small dial below it, and how many letters are still a short one. */
private val WIDER = 36.dp
private const val SHORT = 16

/** The two words of a warning beside a dial, and its sign. */
private val WARNING_LETTERS = 15.dp
private val WARNING_SIGN = 26.dp

/** Free around the page when the phone is upright. */
private val PAGE_EDGE = 4.dp

/** What a pointer that reaches out of a dial needs beside it, on top of [PAGE_EDGE]. */
private val POINTER = OVER_RIM - PAGE_EDGE

/** [APART], less what the camera at this edge of the phone already keeps free, but room for the pointer: the page is cut off at its edge. */
@Composable
private fun outerEdge(right: Boolean): Dp {
    val kept = WindowInsets.safeDrawing.asPaddingValues().run { if (right) calculateRightPadding(LayoutDirection.Ltr) else calculateLeftPadding(LayoutDirection.Ltr) }
    return (APART - kept).coerceAtLeast(OVER_RIM)
}

/** How high the small dials below the others are when the phone is held sideways, as a part of the screen. It was .27: way too big, the owner said on 2026-12-28. */
private const val HILLS = .2f

/** The strip beside the dials when the phone is held sideways. */
internal val SIDE = 76.dp

/**
 * Three or four dials beside each other are at least as large as in two rows on a long phone, and stand evenly with their words below. The
 * owner asked for that on 2026-12-25. Six would be a third smaller, so they keep two rows. [width] is the room without the strip.
 */
internal fun inOneRow(guide: CarGuide, width: Dp, height: Dp) = width / guide.dials.size >= height * .45f

/** What stands above and below the dials when the phone is upright. Without [extras] those stand below the dials here too. */
@Composable
internal fun DriveStrip(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, actions: Actions, modifier: Modifier, extras: Boolean, toSettings: () -> Unit = {}) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        StatusLine(live, stale, adapter, actions, if (live.scenario != null) 11.sp else 13.sp)
        if (live.state.phase != Phase.RECORDING && !live.demo) Hint(adapter, toSettings)
        if (extras) Extras(live, true)
    }

/** All tiles are the same size, so the dials of another car can use it at once instead of staying empty until they are measured. */
private val TileSize = staticCompositionLocalOf { mutableStateOf(IntSize.Zero) }

/** The [dials] of a car. Each row is full. */
@Composable
internal fun Dials(d: DriveView, guide: CarGuide, dials: List<Show>, perRow: Int, gap: Dp, modifier: Modifier, above: Dp = gap / 2) {
    val tile = remember { mutableStateOf(IntSize.Zero) }
    // No tile is higher than its dial and two lines need. What is left over goes evenly above, between and below the rows.
    Column(modifier, verticalArrangement = Arrangement.SpaceEvenly) {
        dials.chunked(perRow).forEach { row ->
            Row(Modifier.weight(1f, fill = false).padding(vertical = above).atMost((if (dials.any { it.parts.isNotEmpty() }) SHARED else TALL) / perRow).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { what -> CompositionLocalProvider(TileSize provides tile) { CarDial(what, d, guide, Modifier.weight(1f).fillMaxHeight()) } }
            }
        }
    }
}

/** The height a dial and two lines need, in parts of its width. */
private const val TALL = 1.22f

/** The same for a shared dial with only a warning below it. */
private const val SHARED = 1.10f

/** All the height there is, but no more than [part] of the width. */
private fun Modifier.atMost(part: Float) = layout { inside, space ->
    val placed = inside.measure(space.copy(minHeight = 0, maxHeight = minOf(space.maxHeight, (space.maxWidth * part).roundToInt())))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** Only the dial and the numbers around it: the warning stands elsewhere. */
internal val Bare = staticCompositionLocalOf { false }

private class Warning(val text: String, val level: Level, val sign: ImageVector = Signs.WARNING)

private const val WARMS_UP = "Warming up"

/** What is wrong with the readings of a shared dial. */
private fun warningAt(what: Show, d: DriveView): Warning {
    fun high(name: String, level: Level, sign: ImageVector) = Warning(warning(level, "HIGH").let { if (it.isEmpty()) "" else "$name $it" }, level, sign)
    return when (what) {
        Show.TEMPERATURES -> Warning(temperatureWarning(d), maxOf(d.coolantLevel, d.transLevel), Signs.THERMO)
        Show.SLIP_AND_BOOST -> high("Slip", d.slipLevel, Signs.COG)
        Show.FUEL -> if (d.trimLevel == Level.NONE && d.trimWarmsUp) Warning(WARMS_UP, Level.NONE, Signs.THERMO)
        else high(if (d.bank2Leads) "Trim bank 2" else "Trim", d.trimLevel, Signs.FUEL)
        else -> Warning("", Level.NONE) // The others say it below their dial.
    }
}

/** One dial with its words. Which ones a car has is in its [CarGuide]. */
@Composable
internal fun CarDial(what: Show, d: DriveView, guide: CarGuide, place: Modifier) {
    val modifier = place.spinsLevel(what).asked(Ask(what), round = Bare.current)
    val gauges = guide.gauges
    val limits = guide.limits
    val usual = expected(what, d)
    when (what) {
        Show.TEMPERATURES -> if (!guide.shows(Show.TRANSMISSION)) Frame(
            emptyList(), warningAt(what, d).text, warningAt(what, d).level, modifier,
            listOf(Other("Coolant", degrees(d.coolant).let { if (it == DASH) it else it + Units.name("°C").last() }, ICE, Part.COOLANT in d.old)), Signs.THERMO,
        ) { place, others ->
            SharedDial(
                "", listOf(Other("${if (d.oilTold) "Oil" else "Intake"} ${Units.name("°C")}", bare(if (d.oilTold) d.oil else Reading(d.intake)), if (d.oilTold) OIL else CHROME, (if (d.oilTold) Part.OIL else Part.INTAKE) in d.old)), others, gauges.coolant.heat, listOf(Hand(Units.value("°C", d.coolant.value), ICE)), 0, d.coolantLevel,
                Usual.on(gauges.coolant, usual), place,
                // Many of these engines do not tell their oil temperature. The air into the engine takes its place.
                rings = listOf(if (d.oilTold) Ring(gauges.coolant.heat, Units.value("°C", d.oil.value), null, gauges.oil.colour(d.oil.value), OIL) else Ring(gauges.intake.heat, Units.value("°C", d.intake), null, CHROME)),
                rim = Units.value("°C", d.intake).takeIf { d.oilTold },
            )
        } else Frame(emptyList(), warningAt(what, d).text, warningAt(what, d).level, modifier, listOf(Other("Coolant", degrees(d.coolant).let { if (it == DASH) it else it + Units.name("°C").last() }, ICE, Part.COOLANT in d.old)), Signs.THERMO) { place, others ->
            val gauge = if (d.transLeads) gauges.trans else gauges.coolant
            SharedDial(
                "Temp ${Units.name("°C")}", listOf(Other("Oil", bare(d.oil), OIL, Part.OIL in d.old), Other("Trans", bare(d.trans), TRANS, Part.TRANS in d.old)), others, gauge.heat,
                listOf(Hand(Units.value("°C", d.coolant.value), ICE), Hand(Units.value("°C", d.trans.value), TRANS)),
                if (d.transLeads) 1 else 0, maxOf(d.coolantLevel, d.transLevel), Usual.on(gauge, usual), place,
                rings = listOf(
                    // The owner wants engine oil outside and transmission oil inside.
                    Ring(gauge.heat, Units.value("°C", d.oil.value), null, gauges.oil.colour(d.oil.value), OIL, lead = 20f),
                    Ring(gauge.heat, Units.value("°C", d.trans.value), null, gauges.trans.colour(d.trans.value), TRANS, lead = 10f),
                ),
                rim = Units.value("°C", d.intake), // Intake air, without a name or a number: the owner wants only the arrow.
            )
        }
        Show.SLIP_AND_BOOST -> if (!guide.shows(Show.CONVERTER_SLIP)) Frame(emptyList(), "", Level.NONE, modifier, listOf(Other("Boost PSI", show(psi(d.boost)), ICE, Part.BOOST in d.old))) { place, others ->
            // Spark timing inside: the engine computer takes it back when the engine is about to knock.
            val gauge = if (d.boostAtTurbo) gauges.boostAtTurbo else gauges.boostInManifold
            SharedDial(
                "", listOf(Other("Spark °", show(d.spark), TIMING, Part.SPARK in d.old)), others, gauge, listOf(Hand(psi(d.boost), ICE)), 0, Level.NONE, Usual.on(gauge, expected(Show.BOOST, d)), place,
                rings = listOf(Ring(gauges.spark, d.spark, null, TIMING)), line = psi(d.boostMost), rim = psi(d.boostTarget),
            )
        } else Frame(emptyList(), warningAt(what, d).text, d.slipLevel, modifier, listOf(Other("Boost PSI", show(psi(d.boost)), ICE, Part.BOOST in d.old)), Signs.COG) { place, others ->
            // Boost on the needle and slip inside, the owner's wishes of 2026-12-28. The pointer on the rim is what the engine asks for, the white line across the scale the most of this drive: of 2026-12-29. From 0: less than that is no boost.
            val slip = if (d.slipLevel != Level.NONE) gauges.slipFault else gauges.slip
            SharedDial(
                "", listOf(Other("Converter Slip", show(d.slip.value), CHROME, Part.SLIP in d.old)), others, gauges.boostAtTurbo, listOf(Hand(psi(d.boost), ICE)), 0, d.slipLevel, Usual.on(gauges.boostAtTurbo, usual), place,
                rings = listOf(Ring(slip, d.slip.value, null, slip.colour(d.slip.value), broad = true, zero = 0.0)), line = psi(d.boostMost), rim = psi(d.boostTarget),
            )
        }
        Show.FUEL -> Frame(
            emptyList(), warningAt(what, d).text, d.trimLevel, modifier,
            if (guide.twoBanks) listOf(Other("Trim 1", show(d.trimTotal, signed = true), ICE, Part.TRIM in d.old), Other("Trim 2", show(d.trimBank2, signed = true), ICE, Part.TRIM_2 in d.old)) else listOf(Other("Fuel Trim", show(d.trimTotal, signed = true), ICE, Part.TRIM in d.old)), Signs.FUEL,
        ) { place, others ->
            SharedDial(
                "", listOf(Other("Rail PSI", show(kpsi(d.rail.value)?.let { Math.round(it * 100) * 10.0 }), CHROME, Part.RAIL in d.old)), others, gauges.trim, listOf(Hand(d.trimTotal, ICE), Hand(d.trimBank2, ICE)), if (d.bank2Leads) 1 else 0, d.trimLevel,
                Usual.on(gauges.trim, usual), place, d.trimLongRange, listOf(Ring.asked(gauges.rail, kpsi(d.railTarget.value), kpsi(d.rail.value), CHROME)),
                waits = d.trimLevel == Level.NONE,
                rim = d.trimLong, // What the engine computer has learned, beside the needle that shows long and short together. Without a number: the owner wants only the pointer.
            )
        }
        Show.COOLANT -> Tile("Coolant", gauges.coolant, d.coolant.value, 0, "°C", perMinute(d.coolantPerMinute), "HOT", d.coolantLevel, modifier, usual)
        Show.TRANSMISSION -> Tile("Transmission", gauges.trans, d.trans.value, 0, "°C", perMinute(d.transPerMinute), "HOT", d.transLevel, modifier, usual)
        Show.BOOST -> Tile(
            "Boost", if (d.boostAtTurbo) gauges.boostAtTurbo else gauges.boostInManifold, psi(d.boost), 1, "PSI", target(psi(d.boostTarget), 1), "", Level.NONE, modifier, usual,
            target = psi(d.boostTarget),
        )
        Show.FUEL_RAIL -> Tile("Fuel rail", gauges.rail, kpsi(d.rail.value), 2, K_PSI, target(kpsi(d.railTarget.value), 2), "", Level.NONE, modifier, usual, target = kpsi(d.railTarget.value))
        Show.FUEL_TRIM -> Tile("Fuel trim", gauges.trim, d.trimTotal, 0, "%", trimParts(d), "HIGH", d.trimLevel, modifier, usual, signed = true, bars = d.trimLongRange)
        Show.BATTERY -> Tile("Battery", gauges.volts, d.volts, 1, "V", "", "LOW", d.voltsLevel, modifier, usual, judged = d.engineRunning)
        Show.ENGINE_SPEED -> Tile("Engine speed", gauges.rpm, d.rpm, 0, "rpm", "scale in 1000", "", Level.NONE, modifier, usual)
        Show.GEAR -> Tile("Gear", gauges.gear, d.gear.value, 0, "", "asked for ${d.gearAsked ?: DASH}", "HIGH", d.gearLevel, modifier, usual, target = d.gearAsked?.toDouble())
        Show.CONVERTER_SLIP -> Tile(
            "Converter Slip", if (d.slipLevel != Level.NONE) gauges.slipFault else gauges.slip, d.slip.value, 0, "rpm",
            if (d.converterOpen) "converter open" else target(d.slipTarget, 0), "HIGH", d.slipLevel, modifier, usual, // No mark: the owner wants the bar alone to show where it should be.
        )
        Show.SPARK -> Tile("Spark timing", gauges.spark, d.spark, 0, "°", "", "", Level.NONE, modifier, usual)
        Show.INTAKE_AIR -> Tile("Intake air", gauges.intake, d.intake, 0, "°C", "", "", Level.NONE, modifier, usual)
    }
}

private fun trimParts(d: DriveView) =
    if (d.trimLevel == Level.NONE && d.trimWarmsUp) "warming up"
    else if (d.trimBank2 != null) "bank 2 ${show(d.trimBank2, signed = true)}"
    else "short ${show(d.trimShort, signed = true)}, long ${show(d.trimLong, signed = true)}"

/** The color also comes in words, and only when something is wrong: the owner wants no other explanations at the dials. */
internal fun warning(level: Level, over: String) = when (level) {
    Level.NONE -> ""
    Level.WATCH -> "WATCH"
    Level.OVER -> over
}

private fun degrees(reading: Reading) =
    if (reading.value == null) DASH else "${show(Units.value("°C", reading.value))}°"

/** Without the degree sign, for the middle of a dial whose title has the unit. */
private fun bare(reading: Reading) = degrees(reading).removeSuffix("°")

/** Which one is too hot. */
internal fun temperatureWarning(d: DriveView) =
    warning(maxOf(d.coolantLevel, d.transLevel), "HOT").let { if (it.isEmpty()) "" else "${if (d.transLeads) "Trans" else "Coolant"} $it" }

private fun perMinute(value: Double?) = if (value == null) "" else "${show(Units.size("°C", value), 1, signed = true)}\u00A0${Units.name("°C")}/min"

private fun target(value: Double?, decimals: Int) = if (value == null) "" else "target ${show(value, decimals)}"

@Composable
private fun Tile(
    title: String, gauge: Gauge, value: Double?, decimals: Int, unit: String, response: String, over: String, level: Level,
    modifier: Modifier, usual: ClosedFloatingPointRange<Double>?, signed: Boolean = false, judged: Boolean = true, target: Double? = null,
    bars: ClosedFloatingPointRange<Double>? = null,
) = Frame(
    response.split(", ").filter(String::isNotEmpty).map { it to Ink.text }, warning(level, over), level, modifier,
) { place, _ ->
    val shown = Units.value(unit, value)
    Dial(title, if (unit == "°C") gauge.heat else gauge, shown, show(shown, decimals, signed), Units.name(unit), level, judged, target, Usual.on(gauge, usual), place, bars)
}

/**
 * A dial with its words below it, each part of [response] in its own color, or beside it where there is more width. [warning] is empty when
 * all is well. A dial with [others] has their names and numbers inside instead, and only a warning below.
 */
@Composable
private fun Frame(response: List<Pair<String, Color>>, warning: String, level: Level, modifier: Modifier, others: List<Other> = emptyList(), sign: ImageVector = Signs.WARNING, dial: @Composable (Modifier, List<Other>) -> Unit) {
    if (Bare.current) {
        Box(modifier) { dial(Modifier.fillMaxSize(), others) }
        return
    }
    val colour = when (level) {
        Level.NONE -> Ink.text
        Level.WATCH -> Ink.watch
        Level.OVER -> Ink.over
    }
    // Kept from the last layout and not asked for anew with each reading: that made the needles stutter.
    var size by TileSize.current
    val density = LocalDensity.current
    Box(modifier.onSizeChanged { size = it }) {
        if (size == IntSize.Zero) return@Box
        // Sized from the tile, not from the phone's text setting, so nothing is cut off.
        val wide = size.width > size.height * 1.25f
        val gap = with(density) { 2.dp.toPx() }
        val textWidth = if (wide) size.width - size.height - gap else size.width.toFloat()
        val middle = with(density) { (if (wide) minOf(textWidth / 11f, size.height * .068f).coerceAtLeast(10.dp.toPx()) else minOf(textWidth / 14f, size.height * .07f)).toSp() }
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            dial(Modifier.width(with(density) { size.height.toDp() }).fillMaxHeight(), others)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (response.isNotEmpty()) Words(together(response, "\n"), Ink.text, middle, response.size)
                if (warning.isNotEmpty()) Signed(warning, sign, colour, middle, 2)
            }
        } else Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            dial(Modifier.weight(1f, fill = false).fillMaxWidth(), others) // With room to spare the words stay right below the dial.
            // The lines are there also when they are empty, so that all dials are equal in size, stand level and stay where they are.
            if (others.isEmpty()) Words(together(response, ", "), Ink.text, middle, 1)
            Signed(warning, sign, colour, middle, 1)
        }
    }
}

private fun together(parts: List<Pair<String, Color>>, between: String) = buildAnnotatedString {
    parts.forEachIndexed { i, (text, colour) -> if (i > 0) append(between); withStyle(SpanStyle(colour)) { append(text) } }
}

/** A warning with its sign. The sign is as high as the line, so that a warning does not move the dial. */
@Composable
private fun Signed(text: String, sign: ImageVector, colour: Color, size: TextUnit, lines: Int) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
    if (text.isNotEmpty()) Icon(sign, null, Modifier.size(with(LocalDensity.current) { (size * 1.12f).toDp() }), tint = colour)
    Words(AnnotatedString(text), colour, size, lines)
}

@Composable
private fun Words(text: AnnotatedString, colour: Color, size: TextUnit, lines: Int) =
    Text(text, color = colour, fontSize = size, lineHeight = size * 1.15f, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
private fun StatusLine(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, actions: Actions, size: TextUnit, align: TextAlign = TextAlign.Start) {
    val recording = live.state.phase == Phase.RECORDING
    Beside(size < 14.sp && !recording && !live.demo) { words ->
        // The first drive of a car nobody knows yet: the dials are those for any car until it is picked.
        val context = LocalContext.current
        val unknown = remember { AppSettings(context) }.follow { carUnknown }
        val pick = recording && !live.demo && unknown && live.car === Cars.ANY
        Text(
            statusText(live, stale, adapter, size < 14.sp) + if (pick) "\nPick your car in Settings." else "", words, textAlign = align,
            color = if (recording && !stale) Ink.text else Ink.dim, fontSize = size, lineHeight = size * 1.2f, maxLines = (if (size < 18.sp) 4 else 2) + if (pick) 2 else 0, overflow = TextOverflow.Ellipsis,
        )
        // Shown only when nothing is being recorded, so there is nothing to tap on a drive.
        if (!recording && !live.demo) {
            val tight = if (size < 14.sp) PaddingValues(horizontal = 8.dp) else ButtonDefaults.ContentPadding // Beside the dials there is little room.
            if (adapter == AdapterStatus.NEEDS_PERMISSION) Button(actions::allowAdapter, contentPadding = tight) { Text("Allow", maxLines = 1, softWrap = false) }
            else if (adapter == AdapterStatus.READY && !live.running) Button(actions::startRecording, contentPadding = tight) { Text("Start", maxLines = 1, softWrap = false) }
        }
    }
}

/** Words and then a button: beside each other, or [below] each other where both do not fit. */
@Composable
private fun Beside(below: Boolean, content: @Composable (words: Modifier) -> Unit) =
    if (below) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { content(Modifier) }
    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { content(Modifier.weight(1f)) }

/** What to put right before a drive, once the adapter is in. */
@Composable
private fun Hint(adapter: AdapterStatus, toSettings: () -> Unit) {
    val context = LocalContext.current
    val unknown = remember { AppSettings(context) }.follow { carUnknown }
    if (unknown && adapter != AdapterStatus.NEEDS_PERMISSION) {
        Text("Your car did not say what it is. Tap to pick it.", Modifier.clickable(role = Role.Button, onClick = toSettings).padding(vertical = 6.dp), color = Ink.cold, fontSize = 15.sp)
        return
    }
    val text = when {
        adapter == AdapterStatus.NEEDS_PERMISSION -> "Tick \"always\" when the phone asks. Then a loose plug does not end the recording."
        adapter == AdapterStatus.READY && !batteryFree(context) -> "Battery saving may stop a recording when the screen is off. See Settings, Phone."
        else -> return
    }
    Text(text, color = Ink.watch, fontSize = 15.sp)
}

/** True when Android leaves the app alone while the screen is off. */
fun batteryFree(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

/** [narrow]: beside the dials, where the number of the scenario would take a line that is needed. The yellow bar says its name. */
fun statusText(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, narrow: Boolean = false): String {
    val state = live.state
    if (state.phase == Phase.ERROR) return state.message.ifEmpty { "Something went wrong." }
    if (!live.running) return when (adapter) {
        AdapterStatus.NONE -> "No adapter. Plug it in, or pick a Bluetooth one in Settings."
        AdapterStatus.BLUETOOTH_OFF -> "Bluetooth is off on this phone."
        AdapterStatus.NEEDS_PERMISSION -> "The phone needs your OK to use the adapter."
        AdapterStatus.READY -> if (live.resting) "Car off, in standby. Records when it drives." else "Not recording."
    }
    val word = if (live.demo) "Demo recording" else "Recording"
    return when (state.phase) {
        // In the demo it says how to get to the next part, and there what to look at.
        Phase.RECORDING -> if (stale) "$word. No new readings." else live.scenario?.let { if (narrow) it.look else "${live.scene} of ${live.scenes - 1}. ${it.look}" } ?: if (live.scenes > 1) "Demo" else word
        Phase.CONNECTING -> state.message.ifEmpty { "Connecting." }
        Phase.WAITING -> if ("saved" in state.message || state.message.isEmpty()) state.message.ifEmpty { "Waiting for the car." } else "Not recording. ${state.message}"
        else -> if (adapter == AdapterStatus.NEEDS_PERMISSION) "The phone needs your OK to use the adapter."
        else state.message.ifEmpty { "Looking for the adapter." }
    }
}

/** What has no dial: the battery or how hard the engine works, the misfires or the intake air, and how hard engine and transmission work together. */
internal fun extras(live: Runner.Live): List<Extra> {
    val d = live.drive
    val guide = Guides.of(live.car)
    val work = if (guide.shows(Show.ENGINE_SPEED)) Extra("Speed", Units.text("km/h", d.speed)) else Extra("Engine", "${show(d.rpm)} rpm")
    val low = d.voltsLevel != Level.NONE
    val most = d.misfiresBy.maxOfOrNull { it ?: 0 } ?: 0
    val battery = Extra(
        if (low) "Batt LOW" else "Battery", "${show(d.volts, if (d.voltsFine) 2 else 1)} V", if (!low) (if (Part.VOLTS in d.old) OLD else Ink.text) else if (d.voltsLevel == Level.WATCH) Ink.watch else Ink.over, voltRing(d.past),
        cell = guide.ownReadings || d.charge != null, charge = d.charge, chargeOld = Part.CHARGE in d.old, chargeAsked = live.state.phase == Phase.CONNECTING || live.state.phase == Phase.RECORDING, // Other cars do not tell the charge.
        sign = Signs.BATTERY.takeIf { low },
        split = d.volts?.let { show(it, if (d.voltsFine) 2 else 1).split(".") }?.let { (whole, rest) -> whole to ".$rest V" },
    )
    val worst = d.misfireLevels.maxOrNull() ?: Level.NONE
    return listOf(
        if (Show.BATTERY !in guide.dials) battery else work,
        if (guide.misfires) Extra(
            "Misfires", show(d.misfires.value), quiet = d.misfires.value == 0.0, colour = if (worst == Level.NONE) (if (Part.MISFIRES in d.old) OLD else Ink.text) else colourOf(worst), ring = missRing(d.past),
            bars = List(guide.car.cylinders) { i -> missBar(d.misfiresBy.getOrNull(i), most, d.misfireLevels.getOrElse(i) { Level.NONE }) }, levels = d.misfireLevels,
        )
        else if (Show.INTAKE_AIR in guide.dials) work else Extra("Intake air", Units.heat(d.intake)),
        Extra("Load", "${show(d.load)} %", if (Part.LOAD in d.old) OLD else Ink.text, loadRing(d.past), deep = DEEPER, unit = if (d.load == null) "" to "" else show(d.load) to "%"),
    )
}

/** They stand in a box of their own. Beside the dials it is narrow, so there one stands below the other. */
@Composable
private fun Extras(live: Runner.Live, beside: Boolean) {
    val all = extras(live)
    val box = Modifier.fillMaxWidth().inBox()
    if (beside) Column(box.padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { all.forEachIndexed { i, one -> ExtraCell(one, 13.sp, Modifier.fillMaxWidth().asked(Ask(small = i), round = false)) } }
    else Row(box.padding(vertical = 5.dp)) { all.forEachIndexed { i, one -> ExtraCell(one, 17.sp, Modifier.weight(1f).asked(Ask(small = i), round = false)) } }
}

/** The quiet box around them. */
private fun Modifier.inBox() = clip(RoundedCornerShape(12.dp)).background(Ink.tile).border(1.dp, Color(0xFF2A3138), RoundedCornerShape(12.dp))

@Composable
private fun ExtraCell(one: Extra, size: TextUnit, modifier: Modifier, name: TextUnit = 11.sp, nameFirst: Boolean = true) = Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
    val title: @Composable () -> Unit = { Text(one.name, color = if (one.colour == Ink.text) Ink.dim else one.colour, fontSize = name, lineHeight = name * 1.2f, maxLines = 1, softWrap = false) }
    if (nameFirst) title()
    Text(one.value.orNothing(), color = one.colour, fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    if (!nameFirst) title()
}
