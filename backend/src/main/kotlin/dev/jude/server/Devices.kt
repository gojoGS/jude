package dev.jude.server

import dev.jude.contracts.DeviceInfo
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One devices row. [tokenHash] never leaves this file except for a constant-time comparison. */
data class DeviceRow(
    val id: String,
    val name: String,
    val tokenHash: String,
    val createdAt: String,
    val lastSeenAt: String? = null,
    val revokedAt: String? = null,
)

data class IssuedToken(val deviceId: String, val token: String)

/**
 * Per-device bearer tokens.
 *
 * A token is 256 random bits rendered as hex. Only a salted SHA-256 digest is stored, in the form
 * `saltHex:digestHex`; the token itself is shown once and never persisted. Verification walks the
 * (tiny) device list and compares digests with [MessageDigest.isEqual], so there is no lookup table
 * ordered by secret material and no early-exit comparison.
 */
class Devices(
    private val database: Database,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: Logger = LoggerFactory.getLogger(Devices::class.java),
) {
    private val random = SecureRandom()

    /** Unrevoked and revoked rows, invalidated by every mutation. */
    @Volatile
    private var rows: List<DeviceRow>? = null

    /** Last time a `last_seen_at` write was attempted, per device. */
    private val lastTouch = ConcurrentHashMap<String, Long>()

    suspend fun authenticate(token: String): DeviceRow? {
        if (token.isBlank()) return null
        val candidates = rows ?: database.deviceRows().also { rows = it }
        var matched: DeviceRow? = null
        for (row in candidates) {
            if (row.revokedAt != null) continue
            // Every candidate is checked so timing does not reveal the position of a match.
            if (verifyToken(token, row.tokenHash) && matched == null) matched = row
        }
        matched?.let { touch(it.id) }
        return matched
    }

    suspend fun list(): List<DeviceRow> {
        val fresh = database.deviceRows()
        rows = fresh
        return fresh
    }

    suspend fun find(id: String): DeviceRow? = list().firstOrNull { it.id == id }

    suspend fun hasPairedDevice(): Boolean = list().any { it.revokedAt == null }

    suspend fun create(deviceName: String): IssuedToken {
        val name = cleanName(deviceName)
        val id = UUID.randomUUID().toString()
        val token = newToken()
        database.insertDevice(id, name, hashToken(token), Instant.ofEpochMilli(clock()).toString())
        rows = null
        log.info("paired device id={} name={}", id, name)
        return IssuedToken(id, token)
    }

    /** Returns null when the device does not exist or is already revoked. */
    suspend fun rotate(id: String): IssuedToken? {
        val token = newToken()
        val changed = database.rotateDevice(id, hashToken(token))
        rows = null
        if (!changed) return null
        log.info("rotated token for device id={}", id)
        return IssuedToken(id, token)
    }

    suspend fun revoke(id: String): Boolean {
        val changed = database.revokeDevice(id, Instant.ofEpochMilli(clock()).toString())
        rows = null
        if (changed) log.info("revoked device id={}", id)
        return changed
    }

    fun toInfo(row: DeviceRow): DeviceInfo = DeviceInfo(
        id = row.id,
        name = row.name,
        createdAt = row.createdAt,
        lastSeenAt = row.lastSeenAt,
        revokedAt = row.revokedAt,
    )

    /**
     * Persists `last_seen_at` at most once a minute per device. The route already authenticated, so
     * a burst of requests costs one comparison and no write.
     */
    private suspend fun touch(id: String) {
        val now = clock()
        val previous = lastTouch[id]
        if (previous != null && now - previous < LAST_SEEN_INTERVAL_MS) return
        lastTouch[id] = now
        runCatching { database.touchDevice(id, Instant.ofEpochMilli(now).toString()) }
            .onFailure { log.warn("could not update last_seen for device {}: {}", id, it.message) }
    }

    private fun cleanName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(64).ifBlank { "Android phone" }

    private fun newToken(): String = ByteArray(TOKEN_BYTES).also { random.nextBytes(it) }.toHex()

    private fun hashToken(token: String): String {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        return salt.toHex() + ":" + digest(salt, token.toByteArray(Charsets.UTF_8)).toHex()
    }

    private fun verifyToken(token: String, stored: String): Boolean {
        val separator = stored.indexOf(':')
        if (separator <= 0) return false
        val saltHex = stored.substring(0, separator)
        val expectedHex = stored.substring(separator + 1)
        val salt = decodeHex(saltHex) ?: return false
        val actual = digest(salt, token.toByteArray(Charsets.UTF_8)).toHex()
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.US_ASCII),
            expectedHex.toByteArray(Charsets.US_ASCII),
        )
    }

    companion object {
        private const val TOKEN_BYTES = 32
        private const val SALT_BYTES = 16
        private const val LAST_SEEN_INTERVAL_MS = 60_000L

        fun digest(salt: ByteArray, token: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(salt)
            md.update(token)
            return md.digest()
        }

        private fun ByteArray.toHex(): String =
            joinToString("") { "%02x".format(it.toInt() and 0xff) }

        private fun decodeHex(value: String): ByteArray? {
            if (value.isEmpty() || value.length % 2 != 0) return null
            val out = ByteArray(value.length / 2)
            for (i in out.indices) {
                val hi = Character.digit(value[i * 2], 16)
                val lo = Character.digit(value[i * 2 + 1], 16)
                if (hi < 0 || lo < 0) return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }
    }
}

data class IssuedCode(val code: String, val expiresAt: Long)

/**
 * One live pairing code. The code is short enough to type and expires after ten minutes; issuing a
 * new one replaces the old one. It is written to disk (owner-only where the filesystem supports it)
 * so the person at the laptop can read it even if they started the backend elsewhere.
 */
class PairingCodes(
    private val file: Path,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val log: Logger = LoggerFactory.getLogger(PairingCodes::class.java),
) {
    private val random = SecureRandom()

    private data class Active(val code: String, val expiresAt: Long)

    @Volatile
    private var active: Active? = null

    @Synchronized
    fun issue(): IssuedCode {
        val code = buildString {
            repeat(CODE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        }
        val issued = IssuedCode(code, clock() + ttlMs)
        active = Active(code, issued.expiresAt)
        writeFile(code)
        log.info(
            "pairing code {} expires at {} (10 minutes, single use, file={})",
            code,
            Instant.ofEpochMilli(issued.expiresAt),
            file,
        )
        return issued
    }

    /** Drops any code from a previous process run and removes its file. */
    @Synchronized
    fun discard() {
        active = null
        clearFile()
    }

    /** True once for a matching, unexpired code. A failed attempt leaves the code live. */
    @Synchronized
    fun consume(candidate: String): Boolean {
        val current = active ?: return false
        if (clock() >= current.expiresAt) {
            active = null
            clearFile()
            return false
        }
        if (!constantTimeEquals(candidate, current.code)) return false
        active = null
        clearFile()
        return true
    }

    private fun writeFile(code: String) {
        runCatching {
            file.parent?.let { Files.createDirectories(it) }
            Files.writeString(file, code + "\n")
            restrictToOwner(file)
        }.onFailure { log.warn("could not write pairing code file: {}", it.message) }
    }

    private fun clearFile() {
        runCatching { Files.deleteIfExists(file) }
    }

    companion object {
        /** 32 symbols, no 0/O/1/I: 8 characters carry 40 bits. */
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val CODE_LENGTH = 8
        const val DEFAULT_TTL_MS = 10 * 60_000L
    }
}

/** Constant-time string comparison for secrets of equal length. */
fun constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
