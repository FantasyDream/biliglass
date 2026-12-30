package dev.biliglass.playback

import dev.biliglass.data.session.AccountRole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs

enum class TrackKind(val stableKey: String) {
    Video("video"),
    Audio("audio"),
}

enum class MediaSourceKind(val stableKey: String) {
    Progressive("progressive"),
    Dash("dash"),
    Hls("hls"),
    LiveFlv("live_flv"),
    LocalFile("local_file"),
}

enum class TimeBaseUnit(val stableKey: String) {
    Milliseconds("ms"),
    Microseconds("us"),
}

/** DASH SegmentBase "start-end" byte offsets are inclusive at both ends. */
data class ByteRange(
    val start: Long,
    val endInclusive: Long,
) {
    val isValid: Boolean get() = start >= 0L && endInclusive >= start
    val length: Long get() = if (isValid) endInclusive - start + 1L else 0L

    companion object {
        val INVALID = ByteRange(start = 0L, endInclusive = -1L)

        fun parse(raw: String?): ByteRange? {
            val parts = raw?.trim()?.split('-') ?: return null
            if (parts.size != 2) return null
            val start = parts[0].trim().toLongOrNull() ?: return null
            val end = parts[1].trim().toLongOrNull() ?: return null
            return ByteRange(start, end).takeIf { it.isValid }
        }
    }
}

data class SegmentBaseRange(
    val initialization: ByteRange? = null,
    val index: ByteRange? = null,
) {
    val isValid: Boolean get() = (initialization?.isValid ?: true) && (index?.isValid ?: true)
}

sealed interface MediaCodec {
    val name: String
    val mimeType: String?
    val isVideo: Boolean get() = false
    val isAudio: Boolean get() = false
    val isKnown: Boolean get() = mimeType != null

    data object Avc : MediaCodec {
        override val name: String = "avc"
        override val mimeType: String = "video/avc"
        override val isVideo: Boolean = true
    }

    data object Hevc : MediaCodec {
        override val name: String = "hevc"
        override val mimeType: String = "video/hevc"
        override val isVideo: Boolean = true
    }

    data object Av1 : MediaCodec {
        override val name: String = "av1"
        override val mimeType: String = "video/av01"
        override val isVideo: Boolean = true
    }

    data object Vp9 : MediaCodec {
        override val name: String = "vp9"
        override val mimeType: String = "video/x-vnd.on2.vp9"
        override val isVideo: Boolean = true
    }

    data object Aac : MediaCodec {
        override val name: String = "aac"
        override val mimeType: String = "audio/mp4a-latm"
        override val isAudio: Boolean = true
    }

    data object Eac3 : MediaCodec {
        override val name: String = "eac3"
        override val mimeType: String = "audio/eac3"
        override val isAudio: Boolean = true
    }

    data object Opus : MediaCodec {
        override val name: String = "opus"
        override val mimeType: String = "audio/opus"
        override val isAudio: Boolean = true
    }

    data object Flac : MediaCodec {
        override val name: String = "flac"
        override val mimeType: String = "audio/flac"
        override val isAudio: Boolean = true
    }

    /** Unknown codecs keep their original wire name so the rejection is explainable. */
    data class Unknown(override val name: String) : MediaCodec {
        override val mimeType: String? = null
    }

    fun acceptsMime(mimeType: String?): Boolean {
        if (mimeType.isNullOrBlank()) return true
        val mime = mimeType.lowercase().substringBefore(';').trim()
        if (mime in setOf("application/x-mpegurl", "application/vnd.apple.mpegurl")) return true
        return when (this) {
            Avc -> mime in setOf(
                "video/avc",
                "video/h264",
                "video/mp4",
                "video/x-flv",
                "video/mp2t",
                "video/quicktime",
                "video/x-matroska",
            )
            Hevc -> mime in setOf(
                "video/hevc",
                "video/h265",
                "video/mp4",
                "video/x-flv",
                "video/mp2t",
                "video/quicktime",
                "video/x-matroska",
            )
            Av1 -> mime in setOf(
                "video/av01",
                "video/av1",
                "video/mp4",
                "video/x-flv",
                "video/mp2t",
                "video/x-matroska",
            )
            Vp9 -> mime in setOf(
                "video/x-vnd.on2.vp9",
                "video/webm",
                "video/mp4",
                "video/x-matroska",
            )
            Aac -> mime in setOf("audio/mp4a-latm", "audio/mp4", "audio/aac", "audio/x-flv")
            Eac3 -> mime in setOf("audio/eac3", "audio/eac3-joc", "audio/mp4")
            Opus -> mime in setOf("audio/opus", "audio/webm", "audio/ogg")
            Flac -> mime in setOf("audio/flac", "audio/x-flac", "audio/mp4")
            is Unknown -> true
        }
    }

