package dev.biliglass.data.live

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class LiveArea(
    val id: Long,
    val parentId: Long? = null,
    val name: String,
    val pic: String? = null,
    val parentName: String? = null,
    val children: List<LiveArea> = emptyList(),
)

data class LiveRoomCard(
    val roomId: Long,
    val uid: Long? = null,
    val title: String,
    val uname: String,
    val face: String? = null,
    val cover: String? = null,
    val areaName: String? = null,
    val online: Long? = null,
    val liveStatus: Int? = null,
    val watchedText: String? = null,
)

data class LivePage<T>(
    val items: List<T>,
    val page: Int,
    val hasMore: Boolean,
    val total: Long? = null,
)

data class LiveRoomInfo(
    val roomId: Long,
    val uid: Long,
    val shortId: Long = 0L,
    val title: String,
    val uname: String? = null,
    val face: String? = null,
    val cover: String? = null,
    val description: String? = null,
    val areaId: Long? = null,
    val parentAreaId: Long? = null,
    val areaName: String? = null,
    val parentAreaName: String? = null,
    val online: Long? = null,
    val liveStatus: Int = 0,
    val liveTimeSec: Long? = null,
    val isPortrait: Boolean = false,
    val watchedText: String? = null,
)

data class LiveQualityOption(
    val qn: Int,
    val description: String,
)

data class LiveUrlLine(
    val host: String,
    val extra: String,
)

data class LiveCodec(
    val codecName: String,
    val currentQn: Int,
    val acceptQns: List<Int>,
    val baseUrl: String,
    val urlLines: List<LiveUrlLine>,
) {
    fun resolvedUrls(): List<String> = urlLines.mapNotNull { line ->
        val host = line.host.trim().trimEnd('/')
        val base = baseUrl.trim()
        if (host.isEmpty() || base.isEmpty()) return@mapNotNull null
        val path = if (base.startsWith('/')) base else "/$base"
        val url = host + path + line.extra
        url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }.distinct()
}

data class LiveFormat(
    val formatName: String,
    val codecs: List<LiveCodec>,
)

data class LiveStream(
    val protocolName: String,
    val formats: List<LiveFormat>,
)

data class LiveStreamVariant(
    val index: Int,
    val protocolName: String,
    val formatName: String,
    val codecName: String,
    val currentQn: Int,
    val acceptQns: List<Int>,
    val urls: List<String>,
    val urlLines: List<LiveUrlLine>,
) {
    val primaryUrl: String? get() = urls.firstOrNull()
    val label: String get() = "${protocolName.ifBlank { "http" }} / ${formatName.ifBlank { "flv" }} / $codecName"
    val isHls: Boolean
        get() = protocolName.contains("hls", ignoreCase = true) ||
            formatName.contains("hls", ignoreCase = true) ||
            formatName.equals("ts", ignoreCase = true) ||
            formatName.equals("fmp4", ignoreCase = true) ||
            primaryUrl.orEmpty().contains(".m3u8", ignoreCase = true)
    val isFlv: Boolean
        get() = protocolName.contains("http_stream", ignoreCase = true) ||
            formatName.equals("flv", ignoreCase = true) ||
            primaryUrl.orEmpty().contains(".flv", ignoreCase = true)
}

data class LivePlayInfo(
    val roomId: Long,
    val uid: Long,
    val shortId: Long = 0L,
    val liveStatus: Int,
    val liveTimeSec: Long? = null,
    val isPortrait: Boolean = false,
    val qualities: List<LiveQualityOption> = emptyList(),
    val streams: List<LiveStream> = emptyList(),
) {
    val variants: List<LiveStreamVariant>
        get() {
            val result = mutableListOf<LiveStreamVariant>()
            streams.forEach { stream ->
                stream.formats.forEach { format ->
                    format.codecs.forEach { codec ->
                        val urls = codec.resolvedUrls()
                        if (urls.isNotEmpty()) {
                            result.add(
                                LiveStreamVariant(
                                    index = result.size,
                                    protocolName = stream.protocolName,
                                    formatName = format.formatName,
                                    codecName = codec.codecName,
                                    currentQn = codec.currentQn,
                                    acceptQns = codec.acceptQns,
                                    urls = urls,
                                    urlLines = codec.urlLines,
                                ),
                            )
                        }
                    }
                }
            }
            return result
        }
}

