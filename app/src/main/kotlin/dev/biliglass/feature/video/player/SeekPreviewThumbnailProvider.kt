package dev.biliglass.feature.video.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.Playable
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

data class SeekPreviewThumbnail(
    val bitmap: Bitmap? = null,
    val reason: String? = null,
)

interface SeekPreviewThumbnailProvider {
    suspend fun load(playable: Playable?, positionMs: Long): SeekPreviewThumbnail
}

/**
 * Loads local keyframes for progressive/offline sources and Bilibili video-shot sprites for DASH.
 */
class AndroidSeekPreviewThumbnailProvider private constructor(
    private val transport: PreviewHttpTransport,
    private val bitmapDecoder: (ByteArray) -> Bitmap?,
    private val localFrameDecoder: (Playable, Long) -> Bitmap?,
    private val ioDispatcher: CoroutineDispatcher,
    private val indexCache: VideoShotIndexCache,
    private val sheetCache: SpriteSheetCache,
) : SeekPreviewThumbnailProvider {
    constructor(context: Context) : this(
        transport = OkHttpPreviewTransport(defaultHttpClient),
        bitmapDecoder = ::decodePreviewBitmap,
        localFrameDecoder = { playable, positionMs ->
            decodeLocalKeyframe(context.applicationContext, playable, positionMs)
        },
        ioDispatcher = Dispatchers.IO,
        indexCache = VideoShotIndexCache(),
        sheetCache = SpriteSheetCache(),
    )

    internal constructor(
        context: Context,
        transport: PreviewHttpTransport,
        bitmapDecoder: (ByteArray) -> Bitmap?,
        localFrameDecoder: (Playable, Long) -> Bitmap? = { playable, positionMs ->
            decodeLocalKeyframe(context.applicationContext, playable, positionMs)
        },
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        transport = transport,
        bitmapDecoder = bitmapDecoder,
        localFrameDecoder = localFrameDecoder,
        ioDispatcher = ioDispatcher,
        indexCache = VideoShotIndexCache(),
        sheetCache = SpriteSheetCache(),
    )

    override suspend fun load(playable: Playable?, positionMs: Long): SeekPreviewThumbnail =
        load(playable, positionMs, bvid = null)

    suspend fun load(
        playable: Playable?,
        positionMs: Long,
        bvid: String?,
    ): SeekPreviewThumbnail {
        val active = playable ?: return SeekPreviewThumbnail(reason = "正在准备画面预览")
        return when (active.sourceKind) {
            MediaSourceKind.Dash -> loadDashSprite(active, positionMs, bvid)
            MediaSourceKind.Progressive, MediaSourceKind.LocalFile -> loadLocalKeyframe(active, positionMs)
            else -> SeekPreviewThumbnail(reason = "当前媒体源不支持本地缩略图预览")
        }
    }

    private suspend fun loadDashSprite(
        active: Playable,
        positionMs: Long,
        bvid: String?,
    ): SeekPreviewThumbnail = withContext(ioDispatcher) {
        val resolvedBvid = resolveBvid(active, bvid)
            ?: return@withContext SeekPreviewThumbnail(reason = "当前视频缺少有效的 BV 号")
        if (active.cid <= 0L) {
            return@withContext SeekPreviewThumbnail(reason = "当前视频缺少有效的 cid")
        }
        val cacheKey = "$resolvedBvid:${active.cid}"
        val index = indexCache.get(cacheKey) ?: run {
            val fetched = fetchVideoShotIndex(resolvedBvid, active.cid)
                ?: return@withContext SeekPreviewThumbnail(reason = "网络缩略图索引暂不可用")
            ensureActive()
            indexCache.put(cacheKey, fetched)
            fetched
        }
        ensureActive()
        val frame = index.frameAt(positionMs)
            ?: return@withContext SeekPreviewThumbnail(reason = "目标位置没有可用预览")
        val sheet = sheetCache.get(frame.url) ?: run {
            val fetched = fetchSpriteSheet(frame, resolvedBvid)
                ?: return@withContext SeekPreviewThumbnail(reason = "网络缩略图暂不可用")
            ensureActive()
            sheetCache.put(frame.url, fetched)
            fetched
        }
        ensureActive()
        val preview = runCatching { cropPreview(sheet, frame) }.getOrNull()
            ?: return@withContext SeekPreviewThumbnail(reason = "网络缩略图解码失败")
        ensureActive()
        SeekPreviewThumbnail(bitmap = preview)
    }

    private suspend fun fetchVideoShotIndex(bvid: String, cid: Long): VideoShotIndex? {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("api.bilibili.com")
            .addPathSegments("x/player/videoshot")
            .addQueryParameter("bvid", bvid)
            .addQueryParameter("cid", cid.toString())
            .addQueryParameter("index", "1")
            .build()
        val response = try {
            transport.get(url, videoShotHeaders(bvid), SeekPreviewLimits.MAX_INDEX_RESPONSE_BYTES)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return null
        }
        if (response.statusCode !in 200..299) return null
        val root = runCatching {
            json.parseToJsonElement(response.body.decodeToString()) as? JsonObject
        }.getOrNull() ?: return null
        if ((root["code"] as? JsonPrimitive)?.intOrNull != 0) return null
        val data = root["data"] as? JsonObject ?: return null
        return parseVideoShotData(data)
    }

    private suspend fun fetchSpriteSheet(frame: SpriteFrame, bvid: String): Bitmap? {
        val url = frame.url.toHttpUrlOrNull() ?: return null
        if (normalizeVideoShotImageUrl(frame.url) != frame.url) return null
        val response = try {
            transport.get(
                url,
                imageHeaders("https://www.bilibili.com/video/$bvid"),
                SeekPreviewLimits.MAX_SPRITE_BYTES,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return null
        }
        if (response.statusCode !in 200..299) return null
        val mime = response.contentType?.substringBefore(';')?.trim().orEmpty()
        if (mime.isNotEmpty() && !mime.startsWith("image/", ignoreCase = true)) return null
        val sheet = try {
            bitmapDecoder(response.body)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return null
        } ?: return null
        if (sheet.width < frame.requiredSheetWidth || sheet.height < frame.requiredSheetHeight) {
            sheet.recycle()
            return null
        }
        return sheet
    }

    private suspend fun loadLocalKeyframe(
        active: Playable,
        positionMs: Long,
    ): SeekPreviewThumbnail = withContext(ioDispatcher) {
        active.videoTracks.firstOrNull { !it.primaryUrl.isNullOrBlank() }
            ?: return@withContext SeekPreviewThumbnail(reason = "当前视频暂无画面预览")
        val frame = try {
            localFrameDecoder(active, positionMs)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return@withContext SeekPreviewThumbnail(
                reason = "缩略图解码失败，当前源可能不支持随机取帧",
            )
        } ?: return@withContext SeekPreviewThumbnail(reason = "目标位置没有可用关键帧")
        val scaled = runCatching { scalePreview(frame) }.getOrNull()
            ?: return@withContext SeekPreviewThumbnail(reason = "缩略图解码失败，当前源可能不支持随机取帧")
        if (scaled !== frame) frame.recycle()
        SeekPreviewThumbnail(bitmap = scaled)
    }

    private fun cropPreview(sheet: Bitmap, frame: SpriteFrame): Bitmap? {
        val left = frame.x * frame.cellWidth
        val top = frame.y * frame.cellHeight
        if (left < 0 || top < 0 ||
            left + frame.cellWidth > sheet.width ||
            top + frame.cellHeight > sheet.height
        ) {
            return null
        }
        val cell = Bitmap.createBitmap(
            sheet,
            left,
            top,
            frame.cellWidth,
            frame.cellHeight,
        )
        val scaled = scalePreview(cell)
        if (scaled !== cell) cell.recycle()
        return scaled
    }

    private fun scalePreview(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) return source
        val ratio = minOf(
            SeekPreviewLimits.MAX_PREVIEW_WIDTH.toFloat() / width,
            SeekPreviewLimits.MAX_PREVIEW_HEIGHT.toFloat() / height,
            1f,
        )
        if (ratio >= 1f) return source
        return Bitmap.createScaledBitmap(
            source,
            (width * ratio).toInt().coerceAtLeast(1),
            (height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun resolveBvid(playable: Playable, bvid: String?): String? {
        val raw = if (bvid != null) bvid else playable.contentId
        return raw.trim().takeIf { BVID_REGEX.matches(it) }
    }

    private companion object {
        val BVID_REGEX = Regex("^BV[0-9A-Za-z]{10}$")
        const val BROWSER_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/15.2 Safari/605.1.15"
        val json = Json { ignoreUnknownKeys = true }

        val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(12, TimeUnit.SECONDS)
                .build()
        }

        fun videoShotHeaders(bvid: String): Map<String, String> = mapOf(
            "user-agent" to BROWSER_UA,
            "referer" to "https://www.bilibili.com/video/$bvid",
        )

        fun imageHeaders(referer: String): Map<String, String> = mapOf(
            "user-agent" to BROWSER_UA,
            "referer" to referer,
        )
    }
}

internal object SeekPreviewLimits {
    const val MAX_PREVIEW_WIDTH = 240
    const val MAX_PREVIEW_HEIGHT = 135
    const val MAX_INDEX_RESPONSE_BYTES = 512 * 1024
    const val MAX_SPRITE_BYTES = 8 * 1024 * 1024
    const val MAX_SPRITE_IMAGES = 64
    const val MAX_SPRITE_GRID_AXIS = 20
    const val MAX_SPRITE_CELL_SIDE = 640
    const val MAX_SPRITE_SHEET_SIDE = 4096
    const val MAX_SPRITE_SHEET_PIXELS = 4_000_000L
    const val MAX_INDEX_ENTRIES = 12_000
    const val MAX_INDEX_CACHE_ENTRIES = 8
    const val MAX_SHEET_CACHE_ENTRIES = 6
    const val MAX_SHEET_CACHE_BYTES = 24L * 1024L * 1024L
    const val INDEX_CACHE_TTL_MS = 10L * 60L * 1000L
    const val MAX_IMAGE_URL_LENGTH = 2048
}

internal data class SpriteFrame(
    val url: String,
    val x: Int,
    val y: Int,
    val cellWidth: Int,
    val cellHeight: Int,
    val requiredSheetWidth: Int,
    val requiredSheetHeight: Int,
)

internal data class VideoShotIndex(
    val imgXLen: Int,
    val imgYLen: Int,
    val cellWidth: Int,
    val cellHeight: Int,
    val imageUrls: List<String>,
    val timestampsSeconds: List<Long>,
) {
    val totalPerImage: Int get() = imgXLen * imgYLen
    val totalFrames: Int get() = totalPerImage * imageUrls.size

    fun frameIndexAt(positionMs: Long): Int {
        val seconds = positionMs.coerceAtLeast(0L) / 1000L
        val matched = timestampsSeconds.count { it <= seconds }
        // PiliPlus starts two seconds/index entries behind to avoid showing a future frame.
        return (matched - 2).coerceAtLeast(0).coerceAtMost(totalFrames - 1)
    }

    fun frameAt(positionMs: Long): SpriteFrame? {
        if (imageUrls.isEmpty() || totalPerImage <= 0) return null
        val index = frameIndexAt(positionMs)
        val page = (index / totalPerImage).coerceIn(0, imageUrls.lastIndex)
        val align = index % totalPerImage
        return SpriteFrame(
            url = imageUrls[page],
            x = align % imgXLen,
            y = align / imgXLen,
            cellWidth = cellWidth,
            cellHeight = cellHeight,
            requiredSheetWidth = imgXLen * cellWidth,
            requiredSheetHeight = imgYLen * cellHeight,
        )
    }
}

internal fun parseVideoShotData(data: JsonObject): VideoShotIndex? {
    val imgXLen = (data["img_x_len"] as? JsonPrimitive)?.intOrNull ?: return null
    val imgYLen = (data["img_y_len"] as? JsonPrimitive)?.intOrNull ?: return null
    val cellWidth = (data["img_x_size"] as? JsonPrimitive)?.doubleOrNull?.roundToInt() ?: return null
    val cellHeight = (data["img_y_size"] as? JsonPrimitive)?.doubleOrNull?.roundToInt() ?: return null
    if (imgXLen !in 1..SeekPreviewLimits.MAX_SPRITE_GRID_AXIS ||
        imgYLen !in 1..SeekPreviewLimits.MAX_SPRITE_GRID_AXIS ||
        cellWidth !in 1..SeekPreviewLimits.MAX_SPRITE_CELL_SIDE ||
        cellHeight !in 1..SeekPreviewLimits.MAX_SPRITE_CELL_SIDE
    ) {
        return null
    }
    if (imgXLen.toLong() * cellWidth > SeekPreviewLimits.MAX_SPRITE_SHEET_SIDE ||
        imgYLen.toLong() * cellHeight > SeekPreviewLimits.MAX_SPRITE_SHEET_SIDE
    ) {
        return null
    }
    val rawImages = data["image"] as? JsonArray ?: return null
    if (rawImages.isEmpty() || rawImages.size > SeekPreviewLimits.MAX_SPRITE_IMAGES) return null
    val imageUrls = rawImages.map { element ->
        val raw = (element as? JsonPrimitive)?.contentOrNull ?: return null
        normalizeVideoShotImageUrl(raw) ?: return null
    }
    val totalFrames = imgXLen.toLong() * imgYLen * imageUrls.size
    if (totalFrames <= 0L || totalFrames > SeekPreviewLimits.MAX_INDEX_ENTRIES) return null
    val rawIndex = data["index"] as? JsonArray ?: return null
    if (rawIndex.isEmpty() || rawIndex.size > totalFrames.toInt()) return null
    val timestamps = rawIndex.map { element ->
        val value = (element as? JsonPrimitive)?.intOrNull ?: return null
        if (value < 0) return null
        value.toLong()
    }
    return VideoShotIndex(
        imgXLen = imgXLen,
        imgYLen = imgYLen,
        cellWidth = cellWidth,
        cellHeight = cellHeight,
        imageUrls = imageUrls,
        timestampsSeconds = timestamps,
    )
}

internal fun normalizeVideoShotImageUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > SeekPreviewLimits.MAX_IMAGE_URL_LENGTH) return null
    val normalized = when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
        trimmed.startsWith("//") -> "https:$trimmed"
        else -> return null
    }
    val parsed = normalized.toHttpUrlOrNull() ?: return null
    if (parsed.scheme != "https" || parsed.port != 443) return null
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    val host = parsed.host.lowercase()
    val allowedHost = host == "hdslb.com" ||
        host.endsWith(".hdslb.com") ||
        host == "biliimg.com" ||
        host.endsWith(".biliimg.com")
    if (!allowedHost) return null
    return parsed.toString()
}

