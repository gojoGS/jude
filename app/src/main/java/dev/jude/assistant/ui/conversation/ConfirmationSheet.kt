package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.jude.assistant.R
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.ui.components.textSizeResource
import dev.jude.assistant.ui.theme.JudeTheme as JudeThemeWrapper
import dev.jude.assistant.ui.theme.LocalJudeTheme
import kotlinx.coroutines.launch

/**
 * The Allow/Cancel sheet for one [ConfirmationRequest].
 *
 * Allow and Cancel each deliver exactly one result; a scrim tap or the back gesture is not a
 * choice, so it reports [onDismiss] instead. The sheet hides itself after a choice and the
 * delivery guard keeps a dismiss callback from arriving after the result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmationSheet(
    request: ConfirmationRequest,
    onResult: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalJudeTheme.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val scope = rememberCoroutineScope()
    var answered by remember { mutableStateOf(false) }

    fun answer(allowed: Boolean) {
        if (answered) return
        answered = true
        onResult(allowed)
        scope.launch { sheetState.hide() }
    }

    fun dismiss() {
        if (answered) return
        answered = true
        onDismiss()
    }

    ModalBottomSheet(
        onDismissRequest = { dismiss() },
        sheetState = sheetState,
        shape = theme.shapes.sheet,
        containerColor = theme.colors.surface,
        contentColor = theme.colors.textPrimary,
        scrimColor = theme.colors.scrim,
        dragHandle = { SheetHandle(theme.colors.stroke) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = dimensionResource(R.dimen.space_24),
                    end = dimensionResource(R.dimen.space_24),
                    bottom = dimensionResource(R.dimen.space_26),
                ),
        ) {
            SheetBody(request)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = dimensionResource(R.dimen.space_24)),
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.space_12)),
            ) {
                SheetAction(
                    text = stringResource(R.string.confirmation_cancel),
                    onClick = { answer(false) },
                    modifier = Modifier.weight(1f),
                    fill = SolidColor(theme.colors.surfaceHigh),
                    contentColor = theme.colors.textPrimary,
                    borderColor = theme.colors.stroke,
                    borderWidth = if (theme.theme == JudeTheme.SUBMARINE) 2.dp else 1.dp,
                )
                SheetAction(
                    text = request.allowLabel,
                    onClick = { answer(true) },
                    modifier = Modifier.weight(1f),
                    fill = Brush.horizontalGradient(listOf(theme.colors.accent, theme.colors.accentAlt)),
                    contentColor = theme.colors.sendIcon,
                    borderColor = theme.colors.stroke,
                    borderWidth = if (theme.theme == JudeTheme.SUBMARINE) 2.dp else 0.dp,
                )
            }
        }
    }
}

/** The handle keeps the legacy 38x4dp mark; the sheet's own gestures do the dragging. */
@Composable
private fun SheetHandle(color: Color) {
    Box(
        modifier = Modifier
            .padding(top = dimensionResource(R.dimen.space_10), bottom = dimensionResource(R.dimen.space_20))
            .width(dimensionResource(R.dimen.sheet_handle_width))
            .height(dimensionResource(R.dimen.space_4))
            .clip(CircleShape)
            .background(color, CircleShape),
    )
}

@Composable
private fun SheetBody(request: ConfirmationRequest) {
    val theme = LocalJudeTheme.current
    val screenHeight = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    }
    val maxHeightInset = dimensionResource(R.dimen.confirmation_sheet_max_height_inset)
    val minHeight = dimensionResource(R.dimen.confirmation_sheet_min_height)
    val maxBodyHeight = (screenHeight - maxHeightInset).coerceAtLeast(minHeight)
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxBodyHeight)
            .verticalScroll(rememberScrollState()),
    ) {
        if (request.kind.isNotBlank()) {
            Text(
                text = request.kind.uppercase(locale),
                style = theme.type.meta.copy(
                    fontSize = textSizeResource(R.dimen.text_tiny),
                    letterSpacing = 0.16.em,
                ),
                color = theme.colors.textMuted,
            )
        }
        Text(
            text = request.title,
            style = theme.type.title.copy(fontSize = textSizeResource(R.dimen.text_sheet_title)),
            color = theme.colors.textPrimary,
            modifier = Modifier.padding(top = dimensionResource(R.dimen.space_6)),
        )
        if (request.summary.isNotBlank()) {
            Text(
                text = request.summary,
                style = theme.type.body.copy(
                    fontSize = textSizeResource(R.dimen.text_secondary),
                    lineHeight = 16.sp,
                ),
                color = theme.colors.textSecondary,
                modifier = Modifier.padding(top = dimensionResource(R.dimen.space_8)),
            )
        }
        if (request.fields.isNotEmpty()) {
            FieldBlock(fields = request.fields)
        }
        if (request.note.isNotBlank()) {
            NoteRow(note = request.note)
        }
    }
}

