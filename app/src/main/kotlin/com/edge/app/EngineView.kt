package com.edge.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.edge.core.CarProfile
import com.edge.core.Cars
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/** What the newest trips say about one cylinder. */
internal class OneCylinder(
    val number: Int,
    val misfires: Int,
    /** Those with much boost right before the car counted them. Null when no trip tells. */
    val inPulls: Int?,
    /** Of [inPulls] those with cool charge air. */
    val inCool: Int?,
    val afterCold: Int,
    val state: EcoState,
)

/** Every cylinder over the newest [trips] trips with a count, cylinder 1 first. */
internal class CylinderCheck(val all: List<OneCylinder>, val trips: Int) {
    /** The one to look at, or null when none stands out. */
    val worst: OneCylinder? get() = all.filter { it.state < EcoState.FINE }.minWithOrNull(compareBy<OneCylinder> { it.state }.thenByDescending { it.misfires })
    val sum: Int get() = all.sumOf { it.misfires }
}

internal const val ENGINE_TRIPS = 10
private const val MANY = 10
private const val OVER_THE_NEXT = 3

/**
 * Which cylinder stands out. MEASURED by the car, which counts misfires for each. It has to have [MANY] and [OVER_THE_NEXT] times as many as
 * any other one: then it is worth watching, and after leading on three trips it is the one to look at. A few everywhere are normal.
 */
internal fun cylindersOf(trips: List<TripSummary>): CylinderCheck? {
    val notes = trips.sortedBy { it.id.substringAfter("_USB_") }.mapNotNull { it.notes }
    val told = notes.filter { it.misfires != null }.takeLast(ENGINE_TRIPS)
    val counts = told.map { it.misfires!! }
    if (counts.isEmpty()) return null
    val sums = sumOf(counts)
    val cold = told.mapNotNull { it.misfiresCold }
    val coldSums = sumOf(cold)
    val pulls = told.mapNotNull { it.misfiresHard }
    val pullSums = sumOf(pulls)
    val cools = told.mapNotNull { it.misfiresCool }
    val coolSums = sumOf(cools)
    val afterCold = gathered(notes.mapNotNull { it.misfiresCold }.takeLast(NEWEST_TRIPS))?.cylinder
    val newest = gathered(counts.takeLast(NEWEST_TRIPS))?.cylinder
    return CylinderCheck(
        sums.mapIndexed { i, its ->
            val next = sums.filterIndexed { n, _ -> n != i }.maxOrNull() ?: 0
            val ahead = its >= MANY && its >= OVER_THE_NEXT * next
            val led = counts.count { leads(it, i) }
            val state = when {
                afterCold == i + 1 || ahead && led >= TIMES -> EcoState.LOOK
                newest == i + 1 || ahead -> EcoState.WATCH
                counts.size < TRIPS_FOR_TREND -> EcoState.FEW
                else -> EcoState.FINE
            }
            OneCylinder(i + 1, its, if (pulls.isEmpty()) null else pullSums.getOrElse(i) { 0 }, if (cools.isEmpty()) null else coolSums.getOrElse(i) { 0 }, coldSums.getOrElse(i) { 0 }, state)
        },
        counts.size,
    )
}

/** What was counted for it, and where to look first when it stands out. Never which part it is: the count does not tell. */
internal fun wordsFor(one: OneCylinder, trips: Int): List<String> {
    val some = if (one.misfires == 1) "1 misfire" else "${one.misfires} misfires"
    val count = "Cylinder ${one.number}: $some on the last ${if (trips == 1) "trip" else "$trips trips"}."
    if (one.state >= EcoState.FINE) return listOf(count + if (one.state == EcoState.FINE) " Nothing unusual." else "")
    val pulls = one.inPulls ?: 0
    val swap = "Swap its coil with the one beside it. If the misfires move along, it is the coil. If they stay, it is the plug or the injector."
    return when {
        2 * pulls > one.misfires -> listOf("$count $pulls of them in hard pulls" + (one.inCool?.takeIf { it > 0 }?.let { ", $it with intake air under ${Units.heat(COOL_AIR)}" } ?: "") + ".", "Look first: its spark plug and coil, engine cold. $swap")
        2 * one.afterCold > one.misfires -> listOf("$count ${one.afterCold} of them after a cold start.", "Look first: the coolant level, engine cold. Then its spark plug and coil. $swap")
        else -> listOf(count, "Look first: its spark plug and coil, engine cold. $swap")
    }
}