internal fun decodePreviewBitmap(bytes: ByteArray): Bitmap? {
    if (bytes.isEmpty() || bytes.size > SeekPreviewLimits.MAX_SPRITE_BYTES) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0 ||
        width > SeekPreviewLimits.MAX_SPRITE_SHEET_SIDE ||
        height > SeekPreviewLimits.MAX_SPRITE_SHEET_SIDE ||
        width.toLong() * height > SeekPreviewLimits.MAX_SPRITE_SHEET_PIXELS
    ) {
        return null
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

private fun decodeLocalKeyframe(
    appContext: Context,
    active: Playable,
    positionMs: Long,
): Bitmap? {
    val track = active.videoTracks.firstOrNull { !it.primaryUrl.isNullOrBlank() } ?: return null
    val url = track.primaryUrl?.trim().orEmpty()
    val retriever = MediaMetadataRetriever()
    return try {
        when {
            url.startsWith("content://") -> retriever.setDataSource(appContext, Uri.parse(url))
            url.startsWith("file://") -> retriever.setDataSource(Uri.parse(url).path)
            url.startsWith("/") -> retriever.setDataSource(url)
            else -> retriever.setDataSource(url, active.headers)
        }
        retriever.getFrameAtTime(
            positionMs.coerceAtLeast(0L) * 1000L,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        )
    } finally {
        runCatching { retriever.release() }
    }
}

internal data class PreviewHttpResponse(
    val statusCode: Int,
    val contentType: String?,
    val body: ByteArray,
)

internal interface PreviewHttpTransport {
    suspend fun get(
        url: HttpUrl,
        headers: Map<String, String>,
        maxBytes: Int,
    ): PreviewHttpResponse
}

internal class OkHttpPreviewTransport(
    private val client: OkHttpClient,
) : PreviewHttpTransport {
    override suspend fun get(
        url: HttpUrl,
        headers: Map<String, String>,
        maxBytes: Int,
    ): PreviewHttpResponse = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder()
            .url(url)
            .get()
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val body = it.body ?: throw IOException("Missing response body")
                        val declared = body.contentLength()
                        if (declared > maxBytes.toLong()) {
                            throw IOException("Response body exceeds limit")
                        }
                        val output = ByteArrayOutputStream(
                            declared.takeIf { it in 0..maxBytes.toLong() }?.toInt() ?: 8_192,
                        )
                        val buffer = ByteArray(8_192)
                        var total = 0
                        body.byteStream().use { stream ->
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > maxBytes) {
                                    throw IOException("Response body exceeds limit")
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                        val result = PreviewHttpResponse(
                            statusCode = it.code,
                            contentType = it.header("Content-Type"),
                            body = output.toByteArray(),
                        )
                        if (continuation.isActive) continuation.resume(result)
                    }
                } catch (error: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }
}

