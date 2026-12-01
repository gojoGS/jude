package dev.jude.assistant.backup

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.core.net.toUri
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackupApi
import dev.jude.assistant.diagnostics.EventLog
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Weekly snapshot state: the switch, the persisted folder, and the last outcome line. */
object BackupScheduleStore {

    private const val PREFS = "jude_backup"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_FOLDER = "folder_uri"
    private const val KEY_LAST_RUN = "last_run_at"
    private const val KEY_LAST_RESULT = "last_result"

    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_ENABLED, enabled) }
    }

    fun folder(context: Context): String? =
        prefs(context).getString(KEY_FOLDER, null)?.takeIf { it.isNotBlank() }

    fun setFolder(context: Context, uri: String?) {
        prefs(context).edit {
            if (uri.isNullOrBlank()) remove(KEY_FOLDER) else putString(KEY_FOLDER, uri)
        }
    }

    fun lastRunAt(context: Context): Long = prefs(context).getLong(KEY_LAST_RUN, 0L)

    fun lastResult(context: Context): String? =
        prefs(context).getString(KEY_LAST_RESULT, null)?.takeIf { it.isNotBlank() }

    fun record(context: Context, at: Long, result: String) {
        prefs(context).edit {
            putLong(KEY_LAST_RUN, at)
            putString(KEY_LAST_RESULT, result)
        }
    }

    /** One week after the previous run, or shortly from now when that one is already overdue. */
    fun nextRunAt(context: Context, now: Long = System.currentTimeMillis()): Long {
        val last = lastRunAt(context)
        return when {
            last <= 0L -> now + WEEK_MS
            last + WEEK_MS <= now -> now + TimeUnit.MINUTES.toMillis(1)
            else -> last + WEEK_MS
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Weekly backup with `setInexactRepeating`, so no exact-alarm permission is needed. Android may
 * delay the firing; a missed week still lands as one snapshot, never a burst.
 */
class BackupScheduler(context: Context) {

    private val context = context.applicationContext

    fun reschedule() {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val operation = pendingIntent()
        if (!BackupScheduleStore.enabled(context) || BackupScheduleStore.folder(context) == null) {
            manager.cancel(operation)
            return
        }
        manager.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            BackupScheduleStore.nextRunAt(context),
            AlarmManager.INTERVAL_DAY * 7,
            operation,
        )
    }

    fun cancel() {
        context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent())
    }

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, BackupReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val REQUEST_CODE = 7_311

        fun apply(context: Context) = BackupScheduler(context).reschedule()
    }
}

/** Fires on the weekly alarm; does its network and file work off the main thread. */
class BackupReceiver : android.content.BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pending = goAsync()
        val worker = Thread {
            try {
                BackupRunner.runScheduled(appContext)
            } finally {
                pending.finish()
            }
        }
        worker.name = "jude-backup-run"
        worker.start()
    }
}

/**
 * One scheduled snapshot. The backend is fetched first: when the server is unreachable no file is
 * created at all, the previous backup stays, and the result line says "Skipped - server offline".
 */
object BackupRunner {

    fun runScheduled(context: Context) {
        if (!BackupScheduleStore.enabled(context)) return
        val folder = BackupScheduleStore.folder(context)
        if (folder == null) {
            BackupScheduleStore.record(
                context,
                System.currentTimeMillis(),
                context.getString(R.string.backup_result_no_folder),
            )
            return
        }
        val connection = BackendConfig(context).connection.takeIf { it.isConfigured }
        if (connection == null) {
            skipOffline(context)
            return
        }
        val now = System.currentTimeMillis()
        val exportBody = try {
            BackupApi.exportBlocking(connection)
        } catch (_: Exception) {
            skipOffline(context)
            return
        }

        try {
            val root = JSONObject(exportBody)
            val data = root.optJSONObject("data")
            val schema = if (root.has("schemaVersion") && !root.isNull("schemaVersion")) {
                root.optInt("schemaVersion")
            } else {
                null
            }
            val phone = PhoneBackup.export(context).toString()
            val manifest = BackupArchive.manifestJson(
                exportedAt = now,
                appVersion = BuildConfig.VERSION_NAME,
                schemaVersion = schema,
                backendIncluded = data != null,
            )
            val bytes = BackupArchive.build(manifest, data?.toString(), phone)
            val name = BackupArchive.fileName(now)
            write(context, folder.toUri(), name, bytes)
            BackupScheduleStore.record(
                context,
                now,
                context.getString(R.string.backup_result_saved, name),
            )
            EventLog.add(context.getString(R.string.backup_result_saved, name))
        } catch (
            // The backup path spans JSON, documents, and the phone snapshot; one record covers all.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            val reason = expected.message?.takeIf { it.isNotBlank() }
                ?: expected.javaClass.simpleName
            BackupScheduleStore.record(
                context,
                now,
                context.getString(R.string.backup_result_failed, reason),
            )
            EventLog.add("Scheduled backup failed: $reason")
        }
    }

    /**
     * Creates one document and writes the whole zip. A failed write deletes that document, so a
     * half-written file never sits beside the last good backup.
     */
    fun write(context: Context, treeUri: Uri, name: String, bytes: ByteArray) {
        val resolver = context.contentResolver
        // A persisted tree grant is not a document: child creation needs the tree's own document
        // URI, or the provider rejects it with "Invalid URI".
        val treeDocument = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val document = createDocument(resolver, treeDocument, name)

        try {
            resolver.openOutputStream(document, "wt")?.use { output ->
                output.write(bytes)
                output.flush()
            } ?: throw IOException("the chosen folder could not be opened")
        } catch (
            // Any write failure must delete the half-written document and rethrow.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw expected
        }
    }

    @Throws(IOException::class)
    private fun createDocument(
        resolver: ContentResolver,
        treeDocument: Uri,
        name: String,
    ): Uri = DocumentsContract.createDocument(
        resolver,
        treeDocument,
        BackupArchive.MIME,
        name,
    ) ?: throw IOException("the chosen folder did not accept a new file")

    /** Writes a manual backup into the app cache; the SAF copy happens after the user picks a target. */
    fun cacheFile(context: Context, name: String, bytes: ByteArray): File {
        val directory = File(context.cacheDir, "backups").apply { mkdirs() }
        // A half-written cache file never looks like a finished archive.
        val temp = File(directory, "$name.part")
        temp.writeBytes(bytes)
        val target = File(directory, name)
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("could not stage the backup in the cache")
            }
        }
        return target
    }

    private fun skipOffline(context: Context) {
        BackupScheduleStore.record(
            context,
            System.currentTimeMillis(),
            context.getString(R.string.backup_skipped_offline),
        )
        EventLog.add(context.getString(R.string.backup_skipped_offline))
    }
}
