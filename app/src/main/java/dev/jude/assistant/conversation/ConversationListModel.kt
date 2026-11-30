package dev.jude.assistant.conversation

/** A conversation prepared for the list: effective title, row subtitle, pin state, and timestamp. */
data class ConversationListEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val pinned: Boolean,
    val updatedAt: Long,
)

/**
 * Pure list rules: a local rename wins over the stored title, pinned conversations come first
 * while each group stays newest-first, and search matches title or subtitle ignoring case.
 *
 * The input is a [ConversationSummary], not a [Conversation]: the list never needs the transcript,
 * and asking for one made every row read every message on the phone.
 */
object ConversationListModel {

    fun entries(
        summaries: List<ConversationSummary>,
        titles: Map<String, String> = emptyMap(),
        pinned: Set<String> = emptySet(),
        subtitle: (ConversationSummary) -> String = { "" },
    ): List<ConversationListEntry> = summaries
        .sortedWith(
            compareByDescending<ConversationSummary> { it.pinned || it.id in pinned }
                .thenByDescending { it.updatedAt },
        )
        .map { summary ->
            ConversationListEntry(
                id = summary.id,
                title = resolveTitle(
                    summary.title,
                    titles[summary.id] ?: summary.titleOverride,
                ),
                subtitle = subtitle(summary),
                pinned = summary.pinned || summary.id in pinned,
                updatedAt = summary.updatedAt,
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
