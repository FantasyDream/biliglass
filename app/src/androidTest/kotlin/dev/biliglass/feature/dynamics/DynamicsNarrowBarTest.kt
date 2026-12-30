package dev.biliglass.feature.dynamics

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.biliglass.data.dynamics.DynamicsFeedTab
import dev.biliglass.designsystem.theme.BiliGlassTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DynamicsNarrowBarTest {
    @get:Rule val rule = createComposeRule()

    @Test fun endTabsScrollIntoViewWithoutMovingSearchOrPublish() {
        val selected = mutableStateOf(DynamicsFeedTab.All)
        rule.setContent {
            BiliGlassTheme {
                Box(Modifier.width(300.dp)) {
                    DynamicsTopBar(
                        isLoggedIn = true,
                        tab = selected.value,
                        showSearch = true,
                        onTab = { selected.value = it },
                        onRefresh = {},
                        onPublish = {},
                        onSearch = {},
                    )
                }
            }
        }
        val search = rule.onNodeWithTag("dynamics_search").assertIsDisplayed()
        val publish = rule.onNodeWithTag("dynamics_publish").assertIsDisplayed()
        val searchBounds = search.getUnclippedBoundsInRoot()
        val publishBounds = publish.getUnclippedBoundsInRoot()
        for (target in listOf(DynamicsFeedTab.Recommend, DynamicsFeedTab.All)) {
            rule.runOnIdle { selected.value = target }
            rule.waitForIdle()
            rule.onNodeWithTag("dynamics_tab_" + target.id).assertIsSelected().assertIsDisplayed()
            assertEquals(searchBounds, search.getUnclippedBoundsInRoot())
            assertEquals(publishBounds, publish.getUnclippedBoundsInRoot())
        }
    }
}
