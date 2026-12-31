package dev.biliglass.navigation

import android.net.Uri

sealed interface LinkResolution {
    data class Open(val destination: Destination) : LinkResolution
    data class ControlledWeb(val url: String) : LinkResolution
    data class External(val url: String) : LinkResolution
    data class Rejected(val reason: String) : LinkResolution
}

/** Policy applied to unknown bilibili.com paths. */
enum class UnknownLinkPolicy {
    Web,
    Browser,
    ;

    companion object {
        fun fromSetting(raw: String?): UnknownLinkPolicy =
            if (raw?.equals("browser", ignoreCase = true) == true) Browser else Web
    }
}

/**
 * Resolves Bilibili in-app and web links into typed destinations, preserving long IDs without
 * going through floating point. Unknown links go to the controlled web page.
 */
object LinkResolver {
    fun resolve(
        raw: String,
        unknownPolicy: UnknownLinkPolicy = UnknownLinkPolicy.Web,
    ): LinkResolution {
        val trimmed = raw.trim()
        val text = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            !trimmed.contains("://") && trimmed.looksLikeBilibiliAddress() -> "https://$trimmed"
            else -> trimmed
        }
        if (text.isEmpty()) return LinkResolution.Rejected("empty")
        val uri = runCatching { Uri.parse(text) }.getOrNull()
            ?: return LinkResolution.Rejected("malformed")
        val scheme = uri.scheme?.lowercase() ?: return LinkResolution.Rejected("no-scheme")
        val host = uri.host?.lowercase().orEmpty()

