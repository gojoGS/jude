package dev.jude.contracts

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

// ------------------------------------------------------------------ attachments

@Serializable
data class AttachmentPayload(
    val name: String,
    val mime: String,
    /** Base64 file bytes. */
    val data: String,
)

@Serializable
data class AttachmentInfo(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
)

// ------------------------------------------------------------------ chat turns

/** One calendar instance included with a turn; [title] is already plain text. */
@Serializable
data class NextEvent(
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    /** All-day events carry UTC-midnight bounds; the backend renders them without a clock time. */
    val allDay: Boolean = false,
)

/**
 * Visible text the user explicitly asked Jude to read from another app. It is attached to one turn,
 * rendered as its own prompt section, and never stored as a separate record. [text] is already
 * collapsed and capped by the phone; the backend caps it again before rendering.
 */
@Serializable
data class ScreenContext(
    val appLabel: String,
    val packageName: String,
    val text: String,
)

/** Shared caps so the phone and the backend bound screen text the same way. */
object ScreenLimits {
    const val MAX_TEXT_CHARS = 4_000
    const val MAX_LABEL_CHARS = 80
    const val MAX_PACKAGE_CHARS = 200
}

/**
 * What the phone knows at the instant it sends a turn. The backend renders it against
 * [epochMillis] and [timeZoneId], never against the server clock, so relative times resolve in the
 * user's zone. Every field except the instant is optional: a missing permission or an unknown value
 * is omitted rather than sent as a placeholder.
 */
@Serializable
data class TurnContext(
    val epochMillis: Long,
    val timeZoneId: String? = null,
    val locale: String? = null,
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val screenOn: Boolean? = null,
    val network: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val nextEvent: NextEvent? = null,
    /** Present only on the turn the user asked Jude to read a screen. */
    val screen: ScreenContext? = null,
)

@Serializable
data class ChatRequest(
    val conversationId: String = "default",
    val text: String = "",
    /** Language of this user message ("en" or "hu"); pins the reply language for the turn. */
    val language: String? = null,
    val attachmentId: String? = null,
    val attachment: AttachmentPayload? = null,
    /** Client-generated id so a retried request is not submitted twice. */
    val requestId: String? = null,
    /** Phone-supplied clock, device state, and next event; null from an older phone. */
    val context: TurnContext? = null,
)

/**
 * SSE `type` values. [TurnEvent] uses them as its class discriminator, so this object is the only
 * place an event name is written.
 */
object WireEvents {
    const val START = "start"
    const val DELTA = "delta"
    const val TOOL = "tool"
    const val DONE = "done"
    const val FAILED = "error"
    const val CANCELLED = "cancelled"
    const val RUNNING = "running"
    const val FINISHED = "finished"
    const val RECALL = "recall"
    const val CARD = "card"
    const val MEMORY_SUGGESTION = "memory_suggestion"
    const val ACTION_LOG = "action_log"
    const val NOTICE = "notice"
    const val USAGE = "usage"

    val ALL = setOf(
        START, DELTA, TOOL, DONE, FAILED, CANCELLED,
        RECALL, CARD, MEMORY_SUGGESTION, ACTION_LOG, NOTICE, USAGE,
    )
}

/**
 * One line of a compact transcript card. [title] is the primary text; [detail] and [meta] are
 * secondary. [startsAt]/[endsAt] are epoch millis for rows the phone can count down, and [done]
 * draws a crossed-off list item. The card is presentation only: the assistant's sentence stays the
 * authoritative answer, and this shape is never spoken.
 */
@Serializable
data class CardItem(
    val title: String,
    val detail: String = "",
    val meta: String = "",
    val done: Boolean = false,
    val startsAt: Long = 0,
    val endsAt: Long = 0,
    /** Set on a file card row: the backend attachment id the phone downloads on tap. */
    val attachmentId: String = "",
    val mime: String = "",
    val size: Long = 0,
)

/**
 * A typed card for calendar, timers, lists, and weather, drawn above the reply it belongs to.
 * [refId] is the phone-owned id behind the card (a timer or reminding row) so an action such as
 * Cancel can name it.
 */
