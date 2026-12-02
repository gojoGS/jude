package dev.jude.assistant.ui.conversation

import androidx.compose.runtime.Immutable
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.contracts.Card

/** One stored transcript entry, prepared for the list. [id] is the message index. */
@Immutable
sealed interface TranscriptRow {

    val id: Long

    @Immutable
    data class User(
        override val id: Long,
        val text: String,
        val attachment: AttachmentMeta? = null,
        val delivery: MessageDelivery? = null,
        val deliveryError: String? = null,
        val requestId: String? = null,
    ) : TranscriptRow

    @Immutable
    data class Assistant(
        override val id: Long,
        val text: String,
        val usage: TurnUsage? = null,
        val card: Card? = null,
    ) : TranscriptRow

    @Immutable
    data class Chip(
        override val id: Long,
        val text: String,
        val ok: Boolean,
        val detail: ActionDetail? = null,
        val conversationId: String? = null,
        /** Non-null only on the live memory-suggestion chip; stored rows leave it null. */
        val suggestion: SuggestionChip? = null,
    ) : TranscriptRow
}

/** How far a live memory-suggestion chip has got. */
enum class SuggestionPhase {
    PENDING,
    SAVING,
    REMEMBERED,
    FAILED,
}

/**
 * The live chip under the reply that offers to remember one fact. The screen resolves its text
 * from [key] and [value] and from the phase, so no copy lives in the state model.
 */
@Immutable
data class SuggestionChip(
    val id: Long,
    val key: String,
    val value: String,
    val phase: SuggestionPhase = SuggestionPhase.PENDING,
    /** Text of the transcript row written on success, hidden while this live chip shows it. */
    val storedText: String? = null,
)

/** The reply currently streaming into the transcript, kept apart from the stored rows. */
@Immutable
data class StreamingReply(
    val text: String,
    val card: Card? = null,
    /** Assistant turn counted from the end that this reply rewrites, or null for a fresh turn. */
    val targetOrdinal: Int? = null,
)

/** One list row after the live reply is placed next to (or in place of) the stored rows. */
@Immutable
sealed interface TranscriptItem {

    val key: Long

    @Immutable
    data class Stored(val row: TranscriptRow) : TranscriptItem {
        override val key: Long get() = row.id
    }

    @Immutable
    data class Live(val reply: StreamingReply) : TranscriptItem {
        override val key: Long get() = LIVE_REPLY_KEY
    }
}

/** Stable key of the streaming bubble; never collides with a message index. */
const val LIVE_REPLY_KEY: Long = Long.MIN_VALUE

/** Stable key of the live suggestion chip; never collides with a message index. */
const val SUGGESTION_ROW_ID: Long = Long.MIN_VALUE + 1

/** Which empty-state greeting the screen shows. Derived once per screen, not per recomposition. */
enum class Greeting {
    MORNING,
    AFTERNOON,
    EVENING,
}

/** The transient hint the Read screen action leaves under the bubble. */
enum class ReadScreenHint {
    OFF,
    BUSY,
    READING,
    ATTACHED,
    BLOCKED,
    OWN_APP,
    EMPTY,
}

/** One Read screen message; [label] names the app for the attached and blocked copies. */
@Immutable
data class ReadScreenMessage(
    val hint: ReadScreenHint,
    val label: String = "",
)

/** The guidance line under the orb; the screen resolves it to a string resource. */
enum class ConversationHint {
    IDLE,
    IDLE_OFFLINE,
    SPEAK_CANCEL,
    TAP_CANCEL,
    PAUSE_TO_SEND,
    TAP_TO_SEND,
    PAUSED,
    TAP_INTERRUPT,
    NONE,
}

/**
 * Everything the conversation screen draws.
 *
 * Pure data: the ViewModel derives it from [dev.jude.assistant.session.AssistantUiState], the
 * repository, and the screen's own input state. No Android types cross this boundary.
 */
