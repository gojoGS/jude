package dev.jude.server

import dev.jude.contracts.ChatMessage
import dev.jude.contracts.ConversationSnapshot
import kotlinx.serialization.json.JsonObject

private const val MAX_MESSAGES = 200
private const val MAX_MESSAGE_CHARS = 20_000
private const val MAX_TITLE_CHARS = 200
private const val MAX_CHIP_CHARS = 400
private const val MAX_CONVERSATION_ID_CHARS = 128

/**
 * Mirrors the phone's own caps, so a pull can never restore more than the app itself keeps. Unknown
 * fields are already ignored by the serializer; this bounds size and drops empty messages.
 */
fun normalizeSnapshot(raw: ConversationSnapshot): Database.Snapshot {
    require(raw.updatedAt > 0) { "updatedAt required" }
    val title = raw.title.take(MAX_TITLE_CHARS).trim().ifEmpty { "New conversation" }
    val messages = raw.messages
        .takeLast(MAX_MESSAGES)
        .mapNotNull(::sanitizeMessage)
    return Database.Snapshot(title, raw.updatedAt, messages)
}

fun validConversationId(id: String): Boolean =
    id.isNotBlank() && id.length <= MAX_CONVERSATION_ID_CHARS

private fun sanitizeMessage(raw: ChatMessage): ChatMessage? {
    val text = raw.text.take(MAX_MESSAGE_CHARS)
    val name = raw.attachment?.trim()?.take(120).orEmpty()
    val chip = raw.chip?.let { candidate ->
        val chipText = candidate.text.take(MAX_CHIP_CHARS).trim()
        if (chipText.isEmpty()) null else candidate.copy(text = chipText, detail = candidate.detail?.take(MAX_CHIP_CHARS))
    }
    if (text.isBlank() && name.isEmpty() && chip == null) return null

    return ChatMessage(
        fromUser = raw.fromUser,
        text = text,
        attachment = name.ifEmpty { null },
        attachmentMime = raw.attachmentMime?.take(120),
        attachmentSize = raw.attachmentSize?.takeIf { it > 0 },
        attachmentId = raw.attachmentId?.takeIf { ATTACHMENT_ID.matches(it) },
        chip = chip,
    )
}

private val ATTACHMENT_ID = Regex("^[a-f0-9]{64}$")

/** Accepts both `{"conversation": {...}}` and a bare snapshot. */
fun snapshotFrom(body: JsonObject): ConversationSnapshot {
    val source = (body["conversation"] as? JsonObject) ?: body
    return dev.jude.contracts.JudeJson.decodeFromString(ConversationSnapshot.serializer(), source.toString())
}
