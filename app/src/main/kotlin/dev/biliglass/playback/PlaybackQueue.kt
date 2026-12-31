package dev.biliglass.playback

import dev.biliglass.data.playback.PlaybackRepeatMode
import kotlinx.serialization.Serializable

@Serializable
data class PlaybackQueueItem(
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long = 0L,
    val title: String = "",
    val author: String? = null,
    val artworkUri: String? = null,
    val page: Int = 1,
    val durationMs: Long = 0L,
    val mediaUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val epId: Long? = null,
    val seasonId: Long? = null,
    val contentId: String? = null,
    val mediaMimeType: String? = null,
    val mediaSourceKind: String? = null,
    val mediaMuxedAudio: Boolean? = null,
    val expiresAtMillis: Long? = null,
)

@Serializable
data class PlaybackQueueState(
    val items: List<PlaybackQueueItem> = emptyList(),
    val currentIndex: Int = 0,
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.Off,
    val speed: Float = 1f,
    val timerEndAtMillis: Long? = null,
    val timerMinutes: Int? = null,
) {
    val current: PlaybackQueueItem? get() = items.getOrNull(currentIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    val hasNext: Boolean get() = currentIndex < items.lastIndex
    val hasPrevious: Boolean get() = currentIndex > 0

    fun sanitized(): PlaybackQueueState = copy(
        currentIndex = currentIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
        speed = speed.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f,
    )
}

sealed interface QueueAdvance {
    data class PlayItem(val index: Int, val item: PlaybackQueueItem) : QueueAdvance
    data class ReplayCurrent(val item: PlaybackQueueItem) : QueueAdvance
    data object Stop : QueueAdvance
}

/** Shared progress-key convention so the detail page and playlist service read the same row. */
object PlaybackQueueProgressKey {
    fun contentId(item: PlaybackQueueItem): String {
        val raw = item.contentId ?: item.bvid ?: "queue:${item.cid}"
        val epId = item.epId ?: raw.takeIf { it.startsWith("ep:") }?.removePrefix("ep:")?.toLongOrNull()
        val seasonId = item.seasonId ?: raw.takeIf { it.startsWith("season:") }?.removePrefix("season:")?.toLongOrNull()
        return if (epId != null || seasonId != null) {
            "pgc:${seasonId ?: 0L}:${epId?.takeIf { it > 0L } ?: item.cid}"
        } else {
            raw
        }
    }
}

/** Pure queue operations. Manual next/previous wrap for repeat-all and auto-next honours repeat-one. */
object PlaybackQueuePolicy {
    fun setItems(state: PlaybackQueueState, items: List<PlaybackQueueItem>, currentIndex: Int = 0): PlaybackQueueState =
        state.copy(
            items = items,
            currentIndex = currentIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
        ).sanitized()

    fun select(state: PlaybackQueueState, index: Int): PlaybackQueueState =
        if (index !in state.items.indices) state else state.copy(currentIndex = index)

    fun next(state: PlaybackQueueState, manual: Boolean = true): QueueAdvance {
        if (state.items.isEmpty()) return QueueAdvance.Stop
        if (!manual && state.repeatMode == PlaybackRepeatMode.One) {
            return QueueAdvance.ReplayCurrent(state.items[state.currentIndex.coerceIn(state.items.indices)])
        }
        val next = state.currentIndex + 1
        if (next <= state.items.lastIndex) return QueueAdvance.PlayItem(next, state.items[next])
        if (state.repeatMode == PlaybackRepeatMode.All) return QueueAdvance.PlayItem(0, state.items.first())
        return QueueAdvance.Stop
    }

    fun previous(state: PlaybackQueueState): QueueAdvance {
        if (state.items.isEmpty()) return QueueAdvance.Stop
        val previous = state.currentIndex - 1
        if (previous >= 0) return QueueAdvance.PlayItem(previous, state.items[previous])
        if (state.repeatMode == PlaybackRepeatMode.All) return QueueAdvance.PlayItem(state.items.lastIndex, state.items.last())
        return QueueAdvance.ReplayCurrent(state.items[state.currentIndex.coerceIn(state.items.indices)])
    }
}

/** Builds queue metadata from a resolved playable and recovers a conservative source after restart. */
object PlaybackQueueRecovery {
    fun itemFromPlayable(
        playable: Playable,
        title: String,
        author: String? = null,
        artworkUri: String? = null,
        page: Int = 1,
        index: Int = page,
    ): PlaybackQueueItem {
        val primary = playable.videoTracks.firstOrNull { it.primaryUrl != null }
            ?: playable.audioTracks.firstOrNull { it.primaryUrl != null }
        val contentId = playable.contentId
        return PlaybackQueueItem(
            bvid = contentId.takeIf { it.startsWith("BV", ignoreCase = true) }
                ?: null,
            cid = playable.cid,
            title = title,
            author = author?.takeIf { it.isNotBlank() },
            artworkUri = artworkUri?.takeIf { it.isNotBlank() },
            page = index,
            durationMs = playable.timeBase.durationMs,
            mediaUrl = primary?.primaryUrl,
            mediaMimeType = primary?.mimeType,
            headers = playable.headers,
            epId = contentId.takeIf { it.startsWith("ep:") }?.removePrefix("ep:")?.toLongOrNull(),
            seasonId = contentId.takeIf { it.startsWith("season:") }?.removePrefix("season:")?.toLongOrNull(),
            contentId = contentId,
            mediaSourceKind = playable.sourceKind.stableKey,
            mediaMuxedAudio = primary?.muxedAudio,
            expiresAtMillis = playable.expiresAtMillis,
        )
    }

    fun playableFromItem(item: PlaybackQueueItem, nowMillis: Long): Playable? {
        val url = item.mediaUrl?.trim().orEmpty()
        if (url.isEmpty()) return null
        if (item.expiresAtMillis != null && nowMillis >= item.expiresAtMillis) return null
        // A single DASH segment URL cannot be reopened as a progressive source; force a fresh
        // signed playurl instead of starting a broken video-only playback.
        if (item.mediaSourceKind == MediaSourceKind.Dash.stableKey) return null
        val mime = item.mediaMimeType?.trim().orEmpty()
        val isHls = mime.contains("mpegurl", ignoreCase = true) ||
            mime.contains("m3u8", ignoreCase = true) ||
            url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
            item.mediaSourceKind == MediaSourceKind.Hls.stableKey
        val sourceKind = when (item.mediaSourceKind) {
            MediaSourceKind.Dash.stableKey, MediaSourceKind.LiveFlv.stableKey -> return null
            MediaSourceKind.Hls.stableKey -> MediaSourceKind.Hls
            MediaSourceKind.LocalFile.stableKey -> MediaSourceKind.LocalFile
            else -> if (isHls) MediaSourceKind.Hls else MediaSourceKind.Progressive
        }
        val trackMime = when {
            isHls -> "application/x-mpegURL"
            mime.isNotBlank() -> mime
            else -> "video/mp4"
        }
        val track = MediaTrack(
            kind = if (mime.startsWith("audio/", ignoreCase = true)) TrackKind.Audio else TrackKind.Video,
            sourceKind = sourceKind,
            codec = if (mime.startsWith("audio/", ignoreCase = true)) MediaCodec.Aac else MediaCodec.Avc,
            mimeType = trackMime,
            urls = listOf(url),
            muxedAudio = rawMuxed(item, trackMime),
        )
        return Playable(
            contentId = item.contentId ?: item.bvid ?: "queue:${item.cid}",
            cid = item.cid,
            sourceKind = sourceKind,
            tracks = listOf(track),
            headers = item.headers,
            expiresAtMillis = item.expiresAtMillis,
            timeBase = MediaTimeBase(durationMs = item.durationMs.coerceAtLeast(0L)),
            qualityId = null,
        )
    }

    private fun rawMuxed(item: PlaybackQueueItem, mime: String): Boolean =
        item.mediaMuxedAudio ?: (item.bvid != null || !mime.startsWith("audio/", ignoreCase = true))
}

/** Shared in-process handoff for the Media3 service; the Activity still owns its UI engine. */
object PlaybackServiceBridge {
    data class Entry(
        val playable: Playable,
        val title: String,
        val author: String? = null,
        val artworkUri: String? = null,
        val startPositionMs: Long = 0L,
        val epId: Long? = null,
        val seasonId: Long? = null,
    )

    /** Lightweight position handoff so the detail page can reclaim a service-owned video. */
    data class ServicePlayback(
        val contentId: String?,
        val cid: Long,
        val positionMs: Long,
        val isPlaying: Boolean,
    )

    private val entries = ArrayDeque<Entry>()

    @Volatile
    var servicePlayback: ServicePlayback? = null
        private set

    @Synchronized
    fun setEntries(values: List<Entry>) {
        entries.clear()
        entries.addAll(values)
    }

    @Synchronized
    fun setSingle(
        playable: Playable,
        title: String,
        author: String? = null,
        artworkUri: String? = null,
        startPositionMs: Long = 0L,
        epId: Long? = null,
        seasonId: Long? = null,
    ) {
        setEntries(
            listOf(
                Entry(
                    playable = playable,
                    title = title,
                    author = author,
                    artworkUri = artworkUri,
                    startPositionMs = startPositionMs.coerceAtLeast(0L),
                    epId = epId,
                    seasonId = seasonId,
                ),
            ),
        )
    }

    @Synchronized
    fun consume(): List<Entry> {
        val result = entries.toList()
        entries.clear()
        return result
    }

    @Synchronized
    fun hasEntries(): Boolean = entries.isNotEmpty()

    fun publishPlayback(contentId: String?, cid: Long, positionMs: Long, isPlaying: Boolean) {
        servicePlayback = ServicePlayback(
            contentId = contentId,
            cid = cid,
            positionMs = positionMs.coerceAtLeast(0L),
            isPlaying = isPlaying,
        )
    }

    fun clearPlayback() {
        servicePlayback = null
    }
}
