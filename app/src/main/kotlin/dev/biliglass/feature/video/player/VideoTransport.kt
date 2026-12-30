package dev.biliglass.feature.video.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import dev.biliglass.playback.PlaybackState
import kotlinx.coroutines.delay

internal val TransportAccent = Color(0xFFF43970)
private val softWhite = Color.White.copy(alpha = .76f)

internal object TransportGlyph {
    private fun line(name: String, path: String) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color.White),
                strokeLineWidth = 1.75f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }.build()
    private fun filled(name: String, path: String) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.White))
        }.build()
    val volume: ImageVector by lazy { PlayerPanelIcons.Volume }
    val muted = line(
        "Muted",
        "M3.8,9.6 L6.9,9.6 Q7.3,9.6 7.6,9.2 L10.3,6.6 Q11.3,5.7 11.3,7.1 L11.3,16.9 Q11.3,18.3 10.3,17.4 " +
            "L7.6,14.8 Q7.3,14.4 6.9,14.4 L3.8,14.4 Q3,14.4 3,13.6 L3,10.4 Q3,9.6 3.8,9.6 Z " +
            "M15.5,9.4 Q17.7,11.2 20,14.6 M20,9.4 Q17.7,11.2 15.5,14.6",
    )
    val previous = filled(
        "Previous",
        "M6.6,5.3 C7.2,5.3 7.6,5.7 7.6,6.3 L7.6,17.7 C7.6,18.3 7.2,18.7 6.6,18.7 C6,18.7 5.6,18.3 5.6,17.7 " +
            "L5.6,6.3 C5.6,5.7 6,5.3 6.6,5.3 Z M18.8,5.8 C19.5,5.4 20.2,5.9 20.2,6.7 L20.2,17.3 C20.2,18.1 19.5,18.6 18.8,18.2 " +
            "L9.1,12.9 C8,12.3 8,11.7 9.1,11.1 Z",
    )
    val next = filled(
        "Next",
        "M17.4,5.3 C18,5.3 18.4,5.7 18.4,6.3 L18.4,17.7 C18.4,18.3 18,18.7 17.4,18.7 C16.8,18.7 16.4,18.3 16.4,17.7 " +
            "L16.4,6.3 C16.4,5.7 16.8,5.3 17.4,5.3 Z M5.2,5.8 C4.5,5.4 3.8,5.9 3.8,6.7 L3.8,17.3 C3.8,18.1 4.5,18.6 5.2,18.2 " +
            "L14.9,12.9 C16,12.3 16,11.7 14.9,11.1 Z",
    )
    val trend = line(
        "Trend",
        "M3.5,17 Q3.2,16.5 3.8,15.9 L8.6,10.5 Q9.2,9.8 9.8,10.4 L13.3,13.7 L19.2,5.9 " +
            "Q19.7,5.2 20.4,5.7 Q21,6.2 20.6,6.9 L14.2,15.4 Q13.6,16.2 12.9,15.5 L9.5,12.3 L4.6,17.5 Q4.1,18.1 3.5,17 Z " +
            "M15.6,5.8 L20.6,5.8 Q21.2,5.8 21.2,6.4 L21.2,11.2",
    )
    val chapters = line(
        "Chapters",
        "M4.5,6.1 Q11.6,5.5 19.5,6.1 M10.5,12.1 Q14.2,11.7 19.5,12.1 M10.5,18.1 Q14.2,17.7 19.5,18.1 " +
            "M4.5,10.4 Q5.6,11.2 6.6,12.1 Q5.6,13.2 4.5,14 Z",
    )
    val collapse = line(
        "Collapse",
        "M9.2,4.6 L9.2,8.4 Q9.2,9.2 8.4,9.2 L4.6,9.2 M14.8,4.6 L14.8,8.4 Q14.8,9.2 15.6,9.2 L19.4,9.2 " +
            "M19.4,14.8 L15.6,14.8 Q14.8,14.8 14.8,15.6 L14.8,19.4 M8.4,14.8 L4.6,14.8 M9.2,15.6 L9.2,19.4",
    )
    val rotate = line(
        "Rotate",
        "M3.8,9.3 A8.8,8.8 0,0 1 18.4,5.8 L20.2,7.3 M20.2,3.4 L20.2,7.3 L16.3,7.3 " +
            "M20.2,14.7 A8.8,8.8 0,0 1 5.6,18.2 L3.8,16.7 M3.8,20.6 L3.8,16.7 L7.7,16.7",
    )
    val pip = line(
        "PiP",
        "M6,4.8 L18,4.8 Q20,4.8 20,6.8 L20,17.2 Q20,19.2 18,19.2 L6,19.2 Q4,19.2 4,17.2 L4,6.8 Q4,4.8 6,4.8 Z " +
            "M12.4,11 Q11.2,11 11.2,12.2 L11.2,15.2 Q11.2,16.4 12.4,16.4 L17.6,16.4 Q18.8,16.4 18.8,15.2 L18.8,12.2 Q18.8,11 17.6,11 Z",
    )
    val unlock = line(
        "Unlock",
        "M7.2,10 L16.8,10 Q18,10 18,11.2 L18,18.8 Q18,20 16.8,20 L7.2,20 Q6,20 6,18.8 L6,11.2 Q6,10 7.2,10 Z " +
            "M8.7,10 L8.7,7.5 A3.4,3.4 0,0 1,15.3,6.6 M12,14 L12,16.2",
    )
}

