package dev.jude.assistant

import dev.jude.contracts.SnapshotLimits
import org.json.JSONArray
import org.json.JSONObject



/**
 * Storage shape and size caps for local transcripts. Pure string-in/string-out so the unit tests
 * can pin round-trips and the legacy split without an Android context.
 *
 * A conversation is one JSON object with the same shape the backend expects on
 * `PUT /conversations/:id`: `{id, title, updatedAt, messages[]}`. The store keeps one such object
 * per preference key (`conv_<id>`) instead of one array holding every transcript.
 */
internal object ConversationCodec {

    const val INITIAL_TITLE = "New conversation"
    const val MAX_CONVERSATIONS = 50
    /** Mirrors `dev.jude.contracts.SnapshotLimits`; pinned by `ContractLinkTest`. */
    const val MAX_MESSAGES = SnapshotLimits.MAX_MESSAGES
    const val MAX_TITLE_CHARS = SnapshotLimits.PHONE_TITLE_CHARS

    /** Legacy key: one JSON array with every conversation, split on first read. */
    const val KEY_LEGACY = "conversations"
    const val KEY_ACTIVE = "active_id"
    const val KEY_PREFIX = "conv_"

    fun conversationKey(id: String): String = KEY_PREFIX + id

    fun isConversationKey(key: String): Boolean =
        key.startsWith(KEY_PREFIX) && key.length > KEY_PREFIX.length

    /** Serializes one conversation. The message cap is applied here so no write can exceed it. */
    fun encode(conversation: Conversation, includeQueued: Boolean = true): String =
        toJson(conversation, includeQueued).toString()

    /** Parses one per-conversation value; malformed JSON or a missing id yields null. */
    fun decode(raw: String?): Conversation? {
        if (raw.isNullOrBlank()) return null
        return try {
            parseObject(JSONObject(raw))
        } catch (e: Exception) {
            null
        }
    }

