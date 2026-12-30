package dev.biliglass.feature.video.player

import dev.biliglass.playback.Playable
import dev.biliglass.playback.sanitizeVideoAspect
import kotlin.math.roundToInt

enum class VideoAspectRatioMode(val stableKey: String, val label: String) {
    Fit("fit", "适应画面"),
    Ratio16x9("16:9", "16:9"),
    Ratio4x3("4:3", "4:3"),
    Fill("fill", "拉伸"),
    Cover("cover", "裁剪"),
    FitWidth("width", "等宽"),
    FitHeight("height", "等高"),
    Original("original", "原始"),
    ScaleDown("down", "限制放大"),
    ;

    companion object {
        fun fromKey(key: String?): VideoAspectRatioMode =
            entries.firstOrNull { it.stableKey == key } ?: Fit
    }
}

data class VideoFrameSize(val widthPx: Int, val heightPx: Int)

object PlayerAspectRatioPolicy {
    private const val DEFAULT_ASPECT = 16f / 9f

    fun videoAspect(
        playable: Playable?,
        observedAspect: Float? = null,
        fallbackAspect: Float? = null,
    ): Float {
        sanitizeVideoAspect(observedAspect)?.let { return it }
        val track = playable?.videoTracks.orEmpty().firstOrNull { track ->
            val width = track.width ?: 0
            val height = track.height ?: 0
            width > 0 && height > 0
        }
        if (track != null) {
            return sanitizeAspect((track.width ?: 16).toFloat() / (track.height ?: 9).toFloat())
        }
        return sanitizeVideoAspect(fallbackAspect) ?: DEFAULT_ASPECT
    }

    fun dimensionAspect(width: Int?, height: Int?): Float? {
        if (width == null || height == null || width <= 0 || height <= 0) return null
        return sanitizeVideoAspect(width.toFloat() / height.toFloat())
    }

    fun resolve(
        mode: VideoAspectRatioMode,
        containerWidthPx: Int,
        containerHeightPx: Int,
        videoAspect: Float,
        sourceWidth: Int? = null,
        sourceHeight: Int? = null,
    ): VideoFrameSize {
        val containerWidth = containerWidthPx.coerceAtLeast(1)
        val containerHeight = containerHeightPx.coerceAtLeast(1)
        if (mode == VideoAspectRatioMode.Fill) return VideoFrameSize(containerWidth, containerHeight)
        val targetAspect = when (mode) {
            VideoAspectRatioMode.Ratio16x9 -> 16f / 9f
            VideoAspectRatioMode.Ratio4x3 -> 4f / 3f
            else -> sanitizeAspect(videoAspect)
        }
        val containerAspect = containerWidth.toFloat() / containerHeight.toFloat()
        if (sourceWidth != null && sourceHeight != null && sourceWidth in 1..16384 && sourceHeight in 1..16384 &&
            (mode == VideoAspectRatioMode.Original ||
                mode == VideoAspectRatioMode.ScaleDown && sourceWidth <= containerWidth && sourceHeight <= containerHeight)
        ) return VideoFrameSize(sourceWidth, sourceHeight)
        val matchHeight = when (mode) {
            VideoAspectRatioMode.FitWidth -> false
            VideoAspectRatioMode.FitHeight -> true
            VideoAspectRatioMode.Cover -> containerAspect < targetAspect
            else -> containerAspect > targetAspect
        }
        return if (matchHeight) {
            val height = containerHeight
            val width = (height * targetAspect).roundToInt().coerceAtLeast(1)
            VideoFrameSize(width, height)
        } else {
            val width = containerWidth
            val height = (width / targetAspect).roundToInt().coerceAtLeast(1)
            VideoFrameSize(width, height)
        }
    }

    private fun sanitizeAspect(raw: Float): Float =
        sanitizeVideoAspect(raw) ?: DEFAULT_ASPECT
}
