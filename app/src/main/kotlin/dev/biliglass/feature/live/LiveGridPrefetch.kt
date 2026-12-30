package dev.biliglass.feature.live

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import dev.biliglass.data.live.LiveRoomCard
import kotlinx.coroutines.flow.first

@Composable
internal fun LiveGridPrefetch(
    grid: LazyGridState,
    cards: List<LiveRoomCard>,
    enabled: Boolean,
    onLoadMore: () -> Unit,
) {
    if (!enabled || cards.isEmpty()) return
    val load = rememberUpdatedState(onLoadMore)
    LaunchedEffect(grid, cards) {
        snapshotFlow {
            val layout = grid.layoutInfo
            // Filter rows and footers have non-room keys and must not count towards the threshold.
            val lastRoom = layout.visibleItemsInfo.lastOrNull { it.key is Long }?.key as? Long
            nearLiveGridEnd(cards, lastRoom, layout.maxSpan)
        }.first { it }
        load.value()
    }
}

internal fun nearLiveGridEnd(cards: List<LiveRoomCard>, lastRoom: Long?, columns: Int): Boolean {
    if (lastRoom == null) return false
    val first = (cards.lastIndex - 3 * columns.coerceAtLeast(1)).coerceAtLeast(0)
    return (first..cards.lastIndex).any { cards[it].roomId == lastRoom }
}
