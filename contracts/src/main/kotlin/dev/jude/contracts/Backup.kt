package dev.jude.contracts

import kotlinx.serialization.Serializable

/**
 * One versioned backup archive: a zip with `manifest.json`, `backend.json`, and `phone.json`.
 * A manifest whose format is newer than [VERSION] is refused instead of partially applied.
 */
object BackupFormat {
    const val VERSION = 1

    const val MANIFEST_ENTRY = "manifest.json"
    const val BACKEND_ENTRY = "backend.json"
    const val PHONE_ENTRY = "phone.json"

    const val MIME = "application/zip"
}

/** Which rows a restore keeps. `replace` wipes a kind first; `merge` only adds what is missing. */
object BackupRestoreModes {
    const val REPLACE = "replace"
    const val MERGE = "merge"

    val ALL = setOf(REPLACE, MERGE)
}

@Serializable
data class BackupManifest(
    val formatVersion: Int = BackupFormat.VERSION,
    /** Epoch millis at export. */
    val exportedAt: Long = 0,
    val appVersion: String = "",
    /** Backend `PRAGMA user_version` at export; null when the phone backed up on its own. */
    val schemaVersion: Int? = null,
    val backendIncluded: Boolean = false,
)

/** One conversation, exported with the same message type a transcript snapshot carries. */
@Serializable
data class BackupConversation(
    val id: String = "",
    val title: String = "",
    val updatedAt: Long = 0,
    val messages: List<ChatMessage> = emptyList(),
)

@Serializable
data class BackupMemory(
    val key: String = "",
    val value: String = "",
    val updatedAt: String = "",
)

/** A pending suggestion; dismissed tombstones are not part of a backup. */
@Serializable
data class BackupMemorySuggestion(
    val key: String = "",
    val value: String = "",
    val createdAt: String = "",
)

@Serializable
data class BackupNote(val title: String = "", val body: String = "")

@Serializable
data class BackupListItem(val text: String = "", val done: Boolean = false)

@Serializable
data class BackupList(val name: String = "", val items: List<BackupListItem> = emptyList())

/** The assistant knobs stored in `settings.json`; null steps/model means "no override". */
@Serializable
data class BackupSettings(
    val model: ModelSelection? = null,
    val steps: Int? = null,
    val instructions: String = "",
)

/**
 * Everything the backend keeps for the user. Devices, tokens, attachment bytes, Spotify, SMS, the
 * event log, and self-test state are deliberately absent.
 */
@Serializable
data class BackupPayload(
    val conversations: List<BackupConversation> = emptyList(),
    val memories: List<BackupMemory> = emptyList(),
    val suggestions: List<BackupMemorySuggestion> = emptyList(),
    val notes: List<BackupNote> = emptyList(),
    val lists: List<BackupList> = emptyList(),
    val settings: BackupSettings = BackupSettings(),
)

/** `GET /backup/export`: the `backend.json` object plus the schema version for the manifest. */
@Serializable
data class BackupExportResponse(
    val schemaVersion: Int? = null,
    val data: BackupPayload = BackupPayload(),
)

/** `POST /backup/restore`: how many rows each kind actually wrote. */
@Serializable
data class BackupRestoreResponse(
    val mode: String = BackupRestoreModes.MERGE,
    val conversations: Int = 0,
    val memories: Int = 0,
    val suggestions: Int = 0,
    val notes: Int = 0,
    val lists: Int = 0,
    val listItems: Int = 0,
)
