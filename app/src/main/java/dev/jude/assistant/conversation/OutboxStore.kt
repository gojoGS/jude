package dev.jude.assistant.conversation

import dev.jude.assistant.capture.AttachmentLimits
import dev.jude.assistant.data.LocalJson
import java.io.File
import kotlinx.serialization.Serializable

/** Attachment bytes copied into `filesDir/outbox/<id>` so a queued turn survives a restart. */
@Serializable
data class OutboxAttachment(
    val name: String = "attachment",
    val mime: String = "application/octet-stream",
    val size: Long = 0L,
    /** Absolute path of the stored copy; removed when the entry is delivered or cancelled. */
    val path: String = "",
)

/**
 * One turn the phone could not hand to the backend. [id] is the client-generated request id sent
 * as `requestId` on every attempt, so the backend can recognise a repeated send.
 */
@Serializable
data class OutboxEntry(
    val id: String = "",
    val conversationId: String = "",
    val text: String = "",
    val language: String? = null,
    val attachment: OutboxAttachment? = null,
    val createdAt: Long = 0L,
    /** Attempts so far; the live send counts as the first one. */
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L,
    val lastError: String? = null,
    /** A definitive backend error: only the Retry action may try it again. */
    val manualRetry: Boolean = false,
)

/** How a failed attempt is classified. Only a failure with no HTTP response may auto-retry. */
enum class OutboxFailure {
    /** Refused, timeout, DNS, TLS: the request never reached an HTTP response. */
    TRANSPORT,

    /** An HTTP response or a local rejection; automatic retry would only repeat it. */
    DEFINITIVE,
    ;

    companion object {
        fun of(hasHttpResponse: Boolean): OutboxFailure =
            if (hasHttpResponse) DEFINITIVE else TRANSPORT
    }
}

/** 30s, 2m, 5m, 15m, then 30m forever. */
internal object OutboxBackoff {
    val DELAYS_MS = longArrayOf(30_000L, 120_000L, 300_000L, 900_000L, 1_800_000L)

    fun delayFor(attempts: Int): Long =
        DELAYS_MS[(attempts - 1).coerceIn(0, DELAYS_MS.lastIndex)]
}

/** One pass over a snapshot of the queue; each entry is attempted at most once. */
internal class OutboxPass(entries: List<OutboxEntry>, now: Long) {
    private val queue = OutboxLogic.due(entries, now)
    private var index = 0

    var stopped = false
        private set

    fun next(): OutboxEntry? {
        if (stopped) return null
        return queue.getOrNull(index++)
    }

    fun stop() {
        stopped = true
    }

    val planned: List<OutboxEntry> get() = queue
}

/**
 * Pure queue rules, kept free of Android types so the order, the cap, and the retry transition are
 * unit tested without a device. `OutboxRepository` is the persistence half.
 */
internal object OutboxLogic {
    const val MAX_ENTRIES = 20

    /** Entries this pass may attempt, in insertion order. Manual-only failures are skipped. */
    fun due(entries: List<OutboxEntry>, now: Long): List<OutboxEntry> =
        entries.filter { !it.manualRetry && it.nextAttemptAt <= now }

    /** Connectivity came back: every waiting entry becomes due immediately. */
    fun resetBackoff(entries: List<OutboxEntry>): List<OutboxEntry> =
        entries.map {
            if (it.manualRetry) it else it.copy(attempts = 0, nextAttemptAt = 0L)
        }

    /**
     * Records one failed attempt. A transport failure backs off; a definitive one waits for the
     * transcript's Retry action and is never picked up by a later pass.
     */
    fun recordFailure(
        entry: OutboxEntry,
        failure: OutboxFailure,
        now: Long,
        message: String?,
    ): OutboxEntry = when (failure) {
        OutboxFailure.TRANSPORT -> {
            val attempts = entry.attempts + 1
            entry.copy(
                attempts = attempts,
                nextAttemptAt = now + OutboxBackoff.delayFor(attempts),
                lastError = message,
                manualRetry = false,
            )
        }
        OutboxFailure.DEFINITIVE -> entry.copy(
            lastError = message,
            manualRetry = true,
        )
    }

    /** Manual Retry: make the entry immediately due and clear the definitive failure. */
    fun markForRetry(entry: OutboxEntry): OutboxEntry = entry.copy(
        attempts = 0,
        nextAttemptAt = 0L,
        lastError = null,
        manualRetry = false,
    )

    /** Earliest automatic attempt, or null when nothing is waiting. */
    fun earliestAttempt(entries: List<OutboxEntry>): Long? =
        entries.filterNot { it.manualRetry }.minOfOrNull { it.nextAttemptAt }
}

/**
 * `filesDir/outbox/<id>`: one file per queued attachment, written before the entry is persisted
 * and deleted with it. Pure java.io so the cleanup is tested against a temp directory.
 */
internal object OutboxFiles {
    private const val DIR = "outbox"

    fun dir(filesDir: File): File = File(filesDir, DIR)

    fun file(filesDir: File, id: String): File =
        File(dir(filesDir), id.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    /** Writes the bytes beside the target and renames, so a half write is never a stored entry. */
    fun write(filesDir: File, id: String, bytes: ByteArray): File? {
        if (!AttachmentLimits.withinCap(bytes.size.toLong())) return null
        val target = file(filesDir, id)
        return try {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".part")
            temp.writeBytes(bytes)
            if (temp.length() != bytes.size.toLong()) throw IllegalStateException("short write")
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) throw IllegalStateException("rename failed")
            }
            target
        } catch (e: Exception) {
            target.delete()
            File(target.parentFile, target.name + ".part").delete()
            null
        }
    }

    fun delete(file: File?) {
        runCatching { file?.delete() }
    }
}

/** Legacy queue JSON, read once by the Room import; string-in/string-out so it is testable. */
internal object OutboxCodec {

    fun decode(raw: String?): List<OutboxEntry> =
        LocalJson.decodeEach(raw, OutboxEntry.serializer()).mapNotNull(::sanitized)

    /** Drops a row that lost its identity and normalizes the optional, capped fields. */
    private fun sanitized(entry: OutboxEntry): OutboxEntry? {
        if (entry.id.isBlank() || entry.conversationId.isBlank()) return null
        val attachment = entry.attachment
            ?.takeIf { it.path.isNotBlank() }
            ?.let { attachment ->
                attachment.copy(
                    name = attachment.name.ifBlank { "attachment" },
                    mime = attachment.mime.ifBlank { "application/octet-stream" },
                    size = attachment.size.coerceAtLeast(0L),
                )
            }
        return entry.copy(
            language = entry.language?.takeIf { it.isNotBlank() },
            attachment = attachment,
            attempts = entry.attempts.coerceAtLeast(0),
            lastError = entry.lastError?.takeIf { it.isNotBlank() },
        )
    }
}

sealed interface OutboxQueueResult {
    data class Queued(val entry: OutboxEntry) : OutboxQueueResult

    /** Twenty entries already wait; the oldest stay and the new turn is not queued. */
    data object Full : OutboxQueueResult

    /** The attachment bytes could not be stored within the existing limit. */
    data object AttachmentFailed : OutboxQueueResult
}