    companion object {
        fun fromFields(mimeType: String?, codecs: String?, codecId: Int?): MediaCodec {
            val mime = mimeType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
            val codec = codecs?.lowercase()?.trim().orEmpty()
            return when {
                mime == "video/avc" || mime == "video/h264" ||
                    codec.startsWith("avc") || codec.startsWith("h264") ||
                    (codecId == 7 && (mime.isEmpty() || mime.startsWith("video/"))) -> Avc
                mime == "video/hevc" || mime == "video/h265" ||
                    codec.startsWith("hvc") || codec.startsWith("hev") || codec.startsWith("h265") ||
                    (codecId == 12 && (mime.isEmpty() || mime.startsWith("video/"))) -> Hevc
                mime == "video/av01" || codec.startsWith("av01") ||
                    (codecId == 13 && (mime.isEmpty() || mime.startsWith("video/"))) -> Av1
                mime == "video/x-vnd.on2.vp9" || codec.startsWith("vp09") || codec.startsWith("vp9") -> Vp9
                mime == "audio/mp4a-latm" || codec.startsWith("mp4a") ||
                    (mime == "audio/mp4" && (codec.isEmpty() || codec.startsWith("mp4a"))) -> Aac
                mime == "audio/eac3" || mime == "audio/eac3-joc" || codec.startsWith("ec-3") || codec == "eac3" -> Eac3
                mime == "audio/opus" || codec.startsWith("opus") -> Opus
                mime == "audio/flac" || codec.startsWith("flac") -> Flac
                else -> Unknown(codec.ifEmpty { mime }.ifEmpty { codecId?.let { "codec:$it" } ?: "unknown" })
            }
        }
    }
}

data class MediaTrack(
    val kind: TrackKind,
    val sourceKind: MediaSourceKind,
    val codec: MediaCodec,
    val mimeType: String,
    val urls: List<String>,
    val codecs: String? = null,
    val qualityId: Int? = null,
    val bandwidth: Long = 0L,
    val width: Int? = null,
    val height: Int? = null,
    val frameRate: Float? = null,
    val channels: Int? = null,
    val sampleRate: Int? = null,
    val segmentBase: SegmentBaseRange? = null,
    val byteRange: ByteRange? = null,
    val muxedAudio: Boolean = false,
) {
    val primaryUrl: String? get() = urls.firstOrNull()
    val fallbackUrls: List<String> get() = urls.drop(1)
    val stableId: String get() = "${kind.stableKey}:${qualityId ?: -1}:${codec.name}:${mimeType.lowercase()}"
    val hasValidRange: Boolean get() = (byteRange?.isValid ?: true) && (segmentBase?.isValid ?: true)
    val isKindCodecConsistent: Boolean get() = when (kind) {
        TrackKind.Video -> codec.isVideo
        TrackKind.Audio -> codec.isAudio
    }
    val isMimeCompatible: Boolean get() = codec.acceptsMime(mimeType)
}

data class MediaTimeBase(
    val unit: TimeBaseUnit = TimeBaseUnit.Milliseconds,
    val durationMs: Long,
    val videoDurationMs: Long? = null,
    val audioDurationMs: Long? = null,
    val startOffsetMs: Long = 0L,
) {
    val effectiveVideoDurationMs: Long get() = videoDurationMs ?: durationMs
    val effectiveAudioDurationMs: Long get() = audioDurationMs ?: durationMs
    val durationDriftMs: Long get() = abs(effectiveVideoDurationMs - effectiveAudioDurationMs)
    val hasDurationDrift: Boolean get() = durationDriftMs > PlayableValidator.DurationDriftToleranceMs
}

/** A subtitle track advertised by playurl or the player info endpoint. */
data class PlayableSubtitle(
    val id: Long? = null,
    val lan: String,
    val lanDoc: String? = null,
    val url: String? = null,
    val isAi: Boolean = false,
)

/** A server-side AI dub/language option returned by playurl. */
data class PlayableLanguage(
    val lang: String,
    val title: String? = null,
    val subtitleLang: String? = null,
    val isAi: Boolean = false,
)

/** Intro/outro or sponsor clip supplied by the playurl response in seconds. */
data class PlayableClipSegment(
    val startMs: Long,
    val endMs: Long,
    val category: String,
)

/** Ordered CDN candidates with a deterministic failover limit. */
data class CdnCandidates(
    val urls: List<String>,
    val maxAttempts: Int = 3,
) {
    val ordered: List<String> get() = urls.filter { it.isNotBlank() }.distinct().take(maxAttempts.coerceAtLeast(1))
    val primary: String? get() = ordered.firstOrNull()
    val backups: List<String> get() = ordered.drop(1)
}

object CdnFailoverPolicy {
    fun candidates(track: MediaTrack, maxAttempts: Int = 3): CdnCandidates =
        CdnCandidates(urls = track.urls, maxAttempts = maxAttempts)

    fun orderedUrls(track: MediaTrack, maxAttempts: Int = 3): List<String> =
        candidates(track, maxAttempts).ordered

    fun nextUrl(track: MediaTrack, failedUrl: String, maxAttempts: Int = 3): String? {
        val ordered = orderedUrls(track, maxAttempts)
        val index = ordered.indexOf(failedUrl)
        return if (index >= 0) ordered.getOrNull(index + 1) else ordered.firstOrNull { it != failedUrl }
    }
}

