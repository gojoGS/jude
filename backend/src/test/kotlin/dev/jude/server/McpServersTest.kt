package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.McpServerCreate
import dev.jude.contracts.McpServerDto
import dev.jude.contracts.McpServerUpdate
import kotlinx.coroutines.test.runTest
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpServersTest {

    private class FakeProbe(var failure: String? = null) : McpProbe {
        var calls = 0
        var lastUrl: String? = null
        var lastToken: String? = null

        override suspend fun check(url: String, token: String?): String? {
            calls++
            lastUrl = url
            lastToken = token
            return failure
        }
    }

    private class Fixture(val dir: Path) {
        val probe = FakeProbe()
        val file: Path = dir.resolve("mcp.json")
        var writes = 0
        val servers = McpServers(
            file = file,
            probe = probe,
            onChange = { writes++ },
            log = LoggerFactory.getLogger(McpServersTest::class.java),
        )
    }

    private fun fixture(): Fixture = Fixture(Files.createTempDirectory("jude-mcp-servers"))

    private fun create(name: String, url: String = "https://example.test/mcp", token: String? = null) =
        McpServerCreate(name = name, url = url, token = token)

    @Test
    fun `a saved token is stored, reported as hasToken, and never serialized`() = runTest {
        val fixture = fixture()

        val saved = fixture.servers.add(create("Home Assistant", token = "s3cret-token"))
        val server = (saved as McpSaveResult.Saved).server
        assertEquals("s3cret-token", server.token)
        assertEquals("s3cret-token", McpStore.read(fixture.file, LoggerFactory.getLogger("test")).single().token)

        val json = JudeJson.encodeToString(
            McpServerDto.serializer(),
            server.toDto(connected = true, toolCount = 4),
        )
        assertFalse(json.contains("s3cret-token"))
        assertFalse(json.contains("\"token\""))
        assertTrue(json.contains("\"hasToken\":true"))
        assertEquals(1, fixture.writes, "a write regenerates the workspace config")
    }

    @Test
    fun `duplicate names are rejected case and space insensitively before probing`() = runTest {
        val fixture = fixture()
        fixture.servers.add(create("Home Assistant"))

        val duplicate = fixture.servers.add(create("home   assistant"))
        assertTrue(duplicate is McpSaveResult.Duplicate)
        assertEquals(1, fixture.servers.list().size)
        assertEquals(1, fixture.probe.calls, "the duplicate is refused before a network probe")
    }

    @Test
    fun `built-in names are reserved`() = runTest {
        val fixture = fixture()

        assertTrue(fixture.servers.add(create("Phone")) is McpSaveResult.Invalid)
        assertTrue(fixture.servers.add(create("google workspace")) is McpSaveResult.Invalid)
        assertEquals(0, fixture.probe.calls)
    }

    @Test
    fun `a bad url is rejected before probing`() = runTest {
        val fixture = fixture()

        for (url in listOf("not a url", "ftp://example.test/mcp", "https:///mcp", "")) {
            val result = fixture.servers.add(create("Server", url = url))
            assertTrue(result is McpSaveResult.Invalid, url)
        }
        assertEquals(0, fixture.probe.calls)
        assertTrue(fixture.servers.list().isEmpty())
    }

    @Test
    fun `an unreachable server is not saved`() = runTest {
        val fixture = fixture()
        fixture.probe.failure = "connection refused"

        val result = fixture.servers.add(create("Remote", token = "abc"))
        assertTrue(result is McpSaveResult.Unreachable)
        assertFalse(Files.exists(fixture.file))
        assertTrue(fixture.servers.list().isEmpty())
        assertEquals(0, fixture.writes)
        assertTrue(fixture.probe.lastToken == "abc", "the probe authenticates with the new token")
    }

    @Test
    fun `the list is capped at twenty servers`() = runTest {
        val fixture = fixture()
        repeat(McpStore.MAX_SERVERS) { index ->
            assertTrue(fixture.servers.add(create("Server $index")) is McpSaveResult.Saved)
        }

        val overflow = fixture.servers.add(create("One too many"))
        assertTrue(overflow is McpSaveResult.Invalid)
        assertEquals(McpStore.MAX_SERVERS, fixture.servers.list().size)
    }

    @Test
    fun `update renames, retargets, toggles, and replaces the token`() = runTest {
        val fixture = fixture()
        val original = (fixture.servers.add(create("Old", token = "old-token")) as McpSaveResult.Saved).server

        val updated = fixture.servers.update(
            original.id,
            McpServerUpdate(
                name = "New",
                url = "https://new.example.test/mcp",
                token = "new-token",
                enabled = false,
            ),
        )
        val server = (updated as McpSaveResult.Saved).server
        assertEquals("New", server.name)
        assertEquals("https://new.example.test/mcp", server.url)
        assertEquals("new-token", server.token)
        assertFalse(server.enabled)
        assertEquals("new-token", fixture.probe.lastToken)
        assertEquals(2, fixture.writes)

        // A blank token means "keep it", and an enabled-only edit does not probe again.
        val probes = fixture.probe.calls
        val toggled = fixture.servers.update(original.id, McpServerUpdate(token = "", enabled = true))
        val toggledServer = (toggled as McpSaveResult.Saved).server
        assertEquals("new-token", toggledServer.token)
        assertTrue(toggledServer.enabled)
        assertEquals(probes, fixture.probe.calls)
        assertEquals(3, fixture.writes)
    }

    @Test
    fun `unknown or duplicate renames are refused`() = runTest {
        val fixture = fixture()
        val first = (fixture.servers.add(create("First")) as McpSaveResult.Saved).server
        fixture.servers.add(create("Second"))

        assertEquals(McpSaveResult.NotFound, fixture.servers.update("missing", McpServerUpdate(name = "X")))
        assertTrue(
            fixture.servers.update(first.id, McpServerUpdate(name = "Second")) is McpSaveResult.Duplicate,
        )
    }

    @Test
    fun `delete removes exactly one server`() = runTest {
        val fixture = fixture()
        val first = (fixture.servers.add(create("First")) as McpSaveResult.Saved).server
        fixture.servers.add(create("Second"))

        assertTrue(fixture.servers.delete(first.id))
        assertEquals(listOf("Second"), fixture.servers.list().map { it.name })
        assertFalse(fixture.servers.delete(first.id))
        assertEquals(3, fixture.writes)
    }

    @Test
    fun `the storage file uses the pairing file's owner-only permissions`() = runTest {
        val fixture = fixture()
        fixture.servers.add(create("Private", token = "secret"))

        val reference = fixture.dir.resolve("pairing.txt")
        Files.writeString(reference, "code\n")
        restrictToOwner(reference)

        assertEquals(permissions(reference), permissions(fixture.file))
        val posix = Files.getFileAttributeView(fixture.file, PosixFileAttributeView::class.java)
        if (posix != null) {
            assertEquals("rw-------", PosixFilePermissions.toString(posix.readAttributes().permissions()))
        }
    }

    @Test
    fun `a malformed storage file is treated as an empty list`() = runTest {
        val fixture = fixture()
        Files.writeString(fixture.file, """{"servers": [""")

        assertTrue(fixture.servers.list().isEmpty())
        val saved = fixture.servers.add(create("After the damage"))
        assertNotNull(saved as? McpSaveResult.Saved)
        assertEquals(1, fixture.servers.list().size)
    }

    @Test
    fun `a server restored from disk keeps its token redacted in toString`() = runTest {
        val fixture = fixture()
        McpStore.write(
            fixture.file,
            listOf(RemoteMcpServer("id", "Name", "https://example.test/mcp", "top-secret", true)),
            LoggerFactory.getLogger("test"),
        )

        val server = fixture.servers.list().single()
        assertEquals("top-secret", server.token)
        assertFalse(server.toString().contains("top-secret"))
        assertTrue(server.toString().contains("hasToken=true"))
        assertNull(server.copy(token = null).token)
    }

    private fun permissions(path: Path): String {
        val posix = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
        if (posix != null) {
            return "posix:" + PosixFilePermissions.toString(posix.readAttributes().permissions())
        }
        val acl = Files.getFileAttributeView(path, AclFileAttributeView::class.java)
        if (acl != null) {
            return "acl:" + acl.acl.map { "${it.type()}:${it.principal().name}:${it.permissions().sorted()}" }
                .sorted()
                .joinToString("|")
        }
        return "default"
    }
}
