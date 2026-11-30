package dev.jude.assistant.actions

import dev.jude.assistant.conversation.DetailFact

/**
 * What the Allow / Cancel sheet shows. The request is kept as parts — a category, title,
 * one-line summary, labelled fields, and a caution note — so the user can scan who, what, and
 * when instead of parsing a paragraph.
 */
data class ConfirmationRequest(
    val title: String,
    val summary: String = "",
    val kind: String = "",
    val fields: List<DetailFact> = emptyList(),
    val note: String = "",
    val allowLabel: String = "Allow",
)
