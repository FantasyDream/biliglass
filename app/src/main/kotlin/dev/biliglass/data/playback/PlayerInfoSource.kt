package dev.biliglass.data.playback

import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Scoped to one video screen. Share a successful response once with the other consumer. */
class PlayerInfoSource(private val api: ApiClient, private val signer: WbiSigner?) {
    internal enum class Consumer { Chapters, Subtitles }

    private data class Reply(
        val role: AccountRole,
        val query: Map<String, String>,
        val consumer: Consumer,
        val result: ApiResult.Success<ApiEnvelope>,
        val created: Long = System.nanoTime(),
    )

    private val mutex = Mutex()
    private var last: Reply? = null

    internal suspend fun load(
        role: AccountRole,
        query: Map<String, String>,
        consumer: Consumer,
    ): ApiResult<ApiEnvelope> = mutex.withLock {
        val previous = last
        last = null
        if (previous != null && previous.role == role && previous.query == query &&
            previous.consumer != consumer && System.nanoTime() - previous.created < 15_000_000_000L
        ) return@withLock previous.result

        val result = api.getEnvelope(
            role = role,
            path = "/x/player/wbi/v2",
            query = signer?.signOrOriginal(query) ?: query,
            queryKey = "player-info:" + query["cid"],
            headers = webHeaders,
        )
        if (result is ApiResult.Success) last = Reply(role, query, consumer, result)
        result
    }

    internal companion object {
        val webHeaders = mapOf(
            "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        )
    }
}
