package dev.biliglass.data.contract

import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

data class NavProfileDto(
    val isLogin: Boolean,
    val mid: Long,
    val uname: String,
    val face: String?,
)

data class QrGenerateDto(
    val url: String,
    val qrCodeKey: String,
)

data class QrPollDto(
    val code: Int,
    val message: String,
    val url: String?,
    val refreshToken: String?,
)

object BiliLoginMappers {
    fun parseNav(envelope: ApiEnvelope): NavProfileDto {
        val data = envelope.data.asObject("data")
        val isLogin = data["isLogin"].asBooleanOrFalse()
        return NavProfileDto(
            isLogin = isLogin,
            mid = data["mid"].asExactLong() ?: 0L,
            uname = data["uname"].asStringOrNull().orEmpty(),
            face = normalizeMediaUrl(data["face"].asStringOrNull()),
        )
    }

    fun parseQrGenerate(envelope: ApiEnvelope): QrGenerateDto {
        val data = envelope.data.asObject("data")
        val url = data["url"].asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw ContractParseException("二维码响应缺少 url")
        val key = data["qrcode_key"].asStringOrNull()?.takeIf { it.isNotBlank() }
            ?: throw ContractParseException("二维码响应缺少 qrcode_key")
        return QrGenerateDto(url = url, qrCodeKey = key)
    }

    fun parseQrPoll(envelope: ApiEnvelope): QrPollDto {
        val data = envelope.data.asObject("data")
        val code = data["code"].asExactLong()?.toInt()
            ?: throw ContractParseException("轮询响应缺少 code")
        return QrPollDto(
            code = code,
            message = data["message"].asStringOrNull().orEmpty(),
            url = data["url"].asStringOrNull()?.takeIf { it.isNotBlank() },
            refreshToken = data["refresh_token"].asStringOrNull()?.takeIf { it.isNotBlank() },
        )
    }

    private fun JsonElement?.asObject(field: String): JsonObject =
        this as? JsonObject ?: throw ContractParseException("缺少对象字段: $field")

    private fun JsonElement?.asBooleanOrFalse(): Boolean =
        this?.asStringOrNull()?.equals("true", ignoreCase = true) ?: false
}

/** Extracts login cookies from both Set-Cookie headers and the success redirect URL. */
object QrLoginCookieParser {
    private val interesting = setOf(
        "SESSDATA",
        "bili_jct",
        "DedeUserID",
        "DedeUserID__ckMd5",
        "sid",
        "buvid3",
        "b_nut",
    )

    fun parse(setCookieHeaders: List<String>, redirectUrl: String?): Map<String, String> {
        val cookies = linkedMapOf<String, String>()
        for (header in setCookieHeaders) {
            val pair = header.substringBefore(';')
            val name = pair.substringBefore('=', "").trim()
            val value = pair.substringAfter('=', "").trim()
            if (name in interesting && value.isNotEmpty()) cookies[name] = value
        }
        if (!redirectUrl.isNullOrBlank()) {
            val query = redirectUrl.substringAfter('?', "")
            if (query.isNotEmpty()) {
                query.split('&').forEach { part ->
                    val name = part.substringBefore('=', "")
                    val value = part.substringAfter('=', "")
                    if (name in interesting && value.isNotEmpty()) {
                        val decoded = runCatching {
                            java.net.URLDecoder.decode(value, "UTF-8")
                        }.getOrDefault(value)
                        cookies.putIfAbsent(name, decoded)
                    }
                }
            }
        }
        return cookies
    }
}
