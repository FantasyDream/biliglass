package dev.biliglass.designsystem.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector

@Immutable
data class PeekMenuItem(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
)

@Immutable
data class PeekMenuSection(
    val items: List<PeekMenuItem>,
    val compact: Boolean = false,
)

@Immutable
data class PeekMenuModel(
    val sections: List<PeekMenuSection>,
) {
    val isEmpty: Boolean get() = sections.all { it.items.isEmpty() }
}

@Immutable
data class PeekRequest(
    val sequence: Long,
    val occurrenceId: String,
    val accountId: Long?,
    val mediaId: Long?,
    val bvid: String?,
    val sourceRect: Rect,
    val pressPoint: Offset,
    val menu: PeekMenuModel,
    val onAction: (String) -> Unit,
    val onDismiss: () -> Unit = {},
    val onOpen: () -> Unit = {},
    val preview: @Composable () -> Unit,
)
