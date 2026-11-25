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
)

/**
 * One SSE payload. The discriminator matches the wire field the phone already reads, so the
 * event types are the contract rather than string literals spread across both codebases.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("type")
sealed interface TurnEvent {
    @Serializable
    @SerialName("start")
    data class Start(val sessionID: String) : TurnEvent

    @Serializable
    @SerialName("delta")
    data class Delta(val text: String) : TurnEvent

    /**
     * A tool call the agent started or finished. [name] is the raw OpenCode tool identifier; the
     * phone decides which names are safe to show and maps them to friendly labels.
     */
    @Serializable
    @SerialName("tool")
    data class Tool(
        val name: String,
        @EncodeDefault
        val phase: String = RUNNING,
    ) : TurnEvent {
        companion object {
            const val RUNNING = "running"
            const val FINISHED = "finished"
        }
    }

    @Serializable
    @SerialName("done")
    data class Done(val text: String) : TurnEvent

    @Serializable
    @SerialName("error")
    data class Failed(val message: String, val text: String = "") : TurnEvent

    @Serializable
    @SerialName("cancelled")
    data class Cancelled(val text: String = "") : TurnEvent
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
)

/** Flat attachment fields mirror what the app already persists, so snapshots round-trip. */
@Serializable
data class ChatMessage(
    val fromUser: Boolean = false,
    val text: String = "",
    val attachment: String? = null,
    val attachmentMime: String? = null,
    val attachmentSize: Long? = null,
    val attachmentId: String? = null,
    val chip: Chip? = null,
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
)

@Serializable
data class ConversationsResponse(val conversations: List<Conversation>)

@Serializable
data class SnapshotAck(val ok: Boolean, val applied: Boolean, val id: String, val updatedAt: Long)

@Serializable
data class ConversationRef(val conversationId: String = "default")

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
)

@Serializable
data class ErrorBody(val error: String)

@Serializable
data class OkBody(val ok: Boolean)
