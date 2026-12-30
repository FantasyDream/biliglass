package dev.biliglass.data.settings

import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.Redaction
import dev.biliglass.data.storage.LogLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class DiagnosticLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

object DiagnosticRedactor {
    private val headerPattern = Regex(
        "(?i)\\b(cookie|set-cookie|authorization|proxy-authorization)\\s*[:=]\\s*[^,\\n\\r;]+",
    )
    private val bearerPattern = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+")
    private val bareQueryPattern = Regex(
        "(?i)\\b(SESSDATA|bili_jct|access_key|a-access-key|access_token|refresh_token|csrf|csrf_token|token|sign|signature|w_rid|wts|key)=([^&\\s;]+)",
    )
    private val secretAssignmentPattern = Regex(
        "(?i)\\b(password|passwd|api_key|apikey|secret|access_key|a-access-key)\\s*[:=]\\s*[^\\s,;&]+",
    )

    /** Applies URL query redaction plus header/bearer redaction for arbitrary log lines. */
    fun sanitize(raw: String, redactUrl: (String) -> String = Redaction::redactUrl): String {
        var value = redactUrl(raw)
        value = headerPattern.replace(value) { match -> "${match.groupValues[1]}=[REDACTED]" }
        value = bearerPattern.replace(value, "Bearer [REDACTED]")
        value = bareQueryPattern.replace(value) { match -> "${match.groupValues[1]}=[REDACTED]" }
        value = secretAssignmentPattern.replace(value) { match -> "${match.groupValues[1]}=[REDACTED]" }
        return value
    }
}

/** Thread-safe in-memory ring buffer. Messages pass through an injectable redactor before storage. */
class DiagnosticsRepository(
    private val redactor: (String) -> String = { DiagnosticRedactor.sanitize(it) },
    private val maxEntries: Int = 500,
    private val maxMessageLength: Int = 4_000,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val nextId = AtomicLong(0)
    private val buffer = ArrayDeque<DiagnosticLogEntry>()
    private val _entries = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticLogEntry>> = _entries.asStateFlow()
    @Volatile private var loggingEnabled: Boolean = true
    @Volatile private var minimumLevel: LogLevel = LogLevel.Debug

    fun configure(enabled: Boolean, level: LogLevel) {
        loggingEnabled = enabled
        minimumLevel = level
    }

    fun log(level: LogLevel, tag: String, message: String) {
        if (!loggingEnabled || level.priority() < minimumLevel.priority()) return
        val safeMessage = redactor(message).take(maxMessageLength)
        val entry = DiagnosticLogEntry(
            id = nextId.incrementAndGet(),
            timestampMillis = clock(),
            level = level,
            tag = tag.take(64),
            message = safeMessage,
        )
        val snapshot = synchronized(lock) {
            if (maxEntries > 0) {
                while (buffer.size >= maxEntries) buffer.removeFirst()
                buffer.addLast(entry)
            }
            buffer.toList()
        }
        _entries.value = snapshot
    }

    fun error(tag: String, message: String) = log(LogLevel.Error, tag, message)

    fun warn(tag: String, message: String) = log(LogLevel.Warn, tag, message)

    fun info(tag: String, message: String) = log(LogLevel.Info, tag, message)

    fun debug(tag: String, message: String) = log(LogLevel.Debug, tag, message)

    fun clear() {
        synchronized(lock) { buffer.clear() }
        _entries.value = emptyList()
    }

    fun snapshotText(minLevel: LogLevel = LogLevel.Debug): String =
        entries.value.filter { it.level.priority() >= minLevel.priority() }.joinToString("\n") { entry ->
            "[${entry.timestampMillis}] ${entry.level.label}/${entry.tag}: ${entry.message}"
        }

    companion object {
        val Shared: DiagnosticsRepository by lazy { DiagnosticsRepository() }
    }
}

private fun LogLevel.priority(): Int = when (this) {
    LogLevel.Error -> 3
    LogLevel.Warn -> 2
    LogLevel.Info -> 1
    LogLevel.Debug -> 0
}

data class SpeedEndpoint(
    val id: String,
    val label: String,
    val url: String,
)

data class SpeedProgress(
    val bytesRead: Long,
    val totalBytes: Long?,
    val elapsedMillis: Long,
)

sealed interface SpeedTestResult {
    data class Success(
        val url: String,
        val statusCode: Int,
        val latencyMillis: Long,
        val durationMillis: Long,
        val bytesRead: Long,
        val bytesPerSecond: Double,
    ) : SpeedTestResult

    data class Failure(
        val url: String,
        val message: String,
    ) : SpeedTestResult
}

