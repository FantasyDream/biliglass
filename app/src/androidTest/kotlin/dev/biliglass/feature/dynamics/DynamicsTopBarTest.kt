package dev.biliglass.feature.dynamics

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.unit.dp
import dev.biliglass.data.dynamics.DynamicsFeedTab
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.PagerTabRowHeight
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.theme.BiliGlassTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DynamicsTopBarTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun loggedInPinnedBarShowsSixCategoriesAndActionsWithoutTitleOrFilter() {
        rule.setContent {
            BiliGlassTheme {
                DynamicsTopBar(
                    isLoggedIn = true,
                    tab = DynamicsFeedTab.All,
                    showSearch = true,
                    onTab = {},
                    onRefresh = {},
                    onPublish = {},
                    onSearch = {},
                )
            }
        }

        val bar = rule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "动态"),
        )
        bar.assertHeightIsEqualTo(PagerTabRowHeight)
        val barCenterY = bar.centerY()

        rule.onNodeWithText("动态").assertDoesNotExist()
        rule.onNodeWithTag("dynamics_filter").assertDoesNotExist()
        rule.onNodeWithContentDescription("筛选动态").assertDoesNotExist()
        rule.onNodeWithTag("dynamics_type_all").assertDoesNotExist()
        rule.onNodeWithTag("dynamics_clear_author").assertDoesNotExist()

        DynamicsFeedTab.entries.forEach { type ->
            val tabNode = rule.onNodeWithTag("dynamics_tab_${type.id}").assertExists()
            rule.onNodeWithText(type.label).assertExists()
            if (type == DynamicsFeedTab.All) tabNode.assertIsSelected() else tabNode.assertIsNotSelected()
        }
        val activeTab = rule.onNodeWithTag("dynamics_tab_all")
            .assertIsDisplayed()
            .assertIsSelected()
        assertEquals(barCenterY, activeTab.centerY(), 1f)

        val publish = rule.onNodeWithTag("dynamics_publish").assertExists().assertIsDisplayed()
        assertEquals(barCenterY, publish.centerY(), 1f)
        rule.onNodeWithContentDescription("发布动态").assertIsDisplayed()
        val search = rule.onNodeWithTag("dynamics_search").assertExists().assertIsDisplayed()
        assertEquals(barCenterY, search.centerY(), 1f)
        rule.onNodeWithContentDescription("搜索").assertIsDisplayed()
        rule.onNodeWithText("发布").assertDoesNotExist()
    }

    @Test
    fun pinnedBarStaysVisibleWithoutTitleAfterScrolling() {
        lateinit var list: LazyListState
        lateinit var scope: CoroutineScope
        rule.setContent {
            BiliGlassTheme {
                list = rememberLazyListState()
                scope = rememberCoroutineScope()
                GlassScaffold(
                    topBar = {
                        DynamicsTopBar(
                            isLoggedIn = true,
                            tab = DynamicsFeedTab.All,
                            showSearch = true,
                            onTab = {},
                            onRefresh = {},
                            onPublish = {},
                            onSearch = {},
                        )
                    },
                ) { padding ->
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().pageScroll(list),
                        contentPadding = padding,
                    ) {
                        items(100) { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }
        }

        val distance = with(rule.density) { 400.dp.toPx() }
        rule.runOnIdle { scope.launch { list.scrollBy(distance) } }
        rule.waitForIdle()
        rule.runOnIdle {
            assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)
        }

        rule.onNodeWithText("动态").assertDoesNotExist()
        rule.onNodeWithTag("dynamics_filter").assertDoesNotExist()
        rule.onNodeWithContentDescription("筛选动态").assertDoesNotExist()
        DynamicsFeedTab.entries.forEach { type ->
            val tabNode = rule.onNodeWithTag("dynamics_tab_${type.id}").assertExists()
            if (type == DynamicsFeedTab.All) tabNode.assertIsSelected() else tabNode.assertIsNotSelected()
        }
        rule.onNodeWithTag("dynamics_tab_all").assertIsDisplayed()
        rule.onNodeWithTag("dynamics_publish").assertIsDisplayed()
        rule.onNodeWithTag("dynamics_search").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun loggedInDispatchesTabReselectRefreshPublishAndSearch() {
        val tabSelections = CopyOnWriteArrayList<DynamicsFeedTab>()
        val refreshCalls = AtomicInteger()
        val publishCalls = AtomicInteger()
        val searchCalls = AtomicInteger()

        rule.setContent {
            BiliGlassTheme {
                var selected by remember { mutableStateOf(DynamicsFeedTab.All) }
                DynamicsTopBar(
                    isLoggedIn = true,
                    tab = selected,
                    showSearch = true,
                    onTab = { next ->
                        selected = next
                        tabSelections += next
                    },
                    onRefresh = { refreshCalls.incrementAndGet() },
                    onPublish = { publishCalls.incrementAndGet() },
                    onSearch = { searchCalls.incrementAndGet() },
                    pagerPosition = { selected.ordinal + 0.25f },
                )
            }
        }

        rule.onNodeWithTag("dynamics_tab_video").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("dynamics_tab_video").assertIsSelected()
        rule.onNodeWithText("动态 · ${DynamicsFeedTab.Video.label}").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(listOf(DynamicsFeedTab.Video), tabSelections.toList())
            assertEquals(0, refreshCalls.get())
        }

        rule.onNodeWithTag("dynamics_tab_video").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(
                listOf(DynamicsFeedTab.Video, DynamicsFeedTab.Video),
                tabSelections.toList(),
            )
            assertEquals(0, refreshCalls.get())
        }

        rule.onNodeWithTag("dynamics_filter").assertDoesNotExist()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "动态"))
            .performCustomAccessibilityActionWithLabel("刷新动态")
        rule.onNodeWithTag("dynamics_publish").performClick()
        rule.onNodeWithContentDescription("搜索").performClick()
        rule.runOnIdle {
            assertEquals(1, refreshCalls.get())
            assertEquals(1, publishCalls.get())
            assertEquals(1, searchCalls.get())
        }
    }

    @Test
    fun guestKeepsDynamicsTitleWithoutTabsActionsOrFilter() {
        rule.setContent {
            BiliGlassTheme {
                DynamicsTopBar(
                    isLoggedIn = false,
                    tab = DynamicsFeedTab.All,
                    showSearch = false,
                    onTab = {},
                    onRefresh = {},
                    onPublish = {},
                    onSearch = {},
                )
            }
        }

        rule.onNodeWithText("动态").assertIsDisplayed()
        rule.onNodeWithTag("dynamics_filter").assertDoesNotExist()
        rule.onNodeWithContentDescription("筛选动态").assertDoesNotExist()
        DynamicsFeedTab.entries.forEach { type ->
            rule.onNodeWithTag("dynamics_tab_${type.id}").assertDoesNotExist()
            rule.onNodeWithTag("dynamics_type_${type.id}").assertDoesNotExist()
        }
        rule.onNodeWithTag("dynamics_publish").assertDoesNotExist()
        rule.onNodeWithTag("dynamics_search").assertDoesNotExist()
        rule.onNodeWithContentDescription("搜索").assertDoesNotExist()
        rule.onNodeWithContentDescription("发布动态").assertDoesNotExist()
    }

    private fun SemanticsNodeInteraction.centerY(): Float {
        val bounds = getUnclippedBoundsInRoot()
        return (bounds.top.value + bounds.bottom.value) / 2f
    }
}
