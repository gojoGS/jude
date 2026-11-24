pluginManagement {
    repositories {
        // The pattern analyzer plugin is published to Maven Local, not to a remote repository.
        mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "jude"
include(":app")
include(":contracts")
// AST pattern gate definitions, consumed by :app:patternsCheck as a provider artifact.
include(":patterns")
include(":server")
// The Node backend still lives in server/; the JVM backend uses backend/ until parity.
project(":server").projectDir = file("backend")
