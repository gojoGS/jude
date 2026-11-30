package dev.jude.assistant.conversation


/** A conversation prepared for the list: effective title, row subtitle, and pin state. */
data class ConversationListEntry(
    val conversation: Conversation,
    val title: String,
    val subtitle: String,
    val pinned: Boolean,
)

/**
 * Pure list rules: a local rename wins over the stored title, pinned conversations come first
 * while each group stays newest-first, and search matches title or subtitle ignoring case.
 */
object ConversationListModel {

    fun entries(
        conversations: List<Conversation>,
        titles: Map<String, String> = emptyMap(),
        pinned: Set<String> = emptySet(),
        subtitle: (Conversation) -> String = { "" },
    ): List<ConversationListEntry> = conversations
        .sortedWith(
            compareByDescending<Conversation> { it.pinned || it.id in pinned }
                .thenByDescending { it.updatedAt },
        )
        .map { conversation ->
            ConversationListEntry(
                conversation = conversation,
                title = resolveTitle(
                    conversation.title,
                    titles[conversation.id] ?: conversation.titleOverride,
                ),
                subtitle = subtitle(conversation),
                pinned = conversation.pinned || conversation.id in pinned,
            )
        }

    /** A user rename overrides the title synced from OpenCode; blank means no override. */
    fun resolveTitle(stored: String, override: String?): String =
        override?.trim()?.takeIf { it.isNotEmpty() } ?: stored

    /** A blank query keeps every entry; otherwise title or subtitle must contain it. */
    fun filter(entries: List<ConversationListEntry>, query: String): List<ConversationListEntry> {
        val needle = query.trim()
        if (needle.isEmpty()) return entries
        return entries.filter { entry ->
            entry.title.contains(needle, ignoreCase = true) ||
                entry.subtitle.contains(needle, ignoreCase = true)
        }
    }
}