/** What is known of the life of a plug or a coil. [left] is the share of its interval that is left, an ESTIMATE; null when only the misfires speak. */
internal class Life(val text: String, val left: Float?, val colour: Color?)

/**
 * The life of one part of a cylinder. The car tells no wear. So misfires that gather in the cylinder come first: then the part is to be checked, however
 * new it is. Otherwise the miles or months since it was changed tell, when the owner entered them with the interval of the manual ([used]).
 */
internal fun lifeOf(one: OneCylinder?, used: Float?): Life = when {
    one?.state == EcoState.LOOK -> Life("check", null, colourOf(EcoState.LOOK))
    one?.state == EcoState.WATCH -> Life("watch", null, colourOf(EcoState.WATCH))
    used != null && used >= 1f -> Life("due", 0f, Ink.over)
    used != null -> Life("${((1 - used) * 100).roundToInt()} %", 1 - used, if (used > .8f) Ink.watch else Ink.good)
    one?.state == EcoState.FINE -> Life("ok", null, Ink.good)
    else -> Life("?", null, null)
}

/** How much of its interval the part with this word in its name has behind it, from what the owner entered under Service. */
internal fun usedOf(services: List<Service>, word: String, miles: Double?, now: Long): Float? = services.filter { word in it.name.lowercase() }.mapNotNull { usedOf(it, miles, now) }.minOrNull()

private val IN_COOL = Ink.cold
private val IN_PULLS = Color(0xFFF18A59)
private val ELSE = Color(0xFF7C8791)

/**
 * The engine, with the coil and the spark plug of the cylinder that stands out lit: an Edge as seen from its front bumper, any other cut open. Over
 * each cylinder its misfires, below it the life of its plug and its coil. A tap on any tells its count. Null [check]: no trip has a count yet.
 */
@Composable
internal fun EngineCard(car: CarProfile, check: CylinderCheck?, plugs: Float? = null, coils: Float? = null, said: HealthSaid? = null) {
    val worst = check?.worst
    val colour = if (worst != null) colourOf(worst.state) else if (check?.all?.all { it.state == EcoState.FINE } == true) Ink.good else Ink.cold
    Card(colour.takeIf { worst != null }) {
        Heading(
            Signs.ENGINE, "Engine health alert",
            when {
                check == null -> "No trip with a count by cylinder yet"
                worst?.state == EcoState.LOOK -> "Look at cylinder ${worst.number}"
                worst != null -> "Watch cylinder ${worst.number}"
                check.all.all { it.state == EcoState.FINE } -> "No cylinder stands out"
                else -> "Getting to know it: ${check.trips} of $TRIPS_FOR_TREND trips"
            },
            colour,
        )
        var picked by rememberSaveable { mutableIntStateOf(0) }
        val shown = check?.all?.getOrNull(picked - 1) ?: worst
        val edge = car === Cars.EDGE || car === Cars.EDGE20
        val all = check?.all.orEmpty()
        if (all.isNotEmpty()) Dim("Misfires by cylinder, last ${if (check!!.trips == 1) "trip" else "${check.trips} trips"}")
        if (edge) UnderTheHood(all, plugs, coils, shown?.number ?: 0) { picked = it } else Engine(car.cylinders, all, plugs, coils, shown?.number ?: 0) { picked = it }
        if (car.cylinders != 6) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Dim(if (edge) "Passenger side" else "Belt side")
            if (edge) Dim("You stand here")
            Dim(if (edge) "Driver side" else "Transmission side")
        }
        if (check != null) {
            if (all.any { it.inPulls != null }) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (all.any { it.inCool != null }) Key(IN_COOL, "Hard pull, cool air")
                Key(IN_PULLS, "Hard pull")
                Key(ELSE, "Other")
            }
            val words = shown?.let { wordsFor(it, check.trips) } ?: listOf("${check.sum} misfires in all on the last ${check.trips} trips. A few are normal. Tap a cylinder.")
            for ((i, one) in words.withIndex()) Text(one, color = Ink.text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = if (i == 0 && shown === worst && worst != null) FontWeight.Bold else FontWeight.Normal)
            // An old answer about another cylinder would mislead.
            val chances = said?.cylinder?.takeIf { it.number == worst?.number }
            if (chances != null) Chances(chances, said.date)
            Dim(if (chances == null) "Misfires as the car counted them. It does not say which part is the cause." else "Misfires as the car counted them. The chances are estimates, not a diagnosis.")
            Dim(
                "Plug and coil: the car tells no wear. \"ok\" means no misfires gather there. " +
                    if (plugs == null) "For a life estimate in percent, add \"Spark plugs\" under Service with the miles of the change and the interval in the owner's manual." else "Percent is an estimate: what is left of the interval you entered under Service.",
            )
        }
    }
}

