package dev.jude.assistant.ui.backup

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R
import dev.jude.assistant.backup.BackupArchive
import dev.jude.assistant.backup.BackupScheduleStore
import java.io.File

@Composable
internal fun BackupRoute(
    onBack: () -> Unit,
    viewModel: BackupViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    val context = LocalContext.current
    val chooserTitle = stringResource(R.string.backup_share_chooser)

    val save = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupArchive.MIME),
    ) { uri -> viewModel.saveTarget(uri?.toString()) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.restoreFrom(uri?.toString())
    }
    val folder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, flags)
                viewModel.folderChosen(uri.toString())
            }.onFailure { viewModel.folderPermissionDenied() }
        }
    }

    val actions = remember(viewModel, context, chooserTitle) {
        BackupActions(
            backupNow = viewModel::backupNow,
            restore = {
                open.launch(
                    arrayOf(
                        BackupArchive.MIME,
                        "application/x-zip-compressed",
                        "application/octet-stream",
                    ),
                )
            },
            retry = viewModel::retry,
            setWeekly = viewModel::setWeekly,
            chooseFolder = {
                folder.launch(BackupScheduleStore.folder(context)?.toUri())
            },
            confirmPhoneOnly = viewModel::confirmPhoneOnly,
            cancelPhoneOnly = viewModel::cancelPhoneOnly,
            cancelChoose = viewModel::cancelChoose,
            saveAs = { name -> save.launch(name) },
            share = { pending ->
                shareBackup(context, pending, chooserTitle)
                viewModel.shareStarted()
            },
            cancelPreview = viewModel::cancelPreview,
            applyReplace = { viewModel.applyPreview(replace = true) },
            applyMerge = { viewModel.applyPreview(replace = false) },
            dismissProblem = viewModel::dismissProblem,
        )
    }
    BackupScreen(state = state, onBack = onBack, actions = actions)
}

private fun shareBackup(context: Context, pending: PendingBackup, chooserTitle: String) {
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.files",
        File(pending.path),
    )
    val send = Intent(Intent.ACTION_SEND).apply {
        type = BackupArchive.MIME
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, chooserTitle))
}
