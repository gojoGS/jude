package dev.jude.assistant.ui.backup

/** The weekly snapshot settings, already worded where the store holds raw values. */
internal data class BackupSchedule(
    val enabled: Boolean = false,
    val folderLabel: String? = null,
    val lastRunAt: Long = 0L,
    val lastResult: String? = null,
)

/** A zip built and waiting for the save-or-share choice. */
internal data class PendingBackup(
    val path: String,
    val name: String,
    val counts: String,
    val phoneOnly: Boolean,
)

internal sealed interface BackupNotice {
    data object Working : BackupNotice
    data object PhoneOnlyWorking : BackupNotice
    data object Saving : BackupNotice
    data object Reading : BackupNotice
    data object Restoring : BackupNotice
    data object Cancelled : BackupNotice
    data object FolderPermission : BackupNotice
    data class Saved(val counts: String, val phoneOnly: Boolean) : BackupNotice
    data class Restored(val counts: String) : BackupNotice
    data class Merged(val counts: String) : BackupNotice
    data object MergedNone : BackupNotice
    data class BackupFailed(val reason: String) : BackupNotice
    data class WriteFailed(val reason: String) : BackupNotice
    data class ReadFailed(val reason: String) : BackupNotice
    data object BackendMissing : BackupNotice
    data object MissingManifest : BackupNotice
    data class NewerFormat(val version: Int) : BackupNotice
    data class Broken(val entry: String) : BackupNotice
    data class BackendRestoreFailed(val reason: String) : BackupNotice
    data class PhoneRestoreFailed(val reason: String) : BackupNotice
}

internal sealed interface BackupDialog {
    data class PhoneOnly(val reason: String) : BackupDialog
    data class ChooseSave(val counts: String) : BackupDialog
    data class Preview(
        val exportedAt: Long,
        val counts: String,
        val backendIncluded: Boolean,
    ) : BackupDialog
    data class Problem(val notice: BackupNotice) : BackupDialog
}

internal sealed interface BackupUiState {

    data object Loading : BackupUiState

    data class Ready(
        val paired: Boolean,
        val schedule: BackupSchedule = BackupSchedule(),
        val busy: Boolean = false,
        val status: BackupNotice? = null,
        val pending: PendingBackup? = null,
        val dialog: BackupDialog? = null,
    ) : BackupUiState

    data class Failed(val message: String) : BackupUiState
}
