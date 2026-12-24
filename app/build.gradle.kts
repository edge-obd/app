plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.edge.app"
    compileSdk = 35
    defaultConfig { applicationId = "com.edge.drive"; minSdk = 26; targetSdk = 35; versionCode = 11; versionName = "0.10.0" }
    buildFeatures { compose = true }
    // The one to use on the phone: a debug build draws several times slower. Signed with the computer's own debug key,
    // so either can be installed over the other. A phone that got it from another laptop must uninstall first (export trips before).
    buildTypes { release { signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // ScreenPictureTest saves pictures of the screens here.
        unitTests.all { it.systemProperty("edge.screens", layout.buildDirectory.dir("screens").get().asFile.path) }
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
