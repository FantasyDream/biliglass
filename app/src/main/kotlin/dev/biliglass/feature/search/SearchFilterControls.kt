package dev.biliglass.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.biliglass.data.search.SearchArticleZone
import dev.biliglass.data.search.SearchContentType
import dev.biliglass.data.search.SearchDuration
import dev.biliglass.data.search.SearchOrder
import dev.biliglass.data.search.SearchPubTime
import dev.biliglass.data.search.SearchUserOrder
import dev.biliglass.data.search.SearchUserType
import dev.biliglass.data.search.SearchZone
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassAnchoredPopover
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles

internal val SearchContentType.hasSecondaryFilters: Boolean
    get() = this == SearchContentType.All ||
        this == SearchContentType.Video ||
        this == SearchContentType.User ||
        this == SearchContentType.Article

internal fun SearchUiState.activeFilterCount(): Int = when (type) {
    SearchContentType.All, SearchContentType.Video -> listOf(
        order != SearchOrder.Default,
        durationFilter != SearchDuration.All,
        zoneFilter != SearchZone.All,
        pubTime != SearchPubTime.All,
    ).count { it }
    SearchContentType.User -> listOf(
        userOrder != SearchUserOrder.Default,
        userType != SearchUserType.All,
    ).count { it }
    SearchContentType.Article -> listOf(
        order != SearchOrder.Default,
        articleZone != SearchArticleZone.All,
    ).count { it }
    else -> 0
}

/** Type tabs and per-type controls backed by real query parameters. */
@Composable
fun SearchFilterControls(
    state: SearchUiState,
    onType: (SearchContentType) -> Unit,
    onOrder: (SearchOrder) -> Unit,
    onDuration: (SearchDuration) -> Unit,
    onZone: (SearchZone) -> Unit,
    onPubTime: (SearchPubTime) -> Unit,
    onApplyVideoFilters: ((SearchPubTime, SearchDuration, SearchZone) -> Unit)? = null,
    onUserOrder: (SearchUserOrder) -> Unit,
    onUserType: (SearchUserType) -> Unit,
    onArticleZone: (SearchArticleZone) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().testTag("search_filters")) {
        SearchTypeTabs(state = state, onType = onType)
        SearchSecondaryFilters(
            state = state,
            onOrder = onOrder,
            onDuration = onDuration,
            onZone = onZone,
            onPubTime = onPubTime,
            onApplyVideoFilters = onApplyVideoFilters,
            onUserOrder = onUserOrder,
            onUserType = onUserType,
            onArticleZone = onArticleZone,
            onReset = onReset,
        )
    }
}

