package dev.biliglass.data.danmaku

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiHttpMethod
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionSnapshot
import java.security.MessageDigest

data class SentDanmaku(
    val dmid: Long? = null,
    val visible: Boolean = true,
)

data class DanmakuSendRequest(
    val bvid: String,
    val cid: Long,
    val message: String,
    val progressMs: Long,
    val mode: Int = 1,
    val color: Int = 0xFFFFFF,
    val fontSize: Int = 25,
    val pool: Int = 0,
    val colorful: Boolean = false,
    val checkboxType: Int? = null,
    val advancedParams: String? = null,
    val clientOrderId: String? = null,
)

object DanmakuIdempotency {
    /** Stable numeric `rnd` derived from a client-side order id so a timeout never resends a new nonce. */
    fun rnd(clientOrderId: String?, fallbackMillis: Long = System.currentTimeMillis()): String {
        val key = clientOrderId?.trim().orEmpty()
        if (key.isEmpty()) return (fallbackMillis.coerceAtLeast(1L) * 1000L).toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        var value = 0L
        for (index in 0 until 7) value = (value shl 8) or (digest[index].toLong() and 0xFF)
        return value.coerceAtLeast(1L).toString()
    }
}

object DanmakuCsrf {
    fun from(snapshot: SessionSnapshot): String? =
        snapshot.credentials?.cookies?.let { cookies -> cookies["bili_jct"] ?: cookies["csrf"] }?.takeIf { it.isNotBlank() }
}

/**
 * Writes/danmaku interactions. All calls use the Main account cookie/CSRF and the non-replaying
 * ApiClient.write path; timeouts are returned as Uncertain so the caller can keep a draft.
 */