/** What the analysis worked out for this car: the likely part, and who may be next with the same fault. */
@Composable
private fun Chances(said: CylinderSaid, date: String) {
    if (said.parts.isNotEmpty()) {
        Part("Likely part in cylinder ${said.number}, estimate")
        OddsBars(said.parts)
    }
    if (said.next.isNotEmpty()) {
        Part("Next with the same fault, estimate")
        OddsBars(said.next)
    }
    if (said.text.isNotEmpty()) Text(said.text, color = Ink.text, fontSize = 14.sp, lineHeight = 19.sp)
    if (date.isNotEmpty()) Dim("EDGE-OBD analysis of $date")
}

@Composable
private fun Key(colour: Color, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(9.dp).background(colour, RoundedCornerShape(2.dp)))
    Text(text, color = Ink.dim, fontSize = 12.sp, lineHeight = 15.sp)
}

/** The misfires of each cylinder as a bar with its count on top. */
@Composable
private fun Bars(all: List<OneCylinder>, modifier: Modifier) {
    val most = maxOf(MANY, all.maxOfOrNull { it.misfires } ?: 0)
    Row(modifier.clearAndSetSemantics { }) {
        for (one in all) Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Bottom, Alignment.CenterHorizontally) {
            Text("${one.misfires}", color = if (one.state < EcoState.FINE) Ink.text else Ink.dim, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = if (one.state < EcoState.FINE) FontWeight.Bold else FontWeight.Normal)
            val cool = one.inCool ?: 0
            val pulls = (one.inPulls ?: 0) - cool
            Column(Modifier.width(26.dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)), Arrangement.spacedBy(1.dp)) {
                for ((count, colour) in listOf(one.misfires - cool - pulls to ELSE, pulls to IN_PULLS, cool to IN_COOL)) if (count > 0) Box(Modifier.fillMaxWidth().height((BAR * count / most).coerceAtLeast(2f).dp).background(colour))
            }
        }
    }
}

private const val BAR = 36f

/** How far each crank pin has turned, as in the real engines: in a four the outer two and the inner two go together. */
private fun turnsOf(cylinders: Int): List<Float> = when (cylinders) {
    4 -> listOf(24f, 204f, 204f, 24f)
    6 -> listOf(20f, 260f, 140f, 80f, 320f, 200f)
    else -> List(cylinders) { 20f + 240f * it }
}

/** How bright what stands out is right now, 0.44 to 1. */
@Composable
private fun glowOf(all: List<OneCylinder>): State<Float> {
    val glow = remember { mutableFloatStateOf(1f) }
    // In steps and not with every picture of the screen: the page may stay open for a long time.
    if (all.any { it.state < EcoState.FINE } && !LocalInspectionMode.current) LaunchedEffect(Unit) {
        var step = 0
        while (true) {
            delay(90)
            step = (step + 1) % GLOW_STEPS
            glow.floatValue = .72f + .28f * cos(2 * PI.toFloat() * step / GLOW_STEPS)
        }
    }
    return glow
}

private fun coloursOf(all: List<OneCylinder>, cylinders: Int) = (0 until cylinders).map { i -> all.getOrNull(i)?.state?.takeIf { it < EcoState.FINE }?.let(::colourOf) }

