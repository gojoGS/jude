package dev.jude.assistant.data

import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.data.LocalJson
import dev.jude.contracts.Card
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * JSON form of an [ActionDetail] for [ConversationRepository.appendChip].
 *
 * The shape is `{kind, summary, fields: [{label, value}], note}`. Decoding is tolerant: a
 * malformed document yields null, and an all-blank detail is dropped the way the store drops it.
 */
object ActionDetailJson {

    fun encode(detail: ActionDetail): String = LocalJson.encode(
        DetailDto.serializer(),
        DetailDto(
            kind = detail.kind,
            summary = detail.summary,
            fields = detail.fields.map { FactDto(it.label, it.value) },
            note = detail.note,
        ),
    )

    fun decode(raw: String?): ActionDetail? = LocalJson.decodeOrNull(raw, DetailDto.serializer())
        ?.toModel()
        ?.takeUnless { it.isEmpty() }

    private fun DetailDto.toModel(): ActionDetail = ActionDetail(
        kind = kind,
        summary = summary,
        fields = fields.map { DetailFact(it.label, it.value) },
        note = note,
    )

    @Serializable
    private data class DetailDto(
        val kind: String = "",
        val summary: String = "",
        val fields: List<FactDto> = emptyList(),
        val note: String = "",
    )

    @Serializable
    private data class FactDto(val label: String = "", val value: String = "")
}

/** Encodes the card list the transcript stores; malformed input decodes to an empty list. */
internal object CardJson {

    private val cardList = ListSerializer(Card.serializer())

    fun encode(cards: List<Card>): String? =
        cards.takeIf { it.isNotEmpty() }?.let { LocalJson.encode(cardList, it) }

    fun decode(raw: String?): List<Card> =
        LocalJson.decodeOrNull(raw, cardList).orEmpty()
}
