package dev.biliglass.playback.media3

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaError
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.CdnFailoverPolicy
import dev.biliglass.playback.TrackKind
import java.io.IOException
import java.util.Locale

// The data source has already tried the alternate URLs. Give the owner a chance to
// refresh an expired DASH URL instead of retrying the same signed request.
@OptIn(markerClass = [UnstableApi::class])
internal class DashLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val status = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (status == 403 || status == 410) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

enum class TransportKind {
    Progressive,
    LiveFlv,
    Hls,
    DashManifest,
    DashGenerated,
    LocalFile,
}

data class SourceUnit(
    val track: MediaTrack,
    val url: String,
    val mimeType: String?,
    val cacheKey: String = track.stableId,
)

sealed interface SourcePlan {
    val headers: Map<String, String>
    val startOffsetMs: Long
    val expectedDurationMs: Long

    data class Single(
        val transport: TransportKind,
        val unit: SourceUnit,
        override val headers: Map<String, String>,
        override val startOffsetMs: Long,
        override val expectedDurationMs: Long,
    ) : SourcePlan

    data class Merged(
        val transport: TransportKind,
        val video: SourceUnit?,
        val audio: SourceUnit?,
        override val headers: Map<String, String>,
        override val startOffsetMs: Long,
        override val expectedDurationMs: Long,
    ) : SourcePlan

    data class Manifest(
        val transport: TransportKind,
        val url: String,
        override val headers: Map<String, String>,
        override val startOffsetMs: Long,
        override val expectedDurationMs: Long,
    ) : SourcePlan

    data class GeneratedDash(
        val manifestXml: String,
        override val headers: Map<String, String>,
        override val startOffsetMs: Long,
        override val expectedDurationMs: Long,
        val failoverUrls: Map<String, List<String>> = emptyMap(),
        val mediaId: String = "generated-dash",
    ) : SourcePlan

    data class Failure(val error: MediaError) : SourcePlan {
        override val headers: Map<String, String> = emptyMap()
        override val startOffsetMs: Long = 0L
        override val expectedDurationMs: Long = 0L
    }
}

/**
 * Pure source planning keeps Media3 construction behind a deterministic contract. DASH uses a
 * generated MPD when segment ranges or separate tracks are present; HLS/FLV/progressive/local
 * sources keep their transport semantics.
 */
@OptIn(markerClass = [UnstableApi::class])
object PlaybackSourcePlanner {
    private val allowedSchemes = setOf("http", "https", "file", "content", "asset", "android.resource", "data")