@Serializable
data class Card(
    val kind: String,
    val title: String = "",
    val items: List<CardItem> = emptyList(),
    val note: String = "",
    val refId: Long = 0,
) {
    companion object {
        const val TIMER = "timer"
        const val ALARM = "alarm"
        const val REMINDERS = "reminders"
        const val EVENTS = "events"
        const val LIST = "list"
        const val WEATHER = "weather"

        /** One stored file the user can download and open on tap. */
        const val FILE = "file"

        /** A one-row card for a permission-gated action that has no richer shape. */
        const val ACTION = "action"

        /** Hard caps keep one tool result from becoming an unbounded frame. */
        const val MAX_ITEMS = 8
        const val MAX_TEXT = 120
    }
}

/**
 * One SSE payload. The discriminator matches the wire field the phone already reads, so the
 * event types are the contract rather than string literals spread across both codebases.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface TurnEvent {
    @Serializable
    @SerialName(WireEvents.START)
    data class Start(val sessionID: String) : TurnEvent

    @Serializable
    @SerialName(WireEvents.DELTA)
    data class Delta(val text: String) : TurnEvent

    /**
     * A tool call the agent started or finished. [name] is the raw OpenCode tool identifier; the
     * phone decides which names are safe to show and maps them to friendly labels.
     */
    @Serializable
    @SerialName(WireEvents.TOOL)
    data class Tool(
        val name: String,
        @EncodeDefault
        val phase: String = RUNNING,
    ) : TurnEvent {
        companion object {
            const val RUNNING = WireEvents.RUNNING
            const val FINISHED = WireEvents.FINISHED
        }
    }

    @Serializable
    @SerialName(WireEvents.DONE)
    data class Done(val text: String) : TurnEvent

    @Serializable
    @SerialName(WireEvents.FAILED)
    data class Failed(val message: String, val text: String = "") : TurnEvent

    @Serializable
    @SerialName(WireEvents.CANCELLED)
    data class Cancelled(val text: String = "") : TurnEvent

    /**
     * One earlier conversation the agent recalled with `conversation_search`. The phone draws a
     * chip that opens that thread; the event is never spoken and older clients ignore it.
     */
    @Serializable
    @SerialName(WireEvents.RECALL)
    data class Recall(
        val conversationId: String,
        val title: String,
        /** Epoch millis of the hit's last update, so the phone can show its local date. */
        val updatedAt: Long = 0,
        val snippet: String = "",
    ) : TurnEvent

    /**
     * A structured card for the reply: a day of events, a running timer, a list, or a forecast.
     * The phone draws it above the streaming text and never speaks it; older clients ignore it.
     */
    @Serializable
    @SerialName(WireEvents.CARD)
    data class CardEvent(
        val card: Card,
    ) : TurnEvent

    /**
     * One memory the agent proposed with `memory_suggest` and the user has not accepted yet.
     * [id] is the queued suggestion the phone accepts through its existing route; the phone draws
     * a chip and never speaks it. Older clients ignore this event.
     */
    @Serializable
    @SerialName(WireEvents.MEMORY_SUGGESTION)
    data class MemorySuggestion(
        val id: Long,
        val key: String,
        val value: String,
    ) : TurnEvent

    /**
     * One write the backend made on the user's behalf (today: Google Workspace writes). The phone
     * appends it to the action history so the audit trail covers actions that never touch the
     * phone. It is never spoken and never drawn in the transcript.
     */
    @Serializable
    @SerialName(WireEvents.ACTION_LOG)
    data class ActionLog(
        val tool: String,
        val summary: String,
        val ok: Boolean = true,
    ) : TurnEvent

    /**
     * Informational line for the transcript, such as a reset OpenCode session or a failed
     * backend action. [ok] picks the chip's success or error dot. It is never spoken and older
     * clients ignore it.
     */
    @Serializable
    @SerialName(WireEvents.NOTICE)
    data class Notice(val text: String, val ok: Boolean = true) : TurnEvent

    /**
     * What the turn used, read from OpenCode's assistant message after execution. A zero cost means
     * the provider reported no charge; it is not an estimate. Older clients ignore this event.
     */
    @Serializable
    @SerialName(WireEvents.USAGE)
    data class Usage(
        val costUsd: Double = 0.0,
        val inputTokens: Long = 0,
        val outputTokens: Long = 0,
        val cachedInputTokens: Long = 0,
    ) : TurnEvent
}

