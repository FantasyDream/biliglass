package dev.biliglass.feature.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentColor
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.glass.glassFrost
import dev.biliglass.designsystem.glass.translucentGlass
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.LocalMotionConfig
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import kotlin.math.roundToInt

data class NavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badge: Int = 0,
)

val RootNavItems: List<NavItem> = listOf(
    NavItem("home", "首页", BiliIcons.Home),
    NavItem("live", "直播", BiliIcons.Live),
    NavItem("dynamics", "动态", BiliIcons.Dynamic),
    NavItem("mine", "我的", BiliIcons.Person),
)

internal val FloatingNavFootprint = 72.dp
private val NavPillPadding = 4.dp
private val NavItemWidth = 64.dp
private val NavItemHeight = 48.dp
private val NavItemHeightCompact = 38.dp
private val NavItemWidthCompact = 50.dp
private val NavItemMinWidth = 48.dp
private val NavPillMargin = 14.dp
private val NavGroupGap = 10.dp
private val NavGroupGapNarrow = 8.dp
private val NavSearchDiameter = 56.dp
private val NavSearchDiameterNarrow = 52.dp
private val MergedPillWidth = 64.dp
private val MergedPillHeight = 48.dp
private val MergedSearchSize = 48.dp
private val MergedEndMargin = 16.dp
private val MergedIconGlyph = 21.dp
private val MergedChevronSize = 12.dp
private val NavIconSize = 23.dp
private val NavIconGlyph = 21.dp
// Fade the other tabs before moving the selected item through their positions.
private const val TabFadeEnd = 0.36f
private fun mergeTravel(progress: Float) = ((progress - TabFadeEnd) / (1f - TabFadeEnd)).coerceIn(0f, 1f)
private fun tabsOpacity(progress: Float) = (1f - progress / TabFadeEnd).coerceIn(0f, 1f)
private val NavLabelHeight = 14.dp
private val NavBaseline = 60.dp
private val NavPillShape = SmoothCornerShape.Capsule
private const val NavBubbleAlphaLight = 0.085f
private const val NavBubbleAlphaDark = 0.18f

@Composable
private fun NavigationSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = ExtendedTheme.colors
    val frost = glassFrost()
    val tint = if (colors.isNightMode) 0.56f else 0.49f
    Box(
        modifier = modifier.translucentGlass(
            shape = NavPillShape,
            alpha = (tint + (frost - 1f) * 0.18f).coerceIn(0.36f, 0.78f),
            blur = 11.dp * frost,
        ),
    ) { content() }
}