@Composable
internal fun TransportAction(
    label: String,
    icon: ImageVector? = null,
    text: String? = null,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val tint = if (active) TransportAccent else Color.White
    Box(
        modifier.height(44.dp).widthIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
            .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint)
        else Text(text ?: label, color = tint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, modifier = Modifier.padding(horizontal = 7.dp))
    }
}

@Composable
internal fun PlayerClock() {
    var time by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            time = android.text.format.DateFormat.format("HH:mm", now).toString()
            delay(60_000L - now % 60_000L)
        }
    }
    Text(time, color = softWhite, fontSize = 12.sp, maxLines = 1)
}

internal fun currentDefinition(state: VideoDetailUiState): String {
    val source = state.currentPlayable ?: return "画质"
    val track = source.videoTracks.firstOrNull { it.stableId == state.playback.videoTrackId }
    return when (track?.qualityId ?: source.qualityId) {
        129 -> "Vivid"
        127 -> "8K"
        126 -> "杜比"
        125 -> "HDR"
        120 -> "4K"
        116 -> "1080P60"
        112 -> "1080P+"
        100 -> "修复"
        80 -> "1080P"
        74 -> "720P60"
        64 -> "720P"
        32 -> "480P"
        16 -> "360P"
        6 -> "240P"
        else -> "画质"
    }
}

internal val VideoDetailUiState.timelineDurationMs: Long
    get() {
        val page = detail?.pages?.getOrNull(selectedPageIndex)
        val cid = page?.cid ?: currentPlayable?.cid
        if (playback.durationMs > 0 && (cid == null || playback.cid == null || playback.cid == cid)) return playback.durationMs
        return currentPlayable?.takeIf { it.cid == cid }?.timeBase?.durationMs?.takeIf { it > 0 }
            ?: page?.durationSeconds?.takeIf { it in 1..Long.MAX_VALUE / 1000 }?.times(1000L)
            ?: 0L
    }

internal data class TimelineMark(val position: Long, val title: String)

@Composable
internal fun rememberChapterMarks(state: VideoDetailUiState): List<TimelineMark> {
    val extras = state.extras
    return remember(extras.chapters, extras.viewPoints, state.timelineDurationMs) {
        playerChapterMarks(extras.chapters, extras.viewPoints, state.timelineDurationMs)
    }
}

@Composable
internal fun rememberTimeline(state: VideoDetailUiState, chapters: List<TimelineMark>): List<TimelineMark> {
    val extras = state.extras
    return remember(chapters, extras.viewPoints, extras.aiOutline) {
        (chapters + extras.viewPoints.filter { it.type != 2 }.map { TimelineMark(it.fromMs, it.content) })
            .ifEmpty { extras.aiOutline.map { TimelineMark(it.timestampMs, it.content) } }
            .filter { it.position >= 0 && it.title.isNotBlank() }.distinctBy { it.position }.sortedBy { it.position }
    }
}

