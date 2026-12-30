package dev.biliglass.data.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** SuperChat queue shared by history and realtime sources. Every message appears at most once. */
class SuperChatStore(
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val maxItems: Int = 200,
) {
    init {
        require(maxItems > 0) { "maxItems must be positive" }
    }

    private val lock = Any()
    private val map = LinkedHashMap<String, SuperChatMessage>()
    private val _items = MutableStateFlow<List<SuperChatMessage>>(emptyList())
    private val _active = MutableStateFlow<List<SuperChatMessage>>(emptyList())
    private val _pinned = MutableStateFlow<SuperChatMessage?>(null)

    val items: StateFlow<List<SuperChatMessage>> = _items.asStateFlow()
    val active: StateFlow<List<SuperChatMessage>> = _active.asStateFlow()
    val pinned: StateFlow<SuperChatMessage?> = _pinned.asStateFlow()

    fun add(message: SuperChatMessage): Boolean = synchronized(lock) {
        if (message.id.isBlank()) return false
        val existing = map[message.id]
        if (existing != null && existing.source == SuperChatSource.Realtime && message.source == SuperChatSource.History) {
            return false
        }
        if (existing != null && existing.source == message.source) {
            return false
        }
        map[message.id] = message
        trimLocked()
        publishLocked()
        true
    }

    fun addAll(messages: Iterable<SuperChatMessage>, source: SuperChatSource? = null): Int {
        var added = 0
        synchronized(lock) {
            messages.forEach { original ->
                val message = if (source != null && original.source != source) original.copy(source = source) else original
                if (message.id.isNotBlank()) {
                    val existing = map[message.id]
                    if (existing == null || (existing.source == SuperChatSource.History && message.source == SuperChatSource.Realtime)) {
                        map[message.id] = message
                        added++
                    }
                }
            }
            trimLocked()
            publishLocked()
        }
        return added
    }

    fun ingest(event: LiveEvent, roomId: Long = 0L) {
        when (event) {
            is LiveEvent.SuperChat -> {
                val eventRoom = event.item.roomId
                if (roomId == 0L || eventRoom == 0L || eventRoom == roomId) add(event.item)
            }
            is LiveEvent.SuperChatDeleted -> {
                val eventRoom = event.roomId ?: 0L
                if (roomId == 0L || eventRoom == 0L || eventRoom == roomId) delete(event.ids)
            }
            else -> Unit
        }
    }

    fun delete(ids: Collection<String>): Int = synchronized(lock) {
        var removed = 0
        ids.forEach { if (map.remove(it) != null) removed++ }
        if (removed > 0) publishLocked()
        removed
    }

    fun expire(nowSec: Long = clockSec()): Int = synchronized(lock) {
        val expired = map.values.filter { !it.isActiveAt(nowSec) }.map { it.id }
        expired.forEach(map::remove)
        if (expired.isNotEmpty()) publishLocked()
        expired.size
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
            publishLocked()
        }
    }

    fun snapshot(): List<SuperChatMessage> = synchronized(lock) {
        map.values.sortedWith(queueComparator)
    }

    private fun trimLocked() {
        while (map.size > maxItems) {
            val oldest = map.values.minByOrNull { it.timestampSec }?.id ?: break
            map.remove(oldest)
        }
    }

    private fun publishLocked() {
        val now = clockSec()
        val all = map.values.toList()
        _items.value = all.sortedWith(compareByDescending<SuperChatMessage> { it.timestampSec }.thenBy { it.id })
        val active = all.filter { it.isActiveAt(now) }.sortedWith(queueComparator)
        _active.value = active
        _pinned.value = active.firstOrNull()
    }

    private companion object {
        val queueComparator: Comparator<SuperChatMessage> =
            compareByDescending<SuperChatMessage> { it.price }
                .thenBy { it.endTimeSec }
                .thenBy { it.startTimeSec }
                .thenBy { it.id }
    }
}
