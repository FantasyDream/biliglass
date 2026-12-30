package dev.biliglass.data.message

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

enum class MessageNoticeKind(val id: String, val label: String) {
    Reply("reply", "回复"),
    Mention("mention", "@我的"),
    Like("like", "赞"),
    System("system", "系统"),
    ;

    companion object {
        fun fromId(id: String?): MessageNoticeKind = entries.firstOrNull { it.id == id } ?: Reply
    }
}

data class MessageUnread(
    val reply: Int = 0,
    val mention: Int = 0,
    val like: Int = 0,
    val system: Int = 0,
    val whispers: Int = 0,
) {
    val total: Int get() = reply + mention + like + system + whispers
}

data class MessageCursor(
    val id: Long? = null,
    val time: Long? = null,
    val isEnd: Boolean = false,
)

data class MessageNotification(
    val id: Long,
    val kind: MessageNoticeKind,
    val title: String,
    val content: String,
    val timeText: String? = null,
    val timeMillis: Long? = null,
    val avatar: String? = null,
    val userMid: Long? = null,
    val targetUri: String? = null,
    val targetKind: String? = null,
    val targetId: String? = null,
    val imageUrl: String? = null,
    val isUnread: Boolean = true,
    val serverCursor: Long? = null,
    val commentType: Int? = null,
    val commentOid: Long? = null,
    val commentRootRpid: Long? = null,
    val commentDialogRpid: Long? = null,
    val likeCount: Int? = null,
    val noticeState: Int? = null,
)

data class NotificationPage(
    val items: List<MessageNotification>,
    val cursor: MessageCursor = MessageCursor(),
    val hasMore: Boolean = false,
    val lastViewAt: Long? = null,
)

data class WhisperSession(
    val talkerId: Long,
    val sessionType: Int = 1,
    val name: String = "",
    val face: String? = null,
    val lastMessagePreview: String = "",
    val lastTimestampSeconds: Long? = null,
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val pushEnabled: Boolean = true,
    val isFollowed: Boolean = true,
    val isLocalFolded: Boolean = false,
    val maxSeqno: Long? = null,
    val lastMsgKey: String? = null,
)

enum class WhisperMessageType {
    Text,
    Image,
    ShareCard,
    ArticleCard,
    VideoCard,
    Recalled,
    SystemTip,
    Unknown,
}

data class WhisperMessage(
    val msgKey: String,
    val seqno: Long? = null,
    val senderId: Long = 0L,
    val receiverId: Long? = null,
    val type: WhisperMessageType = WhisperMessageType.Text,
    val text: String = "",
    val imageUrl: String? = null,
    val cardTitle: String? = null,
    val cardDesc: String? = null,
    val cardCover: String? = null,
    val cardUrl: String? = null,
    val cardSource: Int? = null,
    val cardAuthor: String? = null,
    val timestampSeconds: Long = 0L,
    val isMine: Boolean = false,
)

data class WhisperMessagePage(
    val messages: List<WhisperMessage>,
    val hasMore: Boolean = false,
    val minSeqno: Long? = null,
    val maxSeqno: Long? = null,
    val nextEndSeqno: Long? = null,
)

@Serializable
data class ShareCardContent(
    val source: Int,
    val id: String,
    val title: String,
    val headline: String? = null,
    val thumb: String? = null,
    val author: String? = null,
    @SerialName("author_id")
    val authorId: String? = null,
) {
    companion object {
        fun video(aid: Long, title: String, cover: String?, author: String?, authorId: Long?): ShareCardContent =
            ShareCardContent(
                source = 5,
                id = aid.toString(),
                title = title,
                headline = title,
                thumb = cover,
                author = author,
                authorId = authorId?.toString(),
            )

        fun article(cvid: Long, title: String, cover: String?, author: String?, authorId: Long?): ShareCardContent =
            ShareCardContent(
                source = 6,
                id = cvid.toString(),
                title = "哔哩哔哩专栏",
                headline = title,
                thumb = cover,
                author = author,
                authorId = authorId?.toString(),
            )
    }
}

@Serializable
enum class OutgoingKind { Text, Image, Share }

