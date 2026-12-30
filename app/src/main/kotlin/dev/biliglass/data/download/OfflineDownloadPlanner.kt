package dev.biliglass.data.download

import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.NetworkHeaders
import dev.biliglass.data.offline.OfflineTrackSource
import dev.biliglass.data.session.AccountRole
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import kotlinx.coroutines.CancellationException

data class OfflineTrackChoice(
    val qualityId: Int?,
    val codec: String,
    val mimeType: String,
    val label: String,
    val bandwidth: Long = 0L,
)

data class OfflinePlayableChoices(
    val videoChoices: List<OfflineTrackChoice>,
    val audioChoices: List<OfflineTrackChoice>,
    val subtitleCount: Int,
)

data class OfflineSelectedPage(
    val page: Int,
    val cid: Long,
    val partTitle: String? = null,
    val durationMs: Long? = null,
    val playable: Playable? = null,
)

data class OfflineDownloadOptions(
    val preferredVideoQualityId: Int? = null,
    val preferredVideoCodec: String? = null,
    val preferredAudioQualityId: Int? = null,
    val preferredAudioCodec: String? = null,
    val includeSubtitles: Boolean = true,
    val includeDanmaku: Boolean = true,
    val coverUrl: String? = null,
    val danmakuSegmentCount: Int? = null,
)

data class OfflinePageEnqueueResult(
    val page: Int,
    val cid: Long,
    val title: String,
    val result: DownloadEnqueueResult,
)

data class OfflineBatchEnqueueResult(
    val owner: String,
    val contentId: String,
    val results: List<OfflinePageEnqueueResult>,
) {
    val enqueuedCount: Int get() = results.count { it.result is DownloadEnqueueResult.Enqueued }
    val existingCount: Int get() = results.count { it.result is DownloadEnqueueResult.Existing }
    val rejectedCount: Int get() = results.count { it.result is DownloadEnqueueResult.Rejected }
}

/** Builds offline asset tracks and per-page download requests without inventing unavailable media. */
object OfflineAssetPlanner {
    const val DANMAKU_SEGMENT_MS: Long = 6L * 60L * 1000L
    const val MAX_DANMAKU_SEGMENTS: Int = 100

    fun danmakuTracks(
        cid: Long,
        contentId: String,
        durationMs: Long,
        segmentCount: Int? = null,
    ): List<OfflineTrackSource> {
        if (cid <= 0L) return emptyList()
        // UGC danmaku uses /x/v2/dm/web/seg.so with oid=cid. PGC ids are intentionally excluded
        // because their danmaku oid mapping differs and must be supplied explicitly if needed.
        if (!contentId.startsWith("BV", ignoreCase = true)) return emptyList()
        val computed = when {
            segmentCount != null -> segmentCount
            durationMs > 0L -> ((durationMs + DANMAKU_SEGMENT_MS - 1L) / DANMAKU_SEGMENT_MS).toInt()
            else -> 1
        }
        val count = computed.coerceIn(1, MAX_DANMAKU_SEGMENTS)
        return (1..count).map { index ->
            OfflineTrackSource(
                trackId = "danmaku-$index",
                kind = DownloadTrackKind.Danmaku.stableKey,
                url = "https://api.bilibili.com/x/v2/dm/web/seg.so?type=1&oid=$cid&segment_index=$index",
                headers = mapOf(
                    "Referer" to "https://www.bilibili.com/",
                    "User-Agent" to NetworkHeaders.USER_AGENT,
                ),
                mimeType = "application/octet-stream",
                fileName = "danmaku-$index.so",
            )
        }
    }

    fun subtitleTracks(playable: Playable, maxTracks: Int = 8): List<OfflineTrackSource> {
        if (maxTracks <= 0) return emptyList()
        val usedKeys = HashSet<String>()
        return playable.subtitles.mapNotNull { subtitle ->
            val raw = subtitle.url?.trim().orEmpty()
            if (raw.isEmpty()) return@mapNotNull null
            val url = when {
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("http://") || raw.startsWith("https://") -> raw
                else -> return@mapNotNull null
            }
            val isVtt = url.substringBefore('?').endsWith(".vtt", ignoreCase = true)
            val lan = subtitle.lan.ifBlank { "track" }.replace(Regex("[^A-Za-z0-9_-]"), "_")
            if (!usedKeys.add("$lan:$url")) return@mapNotNull null
            val trackId = "subtitle-${lan}-${usedKeys.size}"
            OfflineTrackSource(
                trackId = trackId,
                kind = DownloadTrackKind.Subtitle.stableKey,
                url = url,
                headers = playable.headers,
                mimeType = if (isVtt) "text/vtt" else "application/json",
                codec = subtitle.lan,
                fileName = "$trackId.${if (isVtt) "vtt" else "json"}",
            )
        }.take(maxTracks)
    }

    fun choices(playable: Playable): OfflinePlayableChoices {
        val videos = playable.videoTracks
            .filter(::isDownloadableOfflineTrack)
            .map { it.toChoice(audio = false) }
            .distinctBy { Triple(it.qualityId, it.codec, it.mimeType) }
        val audios = playable.audioTracks
            .filter(::isDownloadableOfflineTrack)
            .map { it.toChoice(audio = true) }
            .distinctBy { Triple(it.qualityId, it.codec, it.mimeType) }
        return OfflinePlayableChoices(
            videoChoices = videos,
            audioChoices = audios,
            subtitleCount = playable.subtitles.count { !it.url.isNullOrBlank() },
        )
    }

