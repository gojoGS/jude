package dev.jude.assistant

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Package layering, pinned in source because the app is one Gradle module: the compiler cannot
 * stop an action from importing a screen. Read as text so the rules run on the JVM with no device
 * and no new dependency. A rule that fires is a real leak; move the shared type down a layer
 * instead of adding an exception here.
 */
class LayeringTest {

    private val domainPackages = listOf(
        "actions",
        "data",
        "voice",
        "conversation",
        "automation",
        "calendar",
        "reminders",
        "capture",
        "session",
        "backend",
    )

    @Test
    fun `package declarations match the source directory`() {
        val mismatched = (sourceFiles("app/src/main/java") + sourceFiles("contracts/src/main/kotlin"))
            .filter { file ->
                val expected = file.parentFile.invariantSeparatorsPath
                    .substringAfter("dev/jude/")
                    .replace('/', '.')
                    .let { "dev.jude.$it" }
                declaredPackage(file) != expected
            }
            .map { file -> "${file.path}: ${declaredPackage(file)}" }
        assertEquals("files whose package does not match their directory", emptyList<String>(), mismatched)
    }

    @Test
    fun `domain packages do not import the ui`() {
        val uiImport = Regex("""^import dev\.jude\.assistant\.ui\.""")
        val allowed = Regex("""^import dev\.jude\.assistant\.ui\.navigation\.""")
        val leaking = appFiles()
            .filter { file ->
                declaredPackage(file)?.let { pkg ->
                    domainPackages.any { pkg == "dev.jude.assistant.$it" || pkg.startsWith("dev.jude.assistant.$it.") }
                } == true
            }
            .flatMap { file ->
                imports(file)
                    .filter { uiImport.containsMatchIn(it) && !allowed.containsMatchIn(it) }
                    .map { "${file.path}: $it" }
            }
        assertEquals("domain files importing the ui", emptyList<String>(), leaking)
    }

    @Test
    fun `contracts stay free of platform and app types`() {
        val forbidden = Regex("""^import (android\.|androidx\.|okhttp3\.|dev\.jude\.assistant\.)""")
        val leaking = sourceFiles("contracts/src/main/kotlin").flatMap { file ->
            imports(file).filter { forbidden.containsMatchIn(it) }.map { "${file.path}: $it" }
        }
        assertEquals("contracts importing platform or app types", emptyList<String>(), leaking)
    }

    @Test
    fun `app never imports the backend module`() {
        val leaking = appFiles().flatMap { file ->
            imports(file).filter { it.startsWith("import dev.jude.server.") }.map { "${file.path}: $it" }
        }
        assertEquals("app importing server types", emptyList<String>(), leaking)
    }

    private fun appFiles(): List<File> = sourceFiles("app/src/main/java")

    private fun sourceFiles(relative: String): List<File> {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val root = File(directory, relative)
            if (root.isDirectory) return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            directory = directory.parentFile
        }
        throw AssertionError("$relative not found from ${File("").absolutePath}")
    }

    private fun declaredPackage(file: File): String? =
        file.readLines().firstOrNull { it.startsWith("package ") }
            ?.removePrefix("package ")?.trim()

    private fun imports(file: File): List<String> =
        file.readLines().filter { it.startsWith("import ") }.map { it.trim() }
}
