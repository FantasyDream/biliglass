package dev.biliglass.feature.video

import dev.biliglass.data.contract.OwnerDto
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.contract.VideoPageDto
import dev.biliglass.data.video.PgcEpisode
import dev.biliglass.data.video.PgcExtras

data class PgcPlaybackTarget(
    val epId: Long?,
    val seasonId: Long?,
    val cid: Long,
    val contentKey: String,
)

data class PgcDetailBuild(
    val detail: VideoDetailDto,
    val selectedIndex: Int,
    val target: PgcPlaybackTarget?,
)

/** Pure mapping from PGC season metadata to the shared detail DTO and playurl target. */
object PgcDetailSupport {
    fun isPgcMode(epId: Long?, seasonId: Long?): Boolean =
        (epId != null && epId > 0L) || (seasonId != null && seasonId > 0L)

    fun build(
        extras: PgcExtras,
        fallbackBvid: String?,
        fallbackAid: Long?,
        fallbackCid: Long?,
        requestedPage: Int,
        requestedEpId: Long?,
        requestedSeasonId: Long?,
    ): PgcDetailBuild? {
        val episodes = extras.episodes.ifEmpty {
            val cid = fallbackCid?.takeIf { it > 0L } ?: return null
            listOf(
                PgcEpisode(
                    epId = requestedEpId?.takeIf { it > 0L } ?: 0L,
                    aid = fallbackAid?.takeIf { it > 0L },
                    cid = cid,
                    title = extras.title.ifBlank { "番剧" },
                ),
            )
        }
        val selectedIndex = selectIndex(episodes, requestedEpId, fallbackCid, requestedPage)
        val selected = episodes.getOrNull(selectedIndex) ?: return null
        val seasonId = extras.seasonId?.takeIf { it > 0L } ?: requestedSeasonId?.takeIf { it > 0L }
        val fallbackOnly = selected.cid == null || selected.cid <= 0L
        val pages = episodes.mapIndexed { index, episode ->
            val cid = episode.cid?.takeIf { it > 0L }
                ?: fallbackCid?.takeIf { it > 0L && index == selectedIndex }
                ?: 0L
            VideoPageDto(
                cid = cid,
                page = index + 1,
                part = episode.longTitle?.takeIf { it.isNotBlank() }
                    ?: episode.title.ifBlank { "第${index + 1}集" },
                durationSeconds = episode.durationMs.takeIf { it > 0L }?.div(1000L),
            )
        }
        val title = extras.title.ifBlank { "番剧" }
        val desc = buildString {
            append("番剧")
            extras.ratingScore?.let { append(" · 评分 ").append(it) }
        }
        val detail = VideoDetailDto(
            bvid = fallbackBvid.orEmpty(),
            aid = selected.aid?.takeIf { it > 0L } ?: fallbackAid?.takeIf { it > 0L } ?: 0L,
            cid = pages.getOrNull(selectedIndex)?.cid?.takeIf { it > 0L },
            title = title,
            desc = desc,
            owner = OwnerDto(mid = 0L, name = "番剧", face = null),
            pages = pages,
            stat = null,
            publishedAtSec = null,
            durationSec = selected.durationMs.takeIf { it > 0L }?.div(1000L),
        )
        val cid = pages.getOrNull(selectedIndex)?.cid?.takeIf { it > 0L }
        val epId = selected.epId.takeIf { it > 0L } ?: requestedEpId?.takeIf { it > 0L }
        val target = if (cid != null || !fallbackOnly) {
            PgcPlaybackTarget(
                epId = epId,
                seasonId = seasonId,
                cid = cid ?: fallbackCid?.takeIf { it > 0L } ?: 0L,
                contentKey = contentKey(seasonId, epId, cid ?: 0L),
            )
        } else {
            null
        }
        return PgcDetailBuild(detail = detail, selectedIndex = selectedIndex, target = target)
    }

    fun selectIndex(
        episodes: List<PgcEpisode>,
        requestedEpId: Long?,
        requestedCid: Long?,
        requestedPage: Int,
    ): Int {
        if (episodes.isEmpty()) return 0
        if (requestedEpId != null && requestedEpId > 0L) {
            val byEp = episodes.indexOfFirst { it.epId == requestedEpId }
            if (byEp >= 0) return byEp
        }
        if (requestedCid != null && requestedCid > 0L) {
            val byCid = episodes.indexOfFirst { it.cid == requestedCid }
            if (byCid >= 0) return byCid
        }
        return (requestedPage - 1).coerceIn(0, episodes.lastIndex)
    }

    fun targetForPage(
        extras: PgcExtras?,
        pageIndex: Int,
        requestedEpId: Long?,
        requestedSeasonId: Long?,
        fallbackCid: Long?,
    ): PgcPlaybackTarget? {
        val episode = extras?.episodes?.getOrNull(pageIndex)
        val seasonId = extras?.seasonId?.takeIf { it > 0L } ?: requestedSeasonId?.takeIf { it > 0L }
        val epId = episode?.epId?.takeIf { it > 0L } ?: requestedEpId?.takeIf { it > 0L }
        val cid = episode?.cid?.takeIf { it > 0L } ?: fallbackCid?.takeIf { it > 0L } ?: return null
        return PgcPlaybackTarget(
            epId = epId,
            seasonId = seasonId,
            cid = cid,
            contentKey = contentKey(seasonId, epId, cid),
        )
    }

    fun contentKey(seasonId: Long?, epId: Long?, cid: Long): String =
        "pgc:${seasonId ?: 0L}:${epId?.takeIf { it > 0L } ?: cid}"
}
