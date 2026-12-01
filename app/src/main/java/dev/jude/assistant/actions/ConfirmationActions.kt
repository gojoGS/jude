package dev.jude.assistant.actions

import android.content.Context
import dev.jude.assistant.conversation.DetailFact
import dev.jude.contracts.ConfirmLimits
import dev.jude.contracts.ConfirmationResult
import dev.jude.contracts.RequestConfirmationArgs
import dev.jude.contracts.ToolField
import kotlinx.serialization.json.JsonObject


/**
 * `request_confirmation` is not a device action: it shows the Allow / Cancel sheet and reports what
 * the user chose. The MCP result is always `{ allowed }`; a timeout or an unavailable screen reports
 * `allowed:false`.
 */
class ConfirmationActions(context: Context) {

    private val context = context.applicationContext

    fun request(args: JsonObject, done: (ActionResult) -> Unit) {
        if (!ActionSettings.actionsEnabled(context)) {
            return done(confirmationResult(false, "Actions are turned off in Jude settings."))
        }
        if (!ActionSettings.isToolEnabled(context, "request_confirmation")) {
            return done(confirmationResult(false, "Confirmation prompts are turned off in Jude settings."))
        }
        val confirmation = ToolPayloads.args("request_confirmation", args) as? RequestConfirmationArgs
            ?: RequestConfirmationArgs()
        val title = confirmation.title.trim()
        val message = confirmation.message.trim()
        val kind = confirmation.kind.trim()
        val note = confirmation.note.trim()
        val allowLabel = confirmation.allowLabel.trim()
        val problem = payloadProblem(
            title = title,
            kind = kind,
            message = message,
            note = note,
            allowLabel = allowLabel,
            fieldCount = confirmation.fields.size,
        )
        if (problem != null) return done(confirmationResult(false, problem))
        val fields = ArrayList<DetailFact>()
        for (field in confirmation.fields) {
            val label = field.label.trim()
            val value = field.value.trim()
            val fieldProblem = invalidFieldMessage(label, value)
            if (fieldProblem != null) return done(confirmationResult(false, fieldProblem))
            fields.add(DetailFact(label, value))
        }
        if (message.isEmpty() && fields.isEmpty()) {
            return done(confirmationResult(false, "Confirmation needs a message or at least one field."))
        }
        val request = ConfirmationRequest(
            title = title,
            summary = message,
            kind = kind,
            fields = fields,
            note = note,
            allowLabel = allowLabel.ifEmpty { "Allow" },
        )
        val shown = ConfirmationGate.request(request) { allowed, answered ->
            // A timeout or a closed screen is not the user declining; keep them apart.
            val declined = !allowed && answered
            // Echo the request back so the transcript badge can show what was approved.
            done(
                ActionResult(
                    true,
                    when {
                        allowed -> "The user allowed \"$title\"."
                        declined -> "The user declined \"$title\"."
                        else -> "The user did not answer \"$title\"."
                    },
                    ConfirmationResult(
                        allowed = allowed,
                        declined = declined,
                        title = title,
                        message = message,
                        kind = kind,
                        fields = fields.map { ToolField(it.label, it.value) },
                        note = note,
                        allowLabel = request.allowLabel,
                    ),
                ),
            )
        }
        if (!shown) {
            done(
                confirmationResult(
                    false,
                    "Jude needs the conversation screen open to ask for confirmation.",
                ),
            )
        }
    }

    /** The failed `{ allowed:false }` shape used when the action boundary catches a throw. */
    fun failure(message: String): ActionResult = confirmationResult(false, message)

    /** Why this payload cannot be shown, or null when every part is inside its limit. */
    private fun payloadProblem(
        title: String,
        kind: String,
        message: String,
        note: String,
        allowLabel: String,
        fieldCount: Int,
    ): String? {
        if (title.length !in ConfirmLimits.TITLE_MIN..ConfirmLimits.TITLE_MAX) {
            return "Confirmation title must be ${ConfirmLimits.TITLE_MIN} to " +
                "${ConfirmLimits.TITLE_MAX} characters."
        }
        if (kind.length > ConfirmLimits.KIND_MAX) {
            return "Confirmation kind can be at most ${ConfirmLimits.KIND_MAX} characters."
        }
        if (message.length > ConfirmLimits.MESSAGE_MAX) {
            return "Confirmation message can be at most ${ConfirmLimits.MESSAGE_MAX} characters."
        }
        if (note.length > ConfirmLimits.NOTE_MAX) {
            return "Confirmation note can be at most ${ConfirmLimits.NOTE_MAX} characters."
        }
        if (allowLabel.length > ConfirmLimits.ALLOW_LABEL_MAX) {
            return "Confirmation button label can be at most ${ConfirmLimits.ALLOW_LABEL_MAX} characters."
        }
        if (fieldCount > ConfirmLimits.FIELDS_MAX) {
            return "A confirmation can show at most ${ConfirmLimits.FIELDS_MAX} fields."
        }
        return null
    }

    private fun invalidFieldMessage(label: String, value: String): String? {
        val labelOk = label.length in ConfirmLimits.FIELD_LABEL_MIN..ConfirmLimits.FIELD_LABEL_MAX
        val valueOk = value.length in ConfirmLimits.FIELD_VALUE_MIN..ConfirmLimits.FIELD_VALUE_MAX
        return if (labelOk && valueOk) {
            null
        } else {
            "A confirmation field needs a label of ${ConfirmLimits.FIELD_LABEL_MIN} to " +
                "${ConfirmLimits.FIELD_LABEL_MAX} and a value of ${ConfirmLimits.FIELD_VALUE_MIN} to " +
                "${ConfirmLimits.FIELD_VALUE_MAX} characters."
        }
    }

    private fun confirmationResult(allowed: Boolean, message: String): ActionResult =
        ActionResult(false, message, ConfirmationResult(allowed = allowed))
}
