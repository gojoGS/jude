plugins {
    // AGP 9 ships built-in Kotlin support; do not apply org.jetbrains.kotlin.android.
    id("com.android.application") version "9.5.2" apply false
    // JVM backend and shared contracts. Keep in step with the Kotlin that AGP 9 resolves.
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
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
