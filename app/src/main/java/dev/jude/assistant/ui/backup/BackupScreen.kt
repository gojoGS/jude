package dev.jude.assistant.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.ErrorState
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.LoadingState
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun BackupScreen(
    state: BackupUiState,
    onBack: () -> Unit,
    actions: BackupActions,
) {
    JudeScreen(title = stringResource(R.string.backup_title), onBack = onBack) {
        when (state) {
            BackupUiState.Loading -> LoadingState(stringResource(R.string.backup_loading))

            is BackupUiState.Failed -> ErrorState(
                title = stringResource(R.string.backup_load_failed_title),
                subtitle = state.message.ifBlank {
                    stringResource(R.string.backup_load_failed_unknown)
                },
                retryLabel = stringResource(R.string.backup_retry),
                onRetry = actions.retry,
            )

            is BackupUiState.Ready -> BackupReady(state = state, actions = actions)
        }
    }
    val ready = state as? BackupUiState.Ready
    ready?.dialog?.let { dialog -> BackupDialogHost(ready = ready, dialog = dialog, actions = actions) }
}

@Composable
private fun BackupReady(state: BackupUiState.Ready, actions: BackupActions) {
    SectionLabel(stringResource(R.string.backup_section_backup))
    ActionButton(
        label = stringResource(R.string.backup_now_title),
        onClick = actions.backupNow,
        emphasis = ActionEmphasis.Primary,
    )
    ActionButton(
        label = stringResource(R.string.backup_restore_title),
        onClick = actions.restore,
    )
    state.status?.let { notice ->
        InfoRow(
            title = stringResource(R.string.backup_status_title),
            subtitle = backupNoticeText(notice),
        )
    }

    SectionLabel(stringResource(R.string.backup_section_scheduled))
    SwitchRow(
        title = stringResource(R.string.backup_schedule_switch),
        subtitle = stringResource(R.string.backup_schedule_switch_subtitle),
        checked = state.schedule.enabled,
        onCheckedChange = actions.setWeekly,
    )
    ActionRow(
        title = stringResource(R.string.backup_folder_title),
        subtitle = state.schedule.folderLabel ?: stringResource(R.string.backup_folder_unset),
        onClick = actions.chooseFolder,
        kind = ActionRowKind.Navigation,
    )
    InfoRow(
        title = stringResource(R.string.backup_last_run_title),
        subtitle = lastRunText(state.schedule.lastRunAt),
    )
    InfoRow(
        title = stringResource(R.string.backup_last_result_title),
        subtitle = state.schedule.lastResult ?: stringResource(R.string.backup_last_result_none),
    )
    Paragraph(stringResource(R.string.backup_schedule_note))
}

@Composable
private fun lastRunText(at: Long): String {
    if (at <= 0L) return stringResource(R.string.backup_last_run_never)
    val format = remember { SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()) }
    return format.format(Date(at))
}

@Composable
private fun backupNoticeText(notice: BackupNotice): String = when (notice) {
    BackupNotice.Working -> stringResource(R.string.backup_status_working)
    BackupNotice.PhoneOnlyWorking -> stringResource(R.string.backup_status_phone_only)
    BackupNotice.Saving -> stringResource(R.string.backup_status_saving)
    BackupNotice.Reading -> stringResource(R.string.backup_status_reading)
    BackupNotice.Restoring -> stringResource(R.string.backup_status_restoring)
    BackupNotice.Cancelled -> stringResource(R.string.backup_cancelled)
    BackupNotice.FolderPermission -> stringResource(R.string.backup_folder_permission)
    is BackupNotice.Saved -> stringResource(
        if (notice.phoneOnly) R.string.backup_saved_phone_only else R.string.backup_saved,
        notice.counts,
    )
    is BackupNotice.Restored -> stringResource(R.string.backup_restore_success, notice.counts)
    is BackupNotice.Merged -> stringResource(R.string.backup_restore_merged, notice.counts)
    BackupNotice.MergedNone -> stringResource(R.string.backup_restore_merged_none)
    else -> backupFailureText(notice)
}

@Composable
private fun backupFailureText(notice: BackupNotice): String = when (notice) {
    is BackupNotice.BackupFailed -> stringResource(R.string.backup_failed, notice.reason)
    is BackupNotice.WriteFailed -> stringResource(R.string.backup_write_failed, notice.reason)
    is BackupNotice.ReadFailed -> stringResource(R.string.backup_restore_failed, notice.reason)
    BackupNotice.BackendMissing -> stringResource(R.string.backup_restore_backend_missing)
    BackupNotice.MissingManifest -> stringResource(R.string.backup_restore_refused_manifest)
    is BackupNotice.NewerFormat ->
        stringResource(R.string.backup_restore_refused_format, notice.version)
    is BackupNotice.Broken -> stringResource(R.string.backup_restore_refused_broken, notice.entry)
    is BackupNotice.BackendRestoreFailed ->
        stringResource(R.string.backup_restore_backend_failed, notice.reason)
    is BackupNotice.PhoneRestoreFailed ->
        stringResource(R.string.backup_restore_phone_failed, notice.reason)
    else -> stringResource(R.string.backup_load_failed_unknown)
}

