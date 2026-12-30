package dev.biliglass.navigation

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Resolves opaque b23.tv share links by reading only HTTP redirect Location headers. No cookies
 * are attached and non-Bilibili redirect targets are discarded so link previews cannot leak data.
 */
object B23Resolver {
    private const val MaxHops = 3

    fun isShortLink(raw: String): Boolean {
        val host = runCatching { URI(raw.trim()).host?.lowercase() }.getOrNull() ?: return false
        return host == "b23.tv" || host == "bili2233.cn" ||
            host.endsWith(".b23.tv") || host.endsWith(".bili2233.cn")
    }

    /** Pure redirect target resolution for tests and relative Location headers. */
    fun resolveLocation(currentUrl: String, location: String?): String? {
        val target = location?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val resolved = runCatching { URI(currentUrl).resolve(target).toString() }.getOrNull() ?: return null
        val scheme = runCatching { URI(resolved).scheme?.lowercase() }.getOrNull()
        val host = runCatching { URI(resolved).host?.lowercase() }.getOrNull()
        if (scheme != "http" && scheme != "https") return null
        if (host == null) return null
        val allowed = host == "bilibili.com" || host.endsWith(".bilibili.com") ||
            host == "bilibili.cn" || host.endsWith(".bilibili.cn") ||
            host == "bilibili.tv" || host.endsWith(".bilibili.tv") ||
            host == "b23.tv" || host.endsWith(".b23.tv") ||
            host == "bili2233.cn" || host.endsWith(".bili2233.cn")
        return if (allowed) resolved else null
    }

    suspend fun resolve(
        raw: String,
        fetchLocation: suspend (String) -> String? = { defaultFetchLocation(it) },
    ): String? {
        var current = raw.trim()
        if (!isShortLink(current)) return null
        repeat(MaxHops) {
            val location = fetchLocation(current) ?: return null
            val next = resolveLocation(current, location) ?: return null
            if (!isShortLink(next)) return next
            current = next
        }
        return null
    }

    private suspend fun defaultFetchLocation(url: String): String? = withContext(Dispatchers.IO) {
        val connection = runCatching {
            (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 5_000
                readTimeout = 5_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "*/*")
            }
        }.getOrNull() ?: return@withContext null
        try {
            val code = connection.responseCode
            if (code in 300..399) connection.getHeaderField("Location")?.takeIf { it.isNotBlank() } else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { connection.disconnect() }
        }
    }
}
