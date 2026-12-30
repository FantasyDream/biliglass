package dev.biliglass.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.data.feed.FeedItem
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.preview.PeekMenuModel
import dev.biliglass.designsystem.preview.PeekMenuItem
import dev.biliglass.designsystem.preview.PeekMenuSection
import dev.biliglass.designsystem.preview.PeekRequest
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.media.AppImageLoader

/** Stable ids shared between the peek menu model, action dispatch and accessibility actions. */
object VideoPeekActionIds {
    const val LATER = "later"
    const val FAVORITE = "favorite"
    const val SHARE = "share"
    const val SEARCH_OWNER = "search_owner"
    const val NOT_INTERESTED = "not_interested"
    const val BLOCK_OWNER = "block_owner"
}

/** Callbacks available to one card's peek preview and menu. Null means the action is unavailable. */
data class VideoPeekActions(
    val onOpen: (() -> Unit)? = null,
    val onLater: (() -> Unit)? = null,
    val onFavorite: (() -> Unit)? = null,
    val onShare: (() -> Unit)? = null,
    val onSearchOwner: (() -> Unit)? = null,
    val onNotInterested: (() -> Unit)? = null,
    val onBlockOwner: (() -> Unit)? = null,
    val onLoginRequired: (() -> Unit)? = null,
) {
    /** True when the card has at least one real peek action beyond opening the video. */
    val hasPeekAction: Boolean
        get() = onLater != null || onFavorite != null || onShare != null ||
            onSearchOwner != null || onNotInterested != null || onBlockOwner != null
}

private val AllVideoPeekActions = VideoPeekActions(
    onLater = {},
    onFavorite = {},
    onShare = {},
    onSearchOwner = {},
    onNotInterested = {},
    onBlockOwner = {},
)

/**
 * Builds the peek menu for a video card. Compact actions come first, followed by the regular
 * action rows; sections with no available action are omitted entirely.
 */
fun buildVideoPeekMenu(
    item: FeedItem,
    canSearchOwner: Boolean,
    actions: VideoPeekActions? = null,
): PeekMenuModel {
    val available = actions ?: AllVideoPeekActions
    val ownerMid = item.ownerMid ?: 0L
    val compact = buildList {
        if (available.onLater != null) {
            add(
                PeekMenuItem(
                    id = VideoPeekActionIds.LATER,
                    label = "稍后看",
                    icon = BiliIcons.Bookmark,
                ),
            )
        }
        if (available.onFavorite != null) {
            add(
                PeekMenuItem(
                    id = VideoPeekActionIds.FAVORITE,
                    label = "收藏",
                    icon = BiliIcons.Favorite,
                ),
            )
        }
        if (available.onShare != null) {
            add(
                PeekMenuItem(
                    id = VideoPeekActionIds.SHARE,
                    label = "分享",
                    icon = BiliIcons.Share,
                ),
            )
        }
    }
    val regular = buildList {
        if (canSearchOwner && ownerMid > 0L && available.onSearchOwner != null) {
            add(
                PeekMenuItem(
                    id = VideoPeekActionIds.SEARCH_OWNER,
                    label = "搜索 UP 主",
                    icon = BiliIcons.Search,
                ),
            )
        }
        if (available.onNotInterested != null) {
            add(
                PeekMenuItem(
                    id = VideoPeekActionIds.NOT_INTERESTED,
                    label = "不感兴趣",
                    icon = BiliIcons.MoreVert,
                ),
            )
        }
        if (ownerMid > 0L && available.onBlockOwner != null) {
            add(
                PeekMenuItem(
                    id = VideoPeekActionIds.BLOCK_OWNER,
                    label = "屏蔽该 UP 主",
                    icon = BiliIcons.Close,
                ),
            )
        }
    }
    val sections = buildList {
        if (compact.isNotEmpty()) add(PeekMenuSection(items = compact, compact = true))
        if (regular.isNotEmpty()) add(PeekMenuSection(items = regular, compact = false))
    }
    return PeekMenuModel(sections = sections)
}

/** Pure id -> callback mapping so action dispatch can be unit tested without Compose runtime. */
fun resolveVideoPeekAction(actionId: String, actions: VideoPeekActions): (() -> Unit)? = when (actionId) {
    VideoPeekActionIds.LATER -> actions.onLater
    VideoPeekActionIds.FAVORITE -> actions.onFavorite
    VideoPeekActionIds.SHARE -> actions.onShare
    VideoPeekActionIds.SEARCH_OWNER -> actions.onSearchOwner
    VideoPeekActionIds.NOT_INTERESTED -> actions.onNotInterested
    VideoPeekActionIds.BLOCK_OWNER -> actions.onBlockOwner
    else -> null
}

