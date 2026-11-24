package dev.jude.assistant

/**
 * The bundle half of [ConversationState]: only values a person could see, never a handle.
 *
 * Saved when the screen goes away and read back only into a fresh holder (process death). A
 * configuration change keeps the holder itself, so the bundle is not applied then; the same map is
 * still written, which keeps the key set in one place and lets a plain JUnit test pin it.
 *
 * The pending attachment is stored as metadata only: its bytes are deliberately memory-only, so a
 * restored attachment is usable only when it already has a backend id.
 */
internal data class ConversationSaved(
    val activeConversationId: String? = null,
    val assistantState: AssistantState = AssistantState.IDLE,
    val partial: String = "",
    val busyStatus: String = "",
    val textMode: Boolean = false,
    val devTestsShown: Boolean = false,
    val backendReachable: Boolean? = null,
    val offlineBlocked: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val attachment: AttachmentMeta? = null,
) {

    fun toMap(): Map<String, Any> = buildMap {
        activeConversationId?.let { put(KEY_CONVERSATION, it) }
        put(KEY_STATE, assistantState.name)
        if (partial.isNotEmpty()) put(KEY_PARTIAL, partial)
        if (busyStatus.isNotEmpty()) put(KEY_BUSY, busyStatus)
        put(KEY_TEXT_MODE, textMode)
        put(KEY_DEV_TESTS, devTestsShown)
        backendReachable?.let { put(KEY_REACHABLE, if (it) 1 else 0) }
        put(KEY_OFFLINE, offlineBlocked)
        error?.let { put(KEY_ERROR, it) }
        notice?.let { put(KEY_NOTICE, it) }
        attachment?.let { meta ->
            put(KEY_ATTACHMENT_NAME, meta.name)
            meta.mime?.let { put(KEY_ATTACHMENT_MIME, it) }
            put(KEY_ATTACHMENT_SIZE, meta.size)
            meta.id?.let { put(KEY_ATTACHMENT_ID, it) }
        }
    }

    companion object {
        const val KEY_CONVERSATION = "conversation_active_id"
        const val KEY_STATE = "conversation_state"
        const val KEY_PARTIAL = "conversation_partial"
        const val KEY_BUSY = "conversation_busy"
        const val KEY_TEXT_MODE = "conversation_text_mode"
        const val KEY_DEV_TESTS = "conversation_dev_tests_shown"
        const val KEY_REACHABLE = "conversation_reachable"
        const val KEY_OFFLINE = "conversation_offline_blocked"
        const val KEY_ERROR = "conversation_error"
        const val KEY_NOTICE = "conversation_notice"
        const val KEY_ATTACHMENT_NAME = "conversation_attachment_name"
        const val KEY_ATTACHMENT_MIME = "conversation_attachment_mime"
        const val KEY_ATTACHMENT_SIZE = "conversation_attachment_size"
        const val KEY_ATTACHMENT_ID = "conversation_attachment_id"

        /** Null when the bundle has nothing of ours, which is the normal fresh start. */
        fun fromMap(values: Map<String, Any?>): ConversationSaved? {
            if (values.isEmpty()) return null
            return ConversationSaved(
                activeConversationId = values[KEY_CONVERSATION] as? String,
                assistantState = stateNamed(values[KEY_STATE] as? String),
                partial = values[KEY_PARTIAL] as? String ?: "",
                busyStatus = values[KEY_BUSY] as? String ?: "",
                textMode = values[KEY_TEXT_MODE] as? Boolean ?: false,
                devTestsShown = values[KEY_DEV_TESTS] as? Boolean ?: false,
                backendReachable = (values[KEY_REACHABLE] as? Number)?.let { it.toInt() != 0 },
                offlineBlocked = values[KEY_OFFLINE] as? Boolean ?: false,
                error = values[KEY_ERROR] as? String,
                notice = values[KEY_NOTICE] as? String,
                attachment = (values[KEY_ATTACHMENT_NAME] as? String)?.let { name ->
                    AttachmentMeta(
                        name = name,
                        mime = values[KEY_ATTACHMENT_MIME] as? String,
                        size = (values[KEY_ATTACHMENT_SIZE] as? Number)?.toLong() ?: 0L,
                        id = values[KEY_ATTACHMENT_ID] as? String,
                    )
                },
            )
        }

        /** An unknown or missing name must never keep the screen from opening. */
        private fun stateNamed(name: String?): AssistantState =
            AssistantState.entries.firstOrNull { it.name == name } ?: AssistantState.IDLE
    }
}
