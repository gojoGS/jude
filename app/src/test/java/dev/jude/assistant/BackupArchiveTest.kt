package dev.jude.assistant

import dev.jude.assistant.backup.BackupArchive
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The archive format and its version gate, exercised without a device. */
class BackupArchiveTest {

    private val backend = JSONObject()
        .put(
            "conversations",
            JSONArray().put(
                JSONObject()
                    .put("id", "conv-1")
                    .put("title", "Trip notes")
                    .put("updatedAt", 1_700_000_000_000L)
                    .put(
                        "messages",
                        JSONArray().put(JSONObject().put("fromUser", true).put("text", "where did we park")),
                    ),
            ),
        )
        .put("memories", JSONArray().put(JSONObject().put("key", "car").put("value", "blue estate")))
        .put("notes", JSONArray().put(JSONObject().put("title", "wifi").put("body", "the code")))
        .put(
            "lists",
            JSONArray().put(
                JSONObject()
                    .put("name", "shopping")
                    .put(
                        "items",
                        JSONArray()
                            .put(JSONObject().put("text", "milk").put("done", false))
                            .put(JSONObject().put("text", "bread").put("done", true)),
                    ),
            ),
        )

    private val phone = JSONObject()
        .put("formatVersion", 1)
        .put(
            "prefs",
            JSONObject().put(
                "jude_reminders",
                JSONObject().put(
                    "reminders",
                    JSONArray().put(JSONObject().put("id", 1L).put("kind", "timer")).toString(),
                ),
            ),
        )

    @Test
    fun `zip round-trips the manifest and both json entries`() {
        val manifest = BackupArchive.manifestJson(
            exportedAt = 1_700_000_000_000L,
            appVersion = "0.1.0",
            schemaVersion = 6,
            backendIncluded = true,
        )
        val bytes = BackupArchive.build(manifest, backend.toString(), phone.toString())

        val read = BackupArchive.read(bytes)
        assertTrue(read is BackupArchive.ReadResult.Read)
        read as BackupArchive.ReadResult.Read
        assertEquals(BackupArchive.FORMAT_VERSION, read.manifest.formatVersion)
        assertEquals(1_700_000_000_000L, read.manifest.exportedAt)
        assertEquals("0.1.0", read.manifest.appVersion)
        assertEquals(6, read.manifest.schemaVersion)
        assertTrue(read.manifest.backendIncluded)
        assertEquals("conv-1", read.backend?.getJSONArray("conversations")?.getJSONObject(0)?.getString("id"))
        assertEquals(1L, read.phone.getJSONObject("prefs").getJSONObject("jude_reminders").length().toLong())

        val counts = BackupArchive.counts(read.backend, read.phone)
        assertEquals(1, counts.conversations)
        assertEquals(1, counts.memories)
        assertEquals(1, counts.notes)
        assertEquals(1, counts.lists)
        assertEquals(2, counts.listItems)
        assertEquals(1, counts.reminders)
    }

    @Test
    fun `a phone-only archive has no backend entry`() {
        val manifest = BackupArchive.manifestJson(
            exportedAt = 1_700_000_000_000L,
            appVersion = "0.1.0",
            schemaVersion = null,
            backendIncluded = false,
        )
        val read = BackupArchive.read(BackupArchive.build(manifest, null, phone.toString()))
        read as BackupArchive.ReadResult.Read
        assertNull(read.backend)
        assertNull(read.manifest.schemaVersion)
        assertFalse(read.manifest.backendIncluded)
    }

    @Test
    fun `a newer manifest format is refused`() {
        val manifest = BackupArchive.manifestJson(1L, "9.0.0", 6, true).put("formatVersion", 2)
        val read = BackupArchive.read(BackupArchive.build(manifest, backend.toString(), phone.toString()))
        assertTrue(read is BackupArchive.ReadResult.NewerFormat)
        assertEquals(2, (read as BackupArchive.ReadResult.NewerFormat).formatVersion)
    }

    @Test
    fun `a zip without a manifest is refused`() {
        val bytes = zipOf(mapOf(BackupArchive.PHONE_ENTRY to phone.toString()))
        assertTrue(BackupArchive.read(bytes) is BackupArchive.ReadResult.MissingManifest)
    }

    @Test
    fun `a truncated entry is refused and named`() {
        val manifest = BackupArchive.manifestJson(1L, "0.1.0", 6, true)
        val backendBroken = zipOf(
            mapOf(
                BackupArchive.MANIFEST_ENTRY to manifest.toString(),
                BackupArchive.BACKEND_ENTRY to """{"conversations": [""",
                BackupArchive.PHONE_ENTRY to phone.toString(),
            ),
        )
        val read = BackupArchive.read(backendBroken)
        assertTrue(read is BackupArchive.ReadResult.Broken)
        assertEquals(
            BackupArchive.BACKEND_ENTRY,
            (read as BackupArchive.ReadResult.Broken).entry,
        )

        val phoneMissing = zipOf(
            mapOf(
                BackupArchive.MANIFEST_ENTRY to manifest.toString(),
                BackupArchive.BACKEND_ENTRY to backend.toString(),
            ),
        )
        assertTrue(BackupArchive.read(phoneMissing) is BackupArchive.ReadResult.Broken)
    }

    @Test
    fun `the suggested file name is dated`() {
        val name = BackupArchive.fileName(1_700_000_000_000L)
        assertTrue(name.matches(Regex("""jude-backup-\d{8}-\d{4}\.zip""")))
    }

    private fun zipOf(entries: Map<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, body) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