    fun plan(
        playable: Playable,
        video: MediaTrack?,
        audio: MediaTrack?,
    ): SourcePlan {
        val headers = playable.headers.filterKeys { it.isNotBlank() }
        playable.manifestUrl?.let { manifestUrl ->
            if (manifestUrl.isBlank()) {
                return SourcePlan.Failure(MediaError.Unsupported("清单地址为空", "manifest-url", "manifest-url"))
            }
            val transport = when (playable.sourceKind) {
                MediaSourceKind.Dash -> TransportKind.DashManifest
                MediaSourceKind.Hls -> TransportKind.Hls
                MediaSourceKind.LiveFlv -> TransportKind.LiveFlv
                MediaSourceKind.LocalFile -> TransportKind.LocalFile
                MediaSourceKind.Progressive -> TransportKind.Progressive
            }
            return SourcePlan.Manifest(
                transport = transport,
                url = manifestUrl.trim(),
                headers = headers,
                startOffsetMs = playable.timeBase.startOffsetMs.coerceAtLeast(0L),
                expectedDurationMs = playable.timeBase.durationMs.coerceAtLeast(0L),
            )
        }
        if (video == null && audio == null) {
            return SourcePlan.Failure(MediaError.Unsupported("没有可播放轨道", "no-tracks", "no-tracks"))
        }
        video?.let { validateTrack(it) }?.let { return SourcePlan.Failure(it) }
        audio?.let { validateTrack(it) }?.let { return SourcePlan.Failure(it) }
        val videoUrl = video?.primaryUrl?.trim().orEmpty()
        val audioUrl = audio?.primaryUrl?.trim().orEmpty()
        if (video != null && videoUrl.isEmpty()) {
            return SourcePlan.Failure(MediaError.Unsupported("视频轨道缺少地址", "missing-url", "missing-url"))
        }
        if (audio != null && audioUrl.isEmpty()) {
            return SourcePlan.Failure(MediaError.Unsupported("音频轨道缺少地址", "missing-url", "missing-url"))
        }
        val startOffset = playable.timeBase.startOffsetMs.coerceAtLeast(0L)
        val duration = playable.timeBase.durationMs.coerceAtLeast(0L)
        if (playable.sourceKind == MediaSourceKind.Dash) {
            val failoverUrls = buildMap {
                listOfNotNull(video, audio).forEach { track ->
                    val primary = track.primaryUrl?.trim().orEmpty()
                    val ordered = CdnFailoverPolicy.orderedUrls(track)
                    if (primary.isNotEmpty() && ordered.size > 1) put(primary, ordered)
                }
            }
            return SourcePlan.GeneratedDash(
                manifestXml = DashManifestWriter.write(playable, video, audio),
                headers = headers,
                startOffsetMs = startOffset,
                expectedDurationMs = duration,
                failoverUrls = failoverUrls,
                mediaId = "generated-dash:${cacheScopeFor(playable)}:${playable.cid}",
            )
        }
        val hasSeparate = video != null &&
            audio != null &&
            !video.muxedAudio &&
            videoUrl != audioUrl
        if (hasSeparate) {
            val transport = transportFor(playable.sourceKind)
            return SourcePlan.Merged(
                transport = transport,
                video = sourceUnit(playable, video, playable.sourceKind),
                audio = sourceUnit(playable, audio, playable.sourceKind),
                headers = headers,
                startOffsetMs = startOffset,
                expectedDurationMs = duration,
            )
        }
        val track = video ?: audio ?: return SourcePlan.Failure(
            MediaError.Unsupported("没有可播放轨道", "no-tracks", "no-tracks"),
        )
        val transport = transportFor(playable.sourceKind)
        val unit = sourceUnit(playable, track, playable.sourceKind)
        return SourcePlan.Single(
            transport = transport,
            unit = unit,
            headers = headers,
            startOffsetMs = startOffset,
            expectedDurationMs = duration,
        )
    }

    private fun validateTrack(track: MediaTrack): MediaError? {
        if (!track.codec.isKnown) {
            return MediaError.Unsupported(
                "不支持的编码: ${track.codec.name}",
                "unsupported-codec",
                "unsupported-codec",
            )
        }
        val url = track.primaryUrl?.trim().orEmpty()
        if (url.isEmpty()) {
            return MediaError.Unsupported("轨道缺少播放地址", "missing-url", "missing-url")
        }
        if (!track.hasValidRange) {
            return MediaError.Unsupported("轨道范围无效", "invalid-range", "invalid-range")
        }
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme !in allowedSchemes) {
            return MediaError.Unsupported("不支持的播放地址协议", "unsupported-scheme", "unsupported-scheme")
        }
        return null
    }

    private fun transportFor(kind: MediaSourceKind): TransportKind = when (kind) {
        MediaSourceKind.Progressive -> TransportKind.Progressive
        MediaSourceKind.Dash -> TransportKind.DashGenerated
        MediaSourceKind.Hls -> TransportKind.Hls
        MediaSourceKind.LiveFlv -> TransportKind.LiveFlv
        MediaSourceKind.LocalFile -> TransportKind.LocalFile
    }

    private fun cacheScopeFor(playable: Playable): String =
        playable.localManifestId?.trim().takeUnless { it.isNullOrEmpty() }
            ?: playable.contentId.trim().ifEmpty { "cid-${playable.cid}" }

    internal fun cacheKeyFor(playable: Playable, track: MediaTrack): String {
        val scope = cacheScopeFor(playable)
        val urlPathHash = track.primaryUrl
            ?.trim()
            .orEmpty()
            .substringBefore('?')
            .hashCode()
            .toUInt()
            .toString(16)
        return "$scope:${playable.cid}:${track.stableId}:$urlPathHash"
    }

    private fun sourceUnit(playable: Playable, track: MediaTrack, kind: MediaSourceKind): SourceUnit = SourceUnit(
        track = track,
        url = track.primaryUrl!!.trim(),
        mimeType = sourceMimeType(track, kind),
        cacheKey = cacheKeyFor(playable, track),
    )

    private fun sourceMimeType(track: MediaTrack, kind: MediaSourceKind): String? = when (kind) {
        MediaSourceKind.Hls -> MimeTypes.APPLICATION_M3U8
        MediaSourceKind.LiveFlv -> MimeTypes.VIDEO_FLV
        MediaSourceKind.LocalFile -> track.mimeType.takeIf { it.contains('/') }
        MediaSourceKind.Dash -> containerMime(track)
        MediaSourceKind.Progressive -> containerMime(track)
    }

    private fun containerMime(track: MediaTrack): String {
        val raw = track.mimeType.lowercase().substringBefore(';').trim()
        if (raw in CONTAINER_MIME_TYPES) return raw
        return if (track.kind == TrackKind.Video) "video/mp4" else "audio/mp4"
    }

    private val CONTAINER_MIME_TYPES = setOf(
        "video/mp4",
        "video/webm",
        "video/x-flv",
        "video/mp2t",
        "video/quicktime",
        "video/x-matroska",
        "audio/mp4",
        "audio/webm",
        "audio/mpeg",
        "audio/ogg",
        "audio/flac",
        "application/x-mpegURL",
    )
}

