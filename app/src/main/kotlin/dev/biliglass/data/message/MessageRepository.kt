package dev.biliglass.data.message

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.dynamics.mapData
import dev.biliglass.data.member.MemberRepository
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.BiliEndpoints
import dev.biliglass.data.settings.arr
import dev.biliglass.data.settings.bool
import dev.biliglass.data.settings.csrfMissingRejection
import dev.biliglass.data.settings.csrfOrNull
import dev.biliglass.data.settings.int
import dev.biliglass.data.settings.long
import dev.biliglass.data.settings.loginRequiredRejection
import dev.biliglass.data.settings.missingLoginFailure
import dev.biliglass.data.settings.obj
import dev.biliglass.data.settings.objects
import dev.biliglass.data.settings.str
import dev.biliglass.data.settings.strings
import dev.biliglass.data.settings.uploadMultipart
import dev.biliglass.data.settings.writeGet
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.OffsetDateTime
import java.util.UUID

private const val WEB_LOCATION_MSG = "333.40164"
private const val WEB_LOCATION_IM = "333.1296"

private val messageJson = Json { ignoreUnknownKeys = true }

class MessageRepository(
    private val httpClients: HttpClients,
    private val api: ApiClient = ApiClient(httpClients),
    private val endpoints: BiliEndpoints = BiliEndpoints.Default,
    private val wbi: WbiSigner = WbiSigner(httpClients, navUrl = endpoints.api("/x/web-interface/nav")),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val uuid: () -> String = { UUID.randomUUID().toString() },
) : MessageGateway {
    private val memberRepository by lazy { MemberRepository(api, httpClients, endpoints) }

    private fun mainSnapshot() = httpClients.router.snapshot(AccountRole.Main)

    override suspend fun loadUnread(): ApiResult<MessageUnread> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return missingLoginFailure("登录后查看消息")
        val feed = api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.api("/x/msgfeed/unread"),
            query = mapOf("build" to "0", "mobi_app" to "web", "web_location" to WEB_LOCATION_IM),
            queryKey = "message-unread-feed",
        )
        val whisper = api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.vc("/session_svr/v1/session_svr/single_unread"),
            query = mapOf("build" to "0", "mobi_app" to "web", "unread_type" to "0", "web_location" to WEB_LOCATION_IM),
            queryKey = "message-unread-whisper",
        )
        // One failed endpoint must not publish zeroes for the other; keep the previous badge.
        if (feed is ApiResult.Failure) return feed
        if (whisper is ApiResult.Failure) return whisper
        val feedData = (feed as? ApiResult.Success)?.value?.data as? JsonObject
        val whisperData = (whisper as? ApiResult.Success)?.value?.data as? JsonObject
        return ApiResult.Success(
            MessageUnread(
                reply = feedData?.int("reply")?.coerceAtLeast(0) ?: 0,
                mention = feedData?.int("at")?.coerceAtLeast(0) ?: 0,
                like = feedData?.int("like")?.coerceAtLeast(0) ?: 0,
                system = (feedData?.int("sys_msg") ?: feedData?.int("system"))?.coerceAtLeast(0) ?: 0,
                whispers = whisperData?.whisperUnread() ?: 0,
            ),
        )
    }

    suspend fun loadNotifications(
        kind: MessageNoticeKind,
        cursor: MessageCursor? = null,
        pageSize: Int = 20,
    ): ApiResult<NotificationPage> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return missingLoginFailure("登录后查看消息通知")
        return when (kind) {
            MessageNoticeKind.Reply -> loadFeedNotifications(kind, cursor)
            MessageNoticeKind.Mention -> loadFeedNotifications(kind, cursor)
            MessageNoticeKind.Like -> loadLikeNotifications(cursor)
            MessageNoticeKind.System -> loadSystemNotifications(cursor, pageSize)
        }
    }

    private suspend fun loadFeedNotifications(
        kind: MessageNoticeKind,
        cursor: MessageCursor?,
    ): ApiResult<NotificationPage> {
        val path = if (kind == MessageNoticeKind.Mention) "/x/msgfeed/at" else "/x/msgfeed/reply"
        val timeKey = if (kind == MessageNoticeKind.Mention) "at_time" else "reply_time"
        val query = linkedMapOf(
            "platform" to "web",
            "mobi_app" to "web",
            "build" to "0",
            "web_location" to WEB_LOCATION_MSG,
        )
        cursor?.id?.let { query["id"] = it.toString() }
        cursor?.time?.let { query[timeKey] = it.toString() }
        return when (
            val result = api.getEnvelope(
                role = AccountRole.Main,
                path = endpoints.api(path),
                query = query,
                queryKey = "message-feed:${kind.id}:${cursor?.id}:${cursor?.time}",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                    ?: return protocolFailure("消息列表响应缺少数据", "message-feed-data")
                val cursorObj = data.obj("cursor")
                val lastViewAt = data.long("last_view_at")
                val items = data.objects("items").mapNotNull { raw ->
                    parseFeedItem(raw, kind, lastViewAt)
                }
                ApiResult.Success(
                    NotificationPage(
                        items = items,
                        cursor = MessageCursor(
                            id = cursorObj?.long("id"),
                            time = cursorObj?.long("time"),
                            isEnd = cursorObj?.bool("is_end") ?: items.isEmpty(),
                        ),
                        hasMore = cursorObj?.bool("is_end") == false && items.isNotEmpty(),
                        lastViewAt = lastViewAt,
                    ),
                )
            }
        }
    }

    private fun parseFeedItem(
        raw: JsonObject,
        kind: MessageNoticeKind,
        lastViewAt: Long?,
    ): MessageNotification? {
        val id = raw.long("id") ?: return null
        val user = raw.obj("user")
        val item = raw.obj("item")
        val name = user?.str("nickname") ?: user?.str("name") ?: "用户"
        val content = when (kind) {
            MessageNoticeKind.Reply -> item?.str("source_content")
                ?: item?.str("target_reply_content")
                ?: item?.str("root_reply_content")
                ?: "回复了你的评论"
            MessageNoticeKind.Mention -> item?.str("source_content") ?: "在内容中提到了你"
            else -> item?.str("title") ?: "赞了你的内容"
        }.trim().ifEmpty { if (kind == MessageNoticeKind.Reply) "回复了你的评论" else "提到了你" }
        val timeSeconds = raw.long("reply_time") ?: raw.long("at_time") ?: raw.long("like_time")
        val business = item?.str("business")
        val businessId = item?.long("business_id") ?: item?.long("subject_id")
        val nativeUri = item?.str("native_uri")
        val commentRoute = parseCommentRoute(nativeUri)
        val image = item?.str("image") ?: user?.str("avatar")
        val unread = isUnreadAt(timeSeconds, lastViewAt)
        return MessageNotification(
            id = id,
            kind = kind,
            title = when (kind) {
                MessageNoticeKind.Reply -> "$name 回复了你"
                MessageNoticeKind.Mention -> "$name @了你"
                else -> "$name 赞了你"
            },
            content = content,
            timeText = null,
            timeMillis = timeSeconds?.times(1000L),
            avatar = user?.str("avatar"),
            userMid = user?.long("mid"),
            targetUri = nativeUri,
            targetKind = business,
            targetId = businessId?.toString(),
            imageUrl = image,
            isUnread = unread,
            commentType = commentRoute?.type,
            commentOid = commentRoute?.oid,
            commentRootRpid = commentRoute?.rootRpid,
            commentDialogRpid = commentRoute?.dialogRpid,
        )
    }

    private data class CommentRoute(
        val type: Int,
        val oid: Long,
        val rootRpid: Long,
        val dialogRpid: Long?,
    )

    private fun parseCommentRoute(uri: String?): CommentRoute? {
        val raw = uri?.trim().orEmpty()
        if (raw.isBlank()) return null
        val match = Regex("bilibili://comment/detail/(\\d+)/(\\d+)/(\\d+)").find(raw) ?: return null
        val type = match.groupValues[1].toIntOrNull() ?: return null
        val oid = match.groupValues[2].toLongOrNull() ?: return null
        val root = match.groupValues[3].toLongOrNull() ?: return null
        val anchor = Regex("[?&](?:anchor|rpid|dialog)=(\\d+)").find(raw)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val target = anchor?.takeIf { it > 0L && it != root }
        return CommentRoute(type = type, oid = oid, rootRpid = root, dialogRpid = target)
    }

    private suspend fun loadLikeNotifications(cursor: MessageCursor?): ApiResult<NotificationPage> {
        val query = linkedMapOf(
            "platform" to "web",
            "mobi_app" to "web",
            "build" to "0",
            "web_location" to WEB_LOCATION_MSG,
        )
        cursor?.id?.let { query["id"] = it.toString() }
        cursor?.time?.let { query["like_time"] = it.toString() }
        return when (
            val result = api.getEnvelope(
                role = AccountRole.Main,
                path = endpoints.api("/x/msgfeed/like"),
                query = query,
                queryKey = "message-feed:like:${cursor?.id}:${cursor?.time}",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                    ?: return protocolFailure("点赞消息响应缺少数据", "message-like-data")
                val latestObj = data.obj("latest")
                val totalObj = data.obj("total")
                val lastViewAt = latestObj?.long("last_view_at") ?: data.long("last_view_at")
                val latest = latestObj.objects("items").mapNotNull { raw ->
                    parseLikeItem(raw, lastViewAt)
                }
                val total = totalObj.objects("items").mapNotNull { raw ->
                    parseLikeItem(raw, lastViewAt)
                }
                val seen = linkedSetOf<Long>()
                val items = (latest + total).filter { seen.add(it.id) }
                val cursorObj = totalObj?.obj("cursor")
                ApiResult.Success(
                    NotificationPage(
                        items = items,
                        cursor = MessageCursor(
                            id = cursorObj?.long("id"),
                            time = cursorObj?.long("time"),
                            isEnd = cursorObj?.bool("is_end") ?: (items.isEmpty() || total.isEmpty()),
                        ),
                        hasMore = cursorObj?.bool("is_end") == false && total.isNotEmpty(),
                        lastViewAt = lastViewAt,
                    ),
                )
            }
        }
    }

    private fun parseLikeItem(raw: JsonObject, lastViewAt: Long?): MessageNotification? {
        val id = raw.long("id") ?: return null
        val users = raw.objects("users")
        val first = users.firstOrNull()
        val item = raw.obj("item")
        val name = first?.str("nickname") ?: "有人"
        val likeTime = raw.long("like_time")
        val businessId = item?.long("business_id") ?: item?.long("subject_id")
        val content = item?.str("title")?.takeIf { it.isNotBlank() }
            ?: if (users.size > 1) "等 ${raw.long("counts") ?: users.size} 人赞了你的内容" else "赞了你的内容"
        return MessageNotification(
            id = id,
            kind = MessageNoticeKind.Like,
            title = if (users.size > 1) "$name 等人赞了你" else "$name 赞了你",
            content = content,
            timeMillis = likeTime?.times(1000L),
            avatar = first?.str("avatar"),
            userMid = first?.long("mid"),
            targetUri = item?.str("native_uri"),
            targetKind = item?.str("business"),
            targetId = businessId?.toString(),
            imageUrl = item?.str("image"),
            isUnread = isUnreadAt(likeTime, lastViewAt),
            likeCount = raw.int("counts") ?: users.size.takeIf { it > 0 },
            noticeState = raw.int("notice_state"),
        )
    }

    private suspend fun loadSystemNotifications(
        cursor: MessageCursor?,
        pageSize: Int,
    ): ApiResult<NotificationPage> {
        val query = linkedMapOf(
            "page_size" to pageSize.coerceIn(1, 50).toString(),
            "mobi_app" to "web",
            "build" to "0",
            "web_location" to WEB_LOCATION_MSG,
        )
        cursor?.id?.let { query["cursor"] = it.toString() }
        return when (
            val result = api.getEnvelope(
                role = AccountRole.Main,
                path = endpoints.message("/x/sys-msg/query_notify_list"),
                query = query,
                queryKey = "message-system:${cursor?.id}",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val dataElement = result.value.data
                val rawItems: List<JsonObject> = when (dataElement) {
                    is JsonArray -> dataElement.mapNotNull { it as? JsonObject }
                    is JsonObject -> dataElement.objects("items").ifEmpty { dataElement.objects("list") }
                    else -> emptyList()
                }
                val items = rawItems.mapNotNull(::parseSystemItem)
                val cursors = items.mapNotNull { it.serverCursor }
                val newestCursor = cursors.maxOrNull() ?: cursor?.id
                // `/x/sys-msg/query_notify_list` pages backward using the oldest cursor in the page.
                val nextCursor = cursors.minOrNull() ?: cursor?.id
                ApiResult.Success(
                    NotificationPage(
                        items = items,
                        cursor = MessageCursor(
                            id = nextCursor,
                            time = null,
                            isEnd = items.size < pageSize,
                        ),
                        hasMore = items.size >= pageSize,
                        lastViewAt = newestCursor,
                    ),
                )
            }
        }
    }

    private fun parseSystemItem(raw: JsonObject): MessageNotification? {
        val id = raw.long("id") ?: return null
        val contentRaw = raw.str("content").orEmpty()
        val parsedContent = runCatching { messageJson.parseToJsonElement(contentRaw) as? JsonObject }.getOrNull()
        val content = parsedContent?.str("web")
            ?: parsedContent?.str("content")
            ?: parsedContent?.str("text")
            ?: contentRaw
        val timeAt = raw.str("time_at")
        val timeMillis = parseTimeMillis(timeAt)
        return MessageNotification(
            id = id,
            kind = MessageNoticeKind.System,
            title = raw.str("title")?.takeIf { it.isNotBlank() } ?: "系统通知",
            content = content.trim(),
            timeText = timeAt?.takeIf { !it.all(Char::isDigit) },
            timeMillis = timeMillis,
            isUnread = true,
            serverCursor = raw.long("cursor"),
        )
    }

    private fun parseTimeMillis(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { value -> return if (value < 10_000_000_000L) value * 1000L else value }
        return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
    }

    suspend fun deleteNotification(kind: MessageNoticeKind, id: Long): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (kind == MessageNoticeKind.System) {
            return api.write(
                role = AccountRole.Main,
                method = ApiHttpMethod.POST,
                path = endpoints.message("/x/sys-msg/del_notify_list"),
                query = mapOf("mobi_app" to "android", "csrf" to csrf),
                form = mapOf(
                    "csrf" to csrf,
                    "ids" to id.toString(),
                    "ids[]" to id.toString(),
                    "station_ids" to "",
                    "type" to "4",
                    "mobi_app" to "android",
                ),
                parse = { ApiResult.Success(Unit) },
            )
        }
        val tp = when (kind) {
            MessageNoticeKind.Reply -> 1
            MessageNoticeKind.Mention -> 2
            MessageNoticeKind.Like -> 0
            MessageNoticeKind.System -> 4
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.api("/x/msgfeed/del"),
            form = mapOf(
                "tp" to tp.toString(),
                "id" to id.toString(),
                "build" to "0",
                "mobi_app" to "web",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun markAllRead(
        kind: MessageNoticeKind,
        notifications: List<MessageNotification> = emptyList(),
    ): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (kind == MessageNoticeKind.System) {
            val cursor = notifications.mapNotNull { it.serverCursor }.maxOrNull()
                ?: loadSystemNotifications(null, 20).let { result ->
                    (result as? ApiResult.Success)?.value?.items?.mapNotNull { it.serverCursor }?.maxOrNull()
                }
                ?: return WriteOutcome.Rejected(
                    DomainError.BusinessRejected("系统消息缺少游标，无法标记已读", "missing-system-cursor"),
                    FailureLayer.Business,
                )
            return writeGet(
                api = api,
                httpClients = httpClients,
                role = AccountRole.Main,
                url = endpoints.message("/x/sys-msg/update_cursor"),
                query = mapOf(
                    "csrf" to csrf,
                    "cursor" to cursor.toString(),
                    "has_up" to "0",
                    "build" to "0",
                    "mobi_app" to "web",
                ),
                parse = { Unit },
            )
        }
        val path = when (kind) {
            MessageNoticeKind.Reply -> "/x/msgfeed/reply"
            MessageNoticeKind.Mention -> "/x/msgfeed/at"
            else -> "/x/msgfeed/like"
        }
        return writeGet(
            api = api,
            httpClients = httpClients,
            role = AccountRole.Main,
            url = endpoints.api(path),
            query = mapOf(
                "platform" to "web",
                "mobi_app" to "web",
                "build" to "0",
                "web_location" to WEB_LOCATION_MSG,
            ),
            parse = { Unit },
        )
    }

    /** `muted = true` maps to PiliPlus `notice_state = 1` (不再通知). */
    suspend fun setNotificationNotice(id: Long, muted: Boolean): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.api("/x/msgfeed/notice"),
            form = mapOf(
                "mobi_app" to "web",
                "platform" to "web",
                "tp" to "0",
                "id" to id.toString(),
                "notice_state" to if (muted) "1" else "0",
                "build" to "0",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    /**
     * Marks a single notification read. System messages advance the server cursor; interaction
     * feeds have no per-item endpoint, so the tapped item is cleared locally after the feed view
     * call confirms success (the server records the category last_view_at).
     */
    suspend fun markNotificationRead(notification: MessageNotification): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        if (notification.kind == MessageNoticeKind.System) {
            val cursor = notification.serverCursor ?: notification.id
            return writeGet(
                api = api,
                httpClients = httpClients,
                role = AccountRole.Main,
                url = endpoints.message("/x/sys-msg/update_cursor"),
                query = mapOf(
                    "csrf" to csrf,
                    "cursor" to cursor.toString(),
                    "has_up" to "0",
                    "build" to "0",
                    "mobi_app" to "web",
                ),
                parse = { Unit },
            )
        }
        val path = when (notification.kind) {
            MessageNoticeKind.Reply -> "/x/msgfeed/reply"
            MessageNoticeKind.Mention -> "/x/msgfeed/at"
            else -> "/x/msgfeed/like"
        }
        return writeGet(
            api = api,
            httpClients = httpClients,
            role = AccountRole.Main,
            url = endpoints.api(path),
            query = mapOf(
                "platform" to "web",
                "mobi_app" to "web",
                "build" to "0",
                "web_location" to WEB_LOCATION_MSG,
                "id" to (notification.serverCursor ?: notification.id).toString(),
            ),
            parse = { Unit },
        )
    }

    override suspend fun loadSessions(folded: Boolean): ApiResult<List<WhisperSession>> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return missingLoginFailure("登录后查看私信")
        val params = linkedMapOf(
            "session_type" to "1",
            "group_fold" to if (folded) "1" else "0",
            "unfollow_fold" to "0",
            "sort_rule" to "2",
            "build" to "0",
            "mobi_app" to "web",
            "web_location" to WEB_LOCATION_IM,
        )
        val signed = wbi.signOrOriginal(params)
        return when (
            val result = api.getEnvelope(
                role = AccountRole.Main,
                path = endpoints.vc("/session_svr/v1/session_svr/get_sessions"),
                query = signed,
                queryKey = "message-sessions:$folded",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data
                val list: List<JsonObject> = when (data) {
                    is JsonArray -> data.mapNotNull { it as? JsonObject }
                    is JsonObject -> {
                        val arr = data.arr("session_list") ?: data.arr("sessions") ?: data.arr("items")
                        arr?.mapNotNull { it as? JsonObject }.orEmpty()
                    }
                    else -> emptyList()
                }
                val selfId = snapshot.accountId ?: 0L
                val sessions = list.mapNotNull { parseSession(it, selfId) }
                val missing = sessions.filter { it.name.isBlank() || it.name == it.talkerId.toString() }
                if (missing.isEmpty()) {
                    ApiResult.Success(MessageDeduplicator.mergeSessions(emptyList(), sessions))
                } else {
                    val cards = loadUserCards(missing.map { it.talkerId })
                    val enriched = sessions.map { session ->
                        val card = cards[session.talkerId]
                        if (card == null) session else session.copy(
                            name = card.name.ifBlank { session.name },
                            face = card.face ?: session.face,
                        )
                    }
                    ApiResult.Success(MessageDeduplicator.mergeSessions(emptyList(), enriched))
                }
            }
        }
    }

    private data class UserCard(val name: String, val face: String?)

    private suspend fun loadUserCards(uids: List<Long>): Map<Long, UserCard> {
        if (uids.isEmpty()) return emptyMap()
        val result = api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.vc("/account/v1/user/cards"),
            query = mapOf(
                "uids" to uids.distinct().take(50).joinToString(","),
                "build" to "0",
                "mobi_app" to "web",
            ),
            queryKey = "message-user-cards:${uids.distinct().take(50).joinToString(",")}",
        )
        val data = (result as? ApiResult.Success)?.value?.data ?: return emptyMap()
        val items = when (data) {
            is JsonArray -> data.mapNotNull { it as? JsonObject }
            is JsonObject -> data.objects("items").ifEmpty { data.objects("cards") }
            else -> emptyList()
        }
        return items.mapNotNull { item ->
            val mid = item.long("mid") ?: return@mapNotNull null
            mid to UserCard(
                name = item.str("name") ?: item.str("uname").orEmpty(),
                face = normalizeImageUrl(item.str("face") ?: item.str("avatar")),
            )
        }.toMap()
    }

    private fun parseSession(raw: JsonObject, selfId: Long): WhisperSession? {
        val session = raw.obj("session") ?: raw
        val lastMsgObj = session.obj("last_msg") ?: raw.obj("last_msg")
        val lastMessage = lastMsgObj?.let { parseMessageObject(it, selfId) }
        val talkerId = session.long("talker_id")
            ?: raw.long("talker_id")
            ?: session.long("talker_uid")
            ?: raw.long("talker_uid")
            ?: raw.long("id")
            ?: lastMessage?.let { if (it.senderId == selfId) it.receiverId else it.senderId }
            ?: return null
        val preview = lastMessage?.let { messagePreview(it) }
            ?: session.str("last_msg_content")
            ?: raw.str("content")
            ?: ""
        val timestamp = lastMessage?.timestampSeconds?.takeIf { it > 0L }
            ?: session.long("last_msg_ts")
            ?: raw.long("last_msg_ts")
            ?: session.long("timestamp")
        val maxSeqno = session.long("max_seqno") ?: raw.long("max_seqno") ?: lastMessage?.seqno
        val accountInfo = session.obj("account_info") ?: raw.obj("account_info") ?: raw.obj("account")
        val rawName = session.str("name")?.takeIf { it.isNotBlank() }
            ?: raw.str("name")?.takeIf { it.isNotBlank() }
            ?: accountInfo?.str("name")?.takeIf { it.isNotBlank() }
            ?: session.str("talker_name")?.takeIf { it.isNotBlank() }
        val resolvedName = rawName ?: inferSystemTalkerName(talkerId, preview) ?: talkerId.toString()
        return WhisperSession(
            talkerId = talkerId,
            sessionType = session.int("session_type") ?: raw.int("session_type") ?: 1,
            name = resolvedName,
            face = normalizeImageUrl(
                session.str("face")
                    ?: raw.str("face")
                    ?: accountInfo?.str("pic_url")
                    ?: accountInfo?.str("face")
                    ?: accountInfo?.str("avatar"),
            ),
            lastMessagePreview = preview,
            lastTimestampSeconds = timestamp,
            unreadCount = (session.int("unread_count") ?: raw.int("unread_count") ?: 0).coerceAtLeast(0),
            isPinned = (session.bool("is_top") ?: (session.int("is_top") == 1 || raw.int("is_top") == 1)),
            isMuted = (session.bool("is_muted") ?: session.bool("do_not_disturb")
                ?: (session.int("is_dnd") == 1 || raw.int("is_dnd") == 1)),
            pushEnabled = (session.bool("push_setting") ?: session.bool("is_push")
                ?: (session.int("push_setting")?.let { it != 0 } ?: true)),
            isFollowed = (session.bool("is_followed") ?: session.int("is_followed") != 0),
            maxSeqno = maxSeqno,
            lastMsgKey = lastMessage?.msgKey,
        )
    }

    private fun messagePreview(message: WhisperMessage): String = when (message.type) {
        WhisperMessageType.Text -> message.text
        WhisperMessageType.Image -> "[图片]"
        WhisperMessageType.VideoCard -> "[视频] ${message.cardTitle.orEmpty()}".trim()
        WhisperMessageType.ArticleCard -> "[专栏] ${message.cardTitle.orEmpty()}".trim()
        WhisperMessageType.ShareCard -> "[分享] ${message.cardTitle.orEmpty()}".trim()
        WhisperMessageType.Recalled -> "[消息已撤回]"
        WhisperMessageType.SystemTip -> message.text
        WhisperMessageType.Unknown -> "[消息]"
    }.take(120)

    suspend fun loadMessages(
        talkerId: Long,
        sessionType: Int = 1,
        size: Int = 20,
        endSeqno: Long? = null,
    ): ApiResult<WhisperMessagePage> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return missingLoginFailure("登录后查看私信")
        val params = linkedMapOf(
            "talker_id" to talkerId.toString(),
            "session_type" to sessionType.toString(),
            "size" to size.coerceIn(1, 100).toString(),
            "sender_device_id" to "1",
            "build" to "0",
            "mobi_app" to "web",
            "web_location" to WEB_LOCATION_IM,
        )
        endSeqno?.let { params["end_seqno"] = it.toString() }
        val signed = wbi.signOrOriginal(params)
        return when (
            val result = api.getEnvelope(
                role = AccountRole.Main,
                path = endpoints.vc("/svr_sync/v1/svr_sync/fetch_session_msgs"),
                query = signed,
                queryKey = "message-msgs:$talkerId:$endSeqno:$size",
            )
        ) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                    ?: return protocolFailure("私信消息响应缺少数据", "message-msgs-data")
                val selfId = snapshot.accountId ?: 0L
                val messages = data.objects("messages").mapNotNull { parseMessageObject(it, selfId) }
                val merged = MessageDeduplicator.mergeMessages(emptyList(), messages)
                val minSeq = data.long("min_seqno")
                val maxSeq = data.long("max_seqno")
                ApiResult.Success(
                    WhisperMessagePage(
                        messages = merged,
                        hasMore = data.bool("has_more") ?: (merged.size >= size),
                        minSeqno = minSeq,
                        maxSeqno = maxSeq,
                        nextEndSeqno = minSeq ?: merged.minOfOrNull { it.seqno ?: Long.MAX_VALUE }?.takeIf { it != Long.MAX_VALUE },
                    ),
                )
            }
        }
    }

    private fun parseMessageObject(raw: JsonObject, selfId: Long): WhisperMessage? {
        val msgKey = raw.str("msg_key") ?: raw.str("msg_key_str") ?: raw.str("id")
        val contentRaw = raw.str("content") ?: raw.obj("content")?.toString().orEmpty()
        val contentObj = runCatching { messageJson.parseToJsonElement(contentRaw) as? JsonObject }.getOrNull()
        val msgType = raw.int("msg_type") ?: 0
        val senderId = raw.long("sender_uid") ?: raw.long("from_uid") ?: 0L
        val receiverId = raw.long("receiver_id") ?: raw.long("to_uid")
        val timestamp = raw.long("timestamp") ?: 0L
        val seqno = raw.long("msg_seqno") ?: raw.long("seqno")
        val type = when (msgType) {
            1, 15 -> WhisperMessageType.Text
            2, 6, 13 -> WhisperMessageType.Image
            5 -> WhisperMessageType.Recalled
            7, 14, 10, 16 -> WhisperMessageType.ShareCard
            11 -> WhisperMessageType.VideoCard
            12 -> WhisperMessageType.ArticleCard
            18 -> WhisperMessageType.SystemTip
            else -> WhisperMessageType.Unknown
        }
        val firstSubCard = contentObj?.arr("sub_cards")?.firstOrNull() as? JsonObject
        val shareTitle = (contentObj?.str("title") ?: contentObj?.str("main_title"))?.takeIf { it.isNotBlank() }
        val shareDesc = contentObj?.str("headline") ?: contentObj?.str("desc") ?: contentObj?.str("text")
            ?: firstSubCard?.str("field1")?.takeIf { it.isNotBlank() }
        val shareCover = normalizeImageUrl(
            contentObj?.str("thumb") ?: contentObj?.str("cover") ?: firstSubCard?.str("cover_url")
                ?: contentObj?.strings("image_urls")?.firstOrNull(),
        )
        val sourceText = contentObj?.str("source")
        val source = sourceText?.toIntOrNull() ?: when (type) {
            WhisperMessageType.VideoCard -> 5
            WhisperMessageType.ArticleCard -> 6
            else -> null
        }
        val cardUrl = when (type) {
            WhisperMessageType.VideoCard -> contentObj?.str("bvid")?.let { "https://www.bilibili.com/video/$it" }
                ?: contentObj?.long("aid")?.let { "https://www.bilibili.com/video/av$it" }
            WhisperMessageType.ArticleCard -> contentObj?.str("rid")?.let { "https://www.bilibili.com/read/cv$it" }
            WhisperMessageType.ShareCard -> when {
                source != null -> shareCardUrl(
                    source = source,
                    id = contentObj?.str("id") ?: contentObj?.str("sourceID"),
                    bvid = contentObj?.str("bvid"),
                )
                sourceText == "直播" -> contentObj?.str("sourceID")?.takeIf { it.isNotBlank() }
                    ?.let { "https://live.bilibili.com/$it" }
                msgType == 10 -> contentObj?.str("jump_uri0") ?: contentObj?.str("jump_uri")
                    ?: contentObj?.str("jump_url")
                msgType == 16 -> firstSubCard?.str("jump_url") ?: contentObj?.str("jump_url")
                else -> null
            }
            WhisperMessageType.Image -> if (msgType == 13) contentObj?.str("jump_url") else null
            else -> null
        }
        val text = when (type) {
            WhisperMessageType.Text -> contentObj?.str("content") ?: contentRaw
            WhisperMessageType.SystemTip -> if (msgType == 10) {
                listOfNotNull(
                    contentObj?.str("title")?.takeIf { it.isNotBlank() },
                    contentObj?.str("text")?.takeIf { it.isNotBlank() },
                ).joinToString("\n").ifBlank { contentRaw }
            } else {
                parseSystemTip(contentRaw, contentObj)
            }
            WhisperMessageType.Recalled -> "消息已撤回"
            WhisperMessageType.ShareCard -> shareDesc ?: shareTitle.orEmpty()
            WhisperMessageType.VideoCard -> contentObj?.obj("attach_msg")?.str("content") ?: shareTitle.orEmpty()
            WhisperMessageType.ArticleCard -> shareTitle.orEmpty()
            else -> contentObj?.str("content") ?: contentObj?.str("text").orEmpty()
        }
        val imageUrl = when (type) {
            WhisperMessageType.Image -> normalizeImageUrl(
                contentObj?.str("url") ?: contentObj?.str("image_url") ?: contentObj?.str("pic_url"),
            )
            else -> null
        }
        val key = msgKey ?: if (seqno != null || timestamp > 0L) {
            "$senderId:${seqno ?: timestamp}:${timestamp}:${msgType}"
        } else {
            return null
        }
        return WhisperMessage(
            msgKey = key,
            seqno = seqno,
            senderId = senderId,
            receiverId = receiverId,
            type = type,
            text = text.trim(),
            imageUrl = imageUrl,
            cardTitle = shareTitle ?: contentObj?.str("title")?.takeIf { it.isNotBlank() },
            cardDesc = shareDesc,
            cardCover = shareCover,
            cardUrl = cardUrl,
            cardSource = source,
            cardAuthor = contentObj?.str("author")?.takeIf { it.isNotBlank() },
            timestampSeconds = timestamp,
            isMine = senderId == selfId,
        )
    }

    private fun parseSystemTip(contentRaw: String, contentObj: JsonObject?): String {
        val text = contentObj?.str("content") ?: contentRaw
        val parsed = runCatching { messageJson.parseToJsonElement(text) }.getOrNull()
        val arr = parsed as? JsonArray
        return arr?.mapNotNull { element ->
            (element as? JsonObject)?.str("text") ?: (element as? JsonPrimitive)?.content
        }?.joinToString("\n") ?: contentObj?.str("content") ?: "系统提示"
    }

    private fun shareCardUrl(source: Int?, id: String?, bvid: String? = null): String? {
        if (id.isNullOrBlank()) return null
        return when (source) {
            2 -> "https://www.bilibili.com/album/$id"
            5 -> when {
                !bvid.isNullOrBlank() -> "https://www.bilibili.com/video/$bvid"
                id.all(Char::isDigit) -> "https://www.bilibili.com/video/av$id"
                else -> "https://www.bilibili.com/video/$id"
            }
            6 -> "https://www.bilibili.com/read/cv$id"
            11 -> "https://t.bilibili.com/$id"
            16 -> "https://www.bilibili.com/bangumi/play/ep$id"
            else -> null
        }
    }

    suspend fun markWhisperRead(talkerId: Long, ackSeqno: Long): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val params = linkedMapOf(
            "talker_id" to talkerId.toString(),
            "session_type" to "1",
            "ack_seqno" to ackSeqno.toString(),
            "build" to "0",
            "mobi_app" to "web",
            "csrf_token" to csrf,
            "csrf" to csrf,
        )
        val signed = wbi.signOrOriginal(params)
        return writeGet(
            api = api,
            httpClients = httpClients,
            role = AccountRole.Main,
            url = endpoints.vc("/session_svr/v1/session_svr/update_ack"),
            query = signed,
            parse = { Unit },
        )
    }

    suspend fun deleteSession(talkerId: Long): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val params = linkedMapOf(
            "talker_id" to talkerId.toString(),
            "session_type" to "1",
            "build" to "0",
            "mobi_app" to "web",
            "csrf_token" to csrf,
            "csrf" to csrf,
        )
        val signed = wbi.signOrOriginal(params)
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.vc("/session_svr/v1/session_svr/remove_session"),
            form = signed,
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun setSessionPinned(talkerId: Long, pinned: Boolean, sessionType: Int = 1): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val params = linkedMapOf(
            "talker_id" to talkerId.toString(),
            "session_type" to sessionType.toString(),
            "op_type" to if (pinned) "0" else "1",
            "build" to "0",
            "mobi_app" to "web",
            "csrf_token" to csrf,
            "csrf" to csrf,
        )
        val signed = wbi.signOrOriginal(params)
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.vc("/session_svr/v1/session_svr/set_top"),
            form = signed,
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun setSessionMuted(talkerId: Long, muted: Boolean): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val ownUid = snapshot.accountId ?: return loginRequiredRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.vc("/link_setting/v1/link_setting/set_msg_dnd"),
            form = mapOf(
                "uid" to ownUid.toString(),
                "setting" to if (muted) "0" else "1",
                "dnd_uid" to talkerId.toString(),
                "build" to "0",
                "mobi_app" to "web",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun setPushSetting(talkerId: Long, enabled: Boolean): WriteOutcome<Unit> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.vc("/link_setting/v1/link_setting/set_push_ss"),
            form = mapOf(
                "setting" to if (enabled) "1" else "0",
                "talker_uid" to talkerId.toString(),
                "build" to "0",
                "mobi_app" to "web",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            parse = { ApiResult.Success(Unit) },
        )
    }

    /** Loads server-side per-session push and do-not-disturb switches. */
    suspend fun loadSessionSettings(talkerId: Long): ApiResult<SessionSettings> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return missingLoginFailure("登录后管理私信设置")
        val csrf = snapshot.csrfOrNull() ?: return missingLoginFailure("缺少登录凭据")
        val ownUid = snapshot.accountId ?: return missingLoginFailure("缺少账号 UID")
        val pushResult = api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.vc("/link_setting/v1/link_setting/get_session_ss"),
            query = mapOf(
                "talker_uid" to talkerId.toString(),
                "build" to "0",
                "mobi_app" to "web",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            queryKey = "session-ss:$talkerId",
        )
        val pushData = when (pushResult) {
            is ApiResult.Failure -> return pushResult
            is ApiResult.Success -> pushResult.value.data as? JsonObject
        }
        val pushSetting = pushData?.int("push_setting")
        val dndResult = api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.vc("/link_setting/v1/link_setting/get_msg_dnd"),
            query = mapOf(
                "own_uid" to ownUid.toString(),
                "uids_str" to talkerId.toString(),
                "build" to "0",
                "mobi_app" to "web",
                "csrf_token" to csrf,
                "csrf" to csrf,
            ),
            queryKey = "msg-dnd:$ownUid:$talkerId",
        )
        val dndSetting = when (dndResult) {
            is ApiResult.Success -> (dndResult.value.data as? JsonObject)?.objects("uid_settings")
                ?.firstOrNull()?.int("setting")
            is ApiResult.Failure -> return dndResult
        }
        return ApiResult.Success(
            SessionSettings(
                isMuted = dndSetting == 0,
                pushEnabled = pushSetting == null || pushSetting != 0,
                isBlocked = pushData?.int("follow_status") == 128,
            ),
            httpStatus = pushResult.httpStatus,
        )
    }

    /** Loads the users behind a multi-like notification (`/x/msgfeed/like_detail`). */
    suspend fun loadLikeDetail(
        cardId: Long,
        page: Int = 1,
        lastMid: Long = 0L,
    ): ApiResult<LikeDetailPage> {
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return missingLoginFailure("登录后查看点赞详情")
        return api.getEnvelope(
            role = AccountRole.Main,
            path = endpoints.api("/x/msgfeed/like_detail"),
            query = mapOf(
                "card_id" to cardId.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "last_mid" to lastMid.coerceAtLeast(0L).toString(),
                "platform" to "web",
                "build" to "0",
                "mobi_app" to "web",
                "web_location" to WEB_LOCATION_MSG,
            ),
            queryKey = "message-like-detail:$cardId:$page:$lastMid",
        ).mapData { data ->
            val items = data.objects("items").mapNotNull { raw ->
                val user = raw.obj("user") ?: return@mapNotNull null
                val mid = user.long("mid") ?: return@mapNotNull null
                LikeDetailItem(
                    user = LikeDetailUser(
                        mid = mid,
                        nickname = user.str("nickname") ?: user.str("name") ?: "UID $mid",
                        avatar = normalizeImageUrl(user.str("avatar") ?: user.str("face")),
                    ),
                    likeTimeSeconds = raw.long("like_time"),
                )
            }
            val card = data.obj("card")
            val pageObj = data.obj("page")
            LikeDetailPage(
                items = items,
                business = card?.str("business"),
                title = card?.str("title"),
                hasMore = pageObj?.bool("is_end") == false && items.isNotEmpty(),
                lastMid = items.lastOrNull()?.user?.mid ?: lastMid,
            )
        }
    }

    /** Recent whisper contacts ordered by latest message, used by the share sheet. */
    suspend fun loadRecentContacts(limit: Int = 12): ApiResult<List<WhisperSession>> =
        when (val sessions = loadSessions(folded = false)) {
            is ApiResult.Failure -> sessions
            is ApiResult.Success -> ApiResult.Success(
                sessions.value
                    .filter { it.talkerId > 0L && it.name.isNotBlank() }
                    .take(limit.coerceIn(1, 30)),
                httpStatus = sessions.httpStatus,
            )
        }

    suspend fun blockUser(mid: Long, blocked: Boolean): WriteOutcome<Unit> =
        memberRepository.block(mid, blocked)

    override suspend fun sendText(talkerId: Long, text: String): WriteOutcome<String?> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return WriteOutcome.Rejected(DomainError.BusinessRejected("消息内容不能为空", "empty-message"), FailureLayer.Business)
        }
        if (trimmed.length > 2_000) {
            return WriteOutcome.Rejected(DomainError.BusinessRejected("消息内容过长", "message-too-long"), FailureLayer.Business)
        }
        val content = buildJsonObject { put("content", trimmed) }.toString()
        return sendMessage(talkerId, 1, content)
    }

    override suspend fun sendImage(
        talkerId: Long,
        imageUrl: String,
        width: Int?,
        height: Int?,
        sizeKb: Double?,
        imageType: String?,
    ): WriteOutcome<String?> {
        if (imageUrl.isBlank()) {
            return WriteOutcome.Rejected(DomainError.BusinessRejected("图片地址为空", "empty-image"), FailureLayer.Business)
        }
        val content = buildJsonObject {
            put("url", imageUrl)
            if (width != null) put("width", width)
            if (height != null) put("height", height)
            if (sizeKb != null) put("size", sizeKb)
            if (!imageType.isNullOrBlank()) put("imageType", imageType)
        }.toString()
        return sendMessage(talkerId, 2, content)
    }

    override suspend fun sendShare(talkerId: Long, share: ShareCardContent): WriteOutcome<String?> {
        val content = messageJson.encodeToString(share)
        return sendMessage(talkerId, 7, content)
    }

    override suspend fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String): WriteOutcome<String> {
        if (bytes.isEmpty()) {
            return WriteOutcome.Rejected(DomainError.BusinessRejected("图片内容为空", "empty-image"), FailureLayer.Business)
        }
        if (bytes.size > 20 * 1024 * 1024) {
            return WriteOutcome.Rejected(DomainError.BusinessRejected("图片超过 20 MiB", "image-too-large"), FailureLayer.Business)
        }
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection()
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "image.jpg" }
        val result = uploadMultipart(
            api = api,
            httpClients = httpClients,
            role = AccountRole.Main,
            url = endpoints.api("/x/dynamic/feed/draw/upload_bfs"),
            fields = mapOf("biz" to "im", "category" to "image", "csrf" to csrf),
            fileField = "file_up",
            fileName = safeName,
            mimeType = mimeType.takeIf { it.startsWith("image/") } ?: "image/jpeg",
            bytes = bytes,
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                val url = data?.str("image_url") ?: data?.str("url")
                    ?: throw IllegalArgumentException("图片上传响应缺少地址")
                normalizeImageUrl(url) ?: url
            },
        )
        return result
    }

    private suspend fun sendMessage(talkerId: Long, msgType: Int, contentJson: String): WriteOutcome<String?> {
        if (talkerId <= 0L) {
            return WriteOutcome.Rejected(DomainError.BusinessRejected("接收方无效", "invalid-receiver"), FailureLayer.Business)
        }
        val snapshot = mainSnapshot()
        if (snapshot.isAnonymous) return loginRequiredRejection("登录后才能发送私信")
        val csrf = snapshot.csrfOrNull() ?: return csrfMissingRejection()
        val senderUid = snapshot.accountId ?: return loginRequiredRejection()
        val devId = uuid()
        val timestamp = (clock() / 1000L).coerceAtLeast(0L)
        val wbiParams = linkedMapOf(
            "w_sender_uid" to senderUid.toString(),
            "w_receiver_id" to talkerId.toString(),
            "w_dev_id" to devId,
        )
        val signedQuery = wbi.signOrOriginal(wbiParams)
        val form = linkedMapOf(
            "msg[sender_uid]" to senderUid.toString(),
            "msg[receiver_type]" to "1",
            "msg[receiver_id]" to talkerId.toString(),
            "msg[msg_type]" to msgType.toString(),
            "msg[msg_status]" to "0",
            "msg[dev_id]" to devId,
            "msg[timestamp]" to timestamp.toString(),
            "msg[new_face_version]" to "1",
            "msg[content]" to contentJson,
            "from_firework" to "0",
            "build" to "0",
            "mobi_app" to "web",
            "csrf_token" to csrf,
            "csrf" to csrf,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = endpoints.vc("/web_im/v1/web_im/send_msg"),
            query = signedQuery,
            form = form,
            parse = { envelope ->
                val data = envelope.data as? JsonObject
                val key = data?.str("msg_key") ?: data?.str("msg_key_str")
                    ?: data?.long("msg_key")?.toString()
                    ?: data?.obj("msg")?.str("msg_key")
                ApiResult.Success(key)
            },
        )
    }

    override suspend fun recentMessageExists(talkerId: Long, outgoing: OutgoingMessage): ApiResult<Boolean> {
        val page = loadMessages(talkerId = talkerId, size = 50)
        if (page is ApiResult.Failure) return page
        val messages = (page as ApiResult.Success).value.messages
        val selfId = mainSnapshot().accountId ?: 0L
        val createdSec = outgoing.createdAtMillis / 1000L
        val matched = messages.any { message ->
            if (message.senderId != selfId && selfId > 0L) return@any false
            if (message.timestampSeconds > 0L && createdSec > 0L &&
                kotlin.math.abs(message.timestampSeconds - createdSec) > 180L
            ) return@any false
            when (outgoing.kind) {
                OutgoingKind.Text -> message.type == WhisperMessageType.Text && message.text == outgoing.text.trim()
                OutgoingKind.Image -> message.type == WhisperMessageType.Image && message.imageUrl == outgoing.imageUrl
                OutgoingKind.Share -> {
                    val share = outgoing.share ?: return@any false
                    val expectedTitle = share.headline ?: share.title
                    message.type in setOf(
                        WhisperMessageType.ShareCard,
                        WhisperMessageType.VideoCard,
                        WhisperMessageType.ArticleCard,
                    ) && (message.cardTitle == expectedTitle || message.cardUrl?.contains(share.id) == true)
                }
            }
        }
        return ApiResult.Success(matched)
    }

    private fun normalizeImageUrl(url: String?): String? {
        val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("http://") -> raw.replaceFirst("http://", "https://")
            else -> raw
        }
    }
}

