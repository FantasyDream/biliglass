package dev.biliglass.data.settings

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.RequestKind
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest

/** Hosts used by Bilibili web/API endpoints. Kept injectable so unit tests stay offline. */
data class BiliEndpoints(
    val apiBaseUrl: String = "https://api.bilibili.com",
    val appBaseUrl: String = "https://app.bilibili.com",
    val vcBaseUrl: String = "https://api.vc.bilibili.com",
    val messageBaseUrl: String = "https://message.bilibili.com",
    val spaceBaseUrl: String = "https://space.bilibili.com",
    val passportBaseUrl: String = "https://passport.bilibili.com",
    val liveBaseUrl: String = "https://api.live.bilibili.com",
) {
    fun api(path: String): String = join(apiBaseUrl, path)

    fun app(path: String): String = join(appBaseUrl, path)

    fun vc(path: String): String = join(vcBaseUrl, path)

    fun message(path: String): String = join(messageBaseUrl, path)

    fun space(path: String): String = join(spaceBaseUrl, path)

    fun passport(path: String): String = join(passportBaseUrl, path)

    fun live(path: String): String = join(liveBaseUrl, path)

    companion object {
        val Default = BiliEndpoints()

        fun all(baseUrl: String): BiliEndpoints {
            val base = baseUrl.trimEnd('/')
            return BiliEndpoints(
                apiBaseUrl = base,
                appBaseUrl = base,
                vcBaseUrl = base,
                messageBaseUrl = base,
                spaceBaseUrl = base,
                passportBaseUrl = base,
                liveBaseUrl = base,
            )
        }

        private fun join(base: String, path: String): String =
            if (path.startsWith("http://") || path.startsWith("https://")) {
                path
            } else {
                base.trimEnd('/') + "/" + path.trimStart('/')
            }
    }
}

internal fun SessionSnapshot.csrfOrNull(): String? = credentials?.cookies?.get("bili_jct")?.takeIf { it.isNotBlank() }

internal fun missingLoginFailure(message: String = "账号未登录"): ApiResult.Failure = ApiResult.Failure(
    error = DomainError.LoginExpired(message = message, diagnosticId = "login-required"),
    layer = FailureLayer.Business,
    diagnostic = "login-required",
)

internal fun csrfMissingRejection(): WriteOutcome.Rejected = WriteOutcome.Rejected(
    error = DomainError.Permission(message = "缺少 CSRF 凭据，请重新登录", diagnosticId = "missing-csrf"),
    layer = FailureLayer.Business,
)

internal fun loginRequiredRejection(message: String = "请先登录"): WriteOutcome.Rejected = WriteOutcome.Rejected(
    error = DomainError.LoginExpired(message = message, diagnosticId = "login-required"),
    layer = FailureLayer.Business,
)

internal fun JsonElement?.objOrNull(): JsonObject? = this as? JsonObject

internal fun JsonObject?.obj(key: String): JsonObject? = this?.get(key).objOrNull()

internal fun JsonObject?.arr(key: String): JsonArray? = this?.get(key) as? JsonArray

internal fun JsonObject?.str(key: String): String? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

internal fun JsonElement?.strOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

internal fun JsonObject?.long(key: String): Long? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content.toLongOrNull() ?: primitive.longOrNull
}

internal fun JsonObject?.int(key: String): Int? =
    long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

internal fun JsonObject?.bool(key: String): Boolean? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return when (primitive.content.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> primitive.booleanOrNull
    }
}

internal fun JsonObject?.double(key: String): Double? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content.toDoubleOrNull() ?: primitive.doubleOrNull
}

internal fun JsonObject?.objects(key: String): List<JsonObject> =
    arr(key)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonObject?.strings(key: String): List<String> =
    arr(key)?.mapNotNull { element ->
        val primitive = element as? JsonPrimitive ?: return@mapNotNull null
        if (primitive is JsonNull) null else primitive.content
    }.orEmpty()

internal fun JsonObject.stringify(): String = this.toString()

