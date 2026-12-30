package dev.biliglass.data.playback

import android.content.Context
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.math.roundToLong

data class SubtitleTrack(
    val id: Long? = null,
    val lan: String,
    val lanDoc: String? = null,
    val url: String? = null,
    val isAi: Boolean = false,
    val localPath: String? = null,
)

/** PiliPlus subtitle ordering: Chinese first, non-AI before AI, otherwise stable. */
object SubtitleTrackOrdering {
    fun order(tracks: List<SubtitleTrack>): List<SubtitleTrack> =
        tracks.sortedWith(
            compareByDescending<SubtitleTrack> { it.lan.contains("zh", ignoreCase = true) }
                .thenBy { it.isAi },
        )
}

/**
 * Validates Bilibili AI subtitle URLs against the active video's aid/cid.
 *
 * Bilibili's legacy `/x/player/v2` endpoint can return decoy/honeypot AI subtitle URLs belonging to
 * unrelated videos (`.../bfs/ai_subtitle/prod/<otherAid><otherCid><32-hex-md5>`). Rejecting tracks
 * whose embedded numeric prefix contradicts the active video prevents cross-video subtitle mismatch.
 */
object SubtitleUrlValidator {
    private val hex32 = Regex("^[0-9a-fA-F]{32}$")

    fun matchesVideo(url: String?, aid: Long?, cid: Long): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val path = raw.substringBefore('?').substringBefore('#')
        if (!path.contains("/ai_subtitle/", ignoreCase = true)) return true
        val stem = path.substringAfterLast('/').substringBefore('.')
        if (stem.length <= 32) return true
        val suffix = stem.takeLast(32)
        if (!hex32.matches(suffix)) return true
        val prefix = stem.dropLast(32)
        if (prefix.isEmpty() || !prefix.all { it.isDigit() }) return true
        val expectedAid = aid?.takeIf { it > 0L }?.toString()
        val expectedCid = cid.takeIf { it > 0L }?.toString()
        return when {
            expectedAid != null && expectedCid != null -> prefix == "$expectedAid$expectedCid"
            expectedCid != null -> prefix.endsWith(expectedCid)
            expectedAid != null -> prefix.startsWith(expectedAid)
            else -> true
        }
    }
}

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translatedText: String? = null,
) {
    val isVisible: Boolean get() = endMs > startMs && text.isNotBlank()
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

enum class SubtitleFormat { Json, Vtt, Srt, Ass, Bcc }

/** Parsers for online JSON/BCC, WebVTT, SRT and basic ASS dialogue events. */
object SubtitleParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String, format: SubtitleFormat? = null): List<SubtitleCue> {
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.isEmpty()) return emptyList()
        val selected = format ?: detectFormat(text)
        return when (selected) {
            SubtitleFormat.Json, SubtitleFormat.Bcc -> parseJsonOrFallback(text)
            SubtitleFormat.Vtt -> parseVtt(text)
            SubtitleFormat.Srt -> parseSrt(text)
            SubtitleFormat.Ass -> parseAss(text)
        }.filter { it.endMs > it.startMs && it.text.isNotBlank() }.sortedBy { it.startMs }
    }

    fun detectFormat(text: String): SubtitleFormat = when {
        text.startsWith("WEBVTT", ignoreCase = true) -> SubtitleFormat.Vtt
        text.startsWith("[Script Info]", ignoreCase = true) ||
            text.contains("[Events]", ignoreCase = true) ||
            text.contains("Dialogue:", ignoreCase = true) -> SubtitleFormat.Ass
        text.startsWith("{") || text.startsWith("[") -> SubtitleFormat.Json
        else -> SubtitleFormat.Srt
    }

    private fun parseJsonOrFallback(text: String): List<SubtitleCue> {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull()
            ?: return parseVtt(text)
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root["body"] as? JsonArray ?: root["subtitles"] as? JsonArray ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val from = number(obj["from"] ?: obj["start"] ?: obj["startMs"]) ?: return@mapNotNull null
            val to = number(obj["to"] ?: obj["end"] ?: obj["endMs"]) ?: return@mapNotNull null
            val content = string(obj["content"] ?: obj["text"])?.trim().orEmpty()
            if (content.isEmpty()) return@mapNotNull null
            // Bilibili subtitle JSON uses seconds; explicit *Ms fields and very large values are ms.
            val fromMs = if (obj.containsKey("startMs") || from >= 100_000.0) from.roundToLong() else (from * 1000.0).roundToLong()
            val toMs = if (obj.containsKey("endMs") || to >= 100_000.0) to.roundToLong() else (to * 1000.0).roundToLong()
            SubtitleCue(fromMs, toMs, content)
        }
    }

    private fun parseVtt(text: String): List<SubtitleCue> = parseBlockSubtitle(text, commaAllowed = true)

    private fun parseSrt(text: String): List<SubtitleCue> = parseBlockSubtitle(text, commaAllowed = true)

    private fun parseBlockSubtitle(text: String, commaAllowed: Boolean): List<SubtitleCue> {
        val timeRegex = Regex(
            """(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""",
        )
        val cues = mutableListOf<SubtitleCue>()
        val blocks = text.split(Regex("\\n\\s*\\n"))
        for (block in blocks) {
            val lines = block.lines().map(String::trimEnd)
            val timeIndex = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeIndex < 0) continue
            val match = timeRegex.find(lines[timeIndex]) ?: continue
            val groups = match.groupValues
            val start = parseTimestamp(groups[1], groups[2], groups[3], groups[4])
            val end = parseTimestamp(groups[5], groups[6], groups[7], groups[8])
            val content = lines.drop(timeIndex + 1)
                .joinToString("\n") { line -> line.replace(Regex("""<[^>]+>"""), "").trim() }
                .trim()
            if (content.isNotEmpty()) cues.add(SubtitleCue(start, end, content))
        }
        return cues
    }

    private fun parseTimestamp(hour: String?, minute: String, second: String, millis: String): Long {
        val h = hour?.toLongOrNull() ?: 0L
        val m = minute.toLongOrNull() ?: 0L
        val s = second.toLongOrNull() ?: 0L
        val ms = millis.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((h * 60 + m) * 60 + s) * 1000L + ms
    }

    private fun parseAss(text: String): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        var fields = listOf(
            "Layer",
            "Start",
            "End",
            "Style",
            "Name",
            "MarginL",
            "MarginR",
            "MarginV",
            "Effect",
            "Text",
        )
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            when {
                line.startsWith("Format:", ignoreCase = true) -> {
                    fields = line.substringAfter(':').split(',').map { it.trim() }
                }
                line.startsWith("Dialogue:", ignoreCase = true) -> {
                    val parts = line.substringAfter(':').trim().split(',', limit = fields.size)
                    val startIndex = fields.indexOfFirst { it.equals("Start", ignoreCase = true) }
                    val endIndex = fields.indexOfFirst { it.equals("End", ignoreCase = true) }
                    val textIndex = fields.indexOfFirst { it.equals("Text", ignoreCase = true) }
                    if (startIndex !in parts.indices || endIndex !in parts.indices || textIndex !in parts.indices) continue
                    val start = parseAssTimestamp(parts[startIndex]) ?: continue
                    val end = parseAssTimestamp(parts[endIndex]) ?: continue
                    val content = parts[textIndex]
                        .replace("\\N", "\n")
                        .replace(Regex("""\{[^}]*}"""), "")
                        .trim()
                    if (content.isNotEmpty()) cues.add(SubtitleCue(start, end, content))
                }
            }
        }
        return cues
    }

    private fun parseAssTimestamp(raw: String): Long? {
        val parts = raw.trim().split(':')
        if (parts.size != 3) return null
        val h = parts[0].toDoubleOrNull() ?: return null
        val m = parts[1].toDoubleOrNull() ?: return null
        val s = parts[2].toDoubleOrNull() ?: return null
        return ((h * 3600 + m * 60 + s) * 1000.0).roundToLong()
    }

    private fun number(element: kotlinx.serialization.json.JsonElement?): Double? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content.trim().toDoubleOrNull()
    }

    private fun string(element: kotlinx.serialization.json.JsonElement?): String? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.content
    }
}

