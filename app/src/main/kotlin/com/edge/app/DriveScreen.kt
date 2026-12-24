package com.edge.app

import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.edge.core.Phase

/** The dials. Without [strip] only they are drawn, and the app puts the [DriveStrip] beside its pages. */
@Composable
fun DriveScreen(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, actions: Actions, strip: Boolean = true) {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val d = live.drive
    val guide = Guides.of(live.car)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sideways = !strip || maxWidth > maxHeight
        // Sideways the height decides how large the dials are, so everything else stands beside them.
        if (sideways) Row(Modifier.fillMaxSize()) {
            Dials(d, guide, guide.dials.size / 2, 0.dp, Modifier.weight(1f).fillMaxHeight())
            if (strip) Column(Modifier.width(SIDE).fillMaxHeight()) {
                if (live.demo) SimulatedBanner(true)
                DriveStrip(live, stale, adapter, actions, Modifier.weight(1f))
            }
        } else Column(Modifier.fillMaxSize().padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusLine(live, stale, adapter, actions, 18.sp)
            if (live.state.phase != Phase.RECORDING && !live.demo) Hint(adapter)
            Dials(d, guide, 2, 4.dp, Modifier.weight(1f).fillMaxWidth())
            Extras(live, false)
        }
    }
}

/** The strip beside the dials when the phone is held sideways. */
internal val SIDE = 76.dp

/** What stands above and below the dials when the phone is upright. */
@Composable
internal fun DriveStrip(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, actions: Actions, modifier: Modifier) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        StatusLine(live, stale, adapter, actions, 13.sp)
        if (live.state.phase != Phase.RECORDING && !live.demo) Hint(adapter)
        Extras(live, true)
    }

/** All tiles are the same size, so the dials of another car can use it at once instead of staying empty until they are measured. */
private val TileSize = staticCompositionLocalOf { mutableStateOf(IntSize.Zero) }

/** All dials of a car. Every car has an even number of them, so each row is full. */
@Composable
internal fun Dials(d: DriveView, guide: CarGuide, perRow: Int, gap: Dp, modifier: Modifier) {
    val tile = remember { mutableStateOf(IntSize.Zero) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        guide.dials.chunked(perRow).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { what -> CompositionLocalProvider(TileSize provides tile) { CarDial(what, d, guide, Modifier.weight(1f).fillMaxHeight()) } }
            }
        }
    }
}

/** One dial with its words. Which ones a car has is in its [CarGuide]. */
@Composable
private fun CarDial(what: Show, d: DriveView, guide: CarGuide, modifier: Modifier) {
    val gauges = guide.gauges
    val limits = guide.limits
    val usual = expected(what, d)
    when (what) {
        Show.COOLANT -> Tile("Coolant", gauges.coolant, d.coolant.value, 0, "°C", perMinute(d.coolantPerMinute), coolantNote(d, limits), d.coolantLevel, modifier, usual)
        Show.TRANSMISSION -> Tile("Transmission", gauges.trans, d.trans.value, 0, "°C", perMinute(d.transPerMinute), transNote(d, limits), d.transLevel, modifier, usual)
        Show.BOOST -> Tile(
            "Boost", if (d.boostAtTurbo) gauges.boostAtTurbo else gauges.boostInManifold, psi(d.boost), 1, "PSI", boostLine(d),
            if (d.boostAtTurbo) "At turbo, above outside air" else "Above outside air", Level.NONE, modifier, usual, target = psi(d.boostTarget),
        )
        Show.FUEL_RAIL -> Tile("Fuel rail", gauges.rail, kpsi(d.rail.value), 2, K_PSI, railLine(d), "High pressure pump", Level.NONE, modifier, usual, target = kpsi(d.railTarget.value))
        Show.FUEL_TRIM -> {
            val parts = if (d.trimBank2 != null) "bank 1 ${show(d.trimTotal, 1, signed = true)}, bank 2 ${show(d.trimBank2, 1, signed = true)}"
            else "short ${show(d.trimShort, 1, signed = true)}, long ${show(d.trimLong, 1, signed = true)}"
            Tile("Fuel trim", gauges.trim, d.trimTotal, 1, "%", parts, trimNote(d, limits), d.trimLevel, modifier, usual, signed = true)
        }
        Show.BATTERY -> Tile("Battery", gauges.volts, d.volts, 1, "V", "", voltsNote(d, limits), d.voltsLevel, modifier, usual, judged = d.engineRunning)
        Show.ENGINE_SPEED -> Tile("Engine speed", gauges.rpm, d.rpm, 0, "rpm", "", "Scale in 1000 rpm", Level.NONE, modifier, usual)
        Show.GEAR -> Tile(
            "Gear", gauges.gear, d.gear.value, 0, "", if (d.gearAsked == null) "asked for $DASH" else "asked for ${d.gearAsked}",
            if (d.gearLevel != Level.NONE) "WATCH. Not as asked for" else if (d.gear.value == null) "Shows after steady driving" else "In use, calculated",
            d.gearLevel, modifier, usual, target = d.gearAsked?.toDouble(),
        )
        Show.CONVERTER_SLIP -> Tile(
            "Slip", if (d.slipLevel != Level.NONE) gauges.slipFault else gauges.slip, d.slip.value, 0, "rpm",
            if (d.converterOpen) "converter open" else d.slipTarget?.let { "target ${show(it)}" } ?: "", slipNote(d, limits), d.slipLevel, modifier, usual, // No mark: the owner wants the bar alone to show where it should be.
        )
        Show.SPARK -> Tile("Spark timing", gauges.spark, d.spark, 0, "°", "", "Before top center", Level.NONE, modifier, usual)
        Show.INTAKE_AIR -> Tile("Intake air", gauges.intake, d.intake, 0, "°C", "", "Hotter air, less power", Level.NONE, modifier, usual)
    }
}