/** Immutable playback description normalized from a playurl response or an offline manifest. */
data class Playable(
    val contentId: String,
    val cid: Long,
    val accountRole: AccountRole = AccountRole.Main,
    val sourceKind: MediaSourceKind,
    val tracks: List<MediaTrack>,
    val headers: Map<String, String> = emptyMap(),
    val expiresAtMillis: Long? = null,
    val localManifestId: String? = null,
    val manifestUrl: String? = null,
    val timeBase: MediaTimeBase,
    val qualityId: Int? = null,
    val availableQualities: List<Int> = emptyList(),
    val subtitles: List<PlayableSubtitle> = emptyList(),
    val languages: List<PlayableLanguage> = emptyList(),
    val currentLanguage: String? = null,
    val clipSegments: List<PlayableClipSegment> = emptyList(),
    /** Server-side last watch position in milliseconds, used when no local progress exists. */
    val lastPlayTimeMs: Long = 0L,
    /** Server-side last played cid when the playurl response carries it. */
    val lastPlayCid: Long? = null,
    /** Quality ids advertised by support_formats, used to backfill missing video tracks. */
    val supportFormatQualities: List<Int> = emptyList(),
) {
    val videoTracks: List<MediaTrack> get() = tracks.filter { it.kind == TrackKind.Video }
    val audioTracks: List<MediaTrack> get() = tracks.filter { it.kind == TrackKind.Audio }

    fun isExpired(nowMillis: Long): Boolean = expiresAtMillis != null && nowMillis >= expiresAtMillis
}

object PlayableValidator {
    const val DurationDriftToleranceMs: Long = 500L

    fun validate(playable: Playable): MediaError? {
        if (playable.contentId.isBlank()) {
            return MediaError.Unsupported("缺少内容 ID", "content-id", "missing-content-id")
        }
        if (playable.cid < 0L) {
            return MediaError.Unsupported("无效的 cid: ${playable.cid}", "cid", "invalid-cid")
        }
        if (playable.tracks.isEmpty()) {
            return MediaError.Unsupported("没有音视频轨道", "tracks", "no-tracks")
        }
        val timeBase = playable.timeBase
        if (timeBase.durationMs < 0L ||
            timeBase.effectiveVideoDurationMs < 0L ||
            timeBase.effectiveAudioDurationMs < 0L ||
            timeBase.startOffsetMs < 0L
        ) {
            return MediaError.Unsupported("无效的媒体时长/起始偏移", "duration", "invalid-timing")
        }
        if (timeBase.hasDurationDrift) {
            return MediaError.Unsupported(
                message = "音视频时长不一致: 偏差 ${timeBase.durationDriftMs}ms",
                detail = "duration-drift",
                diagnosticId = "duration-drift",
            )
        }
        if (playable.tracks.none { track -> track.urls.any { it.isNotBlank() } }) {
            return MediaError.Unsupported("所有轨道缺少播放地址", "url", "missing-url")
        }
        return null
    }
}

data class TrackSelectionRequest(
    val preferredQualityId: Int? = null,
    val preferredCodec: MediaCodec? = null,
    val allowedVideoCodecs: Set<MediaCodec> = setOf(
        MediaCodec.Avc,
        MediaCodec.Hevc,
        MediaCodec.Av1,
        MediaCodec.Vp9,
    ),
    val allowedAudioCodecs: Set<MediaCodec> = setOf(
        MediaCodec.Aac,
        MediaCodec.Opus,
        MediaCodec.Eac3,
        MediaCodec.Flac,
    ),
    /** Optional container MIME allow-list; empty accepts every container compatible with the codec. */
    val allowedMimeTypes: Set<String> = emptySet(),
    val preferredAudioCodec: MediaCodec? = null,
    val preferredAudioQualityId: Int? = null,
)

data class PlaybackCapabilities(
    val videoCodecs: Set<MediaCodec> = DefaultVideoCodecs,
    val audioCodecs: Set<MediaCodec> = DefaultAudioCodecs,
    val mimeTypes: Set<String> = emptySet(),
) {
    fun toSelectionRequest(
        preferredQualityId: Int? = null,
        preferredCodec: MediaCodec? = null,
    ): TrackSelectionRequest = TrackSelectionRequest(
        preferredQualityId = preferredQualityId,
        preferredCodec = preferredCodec,
        allowedVideoCodecs = videoCodecs,
        allowedAudioCodecs = audioCodecs,
        allowedMimeTypes = mimeTypes,
    )

    companion object {
        val DefaultVideoCodecs: Set<MediaCodec> = setOf(
            MediaCodec.Avc,
            MediaCodec.Hevc,
            MediaCodec.Av1,
            MediaCodec.Vp9,
        )
        val DefaultAudioCodecs: Set<MediaCodec> = setOf(
            MediaCodec.Aac,
            MediaCodec.Opus,
            MediaCodec.Eac3,
            MediaCodec.Flac,
        )
        val All = PlaybackCapabilities()
    }
}

data class SelectedTracks(
    val playable: Playable,
    val video: MediaTrack?,
    val audio: MediaTrack?,
    val warnings: List<String> = emptyList(),
)

