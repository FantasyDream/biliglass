package dev.biliglass.data.storage

import dev.biliglass.data.common.RequestScope

/** Shared retention, ownership and relative-path rules for local persistence. */
object CachePolicy {
    const val FeedSnapshotTtlMillis: Long = 24L * 60 * 60 * 1000
    const val WatchProgressTtlMillis: Long = 90L * 24 * 60 * 60 * 1000
    const val PendingActionTtlMillis: Long = 7L * 24 * 60 * 60 * 1000
    const val MaxFeedEntriesPerSnapshot: Int = 1_000
    const val MaxRecentWatchItems: Int = 200
    const val MaxPendingActionsPerOwner: Int = 200

    fun accountOwner(accountId: Long?): String = accountId?.let { "user:$it" } ?: "anon"

    fun feedOwner(scope: RequestScope): String = "${scope.role}:${scope.accountId ?: "anon"}"

    fun normalizeQueryKey(raw: String): String =
        raw.trim().ifEmpty { "default" }.take(128)

    fun isExpired(updatedAt: Long, now: Long, ttlMillis: Long): Boolean =
        updatedAt > 0L && now - updatedAt > ttlMillis

    /**
     * Download/attachment rows only store paths relative to the managed media root. Absolute
     * paths, drive prefixes and parent traversal are rejected so a corrupted row can never escape.
     */
    fun normalizeRelativePath(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("/") || trimmed.startsWith("\\")) return null
        if (Regex("^[A-Za-z]:").containsMatchIn(trimmed)) return null
        val normalized = trimmed.replace('\\', '/')
        val segments = normalized.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return segments.joinToString("/")
    }

    fun downloadTempDir(taskId: String): String = "temp/$taskId"

    fun downloadFinalDir(contentKind: String, contentId: String): String =
        "completed/$contentKind/${contentId.replace(Regex("[^A-Za-z0-9._-]"), "_")}"
}
