package dev.biliglass.data.video

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class VideoContentKind(val stableKey: String) {
    Ugc("ugc"),
    Pgc("pgc"),
    Classroom("classroom"),
    AudioMusic("audio_music"),
    Interactive("interactive"),
}

data class VideoContentDescriptor(
    val kind: VideoContentKind,
    val bvid: String? = null,
    val aid: Long? = null,
    val cid: Long? = null,
    val epId: Long? = null,
    val seasonId: Long? = null,
    val musicId: String? = null,
    val courseId: Long? = null,
    val graphVersion: Long? = null,
    val isInteractive: Boolean = graphVersion != null && graphVersion > 0L,
)

data class InteractionChoice(
    val id: Long? = null,
    val cid: Long? = null,
    val aid: Long? = null,
    val bvid: String? = null,
    val option: String = "",
    val cover: String? = null,
    val isDefault: Boolean = false,
    val isUnavailable: Boolean = false,
)

data class InteractionQuestion(
    val id: Long? = null,
    val question: String = "",
    val choices: List<InteractionChoice> = emptyList(),
    val durationMs: Long = 0L,
)

data class InteractionEdgeInfo(
    val graphVersion: Long,
    val edgeId: Long? = null,
    val questions: List<InteractionQuestion> = emptyList(),
    val versionId: String? = null,
) {
    val hasChoices: Boolean get() = questions.any { it.choices.isNotEmpty() }
}

data class ClassroomEpisode(
    val epId: Long,
    val aid: Long? = null,
    val cid: Long? = null,
    val title: String = "",
    val longTitle: String? = null,
    val cover: String? = null,
    val durationMs: Long = 0L,
    val paid: Boolean = false,
    val bad: Boolean = false,
)

data class ClassroomSeason(
    val seasonId: Long? = null,
    val title: String = "",
    val cover: String? = null,
    val episodes: List<ClassroomEpisode> = emptyList(),
    val safeEmptyReason: String? = null,
)

data class MusicTrackInfo(
    val musicId: String,
    val title: String = "",
    val cover: String? = null,
    val author: String = "",
    val durationMs: Long = 0L,
    val aid: Long? = null,
    val bvid: String? = null,
    val cid: Long? = null,
    val commentOid: Long? = null,
    val commentPageType: Int? = null,
    val relation: Int? = null,
    val publishDate: String? = null,
    val safeEmptyReason: String? = null,
)

/**
 * Parses the non-standard F05 video variants (interactive branches, classroom seasons and
 * copyright music). Every parser is conservative: unknown or missing fields become a safe typed
 * empty state rather than a malformed DTO.
 */
