package dev.biliglass.data.offline

data class DownloadConcurrencyPolicy(
    val maxConcurrent: Int = 2,
    val lowMemoryMaxConcurrent: Int = 1,
    val reserveBytes: Long = 64L * 1024L * 1024L,
) {
    init {
        require(maxConcurrent >= 1) { "maxConcurrent must be at least 1" }
        require(lowMemoryMaxConcurrent >= 1) { "lowMemoryMaxConcurrent must be at least 1" }
        require(reserveBytes >= 0L) { "reserveBytes must not be negative" }
    }

    fun effectiveLimit(foregroundBufferingLow: Boolean): Int =
        if (foregroundBufferingLow) minOf(maxConcurrent, lowMemoryMaxConcurrent) else maxConcurrent

    fun hasEnoughSpace(usableBytes: Long, requiredBytes: Long): Boolean {
        if (usableBytes <= 0L) return false
        val needed = requiredBytes.coerceAtLeast(0L) + reserveBytes
        return usableBytes >= needed
    }
}
