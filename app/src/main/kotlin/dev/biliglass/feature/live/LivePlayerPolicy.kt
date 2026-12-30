package dev.biliglass.feature.live

import androidx.compose.ui.graphics.Color
import androidx.media3.ui.AspectRatioFrameLayout
import dev.biliglass.data.live.LiveStreamVariant
import java.net.URI
import kotlin.math.roundToInt

internal val LiveBerry = Color(0xFFF43970)
internal val LiveScrim = Color(0xFF050506)
internal const val LIVE_PLAYER_VOLUME_BOOST_MIN = 1f
internal const val LIVE_PLAYER_VOLUME_BOOST_MAX = 3f
internal const val LIVE_PLAYER_VOLUME_BOOST_STEP_PERCENT = 5

internal fun sanitizeLivePlayerVolumeBoost(value: Float): Float =
    if (value.isFinite()) value.coerceIn(LIVE_PLAYER_VOLUME_BOOST_MIN, LIVE_PLAYER_VOLUME_BOOST_MAX) else LIVE_PLAYER_VOLUME_BOOST_MIN

internal fun quantizeLivePlayerVolumeBoost(value: Float): Float {
    val percent = (sanitizeLivePlayerVolumeBoost(value) * 100f / LIVE_PLAYER_VOLUME_BOOST_STEP_PERCENT)
        .roundToInt() * LIVE_PLAYER_VOLUME_BOOST_STEP_PERCENT
    return percent.coerceIn(100, 300) / 100f
}