@Composable
internal fun PlayerTimeline(
    state: VideoDetailUiState, marks: List<TimelineMark>, preview: Long?, visible: Boolean,
    onPreview: (Long?) -> Unit, onSeek: (Long) -> Unit, modifier: Modifier = Modifier,
    onPrecision: (Boolean) -> Unit = {}, compact: Boolean = false,
) {
    val duration = state.timelineDurationMs
    val extras = state.extras
    val segments = remember(extras.viewPoints, extras.chapters, duration) {
        nativeSegments(extras.viewPoints, extras.chapters, duration)
    }
    val heat = remember(state.heat, state.showHeat, duration) {
        if (state.showHeat) state.heat.visible(duration) else emptyList()
    }
    Column(modifier.fillMaxWidth()) {
        if (heat.size > 1) HeatChart(heat, state.heat.stepMs, duration)
        if (state.playbackPreferences.showChapterBar && segments.isNotEmpty()) {
            ViewPointSegmentBar(segments, duration, onSeek, position = preview ?: state.playback.positionMs)
        }
        VideoTimeline(state, marks, preview, visible, onPreview, onSeek,
            onPrecision = onPrecision, compact = compact, chapters = segments)
    }
}

@Composable
internal fun VideoTimeline(
    state: VideoDetailUiState, marks: List<TimelineMark>, preview: Long?, visible: Boolean,
    onPreview: (Long?) -> Unit, onSeek: (Long) -> Unit, modifier: Modifier = Modifier,
    onPrecision: (Boolean) -> Unit = {}, compact: Boolean = false,
    chapters: List<NativeSegment> = emptyList(),
) {
    val duration = state.timelineDurationMs
    if (duration <= 0) return
    val position = preview ?: state.playback.positionMs
    val fraction = (position.toFloat() / duration).coerceIn(0f, 1f)
    val buffered = (state.playback.bufferedPositionMs.toFloat() / duration).coerceIn(0f, 1f)
    val chapterLabel = chapters.lastOrNull { position >= it.start }?.label
    val seek by rememberUpdatedState(onSeek)
    val update by rememberUpdatedState(onPreview)
    val precision by rememberUpdatedState(onPrecision)
    val input = if (!visible) Modifier else Modifier
        .testTag("player_progress")
        .semantics {
            contentDescription = "播放进度"
            stateDescription = buildString {
                append(formatTime(position))
                append(" / ")
                append(formatTime(duration))
                if (!chapterLabel.isNullOrBlank()) {
                    append(" · ")
                    append(chapterLabel)
                }
            }
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            setProgress { seek((it.coerceIn(0f, 1f) * duration).toLong()); true }
        }
        .pointerInput(duration, state.playback.cid) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val startX = down.position.x
                var lastX = startX
                var value = seekDragPosition(0L, startX, size.width, duration, false)
                var fine = false
                update(value)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.size > 1) break
                        val lift = down.position.y - change.position.y
                        val nextFine = lift > (if (fine) 28.dp else 44.dp).toPx()
                        if (nextFine != fine) { fine = nextFine; precision(fine) }
                        value = seekDragPosition(value, change.position.x - lastX, size.width, duration, fine)
                        lastX = change.position.x
                        change.consume()
                        if (!change.pressed) {
                            seek(value)
                            break
                        }
                        update(value)
                    }
                } finally { precision(false); update(null) }
            }
        }
    Canvas(modifier.then(input).fillMaxWidth().height(if (!visible) 4.25.dp else if (compact) 12.dp else 14.dp)) {
        // Keep the track flush with the chapter strip. Extra height below is the drag target.
        val y = (if (preview != null) 2.5.dp else 1.75.dp).toPx()
        val w = size.width
        val thickness = (if (preview != null) 5.dp else 3.5.dp).toPx()
        val radius = CornerRadius(thickness / 2f)
        fun bar(startMs: Long, endMs: Long, color: Color) {
            if (endMs <= startMs || w <= 0f) return
            val x0 = w * startMs.coerceIn(0L, duration) / duration
            val x1 = w * endMs.coerceIn(0L, duration) / duration
            if (x1 > x0) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x0, y - thickness / 2f),
                    size = Size(x1 - x0, thickness),
                    cornerRadius = radius,
                )
            }
        }
        bar(0L, duration, Color.White.copy(alpha = .2f))
        val bufferedMs = (buffered * duration).toLong()
        if (bufferedMs > 0L) bar(0L, bufferedMs, TransportAccent.copy(alpha = .42f))
        val playedMs = (fraction * duration).toLong()
        if (playedMs > 0L) bar(0L, playedMs, TransportAccent)
        state.skipSegments.forEach {
                bar(
                    it.startMs.coerceIn(0L, duration),
                    it.endMs.coerceIn(0L, duration),
                    Color(0xFFFFC470),
                )
            }
        if (state.playbackPreferences.showChapterBar) {
            chapters.forEach { segment ->
                val x = w * segment.end / duration
                drawRect(Color.Black.copy(alpha = .5f), Offset(x, 0f),
                    Size(minOf(2.dp.toPx(), (w - x).coerceAtLeast(0f)), thickness))
            }
        }
        if (visible) {
            marks.forEach {
                if (it.position in 1 until duration && chapters.none { chapter -> chapter.start == it.position }) {
                    val x = w * it.position / duration
                    drawLine(Color.Black, Offset(x, y - thickness / 2), Offset(x, y + thickness / 2), 2.dp.toPx())
                }
            }
            state.interval?.takeIf { it.cid == state.playback.cid }?.let {
                val tint = if (it.loop) Color(0xFF63E7D5) else Color(0xFFFFC470)
                bar(it.startMs.coerceIn(0L, duration), it.endMs.coerceIn(0L, duration), tint)
                for (x in listOf(
                    w * it.startMs.coerceIn(0L, duration) / duration,
                    w * it.endMs.coerceIn(0L, duration) / duration,
                )) {
                    drawLine(tint, Offset(x, y - 5.dp.toPx()), Offset(x, y + 5.dp.toPx()), 2.dp.toPx())
                }
            }
            val center = Offset(w * fraction, y)
            if (preview != null) drawCircle(TransportAccent.copy(alpha = .32f), 13.dp.toPx(), center)
            drawCircle(TransportAccent, 7.dp.toPx(), center)
        } else {
            drawCircle(TransportAccent, 2.5.dp.toPx(), Offset(w * fraction, y))
        }
    }
}

