package dev.biliglass.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.scaffold.LocalPagerGestureInProgress
import dev.biliglass.designsystem.scaffold.PagerTabRow
import dev.biliglass.designsystem.scaffold.PullRefreshBox
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class HomeGestureTest {
    @get:Rule val rule = createComposeRule()

    @Test fun pullRefreshAndPartialSwipeAreIndependent() {
        var refreshes = 0
        var emphasis = 0f
        rule.setContent {
            BiliGlassTheme {
                val pager = rememberPagerState { 2 }
                Column {
                    PagerTabRow(2, pager.settledPage, { pager.currentPage + pager.currentPageOffsetFraction }, {}) { i, _, fraction ->
                        if (i == 1) SideEffect { emphasis = fraction }
                        Text(if (i == 0) "推荐" else "热门")
                    }
                    CompositionLocalProvider(LocalPagerGestureInProgress provides pager.isScrollInProgress) {
                        HorizontalPager(pager, Modifier.fillMaxSize().testTag("pager")) {
                            PullRefreshBox(false, { refreshes++ }) {
                                LazyColumn(Modifier.fillMaxSize()) {
                                    items(50) { Text("内容 $it", Modifier.fillMaxWidth().height(70.dp)) }
                                }
                            }
                        }
                    }
                }
            }
        }
        val page = rule.onNodeWithTag("pager")
        page.performTouchInput {
            down(center)
            moveBy(Offset(-width * .1f, 0f))
            moveBy(Offset(-width * .25f, 0f))
        }
        rule.runOnIdle {
            assertTrue("未松手时的高亮权重 $emphasis", emphasis in .1f.. .49f)
            assertEquals(0, refreshes)
        }
        page.performTouchInput { moveTo(center, 300); up() }
        rule.runOnIdle { assertEquals(0f, emphasis, .01f) }
        page.performTouchInput { swipeDown() }
        rule.runOnIdle { assertEquals(1, refreshes) }
    }
}
