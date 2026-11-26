import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// All secrets live in local.properties, which is git-ignored and never committed.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val backendUrl: String = localProps.getProperty("backend.url", "")
val backendToken: String = localProps.getProperty("backend.token", "")
// Spotify Authorization Code + PKCE client id. Empty is a supported state: Spotify tools fall
// back to opening the installed app's search screen.
val spotifyClientId: String = localProps.getProperty("spotify.clientId", "").trim()

android {
    namespace = "dev.jude.assistant"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.jude.assistant"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            // Compile-time defaults only: on first run the app migrates them into the encrypted
            // pairing store (Settings -> Connection manages the live pairing).
            buildConfigField("String", "BACKEND_URL", "\"$backendUrl\"")
            buildConfigField("String", "BACKEND_TOKEN", "\"$backendToken\"")
            buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
        }
        release {
            isMinifyEnabled = false
            // Release builds ship no backend secret; pairing happens on the device.
            buildConfigField("String", "BACKEND_URL", "\"\"")
            buildConfigField("String", "BACKEND_TOKEN", "\"\"")
            buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
        }
    }
}

dependencies {
    // OkHttp 5.5.x requires compileSdk 37; pin the stable 4.x line until we move compileSdk.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.github.gkonovalov.android-vad:silero:2.0.10")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
}
