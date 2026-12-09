package dev.jude.assistant.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.backend.PairingLogic
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

@Suppress("LongParameterList")
@Composable
fun ConnectionScreen(
    state: ConnectionUiState,
    onBack: () -> Unit,
    onPair: (host: String, code: String, deviceName: String) -> Unit,
    onTest: () -> Unit,
    onRotate: () -> Unit,
    onUnpair: () -> Unit,
    onTrustCertificate: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    var showPair by remember { mutableStateOf(false) }
    var confirmRotate by remember { mutableStateOf(false) }
    var confirmUnpair by remember { mutableStateOf(false) }

    JudeScreen(title = stringResource(R.string.settings_connection_title), onBack = onBack) {
        if (state.pairing == null) {
            UnpairedContent(onPair = { showPair = true })
        } else {
            PairedContent(
                state = state,
                onTest = onTest,
                onRotate = { confirmRotate = true },
                onUnpair = { confirmUnpair = true },
                onPairAnother = { showPair = true },
            )
        }
        if (state.busy) {
            Paragraph(
                stringResource(
                    if (state.notice is ConnectionNotice.Pairing) {
                        R.string.connection_pairing
                    } else {
                        R.string.connection_working
                    },
                ),
            )
        }
        state.notice?.let { NoticeLine(it) }
    }

    if (showPair) {
        PairServerDialog(
            initialHost = state.pairing?.baseUrl
                ?.removePrefix("http://")
                ?.removePrefix("https://")
                .orEmpty(),
            onDismiss = { showPair = false },
            onPair = { host, code, name ->
                showPair = false
                onPair(host, code, name)
            },
        )
    }
    if (confirmRotate) {
        ConfirmDialog(
            title = stringResource(R.string.connection_rotate_confirm_title),
            message = stringResource(R.string.connection_rotate_confirm_message),
            confirmLabel = stringResource(R.string.connection_rotate_confirm),
            onConfirm = {
                confirmRotate = false
                onRotate()
            },
            onDismiss = { confirmRotate = false },
        )
    }
    if (confirmUnpair) {
        val pairing = state.pairing
        if (pairing != null) {
            val hint = if (pairing.deviceId == "legacy") {
                ""
            } else {
                stringResource(R.string.connection_unpair_revoke_hint, pairing.deviceId)
            }
            ConfirmDialog(
                title = stringResource(R.string.connection_unpair_confirm_title),
                message = stringResource(
                    R.string.connection_unpair_confirm_message,
                    pairing.serverName,
                    hint,
                ),
                confirmLabel = stringResource(R.string.connection_unpair_confirm),
                onConfirm = {
                    confirmUnpair = false
                    onUnpair()
                },
                onDismiss = { confirmUnpair = false },
            )
        }
    }
    val notice = state.notice
    if (notice is ConnectionNotice.CertificateChanged) {
        AlertDialog(
            onDismissRequest = onDismissNotice,
            title = { Text(stringResource(R.string.connection_certificate_title)) },
            text = {
                Text(stringResource(R.string.connection_certificate_message, notice.baseUrl))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissNotice()
                        onTrustCertificate()
                    },
                ) {
                    Text(stringResource(R.string.connection_certificate_trust))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissNotice) {
                    Text(stringResource(R.string.connection_cancel))
                }
            },
        )
    }
}

@Composable
private fun UnpairedContent(onPair: () -> Unit) {
    SectionLabel(stringResource(R.string.connection_section_pairing))
    InfoRow(
        title = stringResource(R.string.connection_not_paired_title),
        subtitle = stringResource(R.string.connection_not_paired_body),
    )
    ActionRow(
        title = stringResource(R.string.connection_pair_title),
        subtitle = stringResource(R.string.connection_pair_subtitle),
        onClick = onPair,
        kind = ActionRowKind.Navigation,
    )
    Paragraph(stringResource(R.string.connection_pair_setup))
}

