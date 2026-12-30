package dev.biliglass.data.danmaku

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class DanmakuSegmentRequest(
    val cid: Long,
    val generation: Long,
    val segmentIndex: Int,
    val positionInSegmentMs: Long,
    val prefetch: Boolean,
)

/** 6-minute segment window and generation-aware cache metadata for the media clock. */
class DanmakuSegmentStateMachine(
    private val segmentDurationMs: Long = SEGMENT_DURATION_MS,
    private val prefetchLeadMs: Long = PREFETCH_LEAD_MS,
) {
    private var activeCid: Long = -1L
    private var activeGeneration: Long = -1L
    private val cache = LinkedHashMap<String, List<DanmakuItem>>()
    private val inFlight = mutableSetOf<String>()
    private val failedAt = HashMap<String, Long>()
    private var currentSegment: Int = 1

    fun reset(cid: Long, generation: Long = 0L) {
        if (cid == activeCid && generation == activeGeneration) return
        activeCid = cid
        activeGeneration = generation
        cache.clear()
        inFlight.clear()
        failedAt.clear()
        currentSegment = 1
    }

    fun onPosition(
        cid: Long,
        positionMs: Long,
        generation: Long,
    ): List<DanmakuSegmentRequest> {
        reset(cid, generation)
        if (cid <= 0L) return emptyList()
        val position = positionMs.coerceAtLeast(0L)
        val segment = ((position / segmentDurationMs).toInt() + 1).coerceAtLeast(1)
        currentSegment = segment
        val requests = mutableListOf<DanmakuSegmentRequest>()
        val inSegment = position % segmentDurationMs
        if (shouldRequest(cid, generation, segment)) {
            requests.add(DanmakuSegmentRequest(cid, generation, segment, inSegment, prefetch = false))
        }
        if (segment > 1 && inSegment <= prefetchLeadMs) {
            val previous = segment - 1
            if (shouldRequest(cid, generation, previous)) {
                requests.add(DanmakuSegmentRequest(cid, generation, previous, segmentDurationMs, prefetch = true))
            }
        }
        if (inSegment >= segmentDurationMs - prefetchLeadMs) {
            val next = segment + 1
            if (shouldRequest(cid, generation, next)) {
                requests.add(DanmakuSegmentRequest(cid, generation, next, 0L, prefetch = true))
            }
        }
        return requests
    }

    fun markLoaded(cid: Long, generation: Long, segment: Int, items: List<DanmakuItem>): Boolean {
        if (cid != activeCid || generation != activeGeneration) return false
        val key = key(cid, generation, segment)
        inFlight.remove(key)
        failedAt.remove(key)
        cache[key] = items
        return true
    }

    fun markFailed(cid: Long, generation: Long, segment: Int) {
        val key = key(cid, generation, segment)
        inFlight.remove(key)
        failedAt[key] = System.currentTimeMillis()
    }

    fun cached(cid: Long, generation: Long, segment: Int): List<DanmakuItem>? =
        cache[key(cid, generation, segment)]

    fun currentSegment(): Int = currentSegment

    fun visibleItems(cid: Long, generation: Long, positionMs: Long): List<DanmakuItem> {
        if (cid != activeCid || generation != activeGeneration) return emptyList()
        val safePosition = positionMs.coerceAtLeast(0L)
        val segment = ((safePosition / segmentDurationMs).toInt() + 1).coerceAtLeast(1)
        val candidates = buildList {
            if (segment > 1) addAll(cache[key(cid, generation, segment - 1)].orEmpty())
            addAll(cache[key(cid, generation, segment)].orEmpty())
            addAll(cache[key(cid, generation, segment + 1)].orEmpty())
        }
        val windowStart = (safePosition - VISIBLE_LOOKBACK_MS).coerceAtLeast(0L)
        val windowEnd = safePosition + VISIBLE_LOOKAHEAD_MS
        return candidates
            .asSequence()
            .filter { it.progressMs in windowStart..windowEnd }
            .distinctBy { if (it.id != 0L) it.id else (it.progressMs shl 16) xor it.content.hashCode().toLong() }
            .sortedWith(compareBy<DanmakuItem> { it.progressMs }.thenBy { it.id })
            .toList()
    }

    fun cacheSize(): Int = cache.size

    private fun shouldRequest(cid: Long, generation: Long, segment: Int): Boolean {
        val key = key(cid, generation, segment)
        if (cache.containsKey(key) || key in inFlight) return false
        val lastFailure = failedAt[key]
        if (lastFailure != null && System.currentTimeMillis() - lastFailure < RETRY_COOLDOWN_MS) return false
        return inFlight.add(key)
    }

    private fun key(cid: Long, generation: Long, segment: Int): String = "$cid:$generation:$segment"

    companion object {
        const val SEGMENT_DURATION_MS = 6L * 60L * 1000L
        const val PREFETCH_LEAD_MS = 30_000L
        private const val VISIBLE_LOOKBACK_MS = 30_000L
        private const val VISIBLE_LOOKAHEAD_MS = 30_000L
        private const val RETRY_COOLDOWN_MS = 3_000L
    }
}

/** Offline-friendly public segment read/write API used by downloads and the online controller. */
class DanmakuSegmentStore(
    private val directory: File,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun save(cid: Long, segmentIndex: Int, items: List<DanmakuItem>) {
        if (cid <= 0L || segmentIndex <= 0) return
        val file = fileFor(cid, segmentIndex)
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString(items))
            if (!temp.renameTo(file)) {
                file.writeText(temp.readText())
                temp.delete()
            }
        }
    }

    fun load(cid: Long, segmentIndex: Int): List<DanmakuItem>? = runCatching {
        val file = fileFor(cid, segmentIndex)
        if (!file.isFile) null else json.decodeFromString<List<DanmakuItem>>(file.readText())
    }.getOrNull()

    fun deleteCid(cid: Long) {
        if (cid <= 0L) return
        directory.listFiles()?.filter { it.name.startsWith("${cid}_") }?.forEach { it.delete() }
    }

    private fun fileFor(cid: Long, segmentIndex: Int): File = File(directory, "${cid}_$segmentIndex.json")
}