private data class CachedVideoShotIndex(
    val value: VideoShotIndex,
    val expiresAtMillis: Long,
)

internal class VideoShotIndexCache(
    private val maxEntries: Int = SeekPreviewLimits.MAX_INDEX_CACHE_ENTRIES,
    private val ttlMillis: Long = SeekPreviewLimits.INDEX_CACHE_TTL_MS,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private val entries = LinkedHashMap<String, CachedVideoShotIndex>(16, 0.75f, true)

    fun get(key: String): VideoShotIndex? = synchronized(entries) {
        val now = clockMillis()
        val cached = entries[key]
        if (cached == null) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.expiresAtMillis <= now) iterator.remove()
            }
            return null
        }
        if (cached.expiresAtMillis <= now) {
            entries.remove(key)
            return null
        }
        cached.value
    }

    fun put(key: String, value: VideoShotIndex) = synchronized(entries) {
        entries[key] = CachedVideoShotIndex(value, clockMillis() + ttlMillis)
        while (entries.size > maxEntries) {
            entries.remove(entries.entries.first().key)
        }
    }
}

internal class SpriteSheetCache(
    private val maxEntries: Int = SeekPreviewLimits.MAX_SHEET_CACHE_ENTRIES,
    private val maxBytes: Long = SeekPreviewLimits.MAX_SHEET_CACHE_BYTES,
) {
    private data class Entry(val bitmap: Bitmap, val bytes: Long)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var cachedBytes = 0L

    fun get(key: String): Bitmap? = synchronized(entries) { entries[key]?.bitmap }

    fun put(key: String, bitmap: Bitmap) {
        val bytes = bitmap.allocationByteCount.toLong()
        if (bytes <= 0L || bytes > maxBytes) return
        synchronized(entries) {
            val previous = entries.put(key, Entry(bitmap, bytes))
            if (previous != null) cachedBytes -= previous.bytes
            cachedBytes += bytes
            while (entries.size > maxEntries || cachedBytes > maxBytes) {
                val oldest = entries.entries.firstOrNull() ?: break
                cachedBytes -= oldest.value.bytes
                entries.remove(oldest.key)
            }
        }
    }
}