/** One assistant message's reported usage, kept with the transcript when a snapshot round-trips. */
@Serializable
data class UsageStats(
    val costUsd: Double = 0.0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
) {
    fun isEmpty(): Boolean = costUsd <= 0.0 && inputTokens <= 0 && outputTokens <= 0 && cachedInputTokens <= 0
}

// ------------------------------------------------------------------ device channel

@Serializable
data class DeviceCall(
    val callId: String,
    val tool: String,
    val args: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
    val confirm: Boolean = false,
)

@Serializable
data class DeviceResult(
    val callId: String,
    val ok: Boolean = false,
    val message: String = "",
    val data: kotlinx.serialization.json.JsonElement? = null,
)

/**
 * One `data:` frame on `GET /device/stream`. A [CALL] frame carries one tool call; [HELLO] only
 * announces the stream. The phone decodes this instead of reading the fields by hand.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class DeviceCallFrame(
    @EncodeDefault val type: String = CALL,
    val callId: String = "",
    val tool: String = "",
    val args: kotlinx.serialization.json.JsonObject =
        kotlinx.serialization.json.JsonObject(emptyMap()),
    @EncodeDefault val confirm: Boolean = false,
) {
    companion object {
        const val CALL = "call"
        const val HELLO = "hello"
    }
}

// ------------------------------------------------------------------ conversations

/** One labelled fact in an action badge's expanded detail. */
@Serializable
data class ChipField(val label: String, val value: String)

/**
 * Inline action badge. The structured detail mirrors the confirmation sheet: optional category,
 * summary, label/value facts, and a caution note. [detail] remains for transcripts written before
 * structured details, so old conversations stay expandable.
 */
@Serializable
data class Chip(
    val text: String,
    val ok: Boolean = false,
    val detail: String? = null,
    val kind: String = "",
    val summary: String = "",
    val fields: List<ChipField> = emptyList(),
    val note: String = "",
    /** Set when the badge opens an earlier conversation instead of expanding a detail. */
    val conversationId: String? = null,
)

/** Flat attachment fields mirror what the app already persists, so snapshots round-trip. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ChatMessage(
    val fromUser: Boolean = false,
    val text: String = "",
    /** Client-generated turn id; preserved so a recovered reply is not appended twice. */
    val requestId: String? = null,
    val attachment: String? = null,
    val attachmentMime: String? = null,
    val attachmentSize: Long? = null,
    val attachmentId: String? = null,
    val chip: Chip? = null,
    /** Presentation cards drawn above the assistant text; never part of the spoken answer. */
    val cards: List<Card> = emptyList(),
    /** One-card transcripts written before cards became plural. */
    @SerialName("card")
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val legacyCard: Card? = null,
    /** Usage of the assistant reply, when known; null for user turns and old transcripts. */
    val usage: UsageStats? = null,
)

@Serializable
data class ConversationSnapshot(
    val title: String = "New conversation",
    val updatedAt: Long,
    val messages: List<ChatMessage> = emptyList(),
)

@Serializable
data class ConversationSnapshotRequest(val conversation: ConversationSnapshot)

@Serializable
data class Conversation(
    val id: String,
    val sessionID: String? = null,
    val title: String? = null,
    val updatedAt: Long = 0,
    val messages: List<ChatMessage> = emptyList(),
    /** Accumulated for this conversation by the backend; zero when the provider reports no cost. */
    val costUsd: Double = 0.0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
)

@Serializable
data class ConversationsResponse(val conversations: List<Conversation>)

// ------------------------------------------------------------------ assistant settings

/** A model as OpenCode identifies it. [variant] is optional and normally left unset. */
@Serializable
data class ModelSelection(
    val providerID: String,
    val id: String,
    val variant: String? = null,
)

/** One pickable chat model, kept small because the phone renders the list. */
@Serializable
data class ModelOption(
    val providerID: String,
    val id: String,
    val name: String,
)