class DanmakuActionRepository(
    private val api: ApiClient,
    private val csrfProvider: () -> String?,
) {
    suspend fun send(
        bvid: String,
        cid: Long,
        message: String,
        progressMs: Long,
        mode: Int = 1,
        color: Int = 0xFFFFFF,
        fontSize: Int = 25,
        pool: Int = 0,
        colorful: Boolean = false,
        checkboxType: Int? = null,
        advancedParams: String? = null,
        clientOrderId: String? = null,
    ): WriteOutcome<SentDanmaku> {
        return send(
            DanmakuSendRequest(
                bvid = bvid,
                cid = cid,
                message = message,
                progressMs = progressMs,
                mode = mode,
                color = color,
                fontSize = fontSize,
                pool = pool,
                colorful = colorful,
                checkboxType = checkboxType,
                advancedParams = advancedParams,
                clientOrderId = clientOrderId,
            ),
        )
    }

    suspend fun send(
        request: DanmakuSendRequest,
        role: AccountRole = AccountRole.Main,
    ): WriteOutcome<SentDanmaku> {
        val csrf = csrfProvider().orEmpty()
        if (csrf.isBlank()) {
            return WriteOutcome.Rejected(
                DomainError.LoginExpired("请先登录后发送弹幕", "danmaku-login"),
                FailureLayer.Business,
            )
        }
        val text = request.message.trim()
        val maxMessageLength = if (request.mode == 7) 1000 else 100
        if (request.bvid.isBlank() || request.cid <= 0L || text.isEmpty() || text.length > maxMessageLength) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("弹幕内容或视频参数无效", "danmaku-invalid"),
                FailureLayer.Protocol,
            )
        }
        if (request.progressMs < 0L || request.mode !in setOf(1, 4, 5, 6, 7, 9) || request.pool !in 0..2) {
            return WriteOutcome.Rejected(
                DomainError.BusinessRejected("弹幕时间或模式无效", "danmaku-invalid-mode"),
                FailureLayer.Protocol,
            )
        }
        val form = buildMap {
            put("type", "1")
            put("oid", request.cid.toString())
            put("msg", text)
            put("mode", request.mode.toString())
            put("bvid", request.bvid)
            put("progress", request.progressMs.toString())
            put("color", if (request.colorful) "16777215" else (request.color and 0xFFFFFF).toString())
            put("fontsize", request.fontSize.coerceIn(12, 64).toString())
            put("pool", request.pool.toString())
            put("rnd", DanmakuIdempotency.rnd(request.clientOrderId))
            if (request.colorful) put("colorful", "60001")
            request.checkboxType?.takeIf { it in 0..4 }?.let { put("checkbox_type", it.toString()) }
            request.advancedParams?.trim()?.take(2000)?.takeIf { it.isNotEmpty() }?.let { put("advanced_params", it) }
            put("csrf", csrf)
        }
        return api.write(
            role = role,
            method = ApiHttpMethod.POST,
            path = "/x/v2/dm/post",
            form = form,
            parse = { envelope ->
                val data = envelope.data as? kotlinx.serialization.json.JsonObject
                val dmid = (data?.get("dmid") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
                val visible = (data?.get("visible") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: true
                ApiResult.Success(SentDanmaku(dmid = dmid, visible = visible))
            },
        )
    }

    suspend fun like(cid: Long, dmid: Long, liked: Boolean): WriteOutcome<Unit> {
        val csrf = csrfProvider().orEmpty()
        if (csrf.isBlank()) return loginRequired()
        if (cid <= 0L || dmid <= 0L) return invalid("弹幕参数无效")
        val form = mapOf(
            "op" to if (liked) "1" else "2",
            "dmid" to dmid.toString(),
            "oid" to cid.toString(),
            "platform" to "web_player",
            "polaris_app_id" to "100",
            "polaris_platform" to "5",
            "spmid" to "333.788.0.0",
            "from_spmid" to "333.788.0.0",
            "statistics" to """{"appId":100,"platform":5,"abtest":"","version":""}""",
            "csrf" to csrf,
        )
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/v2/dm/thumbup/add",
            form = form,
            parse = { ApiResult.Success(Unit) },
        )
    }

    suspend fun report(
        cid: Long,
        dmid: Long,
        reason: Int,
        content: String? = null,
        block: Boolean = false,
    ): WriteOutcome<Unit> {
        val csrf = csrfProvider().orEmpty()
        if (csrf.isBlank()) return loginRequired()
        if (cid <= 0L || dmid <= 0L || reason !in 0..10) return invalid("举报参数无效")
        val form = buildMap {
            put("cid", cid.toString())
            put("dmid", dmid.toString())
            put("reason", reason.toString())
            put("block", block.toString())
            put("originCid", cid.toString())
            if (!content.isNullOrBlank()) put("content", content.take(100))
            put("polaris_app_id", "100")
            put("polaris_platform", "5")
            put("spmid", "333.788.0.0")
            put("from_spmid", "333.788.0.0")
            put("statistics", """{"appId":100,"platform":5,"abtest":"","version":""}""")
            put("csrf", csrf)
        }
        return api.write(
            role = AccountRole.Main,
            method = ApiHttpMethod.POST,
            path = "/x/dm/report/add",
            form = form,
            parse = { envelope ->
                val block = (
                    (envelope.data as? kotlinx.serialization.json.JsonObject)?.get("block")
                        as? kotlinx.serialization.json.JsonPrimitive
                    )?.content?.toIntOrNull()
                if (block != null && block < 0) {
                    val message = when (block) {
                        -1 -> "举报失败，请先激活账号"
                        -2 -> "举报失败，系统拒绝受理举报请求"
                        -3 -> "举报失败，账号已被禁言"
                        -4 -> "操作过于频繁，请稍后再试"
                        -5 -> "已经举报过这条弹幕了"
                        -6 -> "举报失败，系统错误"
                        else -> "举报失败（$block）"
                    }
                    ApiResult.Failure(
                        DomainError.BusinessRejected(
                            message = message,
                            diagnosticId = "dm-report-block:$block",
                        ),
                        FailureLayer.Business,
                    )
                } else {
                    ApiResult.Success(Unit)
                }
            },
        )
    }

    private fun loginRequired(): WriteOutcome.Rejected = WriteOutcome.Rejected(
        DomainError.LoginExpired("请先登录后操作弹幕", "danmaku-login"),
        FailureLayer.Business,
    )

    private fun invalid(message: String): WriteOutcome.Rejected = WriteOutcome.Rejected(
        DomainError.BusinessRejected(message, "danmaku-invalid"),
        FailureLayer.Protocol,
    )
}
