package dev.biliglass.feature.live

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import dev.biliglass.data.live.LiveRoomCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LiveGridPrefetchTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun prefetchesOnceBeforeEndAndRearmsForNextPage() {
        var cards by mutableStateOf(rooms(20))
        var calls = 0
        rule.setContent {
            val grid = rememberLazyGridState()
            LiveGridPrefetch(grid, cards, enabled = true) { calls++ }
            LazyVerticalGrid(GridCells.Fixed(2), Modifier.height(200.dp).testTag("grid"), state = grid) {
                item(key = "filters", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(50.dp)) }
                items(cards, key = { it.roomId }) { Spacer(Modifier.height(100.dp)) }
            }
        }
        rule.runOnIdle { assertEquals(0, calls) }
        val grid = rule.onNodeWithTag("grid")
        grid.performScrollToIndex(11)
        rule.runOnIdle { assertEquals(1, calls) }
        grid.performScrollToIndex(15)
        rule.runOnIdle {
            assertEquals(1, calls)
            cards = rooms(40)
        }
        rule.runOnIdle { assertEquals(1, calls) }
        grid.performScrollToIndex(31)
        rule.runOnIdle { assertEquals(2, calls) }
    }

    private fun rooms(count: Int) = (1..count).map {
        LiveRoomCard(roomId = it.toLong(), title = "直播 $it", uname = "主播 $it")
    }
}
