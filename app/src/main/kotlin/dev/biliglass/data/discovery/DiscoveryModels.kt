package dev.biliglass.data.discovery

enum class RankingTab(val key: String, val label: String) {
    All("all", "全站榜"),
    Day3("day3", "三日榜"),
    Weekly("weekly", "周榜"),
    Rookie("rookie", "新人榜"),
    Origin("origin", "原创榜"),
}

data class RankingCategory(
    val key: String,
    val label: String,
    val rid: Int,
    val seasonType: Int? = null,
    val seasonRank: Boolean = false,
)

val RankingCategories: List<RankingCategory> = listOf(
    RankingCategory("all", "全站", 0),
    RankingCategory("anime", "番剧", 0, seasonType = 1),
    RankingCategory("guochuang", "国创", 0, seasonType = 4, seasonRank = true),
    RankingCategory("douga", "动画", 1005),
    RankingCategory("music", "音乐", 1003),
    RankingCategory("dance", "舞蹈", 1004),
    RankingCategory("game", "游戏", 1008),
    RankingCategory("knowledge", "知识", 1010),
    RankingCategory("tech", "科技", 1012),
    RankingCategory("sports", "运动", 1018),
    RankingCategory("car", "汽车", 1013),
    RankingCategory("food", "美食", 1020),
    RankingCategory("animal", "动物", 1024),
    RankingCategory("kichiku", "鬼畜", 1007),
    RankingCategory("fashion", "时尚", 1014),
    RankingCategory("ent", "娱乐", 1002),
    RankingCategory("cinephile", "影视", 1001),
    RankingCategory("documentary", "记录", 0, seasonType = 3, seasonRank = true),
    RankingCategory("movie", "电影", 0, seasonType = 2, seasonRank = true),
    RankingCategory("tv", "剧集", 0, seasonType = 5, seasonRank = true),
    RankingCategory("variety", "综艺", 0, seasonType = 7, seasonRank = true),
)

data class DiscoveryCategory(
    val key: String,
    val label: String,
    val rid: Int,
)

val DiscoveryCategories: List<DiscoveryCategory> = listOf(
    DiscoveryCategory("douga", "动画", 1005),
    DiscoveryCategory("game", "游戏", 1008),
    DiscoveryCategory("kichiku", "鬼畜", 1007),
    DiscoveryCategory("music", "音乐", 1003),
    DiscoveryCategory("dance", "舞蹈", 1004),
    DiscoveryCategory("cinephile", "影视", 1001),
    DiscoveryCategory("ent", "娱乐", 1002),
    DiscoveryCategory("knowledge", "知识", 1010),
    DiscoveryCategory("tech", "科技数码", 1012),
    DiscoveryCategory("information", "资讯", 1009),
    DiscoveryCategory("food", "美食", 1020),
    DiscoveryCategory("shortplay", "小剧场", 1021),
    DiscoveryCategory("car", "汽车", 1013),
    DiscoveryCategory("fashion", "时尚美妆", 1014),
    DiscoveryCategory("sports", "体育运动", 1018),
    DiscoveryCategory("animal", "动物", 1024),
    DiscoveryCategory("vlog", "vlog", 1029),
    DiscoveryCategory("painting", "绘画", 1006),
    DiscoveryCategory("ai", "人工智能", 1011),
    DiscoveryCategory("home", "家装房产", 1015),
    DiscoveryCategory("outdoors", "户外潮流", 1016),
    DiscoveryCategory("gym", "健身", 1017),
    DiscoveryCategory("handmake", "手工", 1019),
    DiscoveryCategory("travel", "旅游出行", 1022),
    DiscoveryCategory("rural", "三农", 1023),
    DiscoveryCategory("parenting", "亲子", 1025),
    DiscoveryCategory("health", "健康", 1026),
    DiscoveryCategory("emotion", "情感", 1027),
    DiscoveryCategory("life_joy", "生活兴趣", 1030),
    DiscoveryCategory("life_experience", "生活经验", 1031),
)

enum class PgcKind(val seasonType: Int, val label: String) {
    Bangumi(1, "番剧"),
    Cinema(2, "影视"),
}

data class PgcItem(
    val seasonId: Long,
    val mediaId: Long? = null,
    val title: String,
    val coverUrl: String? = null,
    val indexShow: String? = null,
    val badge: String? = null,
    val score: String? = null,
    val subtitle: String? = null,
    val orderLabel: String? = null,
    val seasonType: Int? = null,
    val epId: Long? = null,
) {
    val occurrenceId: String get() = "ss:$seasonId"
}

data class PgcConditionOption(
    val field: String,
    val label: String,
    val keyword: String = field,
    val sort: String = "0",
)

data class PgcConditionGroup(
    val field: String,
    val label: String,
    val options: List<PgcConditionOption>,
)

data class PgcCondition(
    val orders: List<PgcConditionOption> = emptyList(),
    val groups: List<PgcConditionGroup> = emptyList(),
)

data class PgcIndexQuery(
    val orderField: String = "8",
    val sort: String = "0",
    val params: Map<String, String> = emptyMap(),
)

data class PopularSeriesSummary(
    val number: Int,
    val name: String,
    val subject: String? = null,
)

data class PopularSeriesDetail(
    val number: Int,
    val name: String,
    val subject: String? = null,
    val label: String? = null,
    val reminder: String? = null,
    val items: List<dev.biliglass.data.feed.FeedItem> = emptyList(),
)

data class PgcTimelineEpisode(
    val episodeId: Long,
    val seasonId: Long? = null,
    val title: String,
    val coverUrl: String? = null,
    val squareCoverUrl: String? = null,
    val pubIndex: String? = null,
    val pubTime: String? = null,
    val pubTs: Long? = null,
    val published: Boolean = false,
    val delay: Boolean = false,
    val delayReason: String? = null,
)

data class PgcTimelineDay(
    val date: String,
    val dateTs: Long,
    val dayOfWeek: Int? = null,
    val isToday: Boolean = false,
    val episodes: List<PgcTimelineEpisode> = emptyList(),
)

data class EsportsMatch(
    val id: Long,
    val title: String,
    val stage: String? = null,
    val gameTitle: String? = null,
    val seasonTitle: String? = null,
    val homeName: String,
    val awayName: String,
    val homeScore: Int? = null,
    val awayScore: Int? = null,
    val startTimeSec: Long? = null,
    val endTimeSec: Long? = null,
    val status: Int? = null,
    val liveStatus: Int? = null,
    val liveTitle: String? = null,
    val liveRoomId: Long? = null,
    val aid: Long? = null,
    val bvid: String? = null,
    val playBackUrl: String? = null,
    val collectionUrl: String? = null,
) {
    val occurrenceId: String get() = "match:$id"
}
