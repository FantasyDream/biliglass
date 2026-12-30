package dev.biliglass.data.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.playback.MediaCodec

/**
 * Resolves wifi/cellular default video and audio quality from Settings. A temporary in-player
 * choice (an explicit audio id or a video quality that differs from the reconciled wifi default)
 * always wins over the network-dependent defaults.
 */
object PlaybackNetworkQualityPolicy {
    const val AUDIO_HIRES = 30251
    const val AUDIO_DOLBY = 30250
    const val AUDIO_192K = 30280
    const val AUDIO_132K = 30232
    const val AUDIO_64K = 30216

    /** Returns true when the active network is metered; missing connectivity info falls back to wifi. */
    fun isMetered(context: Context?): Boolean {
        if (context == null) return false
        val manager = runCatching {
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull() ?: return false
        return runCatching {
            val network = manager.activeNetwork ?: return@runCatching false
            val capabilities = manager.getNetworkCapabilities(network) ?: return@runCatching false
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return@runCatching false
            }
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }.getOrDefault(false)
    }

    fun videoQuality(
        settings: PlaybackSettings,
        metered: Boolean,
        override: PlaybackQuality? = null,
    ): PlaybackQuality = override ?: if (metered) settings.videoQualityCellular else settings.quality

    fun videoQuality(
        preferences: PlaybackPreferences,
        metered: Boolean,
    ): PlaybackQuality {
        val selected = PlaybackQuality.fromStableKey(preferences.quality)
        val wifiDefault = PlaybackQuality.fromStableKey(preferences.settingsQuality)
        if (selected != wifiDefault) return selected
        if (!metered) return selected
        return PlaybackQuality.fromStableKey(preferences.videoQualityCellular)
    }

    fun audioQualityId(key: String?): Int? = when (key?.trim()?.lowercase()) {
        "hires", "hi-res", "hi_res", AUDIO_HIRES.toString() -> AUDIO_HIRES
        "dolby", AUDIO_DOLBY.toString() -> AUDIO_DOLBY
        "30255" -> 30255
        "192k", AUDIO_192K.toString() -> AUDIO_192K
        "132k", AUDIO_132K.toString() -> AUDIO_132K
        "64k", AUDIO_64K.toString() -> AUDIO_64K
        else -> null
    }

    fun audioQualityId(
        settings: PlaybackSettings,
        metered: Boolean,
        overrideId: Int? = null,
    ): Int? = overrideId ?: audioQualityId(
        if (metered) settings.audioQualityCellular else settings.audioQuality,
    )

    fun audioQualityId(
        preferences: PlaybackPreferences,
        metered: Boolean,
        overrideId: Int? = preferences.audioQualityId,
    ): Int? = overrideId ?: audioQualityId(
        if (metered) preferences.audioQualityCellular else preferences.audioQuality,
    )

    fun audioCodec(qualityId: Int?): MediaCodec? = when (qualityId) {
        null -> null
        AUDIO_HIRES -> MediaCodec.Flac
        AUDIO_DOLBY, 30255 -> MediaCodec.Eac3
        else -> MediaCodec.Aac
    }
}
