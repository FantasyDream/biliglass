package dev.biliglass.feature.video.player

/** Belongs to one part only. The end is exclusive, including when it is the end of the video. */
data class PlaybackInterval(val cid: Long, val startMs: Long, val endMs: Long, val loop: Boolean) {
    fun redirect(currentCid: Long, at: Long, ended: Boolean): Long? = when {
        cid != currentCid -> null
        loop && (ended || at !in startMs until endMs) -> startMs
        !loop && at in startMs until endMs -> endMs
        else -> null
    }
}

internal fun heatPeaks(samples: List<Float>, duration: Long, stepMs: Long): List<Long> {
    if (duration <= 0 || stepMs <= 0 || samples.size < 3 || samples.minOrNull() == samples.maxOrNull()) return emptyList()
    val gap = (duration / 12).coerceIn(3000L, 60000L)
    val result = mutableListOf<Long>()
    val floor = samples.sorted()[samples.size / 2] * .7f
    samples.indices.filter { i ->
        samples[i] > floor && samples[i] > (samples.getOrNull(i - 1) ?: 0f) &&
            samples[i] >= (samples.getOrNull(i + 1) ?: 0f)
    }.sortedByDescending { samples[it] }.forEach { i ->
        val time = stepMs * i
        if (result.size < 6 && result.none { kotlin.math.abs(it - time) < gap }) result.add(time)
    }
    return result.sorted()
}

internal fun seekDragPosition(anchor: Long, delta: Float, width: Int, duration: Long, precise: Boolean): Long {
    if (width <= 0 || duration <= 0) return 0
    val span = if (precise) (duration / 5).coerceAtMost(90_000L) else duration
    return (anchor + (delta.toDouble() / width * span).toLong()).coerceIn(0, duration)
}
