package dev.biliglass.data.dynamics

enum class DynamicsFeedTab(val id: String, val label: String, val apiType: String?) {
    All("all", "全部", "all"),
    Video("video", "视频", "video"),
    Article("article", "专栏", "article"),
    Topic("topic", "话题", null),
    Pgc("pgc", "番剧", "pgc"),
    Recommend("recommend", "推荐", null),
    ;

    companion object {
        fun fromId(id: String?): DynamicsFeedTab = entries.firstOrNull { it.id == id } ?: All
    }
}

data class DynamicUp(
    val mid: Long,
    val name: String,
    val face: String? = null,
    val hasUpdate: Boolean = false,
)

data class DynamicUpPage(
    val items: List<DynamicUp> = emptyList(),
    val offset: String? = null,
    val hasMore: Boolean = false,
)

enum class DynamicReplyOption { Allow, Close, Choose }

data class DynamicAuthor(
    val mid: Long = 0L,
    val name: String = "",
    val face: String? = null,
    val pubAction: String = "",
    val pubTime: String = "",
    val pubTs: Long? = null,
    val isTop: Boolean = false,
    val badgeText: String? = null,
    val officialText: String? = null,
    val vipLabel: String? = null,
)

data class DynamicTopic(
    val id: Long? = null,
    val name: String = "",
)

data class DynamicVideoCard(
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val epid: Long? = null,
    val seasonId: Long? = null,
    val title: String = "",
    val cover: String? = null,
    val durationText: String = "",
    val author: String? = null,
    val playText: String? = null,
    val danmuText: String? = null,
    val jumpUrl: String? = null,
    val badgeText: String? = null,
)

data class DynamicArticleCard(
    val cvid: Long? = null,
    val title: String = "",
    val cover: String? = null,
    val summary: String = "",
    val author: String? = null,
    val readText: String? = null,
    val jumpUrl: String? = null,
)

data class DynamicLiveCard(
    val roomId: Long? = null,
    val title: String = "",
    val cover: String? = null,
    val areaName: String? = null,
    val watchedText: String? = null,
    val liveStatus: Int = 1,
    val badgeText: String? = null,
    val jumpUrl: String? = null,
)

data class DynamicVoteOption(
    val index: Int,
    val text: String,
    val count: Long = 0L,
    val selected: Boolean = false,
    val imageUrl: String? = null,
)

data class DynamicVoteInfo(
    val voteId: Long,
    val title: String,
    val description: String = "",
    val options: List<DynamicVoteOption> = emptyList(),
    val endTime: Long? = null,
    val multiSelect: Boolean = false,
    val choiceCount: Int = 1,
    val anonymous: Boolean = false,
    val totalVotes: Long = 0L,
    val voted: Boolean = false,
    val type: Int = 0,
)

data class DynamicReserveInfo(
    val reserveId: Long? = null,
    val title: String,
    val description: String = "",
    val description2: String = "",
    val description3: String = "",
    val description3JumpUrl: String? = null,
    val liveStartTime: Long? = null,
    val reserveTotal: Long = 0L,
    val reserved: Boolean = false,
    val state: Int? = null,
    val buttonStatus: Int? = null,
    val buttonType: Int? = null,
    val checkText: String? = null,
    val uncheckText: String? = null,
    val buttonDisabled: Boolean = false,
    val jumpUrl: String? = null,
    val jumpText: String? = null,
)

data class DynamicStats(
    val likeCount: Long = 0L,
    val commentCount: Long = 0L,
    val forwardCount: Long = 0L,
    val favoriteCount: Long = 0L,
    val liked: Boolean = false,
)

data class DynamicItem(
    val id: String,
    val type: String = "",
    val author: DynamicAuthor? = null,
    val content: String = "",
    val title: String? = null,
    val images: List<String> = emptyList(),
    val topic: DynamicTopic? = null,
    val video: DynamicVideoCard? = null,
    val article: DynamicArticleCard? = null,
    val live: DynamicLiveCard? = null,
    val forward: DynamicItem? = null,
    val vote: DynamicVoteInfo? = null,
    val reserve: DynamicReserveInfo? = null,
    val stats: DynamicStats = DynamicStats(),
    val commentType: Int = 0,
    val commentId: Long? = null,
    val visible: Boolean = true,
)

data class DynamicPage(
    val items: List<DynamicItem>,
    val nextOffset: String? = null,
    val hasMore: Boolean = false,
)

