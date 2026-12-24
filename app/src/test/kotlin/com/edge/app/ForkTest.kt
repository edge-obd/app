package com.edge.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** These files hold the thinking of the app. They stay free of Android, so that a version for another system can take them as they are. See ARCHITECTURE.md. */
class ForkTest {
    private val plain = listOf(
        "BoostTimer", "Cloud", "ColourHold", "DemoHealth", "DriveModel", "Emissions", "Expected", "Format", "GitHub", "Graphs", "Health",
        "OwnChecks", "SelfTestText", "ServiceLog", "Shifts", "Trend", "TripGraphs", "TripReport",
    )

    @Test fun theThinkingNeedsNoAndroid() {
        val android = Regex("""\bandroidx?\.\w""")
        val files = plain.map { File("src/main/kotlin/com/edge/app/$it.kt") } + File("../core/src/main").walk().filter { it.extension == "kt" }
        assertTrue("too few files: ${files.size}", files.size > plain.size)
        assertEquals(emptyList<String>(), files.filter { file -> file.readLines().any { android.containsMatchIn(it.substringBefore("//")) } }.map { it.name })
    }
}
