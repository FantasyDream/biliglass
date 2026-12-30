package dev.biliglass.data.playback

import dev.biliglass.data.contract.contractFailure
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.NetworkHeaders
import dev.biliglass.data.network.map
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaError
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.Playable
import dev.biliglass.playback.PlayableNormalizer
import dev.biliglass.playback.PlayableOutcome
import dev.biliglass.playback.PlayableSelector
import dev.biliglass.playback.SelectionOutcome
import dev.biliglass.playback.TrackKind
import dev.biliglass.playback.TrackSelectionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject

/** Maps user-facing quality choices to Bilibili qn values. Auto asks the server for 1080p. */
object PlayUrlQuality {
    const val QN_1080P = 80
    const val QN_720P = 64
    const val QN_480P = 32

    fun qn(quality: PlaybackQuality): Int = quality.qn ?: QN_1080P

    fun preference(qn: Int): PlaybackQuality =
        PlaybackQuality.entries.firstOrNull { it.qn == qn } ?: PlaybackQuality.Auto
}

object PlayUrlCodec {
    fun mediaCodec(preference: CodecPreference): MediaCodec? = when (preference) {
        CodecPreference.Auto -> null
        CodecPreference.Avc -> MediaCodec.Avc
        CodecPreference.Hevc -> MediaCodec.Hevc
        CodecPreference.Av1 -> MediaCodec.Av1
    }
}

/** Mirrors PiliPlus's missing-quality supplement: never invents streams, only merges a fetched response. */
object PlayUrlQualitySupplement {
    fun missingVideoQualityBelowHighest(
        supportFormats: Collection<Int>,
        availableVideoQualities: Set<Int>,
    ): Int? {
        val highest = availableVideoQualities.maxOrNull() ?: return null
        var best: Int? = null
        for (quality in supportFormats) {
            if (
                quality > 0 &&
                quality < highest &&
                quality !in availableVideoQualities &&
                (best == null || quality > best)
            ) {
                best = quality
            }
        }
        return best
    }

    fun supplementalQuality(playable: Playable, preferredQuality: Int? = null): Int? {
        if (playable.sourceKind != MediaSourceKind.Dash) return null
        val available = playable.videoTracks.mapNotNull { it.qualityId }.toSet()
        if (available.isEmpty()) return null
        val formats = playable.supportFormatQualities.ifEmpty { playable.availableQualities }
        if (
            preferredQuality != null &&
            preferredQuality > 0 &&
            preferredQuality !in available &&
            preferredQuality in formats
        ) {
            return preferredQuality
        }
        return missingVideoQualityBelowHighest(formats, available)
    }

    /** Merges only video tracks (deduplicated by quality id + codec), preserving audio and metadata. */
    fun mergeVideoTracks(playable: Playable, supplement: Playable): Playable {
        val seen = playable.videoTracks.map { track -> track.qualityId to track.codec }.toMutableSet()
        val added = supplement.videoTracks.filter { track -> seen.add(track.qualityId to track.codec) }
        val mergedVideo = (playable.videoTracks + added).sortedByDescending { it.qualityId ?: -1 }
        val nonVideo = playable.tracks.filter { it.kind != TrackKind.Video }
        val available = (playable.availableQualities + mergedVideo.mapNotNull { it.qualityId })
            .distinct()
            .sortedDescending()
        return playable.copy(
            tracks = mergedVideo + nonVideo,
            availableQualities = available,
            supportFormatQualities = (playable.supportFormatQualities + supplement.supportFormatQualities).distinct(),
        )
    }
}