/** The cylinders as columns to tap, at the bottom of each its number and the life of its plug and its coil. */
@Composable
private fun Numbers(all: List<OneCylinder>, colours: List<Color?>, plugs: Float?, coils: Float?, shown: Int, modifier: Modifier, pick: (Int) -> Unit) {
    // Four of them have to fit side by side, so this does not grow with the letters of the phone. The words below say the same.
    val small = with(LocalDensity.current) { 10.dp.toSp() }
    Row(modifier) {
        for (n in 1..colours.size) {
            val one = all.getOrNull(n - 1)
            val colour = colours[n - 1]
            val plug = lifeOf(one, plugs)
            val coil = lifeOf(one, coils)
            val says = "Cylinder $n" + if (one == null) "" else ", ${one.misfires} misfires" + (if (colour != null) ", stands out" else "") + ", plug ${plug.text}, coil ${coil.text}"
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, enabled = one != null, role = Role.Button) { pick(n) }
                    .clearAndSetSemantics {
                        contentDescription = says
                        role = Role.Button
                        selected = n == shown
                        if (one != null) onClick { pick(n); true }
                    },
                Arrangement.Bottom, Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(24.dp).background(colour ?: if (n == shown) Ink.grey else Color(0xFF38424B), CircleShape), Alignment.Center) {
                    Text("$n", color = if (colour != null || n == shown) Color.Black else Ink.text, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                }
                if (one != null) for ((name, life) in listOf("Plug" to plug, "Coil" to coil)) {
                    Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) {
                        Text(name, color = Ink.dim, fontSize = small, lineHeight = small * 1.2f, maxLines = 1, softWrap = false)
                        Text(life.text, color = life.colour ?: Ink.dim, fontSize = small, lineHeight = small * 1.2f, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    if (life.left != null) Box(Modifier.width(40.dp).height(3.dp).background(Color(0xFF38424B), CircleShape)) { Box(Modifier.fillMaxWidth(life.left).fillMaxHeight().background(life.colour!!, CircleShape)) }
                }
                Box(Modifier.width(34.dp).height(6.dp)) {
                    if (n == shown) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(colour ?: Ink.grey, CircleShape))
                }
            }
        }
    }
}

@Composable
private fun Engine(cylinders: Int, all: List<OneCylinder>, plugs: Float?, coils: Float?, shown: Int, pick: (Int) -> Unit) {
    val glow = glowOf(all)
    val turns = turnsOf(cylinders)
    val colours = coloursOf(all, cylinders)
    if (all.isNotEmpty()) Bars(all, Modifier.fillMaxWidth().height(56.dp))
    Box(Modifier.fillMaxWidth().height(268.dp)) {
        Canvas(Modifier.fillMaxWidth().height(190.dp)) {
            // The two banks of a V6 stand beside each other.
            val banks = if (cylinders == 6) 2 else 1
            val each = cylinders / banks
            val step = size.width / cylinders
            for (bank in 0 until banks) body(step * each * bank, step * each)
            // Behind all of them, so that it fades out over the neighbors.
            for (i in 0 until cylinders) colours[i]?.let { shine(Offset(step * (i + .5f), size.height * .2f), size.height * .36f, it, glow.value) }
            for (i in 0 until cylinders) cylinder(step * i, step, turns[i], colours[i])
        }
        Numbers(all, colours, plugs, coils, shown, Modifier.fillMaxSize(), pick)
    }
}

/**
 * An Edge with its hood up, as it looks from the front bumper: the engine lies across, cylinder 1 at the belts on the passenger side. The front
 * of the head is left open so that the spark plugs show. Places are parts of the width and of a picture as high as wide; [lay] makes room in it.
 */
@Composable
private fun UnderTheHood(all: List<OneCylinder>, plugs: Float?, coils: Float?, shown: Int, pick: (Int) -> Unit) {
    val glow = glowOf(all)
    val colours = coloursOf(all, 4)
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(308f / TALL)) {
            val wide = maxWidth
            val high = maxHeight
            Canvas(Modifier.fillMaxSize()) {
                car()
                for (i in 0..3) colours[i]?.let { for (y in listOf(.335f, .50f)) shine(Offset(size.width * plugAt(i), size.height * lay(y)), size.width * .125f, it, glow.value) }
                for (i in 0..3) coilAndPlug(coilAt(i), plugAt(i), colours[i])
            }
            @Composable fun sign(text: String, x: Float, y: Float, colour: Color) = Text(
                text,
                Modifier.align(centredAt(x, lay(y))).clearAndSetSemantics { }.background(Color(0xE60E1114), RoundedCornerShape(4.dp)).border(1.dp, colour, RoundedCornerShape(4.dp)).padding(horizontal = 2.dp, vertical = 1.dp),
                color = Ink.text, fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2,
            )
            for (i in 0..3) colours[i]?.let {
                // Halfway to the next one, to the inside for the last.
                val side = if (i == 3) -.0875f else .0875f
                sign("Coil", coilAt(i) + side, .342f, it)
                sign("Spark\nplug", plugAt(i) + side, .49f, it)
            }
            if (all.size == 4) Bars(all, Modifier.offset(x = wide * .155f, y = high * (38f / TALL)).size(wide * .69f, high * (60f / TALL)))
            Numbers(all, colours, plugs, coils, shown, Modifier.offset(x = wide * LEFT, y = high * lay(.25f)).size(wide * ACROSS, high * (lay(.72f) - lay(.25f))), pick)
        }
    }
}

