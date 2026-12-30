package dev.biliglass.feature.shell

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import dev.biliglass.data.storage.AppNavigationStyle

enum class WidthClass { Compact, Medium, Expanded }

/** Window breakpoints: <600 compact, 600-839 medium, >=840 expanded list/detail. */
@Immutable
data class WindowLayout(
    val widthDp: Float,
    val heightDp: Float,
    val widthClass: WidthClass,
    val showBottomBar: Boolean,
    val showRail: Boolean,
    val twoPane: Boolean,
) {
    companion object {
        fun forSize(
            widthDp: Float,
            heightDp: Float,
            navigationStyle: AppNavigationStyle = AppNavigationStyle.Auto,
        ): WindowLayout {
            val widthClass = when {
                widthDp < 600f -> WidthClass.Compact
                widthDp < 840f -> WidthClass.Medium
                else -> WidthClass.Expanded
            }
            val compactHeight = heightDp < 480f
            val showBottomBar = when (navigationStyle) {
                AppNavigationStyle.Auto -> widthClass == WidthClass.Compact
                AppNavigationStyle.BottomBar -> true
                AppNavigationStyle.Rail -> false
            }
            return WindowLayout(
                widthDp = widthDp,
                heightDp = heightDp,
                widthClass = widthClass,
                showBottomBar = showBottomBar,
                showRail = !showBottomBar,
                twoPane = widthClass == WidthClass.Expanded && !compactHeight,
            )
        }
    }
}

fun WindowLayout.gutterDp(): Dp = androidx.compose.ui.unit.Dp(if (widthClass == WidthClass.Compact) 16f else 24f)
