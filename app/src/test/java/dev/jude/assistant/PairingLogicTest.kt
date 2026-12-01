package dev.jude.assistant

import dev.jude.assistant.backend.BackendMessageException
import dev.jude.assistant.backend.PairingLogic
import java.io.IOException
import java.security.cert.CertificateException
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingLogicTest {

    @Test
    fun `host and URL inputs normalize to one base URL`() {
        assertEquals("http://192.0.2.5:8787", PairingLogic.normalizeBaseUrl("192.0.2.5"))
        assertEquals("http://192.0.2.5:9000", PairingLogic.normalizeBaseUrl(" 192.0.2.5:9000 "))
        assertEquals("https://jude.lan:8787", PairingLogic.normalizeBaseUrl("https://jude.lan"))
        assertEquals("http://jude.lan:8787", PairingLogic.normalizeBaseUrl("http://jude.lan/"))
        assertEquals("http://[fd7a::1]:8787", PairingLogic.normalizeBaseUrl("[fd7a::1]"))
    }

    @Test
    fun `paths, queries and empty input are rejected`() {
        assertNull(PairingLogic.normalizeBaseUrl(""))
        assertNull(PairingLogic.normalizeBaseUrl("   "))
        assertNull(PairingLogic.normalizeBaseUrl("http://jude.lan:8787/api"))
        assertNull(PairingLogic.normalizeBaseUrl("http://jude.lan:8787/?x=1"))
        assertNull(PairingLogic.normalizeBaseUrl("ftp://jude.lan:8787"))
        assertNull(PairingLogic.normalizeBaseUrl("user:pass@jude.lan:8787"))
    }

    @Test
    fun `a bare host is tried as HTTP then HTTPS, an explicit scheme is exact`() {
        assertEquals(
            listOf("http://jude.lan:8787", "https://jude.lan:8787"),
            PairingLogic.candidates("jude.lan"),
        )
        assertEquals(listOf("https://jude.lan:9000"), PairingLogic.candidates("https://jude.lan:9000"))
        assertTrue(PairingLogic.candidates("").isEmpty())
    }

    @Test
    fun `build config migrates only once and only when nothing is stored`() {
        val url = "http://laptop:8787"
        val token = "legacy-token"

        assertTrue(PairingLogic.shouldMigrate(url, token, null, alreadyMigrated = false))
        assertTrue(PairingLogic.shouldMigrate(url, token, "", alreadyMigrated = false))
        assertFalse(PairingLogic.shouldMigrate(url, token, "http://other:8787", false))
        assertFalse(PairingLogic.shouldMigrate(url, token, null, alreadyMigrated = true))
        assertFalse(PairingLogic.shouldMigrate("", token, null, false))
        assertFalse(PairingLogic.shouldMigrate(url, "", null, false))
    }

    @Test
    fun `fingerprints are canonicalized and compared as digests`() {
        val raw = "aa:bb:cc:dd:ee:ff:00:11:22:33:44:55:66:77:88:99" +
            ":aa:bb:cc:dd:ee:ff:00:11:22:33:44:55:66:77:88:99"
        val formatted = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99" +
            ":AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"

        assertEquals(formatted, PairingLogic.formatFingerprint(raw))
        assertEquals(formatted, PairingLogic.formatFingerprint("sha256:" + raw.replace(":", "")))
        assertEquals(formatted, PairingLogic.formatFingerprint(formatted.lowercase()))
        assertNull(PairingLogic.formatFingerprint("AA:BB"))
        assertNull(PairingLogic.formatFingerprint("ZZ".repeat(32)))
        assertNull(PairingLogic.formatFingerprint(null))
        assertTrue(PairingLogic.fingerprintsMatch(raw, formatted))
        assertFalse(PairingLogic.fingerprintsMatch(raw, formatted.dropLast(2) + "00"))
    }

    @Test
    fun `pairing failures map to uniform messages`() {
        val invalid = PairingLogic.pairErrorMessage(400)
        assertEquals(invalid, PairingLogic.pairErrorMessage(401))
        assertEquals(invalid, PairingLogic.pairErrorMessage(403))
        assertEquals(invalid, PairingLogic.pairErrorMessage(404))
        assertEquals("Pairing code is invalid or expired.", invalid)
        assertTrue(PairingLogic.pairErrorMessage(429).contains("Too many"))
        assertTrue(PairingLogic.pairErrorMessage(500).contains("HTTP 500"))

        assertEquals(invalid, PairingLogic.pairFailureMessage(BackendMessageException(invalid)))
        assertTrue(PairingLogic.pairFailureMessage(IOException("Connection refused")).contains("Could not reach"))
    }

    @Test
    fun `user-facing backend messages pass through without a reachability prefix`() {
        val message = "The server answered HTTP 418."

        assertEquals(message, PairingLogic.describeTransportError(BackendMessageException(message)))
        assertEquals(message, PairingLogic.pairFailureMessage(BackendMessageException(message)))
    }

    @Test
    fun `certificate failures are detected through the cause chain`() {
        val changed = IOException(
            "handshake failed",
            CertificateException("server certificate does not match the pinned fingerprint"),
        )
        assertTrue(PairingLogic.isCertificateFailure(changed))
        assertTrue(PairingLogic.isCertificateFailure(CertificateException("bad cert")))

        val offline = IOException("Connection refused")
        assertFalse(PairingLogic.isCertificateFailure(offline))
        assertFalse(PairingLogic.isCertificateFailure(TimeoutException("timeout")))
        assertTrue(PairingLogic.describeTransportError(offline).contains("Could not reach"))
        assertTrue(PairingLogic.describeTransportError(changed).contains("Trust new certificate"))
    }
}