/** Floating bottom navigation capsule with a moving indicator bubble and merged double-key mode. */
@Composable
fun FloatingNavBar(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onReselected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    foldFraction: () -> Float = { 0f },
    mergeFraction: () -> Float = { 0f },
    onExpand: () -> Unit = {},
    onSearch: () -> Unit,
) {
    if (items.isEmpty()) return
    val colors = ExtendedTheme.colors
    val safeSelectedIndex = selectedIndex.coerceIn(0, items.lastIndex)
    val indicator = animateFloatAsState(safeSelectedIndex.toFloat(), LocalMotionConfig.current.selection(), label = "navIndicator")
    val mergeState = rememberUpdatedState(mergeFraction)
    val merged by remember {
        derivedStateOf { mergeState.value() >= TabFadeEnd }
    }
    val current = items[safeSelectedIndex]
    val currentLabel = current.label + if (current.badge > 0) "，${current.badge} 条未读" else ""
    val navInsets = WindowInsets.navigationBars
    val systemTint = colors.background
    val nightMode = colors.isNightMode
    val pillInteraction = remember { MutableInteractionSource() }
    val searchPress = remember { MutableInteractionSource() }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                // Fade only into the system navigation inset. The empty dock area remains clear.
                val bottom = navInsets.getBottom(this).toFloat()
                if (bottom > 0f) {
                    val threeButton = bottom >= 36.dp.toPx()
                    val midAlpha = if (threeButton) 0.72f else if (nightMode) 0.60f else 0.55f
                    val endAlpha = if (threeButton) 0.94f else if (nightMode) 0.88f else 0.84f
                    val start = (size.height - bottom - NavPillMargin.toPx()).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to systemTint.copy(alpha = 0f),
                            0.50f to systemTint.copy(alpha = midAlpha),
                            1f to systemTint.copy(alpha = endAlpha),
                            startY = start,
                            endY = size.height,
                        ),
                        topLeft = Offset(0f, start),
                        size = Size(size.width, size.height - start),
                    )
                }
            }
            .windowInsetsPadding(navInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .height(FloatingNavFootprint),
    ) {
        val isNarrow = maxWidth < 360.dp
        val groupGapDp = if (isNarrow) NavGroupGapNarrow else NavGroupGap
        val searchDiameterDp = if (isNarrow) NavSearchDiameterNarrow else NavSearchDiameter
        val expandedItemPx = with(LocalDensity.current) {
            val controls = groupGapDp + searchDiameterDp + NavPillPadding * 2
            val margin = ((maxWidth - controls - NavItemMinWidth * items.size) / 2)
                .coerceIn(0.dp, NavPillMargin)
            ((maxWidth - controls - margin * 2) / items.size).coerceIn(1.dp, NavItemWidth).toPx()
        }
        Layout(
            modifier = Modifier.fillMaxSize(),
            content = {
                PillSurface(
                    items = items,
                    selectedIndex = safeSelectedIndex,
                    indicator = indicator,
                    foldFraction = foldFraction,
                    mergeFraction = mergeFraction,
                    expandedItemPx = expandedItemPx,
                    merged = merged,
                    currentLabel = currentLabel,
                    interaction = pillInteraction,
                    onSelect = onSelect,
                    onReselected = onReselected,
                    onExpand = onExpand,
                )
                SearchSurface(
                    tint = colors.text,
                    interaction = searchPress,
                    onSearch = onSearch,
                )
            },
        ) { measurables, constraints ->
            val fold = maxOf(foldFraction(), mergeFraction()).coerceIn(0f, 1f)
            val merge = mergeTravel(mergeFraction())
            val safeWidth = constraints.maxWidth.toFloat()
            val itemWidth = lerp(expandedItemPx, minOf(expandedItemPx, NavItemWidthCompact.toPx()), fold)
            val itemHeight = lerp(NavItemHeight.toPx(), NavItemHeightCompact.toPx(), fold)
            val pillPadding = NavPillPadding.toPx()
            val gap = groupGapDp.toPx()
            val outerHeight = itemHeight + pillPadding * 2
            val expandedPillWidth = itemWidth * items.size + pillPadding * 2
            val expandedSearchSize = lerp(searchDiameterDp.toPx(), outerHeight, fold)
            val expandedGroupWidth = expandedPillWidth + gap + expandedSearchSize
            val expandedPillLeft = (safeWidth - expandedGroupWidth) / 2f
            val expandedSearchLeft = expandedPillLeft + expandedPillWidth + gap

            val mergedPillWidth = MergedPillWidth.toPx()
            val mergedPillHeight = MergedPillHeight.toPx()
            val mergedSearchSize = MergedSearchSize.toPx()
            val mergedSearchLeft = safeWidth - MergedEndMargin.toPx() - mergedSearchSize
            val mergedPillLeft = mergedSearchLeft - gap - mergedPillWidth

            val pillWidth = lerp(expandedPillWidth, mergedPillWidth, merge)
            val pillHeight = lerp(outerHeight, mergedPillHeight, merge)
            val pillLeft = lerp(expandedPillLeft, mergedPillLeft, merge)
            val searchSize = lerp(expandedSearchSize, mergedSearchSize, merge)
            val searchLeft = lerp(expandedSearchLeft, mergedSearchLeft, merge)
            val baseline = NavBaseline.toPx()
            val pillTop = baseline - pillHeight
            val searchTop = pillTop + (pillHeight - searchSize) / 2f
            val isRtl = layoutDirection == LayoutDirection.Rtl
            fun horizontal(x: Float, size: Float) = if (isRtl) safeWidth - x - size else x
            val pill = measurables[0].measure(
                Constraints.fixed(
                    pillWidth.roundToInt().coerceAtLeast(1),
                    pillHeight.roundToInt().coerceAtLeast(1),
                ),
            )
            val search = measurables[1].measure(
                Constraints.fixed(
                    searchSize.roundToInt().coerceAtLeast(1),
                    searchSize.roundToInt().coerceAtLeast(1),
                ),
            )
            layout(constraints.maxWidth, constraints.maxHeight) {
                pill.place(
                    horizontal(pillLeft, pillWidth).roundToInt(),
                    pillTop.roundToInt(),
                )
                search.place(
                    horizontal(searchLeft, searchSize).roundToInt(),
                    searchTop.roundToInt(),
                )
            }
        }
    }
}

