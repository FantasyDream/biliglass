package dev.biliglass.feature.live

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.biliglass.data.live.LiveChatMessage
import dev.biliglass.data.live.LiveMessageType
import dev.biliglass.designsystem.theme.TextStyles

private data class LiveFloatingDanmaku(
    val id: String,
    val lane: Int,
    val text: String,
    val self: Boolean,
)

@Composable
internal fun LiveDanmakuOverlay(
    messages: List<LiveChatMessage>,
    settings: LiveSettingsData,
    modifier: Modifier = Modifier,
) {
    val active = remember { mutableStateListOf<LiveFloatingDanmaku>() }
    val seen = remember { mutableSetOf<String>() }
    var cursor by remember { mutableIntStateOf(0) }
    val laneCount = 6

    LaunchedEffect(messages) {
        val eligible = messages
            .asSequence()
            .filter { it.type == LiveMessageType.Danmaku && it.text.isNotBlank() }
            .toList()
        val unseen = eligible.filter { seen.add(it.stableKey) }.takeLast(4)
        unseen.forEach { message ->
            val compact = message.text.replace(Regex("\\s+"), " ").trim().take(52)
            if (compact.isEmpty()) return@forEach
            val item = LiveFloatingDanmaku(
                id = message.stableKey,
                lane = cursor % laneCount,
                text = compact,
                self = message.isSelf,
            )
            cursor = (cursor + 1) % laneCount
            active.add(item)
        }
        while (active.size > 18) {
            active.removeAt(0)
        }
    }

    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val fontScale = settings.danmakuFontScale.coerceIn(0.7f, 1.5f)
        val laneHeight = 28.dp * fontScale
        active.toList().forEach { item ->
            key(item.id) {
                FloatingDanmakuLine(
                    item = item,
                    widthPx = widthPx,
                    laneHeight = laneHeight,
                    opacity = settings.danmakuOpacity,
                    fontScale = fontScale,
                    onFinished = { active.removeAll { it.id == item.id } },
                )
            }
        }
    }
}

@Composable
private fun FloatingDanmakuLine(
    item: LiveFloatingDanmaku,
    widthPx: Float,
    laneHeight: androidx.compose.ui.unit.Dp,
    opacity: Float,
    fontScale: Float,
    onFinished: () -> Unit,
) {
    val density = LocalDensity.current
    val progress = remember(item.id) { Animatable(0f) }
    val estimatedWidthPx = with(density) { (item.text.length * 16f * fontScale).coerceIn(64f, 520f) }
    val durationMillis = (7_200 + item.text.length * 55).coerceIn(7_200, 10_800)
    LaunchedEffect(item.id, widthPx) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMillis, easing = LinearEasing),
        )
        onFinished()
    }
    val shadow = Shadow(
        color = Color.Black.copy(alpha = 0.92f),
        offset = Offset(1.2f, 1.2f),
        blurRadius = 3.2f,
    )
    Text(
        text = item.text,
        modifier = Modifier
            .offset(y = laneHeight * item.lane)
            .graphicsLayer {
                translationX = widthPx - progress.value * (widthPx + estimatedWidthPx)
            },
        maxLines = 1,
        softWrap = false,
        style = TextStyles.label.copy(
            fontSize = (15f * fontScale).sp,
            fontWeight = FontWeight.SemiBold,
            shadow = shadow,
            color = if (item.self) LiveBerry else Color.White.copy(alpha = opacity.coerceIn(0.2f, 1f)),
        ),
    )
}
