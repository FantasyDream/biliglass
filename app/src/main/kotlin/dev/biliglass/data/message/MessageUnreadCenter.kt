package dev.biliglass.data.message

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MessageUnreadBadge(
    val accountId: Long? = null,
    val epoch: Long = 0L,
    val unread: MessageUnread = MessageUnread(),
) {
    val total: Int get() = unread.total
    val hasUnread: Boolean get() = total > 0
}

/**
 * Process-wide unread badge source shared by MessageSyncManager and shell/mine entries.
 * Always overwritten with the active account ID and cleared when that account logs out.
 */
object MessageUnreadCenter {
    private val _state = MutableStateFlow(MessageUnreadBadge())
    val state: StateFlow<MessageUnreadBadge> = _state.asStateFlow()

    /** Observers receive every published baseline or delta for local notification delivery. */
    @Volatile
    var onPublished: ((previous: MessageUnreadBadge, next: MessageUnreadBadge, baselineOnly: Boolean) -> Unit)? = null

    fun publish(accountId: Long, epoch: Long, unread: MessageUnread) {
        val previous = _state.value
        val next = MessageUnreadBadge(accountId, epoch, unread)
        _state.value = next
        runCatching { onPublished?.invoke(previous, next, false) }
    }

    /** Resets the account baseline without treating existing unread counts as new arrivals. */
    fun reset(accountId: Long, epoch: Long) {
        val previous = _state.value
        val next = MessageUnreadBadge(accountId, epoch, MessageUnread())
        _state.value = next
        runCatching { onPublished?.invoke(previous, next, true) }
    }

    fun clear(accountId: Long? = null) {
        val current = _state.value
        if (accountId == null || current.accountId == accountId) {
            val next = MessageUnreadBadge()
            _state.value = next
            runCatching { onPublished?.invoke(current, next, true) }
        }
    }

    fun snapshot(): MessageUnreadBadge = _state.value
}
