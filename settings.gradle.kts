pluginManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2"); gradlePluginPortal(); mavenCentral() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2") // Google's mirror of Maven Central, first because Central limits shared servers
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroup("com.github.mik3y") } }
    }
}
rootProject.name = "Edgetastic"
include(":core", ":app")
