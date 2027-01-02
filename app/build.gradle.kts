import java.time.Duration
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.edge.app"
    compileSdk = 35
    defaultConfig { applicationId = "com.edge.drive"; minSdk = 26; targetSdk = 35; versionCode = 73; versionName = "0.11.11" }
    buildFeatures { compose = true }
    // The one to use on the phone: a debug build draws several times slower. Signed with the computer's own debug key,
    // so either can be installed over the other. A phone that got it from another laptop must uninstall first (export trips before).
    // "phone" is the owner's own: as quick as the release, with the laptop fallback of the test build. Never handed out.
    buildTypes {
        release { signingConfig = signingConfigs.getByName("debug") }
        create("phone") { initWith(getByName("release")); matchingFallbacks += "release" }
    }
    sourceSets.getByName("phone") { manifest.srcFile("src/debug/AndroidManifest.xml"); java.srcDir("src/debug/kotlin") }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // ScreenPictureTest saves pictures of the screens here.
        unitTests.all {
            it.systemProperty("edge.screens", layout.buildDirectory.dir("screens").get().asFile.path)
            // On GitHub each test class has a program of its own, two at a time: what one leaves running cannot stop the next.
            // A small computer does the same one at a time: set EDGE_ONE=1.
            val one = System.getenv("EDGE_ONE") != null
            if (one || System.getenv("CI") != null) {
                it.setForkEvery(1); it.maxParallelForks = if (one) 1 else 2
                // Says which test runs and the whole reason of a failure. A run that stands still ends after 25 minutes.
                it.testLogging { events("started", "failed"); exceptionFormat = TestExceptionFormat.FULL }
                it.timeout.set(Duration.ofMinutes(if (one) 60 else 25))
            }
            // The screen pictures take as long as everything else together, so GitHub runs them on a machine of their own. The two parts make the whole.
            when (System.getenv("EDGE_PART")) {
                "pictures" -> it.filter.includeTestsMatching("*.ScreenPictureTest")
                "rest" -> it.filter.excludeTestsMatching("*.ScreenPictureTest")
            }
        }
    }
}
dependencies {
    implementation(project(":core"))
    implementation("com.github.mik3y:usb-serial-for-android:3.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
