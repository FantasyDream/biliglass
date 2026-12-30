package dev.biliglass.data.dynamics

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.settings.getJsonObjectIgnoringCode
import dev.biliglass.data.settings.md5Hex
import dev.biliglass.data.settings.obj
import dev.biliglass.data.settings.percentEncode
import dev.biliglass.data.settings.str
import java.util.concurrent.atomic.AtomicLong

/**
 * WBI request signing for public web endpoints. The mixin key is cached in memory and refreshed
 * after six hours; keys are never persisted or written to logs.
 */
class WbiSigner(
    private val httpClients: HttpClients,
    private val navUrl: String = "https://api.bilibili.com/x/web-interface/nav",
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val cacheMillis: Long = 6L * 60L * 60L * 1000L,
) {
    private val cachedAt = AtomicLong(0L)

    @Volatile
    private var cachedMixinKey: String? = null

    suspend fun sign(params: Map<String, String>): ApiResult<Map<String, String>> {
        val key = mixinKey() ?: return ApiResult.Failure(
            error = DomainError.ProtocolFailure("无法获取 WBI 签名密钥", "wbi-key-missing"),
            layer = FailureLayer.Protocol,
            diagnostic = "wbi-key-missing",
        )
        return ApiResult.Success(encWbi(params, key, clock() / 1_000L))
    }

    /** Best-effort signing used by endpoints that still work unsigned if key discovery fails. */
    suspend fun signOrOriginal(params: Map<String, String>): Map<String, String> =
        (sign(params) as? ApiResult.Success<Map<String, String>>)?.value ?: params

    suspend fun mixinKey(): String? {
        val now = clock()
        val cached = cachedMixinKey
        if (!cached.isNullOrBlank() && now - cachedAt.get() in 0..cacheMillis) return cached
        val result = getJsonObjectIgnoringCode(httpClients, navUrl, role = null)
        val root = (result as? ApiResult.Success<kotlinx.serialization.json.JsonObject>)?.value ?: return cached
        val data = root.obj("data")
        val wbi = data?.obj("wbi_img")
        val imgKey = extractKey(wbi?.str("img_url").orEmpty())
        val subKey = extractKey(wbi?.str("sub_url").orEmpty())
        if (imgKey.isEmpty() || subKey.isEmpty()) return cached
        val key = getMixinKey(imgKey, subKey)
        if (key.isBlank()) return cached
        cachedMixinKey = key
        cachedAt.set(now)
        return key
    }

    companion object {
        private val mixinKeyEncTab = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        )
        private val filteredChars = Regex("[!'()*]")

        fun extractKey(url: String): String =
            url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringBefore('.')

        fun getMixinKey(imgKey: String, subKey: String): String {
            val original = imgKey + subKey
            if (original.length < 64) return ""
            return buildString(32) {
                mixinKeyEncTab.forEach { index -> append(original[index]) }
            }
        }

        fun encWbi(
            params: Map<String, String>,
            mixinKey: String,
            timestampSeconds: Long = System.currentTimeMillis() / 1_000L,
        ): Map<String, String> {
            val signed = params.toMutableMap()
            signed["wts"] = timestampSeconds.toString()
            val query = signed.entries
                .sortedBy { it.key }
                .joinToString("&") { (key, value) ->
                    "${percentEncode(key)}=${percentEncode(value.replace(filteredChars, ""))}"
                }
            signed["w_rid"] = md5Hex(query + mixinKey)
            return signed
        }
    }
}