@Composable
private fun PillSurface(
    items: List<NavItem>,
    selectedIndex: Int,
    indicator: State<Float>,
    foldFraction: () -> Float,
    mergeFraction: () -> Float,
    expandedItemPx: Float,
    merged: Boolean,
    currentLabel: String,
    interaction: MutableInteractionSource,
    onSelect: (Int) -> Unit,
    onReselected: (Int) -> Unit,
    onExpand: () -> Unit,
) {
    val mergedModifier = if (merged) {
        Modifier
            .testTag("root_expand")
            .pressScale(interaction)
            .clearAndSetSemantics {
                contentDescription = "展开导航，当前为$currentLabel"
                role = Role.Button
                onClick(label = "展开导航") {
                    onExpand()
                    true
                }
            }
    } else {
        Modifier
    }
    val mergedClickModifier = if (merged) {
        Modifier.clickable(
            interactionSource = interaction,
            indication = PressFeedback.overlay(NavPillShape),
            role = Role.Button,
            onClick = onExpand,
        )
    } else {
        Modifier
    }
    NavigationSurface(
        modifier = Modifier.fillMaxSize().then(mergedModifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(NavPillShape)
                .then(mergedClickModifier)
                .then(if (merged) Modifier else Modifier.selectableGroup()),
        ) {
            PillContent(
                items = items,
                selectedIndex = selectedIndex,
                indicator = indicator,
                foldFraction = foldFraction,
                mergeFraction = mergeFraction,
                expandedItemPx = expandedItemPx,
                merged = merged,
                onSelect = onSelect,
                onReselected = onReselected,
            )
        }
    }
}

@Composable
private fun PillContent(
    items: List<NavItem>,
    selectedIndex: Int,
    indicator: State<Float>,
    foldFraction: () -> Float,
    mergeFraction: () -> Float,
    expandedItemPx: Float,
    merged: Boolean,
    onSelect: (Int) -> Unit,
    onReselected: (Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val bubbleColor = colors.emphasis.copy(
        alpha = if (colors.isNightMode) NavBubbleAlphaDark else NavBubbleAlphaLight,
    )
    val bubbleEdge = Color.White.copy(
        alpha = if (colors.isNightMode) 0.26f else 0.64f,
    )
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bubbleColor, CircleShape)
                    .border(0.75.dp, bubbleEdge, CircleShape),
            )
            items.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                key(item.id) {
                    val tabInteraction = remember(item.id) { MutableInteractionSource() }
                    val tabModifier = if (merged) {
                        Modifier
                    } else {
                        Modifier
                            .pressScale(tabInteraction)
                            .selectable(
                                selected = selected,
                                interactionSource = tabInteraction,
                                indication = PressFeedback.overlay(CircleShape),
                                role = Role.Tab,
                                onClick = { if (selected) onReselected(index) else onSelect(index) },
                            )
                            .testTag("tab_${item.id}")
                    }
                    NavTabItem(
                        item = item,
                        selected = selected,
                        foldFraction = foldFraction,
                        mergeFraction = mergeFraction,
                        modifier = tabModifier,
                    )
                }
            }
            Icon(
                imageVector = BiliIcons.ChevronUp,
                contentDescription = null,
                tint = colors.emphasis,
                modifier = Modifier
                    .size(MergedChevronSize),
            )
        },
    ) { measurables, constraints ->
        val fold = maxOf(foldFraction(), mergeFraction()).coerceIn(0f, 1f)
        val merge = mergeTravel(mergeFraction())
        val pillWidth = constraints.maxWidth.toFloat()
        val pillHeight = constraints.maxHeight.toFloat()
        val pillPadding = NavPillPadding.toPx()
        val itemWidth = lerp(expandedItemPx, minOf(expandedItemPx, NavItemWidthCompact.toPx()), fold)
        val itemHeight = lerp(NavItemHeight.toPx(), NavItemHeightCompact.toPx(), fold)
        val iconSizePx = NavIconSize.toPx().roundToInt()
        val labelHeightPx = (NavLabelHeight.toPx() * (1f - fold)).roundToInt().coerceAtLeast(0)
        val bubble = measurables[0].measure(
            Constraints.fixed(
                itemWidth.roundToInt().coerceAtLeast(1),
                itemHeight.roundToInt().coerceAtLeast(1),
            ),
        )
        val itemPlaceables = items.indices.map { index ->
            measurables[1 + index].measure(
                Constraints.fixed(
                    itemWidth.roundToInt().coerceAtLeast(1),
                    itemHeight.roundToInt().coerceAtLeast(1),
                ),
            )
        }
        val chevronSizePx = MergedChevronSize.toPx().roundToInt()
        val chevron = measurables[items.size + 1].measure(
            Constraints.fixed(chevronSizePx, chevronSizePx),
        )
        val mergedIconOffset = 7.dp.toPx()
        val chevronGap = 2.dp.toPx()
        val chevronRadius = MergedChevronSize.toPx() / 2f
        val iconRadiusStart = NavIconGlyph.toPx() / 2f
        val iconRadiusEnd = MergedIconGlyph.toPx() / 2f
        val isRtl = layoutDirection == LayoutDirection.Rtl
        fun mirror(centerX: Float) = if (isRtl) pillWidth - centerX else centerX
        layout(constraints.maxWidth, constraints.maxHeight) {
            bubble.placeWithLayer(
                x = 0,
                y = ((pillHeight - itemHeight) / 2f).roundToInt(),
            ) {
                // Read animation progress in the layer so tab text and icons stay measured.
                val index = indicator.value.coerceIn(0f, items.lastIndex.toFloat())
                translationX = mirror(pillPadding + (index + 0.5f) * itemWidth) - itemWidth / 2f
                alpha = tabsOpacity(mergeFraction())
            }

            val itemTop = ((pillHeight - itemHeight) / 2f).roundToInt()
            val iconCenterInItem = ((itemHeight.roundToInt() - iconSizePx - labelHeightPx) / 2f).roundToInt() +
                iconSizePx / 2f
            val selectedExpandedCenter = pillPadding + (selectedIndex + 0.5f) * itemWidth
            val mergedIconCenter = pillWidth / 2f - mergedIconOffset
            val selectedCenterLtr = lerp(selectedExpandedCenter, mergedIconCenter, merge)
            val selectedCenterX = mirror(selectedCenterLtr)
            val selectedCenterY = lerp(itemTop + iconCenterInItem, pillHeight / 2f, merge)
            items.indices.forEach { index ->
                val placeable = itemPlaceables[index]
                if (index == selectedIndex) {
                    placeable.place(
                        x = (selectedCenterX - itemWidth / 2f).roundToInt(),
                        y = (selectedCenterY - iconCenterInItem).roundToInt(),
                    )
                } else if (!merged) {
                    val center = mirror(pillPadding + (index + 0.5f) * itemWidth)
                    placeable.place(
                        x = (center - itemWidth / 2f).roundToInt(),
                        y = itemTop,
                    )
                }
            }
            val iconRadius = lerp(iconRadiusStart, iconRadiusEnd, merge)
            val chevronCenter = mirror(selectedCenterLtr + iconRadius + chevronGap + chevronRadius)
            chevron.placeWithLayer(
                x = (chevronCenter - chevronRadius).roundToInt(),
                y = (selectedCenterY - chevronRadius).roundToInt(),
            ) {
                alpha = mergeTravel(mergeFraction())
            }
        }
    }
}