internal object DashManifestWriter {
    fun write(playable: Playable, video: MediaTrack?, audio: MediaTrack?): String {
        val duration = formatDuration(playable.timeBase.durationMs.coerceAtLeast(0L))
        val adaptations = buildList {
            video?.let { add(adaptationSet(it, video = true)) }
            audio?.let { add(adaptationSet(it, video = false)) }
        }.joinToString("\n")
        return buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine(
                """<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" """ +
                    """mediaPresentationDuration="$duration" minBufferTime="PT1.5S" """ +
                    """profiles="urn:mpeg:dash:profile:isoff-on-demand:2011">""",
            )
            appendLine("""  <Period id="0" start="PT0S">""")
            appendLine(adaptations.prependIndent("    "))
            appendLine("  </Period>")
            appendLine("</MPD>")
        }
    }

    private fun adaptationSet(track: MediaTrack, video: Boolean): String {
        val kind = if (video) "video" else "audio"
        val adaptationId = if (video) "1" else "2"
        val mime = dashMime(track, video)
        val repAttributes = buildList {
            add("id=\"$kind-${track.qualityId ?: 0}-${track.codec.name}\"")
            add("bandwidth=\"${track.bandwidth.coerceAtLeast(1L)}\"")
            add("codecs=\"${escape(codecString(track))}\"")
            if (video) {
                track.width?.let { add("width=\"$it\"") }
                track.height?.let { add("height=\"$it\"") }
                track.frameRate?.takeIf { it > 0f }?.let {
                    val rate = "%.3f".format(Locale.US, it)
                    add("frameRate=\"$rate\"")
                }
            } else {
                track.sampleRate?.let { add("audioSamplingRate=\"$it\"") }
            }
        }.joinToString(" ")
        val segmentBase = track.segmentBase?.let { range ->
            val index = range.index?.takeIf { it.isValid }
            val init = range.initialization?.takeIf { it.isValid }
            if (index == null && init == null) {
                ""
            } else {
                buildString {
                    val indexAttribute = index?.let { " indexRange=\"${it.start}-${it.endInclusive}\"" }.orEmpty()
                    append("<SegmentBase$indexAttribute>")
                    init?.let { append("""<Initialization range="${it.start}-${it.endInclusive}"/>""") }
                    append("</SegmentBase>")
                }
            }
        }.orEmpty()
        return buildString {
            appendLine("""<AdaptationSet id="$adaptationId" contentType="$kind" mimeType="$mime" segmentAlignment="true" startWithSAP="1">""")
            appendLine("""  <Representation $repAttributes>""")
            track.primaryUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { url ->
                appendLine("""    <BaseURL>${escape(url)}</BaseURL>""")
            }
            if (segmentBase.isNotEmpty()) appendLine("    $segmentBase")
            appendLine("  </Representation>")
            append("</AdaptationSet>")
        }
    }

    private fun codecString(track: MediaTrack): String =
        track.codecs?.takeIf { it.isNotBlank() } ?: when (track.codec) {
            MediaCodec.Avc -> "avc1.640028"
            MediaCodec.Hevc -> "hvc1.1.6.L120.90"
            MediaCodec.Av1 -> "av01.0.08M.08"
            MediaCodec.Vp9 -> "vp09.00.31.08"
            MediaCodec.Aac -> "mp4a.40.2"
            MediaCodec.Flac -> "flac"
            MediaCodec.Opus -> "opus"
            MediaCodec.Eac3 -> "ec-3"
            is MediaCodec.Unknown -> "unknown"
        }

    private fun dashMime(track: MediaTrack, video: Boolean): String {
        val raw = track.mimeType.lowercase().substringBefore(';').trim()
        if (raw in DASH_MIME_TYPES && ((video && raw.startsWith("video/")) || (!video && raw.startsWith("audio/")))) {
            return raw
        }
        return if (video) "video/mp4" else "audio/mp4"
    }

    private fun formatDuration(ms: Long): String =
        "PT${"%.3f".format(Locale.US, ms / 1000.0)}S"

    private fun escape(raw: String): String = buildString(raw.length) {
        raw.forEach { character ->
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(character)
            }
        }
    }

    private val DASH_MIME_TYPES = setOf(
        "video/mp4",
        "video/webm",
        "audio/mp4",
        "audio/webm",
        "audio/flac",
        "audio/ogg",
    )
}

