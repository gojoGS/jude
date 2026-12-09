package dev.jude.server

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The agent's Gmail write permissions. The template is deny-by-default, so a mail-organization
 * tool that is not re-allowed after the wildcard denies simply does not exist at runtime; this test
 * is the only thing that notices when that happens.
 */
class AgentPermissionsTest {

    private val agent: JsonObject by lazy {
        ((Workspace.template()["agents"] as JsonObject)["jude"] as JsonObject)
    }

    private val permissions: List<JsonObject> by lazy {
        (agent["permissions"] as JsonArray).map { it as JsonObject }
    }

    @Test
    fun `mail organization tools are allowed after the wildcard denies`() {
        val allowed = permissions
            .filter { it.str("effect") == "allow" }
            .map { it.str("action") }
        assertTrue(allowed.contains("google-workspace_list_gmail_labels"))
        assertTrue(allowed.contains("google-workspace_modify_gmail_message_labels"))
        assertTrue(allowed.contains("google-workspace_batch_modify_gmail_message_labels"))
    }

    @Test
    fun `file tools are allowed after the wildcard deny`() {
        val allowed = permissions
            .filter { it.str("effect") == "allow" }
            .map { it.str("action") }
        assertTrue(allowed.contains("file_*"))
    }

    @Test
    fun `code mode and web fetch are allowed after the wildcard deny`() {
        val allowed = permissions
            .filter { it.str("effect") == "allow" }
            .map { it.str("action") }
        assertTrue(allowed.contains("execute"))
        assertTrue(allowed.contains("webfetch"))

        val denyIndex = permissions.indexOfFirst {
            it.str("action") == "*" && it.str("effect") == "deny"
        }
        for (action in listOf("execute", "webfetch")) {
            val allowIndex = permissions.indexOfFirst {
                it.str("action") == action && it.str("effect") == "allow"
            }
            assertTrue("$action must be allowed after the wildcard deny", allowIndex > denyIndex)
        }
    }

    @Test
    fun `every allow comes after the deny it carves out of`() {
        val denyIndex = permissions.indexOfFirst {
            it.str("action") == "google-workspace_modify_*" && it.str("effect") == "deny"
        }
        val allowIndex = permissions.indexOfFirst {
            it.str("action") == "google-workspace_modify_gmail_message_labels" &&
                it.str("effect") == "allow"
        }
        assertTrue("deny must exist", denyIndex >= 0)
        assertTrue("allow must come after the deny it overrides", allowIndex > denyIndex)
    }

    @Test
    fun `the prompt explains archiving, read state, and stars, and forbids deletion`() {
        val system = agent.str("system")
        assertTrue(system.contains("archive removes the INBOX label"))
        assertTrue(system.contains("mark read removes UNREAD"))
        assertTrue(system.contains("star adds STARRED"))
        assertTrue(system.contains("Never delete, trash, or mark mail as spam"))
        assertTrue(system.contains("phone_request_confirmation"))
        assertTrue(system.contains("never for more than 25"))
    }

    @Test
    fun `browse tools are allowed after the wildcard deny`() {
        val allowed = permissions
            .filter { it.str("effect") == "allow" }
            .map { it.str("action") }
        assertTrue(allowed.contains("browse_*"))

        val denyIndex = permissions.indexOfFirst {
            it.str("action") == "*" && it.str("effect") == "deny"
        }
        val allowIndex = permissions.indexOfFirst {
            it.str("action") == "browse_*" && it.str("effect") == "allow"
        }
        assertTrue("browse_* must be allowed after the wildcard deny", allowIndex > denyIndex)
    }

    @Test
    fun `the default deny stays the first rule`() {
        val first = permissions.first()
        assertEquals("*", first.str("action"))
        assertEquals("*", first.str("resource"))
        assertEquals("deny", first.str("effect"))
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
}