@Composable
private fun HeatChart(samples: List<Float>, stepMs: Long, duration: Long) {
    Spacer(Modifier.fillMaxWidth().height(12.dp).testTag("player_heat_chart").drawWithCache {
        val dx = size.width * stepMs / duration
        val line = Path()
        val bottom = size.height
        fun y(i: Int) = bottom - (bottom - 1.dp.toPx()) * samples[i].coerceIn(0f, 1f)
        line.moveTo(0f, y(0))
        for (i in 0 until samples.lastIndex) {
            line.quadraticTo(dx * (i + .5f), y(i), dx * (i + 1), (y(i) + y(i + 1)) / 2)
        }
        val end = minOf(size.width, dx * samples.size)
        line.lineTo(end, y(samples.lastIndex))
        val area = Path().apply {
            addPath(line)
            lineTo(end, bottom)
            lineTo(0f, bottom)
            close()
        }
        val stroke = Stroke(1.dp.toPx())
        onDrawBehind {
            clipRect {
                drawPath(area, TransportAccent.copy(alpha = .4f))
                drawPath(line, TransportAccent, style = stroke)
            }
        }
    })
}

@Composable
internal fun ViewPointSegmentBar(
    segments: List<NativeSegment>,
    duration: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    position: Long = 0L,
) {
    if (duration <= 0L || segments.isEmpty()) return
    val ordered = remember(segments) { segments.sortedBy { it.start } }
    val seek by rememberUpdatedState(onSeek)
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val style = remember { TextStyle(color = Color.White, fontSize = 10.sp, lineHeight = 12.sp) }
    val active = ordered.indexOfLast { position >= it.start && position < it.end }
    Spacer(
        modifier.fillMaxWidth().height(15.dp).testTag("player_chapter_bar")
            .semantics {
                contentDescription = "章节进度条"
                stateDescription = ordered.getOrNull(active)?.label.orEmpty()
            }
            .pointerInput(ordered, duration) {
                detectTapGestures { point ->
                    if (size.width > 0) chapterSegmentAt(ordered, point.x / size.width, duration)?.let { seek(it.start) }
                }
            }
            .drawWithCache {
                val divider = 2.dp.toPx()
                val minLabelWidth = 30.dp.toPx()
                val labels = ordered.mapIndexed { index, segment ->
                    // The same end boundaries drive hit testing, including gaps between timestamps.
                    val right = size.width * segment.end / duration
                    val left = if (index == 0) 0f else size.width * ordered[index - 1].end / duration
                    val available = (right - left - divider).coerceAtLeast(0f)
                    if (available >= minLabelWidth) {
                        measurer.measure(
                            segment.label,
                            style,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                            maxLines = 1,
                            constraints = Constraints(maxWidth = available.toInt().coerceAtLeast(1)),
                        )
                    } else null
                }
                onDrawBehind {
                    drawRect(Color(0x73757575))
                    var left = 0f
                    ordered.forEachIndexed { index, segment ->
                        val right = size.width * segment.end / duration
                        val available = (right - left).coerceAtLeast(0f)
                        val layout = labels[index]
                        if (layout != null && layout.size.width > 0 && layout.size.height > 0) {
                            val textLeft = left + ((available - layout.size.width) / 2f).coerceAtLeast(0f)
                            drawText(layout, topLeft = Offset(textLeft, (size.height - layout.size.height) / 2f))
                        } else if (available > 0f) {
                            // Short chapters cannot fit a readable title. Keep a visible position dot instead
                            // of shrinking text into an illegible sliver; the full title remains in semantics/list.
                            drawCircle(
                                color = if (index == active) Color.White else Color.White.copy(alpha = .68f),
                                radius = 2.25.dp.toPx(),
                                center = Offset(left + available / 2f, size.height / 2f),
                            )
                        }
                        drawRect(Color.Black.copy(alpha = .5f), Offset(right, 0f),
                            Size(divider.coerceAtMost((size.width - right).coerceAtLeast(0f)), size.height))
                        left = right
                    }
                }
            },
    )
}

