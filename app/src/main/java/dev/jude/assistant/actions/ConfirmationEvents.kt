package dev.jude.assistant.actions

import dev.jude.contracts.ConfirmationResult
import dev.jude.contracts.ToolField

/** The result and transcript event for a confirmation the user cancelled. */
internal object ConfirmationEvents {

    fun declinedResult(request: ConfirmationRequest): ConfirmationResult = ConfirmationResult(
        allowed = false,
        declined = true,
        title = request.title,
        message = request.summary,
        kind = request.kind,
        fields = request.fields.map { ToolField(it.label, it.value) },
        note = request.note,
        allowLabel = request.allowLabel,
    )

    fun declinedEvent(request: ConfirmationRequest, result: ConfirmationResult): ActionEvent =
        ActionEvent(
            tool = "request_confirmation",
            ok = true,
            message = "The user declined \"${request.title}\".",
            data = ToolPayloads.encodeResult(result),
        )
}
