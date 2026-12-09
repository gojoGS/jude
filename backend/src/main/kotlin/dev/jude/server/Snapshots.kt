package dev.jude.server

import dev.jude.contracts.ChatMessage
import dev.jude.contracts.ConfirmLimits
import dev.jude.contracts.ConversationSnapshot
import dev.jude.contracts.SnapshotLimits
import kotlinx.serialization.json.JsonObject

private const val MAX_CHIP_CHARS = 400
private const val MAX_CONVERSATION_ID_CHARS = 128

/**
 * The backend owns transcript depth.
 *
 * Every write path — a snapshot push and a backup restore — passes through here, so what is stored
 * is already trimmed to [SnapshotLimits.MAX_MESSAGES]. The phone does not apply that rule itself:
 * it keeps what it stores and mirrors whatever a pull returns.
 *
 * Unknown fields are already ignored by the serializer; this bounds size and drops empty messages.
 */
fun normalizeSnapshot(raw: ConversationSnapshot): Database.Snapshot {
    require(raw.updatedAt > 0) { "updatedAt required" }
    val title = raw.title.take(SnapshotLimits.BACKEND_TITLE_CHARS).trim().ifEmpty { "New conversation" }
    val messages = raw.messages
        .takeLast(SnapshotLimits.MAX_MESSAGES)
        .mapNotNull(::sanitizeMessage)
    return Database.Snapshot(title, raw.updatedAt, messages)
}

fun validConversationId(id: String): Boolean =
    id.isNotBlank() && id.length <= MAX_CONVERSATION_ID_CHARS

private fun sanitizeMessage(raw: ChatMessage): ChatMessage? {
    val text = raw.text.take(SnapshotLimits.MAX_MESSAGE_CHARS)
    val name = raw.attachment?.trim()?.take(120).orEmpty()
    val chip = raw.chip?.let { candidate ->
        val chipText = candidate.text.take(MAX_CHIP_CHARS).trim()
        if (chipText.isEmpty()) {
            null
        } else {
            candidate.copy(
                text = chipText,
                detail = candidate.detail?.take(MAX_CHIP_CHARS)?.trim()?.ifEmpty { null },
                kind = candidate.kind.take(ConfirmLimits.KIND_MAX).trim(),
                summary = candidate.summary.take(ConfirmLimits.MESSAGE_MAX).trim(),
                fields = candidate.fields.take(ConfirmLimits.FIELDS_MAX).mapNotNull { field ->
                    val label = field.label.take(ConfirmLimits.FIELD_LABEL_MAX).trim()
                    val value = field.value.take(ConfirmLimits.FIELD_VALUE_MAX).trim()
                    if (label.isEmpty() || value.isEmpty()) null else field.copy(label = label, value = value)
                },
                note = candidate.note.take(ConfirmLimits.NOTE_MAX).trim(),
                conversationId = candidate.conversationId
                    ?.take(MAX_CONVERSATION_ID_CHARS)
                    ?.trim()
                    ?.ifEmpty { null },
            )
        }
    }
    if (text.isBlank() && name.isEmpty() && chip == null) return null

    return ChatMessage(
        fromUser = raw.fromUser,
        text = text,
        requestId = raw.requestId?.take(MAX_CONVERSATION_ID_CHARS)?.trim()?.ifEmpty { null },
        attachment = name.ifEmpty { null },
        attachmentMime = raw.attachmentMime?.take(120),
        attachmentSize = raw.attachmentSize?.takeIf { it > 0 },
        attachmentId = raw.attachmentId?.takeIf { ATTACHMENT_ID.matches(it) },
        chip = chip,
        usage = raw.usage?.let { usage ->
            dev.jude.contracts.UsageStats(
                costUsd = usage.costUsd.coerceAtLeast(0.0),
                inputTokens = usage.inputTokens.coerceAtLeast(0),
                outputTokens = usage.outputTokens.coerceAtLeast(0),
                cachedInputTokens = usage.cachedInputTokens.coerceAtLeast(0),
            ).takeUnless { it.isEmpty() }
        },
    )
}

private val ATTACHMENT_ID = Regex("^[a-f0-9]{64}$")

/** Accepts both `{"conversation": {...}}` and a bare snapshot. */
fun snapshotFrom(body: JsonObject): ConversationSnapshot {
    val source = (body["conversation"] as? JsonObject) ?: body
    return dev.jude.contracts.JudeJson.decodeFromString(ConversationSnapshot.serializer(), source.toString())
}
