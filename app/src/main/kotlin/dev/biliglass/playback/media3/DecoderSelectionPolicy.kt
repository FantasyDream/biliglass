package dev.biliglass.playback.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/** Builds a decoder selector for the hardwareDecoding setting without ever throwing. */
@OptIn(markerClass = [UnstableApi::class])
internal object DecoderSelectionPolicy {
    fun selectorFor(mode: String): MediaCodecSelector? = when (mode.trim().lowercase()) {
        "sw" -> filteringSelector(softwareOnly = true)
        "hw" -> filteringSelector(softwareOnly = false)
        else -> null
    }

    private fun filteringSelector(softwareOnly: Boolean): MediaCodecSelector =
        MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnel ->
            val all = decoderInfos(
                mediaCodecSelector = if (softwareOnly) MediaCodecSelector.PREFER_SOFTWARE else MediaCodecSelector.DEFAULT,
                mimeType = mimeType,
                requiresSecureDecoder = requiresSecureDecoder,
                requiresTunnel = requiresTunnel,
            )
            val filtered = all.filter { info -> info.softwareOnly == softwareOnly }
            filtered.ifEmpty { all }
        }

    private fun decoderInfos(
        mediaCodecSelector: MediaCodecSelector,
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnel: Boolean,
    ): List<MediaCodecInfo> = runCatching {
        mediaCodecSelector.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnel)
    }.getOrDefault(emptyList())
}