/** Loads subtitle metadata from `/x/player/wbi/v2` and parses subtitle payloads on IO. */
class SubtitleRepository(
    private val api: ApiClient,
    wbiSigner: WbiSigner? = null,
    private val playerInfo: PlayerInfoSource = PlayerInfoSource(api, wbiSigner),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun loadTracks(
        bvid: String? = null,
        aid: Long? = null,
        cid: Long = 0L,
        role: AccountRole = AccountRole.Main,
        seasonId: Long? = null,
        epId: Long? = null,
        onPlayerInfo: (dev.biliglass.data.network.ApiEnvelope) -> Unit = {},
    ): ApiResult<List<SubtitleTrack>> {
        if (bvid.isNullOrBlank() && (aid == null || aid <= 0L)) {
            return failure("缺少字幕查询参数", "missing-subtitle-params")
        }
        val query = buildMap {
            if (!bvid.isNullOrBlank()) put("bvid", bvid.trim())
            if (bvid.isNullOrBlank() && aid != null && aid > 0L) put("aid", aid.toString())
            if (cid > 0L) put("cid", cid.toString())
        }
        val playerQuery = query.toMutableMap()
        seasonId?.takeIf { it > 0 }?.let { playerQuery["season_id"] = it.toString() }
        epId?.takeIf { it > 0 }?.let { playerQuery["ep_id"] = it.toString() }
        val primary = playerInfo.load(role, playerQuery, PlayerInfoSource.Consumer.Subtitles)
        if (primary is ApiResult.Success) {
            onPlayerInfo(primary.value)
            val parsed = parseValidatedTracks(primary.value.data, aid = aid, cid = cid)
            if (!parsed.poisoned && !parsed.missingUrls) {
                return ApiResult.Success(
                    SubtitleTrackOrdering.order(parsed.tracks),
                    httpStatus = primary.httpStatus,
                )
            }
        }
        val primaryFailure = primary as? ApiResult.Failure
        val aidQuery = buildMap {
            if (aid != null && aid > 0L) {
                put("aid", aid.toString())
            } else if (!bvid.isNullOrBlank()) {
                put("bvid", bvid.trim())
            }
            if (cid > 0L) put("cid", cid.toString())
        }
        val fallbackQueries = listOf(query, aidQuery, query, aidQuery)
        var lastSuccessStatus: Int? = null
        for ((attempt, candidateQuery) in fallbackQueries.withIndex()) {
            if (attempt > 0) delay(250L)
            val fallback = api.getEnvelope(
                role = role,
                path = "/x/player/v2",
                query = candidateQuery,
                queryKey = "player-info-v2",
                headers = PlayerInfoSource.webHeaders,
            )
            if (fallback is ApiResult.Success) {
                lastSuccessStatus = fallback.httpStatus
                val parsed = parseValidatedTracks(fallback.value.data, aid = aid, cid = cid)
                if (!parsed.poisoned && !parsed.missingUrls) {
                    return ApiResult.Success(
                        SubtitleTrackOrdering.order(parsed.tracks),
                        httpStatus = fallback.httpStatus,
                    )
                }
            }
        }
        if (lastSuccessStatus != null) {
            return ApiResult.Success(emptyList(), httpStatus = lastSuccessStatus)
        }
        return primaryFailure ?: failure("字幕接口请求失败", "subtitle-info")
    }

    suspend fun loadCues(track: SubtitleTrack, role: AccountRole = AccountRole.Video): ApiResult<List<SubtitleCue>> {
        val local = track.localPath?.trim().orEmpty()
        if (local.isNotEmpty()) {
            return withContext(Dispatchers.IO) {
                val file = File(local)
                if (!file.isFile) return@withContext failure<List<SubtitleCue>>("本地字幕文件不存在", "subtitle-local-missing")
                if (file.length() > MAX_SUBTITLE_BYTES) {
                    return@withContext failure<List<SubtitleCue>>("字幕文件过大", "subtitle-too-large")
                }
                runCatching {
                    val text = file.readText()
                    val format = when {
                        file.name.endsWith(".vtt", ignoreCase = true) -> SubtitleFormat.Vtt
                        file.name.endsWith(".srt", ignoreCase = true) -> SubtitleFormat.Srt
                        file.name.endsWith(".ass", ignoreCase = true) -> SubtitleFormat.Ass
                        file.name.endsWith(".bcc", ignoreCase = true) -> SubtitleFormat.Bcc
                        else -> null
                    }
                    ApiResult.Success<List<SubtitleCue>>(SubtitleParser.parse(text, format))
                }.getOrElse { failure<List<SubtitleCue>>("本地字幕解析失败", "subtitle-local-parse") }
            }
        }
        val url = track.url?.trim().orEmpty()
        if (url.isEmpty()) return failure("字幕轨道没有下载地址", "missing-subtitle-url")
        val normalized = when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("http://") -> "https://${url.removePrefix("http://")}"
            else -> url
        }
        return when (val bytes = api.getBytes(role = role, path = normalized)) {
            is ApiResult.Failure -> bytes
            is ApiResult.Success -> try {
                if (bytes.value.size > MAX_SUBTITLE_BYTES) {
                    return failure("字幕文件过大", "subtitle-too-large")
                }
                val text = bytes.value.decodeToString()
                val format = when {
                    normalized.contains(".vtt", ignoreCase = true) -> SubtitleFormat.Vtt
                    normalized.contains(".srt", ignoreCase = true) -> SubtitleFormat.Srt
                    normalized.contains(".ass", ignoreCase = true) -> SubtitleFormat.Ass
                    normalized.contains(".bcc", ignoreCase = true) -> SubtitleFormat.Bcc
                    else -> null
                }
                ApiResult.Success(SubtitleParser.parse(text, format), httpStatus = bytes.httpStatus)
            } catch (_: Throwable) {
                failure("字幕内容解析失败", "subtitle-parse")
            }
        }
    }

    fun tracksFromPlayable(playable: dev.biliglass.playback.Playable): List<SubtitleTrack> =
        SubtitleTrackOrdering.order(playable.subtitles.map { subtitle ->
            SubtitleTrack(
                id = subtitle.id,
                lan = subtitle.lan,
                lanDoc = subtitle.lanDoc,
                url = subtitle.url,
                isAi = subtitle.isAi,
            )
        })

    private fun parseTracks(data: kotlinx.serialization.json.JsonElement?, httpStatus: Int): List<SubtitleTrack> {
        val root = data as? JsonObject ?: return emptyList()
        val subtitleObj = root["subtitle"] as? JsonObject
        val array = (subtitleObj?.get("subtitles") as? JsonArray)
            ?: (root["subtitles"] as? JsonArray)
            ?: JsonArray(emptyList())
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val lan = (obj["lan"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (lan.isEmpty()) return@mapNotNull null
            val type = (obj["type"] as? JsonPrimitive)?.content?.toIntOrNull()
            val rawUrl = (obj["subtitle_url"] as? JsonPrimitive)?.content?.trim().orEmpty()
            SubtitleTrack(
                id = (obj["id"] as? JsonPrimitive)?.content?.toLongOrNull(),
                lan = lan,
                lanDoc = (obj["lan_doc"] as? JsonPrimitive)?.content,
                url = when {
                    rawUrl.startsWith("//") -> "https:$rawUrl"
                    rawUrl.startsWith("http://") -> "https://${rawUrl.removePrefix("http://")}"
                    rawUrl.isBlank() -> null
                    else -> rawUrl
                },
                isAi = type == 1 || lan.startsWith("ai-"),
            )
        }.distinctBy { it.lan to it.url }
    }

    private data class ValidatedTracks(
        val tracks: List<SubtitleTrack>,
        val poisoned: Boolean,
        val missingUrls: Boolean,
    )

    private fun parseValidatedTracks(
        data: kotlinx.serialization.json.JsonElement?,
        aid: Long?,
        cid: Long,
    ): ValidatedTracks {
        val root = data as? JsonObject ?: return ValidatedTracks(emptyList(), poisoned = false, missingUrls = false)
        val responseCid = (root["cid"] as? JsonPrimitive)?.content?.toLongOrNull()
        if (cid > 0L && responseCid != null && responseCid != cid) {
            return ValidatedTracks(emptyList(), poisoned = true, missingUrls = false)
        }
        val effectiveAid = aid?.takeIf { it > 0L }
            ?: (root["aid"] as? JsonPrimitive)?.content?.toLongOrNull()
        val rawTracks = parseTracks(data, httpStatus = 200)
        if (rawTracks.isEmpty()) {
            return ValidatedTracks(emptyList(), poisoned = false, missingUrls = false)
        }
        val withUrl = rawTracks.filter { !it.url.isNullOrBlank() }
        if (withUrl.isEmpty()) {
            return ValidatedTracks(emptyList(), poisoned = false, missingUrls = true)
        }
        val hasPoisoned = withUrl.any { !SubtitleUrlValidator.matchesVideo(it.url, effectiveAid, cid) }
        if (hasPoisoned) {
            return ValidatedTracks(emptyList(), poisoned = true, missingUrls = false)
        }
        return ValidatedTracks(withUrl, poisoned = false, missingUrls = false)
    }

    private fun <T> failure(message: String, diagnostic: String): ApiResult<T> = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )

    private companion object {
        const val MAX_SUBTITLE_BYTES = 4 * 1024 * 1024
    }
}