data class DynamicComment(
    val rpid: Long,
    val mid: Long = 0L,
    val authorName: String = "",
    val authorFace: String? = null,
    val message: String = "",
    val timeText: String = "",
    val likeCount: Long = 0L,
    val replies: List<DynamicComment> = emptyList(),
)

data class DynamicCommentPage(
    val items: List<DynamicComment>,
    val page: Int = 1,
    val hasMore: Boolean = false,
)

data class UploadedDynamicImage(
    val imageUrl: String,
    val width: Int? = null,
    val height: Int? = null,
    val sizeKb: Double? = null,
)

data class DynamicComposeRequest(
    val text: String,
    val images: List<UploadedDynamicImage> = emptyList(),
    val topic: DynamicTopic? = null,
    val publishTimeSeconds: Long? = null,
    val privatePub: Boolean = false,
    val replyOption: DynamicReplyOption = DynamicReplyOption.Allow,
    val repostDynamicId: String? = null,
    val repostDynType: Int? = null,
    val repostRid: Long? = null,
    val voteId: Long? = null,
    val voteTitle: String? = null,
    val title: String? = null,
    val reserve: DynamicReserveInfo? = null,
)

data class DynamicPublishResult(
    val dynamicId: String? = null,
)

data class DynamicVoteCreateRequest(
    val title: String,
    val description: String = "",
    val options: List<String>,
    val durationSeconds: Int = 7 * 24 * 3600,
    val multiSelect: Boolean = false,
    val choiceCount: Int? = null,
    val anonymous: Boolean = false,
    val imageUrls: List<String?> = emptyList(),
    val type: Int? = null,
)

data class ArticleInlineSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val link: String? = null,
)

sealed interface ArticleBlock {
    data class Paragraph(val spans: List<ArticleInlineSpan>) : ArticleBlock
    data class Heading(val text: String, val level: Int = 2) : ArticleBlock
    data class Image(val url: String, val alt: String = "", val caption: String? = null) : ArticleBlock
    data class Quote(val blocks: List<ArticleBlock>) : ArticleBlock
    data class Code(val text: String) : ArticleBlock
    data object Divider : ArticleBlock
}

data class ArticleStats(
    val likeCount: Long = 0L,
    val replyCount: Long = 0L,
    val shareCount: Long = 0L,
    val favoriteCount: Long = 0L,
    val liked: Boolean = false,
    val favorited: Boolean = false,
)

data class ArticleDetail(
    val cvid: Long,
    val title: String,
    val authorMid: Long = 0L,
    val authorName: String = "",
    val authorFace: String? = null,
    val publishTimeSeconds: Long? = null,
    val cover: String? = null,
    val contentHtml: String = "",
    val blocks: List<ArticleBlock> = emptyList(),
    val stats: ArticleStats = ArticleStats(),
    val dynId: String? = null,
    val listId: Long? = null,
)

data class ArticleListItem(
    val cvid: Long,
    val title: String,
    val cover: String? = null,
    val summary: String = "",
    val authorName: String? = null,
    val publishTimeText: String? = null,
    val readText: String? = null,
)

data class ArticleListPage(
    val articles: List<ArticleListItem>,
    val listId: Long? = null,
    val listName: String? = null,
    val listCover: String? = null,
    val authorName: String? = null,
    val authorMid: Long? = null,
    val total: Long? = null,
)

data class TopicInfo(
    val id: Long? = null,
    val name: String,
    val description: String = "",
    val viewCount: Long = 0L,
    val discussCount: Long = 0L,
    val favoriteCount: Long = 0L,
    val likeCount: Long = 0L,
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val creatorName: String? = null,
    val creatorMid: Long? = null,
)

data class TopicFeedPage(
    val items: List<DynamicItem>,
    val offset: String? = null,
    val hasMore: Boolean = false,
    val sortOptions: List<Int> = emptyList(),
)

data class TopicTop(
    val info: TopicInfo,
    val creatorName: String? = null,
    val creatorMid: Long? = null,
)

data class DynamicActionResult(
    val liked: Boolean? = null,
    val count: Long? = null,
)

data class DynamicMentionUser(
    val uid: Long,
    val name: String,
    val face: String? = null,
    val fans: Long = 0L,
)

data class DynamicMentionGroup(
    val groupName: String,
    val items: List<DynamicMentionUser>,
)