@Composable
internal fun CenterTransport(
    state: VideoDetailUiState, vm: VideoDetailViewModel, modifier: Modifier = Modifier, compact: Boolean = false,
) {
    val playing = state.playback.isPlaying || state.playback.state == PlaybackState.Playing
    val ended = state.playback.state == PlaybackState.Ended
    val prev = state.selectedPageIndex > 0 || state.externalQueueActive && state.queueIndex > 0
    val next = state.selectedPageIndex < (state.detail?.pages?.lastIndex ?: 0) ||
        state.externalQueueActive && state.queueIndex < state.queueItems.lastIndex
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Box(Modifier.size(44.dp)) {
            if (prev) TransportAction("上一集", TransportGlyph.previous) { vm.previousPage() }
        }
        Box(Modifier.size(if (compact) 42.dp else 54.dp).clip(CircleShape).background(Color.Black.copy(alpha = .44f))
            .clickable(role = Role.Button) { vm.togglePlay() }.testTag("player_toggle"),
            contentAlignment = Alignment.Center) {
            Icon(if (ended) BiliIcons.Refresh else if (playing) BiliIcons.Pause else BiliIcons.PlayArrow,
                if (ended) "重新播放" else if (playing) "暂停" else "播放",
                Modifier.size(30.dp), tint = Color.White)
        }
        Box(Modifier.size(44.dp)) {
            if (next) TransportAction("下一集", TransportGlyph.next) { vm.nextPage() }
        }
    }
}

