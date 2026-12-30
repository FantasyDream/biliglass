package dev.biliglass.feature.feed

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.biliglass.data.feed.FeedItem
import kotlin.math.floor

/** Grid columns from available width, page gutters, spacing and preferred card width; at least one. */
fun gridColumnsFor(
    widthDp: Float,
    gutterDp: Float,
    spacingDp: Float = 12f,
    minCardWidthDp: Float = 156f,
    largeText: Boolean = false,
): Int {
    val usable = widthDp - gutterDp * 2
    if (usable <= 0f) return 1
    val minimum = if (largeText) maxOf(minCardWidthDp, 220f) else minCardWidthDp
    val columns = floor((usable + spacingDp) / (minimum + spacingDp)).toInt()
    return columns.coerceAtLeast(1)
}

/** Content width available to a card after page gutters and the collapsed grid spacing. */
fun gridCardWidthDp(widthDp: Float, gutterDp: Float, columns: Int, spacingDp: Float = 12f): Float {
    val safeColumns = columns.coerceAtLeast(1)
    return ((widthDp - gutterDp * 2 - spacingDp * (safeColumns - 1)) / safeColumns).coerceAtLeast(0f)
}

enum class FeedLayoutMode { Grid, HorizontalRows }

/** Result of restoring a saved scroll anchor against the current (possibly filtered) list. */
data class AnchorRestore(val index: Int, val offset: Int)

/**
 * Restores a saved anchor. If the exact occurrence id is gone, falls back to the same position or
 * the nearest earlier item, and drops the stale pixel offset.
 */
fun resolveAnchor(items: List<FeedItem>, savedIndex: Int, savedId: String?, savedOffset: Int): AnchorRestore {
    if (items.isEmpty()) return AnchorRestore(0, 0)
    if (savedId != null) {
        val exact = items.indexOfFirst { it.occurrenceId == savedId }
        if (exact >= 0) return AnchorRestore(exact, savedOffset.coerceAtLeast(0))
    }
    val fallback = savedIndex.coerceIn(0, items.lastIndex)
    return AnchorRestore(fallback, 0)
}

fun gutterFor(widthDp: Float): Float = if (widthDp < 600f) 16f else 24f

/** Survives detail pushes and root-tab switches for the home feed. */
@Stable
class FeedAnchorStore {
    var index by mutableIntStateOf(0)
    var id by mutableStateOf<String?>(null)
    var offset by mutableIntStateOf(0)
    var restored by mutableStateOf(false)
}

/** Persisted scroll anchor handed to the home feed on first composition. */
data class FeedAnchorConfig(
    val index: Int = 0,
    val id: String? = null,
    val offset: Int = 0,
)