/**
 * Local subtitle import/export store. Files stay inside the app directory, names are sanitized
 * and validated, and the returned [SubtitleTrack] can be passed directly to
 * [SubtitleRepository.loadCues].
 */
class SubtitleImportStore(
    private val directory: File,
    private val maxBytes: Int = 4 * 1024 * 1024,
) {
    private val allowedExtensions = setOf("srt", "vtt", "ass", "bcc", "json")

    fun importBytes(fileName: String, bytes: ByteArray): ApiResult<SubtitleTrack> {
        if (bytes.isEmpty()) return failure("字幕文件为空", "subtitle-import-empty")
        if (bytes.size > maxBytes || bytes.size > MAX_IMPORT_BYTES) {
            return failure("字幕文件过大（最多 4 MiB）", "subtitle-import-too-large")
        }
        val safeName = sanitizeName(fileName)
        val extension = safeName.substringAfterLast('.', "").lowercase()
        if (extension !in allowedExtensions) {
            return failure("不支持的字幕格式：${extension.ifBlank { "未知" }}", "subtitle-import-format")
        }
        val text = runCatching { bytes.decodeToString() }.getOrNull()
            ?: return failure("字幕文件编码无法解析", "subtitle-import-encoding")
        val cues = SubtitleParser.parse(text, formatForExtension(extension))
        if (cues.isEmpty()) return failure("字幕文件没有可解析的时间轴", "subtitle-import-empty-cues")
        val file = File(directory, safeName)
        val written = runCatching {
            directory.mkdirs()
            val temp = File(directory, "${safeName}.tmp")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) {
                file.writeBytes(bytes)
                temp.delete()
            }
        }.isSuccess
        if (!written) return failure("字幕文件写入失败", "subtitle-import-write")
        return ApiResult.Success(
            SubtitleTrack(
                lan = "local-${safeName.hashCode().toUInt().toString(16)}",
                lanDoc = safeName.substringBeforeLast('.').ifBlank { safeName },
                localPath = file.absolutePath,
            ),
        )
    }

    fun listLocal(): List<SubtitleTrack> {
        if (!directory.isDirectory) return emptyList()
        return directory.listFiles()
            .orEmpty()
            .filter { it.isFile && it.extension.lowercase() in allowedExtensions }
            .sortedBy { it.name.lowercase() }
            .map { file ->
                SubtitleTrack(
                    lan = "local-${file.name.hashCode().toUInt().toString(16)}",
                    lanDoc = file.nameWithoutExtension,
                    localPath = file.absolutePath,
                )
            }
    }

    fun delete(track: SubtitleTrack): Boolean {
        val path = track.localPath ?: return false
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return false
        val root = runCatching { directory.canonicalFile }.getOrNull() ?: return false
        if (!file.path.startsWith(root.path + File.separator)) return false
        return runCatching { file.delete() }.getOrDefault(false)
    }

    private fun sanitizeName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fff]"), "_")
            .trim('.')
            .take(96)
        if (base.isBlank() || base == "." || base == "..") return "subtitle.srt"
        return if (base.contains('.')) base else "$base.srt"
    }

    private fun formatForExtension(extension: String): SubtitleFormat? = when (extension) {
        "vtt" -> SubtitleFormat.Vtt
        "srt" -> SubtitleFormat.Srt
        "ass" -> SubtitleFormat.Ass
        "bcc" -> SubtitleFormat.Bcc
        "json" -> SubtitleFormat.Json
        else -> null
    }

    private fun failure(message: String, diagnostic: String): ApiResult.Failure = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )

    companion object {
        const val MAX_IMPORT_BYTES = 4 * 1024 * 1024

        fun create(context: Context): SubtitleImportStore =
            SubtitleImportStore(File(context.filesDir, "playback/subtitles"))
    }
}
