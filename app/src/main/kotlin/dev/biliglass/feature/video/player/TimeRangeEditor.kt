package dev.biliglass.feature.video.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassSegmentedBar
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.components.GlassTextField
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles

internal enum class TimeRangeMode(
    val label: String,
    val description: String,
    val confirmLabel: String,
) {
    Jump("跳转", "跳转到指定时间点", "跳转"),
    Loop("循环", "在所选区间内循环播放", "开始循环"),
    Skip("跳过", "播放到区间起点时自动跳过", "跳过区间"),
}

internal sealed interface TimecodeParseResult {
    data class Valid(val milliseconds: Long) : TimecodeParseResult

    data class Invalid(val message: String) : TimecodeParseResult
}

internal data class TimeInputEvaluation(
    val milliseconds: Long?,
    val error: String?,
) {
    val isValid: Boolean get() = milliseconds != null && error == null
}

internal data class RangeInputEvaluation(
    val startMs: Long?,
    val endMs: Long?,
    val startError: String?,
    val endError: String?,
) {
    val isValid: Boolean get() = startMs != null && endMs != null && startError == null && endError == null
}

internal fun parseTimecode(input: String): TimecodeParseResult {
    val normalized = input.trim().replace('：', ':')
    if (normalized.isEmpty()) return TimecodeParseResult.Invalid("请输入时间")
    val parts = normalized.split(':')
    val formatError = "请按 分:秒 或 时:分:秒 输入"
    if (parts.size != 2 && parts.size != 3) return TimecodeParseResult.Invalid(formatError)
    if (parts.any { part -> part.isEmpty() || part.any { it !in '0'..'9' } }) {
        return TimecodeParseResult.Invalid(formatError)
    }
    if (parts.size == 2) {
        val minutes = parts[0].toLongOrNull() ?: return TimecodeParseResult.Invalid(formatError)
        val seconds = parts[1].toLongOrNull() ?: return TimecodeParseResult.Invalid(formatError)
        if (minutes !in 0L..59L) return TimecodeParseResult.Invalid("分钟需为 00–59，超过 1 小时请用 时:分:秒")
        if (seconds !in 0L..59L) return TimecodeParseResult.Invalid("秒数需为 00–59")
        return TimecodeParseResult.Valid(minutes * 60_000L + seconds * 1_000L)
    }
    val hours = parts[0].toLongOrNull() ?: return TimecodeParseResult.Invalid(formatError)
    val minutes = parts[1].toLongOrNull() ?: return TimecodeParseResult.Invalid(formatError)
    val seconds = parts[2].toLongOrNull() ?: return TimecodeParseResult.Invalid(formatError)
    if (minutes !in 0L..59L) return TimecodeParseResult.Invalid("分钟需为 00–59")
    if (seconds !in 0L..59L) return TimecodeParseResult.Invalid("秒数需为 00–59")
    val hourMs = try {
        Math.multiplyExact(hours, 3_600_000L)
    } catch (_: ArithmeticException) {
        return TimecodeParseResult.Invalid("时间超出可表示范围")
    }
    val millis = try {
        Math.addExact(Math.addExact(hourMs, minutes * 60_000L), seconds * 1_000L)
    } catch (_: ArithmeticException) {
        return TimecodeParseResult.Invalid("时间超出可表示范围")
    }
    return TimecodeParseResult.Valid(millis)
}

internal fun formatTimecode(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${minutes.twoDigits()}:${seconds.twoDigits()}"
    } else {
        "${minutes.twoDigits()}:${seconds.twoDigits()}"
    }
}

private fun Long.twoDigits(): String = toString().padStart(2, '0')

internal fun validateJumpTime(timeMs: Long, durationMs: Long): String? = when {
    durationMs <= 0L -> "视频时长不可用"
    timeMs < 0L -> "时间不能小于 00:00"
    timeMs > durationMs -> "跳转时间不能超过视频时长"
    else -> null
}

internal fun validateRange(startMs: Long, endMs: Long, durationMs: Long): String? = when {
    durationMs <= 0L -> "视频时长不可用"
    startMs < 0L || endMs < 0L -> "时间不能小于 00:00"
    startMs > durationMs -> "开始时间不能超过视频时长"
    endMs > durationMs -> "结束时间不能超过视频时长"
    endMs <= startMs -> "结束时间必须晚于开始时间"
    else -> null
}

