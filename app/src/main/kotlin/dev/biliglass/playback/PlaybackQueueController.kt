package dev.biliglass.playback

import dev.biliglass.data.playback.PlaybackRepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Queue, speed, repeat and sleep-timer state with atomic JSON persistence. */
class PlaybackQueueController(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val backing = backingFor(file)
    val state: StateFlow<PlaybackQueueState> = backing.state.asStateFlow()

    suspend fun load(): PlaybackQueueState = backing.mutex.withLock {
        val loaded = runCatching {
            if (!file.isFile) PlaybackQueueState() else json.decodeFromString<PlaybackQueueState>(file.readText())
        }.getOrDefault(PlaybackQueueState()).sanitized()
        backing.state.value = loaded
        loaded
    }

    suspend fun setItems(items: List<PlaybackQueueItem>, currentIndex: Int = backing.state.value.currentIndex) {
        update { PlaybackQueuePolicy.setItems(it, items, currentIndex) }
    }

    suspend fun select(index: Int) = update { PlaybackQueuePolicy.select(it, index) }

    suspend fun next(manual: Boolean = true): QueueAdvance {
        var result: QueueAdvance = QueueAdvance.Stop
        update { current ->
            result = PlaybackQueuePolicy.next(current, manual)
            when (val advance = result) {
                is QueueAdvance.PlayItem -> current.copy(currentIndex = advance.index)
                is QueueAdvance.ReplayCurrent -> current
                QueueAdvance.Stop -> current
            }
        }
        return result
    }

    suspend fun previous(): QueueAdvance {
        var result: QueueAdvance = QueueAdvance.Stop
        update { current ->
            result = PlaybackQueuePolicy.previous(current)
            when (val advance = result) {
                is QueueAdvance.PlayItem -> current.copy(currentIndex = advance.index)
                else -> current
            }
        }
        return result
    }

    suspend fun setRepeatMode(mode: PlaybackRepeatMode) = update { it.copy(repeatMode = mode) }

    suspend fun setSpeed(speed: Float) = update { it.copy(speed = speed) }

    suspend fun setSleepTimer(minutes: Int?) = update { current ->
        if (minutes == null || minutes <= 0) {
            current.copy(timerMinutes = null, timerEndAtMillis = null)
        } else {
            val safeMinutes = minutes.coerceIn(1, 24 * 60)
            current.copy(
                timerMinutes = safeMinutes,
                timerEndAtMillis = clock() + safeMinutes * 60_000L,
            )
        }
    }

    fun timerExpired(nowMillis: Long = clock()): Boolean =
        backing.state.value.timerEndAtMillis?.let { nowMillis >= it } == true

    suspend fun clearExpiredTimer(nowMillis: Long = clock()) {
        if (timerExpired(nowMillis)) update { it.copy(timerMinutes = null, timerEndAtMillis = null) }
    }

    private suspend fun update(transform: (PlaybackQueueState) -> PlaybackQueueState): PlaybackQueueState =
        backing.mutex.withLock {
            val next = transform(backing.state.value).sanitized()
            runCatching { persist(next) }
            backing.state.value = next
            next
        }

    private fun persist(value: PlaybackQueueState) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(value))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    companion object {
        private class Backing {
            val mutex = Mutex()
            val state = MutableStateFlow(PlaybackQueueState())
        }

        private val backings = HashMap<String, Backing>()

        private fun backingFor(file: File): Backing {
            val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            return synchronized(backings) { backings.getOrPut(key) { Backing() } }
        }

        fun create(file: File): PlaybackQueueController = PlaybackQueueController(file)
    }
}