    internal fun isDownloadableOfflineTrack(track: MediaTrack): Boolean {
        if (track.sourceKind == MediaSourceKind.Hls) return false
        val url = track.primaryUrl?.trim().orEmpty()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (track.mimeType.contains("mpegurl", ignoreCase = true)) return false
        if (url.contains(".m3u8", ignoreCase = true)) return false
        return true
    }

    internal fun codecNameEquals(track: MediaTrack, codec: String?): Boolean {
        if (codec.isNullOrBlank()) return true
        val expected = codec.trim().lowercase()
        val actualCodec = (track.codecs ?: track.codec.name).lowercase()
        return actualCodec == expected ||
            actualCodec.startsWith(expected) ||
            track.codec.name.equals(expected, ignoreCase = true)
    }

    private fun MediaTrack.toChoice(audio: Boolean): OfflineTrackChoice {
        val codecText = codecs ?: codec.name
        val label = buildString {
            append(if (audio) "音频 " else "视频 ")
            append(qualityId ?: "--")
            append(" · ")
            append(codecText.ifBlank { codec.name })
            if (bandwidth > 0L) append(" · ").append(bandwidth / 1000L).append("kbps")
        }
        return OfflineTrackChoice(
            qualityId = qualityId,
            codec = codecText,
            mimeType = mimeType,
            label = label,
            bandwidth = bandwidth,
        )
    }
}

/** Plans and enqueues multiple page/track selections for one video. */
class OfflineDownloadPlanner(
    private val manager: DownloadManager,
    private val playLoader: (suspend (String, Long, AccountRole, Int) -> ApiResult<Playable>)? = null,
    private val role: AccountRole = AccountRole.Video,
) {
    suspend fun enqueuePages(
        owner: String,
        bvid: String,
        title: String,
        pages: List<OfflineSelectedPage>,
        options: OfflineDownloadOptions = OfflineDownloadOptions(),
    ): OfflineBatchEnqueueResult {
        val contentId = bvid.trim()
        val cleanTitle = title.trim().ifBlank { contentId.ifBlank { "离线下载" } }
        val validPages = pages.distinctBy { it.cid to it.page }.sortedBy { it.page }
        if (validPages.isEmpty()) {
            return OfflineBatchEnqueueResult(owner, contentId, emptyList())
        }
        if (owner.isBlank() || contentId.isBlank()) {
            return OfflineBatchEnqueueResult(
                owner = owner,
                contentId = contentId,
                results = validPages.map { page ->
                    OfflinePageEnqueueResult(
                        page = page.page,
                        cid = page.cid,
                        title = cleanTitle,
                        result = DownloadEnqueueResult.Rejected("下载参数无效"),
                    )
                },
            )
        }
        val results = mutableListOf<OfflinePageEnqueueResult>()
        for (page in validPages) {
            val pagePart = page.partTitle?.trim()?.takeIf { it.isNotEmpty() }
            val displayTitle = pagePart?.takeIf { it != cleanTitle }?.let { "$cleanTitle - $it" } ?: cleanTitle
            if (page.cid <= 0L || page.page <= 0) {
                results.add(
                    OfflinePageEnqueueResult(
                        page = page.page,
                        cid = page.cid,
                        title = displayTitle,
                        result = DownloadEnqueueResult.Rejected("分 P 参数无效"),
                    ),
                )
                continue
            }
            val playable = page.playable ?: loadPlayable(contentId, page.cid, options.preferredVideoQualityId)
            if (playable == null) {
                results.add(
                    OfflinePageEnqueueResult(
                        page = page.page,
                        cid = page.cid,
                        title = displayTitle,
                        result = DownloadEnqueueResult.Rejected("取流失败或当前分 P 不可下载"),
                    ),
                )
                continue
            }
            val durationMs = page.durationMs?.takeIf { it > 0L } ?: playable.timeBase.durationMs
            val request = OfflineDownloadRequestFactory.fromPlayable(
                playable = playable,
                owner = owner,
                title = cleanTitle,
                partTitle = pagePart,
                page = page.page,
                coverUrl = options.coverUrl,
                preferredVideoQualityId = options.preferredVideoQualityId,
                preferredVideoCodec = options.preferredVideoCodec,
                preferredAudioQualityId = options.preferredAudioQualityId,
                preferredAudioCodec = options.preferredAudioCodec,
                includeSubtitles = options.includeSubtitles,
                includeDanmaku = options.includeDanmaku,
                danmakuSegmentCount = options.danmakuSegmentCount,
                durationMsOverride = durationMs,
            )
            val enqueueResult = if (request == null) {
                DownloadEnqueueResult.Rejected("当前分 P 没有可下载的视频轨道")
            } else {
                try {
                    manager.enqueue(request)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    DownloadEnqueueResult.Rejected(error.message ?: "加入下载队列失败")
                }
            }
            results.add(
                OfflinePageEnqueueResult(
                    page = page.page,
                    cid = page.cid,
                    title = displayTitle,
                    result = enqueueResult,
                ),
            )
        }
        return OfflineBatchEnqueueResult(owner, contentId, results)
    }

    private suspend fun loadPlayable(bvid: String, cid: Long, quality: Int?): Playable? {
        val loader = playLoader ?: return null
        return try {
            when (val result = loader(bvid, cid, role, quality ?: 80)) {
                is ApiResult.Success -> result.value
                is ApiResult.Failure -> null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }
}
