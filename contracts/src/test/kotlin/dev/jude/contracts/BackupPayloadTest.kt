package dev.jude.contracts

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins the zip's two JSON shapes: the manifest and `backend.json`. */
class BackupPayloadTest {

    private val payload = BackupPayload(
        conversations = listOf(
            BackupConversation(
                id = "conv-1",
                title = "Trip notes",
                updatedAt = 1_700_000_000_000L,
                messages = listOf(
                    ChatMessage(fromUser = true, text = "where did we park"),
                    ChatMessage(
                        text = "Level 3, bay 12",
                        chip = Chip(text = "Opened Maps", ok = true, kind = "open"),
                        usage = UsageStats(costUsd = 0.002, inputTokens = 120, outputTokens = 30),
                    ),
                ),
            ),
        ),
        memories = listOf(BackupMemory(key = "car", value = "blue estate", updatedAt = "2026-01-01T10:00:00Z")),
        suggestions = listOf(
            BackupMemorySuggestion(key = "vet", value = "Tuesday at nine", createdAt = "2026-01-02T10:00:00Z"),
        ),
        notes = listOf(BackupNote(title = "wifi", body = "the code is on the router")),
        lists = listOf(
            BackupList(
                name = "shopping",
                items = listOf(
                    BackupListItem(text = "milk", done = false),
                    BackupListItem(text = "bread", done = true),
                ),
            ),
        ),
        settings = BackupSettings(
            model = ModelSelection(providerID = "anthropic", id = "claude-sonnet-4", variant = "low"),
            steps = 12,
            instructions = "Call me Barth. Keep replies short.",
        ),
    )

    @Test
    fun `backend payload round-trips through the shared json`() {
        val encoded = JudeJson.encodeToString(BackupPayload.serializer(), payload)
        val decoded = JudeJson.decodeFromString(BackupPayload.serializer(), encoded)
        assertEquals(payload, decoded)

        val root = JudeJson.decodeFromString<JsonObject>(encoded)
        assertEquals(
            setOf("conversations", "memories", "suggestions", "notes", "lists", "settings"),
            root.keys,
        )
        // Nothing about devices, credentials, attachments, or the event log can enter this shape.
        assertFalse(encoded.contains("token_hash"))
        assertFalse(encoded.contains("refresh_token"))
        assertFalse(encoded.contains("spotify", ignoreCase = true))
        assertFalse(encoded.contains("device"))
    }

    @Test
    fun `an older payload without later fields still loads`() {
        val minimal = """{"memories":[{"key":"city","value":"Vienna"}]}"""
        val decoded = JudeJson.decodeFromString(BackupPayload.serializer(), minimal)
        assertTrue(decoded.conversations.isEmpty())
        assertEquals("Vienna", decoded.memories.single().value)
        assertEquals(BackupSettings(), decoded.settings)
    }

    @Test
    fun `manifest and export response round-trip`() {
        val manifest = BackupManifest(
            formatVersion = BackupFormat.VERSION,
            exportedAt = 1_700_000_000_000L,
            appVersion = "0.1.0",
            schemaVersion = 6,
            backendIncluded = true,
        )
        val decoded = JudeJson.decodeFromString<BackupManifest>(
            JudeJson.encodeToString(BackupManifest.serializer(), manifest),
        )
        assertEquals(manifest, decoded)

        val export = BackupExportResponse(schemaVersion = 6, data = payload)
        val exportDecoded = JudeJson.decodeFromString<BackupExportResponse>(
            JudeJson.encodeToString(BackupExportResponse.serializer(), export),
        )
        assertEquals(payload, exportDecoded.data)
        assertEquals(6, exportDecoded.schemaVersion)
    }

    @Test
    fun `restore response reports per-kind counts`() {
        val response = BackupRestoreResponse(
            mode = BackupRestoreModes.REPLACE,
            conversations = 2,
            memories = 3,
            suggestions = 1,
            notes = 4,
            lists = 2,
            listItems = 9,
        )
        val decoded = JudeJson.decodeFromString<BackupRestoreResponse>(
            JudeJson.encodeToString(BackupRestoreResponse.serializer(), response),
        )
        assertEquals(response, decoded)
        assertTrue(BackupRestoreModes.ALL.contains(BackupRestoreModes.MERGE))
    }
}