internal fun evaluateJumpInput(input: String, durationMs: Long): TimeInputEvaluation =
    when (val parsed = parseTimecode(input)) {
        is TimecodeParseResult.Invalid -> TimeInputEvaluation(milliseconds = null, error = parsed.message)
        is TimecodeParseResult.Valid -> TimeInputEvaluation(
            milliseconds = parsed.milliseconds,
            error = validateJumpTime(parsed.milliseconds, durationMs),
        )
    }

internal fun evaluateRangeInputs(
    startInput: String,
    endInput: String,
    durationMs: Long,
): RangeInputEvaluation {
    val startResult = parseTimecode(startInput)
    val endResult = parseTimecode(endInput)
    val startMs = (startResult as? TimecodeParseResult.Valid)?.milliseconds
    val endMs = (endResult as? TimecodeParseResult.Valid)?.milliseconds
    var startError = (startResult as? TimecodeParseResult.Invalid)?.message
    var endError = (endResult as? TimecodeParseResult.Invalid)?.message
    if (startError == null && endError == null && startMs != null && endMs != null) {
        val error = validateRange(startMs, endMs, durationMs)
        if (error != null) {
            when {
                durationMs <= 0L || startMs > durationMs -> startError = error
                else -> endError = error
            }
        }
    }
    return RangeInputEvaluation(
        startMs = startMs,
        endMs = endMs,
        startError = startError,
        endError = endError,
    )
}

internal fun initialRangeStartMs(positionMs: Long, durationMs: Long): Long {
    val duration = durationMs.coerceAtLeast(0L)
    val position = positionMs.coerceIn(0L, duration)
    return if (duration > 0L && position < duration) position else 0L
}

