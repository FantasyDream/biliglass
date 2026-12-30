package dev.biliglass.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import dev.biliglass.feature.video.player.TimelineMenu
import dev.biliglass.feature.video.player.rememberChapterMarks
import dev.biliglass.feature.video.player.rememberTimeline
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.video.InteractionChoice
import dev.biliglass.data.video.RelatedVideo
import dev.biliglass.data.playback.SkipSegment
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.feature.interaction.VideoInteractionState

@Composable
internal fun VideoDetailContentPane(
    detail: VideoDetailDto,
    state: VideoDetailUiState,
    interactionState: VideoInteractionState,
    viewModel: VideoDetailViewModel,
    showingComments: Boolean,
    introListState: LazyListState,
    commentsListState: LazyListState,
    isPgc: Boolean,
    onSelectComments: (Boolean) -> Unit,
    onOpenSendDanmaku: () -> Unit,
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
    onOpenVideo: (String?, Long?, Long?, Int) -> Unit,
    onOpenDownload: () -> Unit,
    onClearDownloadMessage: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    var timelineVisible by remember(state.playback.cid, state.isFullscreen) { mutableStateOf(false) }
    if (timelineVisible) {
        val chapters = rememberChapterMarks(state)
        TimelineMenu(state, chapters, rememberTimeline(state, chapters), viewModel) { timelineVisible = false }
    }
    Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
        if (showingComments) {
            CommentsContent(
                detail = detail,
                state = state,
                listState = commentsListState,
                viewModel = viewModel,
                onSeek = onSeek,
                onClose = { onSelectComments(false) },
            )
        } else {
            IntroContent(
                detail = detail,
                state = state,
                interactionState = interactionState,
                listState = introListState,
                isPgc = isPgc,
                onOpenComments = { onSelectComments(true) },
                onOpenTimeline = { timelineVisible = true },
                onSendDanmaku = onOpenSendDanmaku,
                onToggleDanmaku = { viewModel.setDanmakuEnabled(!state.danmakuEnabled) },
                onSelectPage = onSelectPage,
                onSeek = onSeek,
                onRetryExtras = onRetryExtras,
                onRetryInteraction = onRetryInteraction,
                onInteractionMessage = onInteractionMessage,
                onSelectInteractionChoice = onSelectInteractionChoice,
                onHideRelated = onHideRelated,
                onBlockRelatedOwner = onBlockRelatedOwner,
                onClearRelatedMessage = onClearRelatedMessage,
                onVoteSkipSegment = onVoteSkipSegment,
                onSubmitSkipSegment = onSubmitSkipSegment,
                onSelectQueueIndex = onSelectQueueIndex,
                onPreviousQueue = onPreviousQueue,
                onNextQueue = onNextQueue,
                onSelectEpisode = viewModel::selectCollectionEpisode,
                onOpenVideo = onOpenVideo,
                onOpenDownload = onOpenDownload,
                onClearDownloadMessage = onClearDownloadMessage,
            )
        }
    }
}

