package dev.biliglass.data.live

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.security.MessageDigest

/** Minimal WBI query signer used by search, danmu-token and live message writes. */
class LiveWbiSigner(
    private val api: ApiClient,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    @Volatile private var cachedMixinKey: String? = null
    @Volatile private var cachedDay: Long = Long.MIN_VALUE

    suspend fun sign(
        role: AccountRole,
        params: Map<String, String>,
    ): Map<String, String> {
        val mixinKey = mixinKey(role) ?: return params.toMap()
        val withTime = params.toMutableMap()
        withTime["wts"] = (clockMillis() / 1000L).toString()
        val query = withTime.toSortedMap().entries.joinToString("&") { (key, value) ->
            val cleaned = value.replace(CHR_FILTER, "")
            "${encode(key)}=${encode(cleaned)}"
        }
        withTime["w_rid"] = md5Hex(query + mixinKey)
        return withTime
    }

    private suspend fun mixinKey(role: AccountRole): String? {
        val day = clockMillis() / DAY_MILLIS
        cachedMixinKey?.takeIf { cachedDay == day }?.let { return it }
        return mutex.withLock {
            cachedMixinKey?.takeIf { cachedDay == day }?.let { return@withLock it }
            val key = fetchMixinKey(role) ?: return@withLock null
            cachedMixinKey = key
            cachedDay = day
            key
        }
    }

    private suspend fun fetchMixinKey(role: AccountRole): String? {
        val result = api.getBytes(role, path = "/x/web-interface/nav")
        val body = (result as? ApiResult.Success)?.value ?: return null
        val root = runCatching { json.parseToJsonElement(body.decodeToString()) as? JsonObject }.getOrNull()
            ?: return null
        val data = root.objectOrNull("data") ?: return null
        val wbi = data.objectOrNull("wbi_img") ?: return null
        val imgUrl = wbi.stringOrNull("img_url") ?: return null
        val subUrl = wbi.stringOrNull("sub_url") ?: return null
        val imgKey = imgUrl.substringAfterLast('/').substringBeforeLast('.')
        val subKey = subUrl.substringAfterLast('/').substringBeforeLast('.')
        val raw = imgKey + subKey
        if (raw.length <= (MIXIN_TABLE.maxOrNull() ?: 0)) return null
        return buildString(MIXIN_TABLE.size) {
            MIXIN_TABLE.forEach { index -> append(raw[index]) }
        }
    }

    companion object {
        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
        private val CHR_FILTER = Regex("[!'()*]")
        private val MIXIN_TABLE = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        )
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun encode(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

        private fun md5Hex(value: String): String =
            MessageDigest.getInstance("MD5")
                .digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
