import java.util.Properties

plugins {
    id("com.android.application")
    // Resolved from Maven Local; see settings.gradle.kts. Runs :patterns:patternsCheck.
    id("io.github.gojogs.patterns") version "0.3.0-SNAPSHOT"
    id("org.jetbrains.kotlin.plugin.serialization")
    id("io.gitlab.arturbosch.detekt")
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

val compileSdkLevel = 36

android {
    namespace = "dev.jude.assistant"
    compileSdk = compileSdkLevel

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

    lint {
        // UI copy belongs in strings.xml. Both checks are warnings by default, which lets new
        // literals accumulate; #25 moved the existing ones, so keep the count at zero.
        error += "HardcodedText"
        error += "SetTextI18n"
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
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Release builds must obtain keys from the backend or the on-device pairing flow,
            // never a bundled key.
            buildConfigField("String", "BACKEND_URL", "\"\"")
            buildConfigField("String", "BACKEND_TOKEN", "\"\"")
            buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
        }
    }
}

// AST pattern gates, defined in patterns/. Deliberately not attached to `check`: the semantic
// gates report more than the text budgets allow, and narrowing them is a separate decision.
// Resolved lazily so a build that never runs the gates (server, contracts) works without an SDK.
val androidJar = provider {
    val sdk = localProps.getProperty("sdk.dir")?.trim()?.takeIf { it.isNotEmpty() }
        ?: System.getenv("ANDROID_HOME")?.trim()?.takeIf { it.isNotEmpty() }
        ?: error("patterns: set sdk.dir in local.properties or ANDROID_HOME to locate android.jar")
    File("$sdk/platforms/android-$compileSdkLevel/android.jar").takeIf { it.isFile }
        ?: error("patterns: android.jar for compileSdk $compileSdkLevel not found under $sdk")
}

patterns {
    sourceRoots.from(
        layout.projectDirectory.dir("src/main/java"),
        layout.buildDirectory.dir("generated/source/buildConfig/debug"),
    )
    // `debugCompileClasspath` does not exist until AGP has configured its variants, so match it
    // by name and let resolution happen when the task runs.
    classpath.from(configurations.matching { it.name == "debugCompileClasspath" })
    classpath.from(androidJar)
    configFile = rootProject.layout.projectDirectory.file("patterns/gates.yaml")
    // Pilot: the findings are not yet a gate. CI runs the task to exercise the analyzer and its
    // cache; flip this off when the text gates retire.
    allowFindings = true
}

// The BuildConfig reads resolve against the generated source, so it must exist first.
tasks.named("patternsCheck") {
    dependsOn("generateDebugBuildConfig")
}

// Static analysis over the hand-written sources; generated BuildConfig output is excluded.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    source.setFrom(files("src/main/java"))
    parallel = true
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "17"
    reports {
        html.required.set(true)
        sarif.required.set(true)
    }
}

dependencies {
    patterns(project(":patterns"))
    // The wire contract lives here: DTOs, tool payloads, and the shared JSON instance.
    // Do not mirror its types in the app; importing them is cheaper than pinning copies by test.
    implementation(project(":contracts"))
    // OkHttp 5.5.x requires compileSdk 37; pin the stable 4.x line until we move compileSdk.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("com.google.android.material:material:1.14.0")
    implementation("com.github.gkonovalov.android-vad:silero:2.0.10")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for JVM tests; the Android stub throws on every method.
    testImplementation("org.json:json:20240303")
}
