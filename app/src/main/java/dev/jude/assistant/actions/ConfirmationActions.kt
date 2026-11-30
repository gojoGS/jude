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
        if (title.length < ConfirmLimits.TITLE_MIN || title.length > ConfirmLimits.TITLE_MAX) {
            return done(
                confirmationResult(
                    false,
                    "Confirmation title must be ${ConfirmLimits.TITLE_MIN} to ${ConfirmLimits.TITLE_MAX} characters.",
                ),
            )
        }
        if (kind.length > ConfirmLimits.KIND_MAX) {
            return done(confirmationResult(false, "Confirmation kind can be at most ${ConfirmLimits.KIND_MAX} characters."))
        }
        if (message.length > ConfirmLimits.MESSAGE_MAX) {
            return done(confirmationResult(false, "Confirmation message can be at most ${ConfirmLimits.MESSAGE_MAX} characters."))
        }
        if (note.length > ConfirmLimits.NOTE_MAX) {
            return done(confirmationResult(false, "Confirmation note can be at most ${ConfirmLimits.NOTE_MAX} characters."))
        }
        if (allowLabel.length > ConfirmLimits.ALLOW_LABEL_MAX) {
            return done(
                confirmationResult(
                    false,
                    "Confirmation button label can be at most ${ConfirmLimits.ALLOW_LABEL_MAX} characters.",
                ),
            )
        }
        val fields = ArrayList<DetailFact>()
        if (confirmation.fields.size > ConfirmLimits.FIELDS_MAX) {
            return done(confirmationResult(false, "A confirmation can show at most ${ConfirmLimits.FIELDS_MAX} fields."))
        }
        for (field in confirmation.fields) {
            val label = field.label.trim()
            val value = field.value.trim()
            if (
                label.length < ConfirmLimits.FIELD_LABEL_MIN ||
                label.length > ConfirmLimits.FIELD_LABEL_MAX ||
                value.length < ConfirmLimits.FIELD_VALUE_MIN ||
                value.length > ConfirmLimits.FIELD_VALUE_MAX
            ) {
                return done(
                    confirmationResult(
                        false,
                        "A confirmation field needs a label of ${ConfirmLimits.FIELD_LABEL_MIN} to " +
                            "${ConfirmLimits.FIELD_LABEL_MAX} and a value of ${ConfirmLimits.FIELD_VALUE_MIN} to " +
                            "${ConfirmLimits.FIELD_VALUE_MAX} characters.",
                    ),
                )
            }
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
        val shown = ConfirmationGate.request(request) { allowed ->
            // Echo the request back so the transcript badge can show what was approved.
            done(
                ActionResult(
                    true,
                    if (allowed) {
                        "The user allowed \"$title\"."
                    } else {
                        "The user declined \"$title\" or did not answer."
                    },
                    ConfirmationResult(
                        allowed = allowed,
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

    private fun confirmationResult(allowed: Boolean, message: String): ActionResult =
        ActionResult(false, message, ConfirmationResult(allowed = allowed))
}