    /** Parses the legacy `conversations` array. Malformed JSON is an empty history. */
    fun parseLegacy(raw: String?): List<Conversation> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    parseObject(item)?.let { add(it) }
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Parses the backend's `{ conversations: [...] }` response. Session-only entries without a
     * usable timestamp are skipped.
     */
    fun decodeRemote(raw: String?): List<Conversation> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONObject(raw).optJSONArray("conversations") ?: return emptyList()
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val conversation = parseObject(item) ?: continue
                    if (conversation.updatedAt <= 0L) continue
                    add(conversation)
                }
            }
        } catch (e: Exception) {
            emptyList()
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

    // ------------------------------------------------------------------ json

    /**
     * [includeQueued] is false for a backend push: a waiting, failed, or cancelled turn is not part
     * of the shared history until it actually went through.
     */
    private fun toJson(conversation: Conversation, includeQueued: Boolean = true): JSONObject {
        val messages = JSONArray()
        val visible = conversation.messages.takeLast(MAX_MESSAGES)
            .filter { includeQueued || it.delivery == null }
        for (message in visible) {
            messages.put(
                JSONObject()
                    .put("fromUser", message.fromUser)
                    .put("text", message.text)
                    .apply {
                        message.requestId?.takeIf { it.isNotBlank() }?.let {
                            put("requestId", it)
                        }
                        message.delivery?.let { put("delivery", it.name) }
                        message.deliveryError?.takeIf { it.isNotBlank() }?.let {
                            put("deliveryError", it)
                        }
                        message.attachment?.let { attachment ->
                            put("attachment", attachment.name)
                            attachment.mime?.takeIf { it.isNotBlank() }?.let {
                                put("attachmentMime", it)
                            }
                            if (attachment.size > 0L) put("attachmentSize", attachment.size)
                            attachment.id?.takeIf { it.isNotBlank() }?.let {
                                put("attachmentId", it)
                            }
                        }
                        message.chip?.let { chip ->
                            put(
                                "chip",
                                JSONObject()
                                    .put("text", chip.text)
                                    .put("ok", chip.ok)
                                    .apply {
                                        chip.conversationId?.takeIf { it.isNotBlank() }?.let {
                                            put("conversationId", it)
                                        }
                                        putDetail(chip.detail)
                                    },
                            )
                        }
                        message.card?.let { card -> put("card", cardJson(card)) }
                        message.usage?.takeUnless { it.isEmpty() }?.let { usage ->
                            put("usage", usage.toJson())
                        }
                    },
            )
        }
        return JSONObject()
            .put("id", conversation.id)
            .put("title", conversation.title)
            .put("updatedAt", conversation.updatedAt)
            .put("messages", messages)
            .apply {
                if (conversation.costUsd > 0.0) put("costUsd", conversation.costUsd)
                if (conversation.inputTokens > 0) put("inputTokens", conversation.inputTokens)
                if (conversation.outputTokens > 0) put("outputTokens", conversation.outputTokens)
                if (conversation.cachedInputTokens > 0) {
                    put("cachedInputTokens", conversation.cachedInputTokens)
                }
            }
    }

    private fun TurnUsage.toJson(): JSONObject = JSONObject()
        .put("costUsd", costUsd)
        .put("inputTokens", inputTokens)
        .put("outputTokens", outputTokens)
        .put("cachedInputTokens", cachedInputTokens)

    private fun JSONObject.putDetail(detail: ActionDetail?) {
        if (detail == null) return
        if (detail.kind.isNotBlank()) put("kind", detail.kind)
        if (detail.summary.isNotBlank()) put("summary", detail.summary)
        if (detail.fields.isNotEmpty()) {
            put(
                "fields",
                JSONArray(
                    detail.fields.map {
                        JSONObject().put("label", it.label).put("value", it.value)
                    },
                ),
            )
        }
        if (detail.note.isNotBlank()) put("note", detail.note)
    }

    private fun parseObject(item: JSONObject): Conversation? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        return Conversation(
            id = id,
            title = item.optString("title").ifBlank { INITIAL_TITLE },
            updatedAt = item.optLong("updatedAt", 0L),
            messages = parseMessages(item.optJSONArray("messages")).takeLast(MAX_MESSAGES),
            costUsd = item.optDouble("costUsd", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
            inputTokens = item.optLong("inputTokens", 0L).coerceAtLeast(0L),
            outputTokens = item.optLong("outputTokens", 0L).coerceAtLeast(0L),
            cachedInputTokens = item.optLong("cachedInputTokens", 0L).coerceAtLeast(0L),
        )
    }

    private fun parseMessages(array: JSONArray?): List<StoredMessage> {
        if (array == null) return emptyList()
        return try {
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val text = item.optString("text")
                    val attachment = item.optString("attachment")
                        .takeIf { it.isNotBlank() }
                        ?.let { name ->
                            AttachmentMeta(
                                name = name,
                                mime = item.optString("attachmentMime")
                                    .takeIf { it.isNotBlank() },
                                size = item.optLong("attachmentSize", 0L),
                                id = item.optString("attachmentId")
                                    .takeIf { it.isNotBlank() },
                            )
                        }
                    val chip = parseChip(item.optJSONObject("chip"))
                    val card = parseCard(item.optJSONObject("card"))
                    val usage = parseUsage(item.optJSONObject("usage"))
                    val delivery = MessageDelivery.entries
                        .firstOrNull { it.name == item.optString("delivery") }
                    if (chip == null && card == null && text.isEmpty() && attachment == null) continue
                    add(
                        StoredMessage(
                            fromUser = item.optBoolean("fromUser", false),
                            text = text,
                            attachment = attachment,
                            chip = chip,
                            usage = usage,
                            delivery = delivery,
                            deliveryError = item.optString("deliveryError")
                                .takeIf { it.isNotBlank() },
                            requestId = item.optString("requestId")
                                .takeIf { it.isNotBlank() },
                            card = card,
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseUsage(item: JSONObject?): TurnUsage? {
        if (item == null) return null
        val usage = TurnUsage(
            costUsd = item.optDouble("costUsd", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
            inputTokens = item.optLong("inputTokens", 0L).coerceAtLeast(0L),
            outputTokens = item.optLong("outputTokens", 0L).coerceAtLeast(0L),
            cachedInputTokens = item.optLong("cachedInputTokens", 0L).coerceAtLeast(0L),
        )
        return usage.takeUnless { it.isEmpty() }
    }

    private fun parseChip(item: JSONObject?): StoredChip? {
        if (item == null) return null
        val text = item.optString("text").trim()
        if (text.isEmpty()) return null
        return StoredChip(
            text,
            item.optBoolean("ok", false),
            parseDetail(item),
            item.optString("conversationId").takeIf { it.isNotBlank() },
        )
    }

    /** A card is kept only when it has a kind and at least one row, so junk never draws. */
    internal fun parseCard(item: JSONObject?): TranscriptCard? {
        if (item == null) return null
        val kind = item.optString("kind").trim()
        if (kind.isEmpty()) return null
        val rows = item.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val title = row.optString("title").trim()
                val detail = row.optString("detail").trim()
                val meta = row.optString("meta").trim()
                if (title.isEmpty() && detail.isEmpty() && meta.isEmpty()) continue
                add(
                    TranscriptCardItem(
                        title = title,
                        detail = detail,
                        meta = meta,
                        done = row.optBoolean("done", false),
                        startsAt = row.optLong("startsAt", 0L).coerceAtLeast(0L),
                        endsAt = row.optLong("endsAt", 0L).coerceAtLeast(0L),
                    ),
                )
            }
        }
        if (items.isEmpty()) return null
        return TranscriptCard(
            kind = kind,
            title = item.optString("title").trim(),
            items = items,
            note = item.optString("note").trim(),
            refId = item.optLong("refId", 0L).coerceAtLeast(0L),
        )
    }

    internal fun cardJson(card: TranscriptCard): JSONObject {
        val items = JSONArray()
        for (item in card.items) {
            items.put(
                JSONObject()
                    .put("title", item.title)
                    .apply {
                        if (item.detail.isNotEmpty()) put("detail", item.detail)
                        if (item.meta.isNotEmpty()) put("meta", item.meta)
                        if (item.done) put("done", true)
                        if (item.startsAt > 0L) put("startsAt", item.startsAt)
                        if (item.endsAt > 0L) put("endsAt", item.endsAt)
                    },
            )
        }
        return JSONObject()
            .put("kind", card.kind)
            .apply {
                if (card.title.isNotEmpty()) put("title", card.title)
                put("items", items)
                if (card.note.isNotEmpty()) put("note", card.note)
                if (card.refId > 0L) put("refId", card.refId)
            }
    }

    /**
     * Reads the structured detail, falling back to the `detail` paragraph older transcripts used,
     * so existing conversations stay expandable after the upgrade.
     */
    private fun parseDetail(item: JSONObject): ActionDetail? {
        val kind = item.optString("kind").trim()
        val summary = item.optString("summary").trim()
        val note = item.optString("note").trim()
        val fields = buildList {
            val raw = item.optJSONArray("fields") ?: return@buildList
            for (index in 0 until raw.length()) {
                val field = raw.optJSONObject(index) ?: continue
                val label = field.optString("label").trim()
                val value = field.optString("value").trim()
                if (label.isNotEmpty() && value.isNotEmpty()) add(DetailFact(label, value))
            }
        }
        if (kind.isEmpty() && summary.isEmpty() && fields.isEmpty() && note.isEmpty()) {
            val legacy = item.optString("detail").trim()
            return legacy.takeIf { it.isNotEmpty() }?.let { ActionDetail(summary = it) }
        }
        return ActionDetail(kind, summary, fields, note).takeIf { !it.isEmpty() }
    }
}