sealed interface MediaSourceOutcome {
    data class Success(val source: MediaSource) : MediaSourceOutcome
    data class Failure(val error: MediaError) : MediaSourceOutcome
}

@OptIn(markerClass = [UnstableApi::class])
class Media3SourceFactory(
    private val context: Context,
    private val metadata: MediaMetadata = MediaMetadata.EMPTY,
) {
    fun create(
        playable: Playable,
        video: MediaTrack?,
        audio: MediaTrack?,
    ): MediaSourceOutcome {
        val plan = PlaybackSourcePlanner.plan(playable, video, audio)
        if (plan is SourcePlan.Failure) return MediaSourceOutcome.Failure(plan.error)
        return try {
            val source = when (plan) {
                is SourcePlan.Failure -> return MediaSourceOutcome.Failure(plan.error)
                is SourcePlan.Single -> singleSource(plan)
                is SourcePlan.Merged -> mergedSource(plan)
                is SourcePlan.Manifest -> manifestSource(plan)
                is SourcePlan.GeneratedDash -> generatedDashSource(plan)
            }
            val clipped = if (plan.startOffsetMs > 0L) {
                ClippingMediaSource(source, plan.startOffsetMs * 1000L)
            } else {
                source
            }
            MediaSourceOutcome.Success(clipped)
        } catch (_: Throwable) {
            MediaSourceOutcome.Failure(
                MediaError.Unsupported("无法创建媒体源", "source-create", "source-create"),
            )
        }
    }

    private fun singleSource(plan: SourcePlan.Single): MediaSource {
        val useCache = plan.transport != TransportKind.LocalFile
        val dataSource = if (useCache) {
            dataSourceFactory(plan.headers, plan.unit.track)
        } else {
            upstreamDataSourceFactory(plan.headers, plan.unit.track)
        }
        val item = mediaItem(plan.unit, plan.expectedDurationMs, useCustomCacheKey = useCache)
        return when (plan.transport) {
            TransportKind.Hls -> HlsMediaSource.Factory(dataSource).createMediaSource(item)
            TransportKind.DashManifest -> DashMediaSource.Factory(dataSource).createMediaSource(item)
            TransportKind.DashGenerated -> error("single generated dash is not supported")
            else -> ProgressiveMediaSource.Factory(dataSource).createMediaSource(item)
        }
    }

    private fun mergedSource(plan: SourcePlan.Merged): MediaSource {
        val useCache = plan.transport != TransportKind.LocalFile
        val sources = buildList {
            plan.video?.let {
                val factory = if (useCache) dataSourceFactory(plan.headers, it.track) else upstreamDataSourceFactory(plan.headers, it.track)
                add(progressiveSource(it, factory, plan.expectedDurationMs, useCustomCacheKey = useCache))
            }
            plan.audio?.let {
                val factory = if (useCache) dataSourceFactory(plan.headers, it.track) else upstreamDataSourceFactory(plan.headers, it.track)
                add(progressiveSource(it, factory, plan.expectedDurationMs, useCustomCacheKey = useCache))
            }
        }
        if (sources.isEmpty()) error("merged source without tracks")
        return if (sources.size == 1) sources.single() else MergingMediaSource(*sources.toTypedArray())
    }

    private fun progressiveSource(
        unit: SourceUnit,
        dataSource: DataSource.Factory,
        durationMs: Long,
        useCustomCacheKey: Boolean = true,
    ): MediaSource = ProgressiveMediaSource.Factory(dataSource)
        .createMediaSource(mediaItem(unit, durationMs, useCustomCacheKey = useCustomCacheKey))

    private fun manifestSource(plan: SourcePlan.Manifest): MediaSource {
        val dataSource = dataSourceFactory(plan.headers)
        val item = MediaItem.Builder()
            .setMediaMetadata(metadata)
            .setUri(plan.url)
            .setMediaId("manifest:${plan.transport}")
            .build()
        return when (plan.transport) {
            TransportKind.DashManifest -> DashMediaSource.Factory(dataSource).createMediaSource(item)
            TransportKind.Hls -> HlsMediaSource.Factory(dataSource).createMediaSource(item)
            else -> ProgressiveMediaSource.Factory(dataSource).createMediaSource(item)
        }
    }

    private fun generatedDashSource(plan: SourcePlan.GeneratedDash): MediaSource {
        val upstream = if (plan.failoverUrls.isEmpty()) {
            upstreamDataSourceFactory(plan.headers)
        } else {
            CdnFailoverDataSourceFactory(context, plan.headers, plan.failoverUrls)
        }
        // Wrap generated DASH segment requests with the bounded media cache as well, matching
        // progressive/HLS paths so offline-seekable segments survive rewind and quality loops.
        val dataSource = MediaCacheController.wrap(context, upstream)
        val encoded = Base64.encodeToString(plan.manifestXml.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val item = MediaItem.Builder()
            .setMediaMetadata(metadata)
            .setUri("data:application/dash+xml;base64,$encoded")
            .setMediaId(plan.mediaId)
            .build()
        return DashMediaSource.Factory(dataSource)
            .setLoadErrorHandlingPolicy(DashLoadErrorPolicy())
            .createMediaSource(item)
    }

    private fun mediaItem(unit: SourceUnit, durationMs: Long, useCustomCacheKey: Boolean = true): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaMetadata(metadata)
            .setUri(unit.url)
            .setMediaId(unit.cacheKey)
        if (useCustomCacheKey) builder.setCustomCacheKey(unit.cacheKey)
        unit.mimeType?.let(builder::setMimeType)
        if (durationMs > 0L) builder.setTag(durationMs)
        return builder.build()
    }

    private fun dataSourceFactory(headers: Map<String, String>, track: MediaTrack? = null): DataSource.Factory =
        MediaCacheController.wrap(context, upstreamDataSourceFactory(headers, track))

    private fun upstreamDataSourceFactory(headers: Map<String, String>, track: MediaTrack? = null): DataSource.Factory {
        val primary = track?.primaryUrl?.trim().orEmpty()
        val ordered = track?.let { CdnFailoverPolicy.orderedUrls(it) }.orEmpty()
        return if (primary.isNotEmpty() && ordered.size > 1) {
            CdnFailoverDataSourceFactory(context, headers, mapOf(primary to ordered))
        } else {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(headers)
                .setConnectTimeoutMs(MEDIA_TIMEOUT_MS)
                .setReadTimeoutMs(MEDIA_TIMEOUT_MS)
                .setAllowCrossProtocolRedirects(false)
            DefaultDataSource.Factory(context, httpFactory)
        }
    }

    private companion object {
        const val MEDIA_TIMEOUT_MS = 10_000
    }
}

