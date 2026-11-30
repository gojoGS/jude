package dev.jude.assistant.ui.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.backup.BackupArchive
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

@HiltViewModel
internal class BackupViewModel @Inject constructor(
    private val gateway: BackupGateway,
) : ViewModel() {

    private val _state = MutableStateFlow<BackupUiState>(BackupUiState.Loading)
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var pendingRestore: BackupArchive.ReadResult.Read? = null
    private var skipFirstResume = true

    init {
        refresh()
    }

    fun retry() {
        refresh()
    }

    /** The weekly state can change in the background; refresh only that while resumed. */
    fun onResume() {
        if (skipFirstResume) {
            skipFirstResume = false
            return
        }
        if (loadJob?.isActive == true) return
        if (ready()?.busy == true) return
        reloadSchedule()
    }

    fun backupNow() {
        val ready = ready() ?: return
        if (ready.busy) return
        _state.value = ready.copy(busy = true, status = BackupNotice.Working, dialog = null)
        if (!gateway.isConfigured()) {
            _state.value = ready.copy(
                busy = false,
                status = null,
                dialog = BackupDialog.PhoneOnly(gateway.notPairedReason()),
            )
            return
        }
        viewModelScope.launch {
            gateway.export().fold(
                onSuccess = { body -> stage(body) },
                onFailure = { failure ->
                    updateReady {
                        it.copy(
                            busy = false,
                            status = null,
                            dialog = BackupDialog.PhoneOnly(
                                gateway.unreachableReason(reason(failure)),
                            ),
                        )
                    }
                },
            )
        }
    }

    fun confirmPhoneOnly() {
        updateReady { it.copy(dialog = null) }
        stage(null)
    }

    fun cancelPhoneOnly() {
        updateReady { it.copy(dialog = null, status = null) }
    }

    fun restoreFrom(uri: String?) {
        val ready = ready() ?: return
        if (ready.busy || uri == null) return
        _state.value = ready.copy(busy = true, status = BackupNotice.Reading, dialog = null)
        viewModelScope.launch {
            gateway.readBytes(uri).fold(
                onSuccess = { bytes -> handleArchive(bytes) },
                onFailure = { failure ->
                    showProblem(BackupNotice.ReadFailed(reason(failure)))
                },
            )
        }
    }

    fun cancelPreview() {
        pendingRestore = null
        updateReady { it.copy(dialog = null, status = null) }
    }

    fun applyPreview(replace: Boolean) {
        val read = pendingRestore ?: return
        updateReady { it.copy(dialog = null, busy = true, status = BackupNotice.Restoring) }
        val backend = read.backend
        if (read.manifest.backendIncluded && backend != null) {
            val mode = if (replace) "replace" else "merge"
            viewModelScope.launch {
                gateway.restoreBackend(mode, backend.toString()).fold(
                    onSuccess = { body -> applyRestorePhone(read, replace, appliedCounts(body)) },
                    onFailure = { failure ->
                        showProblem(BackupNotice.BackendRestoreFailed(reason(failure)))
                    },
                )
            }
        } else {
            applyRestorePhone(read, replace, null)
        }
    }

    fun cancelChoose() {
        val pending = ready()?.pending
        pending?.let { gateway.discard(it.path) }
        updateReady { it.copy(dialog = null, pending = null, status = BackupNotice.Cancelled) }
    }

    fun saveTarget(uri: String?) {
        val ready = ready() ?: return
        val pending = ready.pending ?: return
        if (uri == null) {
            gateway.discard(pending.path)
            _state.value = ready.copy(
                dialog = null,
                pending = null,
                status = BackupNotice.Cancelled,
            )
            return
        }
        _state.value = ready.copy(busy = true, status = BackupNotice.Saving, dialog = null)
        viewModelScope.launch {
            gateway.write(uri, pending.path).fold(
                onSuccess = { finish(pending, deleteFile = true) },
                onFailure = { failure ->
                    updateReady {
                        it.copy(busy = false, status = BackupNotice.WriteFailed(reason(failure)))
                    }
                },
            )
        }
    }

    fun shareStarted() {
        val pending = ready()?.pending ?: return
        finish(pending, deleteFile = false)
    }

    fun dismissProblem() {
        updateReady { it.copy(dialog = null) }
    }

    fun setWeekly(enabled: Boolean) {
        gateway.setEnabled(enabled)
        gateway.applySchedule()
        reloadSchedule()
    }

    fun folderChosen(uri: String) {
        gateway.setFolder(uri)
        gateway.applySchedule()
        updateReady { it.copy(status = null) }
        reloadSchedule()
    }

    fun folderPermissionDenied() {
        updateReady { it.copy(status = BackupNotice.FolderPermission) }
    }

    private fun stage(exportBody: String?) {
        updateReady {
            it.copy(
                busy = true,
                status = if (exportBody == null) {
                    BackupNotice.PhoneOnlyWorking
                } else {
                    BackupNotice.Working
                },
            )
        }
        viewModelScope.launch {
            gateway.stage(exportBody).fold(
                onSuccess = { pending ->
                    updateReady {
                        it.copy(
                            busy = false,
                            status = null,
                            pending = pending,
                            dialog = BackupDialog.ChooseSave(pending.counts),
                        )
                    }
                },
                onFailure = { failure ->
                    updateReady {
                        it.copy(busy = false, status = BackupNotice.BackupFailed(reason(failure)))
                    }
                },
            )
        }
    }

    private fun finish(pending: PendingBackup, deleteFile: Boolean) {
        if (deleteFile) gateway.discard(pending.path)
        updateReady {
            it.copy(
                busy = false,
                pending = null,
                dialog = null,
                status = BackupNotice.Saved(pending.counts, pending.phoneOnly),
            )
        }
    }

    private fun handleArchive(bytes: ByteArray) {
        when (val result = BackupArchive.read(bytes)) {
            is BackupArchive.ReadResult.Read -> {
                if (result.manifest.backendIncluded && result.backend == null) {
                    showProblem(BackupNotice.BackendMissing)
                    return
                }
                pendingRestore = result
                updateReady {
                    it.copy(
                        busy = false,
                        status = null,
                        dialog = BackupDialog.Preview(
                            exportedAt = result.manifest.exportedAt,
                            counts = gateway.describeCounts(
                                BackupArchive.counts(result.backend, result.phone),
                            ),
                            backendIncluded = result.manifest.backendIncluded,
                        ),
                    )
                }
            }

            BackupArchive.ReadResult.MissingManifest ->
                showProblem(BackupNotice.MissingManifest)

            is BackupArchive.ReadResult.NewerFormat ->
                showProblem(BackupNotice.NewerFormat(result.formatVersion))

            is BackupArchive.ReadResult.Broken ->
                showProblem(BackupNotice.Broken(result.entry))
        }
    }

    private fun applyRestorePhone(
        read: BackupArchive.ReadResult.Read,
        replace: Boolean,
        applied: BackupArchive.Counts?,
    ) {
        viewModelScope.launch {
            gateway.applyPhone(read.phone.toString(), replace).fold(
                onSuccess = {
                    val status = when {
                        replace -> BackupNotice.Restored(
                            gateway.describeCounts(
                                BackupArchive.counts(read.backend, read.phone),
                            ),
                        )
                        applied != null && applied.total > 0 ->
                            BackupNotice.Merged(gateway.describeCounts(applied))
                        else -> BackupNotice.MergedNone
                    }
                    pendingRestore = null
                    updateReady { it.copy(busy = false, status = status, dialog = null) }
                },
                onFailure = { failure ->
                    showProblem(BackupNotice.PhoneRestoreFailed(reason(failure)))
                },
            )
        }
    }

    private fun showProblem(notice: BackupNotice) {
        updateReady { it.copy(busy = false, status = notice, dialog = BackupDialog.Problem(notice)) }
    }

    private fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = BackupUiState.Loading
            runCatching { gateway.schedule() }.fold(
                onSuccess = { schedule ->
                    _state.value = BackupUiState.Ready(
                        paired = gateway.isConfigured(),
                        schedule = schedule,
                    )
                },
                onFailure = { failure ->
                    _state.value = BackupUiState.Failed(failure.message ?: "")
                },
            )
        }
    }

    private fun reloadSchedule() {
        val ready = ready() ?: return
        runCatching { gateway.schedule() }.onSuccess { schedule ->
            _state.value = ready.copy(schedule = schedule)
        }
    }

    private fun appliedCounts(body: String): BackupArchive.Counts? = runCatching {
        val json = JSONObject(body)
        BackupArchive.Counts(
            conversations = json.optInt("conversations"),
            memories = json.optInt("memories"),
            suggestions = json.optInt("suggestions"),
            notes = json.optInt("notes"),
            lists = json.optInt("lists"),
            listItems = json.optInt("listItems"),
        )
    }.getOrNull()

    private fun ready(): BackupUiState.Ready? = _state.value as? BackupUiState.Ready

    private fun updateReady(block: (BackupUiState.Ready) -> BackupUiState.Ready) {
        val ready = ready() ?: return
        _state.value = block(ready)
    }

    private fun reason(failure: Throwable): String =
        failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName
}
