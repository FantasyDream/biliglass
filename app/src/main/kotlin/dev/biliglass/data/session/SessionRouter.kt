package dev.biliglass.data.session

import dev.biliglass.data.common.RequestScope

/** Resolves the role-specific immutable identity used by a request and its cache partition. */
class SessionRouter(
    val store: AccountStore,
) {
    fun snapshot(role: AccountRole): SessionSnapshot = store.snapshot(role)

    fun scope(role: AccountRole, queryKey: String = ""): RequestScope = snapshot(role).scope(queryKey)

    fun cachePartition(role: AccountRole, queryKey: String = ""): String =
        CachePartition.key(snapshot(role), queryKey)

    fun isCurrent(snapshot: SessionSnapshot): Boolean = store.isCurrent(snapshot)
}
