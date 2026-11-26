package dev.jude.assistant

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One durable fact stored by the backend and shown in the Knowledge tab. */
@Serializable
data class KnowledgeMemory(
    val key: String,
    val value: String,
    val updatedAt: String = "",
)

/** One backend note, newest update first as the endpoint returns them. */
@Serializable
data class KnowledgeNote(
    val title: String,
    val body: String,
    val updatedAt: String = "",
)

/** One fact the model proposed, waiting for the user to accept, edit, or dismiss it. */
@Serializable
data class KnowledgeSuggestion(
    val id: Long,
    val key: String,
    val value: String,
    val createdAt: String = "",
)

/** One row on a named list; [done] is the crossed-off mark, not a timer. */
@Serializable
data class KnowledgeItem(
    val id: Long,
    val text: String,
    val done: Boolean = false,
)

@Serializable
data class KnowledgeList(
    val name: String,
    val items: List<KnowledgeItem> = emptyList(),
)

/** Everything the Knowledge tab renders from the backend, plus the phone's own reminders. */
data class KnowledgeSnapshot(
    val memories: List<KnowledgeMemory> = emptyList(),
    val notes: List<KnowledgeNote> = emptyList(),
    val lists: List<KnowledgeList> = emptyList(),
    val suggestions: List<KnowledgeSuggestion> = emptyList(),
) {
    val listItemCount: Int get() = lists.sumOf { it.items.size }
    val listRemaining: Int get() = lists.sumOf { list -> list.items.count { !it.done } }
}

@Serializable
private data class MemoriesPayload(val memories: List<KnowledgeMemory> = emptyList())

@Serializable
private data class SuggestionsPayload(val suggestions: List<KnowledgeSuggestion> = emptyList())

@Serializable
private data class NotesPayload(val notes: List<KnowledgeNote> = emptyList())

@Serializable
private data class ListsPayload(val lists: List<KnowledgeList> = emptyList())

/**
 * Wire parsing for the Knowledge endpoints. Pure kotlinx.serialization with no Android types, so
 * the shape contract is unit-tested on the JVM. Unknown fields are ignored for forward compatibility.
 */
internal object KnowledgeJson {

    private val json = Json { ignoreUnknownKeys = true }

    fun memories(raw: String): List<KnowledgeMemory> =
        json.decodeFromString<MemoriesPayload>(raw).memories

    fun suggestions(raw: String): List<KnowledgeSuggestion> =
        json.decodeFromString<SuggestionsPayload>(raw).suggestions

    fun notes(raw: String): List<KnowledgeNote> =
        json.decodeFromString<NotesPayload>(raw).notes

    fun lists(raw: String): List<KnowledgeList> =
        json.decodeFromString<ListsPayload>(raw).lists

    fun snapshot(
        memoriesRaw: String,
        notesRaw: String,
        listsRaw: String,
        suggestionsRaw: String = """{"suggestions":[]}""",
    ): KnowledgeSnapshot =
        KnowledgeSnapshot(
            memories = memories(memoriesRaw),
            notes = notes(notesRaw),
            lists = lists(listsRaw),
            suggestions = suggestions(suggestionsRaw),
        )
}
