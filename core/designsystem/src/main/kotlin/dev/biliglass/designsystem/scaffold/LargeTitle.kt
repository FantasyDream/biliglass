package dev.biliglass.designsystem.scaffold

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp

internal const val LargeTitleScale = 1.5f
internal val LargeTitleTop = 4.dp
internal val LargeTitleBottom = 12.dp
internal val LargeTitleStart = 16.dp

/** A page's large title: big at the top, below the bar, shrinking into the bar as content scrolls. */
@Stable
class LargeTitleState internal constructor(
    private val lineHeight: Int,
    internal val topPx: Float,
    private val bottomPx: Float,
    internal val startPx: Float,
) {
    val height: Int get() = (topPx + titleHeight + bottomPx).toInt()
    internal val titleHeight: Float get() = lineHeight * LargeTitleScale
}

internal object LargeTitleAnchor

val LocalLargeTitle = compositionLocalOf<LargeTitleState?> { null }
