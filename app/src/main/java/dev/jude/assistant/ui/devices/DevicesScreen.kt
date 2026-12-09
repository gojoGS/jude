package dev.jude.assistant.ui.devices

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.devices.DeviceRowView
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
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme

/** The devices screen without a ViewModel, so every state can be rendered in a JVM test. */
@Composable
internal fun DevicesScreen(
    state: DevicesUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRequestRotate: () -> Unit,
    onConfirmRotate: () -> Unit,
    onCancelRotate: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    JudeScreen(title = stringResource(R.string.devices_title), onBack = onBack) {
        when (state) {
            DevicesUiState.Loading -> {
                SectionLabel(stringResource(R.string.devices_section_list))
                LoadingState(stringResource(R.string.devices_loading))
            }

            is DevicesUiState.Failed -> ErrorState(
                title = stringResource(R.string.devices_failed_title),
                subtitle = state.message.ifBlank {
                    stringResource(R.string.devices_failed_unknown)
                },
                retryLabel = stringResource(R.string.devices_retry),
                onRetry = onRetry,
            )

            is DevicesUiState.Ready -> DevicesReady(
                state = state,
                onRetry = onRetry,
                onRequestRotate = onRequestRotate,
                onOpenConnection = onOpenConnection,
            )
        }
    }
    val ready = state as? DevicesUiState.Ready
    if (ready?.confirmRotate == true) {
        RotateDialog(onConfirm = onConfirmRotate, onCancel = onCancelRotate)
    }
}

@Composable
private fun DevicesReady(
    state: DevicesUiState.Ready,
    onRetry: () -> Unit,
    onRequestRotate: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    if (!state.paired) {
        SectionLabel(stringResource(R.string.section_connection))
        InfoRow(
            title = stringResource(R.string.devices_not_paired_title),
            subtitle = stringResource(R.string.devices_not_paired_body),
        )
        ActionRow(
            title = stringResource(R.string.devices_open_connection),
            subtitle = stringResource(R.string.devices_open_connection_subtitle),
            onClick = onOpenConnection,
            kind = ActionRowKind.Navigation,
        )
        return
    }

    SectionLabel(stringResource(R.string.devices_section_list))
    when {
        state.error != null -> {
            InfoRow(
                title = stringResource(R.string.devices_failed_title),
                subtitle = state.error.ifBlank {
                    stringResource(R.string.devices_failed_unknown)
                },
            )
            ActionButton(
                label = stringResource(R.string.devices_retry),
                onClick = onRetry,
                emphasis = ActionEmphasis.Primary,
            )
        }

        state.loading -> Paragraph(stringResource(R.string.devices_loading))

        state.rows.isEmpty() -> Paragraph(stringResource(R.string.devices_empty))

        else -> state.rows.forEach { row -> DeviceRows(row) }
    }

    state.notice?.let { notice ->
        InfoRow(
            title = stringResource(R.string.devices_status_title),
            subtitle = devicesNoticeText(notice),
        )
    }

    SectionLabel(stringResource(R.string.devices_section_admin))
    if (state.legacy) {
        Paragraph(stringResource(R.string.devices_rotate_legacy))
    }
    ActionButton(
        label = stringResource(R.string.devices_rotate_title),
        onClick = onRequestRotate,
        emphasis = ActionEmphasis.Danger,
    )
    InfoRow(
        title = stringResource(R.string.devices_revoke_title),
        subtitle = stringResource(R.string.devices_revoke_body),
    )
}

@Composable
private fun DeviceRows(row: DeviceRowView) {
    val title = if (row.current) {
        stringResource(R.string.devices_row_current, row.name)
    } else {
        row.name
    }
    InfoRow(title = title, subtitle = deviceSubtitle(row))
}

@Composable
private fun deviceSubtitle(row: DeviceRowView): String {
    val created = row.created.takeIf { it.isNotEmpty() }
        ?.let { stringResource(R.string.devices_created, it) }
    val seen = row.lastSeen
        ?.let { stringResource(R.string.devices_last_seen, it) }
        ?: stringResource(R.string.devices_never_seen)
    val separator = stringResource(R.string.devices_dot_separator)
    val base = listOfNotNull(created, seen).joinToString(separator)
    return if (row.revoked) {
        base + "\n" + stringResource(R.string.devices_revoked)
    } else {
        base
    }
}

@Composable
private fun devicesNoticeText(notice: DevicesNotice): String = when (notice) {
    DevicesNotice.Rotated -> stringResource(R.string.devices_rotated)
    DevicesNotice.RotateStoreFailed -> stringResource(R.string.devices_rotate_store_failed)
    is DevicesNotice.RotateFailed -> notice.reason.orEmpty()
}

@Composable
private fun RotateDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    JudeDialog(
        title = stringResource(R.string.devices_rotate_confirm_title),
        text = stringResource(R.string.devices_rotate_confirm_body),
        confirmLabel = stringResource(R.string.devices_rotate_action),
        onConfirm = onConfirm,
        onDismiss = onCancel,
        dismissLabel = stringResource(android.R.string.cancel),
    )
}

private val PreviewDevice = DeviceRowView(
    id = "device-1",
    name = "Pixel 9",
    created = "Mar 3, 2026",
    lastSeen = "2 hours ago",
    current = true,
    revoked = false,
)

private val PreviewDevicesReady = DevicesUiState.Ready(
    paired = true,
    rows = listOf(
        PreviewDevice,
        PreviewDevice.copy(id = "device-2", name = "Pixel Tablet", current = false, revoked = true),
    ),
    legacy = false,
    notice = DevicesNotice.Rotated,
)

@Preview(showBackground = true)
@Composable
internal fun DevicesScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DevicesScreen(
        state = PreviewDevicesReady,
        onBack = {},
        onRetry = {},
        onRequestRotate = {},
        onConfirmRotate = {},
        onCancelRotate = {},
        onOpenConnection = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun DevicesReadyPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DevicesReady(
        state = PreviewDevicesReady,
        onRetry = {},
        onRequestRotate = {},
        onOpenConnection = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun DeviceRowsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeviceRows(row = PreviewDevice)
}

@Preview(showBackground = true)
@Composable
internal fun RotateDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RotateDialog(onConfirm = {}, onCancel = {})
}
