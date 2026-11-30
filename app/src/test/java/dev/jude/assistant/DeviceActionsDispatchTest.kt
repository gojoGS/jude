package dev.jude.assistant

import dev.jude.assistant.actions.PhoneAction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `DeviceActions` needs a real `Context`, so the dispatch cannot run on the JVM. What the compiler
 * cannot check is that no `else` arm swallows an action, so this pins the dispatch source: every
 * [PhoneAction] keeps its own arm and the `when` stays exhaustive by enumeration.
 */
class DeviceActionsDispatchTest {

    @Test
    fun `every phone action has its own dispatch arm`() {
        val source = deviceActionsSource()
        val missing = PhoneAction.entries.filterNot { source.contains("PhoneAction.${it.name} ->") }
        assertEquals("PhoneActions without a dispatch arm", emptyList<PhoneAction>(), missing)
    }

    @Test
    fun `dispatch has no catch-all arm`() {
        val dispatch = deviceActionsSource()
            .substringAfter("return when (action) {")
            .substringBefore("\n        }")
        assertTrue("dispatch block not found", dispatch.contains("PhoneAction."))
        assertFalse("dispatch grew an else arm", dispatch.contains("else ->"))
        assertFalse("dispatch grew an unknown action arm", dispatch.contains("Unknown action"))
    }

    /** Gradle runs tests from the module directory, IDEs often from the repo root. */
    private fun deviceActionsSource(): String {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val file = File(directory, "app/src/main/java/dev/jude/assistant/devices/DeviceActions.kt")
            if (file.isFile) return file.readText()
            directory = directory.parentFile
        }
        throw AssertionError("DeviceActions.kt not found from ${File("").absolutePath}")
    }
}
