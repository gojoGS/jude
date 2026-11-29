package dev.jude.server

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Human summaries for Google Workspace writes. These end up in the phone's action history, which
 * is user-facing and has 50 short rows, so each line names the object and the change and never
 * dumps a raw payload.
 */
internal object GoogleWrites {

    private const val PREFIX = "google-workspace_"

    /** Read-only tools never reach the history; anything else under the server is a write. */
    private val READS = listOf(
        "search_",
        "get_",
        "list_",
        "query_",
        "find_",
        "export_",
        "read_",
        "check_",
        "download_",
    )

    fun isWrite(name: String): Boolean {
        if (!name.startsWith(PREFIX)) return false
        val short = name.removePrefix(PREFIX)
        return READS.none { short.startsWith(it) }
    }

    fun summary(name: String, input: JsonObject?, ok: Boolean): String {
        val short = name.removePrefix(PREFIX)
        val detail = when (short) {
            "send_gmail_message", "reply", "reply_all", "forward" -> {
                val to = input.text("to").ifEmpty { input.text("recipient") }
                val subject = input.text("subject")
                listOf(to, subject.takeIf { it.isNotEmpty() })
                    .filter { !it.isNullOrEmpty() }
                    .joinToString(" — ")
                    .ifEmpty { "email" }
                    .let { "Email $it" }
            }

            "modify_gmail_message_labels", "batch_modify_gmail_message_labels" -> {
                val added = input.labels("add_label_ids")
                val removed = input.labels("remove_label_ids")
                val changes = buildList {
                    if (added.isNotEmpty()) add("+" + added.joinToString(","))
                    if (removed.isNotEmpty()) add("-" + removed.joinToString(","))
                }.joinToString(" ")
                val what = if (changes.isEmpty()) "labels" else changes
                "Mail $what"
            }

            "manage_event" -> {
                val title = input.text("summary").ifEmpty { input.text("event_id") }
                "Calendar ${title.ifEmpty { "event" }}"
            }

            "create_doc" -> "Document ${input.text("title")}".trim()

            "create_drive_file", "create_drive_folder" -> {
                val title = input.text("file_name").ifEmpty { input.text("folder_name") }
                "Drive ${title.ifEmpty { "file" }}"
            }

            else -> short.replace('_', ' ')
        }
        return if (ok) detail else "Failed: $detail"
    }

    private fun JsonObject?.text(key: String): String =
        ((this?.get(key) as? JsonPrimitive)?.contentOrNull ?: "").trim().take(80)

    private fun JsonObject?.labels(key: String): List<String> =
        ((this?.get(key) as? JsonArray) ?: JsonArray(emptyList()))
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(40) }
            .take(8)
}
