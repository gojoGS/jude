pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "jude"
include(":app")
include(":contracts")
include(":server")
// The Node backend still lives in server/; the JVM backend uses backend/ until parity.
project(":server").projectDir = file("backend")

// AST pattern gates are developed as an independent project. Point -PpatternsHome at it to
// include the build and the :patterns module; without the property the normal build is unchanged.
val patternsHome = providers.gradleProperty("patternsHome").orNull
if (patternsHome != null) {
    includeBuild(patternsHome)
    include(":patterns")
}
