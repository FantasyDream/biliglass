package dev.biliglass.data.feed

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.common.RequestScope

enum class FeedKind { Video, Live, Bangumi }

/** Selectable public recommendation endpoints. Default stays the existing web feed. */
enum class RecommendSource(val key: String, val label: String) {
    Web("web", "Web 端"),
    Desktop("desktop", "桌面端"),
    App("app", "App 端"),
    ;

    companion object {
        fun fromKey(raw: String?): RecommendSource =
            entries.firstOrNull { it.key == raw } ?: Web
    }
}

/** Display model for one feed card. Duplicate content can appear with distinct [occurrenceId]. */
@Immutable
data class FeedItem(
    val id: String,
    val occurrenceId: String,
    val title: String,
    val ownerName: String,
    @DrawableRes val coverRes: Int,
    val durationSec: Int,
    val playCount: Long,
    val danmakuCount: Int,
    val progressPermille: Int? = null,
    val kind: FeedKind = FeedKind.Video,
    val hasAvatar: Boolean = true,
    val badCover: Boolean = false,
    val bvid: String? = null,
    val aid: Long? = null,
    val pageLabel: String? = null,
    val language: String = "zh",
    val coverUrl: String? = null,
    val avatarUrl: String? = null,
    val ownerMid: Long? = null,
    val cid: Long? = null,
    val publishedAtSec: Long? = null,
    val likeCount: Long? = null,
    val followed: Boolean = false,
    val tname: String? = null,
    val seasonId: Long? = null,
    val epId: Long? = null,
    val roomId: Long? = null,
    val cvid: Long? = null,
    val isUserResult: Boolean = false,
)

typealias FeedPage = PageSlice<FeedItem>

/** Source of feed pages. The fixed benchmark source lives only in debug/benchmark builds. */
interface FeedSource {
    suspend fun load(cursor: String?, limit: Int): FeedPage

    /** Scope-aware overload so remote sources can vary by tab and session identity. */
    suspend fun load(scope: RequestScope, cursor: String?, limit: Int): FeedPage = load(cursor, limit)
}

/** Production placeholder until A10 wires the real recommendation endpoint. */
object EmptyFeedSource : FeedSource {
    override suspend fun load(cursor: String?, limit: Int): FeedPage =
        PageSlice(emptyList(), nextCursor = null, hasMore = false)
}

/** Filters items out of the visible projection while the source cursor keeps advancing. */
fun interface FeedFilter {
    fun keep(item: FeedItem): Boolean

    companion object {
        val All = FeedFilter { true }
    }
}
