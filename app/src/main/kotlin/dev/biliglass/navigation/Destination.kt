package dev.biliglass.navigation

import kotlinx.serialization.Serializable

/** A typed page destination. Only stable IDs and positioning information are passed. */
@Serializable
sealed interface Destination

@Serializable
data object HomeRoot : Destination

@Serializable
data object LiveRoot : Destination

@Serializable
data object DynamicsRoot : Destination

@Serializable
data object ComposeDynamic : Destination

@Serializable
data class ArticleCollection(val listId: Long) : Destination

@Serializable
data object MineRoot : Destination

@Serializable
data class VideoDetail(
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val page: Int = 1,
    val startMs: Long? = null,
    val offlineTaskId: String? = null,
    val pgcEpId: Long? = null,
    val pgcSeasonId: Long? = null,
    val commentRootRpid: Long? = null,
    val commentDialogRpid: Long? = null,
    val playlistMode: Boolean = false,
) : Destination

@Serializable
data class BangumiDetail(
    val epId: Long? = null,
    val seasonId: Long? = null,
) : Destination

@Serializable
data class ClassroomDetail(
    val seasonId: Long = 0L,
    val epId: Long? = null,
) : Destination

@Serializable
data class MusicDetail(val musicId: String) : Destination

@Serializable
data class LiveRoom(val roomId: Long) : Destination

@Serializable
data class LiveSearch(val keyword: String = "") : Destination

@Serializable
data class MemberSpace(val mid: Long, val tab: String = "home") : Destination

@Serializable
data class Search(
    val keyword: String = "",
    val type: String = "video",
    val order: String = "totalrank",
) : Destination

@Serializable
data class ScopedSearch(
    val scope: String = "Favorites",
    val keyword: String = "",
) : Destination

@Serializable
data object Login : Destination

@Serializable
data class Web(val url: String, val task: Boolean = false) : Destination

@Serializable
data object Settings : Destination

@Serializable
data object History : Destination

@Serializable
data object Favorites : Destination

@Serializable
data object Later : Destination

@Serializable
data object Subscriptions : Destination

@Serializable
data object Downloads : Destination

@Serializable
data object MyComments : Destination

@Serializable
data object AccountManagement : Destination

@Serializable
data class ArticleDetail(val cvid: Long) : Destination

@Serializable
data class TopicDetail(val topicId: Long? = null, val name: String = "") : Destination

@Serializable
data class DynamicDetail(val dynamicId: String, val type: Int = 1) : Destination

@Serializable
data class MessageCenter(val tab: String = "reply") : Destination

@Serializable
data class WhisperDetail(val mid: Long, val name: String = "") : Destination

@Serializable
data object Ranking : Destination

@Serializable
data object Precious : Destination

@Serializable
data object PopularSeries : Destination

@Serializable
data class PgcTimeline(val kind: String = "bangumi") : Destination

@Serializable
data object Esports : Destination

@Serializable
data object DiscoveryFilterSettings : Destination

@Serializable
data class MemberSearch(
    val mid: Long,
    val name: String = "",
    val keyword: String = "",
) : Destination

@Serializable
data class FavoriteDetail(val mediaId: Long) : Destination