/** Puts the middle of something at these parts of the width and the height. */
private fun centredAt(x: Float, y: Float) = object : Alignment {
    override fun align(size: IntSize, space: IntSize, layoutDirection: LayoutDirection) = IntOffset((space.width * x - size.width / 2f).roundToInt(), (space.height * y - size.height / 2f).roundToInt())
}

/** The height of the picture when it is 308 wide, and where something lies in it: there is room for the bars behind the engine and for the life of the parts on its front. */
private const val TALL = 372f
private fun lay(y: Float) = (y * 300 + (if (y >= .2f) 28 else 0) + (if (y >= .7f) 44 else 0)) / TALL

private const val LEFT = .145f
private const val ACROSS = .71f
private fun plugAt(i: Int) = LEFT + ACROSS * (i + .5f) / 4
private fun coilAt(i: Int) = .155f + .69f * (i + .5f) / 4

private fun DrawScope.shine(at: Offset, far: Float, colour: Color, glow: Float) = drawCircle(Brush.radialGradient(listOf(colour.copy(alpha = .55f * glow), colour.copy(alpha = 0f)), at, far), far, at)

private fun DrawScope.area(brush: Brush, vararg at: Float) {
    val path = Path()
    for (i in at.indices step 2) if (i == 0) path.moveTo(at[0] * size.width, lay(at[1]) * size.height) else path.lineTo(at[i] * size.width, lay(at[i + 1]) * size.height)
    path.close()
    drawPath(path, brush)
}

private fun DrawScope.area(colour: Long, vararg at: Float) = area(SolidColor(Color(colour)), *at)

private fun DrawScope.down(from: Float, to: Float, vararg colours: Long) = Brush.verticalGradient(colours.map { Color(it) }, lay(from) * size.height, lay(to) * size.height)

private fun DrawScope.across(from: Float, to: Float, colours: List<Color>) = Brush.horizontalGradient(colours, from * size.width, to * size.width)

private fun DrawScope.block(brush: Brush, x: Float, y: Float, wide: Float, high: Float, round: Float = 1f, edge: Color? = null, thick: Float = .8f) {
    val at = Offset(x * size.width, lay(y) * size.height)
    val its = Size(wide * size.width, (lay(y + high) - lay(y)) * size.height)
    drawRoundRect(brush, at, its, CornerRadius(round.dp.toPx()))
    if (edge != null) drawRoundRect(edge, at, its, CornerRadius(round.dp.toPx()), style = Stroke(thick.dp.toPx()))
}

private fun DrawScope.disc(x: Float, y: Float, far: Float, colour: Long, edge: Long? = null) {
    val at = Offset(x * size.width, lay(y) * size.height)
    drawCircle(Color(colour), far * size.width, at)
    if (edge != null) drawCircle(Color(edge), far * size.width, at, style = Stroke(1.dp.toPx()))
}