object SpeedFormat {
    fun latency(millis: Long): String = when {
        millis < 1_000 -> "$millis ms"
        else -> String.format(Locale.US, "%.2f s", millis / 1_000.0)
    }

    fun throughput(bytesPerSecond: Double): String = when {
        bytesPerSecond >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.2f MiB/s", bytesPerSecond / (1024.0 * 1024.0))
        bytesPerSecond >= 1024.0 -> String.format(Locale.US, "%.1f KiB/s", bytesPerSecond / 1024.0)
        else -> String.format(Locale.US, "%.0f B/s", bytesPerSecond)
    }

    fun bytes(count: Long): String = when {
        count >= 1024L * 1024L -> String.format(Locale.US, "%.2f MiB", count / (1024.0 * 1024.0))
        count >= 1024L -> String.format(Locale.US, "%.1f KiB", count / 1024.0)
        else -> "$count B"
    }
}

/**
 * Measures latency and throughput over the app's existing OkHttp download client. Cancelling the
 * coroutine cancels the underlying OkHttp call.
 */
class NetworkSpeedTester(
    private val httpClients: HttpClients,
    val endpoints: List<SpeedEndpoint> = defaultEndpoints(),
    private val maxBytes: Long = 2L * 1024L * 1024L,
) {
    suspend fun test(
        url: String,
        byteLimit: Long = maxBytes,
        onProgress: (SpeedProgress) -> Unit = {},
    ): SpeedTestResult {
        val parsed = runCatching { url.toHttpUrlOrNull() }.getOrNull()
            ?: return SpeedTestResult.Failure(url, "测速地址无效")
        val limit = byteLimit.coerceIn(1L, 32L * 1024L * 1024L)
        val request = Request.Builder()
            .url(parsed)
            .get()
            .header("Accept", "*/*")
            .header("User-Agent", "BiliGlass-SpeedTest/1.0")
            .build()
        val call = httpClients.download.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            val startedNanos = System.nanoTime()
            continuation.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        val message = when (e) {
                            is SocketTimeoutException -> "连接超时"
                            is UnknownHostException, is ConnectException -> "网络不可用"
                            else -> "测速请求失败"
                        }
                        continuation.resume(SpeedTestResult.Failure(url, message))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!response.isSuccessful) {
                            if (continuation.isActive) {
                                continuation.resume(SpeedTestResult.Failure(url, "服务返回 HTTP ${response.code}"))
                            }
                            return
                        }
                        val body = response.body
                        val total = body?.contentLength()?.takeIf { it > 0L }
                        val stream = body?.byteStream()
                        var bytes = 0L
                        var firstByteNanos = 0L
                        val chunk = ByteArray(16 * 1024)
                        try {
                            if (stream != null) {
                                while (bytes < limit) {
                                    if (!continuation.isActive) return
                                    val read = stream.read(chunk, 0, minOf(chunk.size.toLong(), limit - bytes).toInt())
                                    if (read <= 0) break
                                    if (firstByteNanos == 0L) firstByteNanos = System.nanoTime()
                                    bytes += read
                                    val elapsedMillis = (System.nanoTime() - startedNanos) / 1_000_000L
                                    onProgress(SpeedProgress(bytesRead = bytes, totalBytes = total, elapsedMillis = elapsedMillis))
                                }
                            }
                        } catch (cancelled: IOException) {
                            if (call.isCanceled() || !continuation.isActive) return
                            if (continuation.isActive) {
                                continuation.resume(SpeedTestResult.Failure(url, "读取测速响应失败"))
                            }
                            return
                        }
                        if (!continuation.isActive) return
                        val endedNanos = System.nanoTime()
                        val durationNanos = (endedNanos - startedNanos).coerceAtLeast(1L)
                        val latencyNanos = (firstByteNanos.takeIf { it > 0L } ?: endedNanos) - startedNanos
                        val bytesPerSecond = bytes * 1_000_000_000.0 / durationNanos.toDouble()
                        continuation.resume(
                            SpeedTestResult.Success(
                                url = url,
                                statusCode = response.code,
                                latencyMillis = latencyNanos.coerceAtLeast(0L) / 1_000_000L,
                                durationMillis = durationNanos / 1_000_000L,
                                bytesRead = bytes,
                                bytesPerSecond = bytesPerSecond,
                            ),
                        )
                    }
                }
            })
        }
    }

    companion object {
        fun defaultEndpoints(): List<SpeedEndpoint> = listOf(
            SpeedEndpoint("api", "Bilibili API", "https://api.bilibili.com/x/web-interface/nav"),
            SpeedEndpoint("web", "Bilibili Web", "https://www.bilibili.com/"),
            SpeedEndpoint("app", "Bilibili App API", "https://app.bilibili.com/x/v2/space"),
        )
    }
}

