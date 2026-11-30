package dev.jude.assistant.backend
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListsResponse
import dev.jude.contracts.MemoriesResponse
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.MemorySuggestionsResponse
import dev.jude.contracts.NoteDto
import dev.jude.contracts.NotesResponse



/** Everything the Knowledge tab renders from the backend, plus the phone's own reminders. */
data class KnowledgeSnapshot(
    val memories: List<MemoryDto> = emptyList(),
    val notes: List<NoteDto> = emptyList(),
    val lists: List<ListDto> = emptyList(),
    val suggestions: List<MemorySuggestionDto> = emptyList(),
) {
    val listItemCount: Int get() = lists.sumOf { it.items.size }
    val listRemaining: Int get() = lists.sumOf { list -> list.items.count { !it.done } }
}

/** Wire parsing for the Knowledge endpoints, using the shared response contracts. */
internal object KnowledgeJson {
    fun memories(raw: String): List<MemoryDto> =
        JudeJson.decodeFromString<MemoriesResponse>(raw).memories

    fun suggestions(raw: String): List<MemorySuggestionDto> =
        JudeJson.decodeFromString<MemorySuggestionsResponse>(raw).suggestions

    fun notes(raw: String): List<NoteDto> =
        JudeJson.decodeFromString<NotesResponse>(raw).notes

    fun lists(raw: String): List<ListDto> =
        JudeJson.decodeFromString<ListsResponse>(raw).lists

    fun snapshot(
        memoriesRaw: String,
        notesRaw: String,
        listsRaw: String,
        suggestionsRaw: String = """{"suggestions":[]}""",
    ): KnowledgeSnapshot = KnowledgeSnapshot(
        memories = memories(memoriesRaw),
        notes = notes(notesRaw),
        lists = lists(listsRaw),
        suggestions = suggestions(suggestionsRaw),
    )
}
