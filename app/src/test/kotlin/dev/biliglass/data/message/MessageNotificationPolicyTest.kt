package dev.biliglass.data.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageNotificationPolicyTest {
    private val baseline = MessageUnreadBadge(1001L, 3L, MessageUnread(reply = 1, mention = 1, like = 1, system = 1, whispers = 1))
    private val settings = MessageNotificationSettings()

    @Test
    fun reportsOnlyPositiveDeltasForEnabledCategories() {
        val next = origin(baseline).copy(
            unread = MessageUnread(reply = 3, mention = 1, like = 2, system = 1, whispers = 2),
        )
        val deltas = MessageNotificationPolicy.changedKinds(baseline, next, settings)
        assertEquals(
            listOf(
                MessageUnreadDelta(MessageDeltaKind.Reply, 2),
                MessageUnreadDelta(MessageDeltaKind.Like, 1),
                MessageUnreadDelta(MessageDeltaKind.Whisper, 1),
            ),
            deltas,
        )
        assertEquals("2 条新回复、1 个新赞、1 条新私信", MessageNotificationPolicy.summary(deltas))
    }

    @Test
    fun categorySwitchesAndImPushGateAreHonored() {
        val next = origin(baseline).copy(
            unread = MessageUnread(reply = 4, mention = 3, like = 2, system = 2, whispers = 2),
        )
        val deltas = MessageNotificationPolicy.changedKinds(
            baseline,
            next,
            settings.copy(
                notifyReplies = false,
                notifyMentions = false,
                notifyLikes = false,
                notifySystem = false,
                notifyWhispers = false,
            ),
        )
        assertTrue(deltas.isEmpty())
        val imOff = MessageNotificationPolicy.changedKinds(
            baseline,
            next,
            settings.copy(imPushEnabled = false),
        )
        assertTrue(imOff.none { it.kind == MessageDeltaKind.Whisper })
        assertTrue(MessageNotificationPolicy.changedKinds(baseline, next, settings.copy(globalDnd = true)).isEmpty())
    }

    @Test
    fun accountAndEpochSwitchesNeverLeakOldNotifications() {
        val next = baseline.copy(accountId = 2002L, unread = MessageUnread(reply = 9))
        assertTrue(MessageNotificationPolicy.changedKinds(baseline, next, settings).isEmpty())
        val epoch = baseline.copy(epoch = 4L, unread = MessageUnread(reply = 9))
        assertTrue(MessageNotificationPolicy.changedKinds(baseline, epoch, settings).isEmpty())
        val anonymous = MessageUnreadBadge(accountId = null, unread = MessageUnread(reply = 9))
        assertTrue(MessageNotificationPolicy.changedKinds(baseline, anonymous, settings).isEmpty())
    }

    @Test
    fun unreadCenterPublishesBaselineAndClearEvents() {
        val events = mutableListOf<Triple<Long?, Long?, Boolean>>()
        MessageUnreadCenter.onPublished = { previous, next, baselineOnly ->
            events.add(Triple(next.accountId, next.epoch, baselineOnly))
        }
        try {
            MessageUnreadCenter.reset(1001L, 3L)
            MessageUnreadCenter.publish(1001L, 3L, MessageUnread(reply = 2))
            MessageUnreadCenter.clear(1001L)
            assertEquals(
                listOf(
                    Triple(1001L, 3L, true),
                    Triple(1001L, 3L, false),
                    Triple(null, 0L, true),
                ),
                events,
            )
        } finally {
            MessageUnreadCenter.onPublished = null
            MessageUnreadCenter.clear()
        }
    }

    private fun origin(badge: MessageUnreadBadge) = MessageUnreadBadge(
        accountId = badge.accountId,
        epoch = badge.epoch,
        unread = badge.unread,
    )
}
