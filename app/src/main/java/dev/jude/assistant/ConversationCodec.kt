package dev.jude.assistant

import dev.jude.contracts.Card
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.ConversationsResponse
import dev.jude.contracts.SnapshotLimits
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * Storage shape and size caps for local transcripts, encoded with [LocalJson].
 *
 * A conversation is one JSON object with the same shape the backend expects on
 * `PUT /conversations/:id`: `{id, title, updatedAt, messages[]}`. The store keeps one such object
 * per preference key (`conv_<id>`) instead of one array holding every transcript. Chips and
 * attachments stay flat because that is the shape the backend sanitizer reads.
 */
internal object ConversationCodec {

    /** Bumped when a stored conversation changes shape; see `ConversationStore`. */
    const val SCHEMA_VERSION = 2

    const val INITIAL_TITLE = "New conversation"
    const val MAX_CONVERSATIONS = 50
    const val MAX_MESSAGES = SnapshotLimits.MAX_MESSAGES
    const val MAX_TITLE_CHARS = SnapshotLimits.PHONE_TITLE_CHARS

    /** Legacy key: one JSON array with every conversation, split on first read. */
    const val KEY_LEGACY = "conversations"
    const val KEY_ACTIVE = "active_id"
    const val KEY_PREFIX = "conv_"

    fun conversationKey(id: String): String = KEY_PREFIX + id

    fun isConversationKey(key: String): Boolean =
        key.startsWith(KEY_PREFIX) && key.length > KEY_PREFIX.length

    /**
     * Serializes one conversation. The message cap is applied here so no write can exceed it.
     * [includeQueued] is false for a backend push: a waiting, failed, or cancelled turn is not part
     * of the shared history until it actually went through.
     */
    fun encode(conversation: Conversation, includeQueued: Boolean = true): String {
        val visible = conversation.messages
            .filter { includeQueued || it.delivery == null }
            .takeLast(MAX_MESSAGES)
            .map(::toStored)
        return LocalJson.encode(
            StoredConversation.serializer(),
            toStored(conversation).copy(messages = visible),
        )
    }

    /** Parses one per-conversation value; malformed JSON or a missing id yields null. */
    fun decode(raw: String?): Conversation? {
        val stored = LocalJson.decodeOrNull(raw, StoredConversation.serializer()) ?: return null
        if (stored.id.isBlank()) return null
        return toModel(stored)
    }

    /** Parses the legacy `conversations` array. Malformed JSON is an empty history. */
    fun parseLegacy(raw: String?): List<Conversation> {
        if (raw.isNullOrBlank()) return emptyList()
        val stored = LocalJson.decode(
            raw,
            ListSerializer(StoredConversation.serializer()),
            emptyList(),
        )
        return stored.filter { it.id.isNotBlank() }.map(::toModel)
    }

    /**
     * Parses the backend's `{ conversations: [...] }` response. Session-only entries without a
     * usable timestamp are skipped.
     */
    fun decodeRemote(raw: String?): List<Conversation> {
        val response = LocalJson.decodeOrNull(raw, ConversationsResponse.serializer()) ?: return emptyList()
        return response.conversations.mapNotNull { remote ->
            if (remote.updatedAt <= 0L) return@mapNotNull null
            Conversation(
                id = remote.id,
                title = remote.title?.takeIf { it.isNotBlank() } ?: INITIAL_TITLE,
                updatedAt = remote.updatedAt,
                messages = remote.messages.takeLast(MAX_MESSAGES).map(::toModel),
                costUsd = remote.costUsd,
                inputTokens = remote.inputTokens,
                outputTokens = remote.outputTokens,
                cachedInputTokens = remote.cachedInputTokens,
            )
        }
    }

    /** Per-conversation preference values plus the active id, produced by the legacy split. */
    data class LegacySplit(
        val conversations: Map<String, String>,
        val activeId: String?,
    )

    /**
     * Splits the legacy whole-store array into one encoded value per conversation. A missing or
     * malformed legacy value yields an empty split, which makes a repeated migration a no-op.
     */
    fun splitLegacy(raw: String?, storedActiveId: String?): LegacySplit {
        val conversations = parseLegacy(raw)
        val activeId = storedActiveId?.takeIf { candidate ->
            conversations.any { it.id == candidate }
        } ?: conversations.firstOrNull()?.id
        return LegacySplit(
            conversations = conversations.associate { conversationKey(it.id) to encode(it) },
            activeId = activeId,
        )
    }

