package dev.biliglass.feature.video

import dev.biliglass.data.contract.OwnerDto
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.contract.VideoPageDto
import dev.biliglass.data.offline.OfflineManifest

/** Pure synthesis of the minimal detail page used by offline playback (no network calls). */
object OfflineDetailSupport {
    fun contentKey(manifest: OfflineManifest): String =
        manifest.contentId.ifBlank { manifest.taskId }

    fun buildDetail(manifest: OfflineManifest): VideoDetailDto {
        val title = manifest.title.ifBlank { manifest.partTitle.orEmpty().ifBlank { "离线视频" } }
        val partTitle = manifest.partTitle?.takeIf { it.isNotBlank() } ?: title
        val page = manifest.page.coerceAtLeast(1).let { requested ->
            VideoPageDto(
                cid = manifest.cid,
                page = requested,
                part = partTitle,
                durationSeconds = manifest.durationMs.takeIf { it > 0L }?.div(1000L),
            )
        }
        return VideoDetailDto(
            bvid = manifest.contentId,
            aid = 0L,
            cid = manifest.cid,
            title = title,
            desc = "",
            owner = OwnerDto(mid = 0L, name = "离线内容", face = null),
            pages = listOf(page),
            stat = null,
            publishedAtSec = null,
            durationSec = manifest.durationMs.takeIf { it > 0L }?.div(1000L),
        )
    }
}
