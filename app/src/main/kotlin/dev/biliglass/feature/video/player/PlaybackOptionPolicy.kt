package dev.biliglass.feature.video.player

import dev.biliglass.data.playback.PlayUrlQuality
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.playback.PlayUrlCodec
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlaybackCapabilities

data class PlaybackMenuOption(
    val key: String,
    val label: String,
    val available: Boolean,
    val reason: String? = null,
)

/**
 * Derives quality and codec menu availability from the resolved playable and decoder
 * capabilities. Missing metadata is treated as unknown (not unavailable) so a preference can
 * still trigger a server reload, while explicit missing tracks are disabled with a reason.
 */
object PlaybackOptionPolicy {
    private val codecChoices = listOf(
        "auto" to "自动",
        "avc" to "AVC",
        "hevc" to "HEVC",
        "av1" to "AV1",
    )

    fun qualityOptions(playable: Playable?, selected: String): List<PlaybackMenuOption> {
        val explicitQualities = buildSet {
            addAll(playable?.availableQualities.orEmpty())
            addAll(playable?.videoTracks.orEmpty().mapNotNull { it.qualityId })
            playable?.qualityId?.let(::add)
        }
        val knowsAvailability = explicitQualities.isNotEmpty()
        return PlaybackQuality.entries.mapNotNull { option ->
            val key = option.stableKey
            val label = option.label
            val available = option.qn == null || !knowsAvailability || option.qn in explicitQualities
            if (!available && key != selected) return@mapNotNull null
            PlaybackMenuOption(
                key = key,
                label = label,
                available = available,
                reason = if (available) null else "当前视频未提供 $label 轨道",
            )
        }
    }

    fun codecOptions(
        playable: Playable?,
        selected: String,
        capabilities: PlaybackCapabilities,
    ): List<PlaybackMenuOption> {
        val sourceCodecs = playable?.videoTracks.orEmpty().map { it.codec }.toSet()
        val knowsSourceCodecs = sourceCodecs.isNotEmpty()
        return codecChoices.map { (key, label) ->
            val codec = codecFor(key)
            val knownDevice = codec == null || codec in capabilities.videoCodecs
            val knownSource = codec == null || !knowsSourceCodecs || codec in sourceCodecs
            val reason = when {
                !knownDevice -> "当前设备缺少 $label 解码器"
                !knownSource -> "当前视频未提供 $label 编码轨道"
                else -> null
            }
            PlaybackMenuOption(
                key = key,
                label = label,
                available = knownDevice && knownSource,
                reason = reason,
            )
        }
    }

    fun unavailableSelectedReason(
        options: List<PlaybackMenuOption>,
        selected: String,
    ): String? = options.firstOrNull { it.key == selected && !it.available }?.reason

    /** True when the resolved playable cannot satisfy the preference without a fresh playurl. */
    fun needsStreamReload(playable: Playable?, preferences: PlaybackPreferences): Boolean {
        val active = playable ?: return true
        val settings = preferences.toPlaybackSettings()
        val quality = PlayUrlQuality.qn(settings.quality)
        val missingVideoQuality = if (active.sourceKind == dev.biliglass.playback.MediaSourceKind.Progressive) {
            active.qualityId != quality
        } else active.videoTracks.isNotEmpty() && active.videoTracks.none { it.qualityId == quality }
        val missingAudio = preferences.audioQualityId != null &&
            active.audioTracks.isNotEmpty() &&
            active.audioTracks.none { it.qualityId == preferences.audioQualityId }
        val requestedCodec = PlayUrlCodec.mediaCodec(settings.codec)
        val missingVideoCodec = requestedCodec != null &&
            active.videoTracks.isNotEmpty() &&
            active.videoTracks.none { it.codec == requestedCodec }
        return missingVideoQuality || missingAudio || missingVideoCodec
    }

    private fun codecFor(key: String): MediaCodec? = when (key) {
        "avc" -> MediaCodec.Avc
        "hevc" -> MediaCodec.Hevc
        "av1" -> MediaCodec.Av1
        else -> null
    }
}
