import java.time.Duration
import java.util.Properties

plugins {
    id("com.android.application")
    // Resolved from vendor/maven; see settings.gradle.kts. Runs :patterns:patternsCheck.
    id("io.github.gojogs.patterns") version "0.3.0-SNAPSHOT"
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    id("dev.detekt")
}

// All secrets live in local.properties, which is git-ignored and never committed.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// Spotify Authorization Code + PKCE client id. Empty is a supported state: Spotify tools fall
// back to opening the installed app's search screen.
val spotifyClientId: String = localProps.getProperty("spotify.clientId", "").trim()

// Release numbering comes from the release workflow, which derives both values from the last
// v<major>.0 tag. Everything else builds as 1.0, the first release.
val releaseVersionName: String = providers.gradleProperty("jude.versionName").getOrElse("1.0")
val releaseVersionCode: Int = providers.gradleProperty("jude.versionCode").getOrElse("1").toInt()

// Release signing keys are secrets, so they follow the same rule as every other key: they live
// in the git-ignored local.properties, never in the repository. CI writes those four entries from
// repository secrets. Without them the release APK stays unsigned, which is still a valid build.
val signingStoreFile = localProps.getProperty("signing.storeFile")?.trim()?.takeIf { it.isNotEmpty() }
val signingStorePassword = localProps.getProperty("signing.storePassword")
val signingKeyAlias = localProps.getProperty("signing.keyAlias")
val signingKeyPassword = localProps.getProperty("signing.keyPassword")

val compileSdkLevel = 36

android {
    namespace = "dev.jude.assistant"
    compileSdk = compileSdkLevel

    defaultConfig {
        applicationId = "dev.jude.assistant"
        minSdk = 35
        targetSdk = 35
        versionCode = releaseVersionCode
        versionName = releaseVersionName
    }

    buildFeatures {
        buildConfig = true
        viewBinding = false
        compose = true
    }

    testOptions {
        // Compose UI tests run on the JVM through Robolectric; resources must be packaged for that.
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        // UI copy belongs in strings.xml. Both checks are warnings by default, which lets new
        // literals accumulate; #25 moved the existing ones, so keep the count at zero.
        error += "HardcodedText"
        error += "SetTextI18n"
        // These three report that a newer dependency, plugin or Gradle release exists than the
        // pinned one. Their number follows what the release indexes publish that day, not the
        // sources it runs over, so an unrelated branch fails the warning budget the same day a
        // library ships. Dependencies move on purpose through their own upgrades.
        disable += "GradleDependency"
        disable += "NewerVersionAvailable"
        disable += "AndroidGradlePluginVersion"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    signingConfigs {
        // Created only when local.properties carries the keys, so a plain clone still builds.
        if (signingStoreFile != null) {
            create("release") {
                storeFile = rootProject.file(signingStoreFile)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            // No bundled endpoint or token in any build. The phone must be paired once from
            // Settings -> Connection; a build can never overwrite that saved server.
            buildConfigField("String", "BACKEND_URL", "\"\"")
            buildConfigField("String", "BACKEND_TOKEN", "\"\"")
            buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
        }
        release {
            // Ship only the phone ABI; the other bundled ABIs are emulator/legacy 32-bit targets
            // and account for most of the APK size. Debug keeps every ABI for emulator testing.
            ndk {
                abiFilters.clear()
                abiFilters.add("arm64-v8a")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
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
    // A finding fails the build. The gate starts green: a new JSON boundary, a new theme read, or
    // a blocking wait needs an explicit exclude in patterns/, reviewed as a gate change.
    allowFindings = false
}

// The BuildConfig reads resolve against the generated source, so it must exist first.
tasks.named("patternsCheck") {
    dependsOn("generateDebugBuildConfig")
}

// Room writes its schema snapshots here; they are the source of truth for migrations.
configure<com.google.devtools.ksp.gradle.KspExtension> {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

// Static analysis over the hand-written sources; generated BuildConfig output is excluded.
detekt {
    buildUponDefaultConfig = true
    // The old `maxIssues: 0` failed on any finding, regardless of its severity.
    failOnSeverity = dev.detekt.gradle.extensions.FailOnSeverity.Info
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    source.setFrom(files("src/main/java"))
    parallel = true
}

tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    jvmTarget = "17"
    reports {
        html.required.set(true)
        sarif.required.set(true)
    }
}

// A stalled test worker logs nothing, so CI sets TEST_LOG=started and names each test as it
// starts; a run that has to be cancelled then ends with the test it was executing.
tasks.withType<Test>().configureEach {
    // A single stuck test must fail the task instead of holding the job. A full run takes about
    // a minute even on a cold CI runner.
    timeout.set(Duration.ofMinutes(15))
    when (providers.environmentVariable("TEST_LOG").orNull) {
        "started" -> testLogging { events("started", "failed") }
        "failed" -> testLogging { events("failed") }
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
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Compose is the presentation layer. Versions are pinned instead of a BOM because the
    // newest BOM requires compileSdk 37; these are the newest releases that compile against 36.
    implementation("androidx.compose.ui:ui:1.11.4")
    implementation("androidx.compose.ui:ui-graphics:1.11.4")
    implementation("androidx.compose.ui:ui-tooling-preview:1.11.4")
    implementation("androidx.compose.foundation:foundation:1.11.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.navigation:navigation-compose:2.9.8")

    debugImplementation("androidx.compose.ui:ui-tooling:1.11.4")
    // Declares the ComponentActivity createComposeRule launches; Robolectric reads the debug manifest.
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.11.4")

    implementation("com.google.dagger:hilt-android:2.60.1")
    ksp("com.google.dagger:hilt-compiler:2.60.1")
    implementation("androidx.hilt:hilt-navigation-compose:1.3.0")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    testImplementation("androidx.room:room-testing:2.8.5")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for JVM tests; the Android stub throws on every method.
    testImplementation("org.json:json:20240303")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.11.4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