/** Fetches JSON even when the envelope code is non-zero (for example guest WBI nav data). */
internal suspend fun getJsonObjectIgnoringCode(
    httpClients: HttpClients,
    url: String,
    role: AccountRole? = null,
): ApiResult<JsonObject> = withContext(Dispatchers.IO) {
    try {
        val baseRequest = Request.Builder().url(url).get().build()
        val request = if (role != null) httpClients.bind(RequestKind.Api, role, baseRequest) else baseRequest
        httpClients.api.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code !in 200..299) {
                return@withContext ApiResult.Failure(
                    error = dev.biliglass.data.network.BilibiliErrorMapper.mapHttp(response.code),
                    layer = FailureLayer.Http,
                    httpStatus = response.code,
                    diagnostic = "http-${response.code}",
                )
            }
            val parsed = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: return@withContext ApiResult.Failure(
                    error = DomainError.ProtocolFailure("响应不是合法 JSON", "invalid-json"),
                    layer = FailureLayer.Protocol,
                    httpStatus = response.code,
                    diagnostic = "invalid-json",
                )
            ApiResult.Success(parsed, httpStatus = response.code)
        }
    } catch (error: Throwable) {
        val mapped = when (error) {
            is SocketTimeoutException -> DomainError.Timeout(diagnosticId = "timeout")
            is UnknownHostException, is ConnectException, is IOException -> DomainError.Offline(diagnosticId = "offline")
            else -> DomainError.ProtocolFailure("网络请求失败", "transport")
        }
        ApiResult.Failure(mapped, FailureLayer.Transport, diagnostic = mapped.diagnosticId)
    }
}

private fun isRetryableTransportError(error: IOException): Boolean =
    error is SocketTimeoutException || error is java.io.InterruptedIOException

/**
 * Executes a state-changing GET without automatic retries. Any transport/HTTP ambiguity is
 * resolved through [statusQuery] when supplied; otherwise the caller receives [WriteOutcome.Uncertain].
 */
