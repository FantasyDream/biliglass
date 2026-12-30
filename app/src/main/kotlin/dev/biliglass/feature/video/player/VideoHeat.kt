package dev.biliglass.feature.video.player

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

private const val VIDEO_HEAT_URL = "https://bvc.bilivideo.com/pbp/data"
private const val MAX_VIDEO_HEAT_RESPONSE_BYTES = 512 * 1024
private const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/15.2 Safari/605.1.15"
private val videoHeatJson = Json { ignoreUnknownKeys = true }

/**
 * Loads Bilibili's PBP danmaku-heat curve for one part.
 *
 * Each returned item is normalized by the curve peak to [0, 1]. Items are ordered, uniform
 * buckets whose duration comes from the response's positive step_sec. Missing, invalid, or
 * non-positive data returns an empty list.
 */
data class VideoHeatCurve(val stepMs: Long = 0L, val samples: List<Float> = emptyList()) {
    fun visible(duration: Long): List<Float> {
        if (stepMs <= 0 || duration <= 0) return emptyList()
        val count = ((duration - 1) / stepMs + 1).coerceAtMost(samples.size.toLong()).toInt()
        val values = samples.take(count)
        val peak = values.maxOrNull()?.takeIf { it > 0f } ?: return emptyList()
        // Log scale keeps low activity readable when one moment dominates the whole video.
        return values.map { kotlin.math.ln(1f + 100f * it / peak) / kotlin.math.ln(101f) }
    }
}

internal suspend fun loadVideoHeat(aid: Long, cid: Long): VideoHeatCurve =
    loadVideoHeat(aid = aid, cid = cid, bvid = null, transport = defaultVideoHeatTransport)

internal suspend fun loadVideoHeat(
    aid: Long,
    cid: Long,
    bvid: String?,
): VideoHeatCurve = loadVideoHeat(
    aid = aid,
    cid = cid,
    bvid = bvid,
    transport = defaultVideoHeatTransport,
)

internal suspend fun loadVideoHeat(
    aid: Long,
    cid: Long,
    transport: PreviewHttpTransport,
): VideoHeatCurve = loadVideoHeat(
    aid = aid,
    cid = cid,
    bvid = null,
    transport = transport,
)

internal suspend fun loadVideoHeat(
    aid: Long,
    cid: Long,
    bvid: String?,
    transport: PreviewHttpTransport,
): VideoHeatCurve {
    if (aid <= 0L || cid <= 0L) return VideoHeatCurve()
    val response = try {
        transport.get(
            url = videoHeatUrl(aid, cid, bvid),
            headers = videoHeatHeaders(aid, bvid),
            maxBytes = MAX_VIDEO_HEAT_RESPONSE_BYTES,
        )
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        return VideoHeatCurve()
    }
    if (response.statusCode !in 200..299) return VideoHeatCurve()
    return parseVideoHeatResponse(response.body)
}

internal fun videoHeatUrl(aid: Long, cid: Long, bvid: String? = null): HttpUrl {
    val builder = VIDEO_HEAT_URL.toHttpUrl().newBuilder()
        .addQueryParameter("aid", aid.toString())
        .addQueryParameter("cid", cid.toString())
        .addQueryParameter("r", "loader")
    bvid?.trim()?.takeIf { it.isNotEmpty() }?.let { builder.addQueryParameter("bvid", it) }
    return builder.build()
}

internal fun parseVideoHeatResponse(body: ByteArray): VideoHeatCurve {
    if (body.isEmpty()) return VideoHeatCurve()
    val root = try {
        decodeJsonObject(videoHeatJson.parseToJsonElement(body.decodeToString()))
    } catch (_: Exception) {
        null
    } ?: return VideoHeatCurve()
    for (data in videoHeatDataCandidates(root)) {
        parseVideoHeatData(data)?.let { return it }
    }
    return VideoHeatCurve()
}

private fun parseVideoHeatData(data: JsonObject): VideoHeatCurve? {
    val stepSeconds = (data["step_sec"] as? JsonPrimitive)?.intOrNull ?: return null
    if (stepSeconds <= 0) return null
    val events = data["events"] as? JsonObject ?: return null
    val values = decodeHeatValues(events["default"]) ?: return null
    if (values.isEmpty()) return null

    val raw = DoubleArray(values.size)
    var peak = 0.0
    for (index in values.indices) {
        val value = (values[index] as? JsonPrimitive)?.doubleOrNull ?: return null
        if (!value.isFinite() || value < 0.0) return null
        raw[index] = value
        if (value > peak) peak = value
    }
    if (peak <= 0.0) return null
    return VideoHeatCurve(
        stepMs = stepSeconds * 1000L,
        samples = raw.map { (it / peak).toFloat().coerceIn(0f, 1f) },
    )
}

private fun videoHeatDataCandidates(root: JsonObject): List<JsonObject> {
    val candidates = mutableListOf<JsonObject>()

    fun appendModules(element: JsonElement?) {
        val modules = (element as? JsonArray)?.filterIsInstance<JsonObject>() ?: return
        val pbpModules = modules.filter { (it["name"] as? JsonPrimitive)?.contentOrNull == "pbp" }
        val selected = pbpModules.ifEmpty { modules }
        selected.forEach { module ->
            val params = module["params"] as? JsonObject
            decodeJsonObject(params?.get("data"))?.let(candidates::add)
            if (module["events"] is JsonObject) candidates += module
        }
    }

    appendModules(root["modules"])
    decodeJsonObject(root["data"])?.let { envelope ->
        appendModules(envelope["modules"])
        if (envelope["events"] is JsonObject) candidates += envelope
    }
    if (root["events"] is JsonObject) candidates += root
    return candidates
}

private fun decodeJsonObject(element: JsonElement?): JsonObject? = when (element) {
    is JsonObject -> element
    is JsonPrimitive -> if (element.isString) {
        runCatching { videoHeatJson.parseToJsonElement(element.content) as? JsonObject }.getOrNull()
    } else {
        null
    }
    else -> null
}

private fun decodeHeatValues(element: JsonElement?): JsonArray? = when (element) {
    is JsonArray -> element
    is JsonPrimitive -> runCatching {
        videoHeatJson.parseToJsonElement(element.content) as? JsonArray
    }.getOrNull()
    else -> null
}

private fun videoHeatHeaders(aid: Long, bvid: String?): Map<String, String> {
    val videoPath = bvid?.trim()?.takeIf { it.isNotEmpty() } ?: "av$aid"
    return mapOf(
        "user-agent" to BROWSER_USER_AGENT,
        "origin" to "https://www.bilibili.com",
        "referer" to "https://www.bilibili.com/video/$videoPath",
    )
}

private val defaultVideoHeatTransport: PreviewHttpTransport by lazy {
    OkHttpPreviewTransport(
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build(),
    )
}

/** Used only for a fully cached part. Missing segments must never look like quiet sections. */
internal fun cachedHeat(duration: Long, times: List<Long>): VideoHeatCurve {
    if (duration <= 0 || times.size < 8) return VideoHeatCurve()
    val step = (duration / 96).coerceAtLeast(1000L)
    val counts = IntArray(((duration - 1) / step + 1).toInt())
    for (time in times) if (time in 0 until duration) counts[(time / step).toInt()]++
    val peak = counts.maxOrNull()?.takeIf { it > 0 } ?: return VideoHeatCurve()
    return VideoHeatCurve(step, counts.map { it.toFloat() / peak })
}
