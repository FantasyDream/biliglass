package dev.biliglass.feature.dynamics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import dev.biliglass.data.dynamics.DynamicUp
import dev.biliglass.data.dynamics.DynamicUpPage
import dev.biliglass.data.dynamics.DynamicsFeedTab
import dev.biliglass.data.network.ApiResult
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.feature.community.CommunityAvatar

internal data class DynamicsUpLoadState(
    val ownerId: Long? = null,
    val items: List<DynamicUp> = emptyList(),
    val nextOffset: String? = null,
    val loading: Boolean = false,
    val errorMessage: String? = null,
    val done: Boolean = false,
)

internal data class DynamicsFeedQuery(
    val accountId: Long,
    val tab: DynamicsFeedTab,
    val hostMid: Long?,
)

internal data class DynamicsFeedRequest(
    val query: DynamicsFeedQuery,
    val generation: Long,
)

internal class DynamicsFeedRequestClock {
    private var query: DynamicsFeedQuery? = null
    private var generation = 0L

    fun sync(next: DynamicsFeedQuery?): DynamicsFeedRequest? {
        if (query != next) {
            query = next
            generation += 1
        }
        val current = query ?: return null
        return DynamicsFeedRequest(current, generation)
    }

    fun invalidate() {
        generation += 1
    }

    fun isCurrent(request: DynamicsFeedRequest): Boolean =
        query == request.query && generation == request.generation
}

internal data class DynamicsUpSelection(
    val up: DynamicUp?,
    val ownerId: Long?,
)

internal fun toggleDynamicsUpSelection(
    current: DynamicUp?,
    target: DynamicUp,
    accountId: Long?,
): DynamicsUpSelection {
    if (accountId == null) return DynamicsUpSelection(up = null, ownerId = null)
    return if (current?.mid == target.mid) {
        DynamicsUpSelection(up = null, ownerId = null)
    } else {
        DynamicsUpSelection(up = target, ownerId = accountId)
    }
}

internal fun scopedSelectedUp(
    selected: DynamicUp?,
    selectedOwnerId: Long?,
    accountId: Long?,
    isLoggedIn: Boolean,
): DynamicUp? = selected.takeIf {
    isLoggedIn && accountId != null && selectedOwnerId == accountId
}

internal fun visibleDynamicsUpState(
    state: DynamicsUpLoadState,
    accountId: Long?,
    isLoggedIn: Boolean,
): DynamicsUpLoadState = when {
    !isLoggedIn || accountId == null -> DynamicsUpLoadState()
    state.ownerId == accountId -> state
    else -> DynamicsUpLoadState(ownerId = accountId, loading = true)
}

internal fun nextDynamicsUpOffset(
    requestedOffset: String?,
    page: DynamicUpPage,
    seenOffsets: MutableSet<String>,
): String? {
    if (!page.hasMore || page.items.isEmpty()) return null
    val next = page.offset?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (next == requestedOffset || !seenOffsets.add(next)) return null
    return next
}

internal suspend fun loadDynamicsUpPages(
    initial: DynamicsUpLoadState,
    isCurrent: () -> Boolean,
    loadPage: suspend (String?) -> ApiResult<DynamicUpPage>,
    onUpdate: (DynamicsUpLoadState) -> Unit,
): DynamicsUpLoadState {
    var state = initial
    val seenOffsets = mutableSetOf<String>().apply {
        state.nextOffset?.let(::add)
    }
    var offset = state.nextOffset
    while (isCurrent() && !state.done) {
        val result = loadPage(offset)
        if (!isCurrent()) return state
        when (result) {
            is ApiResult.Failure -> {
                state = state.copy(
                    loading = false,
                    errorMessage = result.error.message.ifBlank { "加载 UP 列表失败" },
                    done = false,
                )
                onUpdate(state)
                return state
            }
            is ApiResult.Success -> {
                val page = result.value
                val merged = (state.items + page.items).distinctBy { it.mid }
                val next = nextDynamicsUpOffset(offset, page, seenOffsets)
                state = state.copy(
                    items = merged,
                    nextOffset = next,
                    loading = next != null,
                    errorMessage = null,
                    done = next == null,
                )
                onUpdate(state)
                if (next == null) return state
                offset = next
            }
        }
    }
    return state
}