@Composable
private fun PairedContent(
    state: ConnectionUiState,
    onTest: () -> Unit,
    onRotate: () -> Unit,
    onUnpair: () -> Unit,
    onPairAnother: () -> Unit,
) {
    val pairing = state.pairing ?: return
    val defaultDeviceName = stringResource(R.string.connection_default_device_name)
    SectionLabel(stringResource(R.string.connection_section_paired))
    InfoRow(
        title = pairing.serverName,
        subtitle = stringResource(
            R.string.connection_device_subtitle,
            pairing.deviceName.ifBlank { defaultDeviceName },
            pairing.baseUrl,
        ),
    )
    val fingerprint = PairingLogic.formatFingerprint(pairing.tlsFingerprint)
    if (fingerprint != null) {
        InfoRow(
            title = stringResource(R.string.connection_tls_pin_title),
            subtitle = fingerprint,
        )
    } else {
        Paragraph(stringResource(R.string.connection_plain_http))
    }

    SectionLabel(stringResource(R.string.connection_section_actions))
    ActionButton(
        label = stringResource(R.string.connection_test_title),
        onClick = onTest,
    )
    ActionButton(
        label = stringResource(R.string.connection_rotate_title),
        onClick = onRotate,
        emphasis = ActionEmphasis.Danger,
    )
    ActionButton(
        label = stringResource(R.string.connection_unpair_title),
        onClick = onUnpair,
        emphasis = ActionEmphasis.Danger,
    )
    ActionRow(
        title = stringResource(R.string.connection_pair_another_title),
        subtitle = stringResource(R.string.connection_pair_another_subtitle),
        onClick = onPairAnother,
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun NoticeLine(notice: ConnectionNotice) {
    if (notice is ConnectionNotice.CertificateChanged) return
    val text = when (notice) {
        ConnectionNotice.Pairing -> stringResource(R.string.connection_pairing)
        is ConnectionNotice.Paired ->
            stringResource(R.string.connection_paired_notice, notice.serverName)
        ConnectionNotice.StoreFailed -> stringResource(R.string.connection_store_failed)
        ConnectionNotice.TestOk -> stringResource(R.string.connection_test_ok)
        is ConnectionNotice.TestFailed -> notice.text
        ConnectionNotice.CertificateTrusted -> stringResource(R.string.connection_trust_ok)
        ConnectionNotice.Unpaired -> stringResource(R.string.connection_unpaired_notice)
        ConnectionNotice.Rotated -> stringResource(R.string.connection_rotated_notice)
        ConnectionNotice.RotateStoreFailed -> stringResource(R.string.connection_rotate_store_failed)
        is ConnectionNotice.RotateFailed -> notice.text
        is ConnectionNotice.PairFailed -> notice.text
        is ConnectionNotice.CertificateChanged -> return
    }
    Paragraph(text)
}

@Composable
private fun PairServerDialog(
    initialHost: String,
    onDismiss: () -> Unit,
    onPair: (host: String, code: String, deviceName: String) -> Unit,
) {
    var host by remember { mutableStateOf(initialHost) }
    var code by remember { mutableStateOf("") }
    val defaultPhoneName = stringResource(R.string.connection_default_phone_name)
    var name by remember {
        mutableStateOf(Build.MODEL.orEmpty().ifBlank { defaultPhoneName })
    }
    var error by remember { mutableStateOf<Int?>(null) }
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.connection_dialog_title)) },
        text = {
            Column {
                TextFieldRow(
                    label = stringResource(R.string.connection_field_host),
                    value = host,
                    onValueChange = { host = it },
                    hint = stringResource(R.string.connection_field_host_hint),
                    keyboardType = KeyboardType.Uri,
                )
                TextFieldRow(
                    label = stringResource(R.string.connection_field_code),
                    value = code,
                    onValueChange = { code = it.uppercase().take(8) },
                    hint = stringResource(R.string.connection_field_code_hint),
                )
                TextFieldRow(
                    label = stringResource(R.string.connection_field_name),
                    value = name,
                    onValueChange = { name = it },
                    hint = stringResource(R.string.connection_field_name_hint),
                )
                error?.let { message ->
                    Spacer(Modifier.height(dimensionResource(R.dimen.space_6)))
                    Text(
                        text = stringResource(message),
                        color = theme.colors.danger,
                        style = theme.type.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val hostText = host.trim()
                    val codeText = code.trim()
                    when {
                        PairingLogic.candidates(hostText).isEmpty() ->
                            error = R.string.connection_error_host
                        codeText.length < 6 -> error = R.string.connection_error_code
                        else -> onPair(hostText, codeText, name.trim())
                    }
                },
            ) {
                Text(stringResource(R.string.connection_pair_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.connection_cancel))
            }
        },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.connection_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
internal fun ConnectionScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ConnectionScreen(
        state = ConnectionUiState(
            pairing = PairingInfo(
                serverName = "Jude server",
                deviceName = "Pixel 8",
                baseUrl = "https://jude.local:8443",
                tlsFingerprint = "ab".repeat(32),
                deviceId = "dev-01",
            ),
            busy = false,
            notice = ConnectionNotice.TestOk,
        ),
        onBack = {},
        onPair = { _, _, _ -> },
        onTest = {},
        onRotate = {},
        onUnpair = {},
        onTrustCertificate = {},
        onDismissNotice = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun UnpairedContentPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    UnpairedContent(onPair = {})
}

@Preview(showBackground = true)
@Composable
internal fun PairedContentPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    PairedContent(
        state = ConnectionUiState(
            pairing = PairingInfo(
                serverName = "Jude server",
                deviceName = "Pixel 8",
                baseUrl = "https://jude.local:8443",
                tlsFingerprint = "ab".repeat(32),
                deviceId = "dev-01",
            ),
            busy = false,
            notice = null,
        ),
        onTest = {},
        onRotate = {},
        onUnpair = {},
        onPairAnother = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun ConnectionNoticeLinePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    NoticeLine(notice = ConnectionNotice.TestFailed("Connection refused"))
}

@Preview(showBackground = true)
@Composable
internal fun PairServerDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    PairServerDialog(
        initialHost = "jude.local:8443",
        onDismiss = {},
        onPair = { _, _, _ -> },
    )
}

@Preview(showBackground = true)
@Composable
internal fun ConfirmDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ConfirmDialog(
        title = "Rotate the pairing key?",
        message = "Every other device will have to pair again.",
        confirmLabel = "Rotate key",
        onConfirm = {},
        onDismiss = {},
    )
}
