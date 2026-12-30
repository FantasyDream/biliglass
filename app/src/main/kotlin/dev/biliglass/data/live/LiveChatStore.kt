package dev.biliglass.data.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveChatFilter(
    val keywords: Set<String> = emptySet(),
    val blockedUids: Set<Long> = emptySet(),
    val blockedTypes: Set<LiveMessageType> = emptySet(),
) {
    fun allows(message: LiveChatMessage): Boolean {
        if (message.type in blockedTypes) return false
        if (message.uid != null && message.uid in blockedUids) return false
        if (message.type == LiveMessageType.Danmaku && keywords.isNotEmpty()) {
            val text = message.text
            if (keywords.any { keyword -> keyword.isNotBlank() && text.contains(keyword, ignoreCase = true) }) {
                return false
            }
        }
        return true
    }

    companion object {
        fun fromRules(rules: LiveBlockRules): LiveChatFilter = LiveChatFilter(
            keywords = rules.keywords.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
            blockedUids = rules.blockedUids,
        )
    }
}

/**
 * Bounded chat buffer with live filters. Paid events are bounded separately so ordinary flood
 * messages can never evict SuperChat/gift records before their own retention limit.
 */
class LiveChatStore(
    private val maxNormalMessages: Int = 500,
    private val maxPaidMessages: Int = 200,
    private val deduper: LiveMessageDeduper = LiveMessageDeduper(4096),
) {
    init {
        require(maxNormalMessages > 0) { "maxNormalMessages must be positive" }
        require(maxPaidMessages > 0) { "maxPaidMessages must be positive" }
    }

    private val lock = Any()
    private val rawMessages = ArrayDeque<LiveChatMessage>()
    private val _filters = MutableStateFlow(LiveChatFilter())
    private val _visibleMessages = MutableStateFlow<List<LiveChatMessage>>(emptyList())

    val filters: StateFlow<LiveChatFilter> = _filters.asStateFlow()
    val visibleMessages: StateFlow<List<LiveChatMessage>> = _visibleMessages.asStateFlow()

    val rawCount: Int get() = synchronized(lock) { rawMessages.size }

    fun setFilters(filter: LiveChatFilter) {
        synchronized(lock) {
            _filters.value = filter
            publishVisibleLocked()
        }
    }

    fun updateFilters(transform: (LiveChatFilter) -> LiveChatFilter) {
        synchronized(lock) {
            _filters.value = transform(_filters.value)
            publishVisibleLocked()
        }
    }

    fun applyBlockRules(rules: LiveBlockRules) {
        updateFilters { current ->
            current.copy(
                keywords = current.keywords + rules.keywords.map { it.trim() }.filter { it.isNotEmpty() },
                blockedUids = current.blockedUids + rules.blockedUids,
            )
        }
    }

    fun add(event: LiveEvent, roomId: Long, ownUid: Long? = null): LiveChatMessage? {
        if (!deduper.accept(event, roomId)) return null
        val message = when (event) {
            is LiveEvent.Danmaku -> LiveChatMessage(
                stableKey = LiveMessageDeduper.keyFor(event, roomId) ?: "danmu:${event.hashCode()}",
                type = LiveMessageType.Danmaku,
                uid = event.uid,
                uname = event.uname,
                text = event.text,
                timestampSec = event.timestampSec,
                medal = event.medal,
                emote = event.emote,
                emotes = event.emotes,
                dmid = event.id,
                replyMid = event.replyMid,
                replyUname = event.replyUname,
                isPaid = false,
                isSelf = ownUid != null && ownUid > 0L && event.uid == ownUid,
            )
            is LiveEvent.Gift -> LiveChatMessage(
                stableKey = LiveMessageDeduper.keyFor(event, roomId) ?: "gift:${event.hashCode()}",
                type = LiveMessageType.Gift,
                uid = event.uid,
                uname = event.uname,
                text = "${event.uname} 送出 ${event.giftName} ×${event.count}",
                timestampSec = event.timestampSec,
                gift = event,
                isPaid = true,
                isSelf = ownUid != null && ownUid > 0L && event.uid == ownUid,
            )
            is LiveEvent.Interact -> LiveChatMessage(
                stableKey = LiveMessageDeduper.keyFor(event, roomId) ?: "interact:${event.hashCode()}",
                type = LiveMessageType.Interact,
                uid = event.uid,
                uname = event.uname,
                text = "${event.uname} ${event.type.label}",
                timestampSec = event.timestampSec,
                medal = event.medal,
                interactType = event.type,
                isSelf = ownUid != null && ownUid > 0L && event.uid == ownUid,
            )
            is LiveEvent.LiveStarted -> LiveChatMessage(
                stableKey = LiveMessageDeduper.keyFor(event, roomId) ?: "live:${event.liveTimeSec ?: 0L}",
                type = LiveMessageType.System,
                text = event.title?.let { "主播开播了：$it" } ?: "主播开播了",
                timestampSec = event.liveTimeSec ?: 0L,
            )
            LiveEvent.Preparing -> LiveChatMessage(
                stableKey = "preparing:${System.nanoTime()}",
                type = LiveMessageType.System,
                text = "主播正在准备直播",
                timestampSec = 0L,
            )
            is LiveEvent.Unknown -> return null
            is LiveEvent.SuperChat,
            is LiveEvent.SuperChatDeleted,
            is LiveEvent.RoomStats,
            is LiveEvent.MedalChanged,
            -> return null
        }
        synchronized(lock) {
            rawMessages.addLast(message)
            trimLocked()
            publishVisibleLocked()
        }
        return message
    }

    fun clear() {
        synchronized(lock) {
            rawMessages.clear()
            _visibleMessages.value = emptyList()
        }
    }

    /** Applies a live medal change to already buffered messages from the same user. */
    fun updateMedal(uid: Long, medal: LiveMedal?) {
        if (uid <= 0L) return
        synchronized(lock) {
            var changed = false
            val updated = rawMessages.map { message ->
                if (message.uid == uid && (message.type == LiveMessageType.Danmaku || message.type == LiveMessageType.Interact)) {
                    changed = true
                    message.copy(medal = medal)
                } else {
                    message
                }
            }
            if (changed) {
                rawMessages.clear()
                rawMessages.addAll(updated)
                publishVisibleLocked()
            }
        }
    }

    private fun trimLocked() {
        while (rawMessages.count { !it.isPaid } > maxNormalMessages) {
            val index = rawMessages.indexOfFirst { !it.isPaid }
            if (index < 0) break
            rawMessages.removeAt(index)
        }
        while (rawMessages.count { it.isPaid } > maxPaidMessages) {
            val index = rawMessages.indexOfFirst { it.isPaid }
            if (index < 0) break
            rawMessages.removeAt(index)
        }
    }

    private fun publishVisibleLocked() {
        val filter = _filters.value
        _visibleMessages.value = rawMessages.filter(filter::allows)
    }
}
