package dev.jude.server

import dev.jude.contracts.BackupExportResponse
import dev.jude.contracts.BackupPayload
import dev.jude.contracts.BackupRestoreResponse
import dev.jude.contracts.BackupSettings

/**
 * Export and restore for the zip's `backend.json`. Export reads the same stores the knowledge
 * routes read; restore validates settings before handing one payload to the database transaction,
 * so a rejected import never leaves rows applied.
 */
class BackupService(
    private val database: Database,
    private val settings: AssistantSettingsService,
) {

    suspend fun export(): BackupExportResponse = BackupExportResponse(
        schemaVersion = database.schemaVersion(),
        data = database.backupPayload(
            BackupSettings(
                model = settings.model(),
                steps = settings.steps(),
                instructions = settings.instructions(),
            ),
        ),
    )

    /**
     * Restores the backend portion. The database part is one transaction; only after it commits
     * are the assistant settings written, and they were validated before the transaction started.
     */
    suspend fun restore(payload: BackupPayload, replace: Boolean): BackupRestoreResponse {
        settings.validateBackup(payload.settings)
        val result = database.restoreBackup(payload, replace)
        settings.applyBackup(payload.settings, replace)
        return result
    }
}