@Composable
internal fun TimelineMenu(
    state: VideoDetailUiState, chapters: List<TimelineMark>, marks: List<TimelineMark>,
    vm: VideoDetailViewModel, initialSection: String = "时间轴", close: () -> Unit,
) {
    val pages = state.detail?.pages.orEmpty()
    val queue = state.externalQueueActive && state.queueItems.size > 1
    val duration = state.timelineDurationMs
    val now = state.playback.positionMs
    val peaks = remember(state.heat, duration) { heatPeaks(state.heat.visible(duration), duration, state.heat.stepMs) }
    var editing by remember { mutableStateOf(false) }
    val sections = buildList {
        add("时间轴")
        if (chapters.isNotEmpty()) add("章节")
        if (queue || pages.size > 1) add("选集")
    }
    var section by remember(initialSection, chapters.isNotEmpty()) {
        mutableStateOf(initialSection.takeIf { it in sections } ?: "时间轴")
    }
    if (editing) {
        TimeRangeEditor(now, duration, { vm.seekTo(it); close() },
            { start, end, loop -> vm.setInterval(start, end, loop); close() }, { editing = false }, existing = state.interval)
        return
    }
    PlaybackNavigation(state.isFullscreen, sections, section, { section = it }, close) {
        val colors = playerPanelPalette()
        val images = remember(state.extras.chapters, state.extras.viewPoints) {
            state.extras.chapters.associate { it.startMs to it.cover } +
                state.extras.viewPoints.associate { it.fromMs to it.cover }
        }
        if (section == "章节") {
            PlayerPanelSwitchRow("章节进度条", state.playbackPreferences.showChapterBar, { show ->
                vm.updatePlaybackPreferences { it.copy(showChapterBar = show) }
            })
        }
        val activeChapter = chapters.indexOfLast { it.position <= now }
        val selected = if (queue) state.queueIndex else state.selectedPageIndex
        val initial = when (section) {
            "章节" -> activeChapter
            "选集" -> selected
            else -> 0
        }
        key(section) {
            val list = rememberLazyListState(initial.coerceAtLeast(0))
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(vertical = 6.dp)) {
                when (section) {
                    "选集" -> if (queue) itemsIndexed(state.queueItems) { i, item ->
                        TimelineItem("#${i + 1}", item.title, selected == i) { close(); vm.selectQueueIndex(i) }
                    } else itemsIndexed(pages) { i, page ->
                        TimelineItem("P${page.page}", page.part, selected == i) { close(); vm.selectPage(i) }
                    }
                    "章节" -> itemsIndexed(chapters) { i, mark ->
                        ChapterRow(mark, images[mark.position], activeChapter == i) {
                            close(); vm.seekTo(mark.position)
                        }
                    }
                    else -> {
                        if (duration > 0) item {
                            TimelineItem(formatTime(now), "跳转时间 · 设置区间", true) { editing = true }
                        }
                        state.interval?.let { range ->
                            item {
                                TimelineItem(if (range.loop) "取消循环" else "取消跳过",
                                    "${formatTime(range.startMs)} – ${formatTime(range.endMs)}", false, vm::clearInterval)
                            }
                        }
                        item {
                            PlayerPanelSwitchRow("高能进度条", state.showHeat, { vm.toggleHeat() })
                        }
                        if (state.showHeat) {
                            item {
                                Text(if (peaks.isEmpty()) "当前暂无高能片段" else "弹幕高峰 · 点击跳转",
                                    modifier = Modifier.padding(10.dp), color = colors.secondary, fontSize = 12.sp)
                            }
                            itemsIndexed(peaks) { i, time ->
                                val title = marks.lastOrNull { it.position <= time }?.title
                                TimelineItem(formatTime(time), title ?: "高能片段 ${i + 1}", false) { close(); vm.seekTo(time) }
                            }
                        }
                        if (chapters.isEmpty()) item {
                            if (state.extrasError != null || state.extras.chapterRequestFailed) {
                                TimelineItem("重试", "章节加载失败", false, vm::retryExtras)
                            } else {
                                Text(if (state.extrasLoading) "正在加载章节" else "当前视频暂无章节",
                                    modifier = Modifier.padding(10.dp), color = colors.secondary, fontSize = 12.sp)
                            }
                        }
                        itemsIndexed(state.skipSegments) { _, segment ->
                            TimelineItem(formatTime(segment.endMs), "跳过 ${formatTime(segment.startMs)} – ${formatTime(segment.endMs)}", false) {
                                close(); vm.seekTo(segment.endMs)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineItem(prefix: String, title: String, active: Boolean, onClick: () -> Unit) {
    val colors = playerPanelPalette()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(if (active) colors.selectedSurface else Color.Transparent)
        .semantics { selected = active }
        .clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(
            prefix,
            color = if (active) colors.accent else colors.secondary,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            title,
            color = colors.ink,
            fontSize = 14.sp,
            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