/** Everything that stays as it is: the car around the engine and the engine itself. */
private fun DrawScope.car() {
    // Windshield, cowl, fenders and the dark room between them.
    area(down(0f, .085f, 0xFF2C4254, 0xFF5D7F97), .15f, 0f, .85f, 0f, .93f, .085f, .07f, .085f)
    area(0x33FFFFFF, .30f, 0f, .42f, 0f, .33f, .085f, .19f, .085f)
    area(0xFF0B0D0F, .07f, .085f, .93f, .085f, .90f, .115f, .10f, .115f)
    val fender = listOf(Color(0xFF26313B), Color(0xFF4C5C69), Color(0xFF37444F))
    area(across(0f, .1f, fender), 0f, .11f, .07f, .085f, .10f, .115f, .06f, .785f, 0f, .80f)
    area(across(.9f, 1f, fender.reversed()), 1f, .11f, .93f, .085f, .90f, .115f, .94f, .785f, 1f, .80f)
    area(down(.115f, .785f, 0xFF0C0F12, 0xFF171C21), .10f, .115f, .90f, .115f, .94f, .785f, .06f, .785f)
    // The front with grille and headlights, nearest to who stands there.
    val (w, h) = size
    drawPath(Path().apply {
        moveTo(0f, lay(.79f) * h); lineTo(w, lay(.79f) * h); lineTo(.975f * w, lay(.91f) * h)
        quadraticTo(.94f * w, lay(.965f) * h, .5f * w, lay(.995f) * h); quadraticTo(.06f * w, lay(.965f) * h, .025f * w, lay(.91f) * h); close()
    }, down(.79f, 1f, 0xFF566775, 0xFF3A4854, 0xFF222B33))
    area(0xFF2A3238, .06f, .772f, .94f, .772f, .95f, .80f, .05f, .80f)
    area(0xFF8C979F, .266f, .831f, .734f, .831f, .703f, .949f, .297f, .949f)
    area(0xFF0B0D0F, .27f, .835f, .73f, .835f, .70f, .945f, .30f, .945f)
    for (y in listOf(.862f, .89f, .918f)) area(down(y - .006f, y + .006f, 0xFF9AA5AD, 0xFF4A545C), .288f, y - .006f, .712f, y - .006f, .709f, y + .006f, .291f, y + .006f)
    val lamp = down(.825f, .885f, 0xFFF4FAFF, 0xFF8FB0C6)
    area(lamp, .035f, .825f, .235f, .838f, .245f, .872f, .06f, .885f)
    area(lamp, .965f, .825f, .765f, .838f, .755f, .872f, .94f, .885f)
    // Belts at the passenger end, gearbox at the other.
    block(SolidColor(Color(0xFF14181B)), .085f, .425f, .05f, .25f, 4f, Color(0xFF39434B))
    for (y in listOf(.47f, .545f, .62f)) disc(.11f, y, .021f, 0xFF59646E, 0xFF98A2AB)
    area(across(.86f, .93f, listOf(Color(0xFF6A7580), Color(0xFF3A444C))), .865f, .44f, .925f, .47f, .925f, .68f, .865f, .71f)
    for (x in listOf(.88f, .895f, .91f)) area(0xFF2A3238, x, .47f, x + .004f, .47f, x + .004f, .69f, x, .69f)
    // The engine: its top, and its front left open.
    area(down(.25f, .405f, 0xFF3E4850, 0xFF5C6871), .175f, .25f, .825f, .25f, .865f, .405f, .135f, .405f)
    area(down(.405f, .725f, 0xFF4A555E, 0xFF232A30), .135f, .405f, .865f, .405f, .855f, .725f, .145f, .725f)
    area(0x80C3CBD2, .135f, .403f, .865f, .403f, .865f, .408f, .135f, .408f)
}

/** One coil on top of the engine with its spark plug below, lit in [colour] when the cylinder stands out. */
private fun DrawScope.coilAndPlug(coil: Float, plug: Float, colour: Color?) {
    val h = size.height
    val dark = colour?.let { lerp(it, Color.Black, .45f) }
    val light = colour?.let { lerp(it, Color.White, .45f) }
    fun metal(far: Float) = across(plug - far, plug + far, if (colour == null) BRIGHT else listOf(dark!!, light!!, dark))
    block(SolidColor(Color(0xFF0E1215)), plug - .032f, .405f, .064f, .185f, 3f, Color(0xFF39434B))
    block(SolidColor(Color(0xFF20262B)), plug - .016f, .405f, .032f, .05f)
    block(across(plug - .012f, plug + .012f, if (colour == null) listOf(Color(0xFFB9BDC0), Color.White, Color(0xFFA5ABB0)) else listOf(light!!, lerp(colour, Color.White, .85f), colour)), plug - .012f, .452f, .024f, .05f, 1.5f)
    block(metal(.024f), plug - .024f, .498f, .048f, .024f, 1.5f)
    block(metal(.014f), plug - .014f, .522f, .028f, .042f)
    for (y in listOf(.53f, .54f, .55f)) block(SolidColor(Color(0xFF2A3238)), plug - .014f, y, .028f, .003f, 0f)
    block(SolidColor(Color(0xFFD5DCE2)), plug - .0025f, .564f, .005f, .012f, 0f)
    block(SolidColor(Color(0xFFD5DCE2)), plug - .012f, .58f, .024f, .004f, 0f)
    area(Brush.verticalGradient(if (colour == null) listOf(Color(0xFF46515A), Color(0xFF313A41)) else listOf(light!!, colour), lay(.275f) * h, lay(.312f) * h), coil - .044f, .275f, coil + .044f, .275f, coil + .05f, .312f, coil - .05f, .312f)
    block(Brush.verticalGradient(if (colour == null) listOf(Color(0xFF2A3238), Color(0xFF14181B)) else listOf(colour, dark!!), lay(.312f) * h, lay(.374f) * h), coil - .05f, .312f, .10f, .062f, 2.5f, light ?: Color(0xFF59646E), if (colour == null) .8f else 1.4f)
    block(SolidColor(if (colour == null) Color(0xFF14181B) else lerp(colour, Color.Black, .6f)), coil - .018f, .284f, .036f, .017f)
    block(SolidColor(dark ?: Color(0xFF1A1F23)), coil - .017f, .374f, .034f, .034f)
}

