package dev.nezha.nook.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/**
 * App-wide dropdown menu: rounded, and placed right next to its button. Material's DropdownMenu keeps a 48dp
 * margin from the window edges, which left a big gap above the bottom bar. Use DropdownMenuItem inside.
 * [focusable] = false keeps the keyboard up when opened from a text field.
 */
@Composable
fun NookMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    focusable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    // A non-focusable popup doesn't get Back; without this Back would act on the page/app instead.
    androidx.activity.compose.BackHandler(onBack = onDismissRequest)
    val density = LocalDensity.current
    val position = remember(density) { with(density) { NextToAnchor(gap = 6.dp.roundToPx(), margin = 8.dp.roundToPx()) } }
    Popup(popupPositionProvider = position, onDismissRequest = onDismissRequest, properties = PopupProperties(focusable = focusable)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                Modifier.width(IntrinsicSize.Max).widthIn(min = 160.dp, max = 300.dp)
                    .verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
                content = content,
            )
        }
    }
}

/** Below the anchor if it fits, otherwise above it; left-aligned to the anchor, kept inside the window. */
private class NextToAnchor(private val gap: Int, private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = anchorBounds.left.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
        val below = anchorBounds.bottom + gap
        val y = if (below + popupContentSize.height <= windowSize.height - margin) below
        else (anchorBounds.top - gap - popupContentSize.height).coerceAtLeast(margin)
        return IntOffset(x, y)
    }
}
