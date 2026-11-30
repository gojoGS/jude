plugins {
    // AGP 9 ships built-in Kotlin support, but KSP (Hilt, Room) has no release for the Kotlin it
    // bundles, so Kotlin is pinned explicitly and built-in support is disabled in gradle.properties.
    // Keep every Kotlin plugin on one version.
    id("com.android.application") version "9.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
    id("com.google.devtools.ksp") version "2.3.14" apply false
    id("com.google.dagger.hilt.android") version "2.60.1" apply false
    // Static analysis gate. Every finding fails the build; rules live in config/detekt/detekt.yml.
    id("io.gitlab.arturbosch.detekt") version "1.23.8" apply false
}

// One entry point for the blocking gates CI runs. The text ratchet (`scripts/check-patterns.sh`)
// stays a separate step because it needs a POSIX shell.
tasks.register("verify") {
    group = "verification"
    description = "Tests, Android lint, and detekt for every module."
    dependsOn(
        ":contracts:test",
        ":server:test",
        ":app:testDebugUnitTest",
        ":app:lintDebug",
        ":contracts:detekt",
        ":server:detekt",
        ":app:detekt",
    )
}