internal suspend fun <T> writeGet(
    api: ApiClient,
    httpClients: HttpClients,
    role: AccountRole,
    url: String,
    query: Map<String, String> = emptyMap(),
    parse: (ApiEnvelope) -> T,
    statusQuery: (suspend () -> WriteOutcome<T>)? = null,
): WriteOutcome<T> = withContext(Dispatchers.IO) {
    val built = buildHttpUrl(url, query)
    val baseRequest = Request.Builder().url(built).get().build()
    val request = httpClients.bind(RequestKind.Api, role, baseRequest)
    val outcome: WriteOutcome<T> = try {
        httpClients.api.newCall(request).execute().use { response ->
            if (response.code !in 200..299) {
                val mapped = dev.biliglass.data.network.BilibiliErrorMapper.mapHttp(response.code)
                if (response.code >= 500 || response.code == 408 || response.code == 429) {
                    WriteOutcome.Uncertain(mapped, mapped.diagnosticId ?: "http-${response.code}")
                } else {
                    WriteOutcome.Rejected(mapped, FailureLayer.Http)
                }
            } else {
                when (val parsed = api.parser.parse(response.body?.string().orEmpty())) {
                    is ApiResult.Success -> try {
                        WriteOutcome.Confirmed(parse(parsed.value))
                    } catch (_: Exception) {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("写操作响应解析失败", "write-parse"),
                            "write-parse",
                        )
                    }
                    is ApiResult.Failure -> if (parsed.layer == FailureLayer.Business) {
                        WriteOutcome.Rejected(parsed.error, parsed.layer)
                    } else {
                        WriteOutcome.Uncertain(parsed.error, parsed.diagnostic ?: "write-parse")
                    }
                }
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        val mapped = if (error is IOException) {
            if (isRetryableTransportError(error)) DomainError.Timeout(diagnosticId = "timeout")
            else DomainError.Offline(diagnosticId = "offline")
        } else {
            DomainError.ProtocolFailure("写请求失败", "write-transport")
        }
        WriteOutcome.Uncertain(mapped, mapped.diagnosticId ?: "write-transport")
    }
    if (outcome is WriteOutcome.Uncertain && statusQuery != null) {
        runCatching { statusQuery() }.getOrNull() ?: outcome
    } else {
        outcome
    }
}

/** Executes a multipart upload once; ambiguous transport failures return [WriteOutcome.Uncertain]. */
internal suspend fun <T> uploadMultipart(
    api: ApiClient,
    httpClients: HttpClients,
    role: AccountRole,
    url: String,
    query: Map<String, String> = emptyMap(),
    fields: Map<String, String> = emptyMap(),
    fileField: String,
    fileName: String,
    mimeType: String,
    bytes: ByteArray,
    parse: (ApiEnvelope) -> T,
    statusQuery: (suspend () -> WriteOutcome<T>)? = null,
): WriteOutcome<T> = withContext(Dispatchers.IO) {
    val body = MultipartBody.Builder()
        .setType(MultipartBody.FORM)
        .apply {
            fields.forEach { (name, value) -> addFormDataPart(name, value) }
            addFormDataPart(fileField, fileName, bytes.toRequestBody(mimeType.toMediaType()))
        }
        .build()
    val built = buildHttpUrl(url, query)
    val request = httpClients.bind(
        RequestKind.Api,
        role,
        Request.Builder().url(built).post(body).build(),
    )
    val outcome: WriteOutcome<T> = try {
        httpClients.api.newCall(request).execute().use { response ->
            if (response.code !in 200..299) {
                val mapped = dev.biliglass.data.network.BilibiliErrorMapper.mapHttp(response.code)
                if (response.code >= 500 || response.code == 408 || response.code == 429) {
                    WriteOutcome.Uncertain(mapped, mapped.diagnosticId ?: "http-${response.code}")
                } else {
                    WriteOutcome.Rejected(mapped, FailureLayer.Http)
                }
            } else {
                when (val parsed = api.parser.parse(response.body?.string().orEmpty())) {
                    is ApiResult.Success -> try {
                        WriteOutcome.Confirmed(parse(parsed.value))
                    } catch (_: Exception) {
                        WriteOutcome.Uncertain(
                            DomainError.ProtocolFailure("上传响应解析失败", "upload-parse"),
                            "upload-parse",
                        )
                    }
                    is ApiResult.Failure -> if (parsed.layer == FailureLayer.Business) {
                        WriteOutcome.Rejected(parsed.error, parsed.layer)
                    } else {
                        WriteOutcome.Uncertain(parsed.error, parsed.diagnostic ?: "upload-parse")
                    }
                }
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        val mapped = if (error is IOException) {
            if (isRetryableTransportError(error)) DomainError.Timeout(diagnosticId = "timeout")
            else DomainError.Offline(diagnosticId = "offline")
        } else {
            DomainError.ProtocolFailure("上传失败", "upload-transport")
        }
        WriteOutcome.Uncertain(mapped, mapped.diagnosticId ?: "upload-transport")
    }
    if (outcome is WriteOutcome.Uncertain && statusQuery != null) {
        runCatching { statusQuery() }.getOrNull() ?: outcome
    } else {
        outcome
    }
}

private fun buildHttpUrl(url: String, query: Map<String, String>): String {
    if (query.isEmpty()) return url
    val builder = url.toHttpUrl().newBuilder()
    query.forEach { (name, value) -> builder.addQueryParameter(name, value) }
    return builder.build().toString()
}

internal fun formBody(fields: Map<String, String>): FormBody =
    FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }.build()

/** Legacy app signature used by a few profile endpoints that require an access_key token. */
internal object BiliAppSign {
    private const val APP_KEY = "dfca71928277209b"
    private const val APP_SECRET = "b5475a8825547a4fc26c7d518eaaa02e"

    fun sign(params: Map<String, String>, timestampSeconds: Long = System.currentTimeMillis() / 1000): Map<String, String> {
        val signed = params.toMutableMap()
        signed["appkey"] = APP_KEY
        signed["ts"] = timestampSeconds.toString()
        val query = signed.entries
            .sortedBy { it.key }
            .joinToString("&") { (key, value) -> "${percentEncode(key)}=${percentEncode(value)}" }
        signed["sign"] = md5Hex(query + APP_SECRET)
        return signed
    }
}

internal fun md5Hex(value: String): String =
    MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> (byte.toInt() and 0xFF).toString(16).padStart(2, '0') }

internal fun percentEncode(value: String): String = buildString {
    val bytes = value.toByteArray(Charsets.UTF_8)
    for (byte in bytes) {
        val c = byte.toInt() and 0xFF
        val ch = c.toChar()
        if (ch.isLetterOrDigit() && c < 128 || ch in "-._~") {
            append(ch)
        } else {
            append('%')
            append("0123456789ABCDEF"[c shr 4])
            append("0123456789ABCDEF"[c and 0x0F])
        }
    }
}
