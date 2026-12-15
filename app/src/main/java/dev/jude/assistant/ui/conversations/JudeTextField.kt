package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.assistant.ui.theme.textFieldColors

/** One themed field for the history screen's dialogs; [multiline] grows a note body. */
@Composable
internal fun JudeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    multiline: Boolean = false,
) {
    val theme = LocalJudeTheme.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_10)),
        textStyle = theme.type.body.copy(color = theme.colors.onSurface),
        placeholder = {
            Text(text = hint, style = theme.type.body, color = theme.colors.onSurfaceMuted)
        },
        singleLine = !multiline,
        minLines = if (multiline) 3 else 1,
        shape = theme.shapes.input,
        colors = theme.components.field.textFieldColors(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun JudeTextFieldPreview() = JudeTheme(JudeThemeKind.PAPER) {
    JudeTextField(
        value = "Milk",
        onValueChange = {},
        hint = "List item",
    )
}
