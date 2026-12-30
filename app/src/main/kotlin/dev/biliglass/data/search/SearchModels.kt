package dev.biliglass.data.search

enum class SearchContentType(val wire: String, val label: String) {
    All("all", "综合"),
    Video("video", "视频"),
    Bangumi("media_bangumi", "番剧"),
    Cinema("media_ft", "影视"),
    User("bili_user", "UP主"),
    Live("live_room", "直播"),
    Article("article", "专栏"),
    ;

    companion object {
        fun fromWire(raw: String?): SearchContentType {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return when (normalized) {
                "all", "综合" -> All
                "video", "视频" -> Video
                "media_bangumi", "bangumi", "anime", "番剧" -> Bangumi
                "media_ft", "cinema", "movie", "film", "影视" -> Cinema
                "bili_user", "user", "up", "upuser", "用户" -> User
                "live_room", "live", "直播间", "直播" -> Live
                "article", "read", "专栏" -> Article
                else -> Video
            }
        }
    }
}

enum class SearchOrder(val wire: String, val label: String) {
    Default("totalrank", "综合排序"),
    Click("click", "最多播放"),
    Pubdate("pubdate", "最新发布"),
    Danmaku("dm", "最多弹幕"),
    Stow("stow", "最多收藏"),
    Attention("attention", "最多喜欢"),
    Scores("scores", "最多评论"),
    ;

    companion object {
        val videoOrder: List<SearchOrder> = listOf(Default, Click, Pubdate, Danmaku, Stow, Scores)
        val articleOrder: List<SearchOrder> = listOf(Default, Pubdate, Click, Attention, Scores)
    }
}

enum class SearchDuration(val value: Int?, val label: String) {
    All(null, "全部时长"),
    Under10(1, "10 分钟以内"),
    TenTo30(2, "10-30 分钟"),
    ThirtyTo60(3, "30-60 分钟"),
    Over60(4, "60 分钟以上"),
}

enum class SearchZone(val tids: Int?, val label: String) {
    All(null, "全部分区"),
    Animation(1, "动画"),
    Bangumi(13, "番剧"),
    Guochuang(167, "国创"),
    Music(3, "音乐"),
    Dance(129, "舞蹈"),
    Game(4, "游戏"),
    Knowledge(36, "知识"),
    Tech(188, "科技"),
    Sports(234, "运动"),
    Car(223, "汽车"),
    Life(160, "生活"),
    Food(221, "美食"),
    Animal(217, "动物"),
    Kichiku(119, "鬼畜"),
    Fashion(115, "时尚"),
    Info(202, "资讯"),
    Entertainment(5, "娱乐"),
    Cinephile(181, "影视"),
    Documentary(177, "记录"),
    Movie(23, "电影"),
    TV(11, "电视"),
}

enum class SearchPubTime(val days: Int?, val label: String) {
    All(null, "不限时间"),
    Day(1, "一天内"),
    Week(7, "一周内"),
    Month(30, "一月内"),
    HalfYear(182, "半年内"),
}

enum class SearchUserOrder(val wire: String, val sort: String?, val label: String) {
    Default("", null, "默认排序"),
    FansDesc("fans", "0", "粉丝最多"),
    FansAsc("fans", "1", "粉丝最少"),
    LevelDesc("level", "0", "等级最高"),
    LevelAsc("level", "1", "等级最低"),
}

enum class SearchUserType(val value: Int, val label: String) {
    All(0, "全部用户"),
    Up(1, "UP 主"),
    Normal(2, "普通用户"),
    Verified(3, "认证用户"),
}

enum class SearchArticleZone(val categoryId: Int, val label: String) {
    All(0, "全部分区"),
    Game(1, "游戏"),
    Animation(2, "动画"),
    Life(3, "生活"),
    Novel(16, "轻小说"),
    Tech(17, "科技"),
    Cinephile(28, "影视"),
    Interest(29, "兴趣"),
    Note(41, "笔记"),
}

data class SearchQuery(
    val keyword: String,
    val type: SearchContentType = SearchContentType.Video,
    val order: SearchOrder = SearchOrder.Default,
    val duration: SearchDuration = SearchDuration.All,
    val zone: SearchZone = SearchZone.All,
    val pubTime: SearchPubTime = SearchPubTime.All,
    val userOrder: SearchUserOrder = SearchUserOrder.Default,
    val userType: SearchUserType = SearchUserType.All,
    val articleZone: SearchArticleZone = SearchArticleZone.All,
)

val SearchQuery.hasVideoFilters: Boolean
    get() = order != SearchOrder.Default ||
        duration != SearchDuration.All ||
        zone != SearchZone.All ||
        pubTime != SearchPubTime.All

/** PiliPlus `SearchAllController` switches the aggregate request to concrete video when filtered. */
val SearchQuery.effectiveType: SearchContentType
    get() = if (type == SearchContentType.All && hasVideoFilters) SearchContentType.Video else type

data class SearchCardDto(
    val type: SearchContentType,
    val id: String,
    val title: String,
    val coverUrl: String? = null,
    val ownerName: String? = null,
    val ownerMid: Long? = null,
    val ownerAvatarUrl: String? = null,
    val durationSec: Int? = null,
    val playCount: Long = 0L,
    val danmakuCount: Int = 0,
    val likeCount: Long? = null,
    val pubdateSec: Long? = null,
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val seasonId: Long? = null,
    val mediaId: Long? = null,
    val epId: Long? = null,
    val roomId: Long? = null,
    val cvid: Long? = null,
    val subtitle: String? = null,
    val badge: String? = null,
    val deleteKey: String? = null,
)

data class SearchCardPage(
    val page: Int,
    val numPages: Int,
    val numResults: Int,
    val items: List<SearchCardDto>,
    val hasMore: Boolean = page < numPages,
)

enum class SearchScope(val label: String) {
    Favorites("收藏夹"),
    History("历史"),
    Later("稍后看"),
    Follow("关注"),
}
