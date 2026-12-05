package dev.jude.assistant.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.StoredChip
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.contracts.Card
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One conversation's metadata.
 *
 * The transcript lives in [MessageEntity] rows, so a turn's append touches one row and one
 * metadata row rather than rewriting a JSON blob. [titleOverride] and [pinned] were separate
 * preference maps; a column per conversation keeps pruning, ordering, and the list screen in one
 * query.
 */
@Entity(
    tableName = "conversations",
    indices = [Index("updated_at")],
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "cost_usd") val costUsd: Double = 0.0,
    @ColumnInfo(name = "input_tokens") val inputTokens: Long = 0L,
    @ColumnInfo(name = "output_tokens") val outputTokens: Long = 0L,
    @ColumnInfo(name = "cached_input_tokens") val cachedInputTokens: Long = 0L,
    @ColumnInfo(name = "title_override") val titleOverride: String? = null,
    val pinned: Boolean = false,
)

/**
 * One transcript row: a user turn, an assistant turn, or an action chip.
 *
 * Chips are rows with [chipText] set and empty text, which keeps them in the same order as the
 * turns they followed. [position] orders the transcript; it is dense on write and only rewritten
 * for the rare insert-before-tail case. `row_id` is the identity the UI's stable ids and the reply
 * pipeline use.
 */
@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversation_id"), Index("request_id")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "row_id") val rowId: Long = 0L,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    val position: Long,
    @ColumnInfo(name = "from_user") val fromUser: Boolean,
    val text: String = "",
    @ColumnInfo(name = "attachment_name") val attachmentName: String? = null,
    @ColumnInfo(name = "attachment_mime") val attachmentMime: String? = null,
    @ColumnInfo(name = "attachment_size") val attachmentSize: Long = 0L,
    @ColumnInfo(name = "attachment_id") val attachmentId: String? = null,
    @ColumnInfo(name = "chip_text") val chipText: String? = null,
    @ColumnInfo(name = "chip_ok") val chipOk: Boolean? = null,
    @ColumnInfo(name = "chip_kind") val chipKind: String? = null,
    @ColumnInfo(name = "chip_summary") val chipSummary: String? = null,
    /** JSON array of [DetailFact]; the badges render a handful of rows per chip. */
    @ColumnInfo(name = "chip_fields") val chipFields: String? = null,
    @ColumnInfo(name = "chip_note") val chipNote: String? = null,
    @ColumnInfo(name = "chip_conversation_id") val chipConversationId: String? = null,
    @ColumnInfo(name = "usage_present") val usagePresent: Boolean = false,
    @ColumnInfo(name = "usage_cost_usd") val usageCostUsd: Double = 0.0,
    @ColumnInfo(name = "usage_input_tokens") val usageInputTokens: Long = 0L,
    @ColumnInfo(name = "usage_output_tokens") val usageOutputTokens: Long = 0L,
    @ColumnInfo(name = "usage_cached_input_tokens") val usageCachedInputTokens: Long = 0L,
    val delivery: String? = null,
    @ColumnInfo(name = "delivery_error") val deliveryError: String? = null,
    @ColumnInfo(name = "request_id") val requestId: String? = null,
    /** JSON array of the structured cards drawn above the reply; presentation only. */
    @ColumnInfo(name = "card") val cards: String? = null,
)

/** The single-row selection state: which conversation the assistant currently talks to. */
@Entity(tableName = "app_state")
data class AppStateEntity(
    @PrimaryKey val id: Int = 0,
    @ColumnInfo(name = "active_conversation_id") val activeConversationId: String? = null,
)

/** One queued turn, including the path of its attachment copy. */
@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "conversation_id") val conversationId: String,
    val text: String,
    val language: String? = null,
    @ColumnInfo(name = "attachment_name") val attachmentName: String? = null,
    @ColumnInfo(name = "attachment_mime") val attachmentMime: String? = null,
    @ColumnInfo(name = "attachment_size") val attachmentSize: Long = 0L,
    @ColumnInfo(name = "attachment_path") val attachmentPath: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val attempts: Int = 0,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long = 0L,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "manual_retry") val manualRetry: Boolean = false,
)

