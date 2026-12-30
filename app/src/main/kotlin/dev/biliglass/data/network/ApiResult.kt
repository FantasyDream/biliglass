package dev.biliglass.data.network

import dev.biliglass.data.common.DomainError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

enum class FailureLayer { Transport, Http, Business, Rpc, Protocol, EmptyResponse }

sealed interface ApiResult<out T> {
    data class Success<T>(
        val value: T,
        val httpStatus: Int = 200,
        val businessCode: Int = 0,
    ) : ApiResult<T>

    data class Failure(
        val error: DomainError,
        val layer: FailureLayer,
        val httpStatus: Int? = null,
        val businessCode: Int? = null,
        val rpcStatus: Int? = null,
        val diagnostic: String? = null,
    ) : ApiResult<Nothing>
}

fun <T> ApiResult<T>.getOrNull(): T? = (this as? ApiResult.Success)?.value

fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value), httpStatus, businessCode)
    is ApiResult.Failure -> this
}

sealed interface WriteOutcome<out T> {
    data class Confirmed<T>(val value: T) : WriteOutcome<T>
    data class Rejected(val error: DomainError, val layer: FailureLayer) : WriteOutcome<Nothing>
    data class Uncertain(val error: DomainError, val diagnosticId: String) : WriteOutcome<Nothing>
}

data class ApiEnvelope(
    val code: Int,
    val message: String,
    val data: JsonElement?,
    val responseHeaders: Map<String, List<String>> = emptyMap(),
    val raw: JsonObject? = null,
)

/** Maps transport failures, HTTP status codes, business codes and RPC statuses into one model. */
object BilibiliErrorMapper {
    fun mapHttp(status: Int): DomainError = when (status) {
        401 -> DomainError.LoginExpired(diagnosticId = "http-401")
        403 -> DomainError.Permission(diagnosticId = "http-403")
        404, 410 -> DomainError.Unavailable(
            code = "http-$status",
            message = "内容不存在或已失效",
            diagnosticId = "http-$status",
        )
        408 -> DomainError.Timeout(message = "请求超时", diagnosticId = "http-408")
        412 -> DomainError.Verification(diagnosticId = "http-412")
        429 -> DomainError.RateLimited(diagnosticId = "http-429")
        in 500..599 -> DomainError.ProtocolFailure(
            message = "服务暂时不可用",
            diagnosticId = "http-$status",
        )
        else -> DomainError.ProtocolFailure(message = "请求失败", diagnosticId = "http-$status")
    }

    fun mapBusiness(code: Int, message: String?): DomainError {
        val diagnostic = "bili:$code"
        val text = message?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        return when (code) {
            -101, -111 -> DomainError.LoginExpired(
                message = text ?: "账号未登录",
                diagnosticId = diagnostic,
            )
            -403 -> DomainError.Permission(message = text ?: "没有权限", diagnosticId = diagnostic)
            -404, -10403, 62002, 62004, 62012 -> DomainError.Unavailable(
                code = code.toString(),
                message = text ?: "内容不可用",
                diagnosticId = diagnostic,
            )
            -352, -412 -> DomainError.Verification(message = text ?: "需要验证", diagnosticId = diagnostic)
            -509, -799, 429 -> DomainError.RateLimited(
                message = text ?: "请求过于频繁",
                diagnosticId = diagnostic,
            )
            -400 -> DomainError.BusinessRejected(message = text ?: "请求参数错误", diagnosticId = diagnostic)
            else -> DomainError.BusinessRejected(
                message = text ?: "操作失败 ($diagnostic)",
                diagnosticId = diagnostic,
            )
        }
    }

    fun mapTransport(error: Throwable): DomainError = when (error) {
        is java.net.SocketTimeoutException -> DomainError.Timeout(diagnosticId = "timeout")
        is java.io.InterruptedIOException -> DomainError.Timeout(diagnosticId = "io-timeout")
        is java.net.UnknownHostException,
        is java.net.ConnectException,
        is java.net.SocketException,
        is javax.net.ssl.SSLException,
        -> DomainError.Offline(diagnosticId = "offline")
        else -> DomainError.ProtocolFailure(
            message = "网络请求失败",
            diagnosticId = error.javaClass.simpleName,
        )
    }
}

/** Exact numeric helpers: large ids never pass through Double. */
internal fun JsonElement?.asExactLong(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    val content = primitive.content
    if (!primitive.isString && (content.contains('.') || content.contains('e', ignoreCase = true))) return null
    return content.toLongOrNull() ?: primitive.longOrNull
}

internal fun JsonElement?.asStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

class ApiEnvelopeParser(
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun parse(body: String, allowNullData: Boolean = true): ApiResult<ApiEnvelope> {
        if (body.isBlank()) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure(message = "服务器返回空响应", diagnosticId = "empty-response"),
                layer = FailureLayer.EmptyResponse,
                diagnostic = "empty-response",
            )
        }
        val root = try {
            json.parseToJsonElement(body)
        } catch (_: Exception) {
            return protocolFailure("响应不是合法 JSON", "invalid-json")
        }
        val obj = root as? JsonObject ?: return protocolFailure("响应不是 JSON 对象", "invalid-json-root")
        val codeValue = obj["code"].asExactLong() ?: return protocolFailure("响应缺少业务码", "missing-code")
        if (codeValue !in Int.MIN_VALUE..Int.MAX_VALUE) {
            return protocolFailure("业务码超出范围", "invalid-code")
        }
        val code = codeValue.toInt()
        val message = (obj["message"] ?: obj["msg"]).asStringOrNull() ?: ""
        if (code != 0) {
            return ApiResult.Failure(
                error = BilibiliErrorMapper.mapBusiness(code, message),
                layer = FailureLayer.Business,
                businessCode = code,
                diagnostic = "bili:$code",
            )
        }
        val data = obj["data"] ?: obj["result"]
        if (!allowNullData && (data == null || data is JsonNull)) {
            return ApiResult.Failure(
                error = DomainError.ProtocolFailure(message = "响应缺少数据", diagnosticId = "empty-data"),
                layer = FailureLayer.EmptyResponse,
                businessCode = code,
                diagnostic = "empty-data",
            )
        }
        return ApiResult.Success(ApiEnvelope(code, message, data, raw = obj), businessCode = code)
    }

    private fun protocolFailure(message: String, diagnostic: String): ApiResult.Failure =
        ApiResult.Failure(
            error = DomainError.ProtocolFailure(message = message, diagnosticId = diagnostic),
            layer = FailureLayer.Protocol,
            diagnostic = diagnostic,
        )
}
