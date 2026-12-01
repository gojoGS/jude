pluginManagement {
    repositories {
        // The analyzer plugin is vendored under vendor/maven so a fresh clone and public CI
        // resolve it with no package-registry credentials. Refresh the vendored set from the
        // kotlin-patterns repository when the analyzer version changes.
        maven { url = uri("vendor/maven") }
        mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("vendor/maven") }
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
// The JVM backend lives in backend/ but keeps the module name :server.
project(":server").projectDir = file("backend")
