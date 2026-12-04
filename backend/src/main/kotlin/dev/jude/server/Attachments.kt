package dev.jude.server

import dev.jude.contracts.AttachmentLimits
import dev.jude.contracts.AttachmentInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

class AttachmentRejected(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Content-addressed attachment store. The id is the SHA-256 of the bytes, so re-sending the same file
 * costs no storage and the phone can resolve it later. Metadata lives in SQLite; bytes live in one
 * directory as flat files named by id.
 */
class Attachments(
    private val directory: Path,
    private val database: Database,
) {
    private val log = LoggerFactory.getLogger(Attachments::class.java)

    fun pathFor(id: String): Path = directory.resolve(id)

    /** Stores the bytes if new and returns the metadata either way. */
    suspend fun put(name: String, mime: String, data: String): AttachmentInfo = withContext(Dispatchers.IO) {
        if (data.isEmpty()) throw AttachmentRejected("attachment data required")
        if (data.length > MAX_ENCODED_CHARS) throw AttachmentRejected("attachment too large")
        if (!BASE64.matches(data)) throw AttachmentRejected("attachment data must be base64")

        val bytes = try {
            Base64.getDecoder().decode(data)
        } catch (err: IllegalArgumentException) {
            throw AttachmentRejected("attachment data must be base64", err)
        }
        putBytes(name, mime, bytes)
    }

    /** Stores already-decoded bytes, e.g. a file the backend fetched from another server. */
    suspend fun putBytes(name: String, mime: String, bytes: ByteArray): AttachmentInfo =
        withContext(Dispatchers.IO) {
            if (bytes.isEmpty()) throw AttachmentRejected("attachment is empty")
            if (bytes.size > MAX_BYTES) throw AttachmentRejected("attachment too large")

            val safeName = name.trim().take(120).ifEmpty { "attachment" }
            val safeMime = mime.trim().take(120).ifEmpty { "application/octet-stream" }
            val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

            database.attachment(id)?.let { existing ->
                return@withContext AttachmentInfo(id, existing.name, existing.mime, existing.size)
            }
            val target = pathFor(id)
            if (!Files.exists(target)) {
                Files.createDirectories(directory)
                val temp = Files.createTempFile(directory, "upload-", ".tmp")
                Files.write(temp, bytes)
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                log.info("stored attachment {} ({} bytes)", id, bytes.size)
            }
            val info = AttachmentInfo(id = id, name = safeName, mime = safeMime, size = bytes.size.toLong())
            database.insertAttachment(info)
            info
        }

    suspend fun info(id: String): AttachmentInfo? {
        if (!ID.matches(id)) return null
        if (!Files.isRegularFile(pathFor(id))) return null
        return database.attachment(id)
    }

    /** Inline data URL for a chat turn, matching the shape the model expects. */
    suspend fun dataUrl(id: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val meta = info(id) ?: return@withContext null
        val bytes = Files.readAllBytes(pathFor(id))
        val encoded = Base64.getEncoder().encodeToString(bytes)
        meta.name to "data:${meta.mime};base64,$encoded"
    }

    /**
     * Startup consistency pass: rows without bytes are dropped (410 for the phone), files without a
     * row are removed. Nothing else ever deletes from this directory.
     */
    suspend fun prune() = withContext(Dispatchers.IO) {
        val rows = database.attachments().associateBy { it.id }
        val onDisk = Files.list(directory).use { stream ->
            stream.filter { Files.isRegularFile(it) }
                .map { it.fileName.toString() }
                .filter { ID.matches(it) }
                .toList()
        }
        for (fileId in onDisk) {
            if (!rows.containsKey(fileId)) {
                runCatching { Files.deleteIfExists(pathFor(fileId)) }
                log.info("pruned orphan attachment {}", fileId)
            }
        }
        for (row in rows.values) {
            if (!Files.isRegularFile(pathFor(row.id))) {
                database.deleteAttachment(row.id)
                log.info("dropped attachment metadata without bytes {}", row.id)
            }
        }
    }

    companion object {
        val MAX_BYTES: Int = AttachmentLimits.MAX_BYTES.toInt()
        val MAX_ENCODED_CHARS: Int = AttachmentLimits.MAX_ENCODED_CHARS
        private val BASE64 = Regex("^[A-Za-z0-9+/]*={0,2}$")
        val ID = Regex("^[a-f0-9]{64}$")
    }
}
