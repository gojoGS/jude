package dev.jude.assistant.conversation


/** One labelled fact rendered as a form row, shared by approval sheets and action badges. */
@kotlinx.serialization.Serializable
data class DetailFact(val label: String, val value: String)

/**
 * Structured detail behind an action badge. Same grammar as a confirmation request: an optional
 * category, a summary line, labelled facts, and a caution note.
 */
data class ActionDetail(
    val kind: String = "",
    val summary: String = "",
    val fields: List<DetailFact> = emptyList(),
    val note: String = "",
) {
    fun isEmpty(): Boolean =
        kind.isBlank() && summary.isBlank() && fields.isEmpty() && note.isBlank()
}
