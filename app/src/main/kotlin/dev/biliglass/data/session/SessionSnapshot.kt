package dev.biliglass.data.session

import dev.biliglass.data.common.RequestScope

/**
 * The four account slots used by the app. History resolves to the heartbeat slot when logged in,
 * otherwise it falls back to Main. Anonymous is represented by a null account id.
 */
enum class AccountRole(val key: String, val label: String) {
    Main("main", "主账号"),
    Recommend("recommend", "推荐"),
    Video("video", "视频取流"),
    History("history", "观看记录"),
    ;

    companion object {
        fun fromKey(key: String): AccountRole? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Account credentials kept only in memory after decryption. Never put these values into URLs,
 * logs, crash reports, or plain-text persistence.
 */
data class AccountCredentials(
    val accountId: Long,
    val cookies: Map<String, String> = emptyMap(),
    val accessKey: String? = null,
    val refreshToken: String? = null,
    val buvid: String? = null,
) {
    init {
        require(accountId > 0) { "accountId must be positive" }
    }

    fun cookieHeader(): String? =
        cookies.entries
            .sortedBy { it.key }
            .joinToString("; ") { "${it.key}=${it.value}" }
            .ifEmpty { null }

    override fun toString(): String =
        "AccountCredentials(accountId=$accountId, cookies=${cookies.size} entries [REDACTED], " +
            "accessKey=${if (accessKey != null) "[REDACTED]" else "null"}, " +
            "refreshToken=${if (refreshToken != null) "[REDACTED]" else "null"}, " +
            "buvid=${if (buvid != null) "[REDACTED]" else "null"})"
}

/**
 * Immutable identity bound to a request when it is sent. A snapshot remains unchanged even when
 * the account store is mutated concurrently; epoch changes mark it stale.
 */
data class SessionSnapshot(
    val role: AccountRole,
    val accountId: Long?,
    val epoch: Long,
    val credentials: AccountCredentials? = null,
    val resolvedFrom: AccountRole = role,
) {
    init {
        require((accountId == null) == (credentials == null)) { "credentials must match accountId" }
        if (credentials != null) {
            require(credentials.accountId == accountId) { "credentials must match accountId" }
        }
    }

    val isAnonymous: Boolean get() = accountId == null
    val isAuthenticated: Boolean get() = accountId != null

    fun scope(queryKey: String = ""): RequestScope =
        RequestScope(
            role = role.key,
            accountId = accountId,
            sessionEpoch = epoch,
            queryKey = queryKey,
        )

    fun cachePartition(queryKey: String = ""): String = CachePartition.key(scope(queryKey))

    override fun toString(): String =
        "SessionSnapshot(role=$role, accountId=${accountId ?: "anon"}, epoch=$epoch, " +
            "resolvedFrom=$resolvedFrom, credentials=${if (credentials != null) "[REDACTED]" else "null"})"
}

/** Cache keys must partition by role, identity and epoch so stale sessions cannot be reused. */
object CachePartition {
    fun key(scope: RequestScope): String =
        "${scope.role}:${scope.accountId ?: "anon"}:${scope.sessionEpoch}:${scope.queryKey}"

    fun key(snapshot: SessionSnapshot, queryKey: String = ""): String = key(snapshot.scope(queryKey))
}
