package dev.jude.assistant

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The backend runs wherever the user hosts it, so shipped copy must not name one deployment shape.
 * Read as text so a new label fails here before it reaches a screen.
 */
class BackendVocabularyTest {

    @Test
    fun `shipped copy never calls the backend a laptop`() {
        val offenders = (
            kotlinSources("app/src/main/java") +
                kotlinSources("contracts/src/main/kotlin") +
                xmlFiles("app/src/main/res") +
                listOf(find("app/src/main/AndroidManifest.xml"))
            )
            .flatMap { source ->
                source.readLines().withIndex()
                    .filter { (_, line) -> line.contains("laptop", ignoreCase = true) }
                    .map { (index, line) -> "${source.invariantSeparatorsPath}:${index + 1}: ${line.trim()}" }
            }
        assertEquals("shipped copy calling the backend a laptop", emptyList<String>(), offenders)
    }

    private fun kotlinSources(relative: String): List<File> =
        find(relative).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    private fun xmlFiles(relative: String): List<File> =
        find(relative).walkTopDown().filter { it.isFile && it.extension == "xml" }.toList()

    private fun find(relative: String): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val target = File(directory, relative)
            if (target.exists()) return target
            directory = directory.parentFile
        }
        throw AssertionError("$relative not found from ${File("").absolutePath}")
    }
}
