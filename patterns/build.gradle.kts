plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(25)
}

/**
 * Gate definitions only. The analyzer itself arrives through the `io.github.gojogs.patterns`
 * plugin applied in :app, which resolves the CLI from vendor/maven; this module is consumed as a
 * provider artifact, so its patterns are discovered with ServiceLoader.
 */
dependencies {
    implementation("io.github.gojogs.patterns:core:0.3.0-SNAPSHOT")
    implementation("io.github.gojogs.patterns:semantic:0.3.0-SNAPSHOT")
}
