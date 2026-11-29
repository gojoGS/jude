package dev.jude.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Attachment bytes copied into `filesDir/outbox/<id>` so a queued turn survives a restart. */
data class OutboxAttachment(
    val name: String,
    val mime: String,
    val size: Long,
    /** Absolute path of the stored copy; removed when the entry is delivered or cancelled. */
    val path: String,
)

/**
 * One turn the phone could not hand to the backend. [id] is the client-generated request id sent
 * as `requestId` on every attempt, so the backend can recognise a repeated send.
 */
data class OutboxEntry(
    val id: String,
    val conversationId: String,
    val text: String,
    val language: String? = null,
    val attachment: OutboxAttachment? = null,
    val createdAt: Long,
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
 * unit tested without a device. [OutboxStore] is the persistence half.
 */
internal object OutboxLogic {
    const val MAX_ENTRIES = 20

    /** FIFO append. A full queue keeps the oldest entries and refuses the new one. */
    fun append(entries: List<OutboxEntry>, entry: OutboxEntry): List<OutboxEntry>? =
        if (entries.size >= MAX_ENTRIES) null else entries + entry

    /** The remaining list plus the removed entry, so its attachment file can be deleted. */
    fun removeEntry(
        entries: List<OutboxEntry>,
        id: String,
    ): Pair<List<OutboxEntry>, OutboxEntry?> {
        val removed = entries.firstOrNull { it.id == id } ?: return entries to null
        return entries.filterNot { it.id == id } to removed
    }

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

/** JSON shape of the persisted queue; string-in/string-out so it round-trips in a plain test. */
internal object OutboxCodec {
    fun encode(entries: List<OutboxEntry>): String {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("id", entry.id)
                    .put("conversationId", entry.conversationId)
                    .put("text", entry.text)
                    .put("createdAt", entry.createdAt)
                    .put("attempts", entry.attempts)
                    .put("nextAttemptAt", entry.nextAttemptAt)
                    .put("manualRetry", entry.manualRetry)
                    .apply {
                        entry.language?.takeIf { it.isNotBlank() }?.let { put("language", it) }
                        entry.lastError?.takeIf { it.isNotBlank() }?.let { put("lastError", it) }
                        entry.attachment?.let { attachment ->
                            put(
                                "attachment",
                                JSONObject()
                                    .put("name", attachment.name)
                                    .put("mime", attachment.mime)
                                    .put("size", attachment.size)
                                    .put("path", attachment.path),
                            )
                        }
                    },
            )
        }
        return array.toString()
    }

    fun decode(raw: String?): List<OutboxEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val conversationId = item.optString("conversationId")
                        .takeIf { it.isNotBlank() } ?: continue
                    val text = item.optString("text")
                    val attachment = item.optJSONObject("attachment")?.let { json ->
                        val path = json.optString("path").takeIf { it.isNotBlank() }
                            ?: return@let null
                        OutboxAttachment(
                            name = json.optString("name").ifBlank { "attachment" },
                            mime = json.optString("mime").ifBlank { "application/octet-stream" },
                            size = json.optLong("size", 0L).coerceAtLeast(0L),
                            path = path,
                        )
                    }
                    add(
                        OutboxEntry(
                            id = id,
                            conversationId = conversationId,
                            text = text,
                            language = item.optString("language").takeIf { it.isNotBlank() },
                            attachment = attachment,
                            createdAt = item.optLong("createdAt", 0L),
                            attempts = item.optInt("attempts", 0).coerceAtLeast(0),
                            nextAttemptAt = item.optLong("nextAttemptAt", 0L),
                            lastError = item.optString("lastError").takeIf { it.isNotBlank() },
                            manualRetry = item.optBoolean("manualRetry", false),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}

sealed interface OutboxQueueResult {
    data class Queued(val entry: OutboxEntry) : OutboxQueueResult

    /** Twenty entries already wait; the oldest stay and the new turn is not queued. */
    data object Full : OutboxQueueResult

    /** The attachment bytes could not be stored within the existing limit. */
    data object AttachmentFailed : OutboxQueueResult
}

/**
 * The persisted queue in SharedPreferences `jude_outbox`, one JSON array in insertion order.
 *
 * [enqueue] stores the attachment bytes before writing the entry, so an entry always names a file
 * that exists. Every mutation is synchronous and returns what changed; the worker owns retries.
 */
object OutboxStore {

    private const val PREFS = "jude_outbox"
    private const val KEY_ENTRIES = "entries"

    private val lock = Any()

    fun entries(context: Context): List<OutboxEntry> = synchronized(lock) { read(context) }

    fun get(context: Context, id: String): OutboxEntry? =
        entries(context).firstOrNull { it.id == id }

    fun enqueue(
        context: Context,
        entry: OutboxEntry,
        bytes: ByteArray?,
    ): OutboxQueueResult = synchronized(lock) {
        val current = read(context)
        if (OutboxLogic.append(current, entry) == null) return OutboxQueueResult.Full
        val stored = if (entry.attachment == null) {
            entry
        } else {
            val file = bytes?.let { OutboxFiles.write(context.filesDir, entry.id, it) }
                ?: return OutboxQueueResult.AttachmentFailed
            val attachment = entry.attachment.copy(
                size = bytes.size.toLong(),
                path = file.absolutePath,
            )
            entry.copy(attachment = attachment)
        }
        write(context, current + stored)
        OutboxQueueResult.Queued(stored)
    }

    /** Removes the entry and its attachment file; null when the id was already gone. */
    fun remove(context: Context, id: String): OutboxEntry? = synchronized(lock) {
        val (remaining, removed) = OutboxLogic.removeEntry(read(context), id)
        if (removed == null) return null
        write(context, remaining)
        removed.attachment?.let { OutboxFiles.delete(File(it.path)) }
        removed
    }

    fun update(context: Context, entry: OutboxEntry): OutboxEntry? = synchronized(lock) {
        val current = read(context)
        if (current.none { it.id == entry.id }) return null
        write(context, current.map { if (it.id == entry.id) entry else it })
        entry
    }

    fun recordFailure(
        context: Context,
        id: String,
        failure: OutboxFailure,
        now: Long,
        message: String?,
    ): OutboxEntry? = synchronized(lock) {
        val current = read(context)
        val entry = current.firstOrNull { it.id == id } ?: return null
        val updated = OutboxLogic.recordFailure(entry, failure, now, message)
        write(context, current.map { if (it.id == id) updated else it })
        updated
    }

    fun resetBackoff(context: Context): List<OutboxEntry> = synchronized(lock) {
        val current = read(context)
        val reset = OutboxLogic.resetBackoff(current)
        if (reset != current) write(context, reset)
        reset
    }

    fun markForRetry(context: Context, id: String): OutboxEntry? = synchronized(lock) {
        val current = read(context)
        val entry = current.firstOrNull { it.id == id } ?: return null
        val updated = OutboxLogic.markForRetry(entry)
        write(context, current.map { if (it.id == id) updated else it })
        updated
    }

    /** Absolute target for an entry's attachment; also used by the tests via [OutboxFiles]. */
    fun attachmentFile(context: Context, id: String): File =
        OutboxFiles.file(context.filesDir, id)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context): List<OutboxEntry> =
        OutboxCodec.decode(prefs(context).getString(KEY_ENTRIES, null))

    private fun write(context: Context, entries: List<OutboxEntry>) {
        prefs(context).edit().putString(KEY_ENTRIES, OutboxCodec.encode(entries)).apply()
    }
}