@Composable
private fun FieldBlock(fields: List<DetailFact>) {
    val theme = LocalJudeTheme.current
    val shape = RoundedCornerShape(
        when (theme.theme) {
            JudeTheme.SUBMARINE -> 12.dp
            JudeTheme.SEVEN_INCH -> 3.dp
            else -> 10.dp
        },
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_18))
            .clip(shape)
            .background(theme.colors.surfaceHigh, shape)
            .border(
                width = if (theme.theme == JudeTheme.SUBMARINE) 1.5.dp else 1.dp,
                color = theme.colors.stroke,
                shape = shape,
            ),
    ) {
        SelectionContainer {
            Column(Modifier.fillMaxWidth()) {
                fields.forEachIndexed { index, field ->
                    if (index > 0) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = theme.colors.stroke,
                        )
                    }
                    FieldRow(field)
                }
            }
        }
    }
}

@Composable
private fun FieldRow(field: DetailFact) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = dimensionResource(R.dimen.space_14),
                vertical = dimensionResource(R.dimen.space_10),
            ),
    ) {
        Text(
            text = field.label.uppercase(LocalConfiguration.current.locales[0]),
            style = theme.type.meta.copy(
                fontSize = textSizeResource(R.dimen.text_micro),
                letterSpacing = 0.14.em,
            ),
            color = theme.colors.link,
        )
        Text(
            text = field.value,
            style = theme.type.body.copy(
                fontSize = textSizeResource(R.dimen.text_secondary),
                lineHeight = 15.sp,
            ),
            color = theme.colors.textPrimary,
            modifier = Modifier.padding(top = dimensionResource(R.dimen.space_2)),
        )
    }
}

@Composable
private fun NoteRow(note: String) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_14)),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_info),
            contentDescription = null,
            tint = theme.colors.textMuted,
            modifier = Modifier
                .padding(top = dimensionResource(R.dimen.space_2))
                .size(dimensionResource(R.dimen.space_16)),
        )
        Spacer(Modifier.width(dimensionResource(R.dimen.space_10)))
        Text(
            text = note,
            style = theme.type.body.copy(
                fontSize = textSizeResource(R.dimen.text_meta),
                lineHeight = 14.sp,
            ),
            color = theme.colors.textMuted,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SheetAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fill: Brush,
    contentColor: Color,
    borderColor: Color,
    borderWidth: Dp,
) {
    val theme = LocalJudeTheme.current
    val border = if (borderWidth > 0.dp) Modifier.border(borderWidth, borderColor, CircleShape) else Modifier
    Box(
        modifier = modifier
            .height(dimensionResource(R.dimen.control_height))
            .clip(CircleShape)
            .background(fill, CircleShape)
            .then(border)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = theme.type.ui.copy(fontSize = textSizeResource(R.dimen.text_body_large)),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val previewRequest = ConfirmationRequest(
    title = "Send this message for you?",
    summary = "Jude wants to send a text message to Anna.",
    kind = "message",
    fields = listOf(
        DetailFact(label = "To", value = "Anna"),
        DetailFact(label = "Message", value = "Running ten minutes late."),
    ),
    note = "This sends from the phone's own messaging app.",
    allowLabel = "Allow once",
)

@Preview(showBackground = true)
@Composable
internal fun ConfirmationSheetPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    ConfirmationSheet(
        request = previewRequest,
        onResult = {},
        onDismiss = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun SheetHandlePreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    SheetHandle(color = Color(0xFF8A8A8A))
}

@Preview(showBackground = true)
@Composable
internal fun SheetBodyPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    SheetBody(request = previewRequest)
}

@Preview(showBackground = true)
@Composable
internal fun FieldBlockPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    FieldBlock(
        fields = listOf(
            DetailFact(label = "To", value = "Anna"),
            DetailFact(label = "When", value = "Tomorrow 09:00"),
        ),
    )
}

@Preview(showBackground = true)
@Composable
internal fun FieldRowPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    FieldRow(field = DetailFact(label = "To", value = "Anna"))
}

@Preview(showBackground = true)
@Composable
internal fun NoteRowPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    NoteRow(note = "This sends from the phone's own messaging app.")
}

@Preview(showBackground = true)
@Composable
internal fun SheetActionPreview() = JudeThemeWrapper(JudeTheme.SEVEN_INCH) {
    SheetAction(
        text = "Cancel",
        onClick = {},
        fill = SolidColor(Color(0xFF2A2A2A)),
        contentColor = Color.White,
        borderColor = Color(0xFF5A5A5A),
        borderWidth = 1.dp,
    )
}