sealed interface SelectionOutcome {
    data class Success(val selection: SelectedTracks) : SelectionOutcome
    data class Failure(val error: MediaError) : SelectionOutcome
}

/**
 * Chooses playable tracks by expiry, container MIME, codec support, byte/segment range validity
 * and quality. Unsupported tracks are skipped with diagnostics; if no required track survives,
 * an explainable non-network error is returned.
 */
object PlayableSelector {
    private val videoCodecOrder = listOf(MediaCodec.Avc, MediaCodec.Hevc, MediaCodec.Av1, MediaCodec.Vp9)
    private val audioCodecOrder = listOf(MediaCodec.Aac, MediaCodec.Flac, MediaCodec.Opus, MediaCodec.Eac3)

    fun select(
        playable: Playable,
        request: TrackSelectionRequest = TrackSelectionRequest(),
        nowMillis: Long = System.currentTimeMillis(),
    ): SelectionOutcome {
        PlayableValidator.validate(playable)?.let { return SelectionOutcome.Failure(it) }
        if (playable.isExpired(nowMillis)) {
            return SelectionOutcome.Failure(
                MediaError.Expired(
                    message = "播放地址已过期（expiresAt=${playable.expiresAtMillis}）",
                    diagnosticId = "expired",
                ),
            )
        }
        val warnings = mutableListOf<String>()
        val allowedMimes = request.allowedMimeTypes.map { it.lowercase().substringBefore(';').trim() }.toSet()

        fun accept(
            track: MediaTrack,
            allowedCodecs: Set<MediaCodec>,
            rejections: MutableList<String>,
        ): Boolean {
            val codec = track.codec
            if (!codec.isKnown) {
                warnings.add("unknown-codec:${track.stableId}:${codec.name}")
                rejections.add("unknown-codec")
                return false
            }
            if (!track.isKindCodecConsistent) {
                warnings.add("kind-codec-mismatch:${track.stableId}")
                rejections.add("kind-codec-mismatch")
                return false
            }
            if (!track.isMimeCompatible) {
                warnings.add("mime-codec-mismatch:${track.stableId}:${track.mimeType}")
                rejections.add("mime-codec-mismatch")
                return false
            }
            if (allowedMimes.isNotEmpty()) {
                val mime = track.mimeType.lowercase().substringBefore(';').trim()
                if (mime !in allowedMimes) {
                    warnings.add("mime-not-allowed:${track.stableId}:${track.mimeType}")
                    rejections.add("mime-not-allowed")
                    return false
                }
            }
            if (track.urls.isEmpty() || track.urls.first().isBlank()) {
                warnings.add("missing-url:${track.stableId}")
                rejections.add("missing-url")
                return false
            }
            if (!track.hasValidRange) {
                warnings.add("invalid-range:${track.stableId}")
                rejections.add("invalid-range")
                return false
            }
            if (codec !in allowedCodecs) {
                warnings.add("codec-not-allowed:${track.stableId}:${codec.name}")
                rejections.add("codec-not-allowed")
                return false
            }
            return true
        }

        val videoRejections = mutableListOf<String>()
        val audioRejections = mutableListOf<String>()
        val validVideo = playable.videoTracks.filter {
            accept(it, request.allowedVideoCodecs, videoRejections)
        }
        val validAudio = playable.audioTracks.filter {
            accept(it, request.allowedAudioCodecs, audioRejections)
        }

        val video = validVideo.takeIf { it.isNotEmpty() }?.let { chooseVideo(it, request, warnings) }
        val audio = validAudio.takeIf { it.isNotEmpty() }?.let { chooseAudio(it, request, warnings) }

        if (playable.videoTracks.isNotEmpty() && video == null) {
            val raw = playable.videoTracks.joinToString(",") { it.codec.name }
            val reasons = videoRejections.distinct().joinToString(",")
            return SelectionOutcome.Failure(
                MediaError.Unsupported(
                    message = "没有受支持的视频轨道: $raw ($reasons)",
                    detail = reasons.ifEmpty { "unsupported-video-codec" },
                    diagnosticId = "unsupported-video-codec",
                ),
            )
        }
        if (playable.audioTracks.isNotEmpty() && audio == null) {
            val muxed = video?.muxedAudio == true
            if (!muxed) {
                val raw = playable.audioTracks.joinToString(",") { it.codec.name }
                val reasons = audioRejections.distinct().joinToString(",")
                return SelectionOutcome.Failure(
                    MediaError.Unsupported(
                        message = "没有受支持的音频轨道: $raw ($reasons)",
                        detail = reasons.ifEmpty { "unsupported-audio-codec" },
                        diagnosticId = "unsupported-audio-codec",
                    ),
                )
            }
            warnings.add("audio-muxed-in-video")
        }
        if (video == null && audio == null) {
            return SelectionOutcome.Failure(
                MediaError.Unsupported(
                    message = "没有可播放的音视频轨道",
                    detail = "unsupported-codec",
                    diagnosticId = "unsupported-codec",
                ),
            )
        }
        return SelectionOutcome.Success(
            SelectedTracks(playable = playable, video = video, audio = audio, warnings = warnings),
        )
    }

