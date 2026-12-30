package dev.biliglass.feature.live

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal enum class LivePlayerKey {
    Space,
    K,
    MediaPlayPause,
    Up,
    Down,
    F,
    D,
    M,
    L,
    Q,
    R,
    T,
    Escape,
}

internal enum class LivePlayerShortcut(val keys: String, val action: String) {
    PlayPause("空格 / K / 媒体键", "播放或暂停直播"),
    Fullscreen("F", "进入或退出全屏"),
    Danmaku("D", "开关画面弹幕"),
    Mute("M", "静音或取消静音"),
    Lock("L", "锁定或解锁全屏控件"),
    Refresh("Q / R", "刷新直播"),
    VolumeUp("↑", "增加音量"),
    VolumeDown("↓", "降低音量"),
    Timer("T", "打开定时关闭"),
    Exit("Esc", "退出全屏或解锁控件"),
}

internal data class LiveShortcutHintItem(
    val keys: String,
    val action: String,
)

internal fun livePlayerShortcut(key: LivePlayerKey): LivePlayerShortcut? = when (key) {
    LivePlayerKey.Space,
    LivePlayerKey.K,
    LivePlayerKey.MediaPlayPause,
    -> LivePlayerShortcut.PlayPause
    LivePlayerKey.Up -> LivePlayerShortcut.VolumeUp
    LivePlayerKey.Down -> LivePlayerShortcut.VolumeDown
    LivePlayerKey.F -> LivePlayerShortcut.Fullscreen
    LivePlayerKey.D -> LivePlayerShortcut.Danmaku
    LivePlayerKey.M -> LivePlayerShortcut.Mute
    LivePlayerKey.L -> LivePlayerShortcut.Lock
    LivePlayerKey.Q,
    LivePlayerKey.R,
    -> LivePlayerShortcut.Refresh
    LivePlayerKey.T -> LivePlayerShortcut.Timer
    LivePlayerKey.Escape -> LivePlayerShortcut.Exit
}

internal fun livePlayerShortcutHintItems(): List<LiveShortcutHintItem> =
    LivePlayerShortcut.entries.map { LiveShortcutHintItem(keys = it.keys, action = it.action) }

internal val LiveSleepTimerPresetMinutes: List<Int> = listOf(15, 30, 45, 60)

internal fun nextLiveSleepTimerDeadline(
    nowEpochMillis: Long,
    minutes: Int,
): Long? {
    if (minutes <= 0) return null
    val safeMinutes = minutes.coerceAtMost(LIVE_SLEEP_TIMER_MAX_MINUTES)
    return nowEpochMillis + safeMinutes * 60_000L
}

internal fun liveSleepTimerRemainingSeconds(
    deadlineEpochMillis: Long?,
    nowEpochMillis: Long,
): Long {
    if (deadlineEpochMillis == null || deadlineEpochMillis <= 0L) return 0L
    val remainingMillis = (deadlineEpochMillis - nowEpochMillis).coerceAtLeast(0L)
    return (remainingMillis + 999L) / 1_000L
}

internal fun formatLiveSleepTimerRemaining(seconds: Long): String {
    val total = seconds.coerceAtLeast(0L)
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val secs = total % 60L
    return if (hours > 0L) {
        hours.toString().padStart(2, '0') + ":" +
            minutes.toString().padStart(2, '0') + ":" +
            secs.toString().padStart(2, '0')
    } else {
        minutes.toString().padStart(2, '0') + ":" + secs.toString().padStart(2, '0')
    }
}

internal fun formatLiveSleepTimerOption(minutes: Int): String {
    val total = minutes.coerceIn(0, LIVE_SLEEP_TIMER_MAX_MINUTES)
    if (total <= 0) return "关闭"
    val hours = total / 60
    val mins = total % 60
    return when {
        hours <= 0 -> mins.toString() + " 分钟"
        mins <= 0 -> hours.toString() + " 小时"
        else -> hours.toString() + " 小时 " + mins.toString() + " 分钟"
    }
}

internal data class LiveSleepTimerSelection(
    val hours: Int,
    val minutes: Int,
) {
    val totalMinutes: Int get() = hours * 60 + minutes
}

internal fun splitLiveSleepTimerSelection(totalMinutes: Int): LiveSleepTimerSelection {
    val safe = totalMinutes.coerceIn(0, LIVE_SLEEP_TIMER_MAX_MINUTES)
    return LiveSleepTimerSelection(hours = safe / 60, minutes = safe % 60)
}

internal fun stepLiveSleepTimerHours(hours: Int, delta: Int): Int =
    (hours + delta).coerceIn(0, 23)

internal fun stepLiveSleepTimerMinutes(minutes: Int, delta: Int): Int =
    (minutes + delta).coerceIn(0, 59)

internal fun liveKeyboardVolumeTarget(
    current: Int,
    maximum: Int,
    increase: Boolean,
): Int {
    if (maximum <= 0) return 0
    val safeCurrent = current.coerceIn(0, maximum)
    val step = (maximum / 10f).roundToInt().coerceAtLeast(1)
    return if (increase) {
        (safeCurrent + step).coerceAtMost(maximum)
    } else {
        (safeCurrent - step).coerceAtLeast(0)
    }
}

