package dev.biliglass.data.download

import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.playback.PlayerInfoSource
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.video.VideoExtras
import dev.biliglass.data.video.VideoExtrasRepository

/** Resolves per-part player metadata without making it a download prerequisite. */
fun interface OfflineDownloadMetadataResolver {
    suspend fun resolve(contentId: String, cid: Long, role: AccountRole): VideoExtras?
}

internal class PlayerDownloadMetadataResolver(
    private val api: ApiClient,
    private val wbiSigner: WbiSigner?,
    private val extrasRepository: VideoExtrasRepository,
) : OfflineDownloadMetadataResolver {
    override suspend fun resolve(contentId: String, cid: Long, role: AccountRole): VideoExtras? {
        if (cid <= 0L) return null
        val identity = contentId.trim()
        val query = when {
            identity.startsWith("BV", ignoreCase = true) -> mapOf("bvid" to identity)
            else -> mapOf(
                "aid" to (identity.toLongOrNull()?.takeIf { it > 0L }?.toString() ?: return null),
            )
        } + ("cid" to cid.toString())
        // Each part gets a single-use source so concurrent page enrichment never shares a mutex.
        val result = PlayerInfoSource(api, wbiSigner)
            .load(role, query, PlayerInfoSource.Consumer.Chapters)
        val envelope = (result as? ApiResult.Success<ApiEnvelope>)?.value ?: return null
        return extrasRepository.playerMetadata(envelope)
    }
}

internal fun playerDownloadMetadataResolver(
    api: ApiClient,
    httpClients: HttpClients,
): OfflineDownloadMetadataResolver {
    val wbiSigner = WbiSigner(httpClients)
    return PlayerDownloadMetadataResolver(
        api = api,
        wbiSigner = wbiSigner,
        extrasRepository = VideoExtrasRepository(api),
    )
}
