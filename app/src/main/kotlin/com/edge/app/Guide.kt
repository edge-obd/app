package com.edge.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/** What one page is for, in the owner's words. The long version with pictures is docs/USER_GUIDE.md of the public project. */
internal class PageGuide(val sign: ImageVector, val title: String, val short: String, val lines: List<String>)

internal val GUIDE = listOf(
    PageGuide(Signs.GAUGE, "Drive", "The gauges, for a short look", listOf(
        "The dials are chosen for your car: what is most likely to tell of trouble first.",
        "Green is normal, yellow means watch it, red is over the limit. The numbers are provisional.",
        "The whitish blue mark shows where the reading should be now, such as the boost the car asks for.",
        "While the car moves only this page is there. Do not read it while you drive.",
    )),
    PageGuide(Signs.CHART, "Readings", "Live graphs", listOf(
        "Readings that belong together share a graph, such as boost and its target.",
        "Two lines that part are more telling than one high number.",
        "A dash means the car did not answer. A value is never guessed.",
    )),
    PageGuide(Signs.ROAD, "Trips", "Every recorded drive", listOf(
        "Open shows everything about a drive on one page. Share takes the data, the video or both to another app, such as YouTube or mail. Copy puts the files in your folder. Only you can delete a trip.",
        "At the top: what stood out. Below: the video if there is one, moments, the same graphs as on Readings, and each part of the car.",
        "The bar above the graphs is the whole trip. Move the window in it, or pull its ends to see more or less. Tap a graph, or hold and move, and all graphs and the video go to that moment.",
        "In the demo there is a simulated drive to try it with.",
    )),
    PageGuide(Signs.PULSE, "Health", "How the car changes over months", listOf(
        "The newest trips are compared with the first ones of the same car. The band is where it used to be.",
        "Enter the mileage and past services. Then it says what is due.",
        "It shows change. It cannot say when a part will fail.",
    )),
    PageGuide(Signs.WARNING, "Codes", "Trouble codes, read only", listOf(
        "Press Read codes with the engine or ignition on. Each code says what it means and where to look first.",
        "The car's own test results show parts that still pass but come close to their limit.",
        "The app can never clear a code or change anything in the car.",
    )),
    PageGuide(Signs.COG, "Settings", "Car, adapter, recording, dashcam, sending", listOf(
        "Record every drive by itself: leave the phone and the adapter in the car. It rests while the car is parked.",
        "Dashcam: films during trip recording with the camera you choose. It pauses when the car stands. No sound, and the video stays on this phone unless you share it.",
        "Send trips: to EDGE-OBD without your name, to a private GitHub repository, or to a server of your own. You can turn it off here at any time. Video is never sent.",
        "Demo: a simulated car, to try every page without yours.",
    )),
)

@Composable
internal fun GuideCard() = Fold(Signs.LIST, "Guide", "What each page shows and does") {
    for (page in GUIDE) Fold(page.sign, page.title, page.short) { for (line in page.lines) Dim(line) }
}
