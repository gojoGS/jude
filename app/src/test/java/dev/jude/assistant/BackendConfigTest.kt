package dev.jude.assistant

import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.backend.BackendUrl
import dev.jude.assistant.backend.BackendUrlProblem
import dev.jude.assistant.backend.BackendUrlResult
import dev.jude.assistant.backend.resolveBackendConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendConfigTest {

    // ------------------------------------------------------------------ resolution

    @Test
    fun `saved endpoint overrides the build default`() {
        val connection = resolveBackendConnection(
            savedUrl = " https://saved.example/ ",
            savedToken = " saved-token ",
            defaultUrl = "http://default.example:8080",
            defaultToken = "default-token",
        )

        assertEquals(BackendSource.SAVED, connection.source)
        assertEquals("https://saved.example", connection.url)
        assertEquals("saved-token", connection.token)
        assertTrue(connection.isConfigured)
    }

    @Test
    fun `blank saved endpoint stays unconfigured instead of falling back`() {
        val connection = resolveBackendConnection(
            savedUrl = "",
            savedToken = "",
            defaultUrl = "https://default.example",
            defaultToken = "default-token",
        )

        assertEquals(BackendSource.SAVED, connection.source)
        assertFalse(connection.isConfigured)
    }

    @Test
    fun `no saved endpoint uses the build default`() {
        val connection = resolveBackendConnection(
            savedUrl = null,
            savedToken = null,
            defaultUrl = " http://default.example:8080/ ",
            defaultToken = " token ",
        )

        assertEquals(BackendSource.DEFAULT, connection.source)
        assertEquals("http://default.example:8080", connection.url)
        assertEquals("token", connection.token)
        assertTrue(connection.isConfigured)
    }

    @Test
    fun `blank build default is unconfigured`() {
        val connection = resolveBackendConnection(null, null, "", "")

        assertEquals(BackendSource.DEFAULT, connection.source)
        assertFalse(connection.isConfigured)
    }

    // ------------------------------------------------------------------------- url

    @Test
    fun `url is trimmed and loses its trailing slash`() {
        assertEquals(
            BackendUrlResult.Valid("https://host.example:8443/api"),
            BackendUrl.normalize("  https://host.example:8443/api/  ", allowHttp = false),
        )
    }

    @Test
    fun `cleartext is accepted only when the caller allows it`() {
        assertEquals(
            BackendUrlResult.Valid("http://192.168.1.10:8080"),
            BackendUrl.normalize("http://192.168.1.10:8080", allowHttp = true),
        )
        assertEquals(
            BackendUrlResult.Invalid(BackendUrlProblem.INSECURE),
            BackendUrl.normalize("http://192.168.1.10:8080", allowHttp = false),
        )
    }

    @Test
    fun `blank and malformed urls are rejected`() {
        assertEquals(
            BackendUrlProblem.BLANK,
            (BackendUrl.normalize("   ", allowHttp = true) as BackendUrlResult.Invalid).problem,
        )
        assertEquals(
            BackendUrlProblem.MALFORMED,
            (BackendUrl.normalize("not a url", allowHttp = true) as BackendUrlResult.Invalid).problem,
        )
        assertEquals(
            BackendUrlProblem.MALFORMED,
            (BackendUrl.normalize("ftp://host.example", allowHttp = true) as BackendUrlResult.Invalid).problem,
        )
    }

    @Test
    fun `a base url carries no credentials query or fragment`() {
        assertEquals(
            BackendUrlProblem.MALFORMED,
            (BackendUrl.normalize("https://user:pw@host.example", allowHttp = false) as BackendUrlResult.Invalid).problem,
        )
        assertEquals(
            BackendUrlProblem.MALFORMED,
            (BackendUrl.normalize("https://host.example/?x=1", allowHttp = false) as BackendUrlResult.Invalid).problem,
        )
        assertEquals(
            BackendUrlProblem.MALFORMED,
            (BackendUrl.normalize("https://host.example/#top", allowHttp = false) as BackendUrlResult.Invalid).problem,
        )
    }
}