    /**
     * Plans the one-shot legacy migration from a preference snapshot: null when the legacy key is
     * already gone (the idempotent case), otherwise the values to write and the active id to keep.
     */
    fun planLegacyMigration(entries: Map<String, String?>): LegacySplit? {
        if (!entries.containsKey(KEY_LEGACY)) return null
        return splitLegacy(entries[KEY_LEGACY], entries[KEY_ACTIVE])
    }

    /** Local first-message title: one line, at most [MAX_TITLE_CHARS] characters plus an ellipsis. */
    fun titleFor(text: String): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.isEmpty()) return INITIAL_TITLE
        if (collapsed.length <= MAX_TITLE_CHARS) return collapsed
        return collapsed.take(MAX_TITLE_CHARS).trimEnd() + "…"
    }

    // ------------------------------------------------------------------ mapping

    private fun toStored(conversation: Conversation): StoredConversation = StoredConversation(
        id = conversation.id,
        title = conversation.title,
        updatedAt = conversation.updatedAt,
        messages = conversation.messages.takeLast(MAX_MESSAGES).map(::toStored),
        costUsd = conversation.costUsd,
        inputTokens = conversation.inputTokens,
        outputTokens = conversation.outputTokens,
        cachedInputTokens = conversation.cachedInputTokens,
    )

    private fun toModel(stored: StoredConversation): Conversation = Conversation(
        id = stored.id,
        title = stored.title.ifBlank { INITIAL_TITLE },
        updatedAt = stored.updatedAt,
        messages = stored.messages.takeLast(MAX_MESSAGES).mapNotNull(::toModel),
        costUsd = stored.costUsd.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
        inputTokens = stored.inputTokens.coerceAtLeast(0L),
        outputTokens = stored.outputTokens.coerceAtLeast(0L),
        cachedInputTokens = stored.cachedInputTokens.coerceAtLeast(0L),
    )

    private fun toStored(message: StoredMessage): StoredTurn = StoredTurn(
        fromUser = message.fromUser,
        text = message.text,
        requestId = message.requestId?.takeIf { it.isNotBlank() },
        delivery = message.delivery?.name,
        deliveryError = message.deliveryError?.takeIf { it.isNotBlank() },
        attachment = message.attachment?.name?.takeIf { it.isNotBlank() },
        attachmentMime = message.attachment?.mime?.takeIf { it.isNotBlank() },
        attachmentSize = message.attachment?.size ?: 0L,
        attachmentId = message.attachment?.id?.takeIf { it.isNotBlank() },
        chip = message.chip?.let(::toStored),
        card = message.card?.sanitized(),
        usage = message.usage?.takeUnless { it.isEmpty() }?.let {
            StoredUsage(it.costUsd, it.inputTokens, it.outputTokens, it.cachedInputTokens)
        },
    )

    private fun toModel(turn: StoredTurn): StoredMessage? {
        val attachment = turn.attachment?.takeIf { it.isNotBlank() }?.let { name ->
            AttachmentMeta(
                name = name,
                mime = turn.attachmentMime?.takeIf { it.isNotBlank() },
                size = turn.attachmentSize,
                id = turn.attachmentId?.takeIf { it.isNotBlank() },
            )
        }
        val chip = turn.chip?.toModel()
        val card = turn.card?.sanitized()
        if (chip == null && card == null && turn.text.isEmpty() && attachment == null) return null
        return StoredMessage(
            fromUser = turn.fromUser,
            text = turn.text,
            attachment = attachment,
            chip = chip,
            usage = turn.usage?.toModel(),
            delivery = MessageDelivery.entries.firstOrNull { it.name == turn.delivery },
            deliveryError = turn.deliveryError?.takeIf { it.isNotBlank() },
            requestId = turn.requestId?.takeIf { it.isNotBlank() },
            card = card,
        )
    }

    private fun toStored(chip: StoredChip): StoredChipJson = StoredChipJson(
        text = chip.text,
        ok = chip.ok,
        conversationId = chip.conversationId?.takeIf { it.isNotBlank() },
        kind = chip.detail?.kind.orEmpty(),
        summary = chip.detail?.summary.orEmpty(),
        fields = chip.detail?.fields.orEmpty().map { DetailFactJson(it.label, it.value) },
        note = chip.detail?.note.orEmpty(),
    )

    /** A card is kept only when it has a kind and at least one row, so junk never draws. */
    private fun toModel(message: ChatMessage): StoredMessage = StoredMessage(
        fromUser = message.fromUser,
        text = message.text,
        attachment = message.attachment?.takeIf { it.isNotBlank() }?.let { name ->
            AttachmentMeta(
                name = name,
                mime = message.attachmentMime?.takeIf { it.isNotBlank() },
                size = message.attachmentSize ?: 0L,
                id = message.attachmentId?.takeIf { it.isNotBlank() },
            )
        },
        chip = message.chip?.let { chip ->
            StoredChip(
                text = chip.text,
                ok = chip.ok,
                detail = ActionDetail(
                    kind = chip.kind,
                    summary = chip.summary.ifBlank { chip.detail.orEmpty() },
                    fields = chip.fields.map { DetailFact(it.label, it.value) },
                    note = chip.note,
                ).takeUnless { it.isEmpty() },
                conversationId = chip.conversationId,
            )
        },
        usage = message.usage?.let {
            TurnUsage(it.costUsd, it.inputTokens, it.outputTokens, it.cachedInputTokens)
        }?.takeUnless { it.isEmpty() },
        card = message.card?.sanitized(),
    )

    private fun StoredChipJson.toModel(): StoredChip? {
        val text = text.trim()
        if (text.isEmpty()) return null
        val fields = fields.map { DetailFact(it.label.trim(), it.value.trim()) }
            .filter { it.label.isNotEmpty() && it.value.isNotEmpty() }
        val detail = ActionDetail(
            kind = kind.trim(),
            // Older transcripts kept the whole detail in one paragraph.
            summary = summary.trim().ifBlank { detail?.trim().orEmpty() },
            fields = fields,
            note = note.trim(),
        ).takeUnless { it.isEmpty() }
        return StoredChip(text, ok, detail, conversationId?.takeIf { it.isNotBlank() })
    }

    private fun StoredUsage.toModel(): TurnUsage =
        TurnUsage(costUsd, inputTokens, outputTokens, cachedInputTokens)
            .takeUnless { it.isEmpty() } ?: TurnUsage()

    /** A card is kept only when it has a kind and at least one row, so junk never draws. */
    private fun Card.sanitized(): Card? {
        val kind = kind.trim()
        if (kind.isEmpty()) return null
        val rows = items
            .map {
                it.copy(
                    title = it.title.trim(),
                    detail = it.detail.trim(),
                    meta = it.meta.trim(),
                    startsAt = it.startsAt.coerceAtLeast(0L),
                    endsAt = it.endsAt.coerceAtLeast(0L),
                )
            }
            .filter { it.title.isNotEmpty() || it.detail.isNotEmpty() || it.meta.isNotEmpty() }
        if (rows.isEmpty()) return null
        return copy(
            kind = kind,
            title = title.trim(),
            items = rows,
            note = note.trim(),
            refId = refId.coerceAtLeast(0L),
        )
    }

    // ------------------------------------------------------------------ stored shape

    @Serializable
    private data class StoredConversation(
        val id: String = "",
        val title: String = INITIAL_TITLE,
        val updatedAt: Long = 0L,
        val messages: List<StoredTurn> = emptyList(),
        val costUsd: Double = 0.0,
        val inputTokens: Long = 0L,
        val outputTokens: Long = 0L,
        val cachedInputTokens: Long = 0L,
    )

    @Serializable
    private data class StoredTurn(
        val fromUser: Boolean = false,
        val text: String = "",
        val requestId: String? = null,
        val delivery: String? = null,
        val deliveryError: String? = null,
        val attachment: String? = null,
        val attachmentMime: String? = null,
        val attachmentSize: Long = 0L,
        val attachmentId: String? = null,
        val chip: StoredChipJson? = null,
        val card: Card? = null,
        val usage: StoredUsage? = null,
    )

    @Serializable
    private data class StoredChipJson(
        val text: String = "",
        val ok: Boolean = false,
        val conversationId: String? = null,
        val kind: String = "",
        val summary: String = "",
        val fields: List<DetailFactJson> = emptyList(),
        val note: String = "",
        /** Pre-structured transcripts kept the whole detail as one paragraph. */
        val detail: String? = null,
    )

    @Serializable
    private data class DetailFactJson(val label: String = "", val value: String = "")

    @Serializable
    private data class StoredUsage(
        val costUsd: Double = 0.0,
        val inputTokens: Long = 0L,
        val outputTokens: Long = 0L,
        val cachedInputTokens: Long = 0L,
    )
}
