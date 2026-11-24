plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation("io.github.gojogs.patterns:core")
    implementation("io.github.gojogs.patterns:psi")
}

/**
 * Runs the AST pattern gates over the app source. The shell gates in `scripts/check-patterns.sh`
 * stay authoritative until every pattern here reports the same findings.
 */
tasks.register<JavaExec>("checkPatterns") {
    group = "verification"
    description = "Runs the AST pattern gates over app/src/main/java."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.jude.patterns.PatternsKt")
    args(rootDir.resolve("app/src/main/java").absolutePath)
}
