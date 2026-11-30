package dev.jude.assistant.ui.components

import androidx.annotation.DimenRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Reads an `sp` dimension resource as a [TextUnit]. `dimensionResource` resolves an `sp` value into
 * scaled pixels and hands it back as [androidx.compose.ui.unit.Dp], which a font size would then
 * scale a second time; dividing by the scaled density keeps the resource's value in `sp`.
 */
@Composable
internal fun textSizeResource(@DimenRes id: Int): TextUnit {
    val resources = LocalResources.current
    val density = LocalDensity.current
    return remember(id, density, resources) {
        (resources.getDimension(id) / density.density / density.fontScale).sp
    }
}