@Immutable
data class ConversationScreenState(
    val conversationId: String = "",
    val rows: List<TranscriptRow> = emptyList(),
    val streaming: StreamingReply? = null,
    val assistantState: AssistantState = AssistantState.IDLE,
    val busyLabel: String = "",
    val partial: String = "",
    val composerText: String = "",
    val attachment: AttachmentMeta? = null,
    val error: String? = null,
    val notice: String? = null,
    /** App whose visible text is attached to the next turn, or null when none is. */
    val screenLabel: String? = null,
    /** True when the setting is on and the accessibility service is connected. */
    val readScreenAvailable: Boolean = false,
    /** True while the ask-every-time confirmation is showing. */
    val readScreenConfirm: Boolean = false,
    /** The last Read screen result shown in the hint area. */
    val screenMessage: ReadScreenMessage? = null,
    val backendReachable: Boolean? = null,
    val textMode: Boolean = false,
    val dictationActive: Boolean = false,
    val dictationFinishing: Boolean = false,
    val expandedChips: Set<Long> = emptySet(),
    val expandedAttachments: Set<Long> = emptySet(),
    /** The live memory-suggestion chip offered after the latest reply, if any. */
    val suggestion: SuggestionChip? = null,
    val confirmation: ConfirmationRequest? = null,
    val devPanel: Boolean = false,
    val autoSend: Boolean = false,
    val level: Float = 0f,
    val greeting: Greeting = Greeting.EVENING,
) {

    /** True while at least one stored or live row exists; false shows the greeting. */
    val hasTranscript: Boolean get() = rows.isNotEmpty() || streaming != null

    /** True while the backend turn is in flight; another message has to wait for it. */
    val turnRunning: Boolean
        get() = assistantState == AssistantState.SENDING || assistantState == AssistantState.THINKING

    /** Send is allowed with text or a pending attachment, except while a turn is running. */
    val canSend: Boolean get() = !turnRunning && (composerText.isNotBlank() || attachment != null)

    /** True while the orb owns a voice turn: cancel/pause/edit-as-text are offered. */
    val voiceTurn: Boolean
        get() = assistantState == AssistantState.ARMED ||
            assistantState == AssistantState.CONNECTING ||
            assistantState == AssistantState.LISTENING ||
            assistantState == AssistantState.PAUSED

    /** True while a turn or reply is in flight, so back and stop must interrupt instead of leaving. */
    val busy: Boolean
        get() = voiceTurn || dictationActive ||
            assistantState == AssistantState.SENDING ||
            assistantState == AssistantState.THINKING ||
            assistantState == AssistantState.SPEAKING

    /** Sending or thinking shows the animated busy pill under the transcript. */
    val showsBusyPill: Boolean
        get() = assistantState == AssistantState.SENDING ||
            assistantState == AssistantState.THINKING ||
            assistantState == AssistantState.CONNECTING ||
            assistantState == AssistantState.SPEAKING

    /** The hint copy for the current state; the error copy wins when one is shown. */
    fun hint(): ConversationHint = when (assistantState) {
        AssistantState.IDLE -> if (backendReachable == false) {
            ConversationHint.IDLE_OFFLINE
        } else {
            ConversationHint.IDLE
        }

        AssistantState.ARMED -> ConversationHint.SPEAK_CANCEL
        AssistantState.CONNECTING -> ConversationHint.TAP_CANCEL
        AssistantState.LISTENING -> if (autoSend) {
            ConversationHint.PAUSE_TO_SEND
        } else {
            ConversationHint.TAP_TO_SEND
        }

        AssistantState.PAUSED -> ConversationHint.PAUSED
        AssistantState.SENDING, AssistantState.THINKING, AssistantState.SPEAKING ->
            ConversationHint.TAP_INTERRUPT

        AssistantState.ERROR -> ConversationHint.NONE
    }

    /** Stored rows with the live reply placed where it belongs chronologically. */
    fun transcriptItems(): List<TranscriptItem> {
        val items: MutableList<TranscriptItem> = rows.map { TranscriptItem.Stored(it) }.toMutableList()
        val live = streaming
        if (live != null) {
            val target = assistantIndexOfFromEnd(items, live.targetOrdinal)
            if (target != null && target in items.indices) {
                items[target] = TranscriptItem.Live(live)
            } else {
                items.add(TranscriptItem.Live(live))
            }
        }
        suggestion?.let { chip ->
            items.add(
                TranscriptItem.Stored(
                    TranscriptRow.Chip(
                        id = SUGGESTION_ROW_ID,
                        text = chip.key,
                        ok = chip.phase != SuggestionPhase.FAILED,
                        suggestion = chip,
                    ),
                ),
            )
        }
        return items
    }
}

/**
 * Index of the [ordinal]th (one-based) assistant row from the end, following the ordinal rule the
 * session and regenerate use. Chips and user turns are not counted.
 */
private fun assistantIndexOfFromEnd(items: List<TranscriptItem>, ordinal: Int?): Int? {
    if (ordinal == null || ordinal <= 0) return null
    var remaining = ordinal
    for (index in items.indices.reversed()) {
        val row = (items[index] as? TranscriptItem.Stored)?.row
        if (row == null || row is TranscriptRow.User || row is TranscriptRow.Chip) continue
        remaining--
        if (remaining == 0) return index
    }
    return null
}

/**
 * Builds the stored rows; index is the stable id, matching the legacy transcript.
 *
 * [hiddenChipText] drops the first text-only chip with that text, so a just-remembered row does
 * not draw twice next to the live chip that wrote it.
 */
internal fun storedRows(
    messages: List<StoredMessage>,
    hiddenChipText: String? = null,
): List<TranscriptRow> {
    var hidden = false
    return messages.mapIndexedNotNull { index, message ->
        val chip = message.chip
        when {
            chip != null -> {
                val hide = !hidden && hiddenChipText != null &&
                    chip.conversationId == null && chip.text == hiddenChipText
                if (hide) {
                    hidden = true
                    null
                } else {
                    TranscriptRow.Chip(
                        id = index.toLong(),
                        text = chip.text,
                        ok = chip.ok,
                        detail = chip.detail,
                        conversationId = chip.conversationId,
                    )
                }
            }

            message.fromUser -> TranscriptRow.User(
                id = index.toLong(),
                text = message.text,
                attachment = message.attachment,
                delivery = message.delivery,
                deliveryError = message.deliveryError,
                requestId = message.requestId,
            )

            else -> TranscriptRow.Assistant(
                id = index.toLong(),
                text = message.text,
                usage = message.usage,
                card = message.card,
            )
        }
    }
}