private fun JsonObject.whisperUnread(): Int {
    val follow = int("follow_unread")?.coerceAtLeast(0) ?: 0
    val unfollow = int("unfollow_unread")?.coerceAtLeast(0) ?: 0
    val bizFollow = int("biz_msg_follow_unread")?.coerceAtLeast(0) ?: 0
    val bizUnfollow = int("biz_msg_unfollow_unread")?.coerceAtLeast(0) ?: 0
    val direct = follow + unfollow
    return if (direct > 0) direct else (bizFollow + bizUnfollow).coerceAtLeast(0)
}

/** `last_view_at` is documented in milliseconds but older endpoints return seconds. */
private fun isUnreadAt(itemSeconds: Long?, lastViewAt: Long?): Boolean {
    if (lastViewAt == null || lastViewAt <= 0L) return true
    val viewSeconds = if (lastViewAt > 10_000_000_000L) lastViewAt / 1000L else lastViewAt
    return itemSeconds != null && itemSeconds > viewSeconds
}

private fun protocolFailure(message: String, diagnostic: String): ApiResult.Failure = ApiResult.Failure(
    error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
    layer = FailureLayer.Protocol,
    diagnostic = diagnostic,
)
    private fun inferSystemTalkerName(talkerId: Long, preview: String): String? {
        if (talkerId < 1_000_000_000_000L) return null
        return when {
            preview.contains("登录") || preview.contains("安全") -> "账号安全通知"
            preview.contains("大会员") -> "大会员通知"
            preview.contains("系统") -> "系统通知"
            else -> "官方通知"
        }
    }