@Composable
fun SearchTypeTabs(
    state: SearchUiState,
    onType: (SearchContentType) -> Unit,
    modifier: Modifier = Modifier,
    selectedType: SearchContentType = state.type,
    compactFilterCount: Int = 0,
    onCompactFilterClick: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    val types = SearchContentType.entries
    Column(modifier = modifier.fillMaxWidth().background(colors.background)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                types.forEach { type ->
                    val selected = type == selectedType
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onType(type) },
                            )
                            .padding(horizontal = 8.dp)
                            .testTag("search_type_${type.wire}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = type.label,
                            style = TextStyles.label.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (selected) colors.text else colors.textSecondary,
                            maxLines = 1,
                        )
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(18.dp)
                                    .height(2.dp)
                                    .clip(Corners.full)
                                    .background(colors.accent),
                            )
                        }
                    }
                }
            }
            if (compactFilterCount > 0 && onCompactFilterClick != null) {
                Box(
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .heightIn(min = 48.dp)
                        .clip(Corners.full)
                        .background(colors.accent, Corners.full)
                        .clickable(role = Role.Button, onClick = onCompactFilterClick)
                        .padding(horizontal = 10.dp)
                        .testTag("search_compact_filters"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "筛选 $compactFilterCount",
                        style = TextStyles.footnote.copy(fontWeight = FontWeight.Medium),
                        color = colors.onAccent,
                        maxLines = 1,
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.divider))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSecondaryFilters(
    state: SearchUiState,
    onOrder: (SearchOrder) -> Unit,
    onDuration: (SearchDuration) -> Unit,
    onZone: (SearchZone) -> Unit,
    onPubTime: (SearchPubTime) -> Unit,
    onApplyVideoFilters: ((SearchPubTime, SearchDuration, SearchZone) -> Unit)? = null,
    onUserOrder: (SearchUserOrder) -> Unit,
    onUserType: (SearchUserType) -> Unit,
    onArticleZone: (SearchArticleZone) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.type.hasSecondaryFilters) return
    val colors = ExtendedTheme.colors
    var showFilterSheet by remember { mutableStateOf(false) }
    val extraVideoFilters = listOf(
        state.durationFilter != SearchDuration.All,
        state.zoneFilter != SearchZone.All,
        state.pubTime != SearchPubTime.All,
    ).count { it }

    Column(modifier = modifier.fillMaxWidth().background(colors.background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.type == SearchContentType.User) {
                FilterDropdownChip(
                    label = state.userOrder.label,
                    active = state.userOrder != SearchUserOrder.Default,
                    options = SearchUserOrder.entries,
                    selected = state.userOrder,
                    optionLabel = { it.label },
                    onSelect = onUserOrder,
                    sorting = true,
                )
            } else {
                FilterDropdownChip(
                    label = state.order.label,
                    active = state.order != SearchOrder.Default,
                    options = if (state.type == SearchContentType.Article) SearchOrder.articleOrder else SearchOrder.videoOrder,
                    selected = state.order,
                    optionLabel = { it.label },
                    onSelect = onOrder,
                    sorting = true,
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.hasActiveFilters) {
                Text(
                    text = "重置",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onReset)
                        .padding(horizontal = 4.dp, vertical = 10.dp)
                        .testTag("search_filter_reset"),
                )
            }
            when (state.type) {
                SearchContentType.All, SearchContentType.Video -> {
                    val active = extraVideoFilters > 0
                    val tint = if (active) colors.onInvertChip else colors.text
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .hyperOsControlSurface(shape = Corners.full, selected = active)
                            .clickable(role = Role.Button) { showFilterSheet = true }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(BiliIcons.Filter, null, Modifier.size(16.dp), tint = tint)
                        Text(
                            text = if (active) "筛选 · $extraVideoFilters" else "筛选",
                            style = TextStyles.footnote,
                            color = tint,
                        )
                    }
                }
                SearchContentType.User -> FilterDropdownChip(
                    label = if (state.userType != SearchUserType.All) state.userType.label else "用户类型",
                    active = state.userType != SearchUserType.All,
                    options = SearchUserType.entries,
                    selected = state.userType,
                    optionLabel = { it.label },
                    onSelect = onUserType,
                )
                SearchContentType.Article -> FilterDropdownChip(
                    label = if (state.articleZone != SearchArticleZone.All) state.articleZone.label else "分区",
                    active = state.articleZone != SearchArticleZone.All,
                    options = SearchArticleZone.entries,
                    selected = state.articleZone,
                    optionLabel = { it.label },
                    onSelect = onArticleZone,
                )
                else -> Unit
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.divider))
    }

    if (showFilterSheet) {
        var draftPubTime by remember(state.type, state.pubTime) { mutableStateOf(state.pubTime) }
        var draftDuration by remember(state.type, state.durationFilter) { mutableStateOf(state.durationFilter) }
        var draftZone by remember(state.type, state.zoneFilter) { mutableStateOf(state.zoneFilter) }
        GlassDialog(
            title = "筛选条件",
            onDismiss = { showFilterSheet = false },
            actions = {
                GlassButton(
                    text = "重置",
                    prominent = false,
                    onClick = {
                        draftPubTime = SearchPubTime.All
                        draftDuration = SearchDuration.All
                        draftZone = SearchZone.All
                    },
                )
                GlassButton(
                    text = "应用",
                    onClick = {
                        if (onApplyVideoFilters != null) {
                            onApplyVideoFilters(draftPubTime, draftDuration, draftZone)
                        } else {
                            if (draftPubTime != state.pubTime) onPubTime(draftPubTime)
                            if (draftDuration != state.durationFilter) onDuration(draftDuration)
                            if (draftZone != state.zoneFilter) onZone(draftZone)
                        }
                        showFilterSheet = false
                    },
                )
            },
        ) {
            Text("发布时间", style = TextStyles.footnote, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchPubTime.entries.forEach { item ->
                    GlassChip(
                        text = item.label,
                        selected = draftPubTime == item,
                        onClick = { draftPubTime = item },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("内容时长", style = TextStyles.footnote, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchDuration.entries.forEach { item ->
                    GlassChip(
                        text = item.label,
                        selected = draftDuration == item,
                        onClick = { draftDuration = item },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("内容分区", style = TextStyles.footnote, color = colors.textSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchZone.entries.forEach { item ->
                    GlassChip(
                        text = item.label,
                        selected = draftZone == item,
                        onClick = { draftZone = item },
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> FilterDropdownChip(
    label: String,
    active: Boolean,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    sorting: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val tint = if (active && !sorting) colors.onInvertChip else colors.text
    Box {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .then(if (sorting) Modifier else Modifier.hyperOsControlSurface(shape = Corners.full, selected = active))
                .clickable(role = Role.Button) { expanded = true }
                .padding(horizontal = if (sorting) 0.dp else 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (sorting) Icon(BiliIcons.Sort, null, Modifier.size(18.dp), tint = tint)
            Text(
                text = label,
                style = TextStyles.footnote.copy(fontWeight = if (sorting || active) FontWeight.Medium else FontWeight.Normal),
                color = tint,
                maxLines = 1,
            )
            Icon(BiliIcons.ChevronDown, null, Modifier.size(14.dp), tint = tint)
        }
        GlassAnchoredPopover(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            alignment = if (sorting) Alignment.TopStart else Alignment.TopEnd,
        ) {
            options.forEach { option ->
                GlassDropdownItem(
                    text = optionLabel(option),
                    onClick = {
                        expanded = false
                        if (option != selected) onSelect(option)
                    },
                    selected = option == selected,
                )
            }
        }
    }
}
