package dev.biliglass.data.live

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

sealed interface LiveSendOutcome {
    data object Sent : LiveSendOutcome
    data class RateLimited(val retryAfterMillis: Long) : LiveSendOutcome
    data class Rejected(val error: DomainError) : LiveSendOutcome
    data class Uncertain(val message: String) : LiveSendOutcome
}

/** Login-gated live room writes and room resources. Writes are never retried automatically. */
class LiveRoomActionRepository(
    private val api: ApiClient,
    private val sessionRouter: SessionRouter,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val wbiSigner: LiveWbiSigner = LiveWbiSigner(api, clockMillis),
) {
    private val sendMutex = Mutex()
    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()
    @Volatile private var lastSentAtMillis = 0L

    suspend fun sendDanmaku(
        roomId: Long,
        message: String,
        role: AccountRole = AccountRole.Main,
        replyMid: Long = 0L,
        replyDmid: String = "",
        replyUname: String = "",
        dmType: Int? = null,
        emoticonOptions: String? = null,
    ): LiveSendOutcome = sendMutex.withLock {
        if (roomId <= 0L) {
            return@withLock LiveSendOutcome.Rejected(
                DomainError.BusinessRejected("直播间参数无效", "live-send-room"),
            )
        }
        val snapshot = sessionRouter.snapshot(role)
        val csrf = snapshot.credentials?.cookies?.get("bili_jct").orEmpty()
        if (snapshot.isAnonymous || csrf.isBlank()) {
            return@withLock LiveSendOutcome.Rejected(
                DomainError.LoginExpired("请先登录后发送弹幕", "live-send-login"),
            )
        }
        val text = message.trim()
        if (text.isEmpty()) {
            return@withLock LiveSendOutcome.Rejected(
                DomainError.BusinessRejected("弹幕内容不能为空", "live-send-empty"),
            )
        }
        if (text.length > MAX_MESSAGE_LENGTH) {
            return@withLock LiveSendOutcome.Rejected(
                DomainError.BusinessRejected("弹幕内容过长（最多 $MAX_MESSAGE_LENGTH 字）", "live-send-long"),
            )
        }
        if (dmType == 1 && emoticonOptions.isNullOrBlank()) {
            return@withLock LiveSendOutcome.Rejected(
                DomainError.BusinessRejected("表情消息缺少表情参数", "live-send-emoticon"),
            )
        }
        val now = clockMillis()
        val remain = MIN_SEND_INTERVAL_MILLIS - (now - lastSentAtMillis)
        if (lastSentAtMillis > 0L && remain > 0L) {
            return@withLock LiveSendOutcome.RateLimited(remain)
        }
        val form = buildLiveDanmakuForm(
            roomId = roomId,
            message = text,
            csrf = csrf,
            nowMillis = now,
            replyMid = replyMid,
            replyDmid = replyDmid,
            replyUname = replyUname,
            dmType = dmType,
            emoticonOptions = emoticonOptions,
        )
        val query = wbiSigner.sign(role, mapOf("web_location" to "444.8"))
        _sending.value = true
        try {
            val result = api.postForm(
                role = role,
                path = LiveRepository.LIVE_HOST + "/msg/send",
                form = form,
                query = query,
                readOnly = false,
                allowNullData = true,
            )
            when (result) {
                is ApiResult.Success -> {
                    lastSentAtMillis = now
                    LiveSendOutcome.Sent
                }
                is ApiResult.Failure -> when {
                    result.httpStatus == 429 || result.error is DomainError.RateLimited -> {
                        lastSentAtMillis = now
                        LiveSendOutcome.RateLimited(MIN_SEND_INTERVAL_MILLIS)
                    }
                    result.layer == FailureLayer.Business || result.layer == FailureLayer.Http -> {
                        LiveSendOutcome.Rejected(result.error)
                    }
                    else -> LiveSendOutcome.Uncertain("发送结果未知，请勿重复提交")
                }
            }
        } finally {
            _sending.value = false
        }
    }

    suspend fun loadBlockRules(
        roomId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<LiveBlockRules> {
        val query = wbiSigner.sign(
            role = role,
            params = linkedMapOf(
                "room_id" to roomId.toString(),
                "from" to "0",
                "not_mock_enter_effect" to "1",
                "web_location" to "444.8",
            ),
        )
        val result = api.getEnvelope(
            role = role,
            path = LiveRepository.LIVE_HOST + "/xlive/web-room/v1/index/getInfoByUser",
            query = query,
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                val shield = data?.objectOrNull("shield_info")
                val keywords = shield?.arrayOrNull("keyword_list")
                    ?.mapNotNull { it.stringValue()?.trim()?.takeIf { value -> value.isNotEmpty() } }
                    .orEmpty()
                val uids = shield?.arrayOrNull("shield_user_list")
                    ?.mapNotNull { element ->
                        (element as? JsonObject)?.longOrNull("uid")
                    }
                    .orEmpty()
                    .toSet()
                ApiResult.Success(
                    LiveBlockRules(keywords = keywords, blockedUids = uids),
                    result.httpStatus,
                    result.businessCode,
                )
            }
        }
    }

    suspend fun loadSuperChatHistory(
        roomId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<SuperChatMessage>> {
        val result = api.getEnvelope(
            role = role,
            path = LiveRepository.LIVE_HOST + "/av/v1/SuperChat/getMessageList",
            query = mapOf("room_id" to roomId.toString()),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val nowSec = clockMillis() / 1000L
                val data = result.value.data
                val list = when (data) {
                    is JsonArray -> data
                    is JsonObject -> data.arrayOrNull("list") ?: JsonArray(emptyList())
                    else -> JsonArray(emptyList())
                }
                val items = list.mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    LiveMessageParser.parseSuperChat(
                        raw = obj,
                        roomId = roomId,
                        nowSec = nowSec,
                        source = SuperChatSource.History,
                    )
                }
                ApiResult.Success(items, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun loadEmotes(
        roomId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<List<LiveEmotePackage>> {
        val result = api.getEnvelope(
            role = role,
            path = LiveRepository.LIVE_HOST + "/xlive/web-ucenter/v2/emoticon/GetEmoticons",
            query = mapOf("platform" to "pc", "room_id" to roomId.toString()),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val packages = parseEmotePackages(result.value.data)
                ApiResult.Success(packages, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun addShieldKeyword(
        keyword: String,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> = postCsrfForm(
        role = role,
        path = "/xlive/web-ucenter/v1/banned/AddShieldKeyword",
        fields = mapOf("keyword" to keyword.trim()),
        precondition = keyword.isNotBlank(),
        missingMessage = "屏蔽词不能为空",
    )

    suspend fun removeShieldKeyword(
        keyword: String,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> = postCsrfForm(
        role = role,
        path = "/xlive/web-ucenter/v1/banned/DelShieldKeyword",
        fields = mapOf("keyword" to keyword.trim()),
        precondition = keyword.isNotBlank(),
        missingMessage = "屏蔽词不能为空",
    )

    suspend fun shieldUser(
        roomId: Long,
        uid: Long,
        type: Int = 1,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> = postCsrfForm(
        role = role,
        path = "/liveact/shield_user",
        fields = mapOf("roomid" to roomId.toString(), "uid" to uid.toString(), "type" to type.toString()),
        precondition = roomId > 0L && uid > 0L,
        missingMessage = "屏蔽用户参数无效",
    )

    suspend fun modifyFollow(
        uid: Long,
        follow: Boolean,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> = postCsrfForm(
        role = role,
        path = "/x/relation/modify",
        fields = linkedMapOf(
            "fid" to uid.toString(),
            "act" to if (follow) "1" else "2",
            "re_src" to "11",
            "gaia_source" to "web_main",
            "spmid" to "333.1387",
            "statistics" to "{\"appId\":100,\"platform\":5}",
            "extend_content" to "{\"entity\":\"user\",\"entity_id\":$uid}",
        ),
        query = mapOf(
            "statistics" to "{\"appId\":100,\"platform\":5}",
            "x-bili-device-req-json" to "{\"platform\":\"web\",\"device\":\"pc\",\"spmid\":\"333.1387\"}",
        ),
        liveHost = false,
        precondition = uid > 0L,
        missingMessage = "关注参数无效",
    )

    suspend fun loadUserMedal(
        uid: Long,
        upUid: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<LiveUserMedalInfo> {
        if (uid <= 0L || upUid <= 0L) return liveFailure("勋章查询参数无效", "live-medal-params")
        val result = api.getEnvelope(
            role = role,
            path = LiveRepository.LIVE_HOST + "/xlive/app-ucenter/v1/fansMedal/user_medal_info",
            query = mapOf("uid" to uid.toString(), "up_uid" to upUid.toString()),
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val data = result.value.data as? JsonObject
                val nowSec = clockMillis() / 1000L
                val info = LiveUserMedalInfo(
                    currentShown = data?.objectOrNull("curr_show")?.let { LiveMessageParser.parseMedal(it, nowSec) },
                    currentWorn = data?.objectOrNull("curr_weared_v2")?.let { LiveMessageParser.parseMedal(it, nowSec) },
                    anchorMedal = data?.objectOrNull("lookup_v2")?.let { LiveMessageParser.parseMedal(it, nowSec) },
                )
                ApiResult.Success(info, result.httpStatus, result.businessCode)
            }
        }
    }

    suspend fun wearFansMedal(
        medalId: Long,
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> = postCsrfForm(
        role = role,
        path = "/xlive/app-ucenter/v1/fansMedal/wear",
        fields = mapOf(
            "medal_id" to medalId.toString(),
            "target_id" to "0",
            "room_id" to "0",
        ),
        precondition = medalId > 0L,
        missingMessage = "勋章参数无效",
    )

    suspend fun takeOffFansMedal(
        role: AccountRole = AccountRole.Main,
    ): ApiResult<Unit> = postCsrfForm(
        role = role,
        path = "/xlive/app-ucenter/v1/fansMedal/take_off",
        fields = mapOf("target_id" to "0", "room_id" to "0"),
        precondition = true,
        missingMessage = "",
    )

    private suspend fun postCsrfForm(
        role: AccountRole,
        path: String,
        fields: Map<String, String>,
        query: Map<String, String> = emptyMap(),
        liveHost: Boolean = true,
        precondition: Boolean,
        missingMessage: String,
    ): ApiResult<Unit> {
        if (!precondition) return liveFailure(missingMessage, "live-shield-params")
        val csrf = csrf(role)
            ?: return ApiResult.Failure(
                error = DomainError.LoginExpired("请先登录", "live-login-required"),
                layer = FailureLayer.Business,
                diagnostic = "live-login-required",
            )
        val form = fields + mapOf("csrf" to csrf, "csrf_token" to csrf)
        val result = api.postForm(
            role = role,
            path = if (liveHost) LiveRepository.LIVE_HOST + path else path,
            form = form,
            query = query,
            readOnly = false,
            allowNullData = true,
        )
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> ApiResult.Success(Unit, result.httpStatus, result.businessCode)
        }
    }

    private fun csrf(role: AccountRole): String? {
        val snapshot = sessionRouter.snapshot(role)
        if (snapshot.isAnonymous) return null
        return snapshot.credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }
    }

    private fun parseEmotePackages(data: JsonElement?): List<LiveEmotePackage> {
        val array = when (data) {
            is JsonArray -> data
            is JsonObject -> data.arrayOrNull("data") ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return array.mapNotNull { packageElement ->
            val packageObj = packageElement as? JsonObject ?: return@mapNotNull null
            val emotes = packageObj.arrayOrNull("emoticons")?.mapNotNull { emoteElement ->
                val emote = emoteElement as? JsonObject ?: return@mapNotNull null
                val url = normalizeLiveMediaUrl(emote.stringOrNull("url")) ?: return@mapNotNull null
                LiveEmote(
                    url = url,
                    unique = emote.stringOrNull("emoticon_unique").orEmpty(),
                    width = emote.intOrNull("width") ?: 0,
                    height = emote.intOrNull("height") ?: 0,
                    emoji = emote.stringOrNull("emoji", "descript"),
                    pkgType = packageObj.intOrNull("pkg_type"),
                )
            }.orEmpty()
            LiveEmotePackage(
                pkgType = packageObj.intOrNull("pkg_type"),
                emotes = emotes,
            )
        }
    }

    private companion object {
        const val MIN_SEND_INTERVAL_MILLIS = 1_500L
        const val MAX_MESSAGE_LENGTH = 40
    }
}

internal fun buildLiveDanmakuForm(
    roomId: Long,
    message: String,
    csrf: String,
    nowMillis: Long,
    replyMid: Long = 0L,
    replyDmid: String = "",
    replyUname: String = "",
    dmType: Int? = null,
    emoticonOptions: String? = null,
): LinkedHashMap<String, String> = linkedMapOf<String, String>().apply {
    put("bubble", "0")
    put("msg", message)
    put("color", "16777215")
    put("mode", "1")
    put("fontsize", "25")
    put("rnd", (nowMillis / 1000L).toString())
    put("roomid", roomId.toString())
    put("csrf", csrf)
    put("csrf_token", csrf)
    dmType?.let { put("dm_type", it.toString()) }
    if (!emoticonOptions.isNullOrBlank()) {
        put("emoticonOptions", emoticonOptions)
    } else {
        put("room_type", "0")
        put("jumpfrom", "0")
        put("reply_mid", replyMid.toString())
        put("reply_attr", "0")
        put("replay_dmid", replyDmid)
        put("statistics", "{\"appId\":100,\"platform\":5}")
        put("reply_type", "0")
        put("reply_uname", replyUname)
    }
}
