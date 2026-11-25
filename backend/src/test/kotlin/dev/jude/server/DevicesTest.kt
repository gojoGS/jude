package dev.jude.server

import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DevicesTest {

    private class Fixture(val dir: java.nio.file.Path, val database: Database, val devices: Devices) :
        AutoCloseable {
        override fun close() = database.close()
    }

    private fun fixture(vararg times: Long): Fixture {
        val dir = Files.createTempDirectory("jude-devices")
        val database = Database.open(dir.resolve("state.db"))
        val clock = if (times.isEmpty()) {
            { System.currentTimeMillis() }
        } else {
            var index = 0
            {
                val value = times[index.coerceAtMost(times.lastIndex)]
                index++
                value
            }
        }
        return Fixture(dir, database, Devices(database, clock))
    }

    @Test
    fun `stores only a salted hash, never the token`() = runTest {
        fixture().use { f ->
            val issued = f.devices.create("Pixel")
            val row = f.database.deviceRows().single()

            assertEquals(issued.deviceId, row.id)
            assertNotEquals(issued.token, row.tokenHash)
            assertFalse(row.tokenHash.contains(issued.token), "token must not be recoverable from the row")
            assertTrue(row.tokenHash.matches(Regex("[0-9a-f]{32}:[0-9a-f]{64}")), row.tokenHash)
        }
    }

    @Test
    fun `accepts the issued token and refuses anything else`() = runTest {
        fixture().use { f ->
            val issued = f.devices.create("Pixel")

            val row = assertNotNull(f.devices.authenticate(issued.token))
            assertEquals(issued.deviceId, row.id)
            assertNull(f.devices.authenticate(issued.token.dropLast(1)))
            assertNull(f.devices.authenticate(""))
        }
    }

    @Test
    fun `rotation replaces the token atomically`() = runTest {
        fixture().use { f ->
            val first = f.devices.create("Pixel")
            val second = assertNotNull(f.devices.rotate(first.deviceId))

            assertNull(f.devices.authenticate(first.token))
            assertNotNull(f.devices.authenticate(second.token))
            assertEquals(1, f.database.deviceRows().size)

            val third = assertNotNull(f.devices.rotate(second.deviceId))
            assertNull(f.devices.authenticate(second.token))
            assertNotNull(f.devices.authenticate(third.token))
        }
    }

    @Test
    fun `revoked devices are listed but never authenticate`() = runTest {
        fixture().use { f ->
            val issued = f.devices.create("Pixel")

            assertTrue(f.devices.revoke(issued.deviceId))
            assertFalse(f.devices.revoke(issued.deviceId), "second revoke changes nothing")
            assertNull(f.devices.authenticate(issued.token))
            assertNotNull(f.devices.list().single().revokedAt)
            assertFalse(f.devices.hasPairedDevice())
            assertNull(f.devices.rotate(issued.deviceId))
        }
    }

    @Test
    fun `last seen is written at most once a minute`() = runTest {
        val start = 1_000_000L
        fixture(start, start + 1_000, start + 30_000, start + 61_000).use { f ->
            val issued = f.devices.create("Pixel")
            assertNull(f.database.deviceRows().single().lastSeenAt)

            f.devices.authenticate(issued.token)
            assertEquals("1970-01-01T00:16:41Z", f.database.deviceRows().single().lastSeenAt)

            f.devices.authenticate(issued.token)
            assertEquals("1970-01-01T00:16:41Z", f.database.deviceRows().single().lastSeenAt)

            f.devices.authenticate(issued.token)
            assertEquals("1970-01-01T00:17:41Z", f.database.deviceRows().single().lastSeenAt)
        }
    }
}

class PairingCodesTest {
    private var now = 1_000_000L

    private fun codes(): PairingCodes {
        val dir = Files.createTempDirectory("jude-pairing")
        return PairingCodes(dir.resolve("pairing.txt"), clock = { now })
    }

    @Test
    fun `a code is single use and matched in constant time`() {
        val codes = codes()
        val issued = codes.issue()

        assertFalse(codes.consume("WRONG123"))
        assertTrue(codes.consume(issued.code))
        assertFalse(codes.consume(issued.code))
    }

    @Test
    fun `a code expires after ten minutes`() {
        val codes = codes()
        val issued = codes.issue()
        now = issued.expiresAt

        assertFalse(codes.consume(issued.code))
        assertFalse(codes.consume(issued.code), "an expired code is gone, not retried")
    }

    @Test
    fun `a new code replaces the previous one`() {
        val codes = codes()
        val first = codes.issue()
        val second = codes.issue()

        assertFalse(codes.consume(first.code))
        assertTrue(codes.consume(second.code))
    }

    @Test
    fun `discard removes a code left by a previous process`() {
        val codes = codes()
        val issued = codes.issue()
        codes.discard()
        assertFalse(codes.consume(issued.code))
    }

    @Test
    fun `the code is written to the pairing file`() {
        val dir = Files.createTempDirectory("jude-pairing")
        val file = dir.resolve("pairing.txt")
        val codes = PairingCodes(file, clock = { now })
        val issued = codes.issue()

        assertEquals(issued.code, Files.readString(file).trim())
        codes.consume(issued.code)
        assertFalse(Files.exists(file))
    }
}