private const val GLOW_STEPS = 22

private val STEEL = listOf(Color(0xFF59646E), Color(0xFF3A434B), Color(0xFF262D33))
private val BRIGHT = listOf(Color(0xFF6E7881), Color(0xFFD5DCE2), Color(0xFF98A2AB), Color(0xFF59636C))

// Heights in the drawing, as parts of it.
private const val HEAD_TOP = .20f
private const val HEAD_END = .37f
private const val BLOCK_END = .74f
private const val CRANK = .86f
private const val THROW = .085f
private const val ROD = .27f
private const val PISTON = .105f

/** Head, block and crankshaft of one bank, behind its cylinders. */
private fun DrawScope.body(left: Float, wide: Float) {
    val h = size.height
    val side = 5.dp.toPx()
    val round = CornerRadius(6.dp.toPx())
    val line = 1.dp.toPx()
    drawRoundRect(Brush.verticalGradient(STEEL, h * HEAD_TOP, h * HEAD_END), Offset(left + side, h * HEAD_TOP), Size(wide - 2 * side, h * (HEAD_END - HEAD_TOP)), round)
    drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF414B54), Color(0xFF242B31)), h * HEAD_END, h * BLOCK_END), Offset(left + side, h * HEAD_END + line), Size(wide - 2 * side, h * (BLOCK_END - HEAD_END)), round)
    // The open crankcase.
    drawRoundRect(Color(0xFF171C20), Offset(left + side * 2, h * (BLOCK_END - .02f)), Size(wide - 4 * side, h * .26f), round)
    drawRoundRect(Color(0xFF4A555E), Offset(left + side * 2, h * (BLOCK_END - .02f)), Size(wide - 4 * side, h * .26f), round, style = Stroke(line))
    drawLine(Color(0xFF8B969F).copy(alpha = .5f), Offset(left + side * 2, h * HEAD_TOP + line), Offset(left + wide - side * 2, h * HEAD_TOP + line), line)
    val thick = h * .05f
    drawRoundRect(Brush.verticalGradient(BRIGHT, h * CRANK - thick / 2, h * CRANK + thick / 2), Offset(left + side, h * CRANK - thick / 2), Size(wide - 2 * side, thick), CornerRadius(thick / 2))
}

