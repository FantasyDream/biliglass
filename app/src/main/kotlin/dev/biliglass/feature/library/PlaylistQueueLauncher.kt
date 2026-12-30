package dev.biliglass.feature.library

import dev.biliglass.BiliGlassApp
import dev.biliglass.data.library.FavMedia
import dev.biliglass.data.library.LaterEntry
import dev.biliglass.data.member.MemberFavoriteResource
import dev.biliglass.navigation.Navigator
import dev.biliglass.navigation.VideoDetail
import dev.biliglass.playback.PlaybackQueueController
import dev.biliglass.playback.PlaybackQueueItem
import java.io.File

internal object PlaylistQueueBuilder {
    fun fromLater(entries: List<LaterEntry>): List<PlaybackQueueItem> =
        entries.mapNotNull { entry ->
            val bvid = entry.bvid?.takeIf { it.isNotBlank() }
            val aid = entry.aid.takeIf { it > 0L }
            if (bvid == null && aid == null) return@mapNotNull null
            PlaybackQueueItem(
                bvid = bvid,
                aid = aid,
                cid = entry.cid?.takeIf { it > 0L } ?: 0L,
                title = entry.title.ifBlank { bvid ?: "av$aid" },
                page = 1,
                durationMs = (entry.durationSeconds * 1000L).coerceAtLeast(0L),
                contentId = bvid ?: "av$aid",
            )
        }

    fun fromFavorites(items: List<FavMedia>): List<PlaybackQueueItem> =
        items.mapNotNull { media ->
            if (media.invalid) return@mapNotNull null
            if (media.type != 2 && media.type != 0) return@mapNotNull null
            val bvid = media.bvid?.takeIf { it.isNotBlank() }
            val aid = media.id.takeIf { it > 0L }
            if (bvid == null && aid == null) return@mapNotNull null
            PlaybackQueueItem(
                bvid = bvid,
                aid = aid,
                cid = media.firstCid?.takeIf { it > 0L } ?: 0L,
                title = media.title.ifBlank { bvid ?: "av$aid" },
                page = 1,
                durationMs = (media.durationSeconds * 1000L).coerceAtLeast(0L),
                contentId = bvid ?: "av$aid",
            )
        }

    fun fromMemberFavorites(items: List<MemberFavoriteResource>): List<PlaybackQueueItem> =
        items.mapNotNull { item ->
            if (item.type != 2 && item.type != 0) return@mapNotNull null
            val bvid = item.bvid?.takeIf { it.isNotBlank() }
            val aid = item.aid?.takeIf { it > 0L } ?: item.id.takeIf { it > 0L }
            if (bvid == null && aid == null) return@mapNotNull null
            PlaybackQueueItem(
                bvid = bvid,
                aid = aid,
                cid = 0L,
                title = item.title.ifBlank { bvid ?: "av$aid" },
                page = 1,
                contentId = bvid ?: "av$aid",
            )
        }
}

internal suspend fun launchPlaylistQueue(
    app: BiliGlassApp,
    navigator: Navigator,
    items: List<PlaybackQueueItem>,
    startIndex: Int = 0,
): Boolean {
    if (items.isEmpty()) return false
    val safeIndex = startIndex.coerceIn(0, items.lastIndex)
    val controller = PlaybackQueueController(File(app.filesDir, "playback/queue.json"))
    controller.setItems(items, safeIndex)
    val target = items[safeIndex]
    navigator.navigate(
        VideoDetail(
            bvid = target.bvid,
            aid = target.aid,
            cid = target.cid.takeIf { it > 0L },
            page = target.page,
            playlistMode = items.size > 1,
        ),
    )
    return true
}