@Composable
internal fun DynamicsUpStrip(
    selectedUp: DynamicUp?,
    upState: DynamicsUpLoadState,
    listState: LazyListState,
    showArticleListAction: Boolean,
    onShowAllUps: () -> Unit,
    onSelectUp: (DynamicUp) -> Unit,
    onRetry: () -> Unit,
    onToggleArticleListInput: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f).testTag("dynamics_up_strip"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = if (showArticleListAction) 4.dp else 16.dp,
                top = 4.dp,
                bottom = 4.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "all_up") {
                DynamicsUpItem(
                    up = null,
                    selected = selectedUp == null,
                    onClick = onShowAllUps,
                )
            }
            items(upState.items, key = { it.mid }) { up ->
                val selected = selectedUp?.mid == up.mid
                DynamicsUpItem(
                    up = up,
                    selected = selected,
                    onClick = { onSelectUp(up) },
                )
            }
            if (upState.loading) {
                item(key = "up_loading") {
                    UpStatusText("正在加载 UP…")
                }
            }
            if (upState.errorMessage != null) {
                item(key = "up_retry") {
                    GlassTextButton(
                        text = "重试加载 UP",
                        onClick = onRetry,
                        modifier = Modifier.testTag("dynamics_up_retry"),
                    )
                }
            }
            if (upState.done && upState.items.isEmpty() && upState.errorMessage == null) {
                item(key = "up_empty") {
                    UpStatusText("暂无关注 UP")
                }
            }
        }
        if (showArticleListAction) {
            dev.biliglass.designsystem.components.GlassChip(
                text = "专栏文集",
                selected = false,
                onClick = onToggleArticleListInput,
                modifier = Modifier.padding(end = 12.dp).testTag("dynamics_article_lists"),
            )
        }
    }
}

@Composable
private fun UpStatusText(text: String) {
    Text(
        text = text,
        style = TextStyles.caption,
        color = ExtendedTheme.colors.textSecondary,
        maxLines = 1,
    )
}

private val UpAvatarSize = 44.dp
private val UpColumnWidth = 56.dp

@Composable
private fun DynamicsUpItem(
    up: DynamicUp?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val name = up?.let { it.name.trim().ifBlank { "UID ${it.mid}" } } ?: "全部 UP"
    val tint = if (selected) colors.accent else colors.textSecondary
    Column(
        modifier = Modifier
            .width(UpColumnWidth)
            .testTag(if (up == null) "dynamics_up_all" else "dynamics_up_${up.mid}")
            .pressScale(interaction)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = if (selected && up != null) "取消筛选" else "查看$name",
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (up == null) {
            val iconTint = if (selected) colors.onInvertChip else colors.textSecondary
            Box(
                modifier = Modifier
                    .size(UpAvatarSize)
                    .hyperOsControlSurface(shape = CircleShape, selected = selected),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(22.dp)) {
                    val cell = size.width * 0.40f
                    val gap = size.width * 0.16f
                    val start = (size.width - 2 * cell - gap) / 2
                    repeat(4) { i ->
                        drawRoundRect(
                            color = iconTint,
                            topLeft = Offset(start + (i % 2) * (cell + gap), start + (i / 2) * (cell + gap)),
                            size = Size(cell, cell),
                            cornerRadius = CornerRadius(cell * 0.32f),
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(UpAvatarSize + 4.dp)
                    .border(
                        width = 1.5.dp,
                        color = if (selected) colors.text else Color.Transparent,
                        shape = CircleShape,
                    )
                    .padding(2.dp),
                contentAlignment = Alignment.Center,
            ) {
                CommunityAvatar(face = up.face, name = name, size = UpAvatarSize)
            }
        }
        // Reserve two lines so horizontal scrolling never moves the first post.
        Text(
            text = name,
            style = TextStyles.caption.copy(fontSize = 11.sp, lineHeight = 14.sp),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            color = tint,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