class VideoContentRepository(
    private val api: ApiClient,
) {
    fun classifyVideo(data: JsonObject?): VideoContentDescriptor {
        if (data == null) return VideoContentDescriptor(VideoContentKind.Ugc)
        val rights = data.objectOrNull("rights")
        val ugcSeason = data.objectOrNull("ugc_season")
        val graphVersion = data.objectOrNull("interaction")?.longOrNull("graph_version")
            ?: rights?.longOrNull("interaction")?.takeIf { it > 0L }
        val epId = data.longOrNull("ep_id") ?: data.objectOrNull("pgc")?.longOrNull("ep_id")
        val seasonId = data.longOrNull("season_id") ?: data.objectOrNull("pgc")?.longOrNull("season_id")
        val musicId = data.stringOrNull("music_id") ?: data.objectOrNull("music")?.stringOrNull("music_id")
        val courseId = data.longOrNull("course_id")
        val aid = data.longOrNull("aid")
        val bvid = data.stringOrNull("bvid")
        val cid = data.longOrNull("cid")
        val kind = when {
            graphVersion != null && graphVersion > 0L -> VideoContentKind.Interactive
            epId != null || seasonId != null -> VideoContentKind.Pgc
            courseId != null && courseId > 0L -> VideoContentKind.Classroom
            !musicId.isNullOrBlank() -> VideoContentKind.AudioMusic
            rights?.longOrNull("is_stein_gate") == 1L -> VideoContentKind.Interactive
            ugcSeason != null -> VideoContentKind.Ugc
            else -> VideoContentKind.Ugc
        }
        return VideoContentDescriptor(
            kind = kind,
            bvid = bvid,
            aid = aid,
            cid = cid,
            epId = epId,
            seasonId = seasonId,
            musicId = musicId,
            courseId = courseId,
            graphVersion = graphVersion,
            isInteractive = graphVersion != null && graphVersion > 0L,
        )
    }

    suspend fun loadInteractionEdges(
        bvid: String,
        graphVersion: Long,
        edgeId: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<InteractionEdgeInfo> {
        if (bvid.isBlank() || graphVersion <= 0L) {
            return failure("缺少互动分支参数", "missing-interaction-params")
        }
        val query = buildMap {
            put("bvid", bvid.trim())
            put("graph_version", graphVersion.toString())
            edgeId?.takeIf { it > 0L }?.let { put("edge_id", it.toString()) }
        }
        return when (val result = api.getEnvelope(
            role = role,
            path = "/x/stein/edgeinfo_v2",
            query = query,
            queryKey = "stein-edge:$bvid:$graphVersion:${edgeId ?: 0}",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(
                parseInteraction(result.value, graphVersion, edgeId),
                result.httpStatus,
            )
        }
    }

    suspend fun loadClassroom(
        seasonId: Long = 0L,
        epId: Long? = null,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<ClassroomSeason> {
        if (seasonId <= 0L && (epId == null || epId <= 0L)) {
            return failure("缺少课堂季或分集 ID", "missing-classroom-params")
        }
        val query = buildMap {
            if (seasonId > 0L) put("season_id", seasonId.toString())
            epId?.takeIf { it > 0L }?.let { put("ep_id", it.toString()) }
        }
        return when (val result = api.getEnvelope(
            role = role,
            path = "/pugv/view/web/season",
            query = query,
            queryKey = "classroom:${if (seasonId > 0L) seasonId else epId}",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(parseClassroom(result.value, seasonId), result.httpStatus)
        }
    }

    suspend fun loadMusic(
        musicId: String,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<MusicTrackInfo> {
        val id = musicId.trim()
        if (id.isEmpty()) return failure("缺少音乐 ID", "missing-music-params")
        return when (val result = api.getEnvelope(
            role = role,
            path = "/x/copyright-music-publicity/bgm/detail",
            query = mapOf("music_id" to id, "relation_from" to "bgm_page"),
            queryKey = "music:$id",
        )) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(parseMusic(result.value, id), result.httpStatus)
        }
    }

    fun parseInteraction(envelope: ApiEnvelope, graphVersion: Long, edgeId: Long?): InteractionEdgeInfo {
        val root = envelope.data as? JsonObject ?: return InteractionEdgeInfo(graphVersion, edgeId)
        val edges = root.objectOrNull("edges") ?: root
        val questions = edges.arrayOrNull("questions")?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val choices = obj.arrayOrNull("choices")?.mapNotNull { choiceElement ->
                val choice = choiceElement as? JsonObject ?: return@mapNotNull null
                InteractionChoice(
                    id = choice.longOrNull("id"),
                    cid = choice.longOrNull("cid"),
                    aid = choice.longOrNull("aid"),
                    bvid = choice.stringOrNull("bvid"),
                    option = choice.stringOrNull("option")?.trim().orEmpty(),
                    cover = normalizeUrl(choice.stringOrNull("cover")),
                    isDefault = choice.longOrNull("is_default") == 1L,
                    isUnavailable = choice.longOrNull("is_hidden") == 1L || choice.longOrNull("bad") == 1L,
                )
            }.orEmpty()
            InteractionQuestion(
                id = obj.longOrNull("id") ?: obj.longOrNull("question_id"),
                question = obj.stringOrNull("question")?.trim().orEmpty(),
                choices = choices,
                durationMs = (obj.longOrNull("duration") ?: 0L) * 1000L,
            )
        }.orEmpty()
        return InteractionEdgeInfo(
            graphVersion = graphVersion,
            edgeId = root.longOrNull("edge_id") ?: edgeId,
            questions = questions,
            versionId = root.stringOrNull("version") ?: root.stringOrNull("version_id"),
        )
    }

    fun parseClassroom(envelope: ApiEnvelope, requestedSeasonId: Long): ClassroomSeason {
        val root = (envelope.data as? JsonObject)?.objectOrNull("result")
            ?: (envelope.data as? JsonObject)
            ?: return ClassroomSeason(seasonId = requestedSeasonId, safeEmptyReason = "课堂信息为空")
        val episodesArray: List<JsonElement> = root.arrayOrNull("episodes")?.toList()
            ?: root.objectOrNull("section")?.arrayOrNull("episodes")?.toList()
            ?: listOfNotNull(root.arrayOrNull("section"), root.arrayOrNull("sections"))
                .flatMap { it.toList() }
                .flatMap { section ->
                    (section as? JsonObject)?.arrayOrNull("episodes")?.toList().orEmpty()
                }
        val episodes = episodesArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val epId = obj.longOrNull("ep_id") ?: obj.longOrNull("id") ?: return@mapNotNull null
            ClassroomEpisode(
                epId = epId,
                aid = obj.longOrNull("aid"),
                cid = obj.longOrNull("cid"),
                title = obj.stringOrNull("title")?.trim().orEmpty(),
                longTitle = obj.stringOrNull("long_title")?.trim(),
                cover = normalizeUrl(obj.stringOrNull("cover")),
                durationMs = (obj.longOrNull("duration") ?: 0L).let { raw ->
                    if (raw in 1L..100_000L) raw * 1000L else raw
                },
                paid = obj.longOrNull("pay") == 1L || obj.longOrNull("is_paid") == 1L,
                bad = obj.longOrNull("bad") == 1L,
            )
        }
        val title = root.stringOrNull("title")?.trim().orEmpty()
            .ifEmpty { root.stringOrNull("season_title")?.trim().orEmpty() }
        return ClassroomSeason(
            seasonId = root.longOrNull("season_id") ?: requestedSeasonId,
            title = title,
            cover = normalizeUrl(root.stringOrNull("cover")),
            episodes = episodes,
            safeEmptyReason = if (episodes.isEmpty()) "暂无可播放课堂分集" else null,
        )
    }

    fun parseMusic(envelope: ApiEnvelope, musicId: String): MusicTrackInfo {
        val root = envelope.data as? JsonObject
            ?: return MusicTrackInfo(musicId = musicId, safeEmptyReason = "音乐信息为空或接口不可用")
        val music = root.objectOrNull("music") ?: root
        val comment = music.objectOrNull("music_comment") ?: root.objectOrNull("music_comment")
        val title = music.stringOrNull("music_title") ?: music.stringOrNull("title") ?: ""
        val author = music.stringOrNull("origin_artist")?.takeIf { it.isNotBlank() }
            ?: music.stringOrNull("music_author")?.takeIf { it.isNotBlank() }
            ?: music.stringOrNull("author")?.takeIf { it.isNotBlank() }
            ?: artistsName(music)
            ?: ""
        val cover = normalizeUrl(
            music.stringOrNull("mv_cover")
                ?: music.stringOrNull("music_cover")
                ?: music.stringOrNull("cover"),
        )
        val duration = music.longOrNull("music_duration") ?: music.longOrNull("duration") ?: 0L
        val durationMs = if (duration in 1L..86_400L) duration * 1000L else duration
        val relation = when (val rawRelation = music["music_relation"] ?: root["music_relation"]) {
            is JsonObject -> rawRelation.longOrNull("music_relation")?.toInt()
                ?: rawRelation.longOrNull("relation")?.toInt()
            is JsonPrimitive -> rawRelation.content.toIntOrNull()
            else -> null
        }
        return MusicTrackInfo(
            musicId = musicId,
            title = title.trim(),
            cover = cover,
            author = author.trim(),
            durationMs = durationMs.coerceAtLeast(0L),
            aid = moodLong(music, "mv_aid") ?: moodLong(music, "aid") ?: moodLong(root, "mv_aid") ?: moodLong(root, "aid"),
            bvid = music.stringOrNull("mv_bvid")?.takeIf { it.isNotBlank() }
                ?: music.stringOrNull("bvid")?.takeIf { it.isNotBlank() }
                ?: root.stringOrNull("mv_bvid")?.takeIf { it.isNotBlank() }
                ?: root.stringOrNull("bvid"),
            cid = moodLong(music, "mv_cid") ?: moodLong(music, "cid") ?: moodLong(root, "mv_cid") ?: moodLong(root, "cid"),
            commentOid = comment?.longOrNull("oid"),
            commentPageType = comment?.longOrNull("page_type")?.toInt(),
            relation = relation,
            publishDate = music.stringOrNull("music_publish"),
            safeEmptyReason = if (title.isBlank() && cover.isNullOrBlank()) "音乐信息为空或接口不可用" else null,
        )
    }

    private fun artistsName(music: JsonObject): String? = music.arrayOrNull("artists_list")
        ?.mapNotNull { element ->
            (element as? JsonObject)?.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() }
        }
        ?.distinct()
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString(" / ")

    private fun moodLong(obj: JsonObject, key: String): Long? = obj.longOrNull(key)

    private fun normalizeUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") -> "https://${value.removePrefix("http://")}"
            else -> value
        }
    }

    private fun <T> failure(message: String, diagnostic: String): ApiResult<T> = ApiResult.Failure(
        error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
        layer = FailureLayer.Protocol,
        diagnostic = diagnostic,
    )

    private fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arrayOrNull(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.stringOrNull(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        return if (value is JsonNull) null else value.content
    }
    private fun JsonObject.longOrNull(key: String): Long? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()
}