    private fun chooseVideo(
        candidates: List<MediaTrack>,
        request: TrackSelectionRequest,
        warnings: MutableList<String>,
    ): MediaTrack {
        val availableQualities = candidates.mapNotNull { it.qualityId }.distinct()
        val preferredQuality = request.preferredQualityId
        val targetQuality: Int? = when {
            preferredQuality == null -> candidates.maxOfOrNull { it.qualityId ?: -1 }
            availableQualities.isEmpty() -> {
                warnings.add("quality-unknown")
                null
            }
            preferredQuality in availableQualities -> preferredQuality
            availableQualities.any { it < preferredQuality } ->
                availableQualities.filter { it < preferredQuality }.maxOrNull()
            else -> availableQualities.minOrNull()
        }
        val sameQuality = candidates.filter { it.qualityId == targetQuality }.ifEmpty { candidates }
        val preferredCodec = request.preferredCodec?.takeIf { it.isVideo }
        if (preferredCodec != null) {
            val preferred = sameQuality.filter { it.codec == preferredCodec }.maxByOrNull { it.bandwidth }
            if (preferred != null) return preferred
            warnings.add("preferred-codec-unavailable:${preferredCodec.name}")
        }
        return sameQuality.sortedWith(
            compareBy<MediaTrack> { codecRank(it.codec, videoCodecOrder) }
                .thenByDescending { it.bandwidth }
                .thenByDescending { (it.width ?: 0).toLong() * (it.height ?: 0) },
        ).first()
    }

    private fun chooseAudio(
        candidates: List<MediaTrack>,
        request: TrackSelectionRequest,
        warnings: MutableList<String>,
    ): MediaTrack {
        val preferredQuality = request.preferredAudioQualityId
        val sameQuality = if (preferredQuality == null) {
            candidates
        } else {
            val available = candidates.mapNotNull { it.qualityId }.distinct()
            val target = when {
                preferredQuality in available -> preferredQuality
                preferredQuality == 30250 && 30255 in available -> 30255
                preferredQuality == 30255 && 30250 in available -> 30250
                available.any { it < preferredQuality } -> available.filter { it < preferredQuality }.maxOrNull()
                else -> available.minOrNull()
            }
            candidates.filter { it.qualityId == target }.ifEmpty { candidates }
        }
        val sorted = sameQuality.sortedWith(
            compareByDescending<MediaTrack> { it.qualityId ?: -1 }
                .thenByDescending { it.bandwidth }
                .thenBy { codecRank(it.codec, audioCodecOrder) },
        )
        val preferredCodec = request.preferredAudioCodec?.takeIf { it.isAudio }
            ?: request.preferredCodec?.takeIf { it.isAudio }
        if (preferredCodec != null) {
            val preferred = sorted.firstOrNull { it.codec == preferredCodec }
            if (preferred != null) return preferred
            warnings.add("preferred-codec-unavailable:${preferredCodec.name}")
        }
        return sorted.first()
    }

    private fun codecRank(codec: MediaCodec, order: List<MediaCodec>): Int =
        order.indexOf(codec).let { if (it < 0) order.size else it }
}

sealed interface PlayableOutcome {
    data class Success(val playable: Playable) : PlayableOutcome
    data class Failure(val error: MediaError) : PlayableOutcome
}

/**
 * Normalizes a redacted/direct Bilibili playurl payload into an immutable [Playable]. Missing
 * fields are skipped or reported as explainable errors; long ids stay Long and unknown codecs
 * keep their wire names.
 */
object PlayableNormalizer {
    private val json = Json { ignoreUnknownKeys = true }

    fun fromPlayUrlResponse(
        rawJson: String,
        contentId: String,
        cid: Long,
        accountRole: AccountRole = AccountRole.Main,
        expiresAtMillis: Long? = null,
        localManifestId: String? = null,
        manifestUrl: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeBaseOverride: MediaTimeBase? = null,
    ): PlayableOutcome {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
            ?: return PlayableOutcome.Failure(
                MediaError.Unsupported("取流响应不是合法 JSON", "invalid-json", "invalid-json"),
            )
        val rootObj = root as? JsonObject
            ?: return PlayableOutcome.Failure(
                MediaError.Unsupported("取流响应不是 JSON 对象", "invalid-json-root", "invalid-json-root"),
            )
        val code = rootObj.exactLong("code")
        if (code != null && code != 0L) {
            return PlayableOutcome.Failure(
                MediaErrorMapper.fromBusinessCode(code.toInt(), rootObj.stringOrNull("message")),
            )
        }
        val data = when {
            rootObj["data"] is JsonObject -> rootObj["data"] as JsonObject
            rootObj["dash"] is JsonObject || rootObj["durl"] is JsonArray -> rootObj
            else -> return PlayableOutcome.Failure(
                MediaError.Unsupported("取流响应缺少 data", "missing-data", "missing-data"),
            )
        }
        return fromData(
            data = data,
            contentId = contentId,
            cid = cid,
            accountRole = accountRole,
            expiresAtMillis = expiresAtMillis,
            localManifestId = localManifestId,
            manifestUrl = manifestUrl,
            headers = headers,
            timeBaseOverride = timeBaseOverride,
        )
    }