/** One cylinder from the coil down to the crank. [colour] lights its coil and its plug: it stands out. */
private fun DrawScope.cylinder(left: Float, wide: Float, turn: Float, colour: Color?) {
    val h = size.height
    val middle = left + wide / 2
    val bore = minOf(wide * .62f, h * .3f)
    val line = 1.dp.toPx()
    val top = h * HEAD_END
    val end = h * BLOCK_END
    val angle = turn * PI.toFloat() / 180
    val pin = Offset(middle + sin(angle) * h * THROW * .35f, h * CRANK - cos(angle) * h * THROW)
    val wrist = Offset(middle, pin.y - h * ROD)
    val crown = wrist.y - h * PISTON * .5f

    // Coolant beside the bore, then the bore itself.
    for (at in listOf(middle - bore / 2 - 5.dp.toPx(), middle + bore / 2 + 2.dp.toPx())) drawRoundRect(Color(0xFF2B6E8F).copy(alpha = .55f), Offset(at, top + h * .04f), Size(3.dp.toPx(), h * .23f), CornerRadius(line))
    drawRect(Brush.horizontalGradient(listOf(Color(0xFF8C969E), Color(0xFF1A2025), Color(0xFF12171B), Color(0xFF1A2025), Color(0xFF8C969E)), middle - bore / 2, middle + bore / 2), Offset(middle - bore / 2, top), Size(bore, end - top))
    // What burns above the piston.
    val room = (crown - top).coerceAtLeast(h * .02f)
    val fire = listOf(Color(0xFF6FA8D6).copy(alpha = .30f), Color(0xFF6FA8D6).copy(alpha = .04f))
    drawRect(Brush.verticalGradient(fire, top, crown), Offset(middle - bore / 2 + line, top), Size(bore - 2 * line, room))

    // Rod and crank before the piston covers its upper end.
    drawCircle(Color(0xFF4B565F), h * .075f, Offset(middle - (pin.x - middle) * .6f, h * CRANK + (h * CRANK - pin.y) * .35f))
    drawCircle(Color(0xFF6B7680), h * .075f, Offset(middle - (pin.x - middle) * .6f, h * CRANK + (h * CRANK - pin.y) * .35f), style = Stroke(line))
    drawLine(Color(0xFF2A3238), wrist, pin, bore * .24f, StrokeCap.Round)
    drawLine(Color(0xFF95A0A9), wrist, pin, bore * .17f, StrokeCap.Round)
    drawCircle(Color(0xFFB9C2CA), h * .035f, pin)
    drawCircle(Color(0xFF3A434B), h * .015f, pin)

    val body = Size(bore - 2 * line, h * PISTON)
    drawRoundRect(Brush.horizontalGradient(BRIGHT, middle - bore / 2, middle + bore / 2), Offset(middle - body.width / 2, crown), body, CornerRadius(2.dp.toPx()))
    for (n in 1..3) drawLine(Color(0xFF2A3238), Offset(middle - body.width / 2, crown + body.height * .17f * n), Offset(middle + body.width / 2, crown + body.height * .17f * n), line)

    // The plug through the head, and the coil on top of it.
    val thin = bore * .15f
    val metal = if (colour == null) BRIGHT else listOf(lerp(colour, Color.Black, .45f), lerp(colour, Color.White, .45f), lerp(colour, Color.Black, .45f))
    drawRect(Color(0xFF12171B), Offset(middle - thin * 1.15f, h * HEAD_TOP), Size(thin * 2.3f, top - h * HEAD_TOP))
    drawRect(Brush.horizontalGradient(if (colour == null) listOf(Color(0xFFB9BDC0), Color.White, Color(0xFFA5ABB0)) else listOf(lerp(colour, Color.White, .45f), Color.White, colour), middle - thin / 2, middle + thin / 2), Offset(middle - thin / 2, h * .17f), Size(thin, h * .11f))
    drawRoundRect(Brush.horizontalGradient(metal, middle - thin, middle + thin), Offset(middle - thin, h * .275f), Size(thin * 2, h * .04f), CornerRadius(line))
    drawRect(Brush.horizontalGradient(metal, middle - thin * .7f, middle + thin * .7f), Offset(middle - thin * .7f, h * .315f), Size(thin * 1.4f, top - h * .315f))
    drawLine(Color(0xFFD5DCE2), Offset(middle, top), Offset(middle, top + h * .022f), 2 * line)
    val coil = Size(bore * .74f, h * .11f)
    drawRoundRect(Brush.verticalGradient(if (colour == null) listOf(Color(0xFF3A434B), Color(0xFF15191D)) else listOf(colour, lerp(colour, Color.Black, .45f)), h * .03f, h * .14f), Offset(middle - coil.width / 2, h * .03f), coil, CornerRadius(3.dp.toPx()))
    drawRoundRect(colour ?: Color(0xFF59646E), Offset(middle - coil.width / 2, h * .03f), coil, CornerRadius(3.dp.toPx()), style = Stroke(if (colour == null) line else 2 * line))
    drawRect(Color(0xFF20262B), Offset(middle - thin * .8f, h * .14f), Size(thin * 1.6f, h * .05f))
}