private fun perMinute(value: Double?) = "${show(value, 1, signed = true)} °C per min"

private fun coolantNote(d: DriveView, limits: Limits) = limitNote(d.coolantLevel, "Limits ${show(limits.coolantWatch)}, ${show(limits.coolantOver)}\u00A0°C")

private fun slipNote(d: DriveView, limits: Limits) = when (d.slipLevel) {
    Level.NONE -> "Near 0 when locked"
    Level.WATCH -> "WATCH. Over ${show(limits.slipWatch)} while locked"
    Level.OVER -> "HIGH. Over ${show(limits.slipOver)} while locked"
}

private fun transNote(d: DriveView, limits: Limits) =
    limitNote(d.transLevel, "Limits ${show(limits.transWatch)}, ${show(limits.transOver)}\u00A0°C")

private fun trimNote(d: DriveView, limits: Limits) = when (d.trimLevel) {
    Level.NONE -> ""
    Level.WATCH -> "WATCH. "
    Level.OVER -> "HIGH. "
} + "Limits ${show(limits.trimWatch)}, ${show(limits.trimOver)}\u00A0%"

private fun voltsNote(d: DriveView, limits: Limits) =
    if (d.voltsLevel == Level.NONE) "Limit ${show(limits.voltsLow, 1)} V, engine running"
    else "LOW. Limit ${show(limits.voltsLow, 1)} V"

/** The colour also comes in words. */
private fun limitNote(level: Level, text: String) = when (level) {
    Level.NONE -> text
    Level.WATCH -> "WATCH. $text"
    Level.OVER -> "HOT. $text"
}

private fun boostLine(d: DriveView): String {
    if (d.boostTarget == null) return if (d.boostAtTurbo) "target $DASH" else "No target from the car"
    return "target ${show(psi(d.boostTarget), 1)}" + if (d.boostSeconds == null) "" else ", took ${show(d.boostSeconds, 1)} s"
}

private fun railLine(d: DriveView) =
    if (d.railTarget.value == null) "No target from the car" else "target ${show(kpsi(d.railTarget.value), 2)}"

@Composable
private fun Tile(
    title: String, gauge: Gauge, value: Double?, decimals: Int, unit: String, response: String, note: String, level: Level,
    modifier: Modifier, usual: ClosedFloatingPointRange<Double>?, signed: Boolean = false, judged: Boolean = true, target: Double? = null,
) {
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
        val middle = with(density) { (if (wide) minOf(textWidth / 8f, size.height * .09f).coerceAtLeast(11.dp.toPx()) else minOf(textWidth / 13f, size.height * .075f)).toSp() }
        val usually = Usual.on(gauge, usual)
        val text = show(value, decimals, signed)
        if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Dial(title, gauge, value, text, unit, level, judged, target, usually, Modifier.width(with(density) { size.height.toDp() }).fillMaxHeight())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Beside the dial there is little room: one thing to a line, and a number stays with its unit.
                Words(response.replace(", ", "\n"), note.replace(Regex("(\\d), "), "$1,\u00A0").replace(" °C", "\u00A0°C").replace(" %", "\u00A0%"), colour, level, middle, true)
            }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Dial(title, gauge, value, text, unit, level, judged, target, usually, Modifier.weight(1f).fillMaxWidth())
            Words(response, note, colour, level, middle, false)
        }
    }
}

