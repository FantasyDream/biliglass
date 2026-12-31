package dev.biliglass.feature.video

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import dev.biliglass.designsystem.theme.LocalMotionConfig
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.playback.SkipSegment
import dev.biliglass.data.video.CollectionEpisode
import dev.biliglass.data.video.InteractionChoice
import dev.biliglass.data.video.RelatedVideo
import dev.biliglass.data.video.VideoCollection
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.formatCount
import dev.biliglass.feature.interaction.VideoInteractionState
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.openAppLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun IntroContent(
    detail: VideoDetailDto,
    state: VideoDetailUiState,
    interactionState: VideoInteractionState,
    listState: LazyListState,
    isPgc: Boolean,
    onOpenComments: () -> Unit,
    onOpenTimeline: () -> Unit,
    onSendDanmaku: () -> Unit,
    onToggleDanmaku: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onRetryExtras: () -> Unit,
    onRetryInteraction: () -> Unit,
    onInteractionMessage: (String?) -> Unit,
    onSelectInteractionChoice: (InteractionChoice) -> Unit,
    onHideRelated: (RelatedVideo) -> Unit,
    onBlockRelatedOwner: (RelatedVideo) -> Unit,
    onClearRelatedMessage: () -> Unit,
    onVoteSkipSegment: (SkipSegment, Boolean) -> Unit,
    onSubmitSkipSegment: (Long, Long, String) -> Unit,
    onSelectQueueIndex: (Int) -> Unit,
    onPreviousQueue: () -> Unit,
    onNextQueue: () -> Unit,
    onSelectEpisode: (CollectionEpisode) -> Unit,
    onOpenVideo: (String?, Long?, Long?, Int) -> Unit,
    onOpenDownload: () -> Unit,
    onClearDownloadMessage: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as? BiliGlassApp
    val scope = rememberCoroutineScope()
    var titleExpanded by rememberSaveable(detail.bvid) { mutableStateOf(false) }
    var showSponsorSubmit by remember { mutableStateOf(false) }
    val coverUrl = remember(detail.pic) { normalizeVideoDetailImageUrl(detail.pic) }
    val coverAvailable = !state.offlineCoverPath.isNullOrBlank() || coverUrl != null
    val notesAvailable = canOpenVideoDetailNotes(detail.aid, isPgc)
    val isSteinGate = state.extras.interactionGraphVersion?.takeIf { it > 0L } != null ||
        detail.interactionGraphVersion?.takeIf { it > 0L } != null
    var savingCover by remember(detail.bvid) { mutableStateOf(false) }
    var coverStatus by remember(detail.bvid) { mutableStateOf<String?>(null) }
    var showNotes by remember(detail.bvid) { mutableStateOf(false) }

    fun saveCover() {
        if (savingCover) return
        val application = app
        if (application == null) {
            coverStatus = "保存封面失败：应用上下文不可用"
            return
        }
        savingCover = true
        coverStatus = "正在保存封面…"
        scope.launch {
            coverStatus = when (
                val result = saveVideoDetailCover(
                    context = context.applicationContext,
                    app = application,
                    offlineCoverPath = state.offlineCoverPath,
                    coverUrl = coverUrl,
                    bvid = detail.bvid,
                )
            ) {
                is VideoDetailCoverSaveResult.Saved -> if (result.galleryVisible) {
                    "封面已保存到相册"
                } else {
                    "封面已保存至应用图片目录"
                }
                is VideoDetailCoverSaveResult.Failed -> result.message
            }
            savingCover = false
        }
    }
    val collections = state.extras.collections
    val hasSelection = detail.pages.size > 1 || collections.isNotEmpty()
    val related = state.extras.related
    val hasRelated = related.isNotEmpty() || state.relatedFilteredCount > 0 ||
        state.relatedActionMessage != null || state.relatedFilterApplied
    val sponsorEnabled = state.playbackPreferences.skipCategories.isNotEmpty() ||
        state.playbackPreferences.autoSkip || state.playbackPreferences.skipNotify
    val showSponsor = !isPgc && state.offlineCoverPath == null &&
        (state.skipSegments.isNotEmpty() || (sponsorEnabled && !detail.bvid.isBlank()))
    val interactionVisible = state.interactionLoading || state.interactionError != null ||
        state.interactionInfo?.questions.orEmpty().isNotEmpty() || state.interactionActionMessage != null

    val overview: LazyListScope.(Int) -> Unit = { columns ->
        item(key = "overview_header") {
            Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                DetailOverviewHeader(
                    titleExpanded = titleExpanded, onExpand = { titleExpanded = !titleExpanded },
                    detail = detail, state = state, interactionState = interactionState,
                    onSeek = onSeek, onOpenVideo = onOpenVideo,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Spacer(Modifier.height(8.dp))
                DetailActionRail(
                    state = interactionState, detail = detail,
                    onOpenSpace = { navigator.navigate(MemberSpace(detail.owner.mid)) },
                    onOpenTimeline = onOpenTimeline, onSendDanmaku = onSendDanmaku,
                    onToggleDanmaku = onToggleDanmaku, danmakuEnabled = state.danmakuEnabled,
                    onSubmitSegment = if (showSponsor) ({ showSponsorSubmit = true }) else null,
                    coverAvailable = coverAvailable,
                    savingCover = savingCover,
                    coverStatus = coverStatus,
                    onSaveCover = ::saveCover,
                    onClearCoverStatus = if (savingCover) null else { { coverStatus = null } },
                    notesAvailable = notesAvailable,
                    onOpenNotes = { showNotes = true },
                    downloadMessage = state.downloadMessage,
                    onDownload = onOpenDownload,
                    onClearDownloadMessage = onClearDownloadMessage,
                )
            }
        }
        item(key = "comments_preview") {
            DetailCommentsPreview(
                totalCount = maxOf(state.commentCount, detail.stat?.reply ?: 0L),
                firstComment = state.comments.firstOrNull(),
                unavailable = state.commentsUnavailable,
                onOpenComments = onOpenComments,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (hasSelection) {
            if (detail.pages.size > 1) {
                item(key = "pages") {
                    DetailPagesPanel(
                        detail = detail,
                        selectedIndex = state.selectedPageIndex,
                        isPgc = isPgc,
                        onSelectPage = onSelectPage,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            itemsIndexed(collections, key = { index, collection -> "collection-" + (collection.id ?: index) }) { _, collection ->
                DetailCollectionPanel(
                    collection = collection,
                    currentBvid = detail.bvid,
                    currentAid = detail.aid,
                    currentCid = detail.pages.getOrNull(state.selectedPageIndex)?.cid ?: detail.cid,
                    currentPage = state.selectedPageIndex + 1,
                    status = state.collectionStatus,
                    onSelectEpisode = onSelectEpisode,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (titleExpanded && (!state.extras.aiSummary.isNullOrBlank() || state.extras.aiOutline.isNotEmpty())) {
            item(key = "ai_summary") {
                DetailAiSummaryPanel(
                    summary = state.extras.aiSummary,
                    outline = state.extras.aiOutline,
                    onSeek = onSeek,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (titleExpanded && state.extras.chapters.isNotEmpty()) {
            item(key = "chapters") {
                DetailChaptersPanel(
                    chapters = state.extras.chapters,
                    positionMs = state.playback.positionMs,
                    onSeek = onSeek,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (titleExpanded && state.extras.viewPoints.isNotEmpty()) {
            item(key = "view_points") {
                DetailViewPointsPanel(
                    points = state.extras.viewPoints,
                    onSeek = onSeek,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (interactionVisible) {
            item(key = "interaction") {
                DetailInteractionPanel(
                    state = state,
                    onRetry = onRetryInteraction,
                    onMessage = onInteractionMessage,
                    onSelectChoice = onSelectInteractionChoice,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (state.extras.staff.isNotEmpty()) {
            item(key = "staff") {
                DetailStaffPanel(
                    staff = state.extras.staff,
                    onOpenMember = { mid -> if (mid > 0L) navigator.navigate(MemberSpace(mid)) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        state.offlineCoverPath?.let { coverPath ->
            item(key = "offline_cover") {
                DetailOfflineCover(coverPath = coverPath, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
        if (state.externalQueueActive && state.queueItems.size > 1) {
            item(key = "queue") {
                DetailQueuePanel(
                    items = state.queueItems,
                    currentIndex = state.queueIndex,
                    onPrevious = onPreviousQueue,
                    onNext = onNextQueue,
                    onSelect = onSelectQueueIndex,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (showSponsor && (state.skipSegments.isNotEmpty() || !state.skipMessage.isNullOrBlank())) {
            item(key = "sponsor") {
                DetailSponsorPanel(
                    segments = state.skipSegments,
                    busy = state.sponsorBusy,
                    message = state.skipMessage,
                    onSeek = onSeek,
                    onVote = onVoteSkipSegment,
                    onOpenSubmit = { showSponsorSubmit = true },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (state.extrasLoading || state.extrasError != null) {
            item(key = "extras_status") {
                DetailExtrasStatus(
                    loading = state.extrasLoading,
                    error = state.extrasError,
                    onRetry = onRetryExtras,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (hasRelated) {
            if (state.relatedActionMessage != null || state.relatedFilteredCount > 0) {
                item(key = "related_header") {
                    DetailSectionHeader(
                        title = "相关推荐",
                        subtitle = state.relatedActionMessage ?: detailRelatedSummary(state.relatedFilteredCount, state.relatedFilterApplied),
                        trailing = {
                            if (state.relatedActionMessage != null) DetailTextAction("清除提示", onClearRelatedMessage, tint = colors.textSecondary)
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            items(count = (related.size + columns - 1) / columns, contentType = { "related" }) { row ->
                Row(Modifier.fillMaxWidth().height(104.dp)) {
                    repeat(columns) { column ->
                        val item = related.getOrNull(row * columns + column)
                        if (item == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            RelatedVideoCard(
                                related = item,
                                onOpen = { onOpenVideo(item.bvid, item.aid, null, 1) },
                                onHide = { onHideRelated(item) },
                                onBlockOwner = if ((item.ownerMid ?: 0L) > 0) ({ onBlockRelatedOwner(item) }) else null,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        } else if (!state.extrasLoading && state.extrasError == null && state.extras.safeEmptyReason != null) {
            item(key = "extras_empty") {
                Text(
                    text = state.extras.safeEmptyReason,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Use the actual detail pane width, including when the app is in split screen.
        val columns = if (maxWidth >= 680.dp) 2 else 1
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("intro_list").background(colors.background),
            contentPadding = PaddingValues(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { overview(columns) }
    }

    if (showNotes && notesAvailable) {
        VideoDetailNotesDialog(
            videoTitle = detail.title,
            aid = detail.aid,
            isSteinGate = isSteinGate,
            onDismiss = { showNotes = false },
        )
    }

    if (showSponsorSubmit) {
        SponsorSubmitDialog(
            currentPositionMs = state.playback.positionMs,
            durationMs = state.playback.durationMs,
            busy = state.sponsorBusy,
            onDismiss = { if (!state.sponsorBusy) showSponsorSubmit = false },
            onSubmit = { startMs, endMs, category ->
                onSubmitSkipSegment(startMs, endMs, category)
                showSponsorSubmit = false
            },
        )
    }
}

@Composable
private fun DetailOverviewHeader(
    titleExpanded: Boolean,
    onExpand: () -> Unit,
    detail: VideoDetailDto,
    state: VideoDetailUiState,
    interactionState: VideoInteractionState,
    onSeek: (Long) -> Unit,
    onOpenVideo: (String?, Long?, Long?, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf<String?>(null) }
    val description = detail.desc.trim()
    val showDescription = description.isNotEmpty() && description != "-" && description != detail.title.trim()
    val maxDurationMs = (detail.durationSec?.times(1000L)) ?: state.playback.durationMs.coerceAtLeast(0L)
    val date = formatDetailDate(detail.publishedAtSec)
    val metadata = listOfNotNull(
        detail.stat?.let { formatCount(it.view) + "次观看" },
        (interactionState.likeCount ?: detail.stat?.like)?.let { formatCount(it) + "人赞过" },
        date.takeIf { it.isNotBlank() },
    ).joinToString("   ")
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1600L)
            copied = null
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = detail.title,
            style = TextStyles.title.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
            color = colors.text, maxLines = if (titleExpanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onExpand),
        )
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onExpand),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(metadata, style = TextStyles.caption, color = colors.textSecondary, maxLines = 1)
            }
            Text(if (titleExpanded) "收起" else "更多", style = TextStyles.caption.copy(fontWeight = FontWeight.Bold), color = colors.text)
        }
        if (!titleExpanded) return@Column
        detail.stat?.let { stat ->
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DetailStatItem(DetailGlyph.Danmaku, formatCount(stat.danmaku))
                DetailStatItem(DetailGlyph.Coin, formatCount(interactionState.coinCount ?: stat.coin))
                DetailStatItem(DetailGlyph.Favorite, formatCount(interactionState.favoriteCount ?: stat.favorite))
                DetailStatItem(DetailGlyph.Share, formatCount(interactionState.shareCount ?: stat.share))
            }
        }
        if (showDescription) {
            DetailDescriptionLinks(
                description = description,
                maxDurationMs = maxDurationMs,
                onSeek = onSeek,
                onOpenVideo = onOpenVideo,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DetailCopyText(
                text = detail.bvid,
                onClick = {
                    clipboard.setText(AnnotatedString(detail.bvid))
                    copied = detail.bvid
                    Toast.makeText(context, "已复制 BV 号", Toast.LENGTH_SHORT).show()
                },
            )
            DetailCopyText(
                text = "av" + detail.aid,
                onClick = {
                    clipboard.setText(AnnotatedString("av" + detail.aid))
                    copied = "av" + detail.aid
                    Toast.makeText(context, "已复制 av 号", Toast.LENGTH_SHORT).show()
                },
            )
            if (copied != null) Text("已复制", style = TextStyles.footnote, color = DetailEmphasis)
        }
        if (state.extras.tags.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(state.extras.tags.distinct(), key = { it }) { tag ->
                    Text(
                        text = "#" + tag,
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.heightIn(min = 32.dp).padding(vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailStatItem(glyph: DetailGlyph, text: String) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        DetailLineIcon(glyph, null, colors.textSecondary, Modifier.size(16.dp))
        Text(text = text, style = TextStyles.footnote, color = colors.textSecondary, maxLines = 1)
    }
}

@Composable
private fun DetailCopyText(text: String, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(Corners.xs)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = TextStyles.footnote, color = colors.textSecondary, maxLines = 1)
    }
}

@Composable
private fun DetailDescriptionLinks(
    description: String,
    maxDurationMs: Long,
    onSeek: (Long) -> Unit,
    onOpenVideo: (String?, Long?, Long?, Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val accent = colors.emphasis
    val annotated = remember(description, maxDurationMs, accent) {
        buildDetailDescriptionAnnotated(description, maxDurationMs, accent)
    }
    val hasActions = annotated.getStringAnnotations("DETAIL_LINK", 0, annotated.length).isNotEmpty() ||
        annotated.getStringAnnotations("DETAIL_VIDEO", 0, annotated.length).isNotEmpty() ||
        annotated.getStringAnnotations("DETAIL_TIME", 0, annotated.length).isNotEmpty()
    if (!hasActions) {
        Text(text = annotated, style = TextStyles.bodyCompact, color = colors.text)
        return
    }
    @Suppress("DEPRECATION")
    ClickableText(
        text = annotated,
        style = TextStyles.bodyCompact.copy(color = colors.text),
        onClick = { offset ->
            annotated.getStringAnnotations("DETAIL_TIME", offset, offset).firstOrNull()?.let { annotation ->
                annotation.item.toLongOrNull()?.let(onSeek)
                return@ClickableText
            }
            annotated.getStringAnnotations("DETAIL_LINK", offset, offset).firstOrNull()?.let { annotation ->
                openAppLink(context, navigator, annotation.item)
                return@ClickableText
            }
            annotated.getStringAnnotations("DETAIL_VIDEO", offset, offset).firstOrNull()?.let { annotation ->
                val raw = annotation.item
                if (raw.startsWith("aid:")) {
                    onOpenVideo(null, raw.removePrefix("aid:").toLongOrNull(), null, 1)
                } else {
                    onOpenVideo(raw, null, null, 1)
                }
            }
        },
    )
}

private fun buildDetailDescriptionAnnotated(
    description: String,
    maxDurationMs: Long,
    accent: Color,
): AnnotatedString =
    buildAnnotatedString {
        tokenizeDetailDescription(description, maxDurationMs).forEach { token ->
            when (token) {
                is DetailDescriptionToken.Plain -> append(token.text)
                is DetailDescriptionToken.Link -> {
                    val start = length
                    addStringAnnotation("DETAIL_LINK", token.url, start, start + token.text.length)
                    pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                    append(token.text)
                    pop()
                }
                is DetailDescriptionToken.VideoRef -> {
                    val start = length
                    val annotation = token.bvid ?: ("aid:" + (token.aid ?: 0L))
                    addStringAnnotation("DETAIL_VIDEO", annotation, start, start + token.text.length)
                    pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                    append(token.text)
                    pop()
                }
                is DetailDescriptionToken.Mention -> {
                    pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                    append(token.text)
                    pop()
                }
                is DetailDescriptionToken.TimeCode -> {
                    val start = length
                    addStringAnnotation("DETAIL_TIME", token.timeMs.toString(), start, start + token.text.length)
                    pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                    append(token.text)
                    pop()
                }
            }
        }
    }

@Composable
private fun DetailFollowAction(state: VideoInteractionState) {
    val colors = ExtendedTheme.colors
    val followed = state.followed
    val enabled = state.pending == null
    Box(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .hyperOsControlSurface(shape = Corners.full, selected = !followed)
            .alpha(if (enabled) 1f else 0.55f)
            .clickable(enabled = enabled, role = Role.Button, onClick = state::toggleFollow)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                state.pending == "follow" -> "处理中"
                followed -> "已关注"
                else -> "关注"
            },
            style = TextStyles.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (followed) colors.text else colors.onInvertChip,
            maxLines = 1,
        )
    }
}

@Composable
private fun DetailActionRail(
    state: VideoInteractionState,
    detail: VideoDetailDto,
    onOpenSpace: () -> Unit,
    onOpenTimeline: () -> Unit,
    onSendDanmaku: () -> Unit,
    onToggleDanmaku: () -> Unit,
    danmakuEnabled: Boolean,
    onSubmitSegment: (() -> Unit)?,
    coverAvailable: Boolean,
    savingCover: Boolean,
    coverStatus: String?,
    onSaveCover: () -> Unit,
    onClearCoverStatus: (() -> Unit)?,
    notesAvailable: Boolean,
    onOpenNotes: () -> Unit,
    downloadMessage: String?,
    onDownload: () -> Unit,
    onClearDownloadMessage: () -> Unit,
) {
    val enabled = state.pending == null
    val colors = ExtendedTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = detail.owner.mid > 0L, role = Role.Button, onClick = onOpenSpace),
                contentAlignment = Alignment.Center) {
                DetailNetworkAvatar(detail.owner.face, detail.owner.name, 34.dp)
            }
            Text(
                detail.owner.name.ifBlank { "UP 主" },
                style = TextStyles.name, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .clickable(enabled = detail.owner.mid > 0L, role = Role.Button, onClick = onOpenSpace)
                    .padding(horizontal = 8.dp).wrapContentHeight(),
            )
            if (state.showFollow) DetailFollowAction(state)
            Box {
                DetailIconButton(DetailGlyph.More, "更多操作", state::openMoreMenu, tint = colors.text, enabled = enabled)
                GlassDropdownMenu(expanded = state.showMoreMenu, onDismissRequest = state::dismissMoreMenu) {
                    DetailDropdownEntry(if (state.relation.dislike) "取消点踩" else "点踩", "反馈视频偏好", DetailGlyph.Dislike, state.relation.dislike, enabled) {
                        state.dismissMoreMenu()
                        state.toggleDislike()
                    }
                    DetailDropdownEntry("缓存视频", "选择清晰度与分 P", DetailGlyph.Download) {
                        state.dismissMoreMenu(); onDownload()
                    }
                    DetailDropdownEntry("时间轴", "分段、选集与高能片段", DetailGlyph.Clock) {
                        state.dismissMoreMenu(); onOpenTimeline()
                    }
                    DetailDropdownEntry("发弹幕", "在当前时间发送", DetailGlyph.Send) {
                        state.dismissMoreMenu(); onSendDanmaku()
                    }
                    DetailDropdownEntry(if (danmakuEnabled) "关闭弹幕" else "打开弹幕", "切换画面弹幕", DetailGlyph.Danmaku) {
                        state.dismissMoreMenu(); onToggleDanmaku()
                    }
                    val triple = state.relation.like && state.relation.coinCount > 0 && state.relation.favorite
                    DetailDropdownEntry(
                        text = if (triple) "三连 · 已完成" else "一键三连",
                        description = "点赞、投币并收藏",
                        glyph = DetailGlyph.Spark,
                        selected = triple,
                        enabled = enabled,
                        onClick = {
                            state.dismissMoreMenu()
                            if (state.pending == null) state.toggleTriple()
                        },
                    )
                    DetailDropdownEntry(
                        text = if (state.inLater == true) "移出稍后再看" else "稍后再看",
                        description = "管理稍后再看列表",
                        glyph = DetailGlyph.Clock,
                        selected = state.inLater == true,
                        enabled = enabled,
                        onClick = { state.dismissMoreMenu(); state.toggleLater() },
                    )
                    if (onSubmitSegment != null) {
                        DetailDropdownEntry(
                            text = "提交空降片段",
                            description = "标注可跳过的区间",
                            glyph = DetailGlyph.Clock,
                            enabled = enabled,
                            onClick = { state.dismissMoreMenu(); onSubmitSegment() },
                        )
                    }
                    if (coverAvailable) {
                        DetailDropdownEntry(
                            text = if (savingCover) "正在保存封面" else "保存封面",
                            description = "保存当前视频封面到本地",
                            glyph = DetailGlyph.Download,
                            enabled = !savingCover,
                            onClick = {
                                state.dismissMoreMenu()
                                onSaveCover()
                            },
                        )
                    }
                    if (notesAvailable) {
                        DetailDropdownEntry(
                            text = "查看笔记",
                            description = "查看视频笔记或开始记录",
                            glyph = DetailGlyph.List,
                            onClick = {
                                state.dismissMoreMenu()
                                onOpenNotes()
                            },
                        )
                    }
                    if (state.showFollow && state.loggedIn) {
                        DetailDropdownEntry(
                            text = if (state.blocked) "取消拉黑 UP 主" else "拉黑 UP 主",
                            description = if (state.blocked) "恢复查看该 UP 主" else "不再看到该作者内容",
                            glyph = DetailGlyph.Close,
                            enabled = enabled,
                            onClick = {
                                state.dismissMoreMenu()
                                if (state.pending == null) state.requestBlockToggle()
                            },
                        )
                    }
                    if (state.userRelation.followedBy) {
                        DetailDropdownEntry(
                            text = "移除粉丝",
                            description = "解除对方关注",
                            glyph = DetailGlyph.Close,
                            enabled = enabled,
                            onClick = {
                                state.dismissMoreMenu()
                                if (state.pending == null) state.removeFollower()
                            },
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            DetailRailAction(DetailGlyph.Like, "点赞", state.relation.like, enabled, state::toggleLike)
            DetailRailAction(DetailGlyph.Coin, "投币", state.relation.coinCount > 0, enabled) { state.openCoinPanel(inline = true) }
            DetailRailAction(DetailGlyph.Favorite, "收藏", state.relation.favorite, enabled) { state.openFavoritePanel(inline = true) }
            DetailRailAction(DetailGlyph.Share, "分享", false, true, state::shareToSystem)
        }
        if (state.inlineEditor) dev.biliglass.feature.interaction.VideoInteractionEditor(state)
        state.relationError?.takeIf { state.loggedIn && state.relationLoaded }?.let { error ->
            DetailNotice("互动状态加载失败：" + error, tint = DetailEmphasis, modifier = Modifier.padding(horizontal = 8.dp))
        }
        state.message?.takeIf { it.isNotBlank() }?.let { message ->
            DetailNotice(message, tint = ExtendedTheme.colors.textSecondary, modifier = Modifier.padding(horizontal = 8.dp))
        }
        downloadMessage?.takeIf { it.isNotBlank() }?.let { message ->
            DetailNotice(
                text = message,
                tint = ExtendedTheme.colors.textSecondary,
                onClick = onClearDownloadMessage,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        coverStatus?.takeIf { it.isNotBlank() }?.let { message ->
            DetailNotice(
                text = message,
                tint = if (savingCover) DetailEmphasis else ExtendedTheme.colors.textSecondary,
                onClick = onClearCoverStatus,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
internal fun androidx.compose.foundation.layout.RowScope.DetailRailAction(
    glyph: DetailGlyph,
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val tint = when {
        !active -> colors.textSecondary
        colors.isNightMode -> Color(0xFFFF85AA)
        else -> Color(0xFFCB235C)
    }
    Column(
        Modifier.weight(1f).heightIn(min = 60.dp).clip(Corners.md)
            .alpha(if (enabled) 1f else .45f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = if (active && glyph == DetailGlyph.Like) "取消点赞" else label
                if (active) stateDescription = "已选中"
            }.padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        DetailLineIcon(glyph, null, tint, Modifier.size(26.dp))
        Text(label, style = TextStyles.caption, color = tint, maxLines = 1)
    }
}

@Composable
private fun DetailDropdownEntry(
    text: String,
    description: String,
    glyph: DetailGlyph,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    DropdownMenuItem(
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.heightIn(min = 52.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DetailLineIcon(glyph, null, if (selected) DetailEmphasis else colors.textSecondary, Modifier.size(19.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text, style = TextStyles.label, color = if (selected) DetailEmphasis else colors.text)
                Text(description, style = TextStyles.footnote, color = colors.textSecondary)
            }
            if (selected) DetailLineIcon(DetailGlyph.Check, null, DetailEmphasis, Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DetailCommentsPreview(
    totalCount: Long,
    firstComment: dev.biliglass.data.contract.ReplyDto?,
    unavailable: String?,
    onOpenComments: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(modifier.fillMaxWidth().testTag("comments_preview_card").clip(Corners.md)
        .background(colors.card).clickable(role = Role.Button, onClickLabel = "打开评论", onClick = onOpenComments)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("评论", style = TextStyles.label, color = colors.text)
            Text(formatCount(totalCount), style = TextStyles.caption, color = colors.textSecondary)
            Spacer(Modifier.weight(1f))
            DetailLineIcon(DetailGlyph.Comment, null, colors.textSecondary, Modifier.size(18.dp))
        }
        if (firstComment != null && unavailable == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailNetworkAvatar(firstComment.member.face, firstComment.member.uname, 30.dp)
                Text(firstComment.message, style = TextStyles.bodyCompact, color = colors.text,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text(unavailable ?: if (totalCount == 0L) "还没有评论，来说两句" else "查看评论",
                style = TextStyles.caption, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DetailPagesPanel(
    detail: VideoDetailDto,
    selectedIndex: Int,
    isPgc: Boolean,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    var expanded by rememberSaveable(detail.bvid, detail.aid) { mutableStateOf(false) }
    val safeIndex = selectedIndex.coerceIn(0, (detail.pages.size - 1).coerceAtLeast(0))
    val current = detail.pages.getOrNull(safeIndex)
    val progress = detailProgressFraction(safeIndex, detail.pages.size)
    val currentLabel = current?.let { page ->
        if (isPgc) page.part.ifBlank { "第" + (safeIndex + 1) + "集" }
        else "P" + (safeIndex + 1) + " " + page.part
    }.orEmpty()

    DetailPanel(modifier = modifier, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DetailLineIcon(DetailGlyph.List, null, DetailEmphasis, Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("视频选集", style = TextStyles.nameCompact, color = colors.text)
                Text(
                    text = currentLabel,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = (safeIndex + 1).toString() + " / " + detail.pages.size,
                style = TextStyles.caption,
                color = colors.textSecondary,
            )
            if (detail.pages.size > 4) {
                DetailTextAction(
                    text = if (expanded) "收起" else "展开",
                    onClick = { expanded = !expanded },
                    tint = colors.text,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(colors.inset)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(DetailEmphasis),
            )
        }
        Spacer(Modifier.height(6.dp))
        if (expanded) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 288.dp),
                state = rememberLazyListState((safeIndex - 1).coerceAtLeast(0)),
            ) {
                itemsIndexed(detail.pages) { index, page ->
                    DetailPageRow(
                        index = index,
                        part = page.part,
                        durationSeconds = page.durationSeconds,
                        selected = index == safeIndex,
                        enabled = page.cid > 0L,
                        isPgc = isPgc,
                        onClick = { expanded = false; onSelectPage(index) },
                    )
                }
            }
        }
        if (expanded) return@DetailPanel
        val tabs = rememberLazyListState(safeIndex)
        LaunchedEffect(safeIndex) { tabs.scrollToItem(safeIndex) }
        LazyRow(state = tabs, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(detail.pages, key = { index, page -> index.toString() + "-" + page.cid }) { index, page ->
                DetailPageTab(
                    index = index,
                    part = page.part,
                    selected = index == safeIndex,
                    enabled = page.cid > 0L,
                    isPgc = isPgc,
                    onClick = { onSelectPage(index) },
                )
            }
        }
    }
}

@Composable
private fun DetailPageTab(
    index: Int,
    part: String,
    selected: Boolean,
    enabled: Boolean,
    isPgc: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .width(152.dp)
            .heightIn(min = 62.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(Corners.sm)
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
            .semantics { stateDescription = if (selected) "正在播放" else "未选中" }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
            Text(
                text = if (isPgc) "第" + (index + 1) + "集" else "P" + (index + 1),
                style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                color = if (selected) DetailEmphasis else colors.text,
                maxLines = 1,
            )
            Text(
                text = part.ifBlank { if (isPgc) "第" + (index + 1) + "集" else "分P " + (index + 1) },
                style = TextStyles.footnote,
                color = if (selected) colors.text else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(DetailEmphasis),
            )
        }
    }
}

@Composable
private fun DetailPageRow(
    index: Int,
    part: String,
    durationSeconds: Long?,
    selected: Boolean,
    enabled: Boolean,
    isPgc: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(Corners.sm)
            .background(
                if (selected) colors.text.copy(alpha = if (colors.isNightMode) 0.07f else 0.05f) else Color.Transparent,
                Corners.sm,
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(24.dp)
                .clip(CircleShape)
                .background(if (selected) DetailEmphasis else Color.Transparent),
        )
        Text(
            text = if (isPgc) "第" + (index + 1) + "集" else "P" + (index + 1),
            style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) DetailEmphasis else colors.textSecondary,
            maxLines = 1,
        )
        Text(
            text = part.ifBlank { "未命名分P" },
            style = TextStyles.caption,
            color = if (selected) DetailEmphasis else colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        durationSeconds?.takeIf { it > 0L }?.let { duration ->
            Text(detailPlaybackTime(duration * 1000L), style = TextStyles.footnote, color = colors.textSecondary)
        }
    }
}

@Composable
internal fun DetailCollectionPanel(
    collection: VideoCollection,
    currentBvid: String?,
    currentAid: Long?,
    currentCid: Long?,
    currentPage: Int,
    status: String?,
    onSelectEpisode: (CollectionEpisode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val episodes = collection.episodes
    if (episodes.isEmpty()) return
    val colors = ExtendedTheme.colors
    var listOpen by rememberSaveable(collection.id, collection.title, "open") { mutableStateOf(true) }
    var expanded by rememberSaveable(collection.id, collection.title) { mutableStateOf(false) }
    var reversed by rememberSaveable(collection.id, collection.title) { mutableStateOf(false) }
    val currentIndex = remember(episodes, currentBvid, currentAid, currentCid, currentPage) {
        episodes.indexOfFirst { it.isPlaying(currentBvid, currentAid, currentCid, currentPage) }
    }
    val title = collection.title.ifBlank { "视频合集" }
    val summary = if (currentIndex >= 0) "${currentIndex + 1} / ${episodes.size}" else "共 ${episodes.size} 集"
    val orderedIndex = if (reversed && currentIndex >= 0) episodes.lastIndex - currentIndex else currentIndex
    val preview = episodePreview(episodes.size, orderedIndex)
    fun originalIndex(position: Int) = if (reversed) episodes.lastIndex - position else position

    @Composable
    fun sortAction() {
        DetailTextAction(
            text = if (reversed) "正序" else "倒序",
            onClick = { reversed = !reversed },
            modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp),
            tint = colors.textSecondary,
        )
    }

    DetailPanel(modifier, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(Corners.sm)
                    .clickable(role = Role.Button, onClickLabel = if (listOpen) "收起合集" else "展开合集") {
                        listOpen = !listOpen
                    }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailLineIcon(DetailGlyph.List, null, colors.text, Modifier.size(18.dp))
                Text(title, style = TextStyles.name, color = colors.text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(summary, style = TextStyles.caption, color = colors.textSecondary, maxLines = 1)
                val angle = animateFloatAsState(
                    if (listOpen) 180f else 0f,
                    animationSpec = LocalMotionConfig.current.selection(),
                    label = "collectionChevron",
                )
                DetailLineIcon(DetailGlyph.ChevronDown, null, colors.textSecondary,
                    Modifier.size(14.dp).graphicsLayer { rotationZ = angle.value })
            }
            if (listOpen && episodes.size > 1) sortAction()
        }
        status?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = TextStyles.caption, color = colors.textSecondary, modifier = Modifier.padding(6.dp))
        }
        if (listOpen && !expanded) {
            for (position in preview) {
                val index = originalIndex(position)
                DetailEpisodeRow(index, episodes[index], index == currentIndex) { onSelectEpisode(episodes[index]) }
            }
            if (episodes.size > EPISODE_PREVIEW_COUNT) {
                DetailHairline(Modifier.padding(horizontal = 6.dp))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Corners.sm)
                        .clickable(role = Role.Button) { expanded = true },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    Text("展开全部", style = TextStyles.label, color = colors.text)
                    DetailLineIcon(DetailGlyph.ChevronDown, null, colors.textSecondary,
                        Modifier.size(14.dp).graphicsLayer { rotationZ = -90f })
                }
            }
        }
        if (listOpen && expanded) {
            val anchor = (orderedIndex - 1).coerceAtLeast(0)
            val list = rememberLazyListState(anchor)
            LaunchedEffect(reversed, currentIndex) { list.scrollToItem(anchor) }
            val scope = rememberCoroutineScope()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (currentIndex >= 0) {
                    DetailTextAction("定位当前集", onClick = { scope.launch { list.scrollToItem(anchor) } })
                }
                Spacer(Modifier.weight(1f))
                DetailTextAction("收起列表", onClick = { expanded = false })
            }
            LazyColumn(state = list, modifier = Modifier.heightIn(max = 320.dp).testTag("collection_episodes")) {
                items(episodes.size) { position ->
                    val index = originalIndex(position)
                    DetailEpisodeRow(index, episodes[index], index == currentIndex) {
                        expanded = false
                        onSelectEpisode(episodes[index])
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailEpisodeRow(index: Int, episode: CollectionEpisode, isCurrent: Boolean, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Corners.sm)
            .background(if (isCurrent) colors.emphasis.copy(alpha = 0.09f) else Color.Transparent)
            .semantics { selected = isCurrent }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.widthIn(min = 24.dp), contentAlignment = Alignment.Center) {
            if (isCurrent) {
                DetailLineIcon(DetailGlyph.Play, null, colors.emphasis, Modifier.size(18.dp))
            } else {
                Text((index + 1).toString(), style = TextStyles.caption, color = colors.textSecondary)
            }
        }
        Text(
            text = episode.title.ifBlank { "第${index + 1}集" },
            style = if (isCurrent) TextStyles.nameCompact else TextStyles.bodyCompact,
            color = colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isCurrent) Text("正在播放", style = TextStyles.footnote, color = colors.emphasis)
    }
}

@Composable
private fun DetailAiSummaryPanel(
    summary: String?,
    outline: List<dev.biliglass.data.video.AiOutlineItem>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    DetailPanel(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DetailLineIcon(DetailGlyph.Spark, null, DetailEmphasis, Modifier.size(19.dp))
            Text("AI 视频总结", style = TextStyles.name, color = colors.text)
        }
        summary?.takeIf { it.isNotBlank() }?.let { text ->
            Spacer(Modifier.height(8.dp))
            Text(text, style = TextStyles.bodyCompact, color = colors.textSecondary)
        }
        if (outline.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            outline.forEach { point ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(Corners.sm)
                        .clickable(role = Role.Button) { onSeek(point.timestampMs) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        detailPlaybackTime(point.timestampMs),
                        style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = DetailEmphasis,
                    )
                    Text(
                        point.content,
                        style = TextStyles.caption,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailChaptersPanel(
    chapters: List<dev.biliglass.data.video.Chapter>,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val activeIndex = activeDetailTimeRangeIndex(
        ranges = chapters.map { DetailTimeRange(it.startMs, it.endMs) },
        positionMs = positionMs,
    )
    DetailPanel(modifier = modifier) {
        DetailSectionHeader("视频章节", subtitle = "点击时间跳转")
        chapters.forEachIndexed { index, chapter ->
            val active = index == activeIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(Corners.sm)
                    .background(
                        if (active) colors.text.copy(alpha = if (colors.isNightMode) 0.07f else 0.05f) else Color.Transparent,
                        Corners.sm,
                    )
                    .clickable(role = Role.Button) { onSeek(chapter.startMs) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(24.dp)
                        .clip(CircleShape)
                        .background(if (active) DetailEmphasis else Color.Transparent),
                )
                Text(
                    detailPlaybackTime(chapter.startMs),
                    style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = if (active) DetailEmphasis else colors.textSecondary,
                )
                Text(
                    chapter.title.ifBlank { "章节 " + (index + 1) },
                    style = TextStyles.caption,
                    color = if (active) DetailEmphasis else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DetailViewPointsPanel(
    points: List<dev.biliglass.data.video.ViewPoint>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    DetailPanel(modifier = modifier) {
        DetailSectionHeader("视频分段", subtitle = "点击标题跳转")
        points.forEach { point ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .clip(Corners.sm)
                    .clickable(role = Role.Button) { onSeek(point.fromMs) }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    detailPlaybackTime(point.fromMs),
                    style = TextStyles.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = DetailEmphasis,
                )
                Text(
                    point.content,
                    style = TextStyles.caption,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DetailInteractionPanel(
    state: VideoDetailUiState,
    onRetry: () -> Unit,
    onMessage: (String?) -> Unit,
    onSelectChoice: (InteractionChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    DetailPanel(modifier = modifier) {
        DetailSectionHeader("分支互动")
        when {
            state.interactionLoading -> Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DetailEmphasis)
                Text("正在加载互动内容", style = TextStyles.caption, color = colors.textSecondary)
            }
            state.interactionError != null -> Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    state.interactionError,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                DetailTextAction("重试", onRetry, tint = DetailEmphasis)
            }
            else -> state.interactionInfo?.questions.orEmpty().forEachIndexed { questionIndex, question ->
                if (question.choices.isNotEmpty()) {
                    Text(
                        text = question.question.ifBlank { "请选择剧情走向" },
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        modifier = Modifier.padding(top = if (questionIndex == 0) 0.dp else 14.dp, bottom = 4.dp),
                    )
                    question.choices.forEachIndexed { choiceIndex, choice ->
                        val label = choice.option.ifBlank { "选项 " + (choiceIndex + 1) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .alpha(if (choice.isUnavailable) 0.42f else 1f)
                                .clip(Corners.sm)
                                .clickable(enabled = !choice.isUnavailable, role = Role.Button) {
                                    onSelectChoice(choice)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (choice.isDefault) DetailEmphasis else colors.textDisabled),
                            )
                            Text(
                                text = if (choice.isUnavailable) label + "（不可用）" else label,
                                style = TextStyles.caption,
                                color = if (choice.isDefault) DetailEmphasis else colors.text,
                                modifier = Modifier.weight(1f),
                            )
                            if (choice.isDefault) {
                                DetailLineIcon(DetailGlyph.Check, "已选择", DetailEmphasis, Modifier.size(17.dp))
                            }
                        }
                    }
                }
            }
        }
        state.interactionActionMessage?.let { message ->
            DetailNotice(
                text = message,
                tint = colors.warning,
                onClick = { onMessage(null) },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun DetailStaffPanel(
    staff: List<dev.biliglass.data.video.StaffMember>,
    onOpenMember: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    DetailPanel(modifier = modifier) {
        DetailSectionHeader("制作团队")
        staff.take(10).forEach { member ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(Corners.sm)
                    .clickable(enabled = member.mid > 0L, role = Role.Button) { onOpenMember(member.mid) }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DetailNetworkAvatar(member.face, member.name, 34.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = member.name.ifBlank { "未知成员" },
                        style = TextStyles.caption,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = member.role.ifBlank { "制作" },
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailOfflineCover(coverPath: String, modifier: Modifier = Modifier) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val loader = remember(context) { AppImageLoader.get(context) }
    AsyncImage(
        model = ImageRequest.Builder(context).data(File(coverPath)).crossfade(false).build(),
        imageLoader = loader,
        contentDescription = "离线封面",
        contentScale = ContentScale.Crop,
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card),
    )
}

@Composable
private fun DetailQueuePanel(
    items: List<dev.biliglass.playback.PlaybackQueueItem>,
    currentIndex: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val safeIndex = currentIndex.coerceIn(0, items.lastIndex)
    DetailPanel(modifier = modifier) {
        DetailSectionHeader(
            title = "播放队列",
            subtitle = (safeIndex + 1).toString() + " / " + items.size,
            trailing = {
                DetailTextAction("上一首", onPrevious, tint = colors.textSecondary)
                DetailTextAction("下一首", onNext, tint = colors.textSecondary)
            },
        )
        val start = (safeIndex - 1).coerceAtLeast(0)
        val end = (start + 5).coerceAtMost(items.size)
        for (index in start until end) {
            val entry = items[index]
            val selected = index == safeIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(Corners.sm)
                    .background(
                        if (selected) colors.text.copy(alpha = if (colors.isNightMode) 0.07f else 0.05f) else Color.Transparent,
                        Corners.sm,
                    )
                    .clickable(role = Role.Button) { onSelect(index) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = (index + 1).toString(),
                    style = TextStyles.caption,
                    color = if (selected) DetailEmphasis else colors.textSecondary,
                    modifier = Modifier.width(24.dp),
                )
                Text(
                    text = entry.title.ifBlank { entry.bvid ?: ("视频 " + (index + 1)) },
                    style = TextStyles.caption,
                    color = if (selected) DetailEmphasis else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DetailSponsorPanel(
    segments: List<SkipSegment>,
    busy: Boolean,
    message: String?,
    onSeek: (Long) -> Unit,
    onVote: (SkipSegment, Boolean) -> Unit,
    onOpenSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    DetailPanel(modifier = modifier) {
        DetailSectionHeader(
            title = if (segments.isEmpty()) "空降助手" else "空降助手 · " + segments.size + " 段",
            subtitle = "自动跳过或手动投票",
            trailing = { DetailTextAction("提交片段", onOpenSubmit, tint = DetailEmphasis) },
        )
        message?.takeIf { it.isNotBlank() }?.let { status ->
            Text(status, style = TextStyles.caption, color = colors.textSecondary, modifier = Modifier.padding(vertical = 6.dp))
        }
        if (segments.isEmpty()) {
            Text(
                text = "当前视频暂无空降片段，可提交新的片段。",
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        } else {
            segments.forEach { segment ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Corners.sm)
                        .clickable(role = Role.Button) { onSeek(segment.startMs) }
                        .padding(vertical = 8.dp),
                ) {
                    Text(
                        text = sponsorCategoryLabel(segment.category) + " · " +
                            detailPlaybackTime(segment.startMs) + " - " + detailPlaybackTime(segment.endMs),
                        style = TextStyles.caption,
                        color = colors.text,
                    )
                    segment.votes?.let { votes ->
                        Text("票数 " + votes, style = TextStyles.footnote, color = colors.textSecondary)
                    }
                    if (segment.uuid.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DetailTextAction(
                                text = "赞",
                                onClick = { if (!busy) onVote(segment, true) },
                                enabled = !busy,
                                tint = colors.textSecondary,
                            )
                            DetailTextAction(
                                text = "踩",
                                onClick = { if (!busy) onVote(segment, false) },
                                enabled = !busy,
                                tint = colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailExtrasStatus(
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    DetailPanel(modifier = modifier, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DetailEmphasis)
                Text("正在加载更多视频信息", style = TextStyles.caption, color = colors.textSecondary)
            } else if (error != null) {
                Text(
                    error,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                DetailTextAction("重试", onRetry, tint = DetailEmphasis)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SponsorSubmitDialog(
    currentPositionMs: Long,
    durationMs: Long,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (startMs: Long, endMs: Long, category: String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val defaultStartSec = (currentPositionMs / 1000L).coerceAtLeast(0L)
    val defaultEndSec = ((currentPositionMs + 10_000L).coerceAtMost(durationMs.coerceAtLeast(currentPositionMs + 10_000L)) / 1000L)
    var startText by remember { mutableStateOf(defaultStartSec.toString()) }
    var endText by remember { mutableStateOf(defaultEndSec.toString()) }
    var category by remember { mutableStateOf("sponsor") }
    val categories = listOf(
        "sponsor" to "赞助广告",
        "selfpromo" to "自我推广",
        "intro" to "片头",
        "outro" to "片尾",
        "interaction" to "三连提醒",
        "music_offtopic" to "非音乐",
    )
    val parsedStart = startText.trim().toDoubleOrNull()?.let { (it * 1000.0).toLong() }
    val parsedEnd = endText.trim().toDoubleOrNull()?.let { (it * 1000.0).toLong() }
    val valid = parsedStart != null && parsedEnd != null && parsedStart >= 0L && parsedEnd > parsedStart

    GlassDialog(
        title = "提交空降片段",
        subtitle = "输入起止秒数并选择片段类别",
        onDismiss = onDismiss,
        dismissEnabled = !busy,
        actions = {
            GlassButton(text = "取消", enabled = !busy, prominent = false, onClick = onDismiss)
            GlassButton(
                text = if (busy) "提交中" else "提交",
                enabled = !busy && valid,
                onClick = { if (parsedStart != null && parsedEnd != null) onSubmit(parsedStart, parsedEnd, category) },
            )
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassInputField(
                value = startText,
                onValueChange = { startText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) },
                label = "开始（秒）",
                placeholder = "开始（秒）",
                modifier = Modifier.weight(1f),
            )
            GlassInputField(
                value = endText,
                onValueChange = { endText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(10) },
                label = "结束（秒）",
                placeholder = "结束（秒）",
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = "片段类别",
            style = TextStyles.label,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { (key, label) ->
                GlassChip(
                    text = label,
                    selected = category == key,
                    onClick = { category = key },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RelatedVideoCard(
    related: RelatedVideo,
    onOpen: () -> Unit,
    onHide: () -> Unit,
    onBlockOwner: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    var menuExpanded by remember(related.bvid, related.aid) { mutableStateOf(false) }
    Box(modifier = modifier.testTag("related_video")) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = "播放 " + related.title,
                    onLongClickLabel = "更多操作",
                    onLongClick = { menuExpanded = true },
                    onClick = onOpen,
                )
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.42f)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.card),
            ) {
                if (!related.pic.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(related.pic).crossfade(false).build(),
                        imageLoader = imageLoader,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    DetailLineIcon(
                        DetailGlyph.Play,
                        null,
                        colors.textSecondary,
                        Modifier.align(Alignment.Center).size(26.dp),
                    )
                }
                related.durationSeconds?.takeIf { it > 0L }?.let { duration ->
                    Text(
                        text = detailPlaybackTime(duration * 1000L),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 6.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).height(100.dp)) {
                Text(
                    text = related.title,
                    color = colors.text,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    letterSpacing = 0.3.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val ownerLine = listOfNotNull(formatRelatedDate(related.pubdate), related.ownerName)
                    .filter { it.isNotBlank() }.joinToString("  ")
                if (ownerLine.isNotBlank()) {
                    Text(
                        text = ownerLine,
                        modifier = Modifier.padding(end = 32.dp),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RelatedStat(DetailGlyph.Play, related.viewCount)
                    RelatedStat(DetailGlyph.Danmaku, related.danmakuCount)
                }
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 4.dp)
                .size(48.dp)
                .clip(Corners.full)
                .clickable(role = Role.Button) { menuExpanded = true }
                .semantics { contentDescription = "更多推荐操作" },
            contentAlignment = Alignment.Center,
        ) {
            DetailLineIcon(DetailGlyph.More, null, colors.textSecondary, Modifier.size(17.dp))
        }
        GlassDropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            DropdownMenuItem(
                onClick = {
                    menuExpanded = false
                    onHide()
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("不感兴趣", style = TextStyles.label, color = colors.text) }
            if (onBlockOwner != null) {
                DropdownMenuItem(
                    onClick = {
                        menuExpanded = false
                        onBlockOwner()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("屏蔽 UP 主", style = TextStyles.label, color = colors.text) }
            }
        }
    }
}

@Composable
private fun RelatedStat(glyph: DetailGlyph, value: Long) {
    val tint = ExtendedTheme.colors.textSecondary.copy(alpha = 0.8f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        DetailLineIcon(glyph, null, tint, Modifier.size(13.dp))
        Text(formatCount(value), color = tint, fontSize = 12.sp, maxLines = 1)
    }
}

private fun formatRelatedDate(epochSeconds: Long?): String {
    if (epochSeconds == null || epochSeconds <= 0L) return ""
    val diffMs = System.currentTimeMillis() - epochSeconds * 1000L
    if (diffMs < 0L) return ""
    val minutes = diffMs / 60_000L
    if (minutes < 1L) return "刚刚"
    if (minutes < 60L) return "${minutes}分钟前"
    val hours = minutes / 60L
    if (hours < 24L) return "${hours}小时前"
    val days = hours / 24L
    if (days < 4L) return "${days}天前"
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(epochSeconds * 1000L))
}

private fun sponsorCategoryLabel(category: String): String = when (category) {
    "sponsor" -> "赞助"
    "selfpromo" -> "推广"
    "intro" -> "片头"
    "outro" -> "片尾"
    "interaction" -> "三连提醒"
    "music_offtopic" -> "非音乐"
    else -> "其他"
}

private fun formatDetailDate(epochSeconds: Long?): String {
    if (epochSeconds == null || epochSeconds <= 0L) return ""
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(epochSeconds * 1000L))
}