@Composable
private fun NavTabItem(
    item: NavItem,
    selected: Boolean,
    foldFraction: () -> Float,
    mergeFraction: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val color by animateColorAsState(
        targetValue = if (selected) colors.text else colors.text.copy(alpha = 0.80f),
        animationSpec = LocalMotionConfig.current.selection(),
        label = "navItemColor",
    )
    Layout(
        modifier = modifier.graphicsLayer {
            alpha = if (selected) 1f else tabsOpacity(mergeFraction())
        },
        content = {
            NavItemIcon(
                item = item,
                color = color,
                selected = selected,
                mergeFraction = mergeFraction,
            )
            Text(
                text = item.label,
                color = color,
                style = TextStyles.label.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                ),
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics {},
            )
        },
    ) { measurables, constraints ->
        val fold = maxOf(foldFraction(), mergeFraction()).coerceIn(0f, 1f)
        val itemWidth = constraints.maxWidth
        val itemHeight = constraints.maxHeight
        val iconSizePx = NavIconSize.toPx().roundToInt()
        val icon = measurables[0].measure(Constraints.fixed(iconSizePx, iconSizePx))
        val label = measurables[1].measure(
            Constraints(maxWidth = itemWidth, maxHeight = (itemHeight - iconSizePx).coerceAtLeast(0)),
        )
        val labelHeight = maxOf(NavLabelHeight.toPx(), label.height.toFloat()) * (1f - fold)
        val gapPx = (2.dp.toPx() * (1f - fold)).roundToInt()
        val top = (itemHeight - iconSizePx - gapPx - labelHeight) / 2f
        layout(itemWidth, itemHeight) {
            icon.place(
                x = (itemWidth - icon.width) / 2,
                y = top.roundToInt(),
            )
            if (fold < 0.5f && mergeFraction() < TabFadeEnd) {
                label.placeWithLayer(
                    x = (itemWidth - label.width) / 2,
                    y = top.roundToInt() + iconSizePx + gapPx,
                ) {
                    alpha = (1f - 2f * fold).coerceIn(0f, 1f) * tabsOpacity(mergeFraction())
                }
            }
        }
    }
}