/** Dispatches one menu action. Returns false when the action is unknown or unavailable. */
fun dispatchVideoPeekAction(actionId: String, actions: VideoPeekActions): Boolean {
    val callback = resolveVideoPeekAction(actionId, actions) ?: return false
    callback()
    return true
}

/** Pure request identity snapshot; kept separate from the Composable preview for unit tests. */
data class VideoPeekIdentity(
    val occurrenceId: String,
    val accountId: Long?,
    val mediaId: Long?,
    val bvid: String?,
)

fun videoPeekIdentity(
    item: FeedItem,
    accountId: Long?,
    occurrenceId: String = item.occurrenceId,
): VideoPeekIdentity = VideoPeekIdentity(
    occurrenceId = occurrenceId,
    accountId = accountId,
    mediaId = item.aid ?: item.cvid ?: item.seasonId ?: item.epId ?: item.roomId,
    bvid = item.bvid,
)

/** Builds the immutable preview content; no player, stream, history or social requests are made. */
@Composable
fun VideoPeekPreview(
    item: FeedItem,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    val panelColor = if (colors.isNightMode) colors.card else colors.background
    val coverModel: Any? = when {
        item.badCover -> null
        !item.coverUrl.isNullOrBlank() -> item.coverUrl
        item.coverRes != 0 -> item.coverRes
        else -> null
    }
    Column(
        modifier = modifier.fillMaxWidth().background(panelColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(colors.mediaBackground),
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
            } else {
                Icon(
                    imageVector = BiliIcons.PlayArrow,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size(40.dp).align(Alignment.Center),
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
            if (item.durationSec > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .clip(Corners.xs)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = formatDuration(item.durationSec),
                        style = TextStyles.footnote,
                        color = Color.White,
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                text = item.title,
                style = TextStyles.videoTitle,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val stats = previewStatsLine(item)
            val published = formatPublishedTime(item.publishedAtSec)
            val meta = listOf(stats, published).filter { it.isNotBlank() }.joinToString(" · ")
            if (item.ownerName.isNotBlank() || meta.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = TextStyles.footnote,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1.2f, fill = false),
                        )
                    }
                }
            }
        }
    }
}

private fun previewStatsLine(item: FeedItem): String = buildList {
    val base = metadataLine(item)
    if (base.isNotBlank()) add(base)
    item.likeCount?.takeIf { it > 0L }?.let { add("${formatCount(it)}点赞") }
}.joinToString(" · ")

/** Builds the single peek request consumed by the shared host. */
fun buildVideoPeekRequest(
    sequence: Long,
    occurrenceId: String = "",
    accountId: Long? = null,
    item: FeedItem,
    sourceRect: Rect,
    pressPoint: Offset,
    actions: VideoPeekActions,
): PeekRequest {
    val resolvedOccurrenceId = occurrenceId.ifBlank { item.occurrenceId }
    val identity = videoPeekIdentity(item = item, accountId = accountId, occurrenceId = resolvedOccurrenceId)
    val menu = buildVideoPeekMenu(
        item = item,
        canSearchOwner = actions.onSearchOwner != null,
        actions = actions,
    )
    return PeekRequest(
        sequence = sequence,
        occurrenceId = identity.occurrenceId,
        accountId = identity.accountId,
        mediaId = identity.mediaId,
        bvid = identity.bvid,
        sourceRect = sourceRect,
        pressPoint = pressPoint,
        menu = menu,
        onAction = { actionId -> dispatchVideoPeekAction(actionId, actions) },
        onDismiss = {},
        onOpen = { actions.onOpen?.invoke() },
        preview = { VideoPeekPreview(item = item) },
    )
}

/** Real share link for the video, matching the detail interaction bar's URL convention. */
fun videoShareLink(item: FeedItem): String {
    val bvid = item.bvid?.trim()?.takeIf { it.isNotBlank() }
    if (bvid != null) return "https://www.bilibili.com/video/$bvid"
    val aid = item.aid?.takeIf { it > 0L }
    if (aid != null) return "https://www.bilibili.com/video/av$aid"
    val cvid = item.cvid?.takeIf { it > 0L }
    if (cvid != null) return "https://www.bilibili.com/read/cv$cvid"
    return item.title
}
