plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("dev.detekt")
    id("info.solidsoft.pitest")
    application
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

// Version alignment lives here: one place to bump when a Ktor train moves.
val ktorVersion = "3.6.1"
val coroutinesVersion = "1.10.2"

dependencies {
    implementation(project(":contracts"))

    implementation("io.ktor:ktor-server-core:$ktorVersion")
    implementation("io.ktor:ktor-server-netty:$ktorVersion")
    implementation("io.ktor:ktor-server-content-negotiation:$ktorVersion")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktorVersion")
    implementation("io.ktor:ktor-server-auth:$ktorVersion")
    implementation("io.ktor:ktor-server-status-pages:$ktorVersion")
    implementation("io.ktor:ktor-server-call-logging:$ktorVersion")
    implementation("io.ktor:ktor-server-call-id:$ktorVersion")
    implementation("io.ktor:ktor-server-sse:$ktorVersion")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
    implementation("io.modelcontextprotocol:kotlin-sdk-server:0.16.0")
    implementation("org.xerial:sqlite-jdbc:3.54.1.0")
    implementation("ch.qos.logback:logback-classic:1.5.38")

    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host:$ktorVersion")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")
}

application {
    mainClass.set("dev.jude.server.MainKt")
    // The HTTP layer is small; the OpenCode child process is where memory goes.
    applicationDefaultJvmArgs = listOf("-Xmx256m", "-XX:+UseG1GC")
}

detekt {
    buildUponDefaultConfig = true
    // The old `maxIssues: 0` failed on any finding, regardless of its severity.
    failOnSeverity = dev.detekt.gradle.extensions.FailOnSeverity.Info
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    source.setFrom(files("src/main/kotlin"))
    parallel = true
}

tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
    jvmTarget = "21"
    reports {
        html.required.set(true)
        sarif.required.set(true)
    }
}

// Mutation testing: a surviving mutant is a test that would not notice the bug. Run on CI as its
// own job (it is slow); the threshold is the measured floor and may only go up.
pitest {
    targetClasses.set(
        listOf(
            "dev.jude.server.OpencodeParse*",
            "dev.jude.server.RateLimiter*",
            "dev.jude.server.ReplyLanguage*",
            "dev.jude.server.Backup*",
            "dev.jude.server.TurnContext*",
            "dev.jude.server.Weather*",
        ),
    )
    targetTests.set(listOf("dev.jude.server.*"))
    // Measured floor on the current suite (79% mutation coverage, 94% line coverage). Raise both
    // as the tests improve; never lower them to make a build pass.
    mutationThreshold.set(78)
    coverageThreshold.set(90)
    outputFormats.set(listOf("HTML", "XML"))
    timestampedReports.set(false)
    threads.set(4)
}
