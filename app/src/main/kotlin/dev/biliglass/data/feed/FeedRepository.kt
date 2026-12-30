package dev.biliglass.data.feed

import dev.biliglass.data.common.DomainException
import dev.biliglass.data.common.PageSlice
import dev.biliglass.data.common.RequestScope
import dev.biliglass.data.common.toDomainError
import dev.biliglass.data.storage.CachePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FeedRepository(
    private val source: FeedSource,
    private val cache: FeedLocalStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val cacheMutex = Mutex()
    private val cacheGenerations = mutableMapOf<String, Long>()

    val hasCache: Boolean get() = cache != null

    /** Returns a fresh, account-partitioned snapshot for stale-while-revalidate first paint. */
    suspend fun loadCached(scope: RequestScope): PageSlice<FeedItem>? {
        val store = cache ?: return null
        val owner = CachePolicy.feedOwner(scope)
        val queryKey = CachePolicy.normalizeQueryKey(scope.queryKey)
        val snapshot = runCatching { store.load(owner, queryKey) }.getOrNull() ?: return null
        if (snapshot.items.isEmpty()) return null
        if (CachePolicy.isExpired(snapshot.updatedAt, clock(), CachePolicy.FeedSnapshotTtlMillis)) return null
        cacheMutex.withLock {
            cacheGenerations[cacheKey(owner, queryKey)] = snapshot.generation
        }
        return snapshot.toPageSlice()
    }

    suspend fun loadPage(scope: RequestScope, cursor: String?, limit: Int = 20): Result<FeedPage> =
        try {
            val page = source.load(scope, cursor, limit)
            try {
                persistCache(scope, cursor, page)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Cache corruption or disk pressure must never hide a successful network page.
            }
            Result.success(page)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(DomainException(error.toDomainError()))
        }

    private suspend fun persistCache(scope: RequestScope, cursor: String?, page: FeedPage) {
        val store = cache ?: return
        val owner = CachePolicy.feedOwner(scope)
        val queryKey = CachePolicy.normalizeQueryKey(scope.queryKey)
        val key = cacheKey(owner, queryKey)
        cacheMutex.withLock {
            if (cursor == null) {
                val storedGeneration = runCatching { store.load(owner, queryKey)?.generation }.getOrNull() ?: 0L
                val generation = maxOf(storedGeneration, cacheGenerations[key] ?: 0L) + 1L
                store.replaceSnapshot(
                    owner = owner,
                    queryKey = queryKey,
                    generation = generation,
                    items = page.items,
                    nextCursor = page.nextCursor,
                    hasMore = page.hasMore,
                )
                cacheGenerations[key] = generation
            } else {
                val expected = cacheGenerations[key]
                    ?: runCatching { store.load(owner, queryKey)?.generation }.getOrNull()
                    ?: return@withLock
                store.appendPage(
                    owner = owner,
                    queryKey = queryKey,
                    expectedGeneration = expected,
                    items = page.items,
                    nextCursor = page.nextCursor,
                    hasMore = page.hasMore,
                )
            }
        }
    }

    private fun cacheKey(owner: String, queryKey: String): String = "$owner\u0000$queryKey"
}