data class LiveDanmuHost(
    val host: String,
    val port: Int? = null,
    val wsPort: Int? = null,
    val wssPort: Int? = null,
) {
    fun webSocketUrl(): String? {
        val cleanHost = host.trim().removePrefix("wss://").removePrefix("ws://").trimEnd('/')
        if (cleanHost.isEmpty()) return null
        val wss = wssPort?.takeIf { it > 0 }
        val ws = wsPort?.takeIf { it > 0 }
        return when {
            wss != null -> "wss://$cleanHost:$wss/sub"
            ws != null -> "ws://$cleanHost:$ws/sub"
            else -> "wss://$cleanHost/sub"
        }
    }
}

data class LiveDanmuInfo(
    val token: String,
    val hosts: List<LiveDanmuHost>,
)

data class LiveEmote(
    val url: String,
    val unique: String,
    val width: Int = 0,
    val height: Int = 0,
    val emoji: String? = null,
    val pkgType: Int? = null,
)

data class LiveMedal(
    val name: String? = null,
    val level: Int? = null,
    val anchorName: String? = null,
    val anchorRoomId: Long? = null,
    val medalId: Long? = null,
    val anchorUid: Long? = null,
    val colorStart: String? = null,
    val colorText: String? = null,
    val guardLevel: Int? = null,
    val isLight: Boolean = false,
    val expiresAtSec: Long? = null,
) {
    fun activeAt(nowSec: Long): Boolean = expiresAtSec == null || nowSec < expiresAtSec
}

data class LiveUserMedalInfo(
    val currentShown: LiveMedal? = null,
    val currentWorn: LiveMedal? = null,
    val anchorMedal: LiveMedal? = null,
) {
    val wearingAnchor: Boolean
        get() {
            val anchorId = anchorMedal?.medalId ?: return false
            val wornId = currentWorn?.medalId ?: return false
            return anchorId == wornId
        }
}

data class LiveBlockRules(
    val keywords: List<String> = emptyList(),
    val blockedUids: Set<Long> = emptySet(),
)

data class LiveEmotePackage(
    val pkgType: Int? = null,
    val emotes: List<LiveEmote> = emptyList(),
)

enum class LiveInteractType(val label: String) {
    Enter("进入直播间"),
    Follow("关注了主播"),
    Share("分享了直播间"),
    SpecialFollow("特别关注了主播"),
    MutualFollow("互相关注了主播"),
    Unknown("互动"),
    ;

    companion object {
        fun fromCode(code: Int?): LiveInteractType = when (code) {
            1 -> Enter
            2 -> Follow
            3 -> Share
            4 -> SpecialFollow
            5 -> MutualFollow
            else -> Unknown
        }
    }
}

data class SuperChatMessage(
    val id: String,
    val roomId: Long,
    val uid: Long,
    val uname: String,
    val face: String? = null,
    val faceFrame: String? = null,
    val nameColor: String? = null,
    val message: String,
    val price: Int,
    val startTimeSec: Long,
    val endTimeSec: Long,
    val backgroundImage: String? = null,
    val backgroundColor: String = "#EDF5FF",
    val backgroundBottomColor: String = "#2A60B2",
    val backgroundPriceColor: String = "#7497CD",
    val messageFontColor: String = "#FFFFFF",
    val token: String = "",
    val timestampSec: Long = startTimeSec,
    val medal: LiveMedal? = null,
    val deleted: Boolean = false,
    val source: SuperChatSource = SuperChatSource.Realtime,
) {
    fun isActiveAt(nowSec: Long): Boolean = !deleted && nowSec < endTimeSec
    fun remainingSec(nowSec: Long): Long = (endTimeSec - nowSec).coerceAtLeast(0L)
}

enum class SuperChatSource { History, Realtime }

enum class LiveMessageType(val label: String) {
    Danmaku("弹幕"),
    Gift("礼物"),
    SuperChat("SuperChat"),
    Interact("互动"),
    System("系统"),
    Unknown("未知消息"),
}

sealed interface LiveEvent {
    data class Danmaku(
        val id: String?,
        val uid: Long,
        val uname: String,
        val face: String?,
        val text: String,
        val timestampSec: Long,
        val medal: LiveMedal? = null,
        val emote: LiveEmote? = null,
        val emotes: Map<String, LiveEmote> = emptyMap(),
        val color: Long? = null,
        val replyMid: Long? = null,
        val replyUname: String? = null,
    ) : LiveEvent

    data class Gift(
        val id: String?,
        val uid: Long,
        val uname: String,
        val face: String?,
        val giftName: String,
        val count: Int,
        val price: Int? = null,
        val coinType: String? = null,
        val timestampSec: Long,
        val action: String? = null,
    ) : LiveEvent

