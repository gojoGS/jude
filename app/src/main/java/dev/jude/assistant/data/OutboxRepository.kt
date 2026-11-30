package dev.jude.assistant.data

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.conversation.OutboxFailure
import dev.jude.assistant.conversation.OutboxFiles
import dev.jude.assistant.conversation.OutboxLogic
import dev.jude.assistant.conversation.OutboxQueueResult
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.OutboxDao
import dev.jude.assistant.data.db.toEntity
import dev.jude.assistant.data.db.toModel
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The offline queue over Room.
 *
 * Ordering, the cap, and the retry transitions are the pure [OutboxLogic] rules; this class is the
 * durability half. The attachment copy is written before the row, so an entry always names a file
 * that exists, and a row is removed before its file is deleted so a crash leaves an orphan file
 * rather than a dangling path.
 */
@Singleton
class OutboxRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: JudeDatabase,
    private val legacy: LegacyStoresImport,
) {

    private val dao: OutboxDao = database.outboxDao()

    suspend fun entries(): List<OutboxEntry> {
        legacy.ensureImported()
        return dao.entries().map { it.toModel() }
    }

    suspend fun get(id: String): OutboxEntry? {
        legacy.ensureImported()
        return dao.get(id)?.toModel()
    }

    suspend fun enqueue(entry: OutboxEntry, bytes: ByteArray?): OutboxQueueResult {
        legacy.ensureImported()
        if (dao.count() >= OutboxLogic.MAX_ENTRIES) return OutboxQueueResult.Full
        val stored = if (entry.attachment == null) {
            entry
        } else {
            val payload = bytes ?: return OutboxQueueResult.AttachmentFailed
            val file = withContext(Dispatchers.IO) {
                OutboxFiles.write(context.filesDir, entry.id, payload)
            } ?: return OutboxQueueResult.AttachmentFailed
            entry.copy(
                attachment = entry.attachment.copy(
                    size = payload.size.toLong(),
                    path = file.absolutePath,
                ),
            )
        }
        val insert = database.withTransaction {
            if (dao.count() >= OutboxLogic.MAX_ENTRIES) return@withTransaction false
            dao.insert(stored.toEntity())
            true
        }
        if (!insert) {
            stored.attachment?.path?.let { runCatching { File(it).delete() } }
            return OutboxQueueResult.Full
        }
        return OutboxQueueResult.Queued(stored)
    }

    /** Removes the entry and its attachment file; null when the id was already gone. */
    suspend fun remove(id: String): OutboxEntry? {
        legacy.ensureImported()
        val removed = database.withTransaction {
            val row = dao.get(id) ?: return@withTransaction null
            dao.delete(id)
            row.toModel()
        } ?: return null
        withContext(Dispatchers.IO) {
            removed.attachment?.let { OutboxFiles.delete(File(it.path)) }
        }
        return removed
    }

    suspend fun recordFailure(
        id: String,
        failure: OutboxFailure,
        now: Long,
        message: String?,
    ): OutboxEntry? {
        legacy.ensureImported()
        return database.withTransaction {
            val entry = dao.get(id)?.toModel() ?: return@withTransaction null
            val updated = OutboxLogic.recordFailure(entry, failure, now, message)
            dao.replace(updated.toEntity())
            updated
        }
    }

    suspend fun resetBackoff(): List<OutboxEntry> {
        legacy.ensureImported()
        return database.withTransaction {
            val current = dao.entries().map { it.toModel() }
            val reset = OutboxLogic.resetBackoff(current)
            if (reset != current) reset.forEach { dao.replace(it.toEntity()) }
            reset
        }
    }

    suspend fun markForRetry(id: String): OutboxEntry? {
        legacy.ensureImported()
        return database.withTransaction {
            val entry = dao.get(id)?.toModel() ?: return@withTransaction null
            val updated = OutboxLogic.markForRetry(entry)
            dao.replace(updated.toEntity())
            updated
        }
    }

    /** Earliest automatic attempt, or null when nothing is waiting. */
    suspend fun earliestAttempt(): Long? = OutboxLogic.earliestAttempt(entries())
}
