package dev.biliglass.data.message

data class MessageNotificationSettings(
    val globalDnd: Boolean = false,
    val notifyReplies: Boolean = true,
    val notifyMentions: Boolean = true,
    val notifyLikes: Boolean = true,
    val notifySystem: Boolean = true,
    val notifyWhispers: Boolean = true,
    val imPushEnabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
)

enum class MessageDeltaKind { Reply, Mention, Like, System, Whisper }

data class MessageUnreadDelta(
    val kind: MessageDeltaKind,
    val count: Int,
)

/**
 * Pure unread-delta policy. Keyword filtering belongs to message-list rendering because the
 * polling snapshot does not carry message text; category and DND gates are applied here.
 */
object MessageNotificationPolicy {
    fun changedKinds(
        previous: MessageUnreadBadge,
        next: MessageUnreadBadge,
        settings: MessageNotificationSettings,
    ): List<MessageUnreadDelta> {
        if (next.accountId == null) return emptyList()
        if (previous.accountId != next.accountId || previous.epoch != next.epoch) return emptyList()
        if (settings.globalDnd) return emptyList()
        val deltas = buildList {
            delta(previous.unread.reply, next.unread.reply)
                .takeIf { it > 0 && settings.notifyReplies }
                ?.let { add(MessageUnreadDelta(MessageDeltaKind.Reply, it)) }
            delta(previous.unread.mention, next.unread.mention)
                .takeIf { it > 0 && settings.notifyMentions }
                ?.let { add(MessageUnreadDelta(MessageDeltaKind.Mention, it)) }
            delta(previous.unread.like, next.unread.like)
                .takeIf { it > 0 && settings.notifyLikes }
                ?.let { add(MessageUnreadDelta(MessageDeltaKind.Like, it)) }
            delta(previous.unread.system, next.unread.system)
                .takeIf { it > 0 && settings.notifySystem }
                ?.let { add(MessageUnreadDelta(MessageDeltaKind.System, it)) }
            delta(previous.unread.whispers, next.unread.whispers)
                .takeIf { it > 0 && settings.notifyWhispers && settings.imPushEnabled }
                ?.let { add(MessageUnreadDelta(MessageDeltaKind.Whisper, it)) }
        }
        return deltas
    }

    fun summary(deltas: List<MessageUnreadDelta>): String = deltas.joinToString("、") { delta ->
        when (delta.kind) {
            MessageDeltaKind.Reply -> "${delta.count} 条新回复"
            MessageDeltaKind.Mention -> "${delta.count} 条新 @"
            MessageDeltaKind.Like -> "${delta.count} 个新赞"
            MessageDeltaKind.System -> "${delta.count} 条系统通知"
            MessageDeltaKind.Whisper -> "${delta.count} 条新私信"
        }
    }

    private fun delta(previous: Int, next: Int): Int = (next - previous).coerceAtLeast(0)
}