@Composable
private fun BackupDialogHost(
    ready: BackupUiState.Ready,
    dialog: BackupDialog,
    actions: BackupActions,
) {
    when (dialog) {
        is BackupDialog.PhoneOnly -> PhoneOnlyDialog(dialog = dialog, actions = actions)
        is BackupDialog.ChooseSave -> ready.pending?.let { pending ->
            ChooseSaveDialog(dialog = dialog, pending = pending, actions = actions)
        }
        is BackupDialog.Preview -> PreviewDialog(dialog = dialog, actions = actions)
        is BackupDialog.Problem -> ProblemDialog(notice = dialog.notice, actions = actions)
    }
}

@Composable
private fun PhoneOnlyDialog(dialog: BackupDialog.PhoneOnly, actions: BackupActions) {
    JudeDialog(
        title = stringResource(R.string.backup_phone_only_title),
        text = stringResource(R.string.backup_phone_only_message, dialog.reason),
        confirmLabel = stringResource(R.string.backup_phone_only_confirm),
        onConfirm = actions.confirmPhoneOnly,
        onDismiss = actions.cancelPhoneOnly,
        dismissLabel = stringResource(R.string.backup_phone_only_cancel),
    )
}

@Composable
private fun ChooseSaveDialog(
    dialog: BackupDialog.ChooseSave,
    pending: PendingBackup,
    actions: BackupActions,
) {
    val theme = LocalJudeTheme.current
    JudeDialog(
        title = stringResource(R.string.backup_choose_title),
        text = stringResource(R.string.backup_choose_message, dialog.counts),
        confirmLabel = stringResource(R.string.backup_choose_save),
        onConfirm = { actions.saveAs(pending.name) },
        onDismiss = actions.cancelChoose,
        dismissLabel = stringResource(R.string.backup_choose_cancel),
        content = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { actions.share(pending) }) {
                    Text(stringResource(R.string.backup_choose_share), style = theme.type.ui)
                }
            }
        },
    )
}

@Composable
private fun PreviewDialog(dialog: BackupDialog.Preview, actions: BackupActions) {
    val theme = LocalJudeTheme.current
    val format = remember { SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()) }
    val exported = if (dialog.exportedAt > 0L) {
        format.format(Date(dialog.exportedAt))
    } else {
        stringResource(R.string.backup_preview_unknown_date)
    }
    val message = listOf(
        stringResource(R.string.backup_preview_exported, exported),
        stringResource(R.string.backup_preview_counts, dialog.counts),
        stringResource(
            if (dialog.backendIncluded) {
                R.string.backup_preview_backend_yes
            } else {
                R.string.backup_preview_backend_no
            },
        ),
    ).joinToString("\n\n")
    JudeDialog(
        title = stringResource(R.string.backup_preview_title),
        text = message,
        confirmLabel = stringResource(R.string.backup_restore_replace),
        onConfirm = actions.applyReplace,
        onDismiss = actions.cancelPreview,
        dismissLabel = stringResource(R.string.backup_restore_cancel),
        destructive = true,
        content = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = actions.applyMerge) {
                    Text(stringResource(R.string.backup_restore_merge), style = theme.type.ui)
                }
            }
        },
    )
}

@Composable
private fun ProblemDialog(notice: BackupNotice, actions: BackupActions) {
    JudeDialog(
        title = stringResource(R.string.backup_restore_title),
        text = backupNoticeText(notice),
        confirmLabel = stringResource(R.string.close),
        onConfirm = actions.dismissProblem,
        onDismiss = actions.dismissProblem,
    )
}

private val PreviewPendingBackup = PendingBackup(
    path = "/storage/emulated/0/Download/jude-backup.zip",
    name = "jude-backup.zip",
    counts = "42 chats, 12 reminders",
    phoneOnly = false,
)

private val PreviewBackupReady = BackupUiState.Ready(
    paired = true,
    schedule = BackupSchedule(
        enabled = true,
        folderLabel = "Downloads/Jude",
        lastRunAt = 1_762_000_000_000L,
        lastResult = "42 chats, 12 reminders",
    ),
    status = BackupNotice.Saved(counts = "42 chats, 12 reminders", phoneOnly = false),
)

@Preview(showBackground = true)
@Composable
internal fun BackupScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    BackupScreen(state = PreviewBackupReady, onBack = {}, actions = BackupActions())
}

@Preview(showBackground = true)
@Composable
internal fun BackupReadyPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    BackupReady(state = PreviewBackupReady, actions = BackupActions())
}

@Preview(showBackground = true)
@Composable
internal fun BackupDialogHostPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    BackupDialogHost(
        ready = PreviewBackupReady,
        dialog = BackupDialog.PhoneOnly("This build cannot write to shared storage."),
        actions = BackupActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun PhoneOnlyDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    PhoneOnlyDialog(
        dialog = BackupDialog.PhoneOnly("This build cannot write to shared storage."),
        actions = BackupActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ChooseSaveDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ChooseSaveDialog(
        dialog = BackupDialog.ChooseSave(counts = "42 chats, 12 reminders"),
        pending = PreviewPendingBackup,
        actions = BackupActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun PreviewDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    PreviewDialog(
        dialog = BackupDialog.Preview(
            exportedAt = 1_762_000_000_000L,
            counts = "42 chats, 12 reminders",
            backendIncluded = true,
        ),
        actions = BackupActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ProblemDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ProblemDialog(
        notice = BackupNotice.ReadFailed("Unexpected end of archive"),
        actions = BackupActions(),
    )
}