internal fun timelineFraction(valueMs: Long, durationMs: Long): Float {
    if (durationMs <= 0L) return 0f
    val clamped = valueMs.coerceIn(0L, durationMs)
    return (clamped.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
}

@Composable
internal fun TimeRangeEditor(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onRange: (Long, Long, Boolean) -> Unit,
    onDismiss: () -> Unit,
    existing: PlaybackInterval? = null,
) {
    val colors = ExtendedTheme.colors
    val safeDuration = durationMs.coerceAtLeast(0L)
    val safePosition = positionMs.coerceIn(0L, safeDuration)
    val modes = TimeRangeMode.entries
    var mode by remember(safeDuration) { mutableStateOf(when (existing?.loop) {
        true -> TimeRangeMode.Loop
        false -> TimeRangeMode.Skip
        null -> TimeRangeMode.Jump
    }) }
    var targetInput by remember(safeDuration) { mutableStateOf(formatTimecode(safePosition)) }
    var rangeStartInput by remember(safeDuration) {
        mutableStateOf(formatTimecode(existing?.startMs ?: initialRangeStartMs(safePosition, safeDuration)))
    }
    var rangeEndInput by remember(safeDuration) { mutableStateOf(formatTimecode(existing?.endMs ?: safeDuration)) }

    val jumpEvaluation = evaluateJumpInput(targetInput, safeDuration)
    val rangeEvaluation = evaluateRangeInputs(rangeStartInput, rangeEndInput, safeDuration)
    val confirmEnabled = when (mode) {
        TimeRangeMode.Jump -> jumpEvaluation.isValid
        TimeRangeMode.Loop, TimeRangeMode.Skip -> rangeEvaluation.isValid
    }

    GlassDialog(
        title = "时间跳转与区间",
        subtitle = "当前位置 ${formatTimecode(safePosition)} · 总时长 ${formatTimecode(safeDuration)}",
        onDismiss = onDismiss,
        modifier = Modifier.testTag("time_range_editor"),
        actions = {
            GlassButton(
                text = "取消",
                onClick = onDismiss,
                prominent = false,
                modifier = Modifier.testTag("time_range_cancel"),
            )
            GlassButton(
                text = mode.confirmLabel,
                enabled = confirmEnabled,
                modifier = Modifier.testTag("time_range_confirm"),
                onClick = {
                    when (mode) {
                        TimeRangeMode.Jump -> {
                            val targetMs = jumpEvaluation.milliseconds
                            if (jumpEvaluation.isValid && targetMs != null) {
                                onSeek(targetMs)
                                onDismiss()
                            }
                        }
                        TimeRangeMode.Loop, TimeRangeMode.Skip -> {
                            val startMs = rangeEvaluation.startMs
                            val endMs = rangeEvaluation.endMs
                            if (rangeEvaluation.isValid && startMs != null && endMs != null) {
                                onRange(startMs, endMs, mode == TimeRangeMode.Loop)
                                onDismiss()
                            }
                        }
                    }
                },
            )
        },
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            GlassSegmentedBar(
                labels = modes.map { it.label },
                selectedIndex = mode.ordinal,
                onSelect = { index -> modes.getOrNull(index)?.let { mode = it } },
                modifier = Modifier.testTag("time_range_mode"),
            )
        }
        Text(
            text = mode.description,
            style = TextStyles.footnote,
            color = colors.textSecondary,
            modifier = Modifier.fillMaxWidth(),
        )
        when (mode) {
            TimeRangeMode.Jump -> {
                TimeInputBlock(
                    label = "目标时间",
                    value = targetInput,
                    placeholder = "分:秒 或 时:分:秒",
                    contentDescription = "目标跳转时间",
                    fillDescription = "将当前时间填入目标时间",
                    error = jumpEvaluation.error,
                    inputTag = "time_range_jump_input",
                    fillTag = "time_range_fill_jump_current",
                    onValueChange = { targetInput = normalizeTimecodeInput(it) },
                    onFillCurrent = { targetInput = formatTimecode(safePosition) },
                )
                Text(
                    text = "支持手动输入，例如 01:30 或 1:02:03",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                )
            }
            TimeRangeMode.Loop, TimeRangeMode.Skip -> {
                TimeInputBlock(
                    label = "开始时间",
                    value = rangeStartInput,
                    placeholder = "分:秒 或 时:分:秒",
                    contentDescription = "区间开始时间",
                    fillDescription = "将当前时间填入开始时间",
                    error = rangeEvaluation.startError,
                    inputTag = "time_range_start_input",
                    fillTag = "time_range_fill_start_current",
                    onValueChange = { rangeStartInput = normalizeTimecodeInput(it) },
                    onFillCurrent = { rangeStartInput = formatTimecode(safePosition) },
                )
                TimeInputBlock(
                    label = "结束时间",
                    value = rangeEndInput,
                    placeholder = "分:秒 或 时:分:秒",
                    contentDescription = "区间结束时间",
                    fillDescription = "将当前时间填入结束时间",
                    error = rangeEvaluation.endError,
                    inputTag = "time_range_end_input",
                    fillTag = "time_range_fill_end_current",
                    onValueChange = { rangeEndInput = normalizeTimecodeInput(it) },
                    onFillCurrent = { rangeEndInput = formatTimecode(safePosition) },
                )
                val startForPreview = rangeEvaluation.startMs.takeIf { rangeEvaluation.isValid }
                val endForPreview = rangeEvaluation.endMs.takeIf { rangeEvaluation.isValid }
                RangeTimelinePreview(
                    positionMs = safePosition,
                    durationMs = safeDuration,
                    rangeStartMs = startForPreview,
                    rangeEndMs = endForPreview,
                    onEdit = { start, end ->
                        rangeStartInput = formatTimecode(start)
                        rangeEndInput = formatTimecode(end)
                    },
                )
                val validStart = rangeEvaluation.startMs
                val validEnd = rangeEvaluation.endMs
                val rangeSummary = if (rangeEvaluation.isValid && validStart != null && validEnd != null) {
                    val rangeLength = validEnd - validStart
                    "区间 ${formatTimecode(validStart)} – ${formatTimecode(validEnd)}" +
                        " · 时长 ${formatTimecode(rangeLength)}"
                } else {
                    "修正时间后可在时间轴上预览所选区间"
                }
                Text(
                    text = rangeSummary,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun TimeInputBlock(
    label: String,
    value: String,
    placeholder: String,
    contentDescription: String,
    fillDescription: String,
    error: String?,
    inputTag: String,
    fillTag: String,
    onValueChange: (String) -> Unit,
    onFillCurrent: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = TextStyles.label,
                color = colors.text,
                modifier = Modifier.weight(1f),
            )
            GlassTextButton(
                text = "填入当前",
                onClick = onFillCurrent,
                modifier = Modifier
                    .testTag(fillTag)
                    .semantics { this.contentDescription = fillDescription },
            )
        }
        GlassTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(inputTag)
                .semantics { this.contentDescription = contentDescription },
        )
        if (error != null) {
            Text(
                text = error,
                style = TextStyles.footnote,
                color = colors.warning,
                modifier = Modifier.testTag("${inputTag}_error"),
            )
        }
    }
}

@Composable
private fun RangeTimelinePreview(
    positionMs: Long,
    durationMs: Long,
    rangeStartMs: Long?,
    rangeEndMs: Long?,
    onEdit: (Long, Long) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val palette = playerPanelPalette()
    val rangePair = if (durationMs > 0L && rangeStartMs != null && rangeEndMs != null && rangeEndMs > rangeStartMs) {
        rangeStartMs to rangeEndMs
    } else {
        null
    }
    val bounds by rememberUpdatedState(rangePair)
    val edit by rememberUpdatedState(onEdit)
    val previewDescription = if (rangePair != null) {
        "时间轴预览，当前位置 ${formatTimecode(positionMs)}，" +
            "区间 ${formatTimecode(rangePair.first)} 到 ${formatTimecode(rangePair.second)}"
    } else {
        "时间轴预览，当前位置 ${formatTimecode(positionMs)}"
    }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .pointerInput(durationMs) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val (start, end) = bounds ?: return@awaitEachGesture
                    if (durationMs < 1000) return@awaitEachGesture
                    val inset = 10.dp.toPx()
                    val width = (size.width - inset * 2).coerceAtLeast(1f)
                    fun target(x: Float): Long =
                        (((x - inset) / width).coerceIn(0f, 1f) * durationMs / 1000f + .5f).toLong()
                            .coerceAtMost(durationMs / 1000) * 1000
                    val left = target(down.position.x) < start + (end - start) / 2
                    down.consume()
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.isConsumed || change.id != down.id) break
                        val time = target(change.position.x)
                        if (left) edit(time.coerceAtMost(end - 1000), end)
                        else edit(start, time.coerceAtLeast(start + 1000))
                        change.consume()
                        if (!change.pressed) break
                    }
                }
            }
            .testTag("time_range_preview")
            .semantics { this.contentDescription = previewDescription },
    ) {
        val inset = 10.dp.toPx()
        val trackHeight = 4.dp.toPx()
        val centerY = size.height / 2f
        val trackLeft = inset
        val trackWidth = (size.width - inset * 2f).coerceAtLeast(1f)
        val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)
        drawRoundRect(
            color = colors.chip,
            topLeft = Offset(trackLeft, centerY - trackHeight / 2f),
            size = Size(trackWidth, trackHeight),
            cornerRadius = corner,
        )
        if (rangePair != null) {
            val startX = trackLeft + trackWidth * timelineFraction(rangePair.first, durationMs)
            val endX = trackLeft + trackWidth * timelineFraction(rangePair.second, durationMs)
            drawRoundRect(
                color = palette.accent,
                topLeft = Offset(startX, centerY - trackHeight / 2f),
                size = Size((endX - startX).coerceAtLeast(0.5f), trackHeight),
                cornerRadius = corner,
            )
        }
        val markerX = trackLeft + trackWidth * timelineFraction(positionMs, durationMs)
        drawLine(
            color = colors.textSecondary,
            start = Offset(markerX, centerY - 7.dp.toPx()),
            end = Offset(markerX, centerY + 7.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
        if (rangePair != null) {
            val handleCenter = if (palette.isDark) androidx.compose.ui.graphics.Color(0xFF101010) else androidx.compose.ui.graphics.Color.White
            for (time in listOf(rangePair.first, rangePair.second)) {
                val center = Offset(trackLeft + trackWidth * timelineFraction(time, durationMs), centerY)
                drawCircle(palette.accent, 8.dp.toPx(), center)
                drawCircle(handleCenter, 4.dp.toPx(), center)
            }
        }
    }
}

private fun normalizeTimecodeInput(raw: String): String = raw.replace('：', ':')