        return when (scheme) {
            "bilibili" -> resolveAppUri(uri, host)
            "http", "https" -> resolveWebUri(uri, host, text, unknownPolicy)
            else -> LinkResolution.Rejected("unknown-scheme")
        }
    }

    private fun resolveAppUri(uri: Uri, host: String): LinkResolution {
        val path = uri.pathSegments.filter { it.isNotEmpty() }
        return when (host) {
            "video" -> resolveVideo(path.firstOrNull(), uri) ?: LinkResolution.Rejected("video-id")
            "bangumi" -> resolveBangumi(path, uri)
            "pgc" -> resolvePgc(path, uri)
            "cheese", "classroom" -> resolveClassroom(path, uri)
            "music" -> resolveMusic(path)
            "live" -> parseLong(path.firstOrNull())?.let { LinkResolution.Open(LiveRoom(it)) }
                ?: LinkResolution.Rejected("room-id")
            "space" -> parseLong(path.firstOrNull())?.let { LinkResolution.Open(MemberSpace(it)) }
                ?: LinkResolution.Rejected("mid")
            "search" -> LinkResolution.Open(
                Search(
                    keyword = uri.getQueryParameter("keyword").orEmpty(),
                    type = uri.getQueryParameter("type") ?: uri.getQueryParameter("search_type") ?: "video",
                    order = uri.getQueryParameter("order") ?: "totalrank",
                ),
            )
            "topic" -> LinkResolution.Open(
                TopicDetail(
                    topicId = parseLong(path.firstOrNull()),
                    name = uri.getQueryParameter("name").orEmpty(),
                ),
            )
            "article", "read" -> resolveArticle(path, uri) ?: LinkResolution.Rejected("cvid")
            "readlist", "articlelist" -> parseCollectionId(path, uri)?.let {
                LinkResolution.Open(ArticleCollection(it))
            } ?: LinkResolution.Rejected("collection-id")
            "dynamic", "dynamics", "opus" -> path.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                LinkResolution.Open(DynamicDetail(it, uri.getQueryParameter("type")?.toIntOrNull() ?: 1))
            } ?: LinkResolution.Rejected("dynamic-id")
            "following" -> resolveFollowing(path, uri)
            "album" -> path.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                LinkResolution.Open(DynamicDetail(it, 2))
            } ?: LinkResolution.Rejected("album-id")
            "comment" -> resolveComment(path, uri)
            "message", "messages", "msg" -> LinkResolution.Open(
                MessageCenter(uri.getQueryParameter("tab") ?: "reply"),
            )
            "user_center", "account", "accounts" -> LinkResolution.Open(AccountManagement)
            "settings" -> LinkResolution.Open(Settings)
            "history" -> LinkResolution.Open(History)
            "favorites", "fav" -> LinkResolution.Open(Favorites)
            "main" -> if (path.firstOrNull() == "favorite") LinkResolution.Open(Favorites)
                else LinkResolution.Rejected("main-path")
            "later", "watchlater" -> LinkResolution.Open(Later)
            "downloads", "download" -> LinkResolution.Open(Downloads)
            "rank" -> LinkResolution.Open(Ranking)
            "login" -> LinkResolution.Open(Login)
            "medialist" -> parseMediaId(path)?.let {
                LinkResolution.Open(FavoriteDetail(it))
            } ?: LinkResolution.Rejected("medialist-id")
            "browser", "webview" -> uri.getQueryParameter("url")?.let(::controlledWeb)
                ?: LinkResolution.Rejected("url")
            "m.bilibili.com" -> resolveMobileHost(path, uri)
            "root" -> LinkResolution.Open(HomeRoot)
            else -> LinkResolution.Rejected("unknown-app-host")
        }
    }

    private fun resolveWebUri(
        uri: Uri,
        host: String,
        raw: String,
        unknownPolicy: UnknownLinkPolicy,
    ): LinkResolution {
        if (host == "b23.tv" || host == "bili2233.cn" || host.endsWith(".b23.tv") || host.endsWith(".bili2233.cn")) {
            return LinkResolution.ControlledWeb(raw)
        }
        val bilibiliHost = host == "bilibili.com" || host.endsWith(".bilibili.com") ||
            host == "bilibili.cn" || host.endsWith(".bilibili.cn") ||
            host == "bilibili.tv" || host.endsWith(".bilibili.tv")
        if (!bilibiliHost) return LinkResolution.External(raw)
        val segments = uri.pathSegments.filter { it.isNotEmpty() }
        if (segments.isEmpty() && host in setOf("bilibili.com", "www.bilibili.com", "m.bilibili.com")) {
            return LinkResolution.Open(HomeRoot)
        }
        val content = if (segments.size > 1 && segments.firstOrNull() in setOf("mobile", "h5", "v")) {
            segments.drop(1)
        } else {
            segments
        }
        return when {
            host.startsWith("search.") -> {
                val keyword = uri.getQueryParameter("keyword")
                if (keyword == null) return resolveUnknownWeb(raw, unknownPolicy)
                val type = when (segments.firstOrNull()) {
                    "all", "comprehensive" -> "all"
                    "bangumi", "media", "media_bangumi" -> "bangumi"
                    "cinema", "movie", "media_ft", "film" -> "cinema"
                    "up", "upuser", "bili_user", "user" -> "user"
                    "live", "live_room", "live_user" -> "live"
                    "article", "read" -> "article"
                    else -> "video"
                }
                LinkResolution.Open(
                    Search(
                        keyword = keyword,
                        type = type,
                        order = uri.getQueryParameter("order") ?: "totalrank",
                    ),
                )
            }
            host.startsWith("live.") -> {
                val room = segments.firstOrNull()?.let(::parseLong) ?: parseLong(uri.getQueryParameter("room_id"))
                when {
                    room != null -> LinkResolution.Open(LiveRoom(room))
                    segments.isEmpty() -> LinkResolution.Open(LiveRoot)
                    else -> LinkResolution.Rejected("room-id")
                }
            }
            host.startsWith("t.") -> segments.firstOrNull()
                ?.takeIf { it.isNotBlank() }?.let {
                    LinkResolution.Open(DynamicDetail(it, uri.getQueryParameter("type")?.toIntOrNull() ?: 1))
                } ?: if (segments.isEmpty()) LinkResolution.Open(DynamicsRoot) else LinkResolution.Rejected("dynamic-id")
            host.startsWith("message.") || host == "message.bilibili.com" ->
                LinkResolution.Open(MessageCenter(uri.getQueryParameter("tab") ?: "reply"))
            host == "passport.bilibili.com" && segments.firstOrNull() == "login" ->
                LinkResolution.Open(Login)
            host == "m.bilibili.com" && segments.firstOrNull() == "topic-detail" ->
                resolveMobileHost(segments, uri)
            host.startsWith("music.") -> {
                val musicId = uri.getQueryParameter("music_id")?.takeIf { it.startsWith("MA") }
                if (raw.contains("music-detail", ignoreCase = true) && musicId != null) {
                    LinkResolution.Open(MusicDetail(musicId))
                } else {
                    LinkResolution.ControlledWeb(raw)
                }
            }
            content.firstOrNull() == "video" -> resolveVideo(content.getOrNull(1), uri)
                ?: LinkResolution.Rejected("video-id")
            content.firstOrNull() == "bangumi" && content.getOrNull(1) in setOf("play", "season") ->
                resolveBangumi(content.drop(2), uri).let { resolved ->
                    if (resolved is LinkResolution.Rejected) resolveUnknownWeb(raw, unknownPolicy) else resolved
                }
            content.firstOrNull() == "pgc" -> resolvePgc(content, uri)
            content.firstOrNull() == "cheese" || content.firstOrNull() == "classroom" ->
                resolveClassroom(content, uri)
            content.firstOrNull() in setOf("read", "article") ->
                resolveArticle(content.drop(1), uri) ?: resolveUnknownWeb(raw, unknownPolicy)
            content.firstOrNull()?.lowercase() in COLLECTION_PATHS ||
                content.firstOrNull()?.startsWith("rl", ignoreCase = true) == true ||
                (content.firstOrNull() == "list" && content.getOrNull(1) == "readlist") ->
                parseCollectionId(content, uri)?.let { LinkResolution.Open(ArticleCollection(it)) }
                    ?: resolveUnknownWeb(raw, unknownPolicy)
            content.firstOrNull()?.startsWith("cv", ignoreCase = true) == true ->
                parseCvid(content.firstOrNull())?.let {
                    LinkResolution.Open(ArticleDetail(it))
                } ?: resolveUnknownWeb(raw, unknownPolicy)
            content.firstOrNull() == "playlist" -> {
                val bvid = uri.getQueryParameter("bvid")?.takeIf { it.isNotBlank() }
                    ?: BvInText.find(content.lastOrNull().orEmpty())?.value
                if (bvid != null) {
                    LinkResolution.Open(VideoDetail(bvid = bvid))
                } else {
                    resolveUnknownWeb(raw, unknownPolicy)
                }
            }
            content.firstOrNull() == "dynamic" || content.firstOrNull() == "dynamics" -> {
                content.getOrNull(1)?.takeIf { it.isNotBlank() }?.let {
                    LinkResolution.Open(DynamicDetail(it, uri.getQueryParameter("type")?.toIntOrNull() ?: 1))
                } ?: resolveUnknownWeb(raw, unknownPolicy)
            }
            content.firstOrNull() == "following" -> resolveFollowing(content, uri)
            segments.firstOrNull() == "h5" && segments.getOrNull(1) == "comment" -> {
                val oid = parseLong(uri.getQueryParameter("oid"))
                val root = parseLong(uri.getQueryParameter("root"))
                val pageType = uri.getQueryParameter("pageType")?.toIntOrNull() ?: 1
                val secondary = parseLong(uri.getQueryParameter("comment_secondary_id"))
                when {
                    oid == null -> LinkResolution.Rejected("comment-oid")
                    pageType in setOf(11, 12, 17) -> LinkResolution.Open(DynamicDetail(oid.toString(), 1))
                    else -> LinkResolution.Open(
                        VideoDetail(
                            aid = oid,
                            commentRootRpid = root,
                            commentDialogRpid = secondary,
                        ),
                    )
                }
            }
            content.firstOrNull() == "album" -> content.getOrNull(1)
                ?.takeIf { it.isNotBlank() }?.let { LinkResolution.Open(DynamicDetail(it, 2)) }
                ?: LinkResolution.Rejected("album-id")
            (segments.firstOrNull() == "v" && segments.getOrNull(1) == "topic") ||
                (content.firstOrNull() == "topic" && content.getOrNull(1) == "detail") -> {
                val topicId = parseLong(content.getOrNull(2)) ?: parseLong(content.getOrNull(1))
                    ?: parseLong(uri.getQueryParameter("topic_id"))
                LinkResolution.Open(TopicDetail(topicId, uri.getQueryParameter("name").orEmpty()))
            }
            content.firstOrNull() == "opus" -> content.getOrNull(1)
                ?.takeIf { it.isNotBlank() }?.let {
                    LinkResolution.Open(DynamicDetail(it, uri.getQueryParameter("type")?.toIntOrNull() ?: 1))
                } ?: LinkResolution.Rejected("dynamic-id")
            content.firstOrNull() == "medialist" -> {
                val mediaId = content.firstNotNullOfOrNull { segment ->
                    if (segment.startsWith("ml", ignoreCase = true)) parseLong(segment.drop(2)) else null
                } ?: parseLong(uri.getQueryParameter("media_id"))
                mediaId?.let { LinkResolution.Open(FavoriteDetail(it)) }
                    ?: resolveUnknownWeb(raw, unknownPolicy)
            }
            content.firstOrNull() == "live" -> parseLong(content.getOrNull(1))?.let { LinkResolution.Open(LiveRoom(it)) }
                ?: resolveUnknownWeb(raw, unknownPolicy)
            content.firstOrNull() == "space" || host.startsWith("space.") -> {
                val followMid = if (segments.firstOrNull() == "h5" && segments.getOrNull(1) == "follow") {
                    parseLong(uri.getQueryParameter("mid"))
                } else {
                    null
                }
                val mid = followMid ?: if (host.startsWith("space.")) {
                    parseLong(segments.firstOrNull())
                } else {
                    parseLong(content.getOrNull(1))
                }
                val tab = if (host.startsWith("space.")) {
                    segments.getOrNull(1)?.takeIf { it in SPACE_TABS } ?: "home"
                } else {
                    content.getOrNull(2)?.takeIf { it in SPACE_TABS } ?: "home"
                }
                mid?.let { LinkResolution.Open(MemberSpace(it, tab)) } ?: resolveUnknownWeb(raw, unknownPolicy)
            }
            content.firstOrNull() == "note" || content.firstOrNull() == "note-app" ||
                (segments.firstOrNull() == "h5" && segments.getOrNull(1) == "note-app") -> {
                parseArticleId(null, uri)?.let { LinkResolution.Open(ArticleDetail(it)) }
                    ?: resolveUnknownWeb(raw, unknownPolicy)
            }
            content.firstOrNull() == "search" ->
                LinkResolution.Open(
                    Search(
                        keyword = uri.getQueryParameter("keyword").orEmpty(),
                        type = uri.getQueryParameter("type") ?: "video",
                        order = uri.getQueryParameter("order") ?: "totalrank",
                    ),
                )
            else -> when (unknownPolicy) {
                UnknownLinkPolicy.Browser -> LinkResolution.External(raw)
                UnknownLinkPolicy.Web -> LinkResolution.ControlledWeb(raw)
            }
        }
    }

    private fun resolveArticle(path: List<String>, uri: Uri): LinkResolution.Open? {
        val parts = path.dropWhile { it.equals("mobile", ignoreCase = true) }
        val first = parts.firstOrNull()?.lowercase()
        if (first in COLLECTION_PATHS || first?.startsWith("rl") == true) {
            return parseCollectionId(parts, uri)?.let { LinkResolution.Open(ArticleCollection(it)) }
        }
        return parseArticleId(first, uri)?.let { LinkResolution.Open(ArticleDetail(it)) }
    }

    private fun resolveVideo(id: String?, uri: Uri): LinkResolution? {
        if (id.isNullOrEmpty()) return null
        val lower = id.lowercase()
        val bvid = if (lower.startsWith("bv")) id else null
        val aid = if (lower.startsWith("av")) parseLong(id.substring(2)) else parseLong(id)
        if (bvid == null && aid == null) return null
        if (bvid != null || aid != null) {
            val page = parseInt(uri.getQueryParameter("p") ?: uri.getQueryParameter("page")) ?: 1
            val startMs = parseStart(uri)
            return LinkResolution.Open(
                VideoDetail(
                    bvid = bvid,
                    aid = aid,
                    cid = parseLong(uri.getQueryParameter("cid")),
                    page = page,
                    startMs = startMs,
                    commentRootRpid = parseLong(uri.getQueryParameter("comment_root_id")),
                    commentDialogRpid = parseLong(uri.getQueryParameter("comment_secondary_id")),
                ),
            )
        }
        return null
    }

    private fun resolveBangumi(segments: List<String>, uri: Uri): LinkResolution {
        fun prefixed(prefix: String): Long? {
            val index = segments.indexOf(prefix)
            if (index >= 0) return parseLong(segments.getOrNull(index + 1))
            return segments.firstOrNull { it.startsWith(prefix) && it.length > prefix.length }
                ?.substring(prefix.length)
                ?.let(::parseLong)
        }
        val seasonIndex = segments.indexOf("season")
        val epId = prefixed("ep") ?: parseLong(uri.getQueryParameter("ep_id"))
        val seasonId = prefixed("ss")
            ?: seasonIndex.takeIf { it >= 0 }?.let { parseLong(segments.getOrNull(it + 1)) }
            ?: parseLong(uri.getQueryParameter("season_id"))
        if (epId == null && seasonId == null) return LinkResolution.Rejected("bangumi-id")
        return LinkResolution.Open(BangumiDetail(epId, seasonId))
    }

    private fun resolvePgc(segments: List<String>, uri: Uri): LinkResolution {
        val epIndex = segments.indexOf("ep")
        val epId = if (epIndex >= 0) parseLong(segments.getOrNull(epIndex + 1)) else null
        val season = segments.firstOrNull { it.startsWith("ss", ignoreCase = true) }
            ?.drop(2)?.let(::parseLong)
        val seasonId = parseLong(uri.getQueryParameter("season_id"))
            ?: season
            ?: if (epId == null) segments.lastOrNull()?.let(::parseLong) else null
        val resolvedEp = epId ?: parseLong(uri.getQueryParameter("ep_id"))
        if (resolvedEp == null && seasonId == null) return LinkResolution.Rejected("pgc-id")
        return LinkResolution.Open(BangumiDetail(epId = resolvedEp, seasonId = seasonId))
    }

    private fun resolveFollowing(segments: List<String>, uri: Uri): LinkResolution {
        val detailIndex = segments.indexOf("detail")
        val detail = segments.getOrNull(detailIndex + 1)?.takeIf { detailIndex >= 0 }
            ?: return LinkResolution.Rejected("following-path")
        if (detail.startsWith("cv", ignoreCase = true)) {
            parseCvid(detail)?.let { return LinkResolution.Open(ArticleDetail(it)) }
        }
        return LinkResolution.Open(DynamicDetail(detail, uri.getQueryParameter("type")?.toIntOrNull() ?: 1))
    }

    private fun resolveComment(segments: List<String>, uri: Uri): LinkResolution {
        if (segments.firstOrNull() !in setOf("detail", "msg_fold")) {
            return LinkResolution.Rejected("comment-path")
        }
        val type = segments.getOrNull(1)?.toIntOrNull()
            ?: return LinkResolution.Rejected("comment-type")
        val oid = parseLong(segments.getOrNull(2)) ?: return LinkResolution.Rejected("comment-oid")
        val root = parseLong(segments.getOrNull(3))
        val anchor = parseLong(uri.getQueryParameter("anchor") ?: uri.getQueryParameter("comment_secondary_id"))
        return when (type) {
            1 -> LinkResolution.Open(
                VideoDetail(
                    aid = oid,
                    commentRootRpid = root,
                    commentDialogRpid = anchor,
                ),
            )
            11, 12, 17 -> {
                val enter = uri.getQueryParameter("enterUri")
                val dynId = if (type == 17) {
                    oid.toString()
                } else {
                    enter?.let { Regex("/(\\d+)").find(it)?.groupValues?.getOrNull(1) }
                } ?: return LinkResolution.Rejected("comment-dynamic")
                LinkResolution.Open(DynamicDetail(dynId, 1))
            }
            else -> LinkResolution.Rejected("comment-business")
        }
    }

    private fun resolveMobileHost(segments: List<String>, uri: Uri): LinkResolution =
        if (segments.firstOrNull() == "topic-detail") {
            val topicId = parseLong(uri.getQueryParameter("topic_id"))
            if (topicId != null) LinkResolution.Open(TopicDetail(topicId, uri.getQueryParameter("name").orEmpty()))
            else LinkResolution.Rejected("topic-id")
        } else {
            LinkResolution.Rejected("mobile-path")
        }

    private fun resolveClassroom(segments: List<String>, uri: Uri): LinkResolution {
        val episode = segments.firstOrNull { it.startsWith("ep", ignoreCase = true) }
            ?.let { it.drop(2) }?.let(::parseLong)
            ?: parseLong(uri.getQueryParameter("ep_id"))
        val season = segments.firstOrNull { it.startsWith("ss", ignoreCase = true) }
            ?.removePrefix("ss")?.removePrefix("SS")?.let(::parseLong)
            ?: parseLong(uri.getQueryParameter("season_id"))
            ?: if (episode == null) segments.firstNotNullOfOrNull(::parseLong) else null
        if (season == null && episode == null) return LinkResolution.Rejected("classroom-id")
        return LinkResolution.Open(ClassroomDetail(seasonId = season ?: 0L, epId = episode))
    }

    private fun resolveMusic(segments: List<String>): LinkResolution {
        if (segments.firstOrNull()?.equals("playlist", ignoreCase = true) == true) {
            return if (parseLong(segments.getOrNull(1)) != null) {
                LinkResolution.Open(Favorites)
            } else {
                LinkResolution.Rejected("playlist-id")
            }
        }
        val id = segments.firstOrNull { it.startsWith("au", ignoreCase = true) }
            ?: segments.lastOrNull()
        return id?.takeIf { it.isNotBlank() && it != "music-detail" && it != "detail" }
            ?.let { LinkResolution.Open(MusicDetail(it)) }
            ?: LinkResolution.Rejected("music-id")
    }

    private fun parseStart(uri: Uri): Long? {
        val progress = parseLong(uri.getQueryParameter("start_progress"))
        if (progress != null) return progress
        val dmProgress = parseLong(uri.getQueryParameter("dm_progress"))
        if (dmProgress != null) return (dmProgress - 3_000L).coerceAtLeast(0L)
        val t = uri.getQueryParameter("t") ?: return null
        if (t.contains(":")) {
            val parts = t.split(":")
            var total = 0L
            for (part in parts) {
                val n = part.toLongOrNull() ?: return null
                total = total * 60 + n
            }
            return total * 1000
        }
        return t.toDoubleOrNull()?.let { (it * 1000).toLong() }
    }

    private fun parseLong(text: String?): Long? = text?.trim()?.toLongOrNull()?.takeIf { it > 0 }
    private fun parseInt(text: String?): Int? = text?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    private fun parseCvid(text: String?): Long? {
        val raw = text?.trim()?.lowercase() ?: return null
        return parseLong(raw.removePrefix("cv"))
    }

    private fun parseArticleId(pathValue: String?, uri: Uri): Long? {
        parseCvid(pathValue)?.let { return it }
        return ARTICLE_ID_QUERY_KEYS.firstNotNullOfOrNull { key ->
            parseCvid(uri.getQueryParameter(key))
        }
    }

    private fun parseCollectionId(segments: List<String>, uri: Uri): Long? {
        segments.firstNotNullOfOrNull { segment ->
            when {
                segment.startsWith("rl", ignoreCase = true) -> parseLong(segment.drop(2))
                segment.all(Char::isDigit) -> parseLong(segment)
                else -> null
            }
        }?.let { return it }
        return COLLECTION_ID_QUERY_KEYS.firstNotNullOfOrNull { key ->
            parseLong(uri.getQueryParameter(key))
        }
    }

    private fun parseMediaId(segments: List<String>): Long? =
        segments.firstNotNullOfOrNull { segment ->
            val raw = if (segment.startsWith("ml", ignoreCase = true)) segment.drop(2) else segment
            parseLong(raw)
        }

    private fun controlledWeb(raw: String): LinkResolution {
        val uri = runCatching { Uri.parse(raw.trim()) }.getOrNull() ?: return LinkResolution.Rejected("url")
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return LinkResolution.Rejected("url")
        return LinkResolution.ControlledWeb(raw.trim())
    }

    private fun resolveUnknownWeb(raw: String, policy: UnknownLinkPolicy): LinkResolution = when (policy) {
        UnknownLinkPolicy.Browser -> LinkResolution.External(raw)
        UnknownLinkPolicy.Web -> LinkResolution.ControlledWeb(raw)
    }

    private fun String.looksLikeBilibiliAddress(): Boolean {
        if (isBlank() || any(Char::isWhitespace)) return false
        val host = substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
        return host == "b23.tv" || host == "bili2233.cn" || host == "bilibili.com" ||
            host == "bilibili.cn" || host == "bilibili.tv" ||
            host.endsWith(".bilibili.com") || host.endsWith(".bilibili.cn") ||
            host.endsWith(".bilibili.tv") || host.endsWith(".b23.tv") ||
            host.endsWith(".bili2233.cn")
    }

    private val SPACE_TABS = setOf("home", "video", "dynamics", "article", "favorite", "bangumi", "audio", "list")
    private val COLLECTION_PATHS = setOf("readlist", "mobile-readlist", "articlelist")
    private val ARTICLE_ID_QUERY_KEYS = listOf("cvid", "cvid_id", "article_id", "id", "oid")
    private val COLLECTION_ID_QUERY_KEYS = listOf("list_id", "rl_id", "id")
    private val BvInText = Regex("BV1[0-9A-Za-z]{9}", RegexOption.IGNORE_CASE)
}

/** Consumes each distinct intent link once, so re-delivery does not push a duplicate page. */
class LinkGate {
    private var last: String? = null

    fun shouldHandle(data: String?): Boolean {
        if (data.isNullOrBlank()) return false
        if (data == last) return false
        last = data
        return true
    }

    /** Clears the last consumed link so a later intentional re-open of the same URL works. */
    fun reset() {
        last = null
    }
}

fun LinkResolution.destinationOrNull(): Destination? = when (this) {
    is LinkResolution.Open -> destination
    is LinkResolution.ControlledWeb -> Web(url)
    else -> null
}
