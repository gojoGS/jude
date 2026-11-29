package dev.jude.assistant

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.jude.assistant.databinding.ActivityBackupBinding
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.concurrent.Executors
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/**
 * One zip for everything: the backend bundle plus this phone's reminders, drafts, briefings,
 * automations, voice, theme, and action settings. Restore always shows a preview and applies the
 * backend part before touching local preferences.
 */
class BackupActivity : JudeActivity() {

    private lateinit var binding: ActivityBackupBinding
    private lateinit var views: SettingsViews

    private val dateFormat = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault())
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-backup-activity").apply { isDaemon = true }
    }

    private var busy = false
    private var status: String? = null

    private var pendingZip: File? = null
    private var pendingName: String = ""
    private var pendingCounts: BackupArchive.Counts = BackupArchive.Counts()
    private var pendingPhoneOnly = false

    private val saveBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument(BackupArchive.MIME),
    ) { uri ->
        if (uri == null) {
            discardPendingBackup()
            status = getString(R.string.backup_cancelled)
            buildContent()
        } else {
            writeTo(uri)
        }
    }

    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readArchive(uri)
    }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
            BackupScheduleStore.setFolder(this, uri.toString())
            BackupScheduler.apply(this)
            status = null
        } catch (denied: SecurityException) {
            status = getString(R.string.backup_folder_permission)
        }
        buildContent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityBackupBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
    }

    override fun onResume() {
        super.onResume()
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section(getString(R.string.backup_section_backup))
        views.buttonRow(
            getString(R.string.backup_now_title),
            getString(R.string.backup_now_subtitle),
        ) { if (!busy) backupNow() }
        views.buttonRow(
            getString(R.string.backup_restore_title),
            getString(R.string.backup_restore_subtitle),
        ) {
            if (!busy) {
                openBackup.launch(
                    arrayOf(
                        BackupArchive.MIME,
                        "application/x-zip-compressed",
                        "application/octet-stream",
                    ),
                )
            }
        }
        status?.let { views.infoRow(getString(R.string.backup_status_title), it) }

        views.section(getString(R.string.backup_section_scheduled))
        views.switchRow(
            getString(R.string.backup_schedule_switch),
            getString(R.string.backup_schedule_switch_subtitle),
            BackupScheduleStore.enabled(this),
        ) { enabled ->
            BackupScheduleStore.setEnabled(this, enabled)
            BackupScheduler.apply(this)
            buildContent()
        }
        views.buttonRow(
            getString(R.string.backup_folder_title),
            folderLabel(),
        ) { pickFolder.launch(BackupScheduleStore.folder(this)?.toUri()) }
        views.infoRow(
            getString(R.string.backup_last_run_title),
            BackupScheduleStore.lastRunAt(this).takeIf { it > 0L }
                ?.let { dateFormat.format(Date(it)) }
                ?: getString(R.string.backup_last_run_never),
        )
        views.infoRow(
            getString(R.string.backup_last_result_title),
            BackupScheduleStore.lastResult(this) ?: getString(R.string.backup_last_result_none),
        )
        views.paragraph(getString(R.string.backup_schedule_note))
    }

    private fun folderLabel(): String {
        val raw = BackupScheduleStore.folder(this) ?: return getString(R.string.backup_folder_unset)
        val parsed = runCatching { raw.toUri() }.getOrNull()
        val name = parsed?.lastPathSegment
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
        return name ?: raw
    }

    // ------------------------------------------------------------------ backup

    private fun backupNow() {
        busy = true
        status = getString(R.string.backup_status_working)
        buildContent()
        if (!BackendConfig(this).isConfigured) {
            busy = false
            status = null
            askPhoneOnly(getString(R.string.backup_not_paired))
            return
        }
        BackupApi.export(this) { result ->
            main.post {
                result.fold(
                    onSuccess = { body -> buildArchive(body) },
                    onFailure = { failed ->
                        busy = false
                        status = null
                        askPhoneOnly(getString(R.string.backup_unreachable_reason, reason(failed)))
                    },
                )
            }
        }
    }

    /** Asks before a laptop-less backup, which the manifest marks so a restore can say so. */
    private fun askPhoneOnly(reason: String) {
        buildContent()
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_phone_only_title)
            .setMessage(getString(R.string.backup_phone_only_message, reason))
            .setPositiveButton(R.string.backup_phone_only_confirm) { _, _ -> buildArchive(null) }
            .setNegativeButton(R.string.backup_phone_only_cancel) { _, _ ->
                status = null
                buildContent()
            }
            .show()
    }

    private fun buildArchive(exportBody: String?) {
        busy = true
        status = getString(
            if (exportBody == null) R.string.backup_status_phone_only else R.string.backup_status_working,
        )
        buildContent()
        // A previous archive that was never saved (cancelled, or an earlier share) is replaced.
        discardPendingBackup()
        io.execute {
            val result = runCatching {
                val root = exportBody?.let { JSONObject(it) }
                val data = root?.optJSONObject("data")
                val schema = if (root != null && root.has("schemaVersion") && !root.isNull("schemaVersion")) {
                    root.optInt("schemaVersion")
                } else {
                    null
                }
                val phone = PhoneBackup.export(this)
                val manifest = BackupArchive.manifestJson(
                    exportedAt = System.currentTimeMillis(),
                    appVersion = BuildConfig.VERSION_NAME,
                    schemaVersion = schema,
                    backendIncluded = data != null,
                )
                val name = BackupArchive.fileName()
                val bytes = BackupArchive.build(manifest, data?.toString(), phone.toString())
                val file = BackupRunner.cacheFile(this, name, bytes)
                Triple(file, BackupArchive.counts(data, phone), data == null)
            }
            main.post {
                result.fold(
                    onSuccess = { staged ->
                        pendingZip = staged.first
                        pendingName = staged.first.name
                        pendingCounts = staged.second
                        pendingPhoneOnly = staged.third
                        busy = false
                        status = null
                        buildContent()
                        askWhereToSave()
                    },
                    onFailure = { failed ->
                        busy = false
                        status = getString(R.string.backup_failed, reason(failed))
                        buildContent()
                    },
                )
            }
        }
    }

    private fun askWhereToSave() {
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_choose_title)
            .setMessage(
                getString(
                    R.string.backup_choose_message,
                    describeCounts(pendingCounts),
                ),
            )
            .setPositiveButton(R.string.backup_choose_save) { _, _ ->
                saveBackup.launch(pendingName)
            }
            .setNeutralButton(R.string.backup_choose_share) { _, _ -> sharePending() }
            .setNegativeButton(R.string.backup_choose_cancel) { _, _ ->
                discardPendingBackup()
                status = getString(R.string.backup_cancelled)
                buildContent()
            }
            .setCancelable(false)
            .show()
    }

    private fun writeTo(uri: Uri) {
        val file = pendingZip ?: return
        busy = true
        status = getString(R.string.backup_status_saving)
        buildContent()
        io.execute {
            val result = runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IOException("the chosen file could not be opened")
            }
            main.post {
                result.fold(
                    onSuccess = { finishBackup(deleteFile = true) },
                    onFailure = { failed ->
                        // The target is a new document; remove it so a failed save leaves nothing
                        // half-written beside the previous backup.
                        runCatching { contentResolver.delete(uri, null, null) }
                        busy = false
                        status = getString(R.string.backup_write_failed, reason(failed))
                        buildContent()
                    },
                )
            }
        }
    }

    private fun sharePending() {
        val file = pendingZip ?: return
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = BackupArchive.MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, getString(R.string.backup_share_chooser)))
        // The receiving app reads the content URI after this activity resumes; keep the file.
        finishBackup(deleteFile = false)
    }

    private fun finishBackup(deleteFile: Boolean) {
        busy = false
        val message = getString(
            if (pendingPhoneOnly) R.string.backup_saved_phone_only else R.string.backup_saved,
            describeCounts(pendingCounts),
        )
        status = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        if (deleteFile) pendingZip?.delete()
        pendingZip = null
        buildContent()
    }

    private fun discardPendingBackup() {
        pendingZip?.delete()
        pendingZip = null
    }

    // ------------------------------------------------------------------ restore

    private fun readArchive(uri: Uri) {
        busy = true
        status = getString(R.string.backup_status_reading)
        buildContent()
        io.execute {
            val bytes = runCatching {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IOException("the file could not be opened")
            }
            main.post {
                busy = false
                bytes.fold(
                    onSuccess = { handleArchive(it) },
                    onFailure = { failed ->
                        status = null
                        showError(getString(R.string.backup_restore_failed, reason(failed)))
                    },
                )
            }
        }
    }

    private fun handleArchive(bytes: ByteArray) {
        when (val result = BackupArchive.read(bytes)) {
            is BackupArchive.ReadResult.Read -> {
                if (result.manifest.backendIncluded && result.backend == null) {
                    showError(getString(R.string.backup_restore_backend_missing))
                    return
                }
                showPreview(result)
            }

            BackupArchive.ReadResult.MissingManifest ->
                showError(getString(R.string.backup_restore_refused_manifest))

            is BackupArchive.ReadResult.NewerFormat -> showError(
                getString(R.string.backup_restore_refused_format, result.formatVersion),
            )

            is BackupArchive.ReadResult.Broken -> showError(
                getString(R.string.backup_restore_refused_broken, result.entry),
            )
        }
    }

    private fun showPreview(read: BackupArchive.ReadResult.Read) {
        val counts = BackupArchive.counts(read.backend, read.phone)
        val exported = if (read.manifest.exportedAt > 0L) {
            dateFormat.format(Date(read.manifest.exportedAt))
        } else {
            getString(R.string.backup_preview_unknown_date)
        }
        val message = listOf(
            getString(R.string.backup_preview_exported, exported),
            getString(R.string.backup_preview_counts, describeCounts(counts)),
            getString(
                if (read.manifest.backendIncluded) {
                    R.string.backup_preview_backend_yes
                } else {
                    R.string.backup_preview_backend_no
                },
            ),
        ).joinToString("\n\n")

        AlertDialog.Builder(this)
            .setTitle(R.string.backup_preview_title)
            .setMessage(message)
            .setPositiveButton(R.string.backup_restore_replace) { _, _ -> applyRestore(read, replace = true) }
            .setNeutralButton(R.string.backup_restore_merge) { _, _ -> applyRestore(read, replace = false) }
            .setNegativeButton(R.string.backup_restore_cancel, null)
            .show()
    }

    private fun applyRestore(read: BackupArchive.ReadResult.Read, replace: Boolean) {
        busy = true
        status = getString(R.string.backup_status_restoring)
        buildContent()
        val backend = read.backend
        if (read.manifest.backendIncluded && backend != null) {
            BackupApi.restore(
                this,
                if (replace) "replace" else "merge",
                backend.toString(),
            ) { result ->
                main.post {
                    result.fold(
                        onSuccess = { body -> applyPhone(read, replace, appliedCounts(body)) },
                        onFailure = { failed ->
                            busy = false
                            status = null
                            showError(
                                getString(
                                    R.string.backup_restore_backend_failed,
                                    reason(failed),
                                ),
                            )
                        },
                    )
                }
            }
        } else {
            applyPhone(read, replace, null)
        }
    }

    private fun applyPhone(
        read: BackupArchive.ReadResult.Read,
        replace: Boolean,
        applied: BackupArchive.Counts?,
    ) {
        io.execute {
            val result = runCatching {
                PhoneBackup.apply(this, read.phone, merge = !replace)
                ReminderScheduler(this).rescheduleAll()
                BriefingScheduler(this).rescheduleAll()
                JudeWidgetProvider.requestUpdate(this)
                AutomationEngine(this).restore { AutomationWatcher.sync(this) }
            }
            main.post {
                busy = false
                result.fold(
                    onSuccess = {
                        // Replace writes every row, so the archive counts are what landed. A merge
                        // only adds missing rows, so report what the laptop actually added.
                        val message = when {
                            replace -> getString(
                                R.string.backup_restore_success,
                                describeCounts(BackupArchive.counts(read.backend, read.phone)),
                            )
                            applied != null && applied.total > 0 ->
                                getString(R.string.backup_restore_merged, describeCounts(applied))
                            else -> getString(R.string.backup_restore_merged_none)
                        }
                        status = message
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        // Restored conversations live on the laptop; pull them into the list.
                        ConversationSync.pullAll(this) {}
                        buildContent()
                    },
                    onFailure = { failed ->
                        status = null
                        showError(getString(R.string.backup_restore_phone_failed, reason(failed)))
                    },
                )
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun showError(message: String) {
        status = message
        buildContent()
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_restore_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun describeCounts(counts: BackupArchive.Counts): String {
        val parts = mutableListOf<Pair<String, Int>>()
        fun add(label: Int, value: Int) {
            if (value > 0) parts += getString(label) to value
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
        if (parts.isEmpty()) return getString(R.string.backup_nothing)
        return parts.joinToString(", ") { getString(R.string.backup_count, it.first, it.second) }
    }

    /** Rows the laptop reported as written by a merge; null when the archive had no laptop part. */
    private fun appliedCounts(body: String?): BackupArchive.Counts? = body?.let { raw ->
        runCatching {
            val json = JSONObject(raw)
            BackupArchive.Counts(
                conversations = json.optInt("conversations"),
                memories = json.optInt("memories"),
                suggestions = json.optInt("suggestions"),
                notes = json.optInt("notes"),
                lists = json.optInt("lists"),
                listItems = json.optInt("listItems"),
            )
        }.getOrNull()
    }

    private fun reason(failed: Throwable): String =
        failed.message?.takeIf { it.isNotBlank() } ?: failed.javaClass.simpleName
}