    data class SuperChat(val item: SuperChatMessage) : LiveEvent

    data class SuperChatDeleted(
        val ids: List<String>,
        val roomId: Long? = null,
    ) : LiveEvent

    data class Interact(
        val id: String?,
        val uid: Long,
        val uname: String,
        val type: LiveInteractType,
        val timestampSec: Long,
        val medal: LiveMedal? = null,
    ) : LiveEvent

    data class LiveStarted(
        val roomId: Long?,
        val liveTimeSec: Long? = null,
        val title: String? = null,
    ) : LiveEvent

    data object Preparing : LiveEvent

    data class RoomStats(
        val roomId: Long?,
        val online: Long? = null,
        val fans: Long? = null,
        val attention: Long? = null,
        val watchedText: String? = null,
        val title: String? = null,
    ) : LiveEvent

    data class MedalChanged(
        val uid: Long,
        val medal: LiveMedal?,
    ) : LiveEvent

    data class Unknown(
        val cmd: String,
        val safePreview: String,
        val receivedAtSec: Long,
    ) : LiveEvent
}

data class LiveChatMessage(
    val stableKey: String,
    val type: LiveMessageType,
    val uid: Long? = null,
    val uname: String? = null,
    val text: String,
    val timestampSec: Long,
    val medal: LiveMedal? = null,
    val emote: LiveEmote? = null,
    val emotes: Map<String, LiveEmote> = emptyMap(),
    val dmid: String? = null,
    val replyMid: Long? = null,
    val replyUname: String? = null,
    val superChat: SuperChatMessage? = null,
    val gift: LiveEvent.Gift? = null,
    val interactType: LiveInteractType? = null,
    val isPaid: Boolean = false,
    val isSelf: Boolean = false,
    val rawCmd: String? = null,
) {
    val visibleMedal: LiveMedal?
        get() = medal?.takeIf { it.activeAt(timestampSec) }

    fun visibleMedalAt(nowSec: Long): LiveMedal? = medal?.takeIf { it.activeAt(nowSec) }
}

enum class LiveContributionRankType(
    val apiType: String,
    val switchParam: String,
    val label: String,
) {
    Online("online_rank", "contribution_rank", "高能用户"),
    Daily("daily_rank", "today_rank", "日榜"),
    Weekly("weekly_rank", "current_week_rank", "周榜"),
    Monthly("monthly_rank", "current_month_rank", "月榜"),
}

data class LiveContributionRankItem(
    val uid: Long,
    val name: String,
    val face: String? = null,
    val score: Long = 0L,
    val medalName: String? = null,
    val medalLevel: Int? = null,
    val guardLevel: Int = 0,
)

internal fun liveFailure(
    message: String,
    diagnostic: String,
    layer: FailureLayer = FailureLayer.Protocol,
    httpStatus: Int? = null,
): ApiResult.Failure = ApiResult.Failure(
    error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
    layer = layer,
    httpStatus = httpStatus,
    diagnostic = diagnostic,
)

internal fun JsonElement?.exactLong(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    val content = primitive.content
    if (!primitive.isString && (content.contains('.') || content.contains('e', ignoreCase = true))) return null
    return content.toLongOrNull()
}

internal fun JsonElement?.exactInt(): Int? = exactLong()?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

internal fun JsonElement?.stringValue(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

internal fun JsonElement?.boolValue(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return when (primitive.content.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}

internal fun JsonObject.longOrNull(vararg keys: String): Long? =
    keys.firstNotNullOfOrNull { this[it].exactLong() }

internal fun JsonObject.intOrNull(vararg keys: String): Int? =
    keys.firstNotNullOfOrNull { this[it].exactInt() }

internal fun JsonObject.stringOrNull(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { this[it].stringValue() }

internal fun JsonObject.boolOrNull(vararg keys: String): Boolean? =
    keys.firstNotNullOfOrNull { this[it].boolValue() }

internal fun JsonObject.objectOrNull(vararg keys: String): JsonObject? =
    keys.firstNotNullOfOrNull { this[it] as? JsonObject }

internal fun JsonObject.arrayOrNull(vararg keys: String): JsonArray? =
    keys.firstNotNullOfOrNull { this[it] as? JsonArray }

internal fun normalizeLiveMediaUrl(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    return if (value.startsWith("//")) "https:$value" else value
}