@Serializable
data class AssistantSettings(
    /** The saved override; null means the agent's configured model is used. */
    val model: ModelSelection? = null,
    /** What the next turn will use, whether saved here or pinned by the agent config. */
    val effectiveModel: ModelSelection? = null,
    /** The agent's current step limit; null when OpenCode applies its own default. */
    val steps: Int? = null,
    /** User-authored preferences injected into every turn; empty adds nothing. */
    val instructions: String = "",
    val models: List<ModelOption> = emptyList(),
)

@Serializable
data class ModelUpdate(val model: ModelSelection? = null)

@Serializable
data class StepsUpdate(val steps: Int)

@Serializable
data class InstructionsUpdate(val instructions: String = "")

@Serializable
data class SnapshotAck(val ok: Boolean, val applied: Boolean, val id: String, val updatedAt: Long)

@Serializable
data class ConversationRef(val conversationId: String = "default")

// ------------------------------------------------------------------ knowledge

/** One durable fact shown in the app's Knowledge tab; the backend stores the canonical row. */
@Serializable
data class MemoryDto(val key: String, val value: String, val updatedAt: String)

@Serializable
data class MemoriesResponse(val memories: List<MemoryDto> = emptyList())

@Serializable
data class MemoryUpdate(val value: String = "")

/** One pending suggestion; it becomes a memory only when the user accepts it. */
@Serializable
data class MemorySuggestionDto(
    val id: Long,
    val key: String,
    val value: String,
    val createdAt: String = "",
)

@Serializable
data class MemorySuggestionsResponse(val suggestions: List<MemorySuggestionDto> = emptyList())

/** Accepting with a value stores that edit instead of the suggested text. */
@Serializable
data class MemorySuggestionAccept(val value: String? = null)

@Serializable
data class NoteDto(val title: String, val body: String, val updatedAt: String)

@Serializable
data class NotesResponse(val notes: List<NoteDto> = emptyList())

/** Same semantics as the note_save tool: saving an existing title replaces its body. */
@Serializable
data class NoteUpsert(val title: String = "", val body: String = "")

@Serializable
data class ListItemDto(val id: Long, val text: String, val done: Boolean = false)

@Serializable
data class ListDto(val name: String, val items: List<ListItemDto> = emptyList())

@Serializable
data class ListsResponse(val lists: List<ListDto> = emptyList())

@Serializable
data class ListItemCreate(val text: String = "")

@Serializable
data class ListItemDone(val done: Boolean = false)

// ------------------------------------------------------------------ speech keys

@Serializable
data class SonioxKeyRequest(val usageType: String = "stt", val clientRef: String? = null)

@Serializable
data class SonioxKeyResponse(
    val apiKey: String,
    val expiresAt: kotlinx.serialization.json.JsonElement? = null,
    val usageType: String,
)

// ------------------------------------------------------------------ devices and pairing

/** One paired phone. Tokens and hashes never appear in a listing. */
@Serializable
data class DeviceInfo(
    val id: String,
    val name: String,
    val createdAt: String,
    val lastSeenAt: String? = null,
    val revokedAt: String? = null,
)

@Serializable
data class DevicesResponse(val devices: List<DeviceInfo>)

@Serializable
data class CreateDeviceRequest(val name: String = "")

/** The only response that ever carries a device token. */
@Serializable
data class DeviceTokenResponse(val deviceId: String, val token: String)

@Serializable
data class PairRequest(val code: String = "", val deviceName: String = "")

@Serializable
data class PairResponse(
    val deviceId: String,
    val token: String,
    val serverName: String,
    val tlsFingerprint: String? = null,
)

@Serializable
data class PairCodeResponse(val code: String, val expiresAt: Long, val file: String)

/** Public certificate digest; needed once when the user explicitly trusts a new certificate. */
@Serializable
data class TlsFingerprintResponse(val fingerprint: String? = null)

// ------------------------------------------------------------------ service metadata

@Serializable
data class Health(
    val ok: Boolean,
    val version: String,
    val opencode: Boolean,
    val tools: Boolean,
    val events: Boolean,
    val phone: Boolean,
    val feedback: Boolean,
    val pendingCalls: Int,
    val conversations: Int,
    /** Whether the agent workspace directory exists. Defaulted so older clients keep parsing. */
    val workspace: Boolean = true,
)

@Serializable
data class ErrorBody(val error: String)

@Serializable
data class OkBody(val ok: Boolean)
