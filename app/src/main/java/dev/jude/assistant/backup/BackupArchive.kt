package dev.jude.assistant.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONException
import org.json.JSONObject

/**
 * The zip itself: `manifest.json`, `backend.json`, and `phone.json`. Pure JVM code so the archive
 * round trip and the version gate are unit-tested without a device.
 */
object BackupArchive {

    /** Newer archives are refused instead of half-applied. */
    const val FORMAT_VERSION = 1

    const val MANIFEST_ENTRY = "manifest.json"
    const val BACKEND_ENTRY = "backend.json"
    const val PHONE_ENTRY = "phone.json"

    const val MIME = "application/zip"

    /** `jude-backup-20261130-0715.zip` in the phone's own zone. */
    fun fileName(at: Long = System.currentTimeMillis()): String =
        "jude-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(at)) + ".zip"

    fun manifestJson(
        exportedAt: Long,
        appVersion: String,
        schemaVersion: Int?,
        backendIncluded: Boolean,
    ): JSONObject = JSONObject()
        .put("formatVersion", FORMAT_VERSION)
        .put("exportedAt", exportedAt)
        .put("appVersion", appVersion)
        .apply {
            if (schemaVersion != null) put("schemaVersion", schemaVersion)
            put("backendIncluded", backendIncluded)
        }

    fun build(manifest: JSONObject, backendJson: String?, phoneJson: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_ENTRY))
            zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            if (backendJson != null) {
                zip.putNextEntry(ZipEntry(BACKEND_ENTRY))
                zip.write(backendJson.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(PHONE_ENTRY))
            zip.write(phoneJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }

    sealed interface ReadResult {
        data class Read(
            val manifest: BackupManifest,
            val backend: JSONObject?,
            val phone: JSONObject,
        ) : ReadResult

        data object MissingManifest : ReadResult

        /** A newer app wrote this file; the message names the format it used. */
        data class NewerFormat(val formatVersion: Int) : ReadResult

        /** Missing or unreadable JSON inside an otherwise valid zip. */
        data class Broken(val entry: String, val parseError: Boolean = false) : ReadResult
    }

    fun read(bytes: ByteArray): ReadResult {
        val entries = mutableMapOf<String, String>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) {
                        entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                    }
                    zip.closeEntry()
                }
            }
        } catch (_: IOException) {
            return ReadResult.Broken(MANIFEST_ENTRY)
        }

        val manifestRaw = entries[MANIFEST_ENTRY] ?: return ReadResult.MissingManifest
        val manifest = parseObject(manifestRaw)
            ?: return ReadResult.Broken(MANIFEST_ENTRY, parseError = true)
        val version = manifest.optInt("formatVersion", -1)
        if (!manifest.has("formatVersion") || version <= 0) return ReadResult.Broken(MANIFEST_ENTRY)
        if (version > FORMAT_VERSION) return ReadResult.NewerFormat(version)

        val backendRaw = entries[BACKEND_ENTRY]
        val backend = backendRaw?.let { parseObject(it) }
        if (backendRaw != null && backend == null) {
            return ReadResult.Broken(BACKEND_ENTRY, parseError = true)
        }
        val phoneRaw = entries[PHONE_ENTRY]
        val phone = phoneRaw?.let { parseObject(it) }
        if (phone == null) return ReadResult.Broken(PHONE_ENTRY, parseError = phoneRaw != null)

        return ReadResult.Read(
            manifest = BackupManifest(
                formatVersion = version,
                exportedAt = manifest.optLong("exportedAt", 0L),
                appVersion = manifest.optString("appVersion"),
                schemaVersion = if (manifest.has("schemaVersion") && !manifest.isNull("schemaVersion")) {
                    manifest.optInt("schemaVersion")
                } else {
                    null
                },
                backendIncluded = manifest.optBoolean(
                    "backendIncluded",
                    backend != null,
                ),
            ),
            backend = backend,
            phone = phone,
        )
    }

    /** Null when the entry is not a JSON object; the caller maps that to a parse failure. */
    private fun parseObject(raw: String): JSONObject? = try {
        JSONObject(raw)
    } catch (_: JSONException) {
        null
    }

    /** How many of each kind a preview should show; absent keys read as zero. */
    data class Counts(
        val conversations: Int = 0,
        val memories: Int = 0,
        val suggestions: Int = 0,
        val notes: Int = 0,
        val lists: Int = 0,
        val listItems: Int = 0,
        val reminders: Int = 0,
        val briefings: Int = 0,
        val automations: Int = 0,
        val drafts: Int = 0,
    ) {
        val total: Int
            get() = conversations + memories + suggestions + notes + lists + listItems +
                reminders + briefings + automations + drafts
    }

    fun counts(backend: JSONObject?, phone: JSONObject?): Counts {
        val lists = backend?.optJSONArray("lists")
        var listItems = 0
        if (lists != null) {
            for (index in 0 until lists.length()) {
                listItems += lists.optJSONObject(index)?.optJSONArray("items")?.length() ?: 0
            }
        }
        val prefs = phone?.optJSONObject("prefs")
        return Counts(
            conversations = backend?.optJSONArray("conversations")?.length() ?: 0,
            memories = backend?.optJSONArray("memories")?.length() ?: 0,
            suggestions = backend?.optJSONArray("suggestions")?.length() ?: 0,
            notes = backend?.optJSONArray("notes")?.length() ?: 0,
            lists = lists?.length() ?: 0,
            listItems = listItems,
            reminders = arrayLength(prefs?.optJSONObject("jude_reminders")?.optString("reminders")),
            briefings = arrayLength(prefs?.optJSONObject("jude_briefings")?.optString("briefings")),
            automations = arrayLength(prefs?.optJSONObject("jude_automations")?.optString("automations")),
            drafts = prefs?.optJSONObject("jude_drafts")?.length() ?: 0,
        )
    }

    private fun arrayLength(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        return try {
            org.json.JSONArray(raw).length()
        } catch (broken: Exception) {
            0
        }
    }
}

/** Parsed `manifest.json`; only the fields the phone shows or gates on. */
data class BackupManifest(
    val formatVersion: Int,
    val exportedAt: Long,
    val appVersion: String,
    val schemaVersion: Int?,
    val backendIncluded: Boolean,
)