/** A conversation with its transcript; Room fills [messages] from the foreign key. */
data class ConversationWithMessages(
    @Embedded val conversation: ConversationEntity,
    @Relation(parentColumn = "id", entityColumn = "conversation_id")
    val messages: List<MessageEntity>,
) {
    fun toModel(): Conversation {
        val ordered = messages.sortedWith(compareBy({ it.position }, { it.rowId }))
        return Conversation(
            id = conversation.id,
            title = conversation.title,
            updatedAt = conversation.updatedAt,
            messages = ordered.mapNotNull { it.toModel() },
            costUsd = conversation.costUsd,
            inputTokens = conversation.inputTokens,
            outputTokens = conversation.outputTokens,
            cachedInputTokens = conversation.cachedInputTokens,
            titleOverride = conversation.titleOverride,
            pinned = conversation.pinned,
        )
    }
}

/**
 * One list row: the metadata plus two counts, and no transcript.
 *
 * The chats list needs a message count and a timestamp per row, so the counts are computed in the
 * same statement; loading [ConversationWithMessages] for a list of fifty would read every message
 * on the phone to draw fifty lines.
 */
data class ConversationSummaryRow(
    @Embedded val conversation: ConversationEntity,
    @ColumnInfo(name = "row_count") val rowCount: Int,
    @ColumnInfo(name = "turn_count") val turnCount: Int,
) {
    fun toSummary(): ConversationSummary = ConversationSummary(
        id = conversation.id,
        title = conversation.title,
        titleOverride = conversation.titleOverride,
        updatedAt = conversation.updatedAt,
        pinned = conversation.pinned,
        rowCount = rowCount,
        turnCount = turnCount,
    )
}

/**
 * JSON for the two nested values a row carries verbatim.
 *
 * Both are presented, never queried: cards and a chip's labelled facts. Columns hold the queryable
 * parts (chip text, ok, kind, summary, note, link), so ordering, pruning, and delivery updates
 * never parse JSON.
 */
internal object RowJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val facts = ListSerializer(DetailFact.serializer())
    private val cardList = ListSerializer(Card.serializer())

    fun encodeFacts(fields: List<DetailFact>): String? =
        fields.takeIf { it.isNotEmpty() }?.let { json.encodeToString(facts, it) }

    fun decodeFacts(raw: String?): List<DetailFact> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString(facts, raw) }.getOrDefault(emptyList())
    }

    fun encodeCards(cards: List<Card>): String? =
        cards.takeIf { it.isNotEmpty() }
            ?.let { runCatching { json.encodeToString(cardList, it) }.getOrNull() }

    /** Older rows hold one card object; newer rows hold an array of cards. */
    fun decodeCards(raw: String?): List<Card> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            when (val element = json.parseToJsonElement(raw)) {
                is kotlinx.serialization.json.JsonArray ->
                    json.decodeFromJsonElement(cardList, element)
                else -> listOf(json.decodeFromJsonElement(Card.serializer(), element))
            }
        }.getOrDefault(emptyList())
    }
}

internal fun StoredMessage.toEntity(conversationId: String, position: Long): MessageEntity = MessageEntity(
    conversationId = conversationId,
    position = position,
    fromUser = fromUser,
    text = text,
    attachmentName = attachment?.name?.takeIf { it.isNotBlank() },
    attachmentMime = attachment?.mime?.takeIf { it.isNotBlank() },
    attachmentSize = attachment?.size ?: 0L,
    attachmentId = attachment?.id?.takeIf { it.isNotBlank() },
    chipText = chip?.text?.takeIf { it.isNotBlank() },
    chipOk = chip?.ok,
    chipKind = chip?.detail?.kind?.takeIf { it.isNotBlank() },
    chipSummary = chip?.detail?.summary?.takeIf { it.isNotBlank() },
    chipFields = chip?.detail?.fields?.let(RowJson::encodeFacts),
    chipNote = chip?.detail?.note?.takeIf { it.isNotBlank() },
    chipConversationId = chip?.conversationId?.takeIf { it.isNotBlank() },
    usagePresent = usage != null && !usage.isEmpty(),
    usageCostUsd = usage?.costUsd ?: 0.0,
    usageInputTokens = usage?.inputTokens ?: 0L,
    usageOutputTokens = usage?.outputTokens ?: 0L,
    usageCachedInputTokens = usage?.cachedInputTokens ?: 0L,
    delivery = delivery?.name,
    deliveryError = deliveryError?.takeIf { it.isNotBlank() },
    requestId = requestId?.takeIf { it.isNotBlank() },
    cards = RowJson.encodeCards(cards),
)

