package dev.biliglass.feature.dynamics

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.biliglass.data.dynamics.DynamicsFeedTab
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.PagerTabLabel
import dev.biliglass.designsystem.scaffold.PagerTabRow
import dev.biliglass.designsystem.scaffold.PagerTabRowHeight
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles

@Composable
internal fun DynamicsTopBar(
    isLoggedIn: Boolean,
    tab: DynamicsFeedTab,
    showSearch: Boolean,
    onTab: (DynamicsFeedTab) -> Unit,
    onRefresh: () -> Unit,
    onPublish: () -> Unit,
    onSearch: () -> Unit,
    pagerPosition: () -> Float = { tab.ordinal.toFloat() },
) {
    GlassTopBar(
        title = null,
        actionsInCapsule = false,
        pinnedContent = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PagerTabRowHeight)
                    .semantics {
                        paneTitle = "动态"
                        if (isLoggedIn) {
                            customActions = listOf(CustomAccessibilityAction("刷新动态") {
                                onRefresh()
                                true
                            })
                        }
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isLoggedIn) {
                    DynamicsTabs(tab, pagerPosition, onTab, Modifier.weight(1f))
                } else {
                    Text("动态", style = TextStyles.title, color = ExtendedTheme.colors.text, modifier = Modifier.weight(1f))
                }
                if (showSearch) {
                    GlassIconButton(BiliIcons.Search, "搜索", onSearch, Modifier.testTag("dynamics_search"))
                }
                if (isLoggedIn) {
                    GlassIconButton(BiliIcons.Edit, "发布动态", onPublish, Modifier.testTag("dynamics_publish"))
                }
            }
        },
    )
}

@Composable
private fun DynamicsTabs(
    tab: DynamicsFeedTab,
    pagerPosition: () -> Float,
    onTab: (DynamicsFeedTab) -> Unit,
    modifier: Modifier,
) {
    val tabs = DynamicsFeedTab.entries
    val requesters = remember { List(tabs.size) { BringIntoViewRequester() } }
    val scroll = rememberScrollState()
    val labelWidth = with(LocalDensity.current) { TextStyles.body.fontSize.toDp() * 2 }
    BoxWithConstraints(modifier) {
        // Keep the action buttons stationary when the labels need more than the available width.
        val width = maxOf(maxWidth, maxOf(48.dp, labelWidth + 12.dp) * tabs.size)
        PagerTabRow(
            tabCount = tabs.size,
            selectedIndex = tab.ordinal,
            pagerPosition = pagerPosition,
            onSelect = { onTab(tabs[it]) },
            modifier = Modifier.horizontalScroll(scroll).width(width),
            horizontalPadding = 0.dp,
            tabPadding = 4.dp,
            tabTag = { "dynamics_tab_" + tabs[it].id },
            tabModifier = { index, _ -> Modifier.bringIntoViewRequester(requesters[index]) },
        ) { index, _, emphasis ->
            PagerTabLabel(tabs[index].label, emphasis)
        }
        LaunchedEffect(tab, maxWidth, width) {
            requesters[tab.ordinal].bringIntoView()
        }
    }
}
