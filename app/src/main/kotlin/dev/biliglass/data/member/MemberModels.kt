package dev.biliglass.data.member

import dev.biliglass.data.dynamics.DynamicItem

data class MemberCard(
    val mid: Long,
    val name: String,
    val face: String? = null,
    val sign: String = "",
    val fans: Long = 0L,
    val following: Long = 0L,
    val archiveCount: Long = 0L,
    val level: Int = 0,
    val officialText: String? = null,
    val vipLabel: String? = null,
    val isFollowed: Boolean = false,
    val isFollowedBy: Boolean = false,
    val isBlocked: Boolean = false,
    val isSpecialFollowed: Boolean = false,
    val relationAttribute: Int = 0,
)

data class MemberSpaceData(
    val card: MemberCard,
)

enum class MemberSpaceTab(val id: String, val label: String) {
    Home("home", "主页"),
    Videos("video", "视频"),
    Dynamics("dynamic", "动态"),
    Opus("opus", "图文"),
    Articles("article", "专栏"),
    Audio("audio", "音频"),
    Comic("comic", "漫画"),
    Cheese("cheese", "课堂"),
    Favorites("favorite", "收藏"),
    Bangumi("bangumi", "追番"),
    Likes("likes", "喜欢"),
    Coins("coins", "投币"),
    Shop("shop", "店铺"),
    Charging("charging", "充电榜"),
    Guards("guards", "大航海"),
    Medals("medals", "粉丝勋章"),
    ;

    companion object {
        fun fromId(id: String?): MemberSpaceTab {
            val normalized = id?.trim()?.lowercase().orEmpty()
            entries.firstOrNull { it.id == normalized }?.let { return it }
            return when (normalized) {
                "dynamics" -> Dynamics
                "opus", "opuslist" -> Opus
                "articles" -> Articles
                "audio", "music" -> Audio
                "comic" -> Comic
                "cheese", "classroom" -> Cheese
                "favorites", "fav" -> Favorites
                "bangumis", "anime" -> Bangumi
                "like", "likes" -> Likes
                "coin", "coins" -> Coins
                "shop" -> Shop
                "charging", "upower" -> Charging
                "guards", "guard" -> Guards
                "medals", "medal" -> Medals
                "videos" -> Videos
                else -> Home
            }
        }
    }
}

data class MemberVideoItem(
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val title: String = "",
    val cover: String? = null,
    val durationText: String = "",
    val author: String? = null,
    val playCount: Long = 0L,
    val danmuCount: Long = 0L,
    val publishedText: String? = null,
)

data class MemberArticleItem(
    val cvid: Long,
    val title: String,
    val cover: String? = null,
    val summary: String = "",
    val publishTimeText: String? = null,
    val readCount: Long = 0L,
)

data class MemberFavoriteFolder(
    val mediaId: Long,
    val fid: Long? = null,
    val title: String,
    val cover: String? = null,
    val count: Long = 0L,
    val isPublic: Boolean = true,
    val intro: String = "",
    val ownerName: String? = null,
    val ownerMid: Long? = null,
    val favState: Boolean = false,
)

data class MemberFavoriteResource(
    val id: Long,
    val type: Int = 0,
    val title: String,
    val cover: String? = null,
    val durationText: String? = null,
    val author: String? = null,
    val bvid: String? = null,
    val aid: Long? = null,
    val seasonId: Long? = null,
)

data class MemberFavoriteResourcePage(
    val items: List<MemberFavoriteResource>,
    val page: Int,
    val hasMore: Boolean,
    val total: Long? = null,
    val folder: MemberFavoriteFolder? = null,
)

data class MemberBangumiItem(
    val seasonId: Long,
    val title: String,
    val cover: String? = null,
    val url: String? = null,
    val statusText: String? = null,
    val progressText: String? = null,
)

data class MemberVideoPage(
    val items: List<MemberVideoItem>,
    val page: Int,
    val hasMore: Boolean,
)

data class MemberArticlePage(
    val items: List<MemberArticleItem>,
    val page: Int,
    val hasMore: Boolean,
)

data class MemberFavoritePage(
    val items: List<MemberFavoriteFolder>,
    val page: Int,
    val hasMore: Boolean,
)

data class MemberBangumiPage(
    val items: List<MemberBangumiItem>,
    val page: Int,
    val hasMore: Boolean,
)

data class RelationUser(
    val mid: Long,
    val name: String,
    val face: String? = null,
    val sign: String = "",
    val attribute: Int = 0,
    val isFollowing: Boolean = false,
    val isFollowedBy: Boolean = false,
    val isSpecialFollowed: Boolean = false,
)

data class RelationPage(
    val items: List<RelationUser>,
    val page: Int,
    val hasMore: Boolean,
    val total: Long? = null,
)

data class FollowGroup(
    val tagId: Long,
    val name: String,
    val count: Int = 0,
)

enum class RelationListKind(val id: String, val label: String) {
    Following("following", "关注"),
    Fans("fans", "粉丝"),
    Blacklist("blacklist", "黑名单"),
    Common("common", "共同关注"),
    ;

    companion object {
        fun fromId(id: String?): RelationListKind = entries.firstOrNull { it.id == id } ?: Following
    }
}

data class UserProfile(
    val mid: Long = 0L,
    val name: String = "",
    val sign: String = "",
    val sex: Int = 0,
    val birthday: String = "",
    val face: String? = null,
    val coins: Int = 0,
    val level: Int = 0,
    val officialText: String? = null,
) {
    fun sexLabel(): String = when (sex) {
        1 -> "男"
        2 -> "女"
        else -> "保密"
    }
}

enum class ProfileField(val apiPath: String, val formKey: String, val label: String) {
    Nickname("uname", "uname", "昵称"),
    Sign("sign", "user_sign", "个性签名"),
    Sex("sex", "sex", "性别"),
    Birthday("birthday", "birthday", "生日"),
}

data class PrivacySettingItem(
    val key: String,
    val name: String,
    val value: Int,
    val isReverse: Boolean = false,
    val group: Int = 1,
) {
    val enabled: Boolean get() = if (isReverse) value == 0 else value == 1
}

data class SpacePrivacySettings(
    val items: List<PrivacySettingItem>,
)

data class MemberDynamicsPage(
    val items: List<DynamicItem>,
    val nextOffset: String? = null,
    val hasMore: Boolean = false,
)

data class MemberContentItem(
    val id: String,
    val title: String,
    val cover: String? = null,
    val subtitle: String? = null,
    val url: String? = null,
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val seasonId: Long? = null,
    val mid: Long? = null,
    val medalId: Long? = null,
    val wearing: Boolean? = null,
)

data class MemberContentPage(
    val items: List<MemberContentItem>,
    val page: Int,
    val hasMore: Boolean,
    val nextOffset: String? = null,
)
