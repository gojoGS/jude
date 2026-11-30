package dev.jude.assistant.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.assistant.ui.theme.judeBackdrop

/** The hairline around the back affordance, matching the stroke of `bg_icon_surface`. */
private const val BACK_HAIRLINE_ALPHA = 0.22f

/**
 * The shared screen frame without scrolling: painted backdrop, status and cutout insets, and an
 * optional serif title with a back affordance. [content] is a plain column, so a screen whose body
 * is a `LazyColumn` can own its own scrolling; use [JudeScreen] when the body is a short column
 * that should scroll as a whole.
 */
@Composable
fun JudeScaffold(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalJudeTheme.current
    Box(modifier = modifier.fillMaxSize().judeBackdrop()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            if (title != null || onBack != null) {
                val headerHeight = dimensionResource(R.dimen.ui_header_height)
                val headerPadding = dimensionResource(R.dimen.ui_screen_header_horizontal)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(headerHeight)
                        .padding(horizontal = headerPadding),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    onBack?.let { back ->
                        BackAffordance(onBack = back)
                        Spacer(Modifier.width(dimensionResource(R.dimen.space_16)))
                    }
                    title?.let {
                        Text(
                            text = it,
                            style = theme.type.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                content = content,
            )
        }
    }
}

/**
 * [JudeScaffold] plus a vertically scrolling content column with the screen's body insets. Never
 * place a `LazyColumn` inside it: the lazy list would measure against infinite height.
 */
@Composable
fun JudeScreen(
    title: String?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    JudeScaffold(title = title, onBack = onBack, modifier = modifier) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = dimensionResource(R.dimen.ui_screen_horizontal),
                    end = dimensionResource(R.dimen.ui_screen_horizontal),
                    bottom = dimensionResource(R.dimen.ui_screen_bottom),
                ),
            content = content,
        )
    }
}

@Composable
private fun BackAffordance(onBack: () -> Unit) {
    val theme = LocalJudeTheme.current
    val label = stringResource(R.string.jude_ui_back)
    val target = dimensionResource(R.dimen.ui_back_target)
    Box(
        modifier = Modifier
            .size(target)
            .clip(CircleShape)
            .background(color = theme.colors.surfaceHigh, shape = CircleShape)
            .border(
                width = 1.dp,
                color = theme.colors.textMuted.copy(alpha = BACK_HAIRLINE_ALPHA),
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                onClick = onBack,
            )
            .semantics {
                role = Role.Button
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_back),
            contentDescription = null,
            tint = theme.colors.textPrimary,
        )
    }
}
