pluginManagement {
    repositories { gradlePluginPortal(); google(); mavenCentral() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "Lumos"
include(":engine")
// Lumos for Android TV
include(":tv")
// Lumen 3 for Android phones and the Pixel Fold
include(":phone")
