package dev.biliglass.feature.video

import dev.biliglass.data.cast.CastResource
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable

sealed interface CastResourceBuild {
    data class Ready(val resource: CastResource) : CastResourceBuild
    data class Unavailable(val reason: String) : CastResourceBuild
}

/** Selects a DLNA-compatible progressive/HLS URL without pretending DASH or local files work. */
object PlayerCastResourceFactory {
    fun fromPlayable(playable: Playable, title: String): CastResourceBuild {
        if (playable.localManifestId != null || playable.sourceKind == MediaSourceKind.LocalFile) {
            return CastResourceBuild.Unavailable("本地视频暂不支持投屏")
        }
        val tracks = playable.videoTracks
        val hlsTrack = tracks.firstOrNull(::isHlsTrack)
        val progressiveTrack = if (hlsTrack == null && playable.sourceKind == MediaSourceKind.Progressive) {
            tracks.firstOrNull { track ->
                val url = track.primaryUrl.orEmpty()
                url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            }?.takeIf { track ->
                !isHlsTrack(track) &&
                    track.segmentBase == null &&
                    track.byteRange == null &&
                    (track.muxedAudio || playable.audioTracks.isEmpty())
            }
        } else {
            null
        }
        val selected: MediaTrack? = hlsTrack ?: progressiveTrack
        if (selected == null) {
            val reason = when {
                playable.sourceKind == MediaSourceKind.Dash ->
                    "当前 DASH 线路暂不支持投屏，请切换线路后重试"
                playable.sourceKind == MediaSourceKind.Hls ->
                    "HLS 地址为空或不是 HTTP/HTTPS 直链，无法投屏"
                tracks.isEmpty() -> "没有可投屏的视频轨道"
                else -> "当前视频暂不支持投屏，请切换播放线路后重试"
            }
            return CastResourceBuild.Unavailable(reason)
        }
        val uri = selected.primaryUrl?.trim().orEmpty()
        if (!uri.startsWith("http://", ignoreCase = true) && !uri.startsWith("https://", ignoreCase = true)) {
            return CastResourceBuild.Unavailable("播放器未返回可直连的 HTTP/HTTPS 投屏地址")
        }
        val resource = CastResource.create(
            contentId = "${playable.contentId}:${playable.cid}",
            title = title.ifBlank { "视频" },
            uri = uri,
            mimeType = if (isHlsTrack(selected)) {
                selected.mimeType.takeIf { it.contains("mpegurl", ignoreCase = true) }
                    ?: "application/vnd.apple.mpegurl"
            } else {
                selected.mimeType
            },
            expiresAtMillis = playable.expiresAtMillis,
            headers = playable.headers,
            durationMs = playable.timeBase.durationMs.takeIf { it > 0L },
        )
        return CastResourceBuild.Ready(resource)
    }

    private fun isHlsTrack(track: MediaTrack): Boolean {
        val url = track.primaryUrl.orEmpty().substringBefore('?').lowercase()
        val mime = track.mimeType.lowercase().substringBefore(';').trim()
        return track.sourceKind == MediaSourceKind.Hls ||
            mime in setOf("application/x-mpegurl", "application/vnd.apple.mpegurl") ||
            url.endsWith(".m3u8")
    }
}

object PlayerDownloadSupport {
    fun messageFor(result: dev.biliglass.data.download.DownloadEnqueueResult): String = when (result) {
        is dev.biliglass.data.download.DownloadEnqueueResult.Enqueued -> "已加入缓存队列（${result.taskId.take(12)}）"
        is dev.biliglass.data.download.DownloadEnqueueResult.Existing ->
            when (result.state) {
                dev.biliglass.data.download.DownloadTaskState.Completed -> "该视频已在本地缓存中"
                dev.biliglass.data.download.DownloadTaskState.Failed -> "已存在失败的缓存任务，请到下载页重试"
                else -> "该视频已在缓存队列中"
            }
        is dev.biliglass.data.download.DownloadEnqueueResult.Rejected -> result.message
    }
}