/** Tries explicitly mapped CDN candidates and can resume a broken read on a later candidate. */
@OptIn(markerClass = [UnstableApi::class])
internal class CdnFailoverDataSourceFactory(
    private val context: Context,
    private val headers: Map<String, String>,
    private val candidatesByPrimary: Map<String, List<String>>,
) : DataSource.Factory {
    override fun createDataSource(): DataSource = CdnFailoverDataSource(context, headers, candidatesByPrimary)
}

@OptIn(markerClass = [UnstableApi::class])
internal class CdnFailoverDataSource(
    private val context: Context,
    private val headers: Map<String, String>,
    private val candidatesByPrimary: Map<String, List<String>>,
) : DataSource {
    private data class RequestState(
        val originalSpec: DataSpec,
        val candidates: List<String>,
        var nextCandidateIndex: Int = 0,
        var bytesRead: Long = 0L,
    )

    private data class ActiveSource(
        val dataSource: DataSource,
        val expectedBytes: Long?,
        var bytesRead: Long = 0L,
    )

    private val listeners = mutableListOf<TransferListener>()
    private var active: ActiveSource? = null
    private var request: RequestState? = null
    private var lastError: IOException? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
        active?.dataSource?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        closeActiveQuietly()
        request = null
        lastError = null
        val newRequest = RequestState(
            originalSpec = dataSpec,
            candidates = equivalentCandidates(dataSpec.uri.toString()),
        )
        request = newRequest
        val openedLength = openNextCandidate(newRequest)
        if (openedLength != null) return openedLength
        request = null
        throw lastError ?: IOException("所有 CDN 地址均不可用")
    }

    private fun openNextCandidate(current: RequestState): Long? {
        while (current.nextCandidateIndex < current.candidates.size) {
            val url = current.candidates[current.nextCandidateIndex++]
            val source = newDataSource()
            val sourceSpec = current.originalSpec
                .subrange(current.bytesRead, remainingLength(current))
                .withUri(Uri.parse(url))
            try {
                val openedLength = source.open(sourceSpec)
                active = ActiveSource(
                    dataSource = source,
                    expectedBytes = openedLength.takeIf { it >= 0L },
                )
                lastError = null
                return openedLength
            } catch (error: IOException) {
                lastError = error
                runCatching { source.close() }
            }
        }
        return null
    }

    private fun remainingLength(current: RequestState): Long {
        val length = current.originalSpec.length
        return if (length == C.LENGTH_UNSET.toLong()) {
            C.LENGTH_UNSET.toLong()
        } else {
            (length - current.bytesRead).coerceAtLeast(0L)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            val current = request ?: throw IOException("CDN 数据源尚未打开")
            if (length == 0) return 0
            if (current.originalSpec.length != C.LENGTH_UNSET.toLong() && current.bytesRead >= current.originalSpec.length) {
                return C.RESULT_END_OF_INPUT
            }
            val currentActive = active ?: throw IOException("CDN 数据源尚未打开")
            val count = try {
                currentActive.dataSource.read(buffer, offset, length)
            } catch (error: IOException) {
                switchAfterReadFailure(current, error)
                continue
            }
            if (count > 0) {
                current.bytesRead += count.toLong()
                currentActive.bytesRead += count.toLong()
                return count
            }
            if (count == C.RESULT_END_OF_INPUT && currentActive.isPrematureEnd()) {
                switchAfterReadFailure(current, IOException("CDN 读取在响应结束前中断"))
                continue
            }
            return count
        }
    }

    private fun ActiveSource.isPrematureEnd(): Boolean =
        expectedBytes?.let { bytesRead < it } == true

    private fun switchAfterReadFailure(current: RequestState, error: IOException) {
        closeActiveQuietly()
        lastError = error
        if (openNextCandidate(current) == null) {
            request = null
            throw lastError ?: error
        }
    }

    private fun equivalentCandidates(requestedUri: String): List<String> {
        val requested = requestedUri.trim()
        // Only an exact primary mapping is an equivalence declaration. Matching a
        // query-stripped path could pair signed URLs for different resources.
        val mapped = candidatesByPrimary.entries
            .firstOrNull { (primary, _) -> primary.trim() == requested }
            ?.value
            .orEmpty()
        val candidates = linkedSetOf<String>()
        (listOf(requested) + mapped).forEach { raw ->
            val candidate = raw.trim()
            if (candidate.isNotEmpty()) candidates += candidate
        }
        return candidates.toList()
    }

    private fun newDataSource(): DataSource {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(10_000)
            .setAllowCrossProtocolRedirects(false)
        // DefaultDataSource keeps data:, file:, content and asset schemes working while
        // delegating HTTP(S) candidates to the configured HTTP data source.
        return DefaultDataSource.Factory(context, httpFactory).createDataSource().also { source ->
            listeners.forEach(source::addTransferListener)
        }
    }

    override fun getUri(): Uri? = active?.dataSource?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        active?.dataSource?.responseHeaders ?: emptyMap()

    override fun close() {
        closeActiveQuietly()
        request = null
    }

    private fun closeActiveQuietly() {
        val source = active?.dataSource
        active = null
        source?.let { runCatching { it.close() } }
    }
}
