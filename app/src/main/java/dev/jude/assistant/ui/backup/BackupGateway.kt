package dev.jude.assistant.ui.backup

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.R
import dev.jude.assistant.automation.AutomationEngine
import dev.jude.assistant.automation.AutomationWatcher
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackupApi
import dev.jude.assistant.backup.BackupArchive
import dev.jude.assistant.backup.BackupRunner
import dev.jude.assistant.backup.BackupScheduleStore
import dev.jude.assistant.backup.BackupScheduler
import dev.jude.assistant.backup.PhoneBackup
import dev.jude.assistant.briefing.BriefingScheduler
import dev.jude.assistant.conversation.ConversationSync
import dev.jude.assistant.platform.JudeWidgetProvider
import dev.jude.assistant.reminders.ReminderScheduler
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal interface BackupGateway {

    fun isConfigured(): Boolean

    fun schedule(): BackupSchedule

    fun setEnabled(enabled: Boolean)

    fun setFolder(uri: String?)

    fun applySchedule()

    fun notPairedReason(): String

    fun unreachableReason(reason: String): String

    fun describeCounts(counts: BackupArchive.Counts): String

    suspend fun export(): Result<String>

    suspend fun stage(exportBody: String?): Result<PendingBackup>

    suspend fun readBytes(uri: String): Result<ByteArray>

    suspend fun write(uri: String, path: String): Result<Unit>

    fun discard(path: String)

    suspend fun restoreBackend(mode: String, backendJson: String): Result<String>

    suspend fun applyPhone(phoneJson: String, replace: Boolean): Result<Unit>
}

internal class BackupGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sync: ConversationSync,
) : BackupGateway {

    override fun isConfigured(): Boolean = BackendConfig(context).isConfigured

    override fun schedule(): BackupSchedule = BackupSchedule(
        enabled = BackupScheduleStore.enabled(context),
        folderLabel = folderLabel(),
        lastRunAt = BackupScheduleStore.lastRunAt(context),
        lastResult = BackupScheduleStore.lastResult(context),
    )

    override fun setEnabled(enabled: Boolean) {
        BackupScheduleStore.setEnabled(context, enabled)
    }

    override fun setFolder(uri: String?) {
        BackupScheduleStore.setFolder(context, uri)
    }

    override fun applySchedule() {
        BackupScheduler.apply(context)
    }

    override fun notPairedReason(): String = context.getString(R.string.backup_not_paired)

    override fun unreachableReason(reason: String): String =
        context.getString(R.string.backup_unreachable_reason, reason)

    override fun describeCounts(counts: BackupArchive.Counts): String {
        val parts = mutableListOf<Pair<String, Int>>()
        fun add(label: Int, value: Int) {
            if (value > 0) parts += context.getString(label) to value
        }
        add(R.string.backup_count_conversations, counts.conversations)
        add(R.string.backup_count_memories, counts.memories)
        add(R.string.backup_count_suggestions, counts.suggestions)
        add(R.string.backup_count_notes, counts.notes)
        add(R.string.backup_count_lists, counts.lists)
        add(R.string.backup_count_items, counts.listItems)
        add(R.string.backup_count_reminders, counts.reminders)
        add(R.string.backup_count_briefings, counts.briefings)
        add(R.string.backup_count_automations, counts.automations)
        add(R.string.backup_count_drafts, counts.drafts)
        if (parts.isEmpty()) return context.getString(R.string.backup_nothing)
        return parts.joinToString(", ") { context.getString(R.string.backup_count, it.first, it.second) }
    }

    override suspend fun export(): Result<String> = suspendCancellableCoroutine { continuation ->
        BackupApi.export(context) { result ->
            if (continuation.isActive) continuation.resume(result)
        }
    }

    override suspend fun stage(exportBody: String?): Result<PendingBackup> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = exportBody?.let { JSONObject(it) }
                val data = root?.optJSONObject("data")
                val schema = if (root != null && root.has("schemaVersion") &&
                    !root.isNull("schemaVersion")
                ) {
                    root.optInt("schemaVersion")
                } else {
                    null
                }
                val phone = PhoneBackup.export(context)
                val manifest = BackupArchive.manifestJson(
                    exportedAt = System.currentTimeMillis(),
                    appVersion = BuildConfig.VERSION_NAME,
                    schemaVersion = schema,
                    backendIncluded = data != null,
                )
                val name = BackupArchive.fileName()
                val bytes = BackupArchive.build(manifest, data?.toString(), phone.toString())
                val file = BackupRunner.cacheFile(context, name, bytes)
                PendingBackup(
                    path = file.absolutePath,
                    name = name,
                    counts = describeCounts(BackupArchive.counts(data, phone)),
                    phoneOnly = data == null,
                )
            }
        }

    override suspend fun readBytes(uri: String): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri.toUri())
                    ?.use { it.readBytes() }
                    ?: throw IOException(context.getString(R.string.backup_file_unreadable))
            }
        }

    override suspend fun write(uri: String, path: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri.toUri(), "wt")?.use { output ->
                    File(path).inputStream().use { input -> input.copyTo(output) }
                } ?: throw IOException(context.getString(R.string.backup_target_unreadable))
                Unit
            }.onFailure {
                runCatching { context.contentResolver.delete(uri.toUri(), null, null) }
            }
        }

    override fun discard(path: String) {
        File(path).delete()
    }

    override suspend fun restoreBackend(mode: String, backendJson: String): Result<String> =
        suspendCancellableCoroutine { continuation ->
            BackupApi.restore(context, mode, backendJson) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }

    override suspend fun applyPhone(phoneJson: String, replace: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                PhoneBackup.apply(context, JSONObject(phoneJson), merge = !replace)
                ReminderScheduler(context).rescheduleAll()
                BriefingScheduler(context).rescheduleAll()
                JudeWidgetProvider.requestUpdate(context)
                AutomationEngine(context).restore { AutomationWatcher.sync(context) }
                sync.pullAll()
                Unit
            }
        }

    private fun folderLabel(): String? {
        val raw = BackupScheduleStore.folder(context) ?: return null
        val parsed = runCatching { raw.toUri() }.getOrNull()
        val name = parsed?.lastPathSegment
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
        return name ?: raw
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class BackupModule {

    @Binds
    abstract fun backupGateway(impl: BackupGatewayImpl): BackupGateway
}
