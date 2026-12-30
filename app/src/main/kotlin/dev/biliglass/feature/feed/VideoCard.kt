package dev.biliglass.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.data.feed.FeedKind
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.preview.peekTrigger
import dev.biliglass.designsystem.preview.rememberPeekTriggerState
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.media.AppImageLoader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Recommended grid card: a 16:9 cover, two-line title and one quiet metadata line. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(
    item: FeedItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onNotInterested: (() -> Unit)? = null,
    onBlockOwner: (() -> Unit)? = null,
    onSearchOwner: (() -> Unit)? = null,
    peekActions: VideoPeekActions? = null,
    accountId: Long? = null,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val actions = mergeVideoPeekActions(
        peekActions = peekActions,
        onClick = onClick,
        onNotInterested = onNotInterested,
        onBlockOwner = onBlockOwner,
        onSearchOwner = onSearchOwner,
    )
    val hasPeekActions = actions.hasPeekAction
    val trigger = rememberPeekTriggerState { sequence, sourceRect, pressPoint ->
        if (!hasPeekActions) {
            null
        } else {
            buildVideoPeekRequest(
                sequence = sequence,
                accountId = accountId,
                item = item,
                sourceRect = sourceRect,
                pressPoint = pressPoint,
                actions = actions,
                occurrenceId = item.occurrenceId,
            )
        }
    }
    val semanticsActions = videoPeekAccessibilityActions(actions)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("feed_item_${item.occurrenceId}")
            .peekTrigger(trigger)
            .pressScale(interaction)
            .semantics {
                if (semanticsActions.isNotEmpty()) customActions = semanticsActions
            }
            .combinedClickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.md),
                role = Role.Button,
                onLongClickLabel = if (hasPeekActions) "预览视频" else null,
                onLongClick = if (hasPeekActions) ({ trigger.onLongPress() }) else null,
                onClick = onClick,
            ),
    ) {
        val coverShape = remember { RoundedCornerShape(12.dp) }
        VideoCover(
            item = item,
            shape = coverShape,
            showCoverStats = true,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = item.title,
            style = TextStyles.videoTitle,
            color = colors.text,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val published = formatPublishedTime(item.publishedAtSec)
        if (item.ownerName.isNotBlank() || published.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (item.ownerName.isNotBlank()) {
                    Text(
                        text = item.ownerName,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (published.isNotBlank()) {
                    Text(
                        text = published,
                        style = TextStyles.footnote,
                        color = colors.textSecondary.copy(alpha = 0.78f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** Horizontal row card shared by hot, search results and related recommendations. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoRowCard(
    item: FeedItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onNotInterested: (() -> Unit)? = null,
    onBlockOwner: (() -> Unit)? = null,
    onSearchOwner: (() -> Unit)? = null,
    peekActions: VideoPeekActions? = null,
    accountId: Long? = null,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val actions = mergeVideoPeekActions(
        peekActions = peekActions,
        onClick = onClick,
        onNotInterested = onNotInterested,
        onBlockOwner = onBlockOwner,
        onSearchOwner = onSearchOwner,
    )
    val hasPeekActions = actions.hasPeekAction
    val trigger = rememberPeekTriggerState { sequence, sourceRect, pressPoint ->
        if (!hasPeekActions) {
            null
        } else {
            buildVideoPeekRequest(
                sequence = sequence,
                accountId = accountId,
                item = item,
                sourceRect = sourceRect,
                pressPoint = pressPoint,
                actions = actions,
                occurrenceId = item.occurrenceId,
            )
        }
    }
    val semanticsActions = videoPeekAccessibilityActions(actions)
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val thumbWidth = (maxWidth * 0.40f).coerceAtMost(160.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feed_item_${item.occurrenceId}")
                .peekTrigger(trigger)
                .pressScale(interaction)
                .semantics {
                    if (semanticsActions.isNotEmpty()) customActions = semanticsActions
                }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = PressFeedback.overlay(Corners.md),
                    role = Role.Button,
                    onLongClickLabel = if (hasPeekActions) "预览视频" else null,
                    onLongClick = if (hasPeekActions) ({ trigger.onLongPress() }) else null,
                    onClick = onClick,
                ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = if (item.isUserResult) Alignment.CenterVertically else Alignment.Top,
        ) {
            when {
                item.isUserResult -> {
                    val avatarUrl = item.avatarUrl?.takeIf { it.isNotBlank() } ?: item.coverUrl
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(colors.chip, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!avatarUrl.isNullOrBlank()) {
                            val context = LocalContext.current
                            val imageLoader = remember(context) { AppImageLoader.get(context) }
                            AsyncImage(
                                model = ImageRequest.Builder(context).data(avatarUrl).crossfade(false).build(),
                                imageLoader = imageLoader,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = item.title.take(1).ifBlank { "U" },
                                style = TextStyles.name,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
                item.kind == FeedKind.Bangumi -> {
                    VideoCover(
                        item = item,
                        shape = Corners.sm,
                        modifier = Modifier.width(84.dp).aspectRatio(3f / 4f),
                    )
                }
                else -> {
                    VideoCover(
                        item = item,
                        shape = Corners.sm,
                        modifier = Modifier.width(thumbWidth).aspectRatio(16f / 9f),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = TextStyles.videoTitle,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.ownerName.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = item.ownerName,
                            style = TextStyles.footnote,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val date = formatPublishedTime(item.publishedAtSec)
                        if (date.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = date,
                                style = TextStyles.footnote,
                                color = colors.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                val stats = metadataLine(item)
                if (stats.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stats,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun mergeVideoPeekActions(
    peekActions: VideoPeekActions?,
    onClick: () -> Unit,
    onNotInterested: (() -> Unit)?,
    onBlockOwner: (() -> Unit)?,
    onSearchOwner: (() -> Unit)?,
): VideoPeekActions = VideoPeekActions(
    onOpen = peekActions?.onOpen ?: onClick,
    onLater = peekActions?.onLater,
    onFavorite = peekActions?.onFavorite,
    onShare = peekActions?.onShare,
    onSearchOwner = peekActions?.onSearchOwner ?: onSearchOwner,
    onNotInterested = peekActions?.onNotInterested ?: onNotInterested,
    onBlockOwner = peekActions?.onBlockOwner ?: onBlockOwner,
    onLoginRequired = peekActions?.onLoginRequired,
)

private fun videoPeekAccessibilityActions(actions: VideoPeekActions): List<CustomAccessibilityAction> = buildList {
    actions.onLater?.let { callback ->
        add(CustomAccessibilityAction("稍后看") { callback(); true })
    }
    actions.onFavorite?.let { callback ->
        add(CustomAccessibilityAction("收藏") { callback(); true })
    }
    actions.onShare?.let { callback ->
        add(CustomAccessibilityAction("分享") { callback(); true })
    }
    actions.onSearchOwner?.let { callback ->
        add(CustomAccessibilityAction("搜索 UP 主") { callback(); true })
    }
    actions.onNotInterested?.let { callback ->
        add(CustomAccessibilityAction("不感兴趣") { callback(); true })
    }
    actions.onBlockOwner?.let { callback ->
        add(CustomAccessibilityAction("屏蔽该 UP 主") { callback(); true })
    }
}

@Composable
private fun VideoCover(
    item: FeedItem,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = Corners.md,
    showCoverStats: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    val coverModel: Any? = when {
        item.badCover -> null
        !item.coverUrl.isNullOrBlank() -> item.coverUrl
        item.coverRes != 0 -> item.coverRes
        else -> null
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(coverFallback(item.id)),
    ) {
        if (coverModel != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverModel)
                    .crossfade(false)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.04f),
                    0.65f to Color.Transparent,
                    1f to Color.Black.copy(alpha = 0.42f),
                ),
            ),
        )
        if (coverModel == null) {
            Icon(
                imageVector = BiliIcons.PlayArrow,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.size(40.dp).align(Alignment.Center),
            )
        }
        val badge = when {
            item.kind == FeedKind.Live -> "直播"
            item.isUserResult -> item.pageLabel?.takeIf { it.isNotBlank() } ?: "用户"
            item.cvid != null -> "专栏"
            item.kind == FeedKind.Bangumi -> item.pageLabel?.takeIf { it.isNotBlank() } ?: "番剧"
            item.pageLabel != null -> item.pageLabel
            else -> null
        }
        if (badge != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(Corners.xs)
                    .background(Color.Black.copy(alpha = 0.60f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(text = badge, style = TextStyles.footnote, color = Color.White, maxLines = 1)
            }
        }
        val hasCoverOverlay = showCoverStats && (
            item.playCount > 0L || item.danmakuCount > 0 || item.durationSec > 0
        )
        if (hasCoverOverlay) {
            val bottomPad = if (item.progressPermille != null) 8.dp else 6.dp
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    )
                    .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = bottomPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (item.playCount > 0L) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = BiliIcons.PlayArrow,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = formatCount(item.playCount),
                                style = TextStyles.footnote.copy(fontSize = 11.sp, lineHeight = 14.sp),
                                color = Color.White.copy(alpha = 0.95f),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (item.danmakuCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = BiliIcons.Danmaku,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.90f),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = formatCount(item.danmakuCount.toLong()),
                                style = TextStyles.footnote.copy(fontSize = 11.sp, lineHeight = 14.sp),
                                color = Color.White.copy(alpha = 0.92f),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                if (item.durationSec > 0) {
                    Text(
                        text = formatDuration(item.durationSec),
                        style = TextStyles.footnote.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        color = Color.White.copy(alpha = 0.95f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        } else if (item.durationSec > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .clip(Corners.xs)
                    .background(Color.Black.copy(alpha = 0.68f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(
                    text = formatDuration(item.durationSec),
                    style = TextStyles.footnote,
                    color = Color.White,
                )
            }
        }
        if (item.progressPermille != null) {
            val fraction = (item.progressPermille / 1000f).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White.copy(alpha = 0.28f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(3.dp)
                        .background(Color.White),
                )
            }
        }
    }
}

private fun coverFallback(key: String): Brush {
    val hue = (key.hashCode() and 0x7fffffff) % 360
    val start = Color.hsl(hue.toFloat(), 0.45f, 0.52f)
    val end = Color.hsl(((hue + 42) % 360).toFloat(), 0.5f, 0.32f)
    return Brush.linearGradient(listOf(start, end))
}

internal fun metadataLine(item: FeedItem): String = buildList {
    when {
        item.isUserResult -> {
            if (item.playCount > 0L) add("${formatCount(item.playCount)}粉丝")
            if (item.danmakuCount > 0) add("${formatCount(item.danmakuCount.toLong())}投稿")
        }
        item.kind == FeedKind.Live -> {
            if (item.playCount > 0L) add("${formatCount(item.playCount)}在线")
            if (item.danmakuCount > 0) add("${formatCount(item.danmakuCount.toLong())}弹幕")
        }
        item.cvid != null -> {
            if (item.playCount > 0L) add("${formatCount(item.playCount)}阅读")
            if (item.danmakuCount > 0) add("${formatCount(item.danmakuCount.toLong())}评论")
        }
        else -> {
            if (item.playCount > 0L) add("${formatCount(item.playCount)}播放")
            if (item.danmakuCount > 0) add("${formatCount(item.danmakuCount.toLong())}弹幕")
        }
    }
}.joinToString(" · ")

fun formatDuration(seconds: Int): String {
    if (seconds <= 0) return "00:00"
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, secs) else "%02d:%02d".format(minutes, secs)
}

fun formatCount(count: Long): String = when {
    count >= 100_000_000 -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
    count >= 10_000 -> String.format(Locale.US, "%.1f万", count / 10_000.0)
    else -> count.toString()
}

fun formatPublishedTime(
    epochSeconds: Long?,
    nowMillis: Long = System.currentTimeMillis(),
): String {
    if (epochSeconds == null || epochSeconds <= 0L) return ""
    val millis = epochSeconds * 1000L
    val diff = (nowMillis - millis).coerceAtLeast(0L)
    return when {
        diff < TimeUnit.MINUTES.toMillis(1) -> "刚刚"
        diff < TimeUnit.HOURS.toMillis(1) -> "${diff / TimeUnit.MINUTES.toMillis(1)}分钟前"
        diff < TimeUnit.DAYS.toMillis(1) -> "${diff / TimeUnit.HOURS.toMillis(1)}小时前"
        diff < TimeUnit.DAYS.toMillis(2) -> "昨天"
        else -> {
            val nowYear = java.util.Calendar.getInstance().apply { timeInMillis = nowMillis }.get(java.util.Calendar.YEAR)
            val dateYear = java.util.Calendar.getInstance().apply { timeInMillis = millis }.get(java.util.Calendar.YEAR)
            val pattern = if (nowYear == dateYear) "MM-dd" else "yyyy-MM-dd"
            SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
        }
    }
}