@Composable
private fun SearchSurface(
    tint: Color,
    interaction: MutableInteractionSource,
    onSearch: () -> Unit,
) {
    NavigationSurface(
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pressScale(interaction)
                .clickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(CircleShape),
                    role = Role.Button,
                    onClick = onSearch,
                )
                .testTag("root_search"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = BiliIcons.Search,
                contentDescription = "搜索",
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** Floating side rail for medium and expanded windows, same items and stable ids. */
@Composable
fun NavigationRail(
    items: List<NavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onReselected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    if (items.isEmpty()) return
    val colors = ExtendedTheme.colors
    val safeSelectedIndex = selectedIndex.coerceIn(items.indices)
    val indicator by animateFloatAsState(safeSelectedIndex.toFloat(), LocalMotionConfig.current.selection(), label = "railIndicator")
    Box(
        modifier = modifier.fillMaxHeight().padding(start = NavPillMargin, top = NavPillMargin, bottom = NavPillMargin),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NavigationSurface() {
                Box(
                    modifier = Modifier
                        .padding(NavPillPadding)
                        .selectableGroup(),
                ) {
                Box(
                    modifier = Modifier
                        .graphicsLayer { translationY = indicator * NavItemHeight.toPx() }
                        .width(NavItemWidth)
                        .height(NavItemHeight)
                    .background(
                        if (colors.isNightMode) {
                            colors.emphasis.copy(alpha = NavBubbleAlphaDark)
                        } else {
                            colors.emphasis.copy(alpha = NavBubbleAlphaLight)
                        },
                        SmoothCornerShape.Capsule,
                    ),
                )
                Column {
                    items.forEachIndexed { index, item ->
                        val selected = index == safeSelectedIndex
                        val color by animateColorAsState(
                            if (selected) colors.emphasis else colors.text.copy(alpha = 0.80f),
                            LocalMotionConfig.current.selection(),
                            label = "railItemColor",
                        )
                        val interaction = remember { MutableInteractionSource() }
                        CompositionLocalProvider(LocalContentColor provides color) {
                            Column(
                                modifier = Modifier
                                    .pressScale(interaction)
                                    .width(NavItemWidth)
                                    .height(NavItemHeight)
                                    .selectable(
                                        selected = selected,
                                        interactionSource = interaction,
                                        indication = PressFeedback.overlay(SmoothCornerShape(26.dp)),
                                        role = Role.Tab,
                                        onClick = {
                                            if (selected) onReselected(index) else onSelect(index)
                                        },
                                    )
                                    .testTag("tab_${item.id}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                NavItemIcon(item = item, color = color)
                                Text(text = item.label, style = TextStyles.micro, color = color, maxLines = 1)
                            }
                        }
                    }
                    }
                }
            }
            val searchPress = remember { MutableInteractionSource() }
            NavigationSurface(
                modifier = Modifier.size(52.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pressScale(searchPress)
                        .clickable(searchPress, PressFeedback.overlay(CircleShape), role = Role.Button, onClick = onSearch)
                        .testTag("root_search"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        BiliIcons.Search,
                        contentDescription = "搜索",
                        tint = colors.text,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NavItemIcon(
    item: NavItem,
    color: Color,
    selected: Boolean = false,
    mergeFraction: () -> Float = { 0f },
) {
    Box(modifier = Modifier.size(NavIconSize), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = item.icon,
            contentDescription = item.label,
            tint = color,
            modifier = Modifier
                .size(NavIconGlyph)
                .graphicsLayer {
                    val scale = if (selected) {
                        val merge = mergeTravel(mergeFraction())
                        lerp(1f, MergedIconGlyph.toPx() / NavIconGlyph.toPx(), merge)
                    } else {
                        1f
                    }
                    scaleX = scale
                    scaleY = scale
                },
        )
        if (item.badge > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 5.dp, y = (-3).dp)
                    .background(ExtendedTheme.colors.warning, CircleShape)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (item.badge > 99) "99+" else item.badge.toString(),
                    style = TextStyles.micro.copy(fontSize = 8.sp, lineHeight = 10.sp),
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}
