// Lumen 3 for Android phones and the Pixel Fold: Lumen 2's phone app (dxbi-stremio/tv/app, the lumenphone flavor and
// src/phonecommon, copied unchanged into src/lumenphone) on Lumen 3's engine instead of Stremio's web page. The layers
// under its screens are the TV's own (tv/src/main: player, Live TV; tv/src/shared: Stremio.kt and Engine.kt answered by
// the engine), used from where they are, not copied, so a fix there reaches both apps. See PORTING.md, "Lumen 3 for
// Android phones".
import java.util.Properties

// Lumen 2's release key, as the TV's (tv/lumen-release.jks, its passwords in tv/lumen-keystore.properties, both kept
// out of git and backed up): Lumen 3 installs over Lumen 2's phone app, so it must be signed with the same key
val lumenProps = Properties().apply {
    val f = file("../tv/lumen-keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val lumenKey = lumenProps.getProperty("storeFile")?.let { file("../tv/$it") }?.takeIf { it.exists() }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    // (the code's packages stay Lumen's, as on the TV, so the copied files are unchanged)
    namespace = "com.notdxbi.dxbi.tv"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        targetSdk = 35
        buildConfigField("String", "APP_NAME", "\"Lumen\"")
        buildConfigField("String", "TMDB_KEY", "\"${tmdbKey()}\"")
        buildConfigField("String", "UPDATE_REPO", "\"HarryTheDingle/lumen\"")
        buildConfigField("String", "UPDATE_FEED", "\"\"")
        buildConfigField("String", "APK_NAME", "\"lumen-phone.apk\"")
        // Updates from Lumen's GitHub releases, as Lumen 2's phone app did: lumen-phone.apk on the Latest release
        buildConfigField("boolean", "SELF_UPDATE", "true")
        // The status and gesture bars stay, as on the iPhone
        buildConfigField("boolean", "IMMERSIVE", "false")
        buildConfigField("boolean", "PHONE_UI", "true")
        buildConfigField("boolean", "INTRO", "false")
        buildConfigField("boolean", "OWN_INTRO", "false")
    }

    // As on the TV: "brand" (Lumen 3's icon and logo, tv/src/lumen3/res) over "device" (the phone's screens, and Lumen's
    // pictures from tv/src/lumen/res, as Lumen 2's phone app took them) over main (the TV's shared layers)
    flavorDimensions += listOf("brand", "device")
    productFlavors {
        create("lumen3") {
            dimension = "brand"
            // Lumen 2's phone app's id: Lumen 3 is its update. The version follows the TV's (tv/build.gradle.kts), as the
            // two go out on the same GitHub release and Lumen 2 checks the release's version against its own
            applicationId = "com.harrythedingle.lumen"
            versionName = "3.13.2"
            versionCode = 31302
        }
        create("lumenphone") { dimension = "device" }
    }

    sourceSets["main"].apply {
        manifest.srcFile("src/main/AndroidManifest.xml")
        java.srcDirs("../tv/src/main/java", "../tv/src/shared/java")
        res.srcDirs("../tv/src/main/res", "../tv/src/shared/res")
    }
    sourceSets["lumenphone"].apply {
        res.srcDirs("../tv/src/lumen/res")
        assets.srcDirs("../tv/src/lumen/assets")
    }
    sourceSets["lumen3"].res.srcDirs("../tv/src/lumen3/res")

    buildFeatures {
        buildConfig = true
        compose = true
    }

    signingConfigs {
        if (lumenKey != null) create("lumen") {
            storeFile = lumenKey
            storePassword = lumenProps.getProperty("storePassword")
            keyAlias = lumenProps.getProperty("keyAlias")
            keyPassword = lumenProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64") }
            // (beside the real app, as Lumen 2's were, and never offered a release over itself)
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildConfigField("boolean", "SELF_UPDATE", "false")
        }
        release {
            ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "../tv/proguard-rules.pro", "proguard-rules.pro")
            signingConfig = if (lumenKey != null) signingConfigs.getByName("lumen") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
}

/** The TMDB key Lumen uses (cast photos, trailers, facts): the TV's, kept out of git */
fun tmdbKey(): String {
    val props = Properties()
    listOf("../tv/lumen-keystore.properties", "../tv/keystore.properties").map { file(it) }.filter { it.exists() }
        .forEach { f -> f.inputStream().use { props.load(it) } }
    return (props.getProperty("tmdbKey") ?: System.getenv("LUMEN_TMDB_KEY") ?: "").trim().replace("\"", "")
}

dependencies {
    implementation(project(":engine"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // casting to a Chromecast or Google TV
    implementation("com.google.android.gms:play-services-cast-framework:22.0.0")
    implementation("androidx.mediarouter:mediarouter:1.7.0")
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // (the TV's shared player code is drawn with TV Material in places)
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.window:window:1.3.0")
    // the frosted tab bar
    implementation("dev.chrisbanes.haze:haze:1.1.1")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
}
