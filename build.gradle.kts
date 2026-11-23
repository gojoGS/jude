plugins {
    // AGP 9 ships built-in Kotlin support; do not apply org.jetbrains.kotlin.android.
    id("com.android.application") version "9.5.2" apply false
    // JVM backend and shared contracts. Keep in step with the Kotlin that AGP 9 resolves.
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
}