@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
enum class LiveVideoFit(
    val storageKey: String,
    val label: String,
    val description: String,
    val resizeMode: Int,
) {
    Auto("auto", "自动", "完整显示直播画面", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    Fill("fill", "拉伸", "铺满播放器区域", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    Crop("crop", "裁剪", "等比铺满并裁剪边缘", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FitWidth("fit_width", "等宽", "按播放器宽度等比显示", AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH),
    FitHeight("fit_height", "等高", "按播放器高度等比显示", AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT),
    ;

    companion object {
        fun fromKey(key: String?): LiveVideoFit {
            val normalized = key?.trim()
            return entries.firstOrNull { it.storageKey.equals(normalized, ignoreCase = true) } ?: Auto
        }
    }
}

internal enum class LiveGestureRegion { Brightness, Center, Volume }

internal fun liveGestureRegion(x: Float, width: Float): LiveGestureRegion {
    if (width <= 0f) return LiveGestureRegion.Center
    val ratio = x.coerceIn(0f, width) / width
    return when {
        ratio < 1f / 3f -> LiveGestureRegion.Brightness
        ratio > 2f / 3f -> LiveGestureRegion.Volume
        else -> LiveGestureRegion.Center
    }
}

/** Up enters fullscreen and down exits, matching PiliPlus via-center gesture. */
internal fun liveFullscreenGestureTarget(
    deltaY: Float,
    height: Float,
    isFullscreen: Boolean,
    reverse: Boolean = false,
    thresholdFraction: Float = 0.06f,
): Boolean? {
    if (height <= 0f || kotlin.math.abs(deltaY) < height * thresholdFraction) return null
    val target = if (deltaY < 0f) !reverse else reverse
    return target.takeIf { it != isFullscreen }
}

internal data class LiveQualityChoice(
    val qn: Int,
    val label: String,
    val available: Boolean,
)

internal fun livePlayerQualityChoices(state: LiveRoomUiState): List<LiveQualityChoice> {
    val variant = state.variants.getOrNull(state.selectedVariantIndex) ?: state.variants.firstOrNull()
    val accepted = buildSet {
        variant?.acceptQns.orEmpty().filterTo(this) { it > 0 }
        variant?.currentQn?.takeIf { it > 0 }?.let(::add)
        state.selectedQuality?.takeIf { it > 0 }?.let(::add)
    }
    val declared = state.playInfo?.qualities.orEmpty().map { it.qn to it.description }
    val fallback = state.variants
        .flatMap { listOf(it.currentQn) + it.acceptQns }
        .filter { it > 0 }
        .distinct()
        .sortedDescending()
        .map { it to liveQnLabel(it) }
    return (declared.ifEmpty { fallback })
        .distinctBy { it.first }
        .map { (qn, label) ->
            LiveQualityChoice(
                qn = qn,
                label = label.ifBlank { liveQnLabel(qn) },
                available = declared.isEmpty() || accepted.isEmpty() || qn in accepted,
            )
        }
}

internal fun liveQnLabel(qn: Int): String = when (qn) {
    80 -> "流畅"
    150 -> "高清"
    250 -> "超清"
    400 -> "蓝光"
    10000 -> "原画"
    20000 -> "4K"
    25000 -> "杜比"
    30000 -> "杜比视界"
    40000 -> "HDR"
    else -> "清晰度 ${qn}"
}

internal data class LiveEndpointChoice(
    val urlIndex: Int,
    val host: String,
    val isPrimary: Boolean,
)

internal data class LiveVariantLine(
    val variantIndex: Int,
    val codecName: String,
    val quality: Int,
    val endpoints: List<LiveEndpointChoice>,
)

internal data class LiveFormatLine(
    val formatName: String,
    val codecs: List<LiveVariantLine>,
)

internal data class LiveProtocolLine(
    val protocolName: String,
    val formats: List<LiveFormatLine>,
)

internal fun buildLiveLineGroups(variants: List<LiveStreamVariant>): List<LiveProtocolLine> =
    variants.groupBy { it.protocolName.trim().ifBlank { "http_stream" } }.map { (protocolName, protocolVariants) ->
        LiveProtocolLine(
            protocolName = protocolName,
            formats = protocolVariants.groupBy { it.formatName.trim().ifBlank { "flv" } }.map { (formatName, formatVariants) ->
                LiveFormatLine(
                    formatName = formatName,
                    codecs = formatVariants.map { variant ->
                        LiveVariantLine(
                            variantIndex = variant.index,
                            codecName = variant.codecName.trim().ifBlank { "unknown" },
                            quality = variant.currentQn,
                            endpoints = variant.urls.mapIndexed { urlIndex, url ->
                                LiveEndpointChoice(
                                    urlIndex = urlIndex,
                                    host = liveUrlHost(url),
                                    isPrimary = urlIndex == 0,
                                )
                            },
                        )
                    },
                )
            },
        )
    }

internal fun liveUrlHost(url: String): String {
    val parsed = runCatching { URI(url).host }.getOrNull()
    if (!parsed.isNullOrBlank()) return parsed
    return url.substringAfter("://", url).substringBefore('/').substringBefore('?').substringBefore(':')
        .ifBlank { "线路" }
}

internal fun liveVariantShortLabel(variant: LiveStreamVariant?): String {
    if (variant == null) return "自动线路"
    val format = variant.formatName.ifBlank { if (variant.isHls) "hls" else "flv" }.uppercase()
    val codec = variant.codecName.ifBlank { "自动" }.uppercase()
    val qn = variant.currentQn.takeIf { it > 0 }?.let { " ${liveQnLabel(it)}" }.orEmpty()
    return "${format} · ${codec}${qn}"
}

internal fun liveVariantMatchesPreference(
    variant: LiveStreamVariant,
    settings: LiveSettingsData,
): Boolean {
    val protocol = settings.preferredProtocol ?: return false
    return variant.protocolName.equals(protocol, ignoreCase = true) &&
        (settings.preferredFormat == null || variant.formatName.equals(settings.preferredFormat, ignoreCase = true)) &&
        (settings.preferredCodec == null || variant.codecName.equals(settings.preferredCodec, ignoreCase = true))
}

internal data class LivePlayerInfoItem(
    val title: String,
    val value: String,
)

internal fun livePlayerInfoItems(state: LiveRoomUiState): List<LivePlayerInfoItem> {
    val variant = state.variants.getOrNull(state.selectedVariantIndex)
    val quality = livePlayerQualityChoices(state).firstOrNull {
        it.qn == (state.selectedQuality ?: variant?.currentQn)
    }?.label ?: state.selectedQuality?.let(::liveQnLabel) ?: "自动"
    val playbackState = when {
        state.streamError != null || state.playbackError != null -> "播放异常"
        state.preparing -> "主播准备中"
        state.pausedByUser -> "已暂停"
        state.isPlaying -> "直播中"
        state.loadingStream || state.isBuffering -> "缓冲中"
        else -> "连接中"
    }
    return buildList {
        add(LivePlayerInfoItem("播放状态", playbackState))
        add(LivePlayerInfoItem("当前清晰度", quality))
        variant?.let {
            add(LivePlayerInfoItem("协议与封装", "${it.protocolName.ifBlank { "http_stream" }} · ${it.formatName.ifBlank { "flv" }}".uppercase()))
            add(LivePlayerInfoItem("编码", it.codecName.ifBlank { "自动" }.uppercase()))
            val endpoint = it.urls.getOrNull(state.selectedUrlIndex) ?: it.primaryUrl
            add(LivePlayerInfoItem("当前地址", endpoint?.let(::liveUrlHost) ?: "未解析"))
            add(LivePlayerInfoItem("备用地址", "${(it.urls.size - state.selectedUrlIndex - 1).coerceAtLeast(0)} 条"))
        }
        add(LivePlayerInfoItem("渲染方式", if (state.audioOnly) "仅音频" else "视频 + 音频"))
        add(LivePlayerInfoItem("弹幕连接", if (state.isPlaying) "实时同步" else "等待播放"))
    }
}

internal fun formatLiveElapsed(seconds: Long): String {
    val total = seconds.coerceAtLeast(0L)
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val remaining = total % 60L
    return if (hours > 0L) {
        "${hours.toString().padStart(2, '0')}:${minutes.toString().padStart(2, '0')}:${remaining.toString().padStart(2, '0')}"
    } else {
        "${minutes.toString().padStart(2, '0')}:${remaining.toString().padStart(2, '0')}"
    }
}

internal fun formatLiveCompactCount(value: Long): String = when {
    value >= 100_000_000L -> "${"%.1f".format(value / 100_000_000.0)}亿"
    value >= 10_000L -> "${"%.1f".format(value / 10_000.0)}万"
    else -> value.toString()
}