/** Resolves playable tracks for one video/page. DASH is tried first, with progressive fallback. */
class PlayUrlRepository(
    private val api: ApiClient,
    private val cachePartition: () -> String = { "" },
) {
    private val cache = LinkedHashMap<String, Playable>()
    private val inFlight = HashMap<String, CompletableDeferred<ApiResult<Playable>>>()

    /** Resolves user quality/codec/audio preferences against the normalized DASH/progressive tracks. */
    fun selectTracks(
        playable: Playable,
        settings: PlaybackSettings,
        preferredAudioQualityId: Int? = null,
        preferredAudioCodec: MediaCodec? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): SelectionOutcome = PlayableSelector.select(
        playable = playable,
        request = TrackSelectionRequest(
            preferredQualityId = PlayUrlQuality.qn(settings.quality),
            preferredCodec = PlayUrlCodec.mediaCodec(settings.codec),
            preferredAudioQualityId = preferredAudioQualityId,
            preferredAudioCodec = preferredAudioCodec,
        ),
        nowMillis = nowMillis,
    )

    suspend fun load(
        bvid: String,
        cid: Long,
        role: AccountRole = AccountRole.Main,
        preferredQuality: Int = 80,
    ): ApiResult<Playable> {
        if (bvid.isBlank() || cid <= 0L) {
            return contractFailure("缺少取流参数", "missing-playurl-params")
        }
        val dash = loadVariant(bvid, cid, role, preferredQuality, fnval = 4048, extra = emptyMap())
        if (dash is ApiResult.Success) {
            return supplementVideoQualities(
                playable = dash.value,
                role = role,
                preferredQuality = preferredQuality,
            )
        }
        val progressive = loadProgressive(bvid, cid, role, preferredQuality)
        return when (progressive) {
            is ApiResult.Success -> progressive
            is ApiResult.Failure -> dash
        }
    }

    suspend fun loadProgressive(
        bvid: String,
        cid: Long,
        role: AccountRole = AccountRole.Main,
        quality: Int = 80,
        preferredLanguage: String? = null,
        settings: PlaybackSettings = PlaybackSettings(),
    ): ApiResult<Playable> = loadVariant(
        bvid = bvid,
        cid = cid,
        role = role,
        quality = quality,
        fnval = 0,
        extra = mapOf("platform" to "html5", "high_quality" to "1"),
        preferredLanguage = preferredLanguage,
    ).map { PlaybackCdnPolicy.applyToPlayable(it, settings) }

    /**
     * Warms the exact request used by detail startup. The playurl request is cheap to overlap
     * with detail/progress loading, while missing-quality backfill remains off the start path.
     */
    suspend fun preload(
        bvid: String,
        cid: Long,
        settings: PlaybackSettings,
        role: AccountRole = AccountRole.Main,
        preferredLanguage: String? = null,
    ): ApiResult<Playable> = loadPrimary(
        bvid = bvid,
        cid = cid,
        settings = settings,
        role = role,
        preferredLanguage = preferredLanguage,
    )

    /**
     * Resolves the primary playable without waiting for optional quality backfill. Detail can
     * open and prepare the returned source immediately; [load] keeps the full supplement behavior.
     */
    suspend fun loadForStartup(
        bvid: String,
        cid: Long,
        settings: PlaybackSettings,
        role: AccountRole = AccountRole.Main,
        preferredLanguage: String? = null,
    ): ApiResult<Playable> = ensurePreferredQuality(
        loadPrimary(bvid, cid, settings, role, preferredLanguage),
        settings, role, preferredLanguage, PlayUrlQuality.qn(settings.quality),
    )

    private suspend fun ensurePreferredQuality(
        result: ApiResult<Playable>,
        settings: PlaybackSettings,
        role: AccountRole,
        preferredLanguage: String?,
        preferredQuality: Int,
    ): ApiResult<Playable> {
        if (result !is ApiResult.Success ||
            PlayUrlQualitySupplement.supplementalQuality(result.value, preferredQuality) != preferredQuality
        ) return result
        return supplementVideoQualities(result.value, settings, role, preferredLanguage, preferredQuality)
    }

    private suspend fun loadPrimary(
        bvid: String,
        cid: Long,
        settings: PlaybackSettings,
        role: AccountRole = AccountRole.Main,
        preferredLanguage: String? = null,
    ): ApiResult<Playable> {
        if (bvid.isBlank() || cid <= 0L) {
            return contractFailure("缺少取流参数", "missing-playurl-params")
        }
        return loadVariant(
            bvid = bvid,
            cid = cid,
            role = role,
            quality = PlayUrlQuality.qn(settings.quality),
            fnval = if (settings.preferDash) 4048 else 0,
            extra = if (settings.preferDash) emptyMap() else mapOf("platform" to "html5", "high_quality" to "1"),
            preferredLanguage = preferredLanguage,
        ).map { PlaybackCdnPolicy.applyToPlayable(it, settings) }
    }

    /** Preferred overload used by the player; keeps the legacy four-argument [load] intact. */
    suspend fun load(
        bvid: String,
        cid: Long,
        settings: PlaybackSettings,
        role: AccountRole = AccountRole.Main,
        preferredLanguage: String? = null,
    ): ApiResult<Playable> {
        val loaded = loadPrimary(
            bvid = bvid,
            cid = cid,
            settings = settings,
            role = role,
            preferredLanguage = preferredLanguage,
        )
        return when (loaded) {
            is ApiResult.Success -> supplementVideoQualities(
                playable = loaded.value,
                settings = settings,
                role = role,
                preferredLanguage = preferredLanguage,
                preferredQuality = PlayUrlQuality.qn(settings.quality),
            )
            is ApiResult.Failure -> loaded
        }
    }

    /** Warms a PGC playurl without delaying initial playback on optional quality backfill. */
    suspend fun preloadPgc(
        epId: Long? = null,
        seasonId: Long? = null,
        cid: Long? = null,
        role: AccountRole = AccountRole.Main,
        preferredQuality: Int = PlayUrlQuality.QN_1080P,
        progressive: Boolean = false,
        preferredLanguage: String? = null,
        settings: PlaybackSettings = PlaybackSettings(),
    ): ApiResult<Playable> = loadPgcPrimary(
        epId = epId,
        seasonId = seasonId,
        cid = cid,
        role = role,
        preferredQuality = preferredQuality,
        progressive = progressive,
        preferredLanguage = preferredLanguage,
        settings = settings,
    )

    /** Resolves only the primary PGC source so optional quality backfill cannot hold up prepare. */
    suspend fun loadPgcForStartup(
        epId: Long? = null,
        seasonId: Long? = null,
        cid: Long? = null,
        role: AccountRole = AccountRole.Main,
        preferredQuality: Int = PlayUrlQuality.QN_1080P,
        progressive: Boolean = false,
        preferredLanguage: String? = null,
        settings: PlaybackSettings = PlaybackSettings(),
    ): ApiResult<Playable> = ensurePreferredQuality(
        loadPgcPrimary(epId, seasonId, cid, role, preferredQuality, progressive, preferredLanguage, settings),
        settings, role, preferredLanguage, preferredQuality,
    )

    private suspend fun loadPgcPrimary(
        epId: Long? = null,
        seasonId: Long? = null,
        cid: Long? = null,
        role: AccountRole = AccountRole.Main,
        preferredQuality: Int = PlayUrlQuality.QN_1080P,
        progressive: Boolean = false,
        preferredLanguage: String? = null,
        settings: PlaybackSettings = PlaybackSettings(),
    ): ApiResult<Playable> = loadPgcRaw(
        epId = epId,
        seasonId = seasonId,
        cid = cid,
        role = role,
        preferredQuality = preferredQuality,
        progressive = progressive,
        preferredLanguage = preferredLanguage,
    ).map { PlaybackCdnPolicy.applyToPlayable(it, settings) }

    /** Resolves a PGC episode/season through the public web playurl endpoint. */
    suspend fun loadPgc(
        epId: Long? = null,
        seasonId: Long? = null,
        cid: Long? = null,
        role: AccountRole = AccountRole.Main,
        preferredQuality: Int = PlayUrlQuality.QN_1080P,
        progressive: Boolean = false,
        preferredLanguage: String? = null,
        settings: PlaybackSettings = PlaybackSettings(),
    ): ApiResult<Playable> {
        val loaded = loadPgcRaw(
            epId = epId,
            seasonId = seasonId,
            cid = cid,
            role = role,
            preferredQuality = preferredQuality,
            progressive = progressive,
            preferredLanguage = preferredLanguage,
        ).map { PlaybackCdnPolicy.applyToPlayable(it, settings) }
        return when (loaded) {
            is ApiResult.Success -> supplementVideoQualities(
                playable = loaded.value,
                settings = settings,
                role = role,
                preferredLanguage = preferredLanguage,
                preferredQuality = preferredQuality,
            )
            is ApiResult.Failure -> loaded
        }
    }

    private suspend fun loadPgcRaw(
        epId: Long?,
        seasonId: Long?,
        cid: Long?,
        role: AccountRole,
        preferredQuality: Int,
        progressive: Boolean,
        preferredLanguage: String?,
        bypassCache: Boolean = false,
    ): ApiResult<Playable> {
        if ((epId == null || epId <= 0L) && (seasonId == null || seasonId <= 0L)) {
            return contractFailure("缺少 PGC 剧集参数", "missing-pgc-params")
        }
        val languageKey = preferredLanguage?.trim().orEmpty()
        val cacheKey = "pgc:${cachePartition()}:${role.key}:${epId ?: 0}:${seasonId ?: 0}:${cid ?: 0}:$preferredQuality:$progressive:$languageKey"
        if (!bypassCache) cached(cacheKey)?.let { return ApiResult.Success(it) }
        return resolveShared("pgc:$cacheKey:$bypassCache") {
            if (!bypassCache) cached(cacheKey)?.let { return@resolveShared ApiResult.Success(it) }
            val query = buildMap {
                epId?.takeIf { it > 0L }?.let { put("ep_id", it.toString()) }
                seasonId?.takeIf { it > 0L }?.let { put("season_id", it.toString()) }
                cid?.takeIf { it > 0L }?.let { put("cid", it.toString()) }
                put("qn", preferredQuality.toString())
                put("fnver", "0")
                put("fnval", if (progressive) "0" else "4048")
                put("fourk", "1")
                if (languageKey.isNotEmpty()) put("cur_language", languageKey)
                if (progressive) {
                    put("platform", "html5")
                    put("high_quality", "1")
                }
            }
            val primary = fetchEnvelopeWithRefresh(
                role = role,
                path = "/pgc/player/web/playurl",
                query = query,
                queryKey = "pgc-playurl:${epId ?: seasonId}",
            )
            val pgcResult = if (primary is ApiResult.Success) primary else fetchEnvelopeWithRefresh(
                role = role,
                path = "/pgc/player/web/v2/playurl",
                query = query,
                queryKey = "pgc-playurl-v2:${epId ?: seasonId}",
            )
            val contentId = epId?.takeIf { it > 0L }?.let { "ep:$it" }
                ?: seasonId?.takeIf { it > 0L }?.let { "season:$it" }
                ?: "pgc"
            val normalized = normalizePgcResult(pgcResult, contentId, cid, role)
            if (normalized is ApiResult.Success) {
                remember(cacheKey, normalized.value)
                return@resolveShared normalized
            }
            // Classroom (PUGV) episodes share ep_id/season_id but their public endpoint differs.
            val pugv = fetchEnvelopeWithRefresh(
                role = role,
                path = "/pugv/player/web/playurl",
                query = query,
                queryKey = "pugv-playurl:${epId ?: seasonId}",
            )
            val pugvNormalized = normalizePgcResult(pugv, contentId, cid, role)
            if (pugvNormalized is ApiResult.Success) {
                remember(cacheKey, pugvNormalized.value)
                return@resolveShared pugvNormalized
            }
            normalized
        }
    }

    private fun normalizePgcResult(
        result: ApiResult<ApiEnvelope>,
        contentId: String,
        cid: Long?,
        role: AccountRole,
    ): ApiResult<Playable> = when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> normalize(
                bvid = contentId,
                cid = cid ?: 0L,
                role = role,
                envelope = result.value,
                httpStatus = result.httpStatus,
            )
        }

    private suspend fun loadVariant(
        bvid: String,
        cid: Long,
        role: AccountRole,
        quality: Int,
        fnval: Int,
        extra: Map<String, String>,
        preferredLanguage: String? = null,
        bypassCache: Boolean = false,
    ): ApiResult<Playable> {
        val languageKey = preferredLanguage?.trim().orEmpty()
        val cacheKey = "ugc:${cachePartition()}:${role.key}:$bvid:$cid:$quality:$fnval:$languageKey"
        if (!bypassCache) cached(cacheKey)?.let { return ApiResult.Success(it) }
        return resolveShared("ugc:$cacheKey:$bypassCache") {
            if (!bypassCache) cached(cacheKey)?.let { return@resolveShared ApiResult.Success(it) }
            val query = buildMap {
                put("bvid", bvid)
                put("cid", cid.toString())
                put("qn", quality.toString())
                put("fnver", "0")
                put("fnval", fnval.toString())
                put("fourk", "1")
                put("try_look", "1")
                putAll(extra)
                if (languageKey.isNotEmpty()) put("cur_language", languageKey)
            }
            val envelopeResult = fetchEnvelopeWithRefresh(
                role = role,
                path = "/x/player/playurl",
                query = query,
                queryKey = "playurl",
            )
            val normalized = when (envelopeResult) {
                is ApiResult.Failure -> envelopeResult
                is ApiResult.Success -> normalize(bvid, cid, role, envelopeResult.value, envelopeResult.httpStatus)
            }
            if (normalized is ApiResult.Success) remember(cacheKey, normalized.value)
            normalized
        }
    }

    fun missingVideoQualityBelowHighest(playable: Playable): Int? =
        PlayUrlQualitySupplement.supplementalQuality(playable)

    /**
     * Best-effort backfill when the playurl response omitted a quality advertised by
     * support_formats (or the user's preferred quality). A supplement failure keeps the original
     * playable untouched so playback never fails because of this extra request.
     */
    suspend fun supplementVideoQualities(
        playable: Playable,
        settings: PlaybackSettings = PlaybackSettings(),
        role: AccountRole = playable.accountRole,
        preferredLanguage: String? = null,
        preferredQuality: Int? = null,
    ): ApiResult<Playable> {
        if (playable.localManifestId != null || playable.contentId.isBlank()) {
            return ApiResult.Success(playable)
        }
        val quality = PlayUrlQualitySupplement.supplementalQuality(playable, preferredQuality)
            ?: return ApiResult.Success(playable)
        if (playable.cid <= 0L) return ApiResult.Success(playable)
        val supplementResult = when {
            playable.contentId.startsWith("ep:") || playable.contentId.startsWith("season:") -> {
                val epId = playable.contentId.takeIf { it.startsWith("ep:") }
                    ?.removePrefix("ep:")?.toLongOrNull()
                val seasonId = playable.contentId.takeIf { it.startsWith("season:") }
                    ?.removePrefix("season:")?.toLongOrNull()
                loadPgcRaw(
                    epId = epId,
                    seasonId = seasonId,
                    cid = playable.cid,
                    role = role,
                    preferredQuality = quality,
                    progressive = false,
                    preferredLanguage = preferredLanguage,
                    bypassCache = true,
                ).map { PlaybackCdnPolicy.applyToPlayable(it, settings) }
            }
            else -> loadVariant(
                bvid = playable.contentId,
                cid = playable.cid,
                role = role,
                quality = quality,
                fnval = 4048,
                extra = emptyMap(),
                preferredLanguage = preferredLanguage,
                bypassCache = true,
            ).map { PlaybackCdnPolicy.applyToPlayable(it, settings) }
        }
        return when (supplementResult) {
            is ApiResult.Success -> ApiResult.Success(
                PlayUrlQualitySupplement.mergeVideoTracks(playable, supplementResult.value),
                httpStatus = supplementResult.httpStatus,
                businessCode = supplementResult.businessCode,
            )
            is ApiResult.Failure -> ApiResult.Success(playable)
        }
    }

    /**
     * Refreshes signed media URLs for an already resolved playable. Callers should attempt this
     * at most once per playback generation before surfacing the failure to the user.
     */
    suspend fun refresh(
        playable: Playable,
        settings: PlaybackSettings = PlaybackSettings(),
        role: AccountRole = playable.accountRole,
        preferredLanguage: String? = null,
        forceProgressive: Boolean = false,
    ): ApiResult<Playable> {
        invalidate(playable)
        val progressive = forceProgressive || playable.sourceKind == dev.biliglass.playback.MediaSourceKind.Progressive
        val contentId = playable.contentId
        val epId = contentId.takeIf { it.startsWith("ep:") }?.removePrefix("ep:")?.toLongOrNull()
        val seasonId = contentId.takeIf { it.startsWith("season:") }?.removePrefix("season:")?.toLongOrNull()
        return when {
            epId != null || seasonId != null -> loadPgc(
                epId = epId,
                seasonId = seasonId,
                cid = playable.cid,
                role = role,
                preferredQuality = PlayUrlQuality.qn(settings.quality),
                progressive = progressive,
                preferredLanguage = preferredLanguage,
                settings = settings,
            )
            progressive -> loadProgressive(
                bvid = contentId,
                cid = playable.cid,
                role = role,
                quality = PlayUrlQuality.qn(settings.quality),
                preferredLanguage = preferredLanguage,
                settings = settings,
            )
            else -> load(
                bvid = contentId,
                cid = playable.cid,
                settings = settings,
                role = role,
                preferredLanguage = preferredLanguage,
            )
        }
    }

    fun invalidate(playable: Playable) {
        val contentId = playable.contentId
        val numericMarkers = buildList {
            if (playable.cid > 0L) add(playable.cid)
            contentId.takeIf { it.startsWith("ep:") }?.removePrefix("ep:")?.toLongOrNull()?.let(::add)
            contentId.takeIf { it.startsWith("season:") }?.removePrefix("season:")?.toLongOrNull()?.let(::add)
        }
        synchronized(cache) {
            cache.keys.removeAll { key ->
                key.contains(contentId) || numericMarkers.any { marker ->
                    key.contains(":$marker:")
                }
            }
        }
    }

    private suspend fun resolveShared(
        key: String,
        block: suspend () -> ApiResult<Playable>,
    ): ApiResult<Playable> {
        val (shared, isOwner) = synchronized(inFlight) {
            val existing = inFlight[key]
            if (existing != null) {
                existing to false
            } else {
                val created = CompletableDeferred<ApiResult<Playable>>()
                inFlight[key] = created
                created to true
            }
        }
        if (!isOwner) return shared.await()
        return try {
            val result = block()
            shared.complete(result)
            result
        } catch (error: Throwable) {
            shared.completeExceptionally(error)
            throw error
        } finally {
            synchronized(inFlight) {
                if (inFlight[key] === shared) inFlight.remove(key)
            }
        }
    }

    private fun cached(key: String): Playable? = synchronized(cache) {
        val found = cache[key] ?: return@synchronized null
        if (found.isExpired(System.currentTimeMillis())) {
            cache.remove(key)
            null
        } else {
            found
        }
    }

    private fun remember(key: String, playable: Playable) {
        synchronized(cache) {
            cache[key] = playable
            while (cache.size > 32) {
                val oldest = cache.keys.firstOrNull() ?: break
                cache.remove(oldest)
            }
        }
    }

    /**
     * Signed media URLs are short-lived. A single refresh is attempted for HTTP 403/expired
     * responses; a second failure is returned unchanged so the caller can stop and explain it.
     */
    private suspend fun fetchEnvelopeWithRefresh(
        role: AccountRole,
        path: String,
        query: Map<String, String>,
        queryKey: String,
    ): ApiResult<ApiEnvelope> {
        val first = api.getEnvelope(
            role = role,
            path = path,
            query = query,
            queryKey = queryKey,
        )
        val result = if (first !is ApiResult.Failure || !isExpiredOrForbidden(first)) {
            first
        } else {
            api.getEnvelope(
                role = role,
                path = path,
                query = query + ("ts" to System.currentTimeMillis().toString()),
                queryKey = "$queryKey:refresh",
            )
        }
        return mapPlayUrlFailure(result)
    }

    private fun mapPlayUrlFailure(result: ApiResult<ApiEnvelope>): ApiResult<ApiEnvelope> {
        if (result !is ApiResult.Failure) return result
        val diagnostic = result.error.diagnosticId
        return when (diagnostic) {
            "bili:87008" -> result.copy(
                error = DomainError.Permission(
                    message = result.error.message.ifBlank { "该视频可能需要充电或付费观看" },
                    diagnosticId = diagnostic,
                ),
            )
            "bili:-10403" -> result.copy(
                error = DomainError.Permission(
                    message = result.error.message.ifBlank { "版权或地区限制，无法播放" },
                    diagnosticId = diagnostic,
                ),
            )
            else -> result
        }
    }

    private fun isExpiredOrForbidden(failure: ApiResult.Failure): Boolean =
        failure.httpStatus == 403 ||
            failure.error is DomainError.Permission ||
            failure.error.diagnosticId == "http-403" ||
            failure.error.diagnosticId?.contains("403") == true ||
            failure.error.diagnosticId?.contains("expired", ignoreCase = true) == true

    private fun normalize(
        bvid: String,
        cid: Long,
        role: AccountRole,
        envelope: ApiEnvelope,
        httpStatus: Int,
    ): ApiResult<Playable> {
        val data = envelope.data as? JsonObject
            ?: return contractFailure("取流响应缺少 data", "playurl-missing-data")
        return when (
            val outcome = PlayableNormalizer.fromData(
                data = data,
                contentId = bvid,
                cid = cid,
                accountRole = role,
                headers = MEDIA_HEADERS,
            )
        ) {
            is PlayableOutcome.Success -> ApiResult.Success(outcome.playable, httpStatus = httpStatus)
            is PlayableOutcome.Failure -> ApiResult.Failure(
                error = outcome.error.toDomainError(),
                layer = FailureLayer.Protocol,
                httpStatus = httpStatus,
                diagnostic = outcome.error.diagnosticId,
            )
        }
    }

    private fun MediaError.toDomainError(): DomainError = when (this) {
        is MediaError.Network -> if (timeout) {
            DomainError.Timeout(message, diagnosticId)
        } else {
            DomainError.Offline(message, diagnosticId)
        }
        is MediaError.Expired -> DomainError.Unavailable("expired", message, diagnosticId)
        is MediaError.Permission -> DomainError.Permission(message, diagnosticId)
        is MediaError.Unsupported -> DomainError.Unavailable("unsupported", message, diagnosticId)
        else -> DomainError.ProtocolFailure(message, diagnosticId)
    }

    private companion object {
        val MEDIA_HEADERS = mapOf(
            "Referer" to "https://www.bilibili.com/",
            "User-Agent" to NetworkHeaders.USER_AGENT,
        )
    }
}
