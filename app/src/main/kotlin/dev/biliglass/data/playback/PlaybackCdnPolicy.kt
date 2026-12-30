package dev.biliglass.data.playback

import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.playback.Playable
import dev.biliglass.playback.TrackKind

/**
 * Reorders playable URLs according to the CDN preference without rewriting hosts or signed query
 * parameters. Ordering is stable: URLs in the same bucket keep the API-provided order.
 */
object PlaybackCdnPolicy {
    private enum class UrlClass {
        Pcdn,
        Bilibili,
        Other,
    }

    fun reorder(
        urls: List<String>,
        cdnService: String,
        audio: Boolean,
        disableAudioCdn: Boolean,
    ): List<String> {
        if (urls.size <= 1) return urls
        val mode = cdnService.trim().lowercase()
        val audioPreferOrigin = audio && disableAudioCdn
        if (!audioPreferOrigin && mode != "pcdn" && mode != "bilibili") return urls
        return urls.sortedWith(
            compareBy<String> { url ->
                rank(classify(url), mode = mode, audioPreferOrigin = audioPreferOrigin)
            },
        )
    }

    fun applyToPlayable(playable: Playable, settings: PlaybackSettings): Playable {
        val mode = settings.cdnService.trim().lowercase()
        if (mode == "auto" && !settings.disableAudioCdn) return playable
        val tracks = playable.tracks.map { track ->
            val reordered = reorder(
                urls = track.urls,
                cdnService = mode,
                audio = track.kind == TrackKind.Audio,
                disableAudioCdn = settings.disableAudioCdn,
            )
            if (reordered == track.urls) track else track.copy(urls = reordered)
        }
        return if (tracks == playable.tracks) playable else playable.copy(tracks = tracks)
    }

    private fun rank(url: UrlClass, mode: String, audioPreferOrigin: Boolean): Int = when {
        audioPreferOrigin -> when (url) {
            UrlClass.Bilibili -> 0
            UrlClass.Other -> 1
            UrlClass.Pcdn -> 2
        }
        mode == "pcdn" -> when (url) {
            UrlClass.Pcdn -> 0
            UrlClass.Bilibili -> 1
            UrlClass.Other -> 2
        }
        else -> when (url) {
            UrlClass.Bilibili -> 0
            UrlClass.Other -> 1
            UrlClass.Pcdn -> 2
        }
    }

    private fun classify(url: String): UrlClass {
        val lower = url.lowercase()
        val host = hostOf(lower)
        val pcdn = host.contains("mcdn.bilivideo") ||
            host.contains("szbdyd") ||
            host.contains("bcache") ||
            lower.contains("os=mcdn") ||
            lower.contains("os%3dmcdn") ||
            isIpHost(host) && Regex("/v\\d+/resource").containsMatchIn(lower)
        if (pcdn) return UrlClass.Pcdn
        val bilibili = host.contains("bilivideo") ||
            host.contains("bilibili") ||
            host.contains("akamaized") ||
            host.contains("upos")
        return if (bilibili) UrlClass.Bilibili else UrlClass.Other
    }

    private fun hostOf(url: String): String {
        val schemeEnd = url.indexOf("://")
        val start = if (schemeEnd >= 0) schemeEnd + 3 else 0
        val slash = url.indexOf('/', start)
        val end = if (slash >= 0) slash else url.length
        val authority = url.substring(start, end).substringAfterLast('@')
        return authority.substringBefore(':').lowercase()
    }

    private fun isIpHost(host: String): Boolean =
        host.split('.').let { parts ->
            parts.size == 4 && parts.all { part ->
                part.isNotEmpty() && part.all { it.isDigit() } && part.toIntOrNull()?.let { it in 0..255 } == true
            }
        }
}