@Composable
private fun Words(response: String, note: String, colour: Color, level: Level, size: TextUnit, wide: Boolean) {
    if (response.isNotEmpty()) Text(response, color = Ink.text, fontSize = size, lineHeight = size * 1.15f, maxLines = if (wide) 4 else 1, overflow = TextOverflow.Ellipsis)
    // One line, so that the dials stay large. Always two lines under a dial in all, so that they are equal in size and stand level.
    Text(note, color = if (level == Level.NONE) Ink.dim else colour, fontSize = size * .88f, lineHeight = size, maxLines = if (wide) 5 else 1, overflow = TextOverflow.Ellipsis)
    if (response.isEmpty() && !wide) Text("", fontSize = size, lineHeight = size * 1.15f)
}

@Composable
private fun StatusLine(live: Runner.Live, stale: Boolean, adapter: AdapterStatus, actions: Actions, size: TextUnit) {
    val recording = live.state.phase == Phase.RECORDING
    val dashcam by Dashcam.state.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            statusText(live, stale, adapter) + if (dashcam.filming) ", with video" else "", Modifier.weight(1f),
            color = if (recording && !stale) Ink.text else Ink.dim, fontSize = size, lineHeight = size * 1.2f, maxLines = if (size < 18.sp) 4 else 2, overflow = TextOverflow.Ellipsis,
        )
        // Shown only when nothing is being recorded, so there is nothing to tap on a drive.
        if (!recording && !live.demo) {
            if (adapter == AdapterStatus.NEEDS_PERMISSION) Button(actions::allowAdapter) { Text("Allow") }
            else if (adapter == AdapterStatus.READY && !live.running) Button(actions::startRecording) { Text("Start") }
        }
    }
}

/** What to put right before a drive, once the adapter is in. */
@Composable
private fun Hint(adapter: AdapterStatus) {
    val context = LocalContext.current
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

fun statusText(live: Runner.Live, stale: Boolean, adapter: AdapterStatus): String {
    val state = live.state
    if (state.phase == Phase.ERROR) return state.message.ifEmpty { "Something went wrong." }
    if (!live.running) return when (adapter) {
        AdapterStatus.NONE -> "Plug the OBDLink into the phone."
        AdapterStatus.BLUETOOTH_OFF -> "Bluetooth is off on this phone."
        AdapterStatus.NEEDS_PERMISSION -> "The phone needs your OK to use the adapter."
        AdapterStatus.READY -> if (live.resting) "Parked. Records by itself when the car drives." else "Not recording."
    }
    val word = if (live.demo) "Demo recording" else "Recording"
    return when (state.phase) {
        Phase.RECORDING -> if (stale) "$word. No new readings." else word
        Phase.CONNECTING -> state.message.ifEmpty { "Connecting." }
        Phase.WAITING -> state.message.ifEmpty { "Waiting for the car." }
        else -> if (adapter == AdapterStatus.NEEDS_PERMISSION) "The phone needs your OK to use the adapter."
        else state.message.ifEmpty { "Looking for the adapter." }
    }
}

/** What has no dial, in a box of its own. Beside the dials it is narrow, so there one stands below the other. */
@Composable
private fun Extras(live: Runner.Live, beside: Boolean) {
    val d = live.drive
    val guide = Guides.of(live.car)
    // Cars nobody has tried are not asked for the load.
    val work = if (guide.ownReadings || d.load != null) Extra("Load", "${show(d.load)} %") else if (Show.ENGINE_SPEED in guide.dials) Extra("Speed", "${show(d.speed)} km/h") else Extra("Engine", "${show(d.rpm)} rpm")
    val low = d.voltsLevel != Level.NONE
    val battery = Extra(if (low) "Battery LOW" else "Battery", "${show(d.volts, 1)} V", if (!low) Ink.text else if (d.voltsLevel == Level.WATCH) Ink.watch else Ink.over)
    val all = listOf(
        if (Show.BATTERY !in guide.dials) battery else work,
        if (guide.ownReadings) Extra("Misfires", show(d.misfires.value)) else if (Show.INTAKE_AIR in guide.dials) work else Extra("Intake air", "${show(d.intake)} °C"),
        Extra("Trip", if (live.state.phase == Phase.RECORDING) showTime(live.state.seconds) else DASH),
    )
    val box = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ink.tile).border(1.dp, Color(0xFF2A3138), RoundedCornerShape(12.dp))
    if (beside) Column(box.padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { for (one in all) ExtraCell(one, 13.sp, Modifier.fillMaxWidth()) }
    else Row(box.padding(vertical = 5.dp)) { for (one in all) ExtraCell(one, 17.sp, Modifier.weight(1f)) }
}

private class Extra(val name: String, val value: String, val colour: Color = Ink.text)

@Composable
private fun ExtraCell(one: Extra, size: TextUnit, modifier: Modifier) = Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(one.name, color = if (one.colour == Ink.text) Ink.dim else one.colour, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1)
    Text(one.value, color = one.colour, fontSize = size, lineHeight = size * 1.15f, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
}