@Serializable
enum class OutgoingStatus { Queued, Sending, Sent, Failed, Unknown }

@Serializable
data class OutgoingMessage(
    val clientId: String,
    val accountId: Long,
    val talkerId: Long,
    val kind: OutgoingKind,
    val text: String = "",
    val imageUrl: String? = null,
    val imageWidth: Int? = null,
    val imageHeight: Int? = null,
    val imageSizeKb: Double? = null,
    val imageType: String? = null,
    val share: ShareCardContent? = null,
    val createdAtMillis: Long,
    val status: OutgoingStatus = OutgoingStatus.Queued,
    val serverMsgKey: String? = null,
    val error: String? = null,
    val retryCount: Int = 0,
    val lastAttemptAtMillis: Long? = null,
)

data class MessageSyncState(
    val accountId: Long? = null,
    val epoch: Long = 0L,
    val unread: MessageUnread = MessageUnread(),
    val sessions: List<WhisperSession> = emptyList(),
    val outbox: List<OutgoingMessage> = emptyList(),
    val lastSyncAtMillis: Long? = null,
    val lastError: String? = null,
    val polling: Boolean = false,
)

data class SessionSettings(
    val isMuted: Boolean = false,
    val pushEnabled: Boolean = true,
    val isBlocked: Boolean = false,
)

data class LikeDetailUser(
    val mid: Long,
    val nickname: String = "",
    val avatar: String? = null,
)

data class LikeDetailItem(
    val user: LikeDetailUser,
    val likeTimeSeconds: Long? = null,
)

data class LikeDetailPage(
    val items: List<LikeDetailItem> = emptyList(),
    val business: String? = null,
    val title: String? = null,
    val hasMore: Boolean = false,
    val lastMid: Long = 0L,
)

object MessageDeduplicator {
    fun key(message: WhisperMessage): String =
        message.msgKey.takeIf { it.isNotBlank() }
            ?: "${message.senderId}:${message.seqno ?: message.timestampSeconds}:${message.type}:${message.cardTitle.orEmpty()}"

    fun mergeMessages(
        existing: List<WhisperMessage>,
        incoming: List<WhisperMessage>,
    ): List<WhisperMessage> {
        val merged = LinkedHashMap<String, WhisperMessage>()
        existing.forEach { merged[key(it)] = it }
        incoming.forEach { message ->
            val key = key(message)
            val previous = merged[key]
            if (previous == null || (message.seqno ?: 0L) >= (previous.seqno ?: 0L)) merged[key] = message
        }
        return merged.values.sortedWith(
            compareBy<WhisperMessage> { it.timestampSeconds }
                .thenBy { it.seqno ?: Long.MIN_VALUE }
                .thenBy { key(it) },
        )
    }

    fun mergeSessions(existing: List<WhisperSession>, incoming: List<WhisperSession>): List<WhisperSession> {
        val byTalker = LinkedHashMap<Long, WhisperSession>()
        (existing + incoming).forEach { session -> byTalker[session.talkerId] = session }
        return byTalker.values.sortedWith(
            compareByDescending<WhisperSession> { it.isPinned }
                .thenByDescending { it.lastTimestampSeconds ?: 0L },
        )
    }
}

interface MessageGateway {
    suspend fun loadUnread(): dev.biliglass.data.network.ApiResult<MessageUnread>

    suspend fun loadSessions(folded: Boolean = false): dev.biliglass.data.network.ApiResult<List<WhisperSession>>

    suspend fun sendText(talkerId: Long, text: String): dev.biliglass.data.network.WriteOutcome<String?>

    suspend fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String): dev.biliglass.data.network.WriteOutcome<String>

    suspend fun sendImage(talkerId: Long, imageUrl: String, width: Int?, height: Int?, sizeKb: Double?, imageType: String?): dev.biliglass.data.network.WriteOutcome<String?>

    suspend fun sendShare(talkerId: Long, share: ShareCardContent): dev.biliglass.data.network.WriteOutcome<String?>

    suspend fun recentMessageExists(talkerId: Long, outgoing: OutgoingMessage): dev.biliglass.data.network.ApiResult<Boolean>
}
