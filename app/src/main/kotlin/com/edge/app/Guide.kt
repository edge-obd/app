package com.edge.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A number on the picture, [x] and [y] from 0 to 1 of it, and what is there. */
internal class Mark(val x: Float, val y: Float, val text: String)

/** One page in a picture with numbers and few words. guide_pictures.py cuts the pictures. [wide]: how much of the width it takes. */
internal class PageGuide(
    val sign: ImageVector, val title: String, val short: String, @DrawableRes val picture: Int, val marks: List<Mark>, val note: String = "", val wide: Float = 1f,
)

internal val GUIDE = listOf(
    PageGuide(Signs.GAUGE, "Drive", "The gauges, for a short look", R.drawable.guide_drive, listOf(
        Mark(.06f, .03f, "Coolant on the needle. Oil outside and transmission inside as bars. Blue is cold, green is good, red is too hot."),
        Mark(.38f, .37f, "Boost: the needle is what the engine has, the white line what it requests, the small pointer at the rim the most of this drive. Inside: slip of the transmission. A short green bar at the top is good."),
        Mark(.06f, .72f, "Fuel trim. Near 0 is good. The outside pointer is the long-term trim, the fill of the light bar the actual rail pressure, the white line the requested one."),
        Mark(.77f, .07f, "Total load of engine, transmission, turbo and alternator, calculated. The ring is the last 30 minutes, brighter and longer for more. Blue is cold, gray is all warm: ready for strong acceleration."),
        Mark(.12f, .385f, "Misfires. One bar per cylinder. On the ring: when they happened."),
        Mark(.77f, .77f, "Battery. The ring is its voltage over 30 minutes, the bar inside the estimated charge."),
    ), "Yellow comes early, to give you time before a check engine light. While the car moves only this page is there. Do not read it while you drive.", wide = .74f),
    PageGuide(Signs.CHART, "Readings", "Live graphs", R.drawable.guide_readings, listOf(
        Mark(.93f, .06f, "The number now, and the lowest and highest below it."),
        Mark(.93f, .55f, "Blue is what the car does, orange what it wants. Lines that part tell more than one high number."),
    ), "A dash means the car did not answer. A value is never guessed."),
    PageGuide(Signs.ROAD, "Trips", "Every recorded drive", R.drawable.guide_trips, listOf(
        Mark(.50f, .032f, "What stood out. Tap one to go to that moment."),
        Mark(.5f, .43f, "The whole trip. Move the window or pull its ends."),
        Mark(.93f, .75f, "The same graphs as on Readings. Tap or hold and move, and all of them and the video follow."),
    ), "Share sends the data, the video or both. Older drives that are safe in the cloud are archived: one line at the end shows them."),
    PageGuide(Signs.PULSE, "Health", "How the car changes over months", R.drawable.guide_health, listOf(
        Mark(.52f, .045f, "What service is due. Enter the mileage and past services."),
        Mark(.24f, .737f, "Each dot is a trip. The green band is where it used to be."),
    ), "It shows change. It cannot say when a part will fail."),
    PageGuide(Signs.ENGINE, "EcoBoost check", "On top of Health, for Ford's EcoBoost engines", R.drawable.guide_drive, listOf(
        Mark(.38f, .37f, "Boost and fuel pressure: what the engine asks for against what arrives."),
        Mark(.12f, .385f, "Misfires by cylinder, also after a cold start. The same one again and again: check the coolant level with the engine cold."),
        Mark(.06f, .72f, "Fuel trim and knock before and after each fill-up. It is still learning what gas does."),
        Mark(.06f, .03f, "Coolant, oil and transmission heat. No reading shows the coolant level."),
        Mark(.77f, .77f, "Battery charge from trip to trip."),
    ), "The dials show this moment, the check compares your trips. Red is for what to look at first. It cannot say that an engine is fine.", wide = .74f),
    PageGuide(Signs.WARNING, "Codes", "Trouble codes, read only", R.drawable.guide_codes, listOf(
        Mark(.93f, .06f, "Read codes while parked, with the ignition or engine on."),
        Mark(.42f, .466f, "What the code means and how urgent it is."),
        Mark(.42f, .653f, "Where to look first."),
    ), "Code history shows what came up and how it ended: still there, went away by itself, or cleared. The app can never clear a code or change anything in the car."),
    PageGuide(Signs.COG, "Settings", "Recording, adapter, dashcam, units", R.drawable.guide_settings, listOf(
        Mark(.42f, .245f, "Auto drive records by itself. Leave the phone and the adapter in the car."),
        Mark(.52f, .768f, "Dashcam: films while the car drives, without sound. The video stays on this phone unless you share it."),
        Mark(.45f, .919f, "Demo: a simulated car. On Drive swipe up or down for scenarios."),
    ), "EDGE-OBD analysis sends finished trips without your name. You can turn it off at any time. Video is never sent."),
)

@Composable
internal fun GuideCard() = Fold(Signs.BOOK, "Guide", "Every page in one picture") {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    for (page in GUIDE) Fold(page.sign, page.title, page.short) { PagePicture(page) }
    Quiet("Report a problem", Ink.grey) { message = if (openPage(context, "$APP_PAGE/issues")) "" else "This phone has no browser." }
    if (message.isNotEmpty()) Dim(message)
}

@Composable
internal fun PagePicture(page: PageGuide) {
    val picture = painterResource(page.picture)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.fillMaxWidth(page.wide).aspectRatio(picture.intrinsicSize.width / picture.intrinsicSize.height)) {
            Image(
                picture, "The page ${page.title}, with numbers", contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Color(0xFF39424B), RoundedCornerShape(12.dp)),
            )
            page.marks.forEachIndexed { i, mark -> Number(i + 1, Modifier.offset(maxWidth * mark.x - 11.dp, maxHeight * mark.y - 11.dp)) }
        }
    }
    page.marks.forEachIndexed { i, mark -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Number(i + 1); Dim(mark.text) } }
    if (page.note.isNotEmpty()) Dim(page.note)
}

@Composable
private fun Number(number: Int, modifier: Modifier = Modifier) =
    Box(modifier.size(22.dp).background(Color(0xFF0B0E11), CircleShape).border(1.5.dp, Ink.cold, CircleShape), contentAlignment = Alignment.Center) {
        Text("$number", color = Ink.text, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
    }