internal fun MessageEntity.toModel(): StoredMessage? {    val attachment = attachmentName?.takeIf { it.isNotBlank() }?.let { name ->
        AttachmentMeta(
            name = name,
            mime = attachmentMime?.takeIf { it.isNotBlank() },
            size = attachmentSize,
            id = attachmentId?.takeIf { it.isNotBlank() },
        )
    }
    val chip = chipText?.takeIf { it.isNotBlank() }?.let { text ->
        StoredChip(
            text = text,
            ok = chipOk ?: false,
            detail = ActionDetail(
                kind = chipKind.orEmpty(),
                summary = chipSummary.orEmpty(),
                fields = RowJson.decodeFacts(chipFields),
                note = chipNote.orEmpty(),
            ).takeUnless { it.isEmpty() },
            conversationId = chipConversationId?.takeIf { it.isNotBlank() },
        )
    }
    val usage = TurnUsage(
        costUsd = usageCostUsd,
        inputTokens = usageInputTokens,
        outputTokens = usageOutputTokens,
        cachedInputTokens = usageCachedInputTokens,
    ).takeIf { usagePresent }
    val decodedCards = RowJson.decodeCards(cards)
    // A row that lost its text, attachment, chip, and cards is not a transcript entry.
    if (!hasRenderableContent()) return null
    return StoredMessage(
        fromUser = fromUser,
        text = text,
        attachment = attachment,
        chip = chip,
        usage = usage,
        delivery = MessageDelivery.entries.firstOrNull { it.name == delivery },
        deliveryError = deliveryError?.takeIf { it.isNotBlank() },
        requestId = requestId?.takeIf { it.isNotBlank() },
        cards = decodedCards,
    )
}

private fun MessageEntity.hasRenderableContent(): Boolean {
    if (text.isNotEmpty() || !attachmentName.isNullOrBlank()) return true
    return !chipText.isNullOrBlank() || !cards.isNullOrBlank()
}

internal fun Conversation.toEntity(): ConversationEntity = ConversationEntity(
    id = id,
    title = title,
    updatedAt = updatedAt,
    costUsd = costUsd,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    cachedInputTokens = cachedInputTokens,
    titleOverride = titleOverride,
    pinned = pinned,
)

internal fun Conversation.toMessageEntities(): List<MessageEntity> =
    messages.mapIndexed { index, message -> message.toEntity(id, index.toLong()) }

internal fun dev.jude.assistant.conversation.OutboxEntry.toEntity(): OutboxEntity = OutboxEntity(
    id = id,
    conversationId = conversationId,
    text = text,
    language = language,
    attachmentName = attachment?.name,
    attachmentMime = attachment?.mime,
    attachmentSize = attachment?.size ?: 0L,
    attachmentPath = attachment?.path?.takeIf { it.isNotBlank() },
    createdAt = createdAt,
    attempts = attempts,
    nextAttemptAt = nextAttemptAt,
    lastError = lastError,
    manualRetry = manualRetry,
)

internal fun OutboxEntity.toModel(): dev.jude.assistant.conversation.OutboxEntry =
    dev.jude.assistant.conversation.OutboxEntry(
        id = id,
        conversationId = conversationId,
        text = text,
        language = language?.takeIf { it.isNotBlank() },
        attachment = attachmentPath?.takeIf { it.isNotBlank() }?.let { path ->
            dev.jude.assistant.conversation.OutboxAttachment(
                name = attachmentName?.ifBlank { "attachment" } ?: "attachment",
                mime = attachmentMime?.ifBlank { "application/octet-stream" }
                    ?: "application/octet-stream",
                size = attachmentSize.coerceAtLeast(0L),
                path = path,
            )
        },
        createdAt = createdAt,
        attempts = attempts.coerceAtLeast(0),
        nextAttemptAt = nextAttemptAt,
        lastError = lastError?.takeIf { it.isNotBlank() },
        manualRetry = manualRetry,
    )