internal fun liveKeyboardVolumePercent(current: Int, maximum: Int): Int {
    if (maximum <= 0) return 0
    return (current.coerceIn(0, maximum).toFloat() / maximum * 100f).roundToInt()
}

private const val LIVE_SLEEP_TIMER_MAX_MINUTES = 24 * 60 - 1

@Composable
internal fun LiveSleepTimerDialog(
    deadlineEpochMillis: Long?,
    onDismiss: () -> Unit,
    onSetTimerMinutes: (Int) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var nowMillis by remember(deadlineEpochMillis) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(deadlineEpochMillis) {
        val deadline = deadlineEpochMillis ?: return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            nowMillis = now
            if (now >= deadline) break
            delay((deadline - now).coerceIn(200L, 1_000L))
        }
    }
    val remainingSeconds = liveSleepTimerRemainingSeconds(deadlineEpochMillis, nowMillis)
    val active = deadlineEpochMillis != null && remainingSeconds > 0L
    val activeMinutes = if (active) {
        ((remainingSeconds + 59L) / 60L).toInt()
    } else {
        0
    }
    val initialSelection = remember(deadlineEpochMillis) {
        splitLiveSleepTimerSelection(activeMinutes)
    }
    var customHours by remember(initialSelection.hours) { mutableIntStateOf(initialSelection.hours) }
    var customMinutes by remember(initialSelection.minutes) { mutableIntStateOf(initialSelection.minutes) }
    val customTotal = customHours * 60 + customMinutes

    GlassDialog(
        title = "定时关闭",
        subtitle = if (active) "剩余 " + formatLiveSleepTimerRemaining(remainingSeconds) + "，到点后暂停直播" else "倒计时结束自动暂停直播",
        onDismiss = onDismiss,
    ) {
        if (active) {
            GlassButton(
                text = "取消当前倒计时",
                prominent = false,
                fillWidth = true,
                onClick = {
                    onSetTimerMinutes(0)
                    onDismiss()
                },
            )
        }
        Text(
            text = if (active) "重新计时" else "快速计时",
            style = TextStyles.label.copy(fontWeight = FontWeight.SemiBold),
            color = colors.text,
        )
        LiveSleepTimerPresetMinutes.chunked(2).forEach { presets ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { minutes ->
                    GlassButton(
                        text = formatLiveSleepTimerOption(minutes),
                        modifier = Modifier.weight(1f),
                        fillWidth = true,
                        prominent = false,
                        onClick = {
                            onSetTimerMinutes(minutes)
                            onDismiss()
                        },
                    )
                }
            }
        }
        Text(
            text = "自定义时长",
            style = TextStyles.label.copy(fontWeight = FontWeight.SemiBold),
            color = colors.text,
            modifier = Modifier.padding(top = 8.dp),
        )
        LiveSleepTimerStepperRow(
            label = "小时",
            value = customHours,
            valueText = customHours.toString().padStart(2, '0'),
            canDecrease = customHours > 0,
            canIncrease = customHours < 23,
            onDecrease = { customHours = stepLiveSleepTimerHours(customHours, -1) },
            onIncrease = { customHours = stepLiveSleepTimerHours(customHours, 1) },
        )
        LiveSleepTimerStepperRow(
            label = "分钟",
            value = customMinutes,
            valueText = customMinutes.toString().padStart(2, '0'),
            canDecrease = customMinutes > 0,
            canIncrease = customMinutes < 59,
            onDecrease = { customMinutes = stepLiveSleepTimerMinutes(customMinutes, -1) },
            onIncrease = { customMinutes = stepLiveSleepTimerMinutes(customMinutes, 1) },
        )
        GlassButton(
            fillWidth = true,
            text = if (customTotal > 0) {
                "设置 " + formatLiveSleepTimerOption(customTotal)
            } else {
                "请选择定时时长"
            },
            enabled = customTotal > 0,
            onClick = {
                onSetTimerMinutes(customTotal)
                onDismiss()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
        )
        Text(
            text = "快捷键　空格播放/暂停 · F 全屏 · D 弹幕 · T 定时关闭",
            style = TextStyles.micro,
            color = colors.textSecondary,
            modifier = Modifier.padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun LiveSleepTimerStepperRow(
    label: String,
    value: Int,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = TextStyles.bodyCompact,
            color = colors.text,
            modifier = Modifier.weight(1f),
        )
        LiveTimerStepButton(
            text = "−",
            label = "减少" + label,
            enabled = canDecrease,
            onClick = onDecrease,
        )
        Text(
            text = valueText,
            style = TextStyles.nameCompact,
            color = if (value > 0) colors.text else colors.textSecondary,
            modifier = Modifier.width(54.dp),
            textAlign = TextAlign.Center,
        )
        LiveTimerStepButton(
            text = "+",
            label = "增加" + label,
            enabled = canIncrease,
            onClick = onIncrease,
        )
    }
}

@Composable
private fun LiveTimerStepButton(
    text: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.nameCompact,
            color = when {
                !enabled -> colors.textDisabled
                else -> colors.text
            },
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}