/**
 * Tracks interactive branch navigation, including previous nodes and stale graph/version
 * rejection. It does not own a player or make network calls.
 */
class InteractionBranchCoordinator(
    private val graphVersion: Long,
    private val versionId: String? = null,
) {
    private val history = ArrayDeque<InteractionChoice>()
    private var current: InteractionChoice? = null

    val currentChoice: InteractionChoice? get() = current
    val canGoBack: Boolean get() = history.isNotEmpty()

    fun select(choice: InteractionChoice, responseVersion: String? = versionId): BranchResult {
        if (choice.cid == null || choice.cid <= 0L) {
            return BranchResult.Rejected("该互动选项缺少可用 cid")
        }
        if (choice.isUnavailable) return BranchResult.Rejected("该互动选项当前不可用或已下架")
        if (versionId != null && !responseVersion.isNullOrBlank() && responseVersion != versionId) {
            return BranchResult.Rejected("互动分支版本不一致，请刷新详情")
        }
        current?.let(history::addLast)
        current = choice
        return BranchResult.Selected(choice, history.size)
    }

    fun back(): BranchResult? {
        if (history.isEmpty()) return null
        val previous = history.removeLast()
        current = previous
        return BranchResult.Selected(previous, history.size)
    }

    fun reset(choice: InteractionChoice? = null) {
        history.clear()
        current = choice
    }

    data class Node(
        val choice: InteractionChoice,
        val graphVersion: Long,
        val versionId: String?,
    )

    sealed interface BranchResult {
        data class Selected(val choice: InteractionChoice, val historyDepth: Int) : BranchResult
        data class Rejected(val reason: String) : BranchResult
    }
}