    fun fromData(
        data: JsonObject,
        contentId: String,
        cid: Long,
        accountRole: AccountRole = AccountRole.Main,
        expiresAtMillis: Long? = null,
        localManifestId: String? = null,
        manifestUrl: String? = null,
        headers: Map<String, String> = emptyMap(),
        timeBaseOverride: MediaTimeBase? = null,
    ): PlayableOutcome {
        val wrapper = data.objectOrNull("result") ?: data
        val payload = wrapper.objectOrNull("video_info") ?: wrapper
        val dashTracks = mutableListOf<MediaTrack>()
        var droppedTracks = 0
        val dash = payload.objectOrNull("dash")
        if (dash != null) {
            val dashDurationMs = dash.exactLong("duration")?.let { it * 1000L }
            dash.arrayOrNull("video")?.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val track = parseTrack(obj, TrackKind.Video, MediaSourceKind.Dash)
                if (track != null) dashTracks.add(track) else droppedTracks++
            }
            dash.arrayOrNull("audio")?.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val track = parseTrack(obj, TrackKind.Audio, MediaSourceKind.Dash)
                if (track != null) dashTracks.add(track) else droppedTracks++
            }
            dash.objectOrNull("flac")?.objectOrNull("audio")?.let { flac ->
                val track = parseTrack(flac, TrackKind.Audio, MediaSourceKind.Dash)
                if (track != null) dashTracks.add(track) else droppedTracks++
            }
            dash.objectOrNull("dolby")?.arrayOrNull("audio")?.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val track = parseTrack(obj, TrackKind.Audio, MediaSourceKind.Dash)
                if (track != null) dashTracks.add(track) else droppedTracks++
            }
        }

        val format = payload.stringOrNull("format")?.lowercase()
        val durlTracks = mutableListOf<MediaTrack>()
        val durlDurationsMs = mutableListOf<Long>()
        if (dashTracks.isEmpty()) {
            val sourceKind = if (format == "flv") MediaSourceKind.LiveFlv else MediaSourceKind.Progressive
            val containerMime = if (format == "flv") "video/x-flv" else "video/mp4"
            val codecId = payload.exactLong("video_codecid")?.toInt()
            val videoCodec = MediaCodec.fromFields(containerMime, null, codecId).let { codec ->
                if (codec is MediaCodec.Unknown && codecId == null) MediaCodec.Avc else codec
            }
            payload.arrayOrNull("durl")?.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val urls = parseUrls(obj)
                if (urls.isEmpty()) {
                    droppedTracks++
                    return@forEach
                }
                obj.exactLong("length")?.takeIf { it > 0L }?.let(durlDurationsMs::add)
                durlTracks.add(
                    MediaTrack(
                        kind = TrackKind.Video,
                        sourceKind = sourceKind,
                        codec = videoCodec,
                        mimeType = containerMime,
                        urls = urls,
                        qualityId = payload.exactLong("quality")?.toInt(),
                        bandwidth = 0L,
                        muxedAudio = true,
                    ),
                )
            }
        }

        val tracks = when {
            dashTracks.isNotEmpty() -> dashTracks
            durlTracks.isNotEmpty() -> durlTracks
            else -> {
                val drmProtected = isDrmProtected(wrapper, payload)
                if (drmProtected) {
                    return PlayableOutcome.Failure(
                        MediaError.Permission(
                            message = "该内容受 DRM 保护，当前播放器暂不支持",
                            diagnosticId = "drm-protected",
                        ),
                    )
                }
                val notPlayable = wrapper.objectOrNull("not_playable_reason")
                    ?: payload.objectOrNull("not_playable_reason")
                if (notPlayable != null) {
                    val message = notPlayable.stringOrNull("message")?.trim().orEmpty()
                    return PlayableOutcome.Failure(
                        MediaError.Permission(
                            message = message.ifBlank { "当前内容暂不可播放" },
                            diagnosticId = "not-playable",
                        ),
                    )
                }
                val hadRawTracks = droppedTracks > 0
                val detail = if (hadRawTracks) "missing-url" else "no-tracks"
                return PlayableOutcome.Failure(
                    MediaError.Unsupported(
                        message = if (hadRawTracks) "轨道缺少可用播放地址" else "取流响应没有可用轨道",
                        detail = detail,
                        diagnosticId = detail,
                    ),
                )
            }
        }
        val sourceKind = tracks.first().sourceKind
        val dashDurationMs = dash?.exactLong("duration")?.let { it * 1000L }
        val durlDurationMs = durlDurationsMs.sum().takeIf { it > 0L }
        val durationMs = timeBaseOverride?.durationMs
            ?: dashDurationMs
            ?: payload.exactLong("timelength")?.takeIf { it > 0L }
            ?: durlDurationMs
            ?: 0L
        val timeBase = timeBaseOverride ?: MediaTimeBase(
            unit = TimeBaseUnit.Milliseconds,
            durationMs = durationMs,
        )
        val subtitles = parseSubtitles(payload.objectOrNull("subtitle"), payload, wrapper)
        val languageObj = payload.objectOrNull("language") ?: wrapper.objectOrNull("language")
        val languages = languageObj?.arrayOrNull("items")?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val lang = obj.stringOrNull("lang")?.trim().orEmpty()
            if (lang.isEmpty()) return@mapNotNull null
            PlayableLanguage(
                lang = lang,
                title = obj.stringOrNull("title"),
                subtitleLang = obj.stringOrNull("subtitle_lang"),
                isAi = obj.exactLong("production_type") == 2L,
            )
        }.orEmpty().sortedWith(
            compareByDescending<PlayableLanguage> { it.lang.contains("zh") }
                .thenBy { it.isAi },
        )
        val clipSegments = parseClipSegments(payload, wrapper)
        val availableQualities = payload.arrayOrNull("accept_quality")?.mapNotNull { element ->
            (element as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()?.toInt()
        }.orEmpty().ifEmpty {
            tracks.mapNotNull { it.qualityId }.distinct().sortedDescending()
        }
        val supportFormatQualities = payload.arrayOrNull("support_formats")?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            obj.exactLong("quality")?.toInt()?.takeIf { it > 0 }
        }.orEmpty().ifEmpty { availableQualities }
        val effectiveCid = if (cid > 0L) cid else {
            payload.exactLong("cid") ?: wrapper.exactLong("cid") ?: cid
        }
        val playable = Playable(
            contentId = contentId,
            cid = effectiveCid,
            accountRole = accountRole,
            sourceKind = sourceKind,
            tracks = tracks.toList(),
            headers = headers.toMap(),
            expiresAtMillis = expiresAtMillis ?: inferExpiresAtMillis(tracks),
            localManifestId = localManifestId,
            manifestUrl = manifestUrl,
            timeBase = timeBase,
            qualityId = payload.exactLong("quality")?.toInt(),
            availableQualities = availableQualities,
            supportFormatQualities = supportFormatQualities,
            subtitles = subtitles,
            languages = languages,
            currentLanguage = payload.stringOrNull("cur_language") ?: wrapper.stringOrNull("cur_language"),
            clipSegments = clipSegments,
            lastPlayTimeMs = parseLastPlayTime(payload, wrapper),
            lastPlayCid = parseLastPlayCid(payload, wrapper),
        )
        PlayableValidator.validate(playable)?.let { return PlayableOutcome.Failure(it) }
        return PlayableOutcome.Success(playable)
    }

    private fun parseTrack(
        obj: JsonObject,
        kind: TrackKind,
        sourceKind: MediaSourceKind,
    ): MediaTrack? {
        val urls = parseUrls(obj)
        if (urls.isEmpty()) return null
        val rawMime = obj.stringOrNull("mimeType", "mime_type").orEmpty()
        val rawCodecs = obj.stringOrNull("codecs")
        val codecId = obj.exactLong("codecid")?.toInt()
        val codec = MediaCodec.fromFields(rawMime, rawCodecs, codecId)
        val mime = rawMime.takeIf { it.isNotBlank() } ?: codec.mimeType.orEmpty()
        val segmentBase = obj.objectOrNull("segmentBase", "segment_base")?.let { base ->
            val rawInitialization = base.stringOrNull("initialization")
            val rawIndex = base.stringOrNull("indexRange", "index_range")
            SegmentBaseRange(
                initialization = rawInitialization?.let { ByteRange.parse(it) ?: ByteRange.INVALID },
                index = rawIndex?.let { ByteRange.parse(it) ?: ByteRange.INVALID },
            )
        }?.takeIf { it.initialization != null || it.index != null }
        return MediaTrack(
            kind = kind,
            sourceKind = sourceKind,
            codec = codec,
            mimeType = mime,
            codecs = rawCodecs,
            urls = urls.toList(),
            qualityId = obj.exactLong("id")?.toInt(),
            bandwidth = obj.exactLong("bandwidth", "bandWidth") ?: 0L,
            width = obj.exactLong("width")?.toInt(),
            height = obj.exactLong("height")?.toInt(),
            frameRate = obj.floatOrNull("frameRate", "frame_rate"),
            channels = obj.exactLong("channels")?.toInt(),
            sampleRate = obj.exactLong("sampleRate", "sample_rate")?.toInt(),
            segmentBase = segmentBase,
            muxedAudio = false,
        )
    }

    private fun parseUrls(obj: JsonObject): List<String> {
        val result = mutableListOf<String>()
        obj.stringOrNull("baseUrl", "base_url", "url")?.trim()?.takeIf { it.isNotEmpty() }?.let(result::add)
        obj.arrayOrNull("backupUrl", "backup_url")?.forEach { element ->
            val value = (element as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim()
            if (!value.isNullOrBlank() && value !in result) result.add(value)
        }
        return result
    }

    private fun parseSubtitles(
        subtitle: JsonObject?,
        payload: JsonObject,
        wrapper: JsonObject,
    ): List<PlayableSubtitle> {
        val array = subtitle?.arrayOrNull("subtitles")
            ?: payload.arrayOrNull("subtitles")
            ?: wrapper.arrayOrNull("subtitles")
            ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val lan = obj.stringOrNull("lan")?.trim().orEmpty()
            if (lan.isEmpty()) return@mapNotNull null
            val rawType = obj.exactLong("type")?.toInt()
            val rawUrl = normalizeUrl(obj.stringOrNull("subtitle_url"))
            PlayableSubtitle(
                id = obj.exactLong("id"),
                lan = lan,
                lanDoc = obj.stringOrNull("lan_doc"),
                url = rawUrl,
                isAi = rawType == 1 || lan.startsWith("ai-"),
            )
        }.distinctBy { it.lan to it.url }
    }

    private fun parseClipSegments(vararg objects: JsonObject): List<PlayableClipSegment> {
        val array = objects.firstNotNullOfOrNull { obj -> obj.arrayOrNull("clip_info_list") }
            ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val start = obj.floatOrNull("start", "start_time") ?: return@mapNotNull null
            val end = obj.floatOrNull("end", "end_time") ?: return@mapNotNull null
            val startMs = (start * 1000f).toLong().coerceAtLeast(0L)
            val endMs = (end * 1000f).toLong().coerceAtLeast(0L)
            if (endMs <= startMs) return@mapNotNull null
            val category = when (obj.stringOrNull("clipType", "clip_type", "category")?.uppercase()) {
                "CLIP_TYPE_OP", "OP", "INTRO" -> "intro"
                "CLIP_TYPE_ED", "ED", "OUTRO" -> "outro"
                else -> "sponsor"
            }
            PlayableClipSegment(startMs, endMs, category)
        }
    }

    private fun parseLastPlayTime(payload: JsonObject, wrapper: JsonObject): Long {
        payload.exactLong("last_play_time")?.takeIf { it > 0L }?.let { return it }
        val watchProgress = wrapper.objectOrNull("watch_progress")
            ?: wrapper.objectOrNull("play_view_business_info")
                ?.objectOrNull("user_status")
                ?.objectOrNull("watch_progress")
            ?: payload.objectOrNull("watch_progress")
        return watchProgress?.exactLong("current_watch_progress")
            ?.takeIf { it > 0L }
            ?: watchProgress?.exactLong("current_progress")?.takeIf { it > 0L }
            ?: 0L
    }

    private fun parseLastPlayCid(payload: JsonObject, wrapper: JsonObject): Long? {
        payload.exactLong("last_play_cid")?.takeIf { it > 0L }?.let { return it }
        return wrapper.exactLong("last_play_cid")?.takeIf { it > 0L }
    }

    private fun isDrmProtected(wrapper: JsonObject, payload: JsonObject): Boolean =
        booleanFlag(wrapper.objectOrNull("arc"), "is_drm") ||
            booleanFlag(payload.objectOrNull("arc"), "is_drm") ||
            booleanFlag(wrapper, "is_drm") ||
            booleanFlag(payload, "is_drm")

    private fun booleanFlag(obj: JsonObject?, key: String): Boolean {
        val primitive = obj?.get(key) as? JsonPrimitive ?: return false
        if (primitive is JsonNull) return false
        return primitive.content == "1" || primitive.content.equals("true", ignoreCase = true)
    }

    private fun normalizeUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") -> "https://${value.removePrefix("http://")}"
            else -> value
        }
    }

    private fun inferExpiresAtMillis(tracks: List<MediaTrack>): Long? =
        tracks.asSequence()
            .flatMap { it.urls.asSequence() }
            .mapNotNull { url ->
                url.substringAfter('?', "")
                    .substringBefore('#')
                    .split('&')
                    .asSequence()
                    .mapNotNull { part ->
                        val key = part.substringBefore('=', "").lowercase()
                        if (key != "deadline" && key != "expires") return@mapNotNull null
                        val raw = part.substringAfter('=', "").toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
                        if (raw < 10_000_000_000L) raw * 1000L else raw
                    }
                    .firstOrNull()
            }
            .minOrNull()

    private fun JsonObject.exactLong(vararg keys: String): Long? = keys.firstNotNullOfOrNull { key ->
        val element = this[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
        if (element is JsonNull) return@firstNotNullOfOrNull null
        val content = element.content
        if (!element.isString && (content.contains('.') || content.contains('e', ignoreCase = true))) {
            null
        } else {
            content.toLongOrNull() ?: element.longOrNull
        }
    }

    private fun JsonObject.floatOrNull(vararg keys: String): Float? = keys.firstNotNullOfOrNull { key ->
        val element = this[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
        if (element is JsonNull) return@firstNotNullOfOrNull null
        val content = element.content
        content.toFloatOrNull() ?: content.substringBefore('/').toFloatOrNull()
    }

    private fun JsonObject.stringOrNull(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
        val element = this[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
        if (element is JsonNull) null else element.content
    }

    private fun JsonObject.objectOrNull(vararg keys: String): JsonObject? = keys.firstNotNullOfOrNull { key ->
        (this[key] as? JsonObject)
    }

    private fun JsonObject.arrayOrNull(vararg keys: String): JsonArray? = keys.firstNotNullOfOrNull { key ->
        (this[key] as? JsonArray)
    }
}
