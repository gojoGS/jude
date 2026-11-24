pluginManagement {
    repositories {
        // The analyzer plugin is published to GitHub Packages. CI supplies GITHUB_ACTOR and
        // GITHUB_TOKEN from a read:packages secret; without them the build falls back to Maven
        // Local, which is how a workstation consumes an unpublished snapshot. The block cannot
        // see script-level values, so the environment is read here.
        val packagesUser = System.getenv("GITHUB_ACTOR")
        val packagesToken = System.getenv("GITHUB_TOKEN")
        if (!packagesUser.isNullOrBlank() && !packagesToken.isNullOrBlank()) {
            maven {
                url = uri("https://maven.pkg.github.com/gojoGS/kotlin-patterns")
                credentials {
                    username = packagesUser
                    password = packagesToken
                }
            }
        }
        mavenLocal()
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        val packagesUser = System.getenv("GITHUB_ACTOR")
        val packagesToken = System.getenv("GITHUB_TOKEN")
        if (!packagesUser.isNullOrBlank() && !packagesToken.isNullOrBlank()) {
            maven {
                url = uri("https://maven.pkg.github.com/gojoGS/kotlin-patterns")
                credentials {
                    username = packagesUser
                    password = packagesToken
                }
            }
        }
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