data class UpdateInfo(
    val version: String,
    val name: String,
    val notes: String,
    val releaseUrl: String?,
    val downloadUrl: String?,
    val publishedAt: String?,
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String, val latestVersion: String) : UpdateCheckResult

    data class Available(val currentVersion: String, val info: UpdateInfo) : UpdateCheckResult

    data class Offline(val message: String) : UpdateCheckResult

    data class Failed(val message: String) : UpdateCheckResult
}

object UpdateCheckCenter {
    private val _lastResult = MutableStateFlow<UpdateCheckResult?>(null)
    val lastResult: StateFlow<UpdateCheckResult?> = _lastResult.asStateFlow()

    fun publish(result: UpdateCheckResult?) {
        _lastResult.value = result
    }
}

object VersionComparator {
    fun compare(current: String, latest: String): Int {
        val left = parse(current)
        val right = parse(latest)
        val size = maxOf(left.size, right.size)
        for (index in 0 until size) {
            val a = left.getOrElse(index) { 0 }
            val b = right.getOrElse(index) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    private fun parse(raw: String): List<Int> =
        raw.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.', '_', ' ')
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
}

/** Reads GitHub Release metadata or a small custom JSON document; never downloads or installs. */
class UpdateChecker(
    private val httpClients: HttpClients,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun check(currentVersion: String, url: String): UpdateCheckResult {
        val rawUrl = url.trim()
        if (rawUrl.isEmpty()) return UpdateCheckResult.Failed("尚未配置更新检查地址")
        if (!rawUrl.startsWith("https://") && !rawUrl.startsWith("http://")) {
            return UpdateCheckResult.Failed("更新地址只支持 http/https")
        }
        val request = Request.Builder()
            .url(rawUrl)
            .get()
            .header("Accept", "application/vnd.github+json, application/json")
            .header("User-Agent", "BiliGlass/${currentVersion.replace(Regex("[^A-Za-z0-9._-]"), "")}")
            .build()
        return withContext(Dispatchers.IO) {
            val call = httpClients.download.newCall(request)
            call.timeout().timeout(15, TimeUnit.SECONDS)
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext if (response.code == 404) {
                            UpdateCheckResult.Failed("更新服务未找到发布信息")
                        } else {
                            UpdateCheckResult.Failed("更新服务返回 HTTP ${response.code}")
                        }
                    }
                    val body = response.body?.string().orEmpty()
                    val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                        ?: return@withContext UpdateCheckResult.Failed("更新服务返回的数据格式无效")
                    val info = parseInfo(root) ?: return@withContext UpdateCheckResult.Failed("更新信息缺少版本号")
                    if (VersionComparator.compare(currentVersion, info.version) < 0) {
                        UpdateCheckResult.Available(currentVersion, info)
                    } else {
                        UpdateCheckResult.UpToDate(currentVersion, info.version)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                when (error) {
                    is SocketTimeoutException -> UpdateCheckResult.Offline("检查更新超时，当前版本仍可正常使用")
                    is UnknownHostException, is ConnectException, is IOException ->
                        UpdateCheckResult.Offline("当前离线，无法检查更新；当前版本仍可正常使用")
                    else -> UpdateCheckResult.Failed("检查更新失败")
                }
            }
        }
    }

    private fun parseInfo(root: JsonObject): UpdateInfo? {
        val version = root.str("tag_name")?.takeIf { it.isNotBlank() }
            ?: root.str("version")?.takeIf { it.isNotBlank() }
            ?: root.str("latest_version")?.takeIf { it.isNotBlank() }
            ?: return null
        val assets = root.arr("assets")
        val apk = assets?.mapNotNull { it as? JsonObject }?.firstOrNull { asset ->
            val name = asset.str("name").orEmpty().lowercase()
            name.endsWith(".apk")
        }
        val downloadUrl = apk?.str("browser_download_url")
            ?: root.str("download_url")
            ?: root.str("apk_url")
        val releaseUrl = root.str("html_url") ?: root.str("release_url") ?: root.str("url")
        return UpdateInfo(
            version = version,
            name = root.str("name") ?: root.str("title") ?: version,
            notes = root.str("body") ?: root.str("notes") ?: root.str("changelog") ?: "",
            releaseUrl = releaseUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
            downloadUrl = downloadUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
            publishedAt = root.str("published_at") ?: root.str("created_at"),
        )
    }
}

private fun String.toHttpUrlOrNull(): HttpUrl? = runCatching { toHttpUrl() }.getOrNull()
