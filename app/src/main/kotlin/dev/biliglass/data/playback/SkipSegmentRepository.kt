package dev.biliglass.data.playback

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import dev.biliglass.playback.PlayableClipSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

@Serializable
data class SkipSegment(
    val startMs: Long,
    val endMs: Long,
    val category: String,
    val uuid: String = "",
    val videoDurationMs: Long = 0L,
    val actionType: String? = null,
    val votes: Int? = null,
) {
    val isValid: Boolean get() = startMs >= 0L && endMs > startMs
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

data class SkipSettings(
    val enabled: Boolean = true,
    val autoSkip: Boolean = true,
    val notify: Boolean = true,
    val categories: Set<String> = DEFAULT_CATEGORIES,
) {
    companion object {
        val DEFAULT_CATEGORIES = setOf(
            "intro",
            "outro",
            "sponsor",
            "selfpromo",
            "interaction",
            "music_offtopic",
        )
    }
}

sealed interface SkipDecision {
    data class SkipTo(val positionMs: Long, val segment: SkipSegment, val automatic: Boolean) : SkipDecision
    data class Prompt(val segment: SkipSegment) : SkipDecision
    data object None : SkipDecision
}

sealed interface SkipReportOutcome {
    data class Submitted(val segments: List<SkipSegment>) : SkipReportOutcome
    data class Unavailable(val reason: String) : SkipReportOutcome
    data class Failed(val reason: String) : SkipReportOutcome
}

interface SponsorBlockReporter {
    suspend fun submit(
        bvid: String,
        cid: Long,
        durationMs: Long,
        segment: SkipSegment,
        userId: String,
        userAgent: String,
    ): SkipReportOutcome

    suspend fun markViewed(uuid: String): SkipReportOutcome =
        SkipReportOutcome.Unavailable("当前 SponsorBlock 上报器不支持已观看上报")

    suspend fun vote(uuid: String, upvote: Boolean, userId: String): SkipReportOutcome =
        SkipReportOutcome.Unavailable("当前 SponsorBlock 上报器不支持投票")
}

/** Ensures each SponsorBlock segment view is reported at most once per playback session. */
class SponsorBlockViewedTracker {
    private val reported = mutableSetOf<String>()

    fun reset() {
        reported.clear()
    }

    fun claim(bvid: String, cid: Long, uuid: String): Boolean {
        val normalizedUuid = uuid.trim()
        if (normalizedUuid.isEmpty()) return false
        return reported.add("${bvid.trim()}:$cid:$normalizedUuid")
    }
}

/**
 * SponsorBlock segments are filtered, validated, merged with playurl clips and cached by bvid as
 * local JSON. A 404 is a valid empty list; other failures are surfaced without discarding cache.
 */
class SkipSegmentRepository(
    private val api: ApiClient,
    private val cacheDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheTtlMs: Long = 24L * 60L * 60L * 1000L,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun load(bvid: String, categories: Set<String> = SkipSettings.DEFAULT_CATEGORIES): ApiResult<List<SkipSegment>> {
        if (bvid.isBlank()) return failure("缺少视频 ID", "missing-bvid")
        val safeKey = bvid.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val cacheFile = File(cacheDir, "$safeKey.json")
        val cached = withContext(Dispatchers.IO) { readCache(cacheFile) }
        if (cached != null && clock() - cached.first <= cacheTtlMs) {
            return ApiResult.Success(cached.second)
        }
        val query = buildMap {
            put("videoID", bvid)
            if (categories.isNotEmpty()) put("categories", json.encodeToString(categories.toList()))
        }
        val result = api.getBytes(
            role = AccountRole.Main,
            path = "https://sponsor.ajay.app/api/skipSegments",
            query = query,
        )
        return when (result) {
            is ApiResult.Success -> {
                val segments = parseSegments(result.value.decodeToString())
                if (segments != null) {
                    withContext(Dispatchers.IO) { writeCache(cacheFile, segments) }
                    ApiResult.Success(segments, httpStatus = result.httpStatus)
                } else {
                    cached?.let { ApiResult.Success(it.second) } ?: failure("SponsorBlock 响应解析失败", "sponsor-parse")
                }
            }
            is ApiResult.Failure -> when {
                result.httpStatus == 404 -> {
                    withContext(Dispatchers.IO) { writeCache(cacheFile, emptyList()) }
                    ApiResult.Success(emptyList(), httpStatus = 404)
                }
                cached != null -> ApiResult.Success(cached.second)
                else -> result
            }
        }
    }

    fun parseSegments(raw: String): List<SkipSegment>? {
        val parsed = runCatching { json.decodeFromString<List<SkipSegment>>(raw) }.getOrNull()
        if (parsed != null) return parsed.filter { it.isValid }.sortedBy { it.startMs }
        val array = runCatching { json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonArray }.getOrNull()
            ?: return null
        return array.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val range = obj["segment"] as? kotlinx.serialization.json.JsonArray ?: return@mapNotNull null
            val start = (range.getOrNull(0) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                ?: return@mapNotNull null
            val end = (range.getOrNull(1) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                ?: return@mapNotNull null
            val category = (obj["category"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            SkipSegment(
                startMs = (start * 1000.0).toLong(),
                endMs = (end * 1000.0).toLong(),
                category = category,
                uuid = (obj["UUID"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty(),
                videoDurationMs = (((obj["videoDuration"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0) * 1000.0).toLong(),
                actionType = (obj["actionType"] as? kotlinx.serialization.json.JsonPrimitive)?.content,
                votes = (obj["votes"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull(),
            )
        }.filter { it.isValid }.sortedBy { it.startMs }
    }

    fun mergeWithClips(
        playableSegments: List<PlayableClipSegment>,
        sponsorSegments: List<SkipSegment>,
        durationMs: Long = 0L,
    ): List<SkipSegment> = normalizeSegments(
        playableSegments.map { clip ->
            SkipSegment(
                startMs = clip.startMs,
                endMs = clip.endMs,
                category = clip.category,
                videoDurationMs = durationMs,
            )
        } + sponsorSegments,
        durationMs,
    )

    fun normalizeSegments(segments: List<SkipSegment>, durationMs: Long): List<SkipSegment> {
        val cleaned = segments.asSequence()
            .filter { it.isValid && (durationMs <= 0L || it.startMs < durationMs) }
            .map { segment ->
                if (durationMs > 0L) segment.copy(endMs = segment.endMs.coerceAtMost(durationMs)) else segment
            }
            .sortedWith(compareBy<SkipSegment> { it.startMs }.thenBy { it.endMs })
            .toList()
        val result = mutableListOf<SkipSegment>()
        for (segment in cleaned) {
            val previous = result.lastOrNull()
            if (segment.startMs < segment.endMs && (previous == null || segment.startMs >= previous.endMs)) {
                result.add(segment)
            }
        }
        return result
    }

    /**
     * Reports a successfully skipped fragment to SponsorBlock. SponsorBlock requires the hashed
     * user id to be configured by the host; a blank id is an explicit unavailable state rather
     * than an anonymous fake submission.
     */
    suspend fun report(
        bvid: String,
        cid: Long,
        videoDurationMs: Long,
        segment: SkipSegment,
        userId: String,
        userAgent: String = "BiliGlass/0.1",
        reporter: SponsorBlockReporter = HttpSponsorBlockReporter(),
    ): SkipReportOutcome {
        if (bvid.isBlank() || cid <= 0L) {
            return SkipReportOutcome.Failed("缺少视频 ID 或 cid，无法上报")
        }
        if (!segment.isValid) return SkipReportOutcome.Failed("跳过片段区间无效")
        if (userId.isBlank()) {
            return SkipReportOutcome.Unavailable("未配置 SponsorBlock 用户 ID，未提交上报")
        }
        return reporter.submit(
            bvid = bvid,
            cid = cid,
            durationMs = videoDurationMs.coerceAtLeast(segment.endMs),
            segment = segment,
            userId = userId.trim(),
            userAgent = userAgent.ifBlank { "BiliGlass/0.1" },
        )
    }

    /** SponsorBlock's viewedVideoSponsorTime endpoint only needs the segment UUID. */
    suspend fun markViewed(
        uuid: String,
        reporter: SponsorBlockReporter = HttpSponsorBlockReporter(),
    ): SkipReportOutcome {
        val normalized = uuid.trim()
        if (normalized.isEmpty()) return SkipReportOutcome.Failed("缺少片段 UUID，无法上报已观看")
        return try {
            reporter.markViewed(normalized)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            SkipReportOutcome.Failed("SponsorBlock 已观看上报异常")
        }
    }

    suspend fun vote(
        uuid: String,
        upvote: Boolean,
        userId: String,
        reporter: SponsorBlockReporter = HttpSponsorBlockReporter(),
    ): SkipReportOutcome {
        val normalized = uuid.trim()
        if (normalized.isEmpty()) return SkipReportOutcome.Failed("缺少片段 UUID，无法投票")
        if (userId.isBlank()) return SkipReportOutcome.Unavailable("未配置 SponsorBlock 用户 ID，无法投票")
        return try {
            reporter.vote(normalized, upvote, userId.trim())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            SkipReportOutcome.Failed("SponsorBlock 投票网络异常")
        }
    }

    private fun readCache(file: File): Pair<Long, List<SkipSegment>>? = runCatching {
        if (!file.isFile) return null
        val root = json.parseToJsonElement(file.readText()) as? kotlinx.serialization.json.JsonObject
        val timestamp = (root?.get("timestamp") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
            ?: return null
        val body = root?.get("segments")?.toString() ?: return null
        val segments = json.decodeFromString<List<SkipSegment>>(body)
        timestamp to segments
    }.getOrNull()

    private fun writeCache(file: File, segments: List<SkipSegment>) {
        file.parentFile?.mkdirs()
        val segmentsJson = json.encodeToString(segments)
        val root = kotlinx.serialization.json.buildJsonObject {
            put("timestamp", kotlinx.serialization.json.JsonPrimitive(clock()))
            put("segments", json.parseToJsonElement(segmentsJson))
        }
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(root.toString())
        if (!temp.renameTo(file)) {
            file.writeText(root.toString())
            temp.delete()
        }
    }

    private fun <T> failure(message: String, diagnostic: String): ApiResult<T> = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )
}

class HttpSponsorBlockReporter(
    private val endpoint: String = "https://sponsor.ajay.app/api/skipSegments",
    private val viewedEndpoint: String = defaultViewedEndpoint(endpoint),
    private val voteEndpoint: String = defaultVoteEndpoint(endpoint),
) : SponsorBlockReporter {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun submit(
        bvid: String,
        cid: Long,
        durationMs: Long,
        segment: SkipSegment,
        userId: String,
        userAgent: String,
    ): SkipReportOutcome = withContext(Dispatchers.IO) {
        val payload = buildString {
            append('{')
            append("\"videoID\":\"${escape(bvid)}\",")
            append("\"cid\":\"${cid}\",")
            append("\"userID\":\"${escape(userId)}\",")
            append("\"userAgent\":\"${escape(userAgent)}\",")
            append("\"videoDuration\":${durationMs / 1000.0},")
            append("\"segments\":[{")
            append("\"segment\":[${segment.startMs / 1000.0},${segment.endMs / 1000.0}],")
            append("\"category\":\"${escape(segment.category)}\"")
            append("}]}")
        }
        val connection = runCatching {
            (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", userAgent)
            }
        }.getOrElse { return@withContext SkipReportOutcome.Failed("无法创建 SponsorBlock 请求") }
        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            when {
                code in 200..299 -> SkipReportOutcome.Submitted(parseReportSegments(body))
                code == 403 -> SkipReportOutcome.Failed("被 SponsorBlock 自动审核机制拒绝")
                code == 409 -> SkipReportOutcome.Failed("重复上报，未重复提交")
                code == 429 -> SkipReportOutcome.Failed("上报过于频繁，请稍后再试")
                else -> SkipReportOutcome.Failed("SponsorBlock 返回 HTTP $code")
            }
        } catch (_: Throwable) {
            SkipReportOutcome.Failed("SponsorBlock 上报网络异常，结果不确定")
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun markViewed(uuid: String): SkipReportOutcome = withContext(Dispatchers.IO) {
        val payload = "{\"UUID\":\"${escape(uuid.trim())}\"}"
        val connection = runCatching {
            (URL(viewedEndpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "BiliGlass/0.1")
            }
        }.getOrElse { return@withContext SkipReportOutcome.Failed("无法创建 SponsorBlock 请求") }
        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = connection.responseCode
            (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            when (code) {
                in 200..299 -> SkipReportOutcome.Submitted(emptyList())
                403 -> SkipReportOutcome.Failed("被 SponsorBlock 自动审核机制拒绝")
                404 -> SkipReportOutcome.Failed("SponsorBlock 未找到对应片段")
                409 -> SkipReportOutcome.Failed("该片段已上报观看，未重复提交")
                429 -> SkipReportOutcome.Failed("上报过于频繁，请稍后再试")
                else -> SkipReportOutcome.Failed("SponsorBlock 返回 HTTP $code")
            }
        } catch (_: Throwable) {
            SkipReportOutcome.Failed("SponsorBlock 已观看上报网络异常")
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun vote(uuid: String, upvote: Boolean, userId: String): SkipReportOutcome =
        withContext(Dispatchers.IO) {
            val typeValue = if (upvote) "1" else "0"
            val query = "UUID=${URLEncoder.encode(uuid, "UTF-8")}&type=$typeValue&userID=${URLEncoder.encode(userId, "UTF-8")}"
            val targetUrl = if (voteEndpoint.contains('?')) "$voteEndpoint&$query" else "$voteEndpoint?$query"
            val connection = runCatching {
                (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    doOutput = true
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "BiliGlass/0.1")
                }
            }.getOrElse { return@withContext SkipReportOutcome.Failed("无法创建 SponsorBlock 投票请求") }
            try {
                connection.outputStream.use { }
                val code = connection.responseCode
                (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                when (code) {
                    in 200..299 -> SkipReportOutcome.Submitted(emptyList())
                    400 -> SkipReportOutcome.Failed("SponsorBlock 投票参数无效")
                    403 -> SkipReportOutcome.Failed("被 SponsorBlock 自动审核机制拒绝")
                    404 -> SkipReportOutcome.Failed("SponsorBlock 未找到对应片段")
                    409 -> SkipReportOutcome.Failed("重复投票")
                    429 -> SkipReportOutcome.Failed("投票过于频繁，请稍后再试")
                    else -> SkipReportOutcome.Failed("SponsorBlock 返回 HTTP $code")
                }
            } catch (_: Throwable) {
                SkipReportOutcome.Failed("SponsorBlock 投票网络异常")
            } finally {
                connection.disconnect()
            }
        }

    private fun escape(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    private fun parseReportSegments(raw: String): List<SkipSegment> =
        runCatching { json.decodeFromString<List<SkipSegment>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.isValid }
            .sortedBy { it.startMs }
}

private fun defaultViewedEndpoint(skipEndpoint: String): String {
    val trimmed = skipEndpoint.trimEnd('/')
    val base = when {
        trimmed.endsWith("/skipSegments") -> trimmed.removeSuffix("/skipSegments")
        trimmed.endsWith("/api") -> trimmed
        else -> trimmed.substringBeforeLast('/', missingDelimiterValue = "")
    }
    return if (base.isEmpty()) "/viewedVideoSponsorTime" else "$base/viewedVideoSponsorTime"
}

internal fun defaultVoteEndpoint(skipEndpoint: String): String {
    val trimmed = skipEndpoint.trimEnd('/')
    val base = when {
        trimmed.endsWith("/skipSegments") -> trimmed.removeSuffix("/skipSegments")
        trimmed.endsWith("/api") -> trimmed
        else -> trimmed.substringBeforeLast('/', missingDelimiterValue = "")
    }
    return if (base.isEmpty()) "/voteOnSponsorTime" else "$base/voteOnSponsorTime"
}
/** Deterministic media-clock skip state machine: auto segments skip once, manual ones can re-prompt. */
class SkipPolicyController {
    private val autoConsumed = mutableSetOf<String>()
    private val manualPrompted = mutableSetOf<String>()
    private val inside = mutableSetOf<String>()

    fun reset() {
        autoConsumed.clear()
        manualPrompted.clear()
        inside.clear()
    }

    fun evaluate(
        positionMs: Long,
        segments: List<SkipSegment>,
        settings: SkipSettings = SkipSettings(),
    ): SkipDecision {
        if (!settings.enabled || segments.isEmpty()) return SkipDecision.None
        val active = segments.filter { it.category in settings.categories && positionMs >= it.startMs && positionMs < it.endMs }
        val activeKeys = active.map(::keyOf).toSet()
        inside.retainAll(activeKeys)
        for (segment in active) {
            val key = keyOf(segment)
            if (key !in inside) {
                inside.add(key)
                if (settings.autoSkip) {
                    if (key !in autoConsumed) {
                        autoConsumed.add(key)
                        return SkipDecision.SkipTo(segment.endMs, segment, automatic = true)
                    }
                } else if (key !in manualPrompted) {
                    manualPrompted.add(key)
                    return SkipDecision.Prompt(segment)
                }
            }
        }
        // Leaving a manually-prompted segment lets a later re-entry prompt again; auto segments
        // remain consumed, so seeking back cannot create a skip loop.
        for (segment in segments) {
            val key = keyOf(segment)
            if (segment.category in settings.categories && positionMs !in segment.startMs until segment.endMs) {
                manualPrompted.remove(key)
            }
        }
        return SkipDecision.None
    }

    fun markManualPrompted(segment: SkipSegment) {
        manualPrompted.add(keyOf(segment))
    }

    fun markAutoConsumed(segment: SkipSegment) {
        autoConsumed.add(keyOf(segment))
    }

    private fun keyOf(segment: SkipSegment): String =
        segment.uuid.ifBlank { "${segment.category}:${segment.startMs}:${segment.endMs}" }
}
