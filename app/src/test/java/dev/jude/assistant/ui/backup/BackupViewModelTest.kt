package dev.jude.assistant.ui.backup

import dev.jude.assistant.backup.BackupArchive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BackupViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loads the scheduled settings`() = runTest(dispatcher.scheduler) {
        val viewModel = BackupViewModel(FakeBackupGateway())

        advanceUntilIdle()

        val ready = viewModel.state.value as BackupUiState.Ready
        assertTrue(ready.schedule.enabled)
        assertEquals("Backups", ready.schedule.folderLabel)
    }

    @Test
    fun `an unpaired phone asks before the phone-only backup`() = runTest(dispatcher.scheduler) {
        val gateway = FakeBackupGateway().apply { configured = false }
        val viewModel = BackupViewModel(gateway)
        advanceUntilIdle()

        viewModel.backupNow()
        advanceUntilIdle()

        val ready = viewModel.state.value as BackupUiState.Ready
        val dialog = ready.dialog as BackupDialog.PhoneOnly
        assertEquals("Not paired.", dialog.reason)
        assertEquals(0, gateway.stageCalls)
    }

    @Test
    fun `a successful export stages the archive and asks where to save`() = runTest(dispatcher.scheduler) {
        val gateway = FakeBackupGateway()
        val viewModel = BackupViewModel(gateway)
        advanceUntilIdle()

        viewModel.backupNow()
        advanceUntilIdle()

        val ready = viewModel.state.value as BackupUiState.Ready
        assertEquals("jude-backup.zip", ready.pending?.name)
        assertTrue(ready.dialog is BackupDialog.ChooseSave)
        assertEquals(1, gateway.exportCalls)
    }

    @Test
    fun `a restore shows the preview before writing anything`() = runTest(dispatcher.scheduler) {
        val gateway = FakeBackupGateway()
        val manifest = BackupArchive.manifestJson(
            exportedAt = 1_700_000_000_000L,
            appVersion = "0.1.0",
            schemaVersion = 1,
            backendIncluded = false,
        )
        gateway.bytes = BackupArchive.build(manifest, backendJson = null, phoneJson = "{}")
        val viewModel = BackupViewModel(gateway)
        advanceUntilIdle()

        viewModel.restoreFrom("content://backup")
        advanceUntilIdle()

        val ready = viewModel.state.value as BackupUiState.Ready
        assertTrue(ready.dialog is BackupDialog.Preview)
        assertEquals(0, gateway.applyPhoneCalls)
    }

    @Test
    fun `toggling the weekly switch writes through the gateway`() = runTest(dispatcher.scheduler) {
        val gateway = FakeBackupGateway()
        val viewModel = BackupViewModel(gateway)
        advanceUntilIdle()

        viewModel.setWeekly(false)
        advanceUntilIdle()

        assertEquals(false, gateway.weeklyEnabled)
        assertNull((viewModel.state.value as BackupUiState.Ready).dialog)
    }

    @Test
    fun `resume refreshes the schedule only after the first resume`() = runTest(dispatcher.scheduler) {
        val gateway = FakeBackupGateway()
        val viewModel = BackupViewModel(gateway)
        advanceUntilIdle()
        assertEquals(1, gateway.scheduleCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(1, gateway.scheduleCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(2, gateway.scheduleCalls)
    }

    private class FakeBackupGateway : BackupGateway {
        var configured = true
        var weeklyEnabled = true
        var scheduleCalls = 0
        var exportCalls = 0
        var stageCalls = 0
        var applyPhoneCalls = 0
        var bytes = ByteArray(0)
        var pending = PendingBackup(
            path = "/cache/jude-backup.zip",
            name = "jude-backup.zip",
            counts = "2 conversations",
            phoneOnly = false,
        )

        override fun isConfigured(): Boolean = configured

        override fun schedule(): BackupSchedule {
            scheduleCalls += 1
            return BackupSchedule(
                enabled = weeklyEnabled,
                folderLabel = "Backups",
                lastRunAt = 0L,
                lastResult = null,
            )
        }

        override fun setEnabled(enabled: Boolean) {
            weeklyEnabled = enabled
        }

        override fun setFolder(uri: String?) = Unit

        override fun applySchedule() = Unit

        override fun notPairedReason(): String = "Not paired."

        override fun unreachableReason(reason: String): String = "Unreachable: $reason"

        override fun describeCounts(counts: BackupArchive.Counts): String = "counts"

        override suspend fun export(): Result<String> {
            exportCalls++
            return Result.success("""{"data":{}}""")
        }

        override suspend fun stage(exportBody: String?): Result<PendingBackup> {
            stageCalls++
            return Result.success(pending)
        }

        override suspend fun readBytes(uri: String): Result<ByteArray> = Result.success(bytes)

        override suspend fun write(uri: String, path: String): Result<Unit> = Result.success(Unit)

        override fun discard(path: String) = Unit

        override suspend fun restoreBackend(mode: String, backendJson: String): Result<String> =
            Result.success("{}")

        override suspend fun applyPhone(phoneJson: String, replace: Boolean): Result<Unit> {
            applyPhoneCalls++
            return Result.success(Unit)
        }
    }
}
