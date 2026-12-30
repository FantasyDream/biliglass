package dev.biliglass.data.network

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.session.SessionSnapshot
import dev.biliglass.data.storage.CertificatePolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.net.Proxy
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.Protocol
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class NetworkEnvironment(
    val apiBaseUrl: HttpUrl = "https://api.bilibili.com/".toHttpUrl(),
    val appBaseUrl: HttpUrl = "https://app.bilibili.com/".toHttpUrl(),
    val webBaseUrl: HttpUrl = "https://www.bilibili.com/".toHttpUrl(),
    val credentialHostSuffixes: Set<String> = setOf("bilibili.com"),
    val credentialHosts: Set<String> = emptySet(),
    val maxRedirects: Int = 5,
) {
    fun allowsCredentials(host: String): Boolean {
        val normalized = host.lowercase()
        if (credentialHosts.any { it.equals(normalized, ignoreCase = true) }) return true
        return credentialHostSuffixes.any { suffix ->
            val normalizedSuffix = suffix.lowercase()
            normalized == normalizedSuffix || normalized.endsWith(".$normalizedSuffix")
        }
    }
}

data class NetworkTimeouts(
    val connectMillis: Long = 10_000,
    val readMillis: Long = 10_000,
    val writeMillis: Long = 10_000,
    val callTimeoutMillis: Long = 30_000,
)

data class RetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMillis: Long = 300,
    val maxDelayMillis: Long = 2_000,
    val maxRetryAfterMillis: Long = 5_000,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
    }

    fun delayMillisFor(retryIndex: Int, retryAfterMillis: Long? = null): Long {
        if (retryAfterMillis != null) return retryAfterMillis.coerceIn(0, maxRetryAfterMillis)
        val multiplier = 1L shl retryIndex.coerceIn(0, 20)
        return (baseDelayMillis * multiplier).coerceAtMost(maxDelayMillis)
    }
}

fun interface BackoffWaiter {
    suspend fun waitMillis(millis: Long)

    companion object {
        val Default = BackoffWaiter { delay(it) }
    }
}

enum class RequestKind { Api, Rpc, Image, Download }

data class SessionTag(val snapshot: SessionSnapshot, val kind: RequestKind)

enum class ApiHttpMethod { POST, PUT, DELETE }

object NetworkHeaders {
    const val USER_AGENT =
        "Mozilla/5.0 BiliDroid/2.0.1 (bbcallen@gmail.com) os/android model/android_hd " +
            "mobi_app/android_hd build/2001100 channel/master innerVer/2001100 osVer/15 network/2"
    const val API_REFERER = "https://www.bilibili.com"
    const val GRPC_CONTENT_TYPE = "application/grpc"

    val API_BASE_HEADERS = mapOf(
        "env" to "prod",
        "app-key" to "android64",
        "x-bili-aurora-zone" to "sh001",
    )

    fun isSensitiveRequestHeader(name: String): Boolean {
        val lower = name.lowercase()
        return lower == "cookie" ||
            lower == "authorization" ||
            lower == "proxy-authorization" ||
            lower == "referer" ||
            lower == "origin" ||
            lower == "buvid" ||
            lower.startsWith("x-bili-")
    }
}

internal object RequestHeaders {
    fun effective(
        original: Request,
        kind: RequestKind,
        snapshot: SessionSnapshot?,
        environment: NetworkEnvironment,
    ): LinkedHashMap<String, String> {
        val result = linkedMapOf<String, String>()
        val allowedHost = environment.allowsCredentials(original.url.host)
        for (index in 0 until original.headers.size) {
            val name = original.headers.name(index)
            val callerBuvidForApi = kind == RequestKind.Api && allowedHost && name.equals("buvid", ignoreCase = true)
            if (!NetworkHeaders.isSensitiveRequestHeader(name) || callerBuvidForApi) {
                result[name] = original.headers.value(index)
            }
        }
        if (result.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            result["User-Agent"] = NetworkHeaders.USER_AGENT
        }
        val allowed = allowedHost
        when (kind) {
            RequestKind.Api -> if (allowed) {
                NetworkHeaders.API_BASE_HEADERS.forEach { (name, value) ->
                    if (result.keys.none { it.equals(name, ignoreCase = true) }) result[name] = value
                }
                if (snapshot?.isAuthenticated == true) {
                    snapshot.credentials?.cookieHeader()?.let { result["Cookie"] = it }
                    result["x-bili-mid"] = snapshot.accountId.toString()
                }
                if (result.keys.none { it.equals("Referer", ignoreCase = true) }) {
                    result["Referer"] = NetworkHeaders.API_REFERER
                }
            }
            RequestKind.Rpc -> {
                if (result.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    result["Content-Type"] = NetworkHeaders.GRPC_CONTENT_TYPE
                }
                if (result.keys.none { it.equals("grpc-encoding", ignoreCase = true) }) {
                    result["grpc-encoding"] = "gzip"
                }
                if (result.keys.none { it.equals("grpc-accept-encoding", ignoreCase = true) }) {
                    result["grpc-accept-encoding"] = "gzip,identity"
                }
                if (allowed && snapshot?.isAuthenticated == true) {
                    snapshot.credentials?.accessKey?.takeIf { it.isNotBlank() }?.let {
                        result["Authorization"] = "identify_v1 $it"
                    }
                    snapshot.credentials?.buvid?.takeIf { it.isNotBlank() }?.let {
                        result["buvid"] = it
                    }
                }
            }
            RequestKind.Image -> if (result.keys.none { it.equals("Accept", ignoreCase = true) }) {
                result["Accept"] = "image/avif,image/webp,image/*,*/*;q=0.8"
            }
            RequestKind.Download -> if (result.keys.none { it.equals("Accept", ignoreCase = true) }) {
                result["Accept"] = "*/*"
            }
        }
        return result
    }
}

internal class SessionAuthInterceptor(
    private val environment: NetworkEnvironment,
    private val kind: RequestKind,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val tag = original.tag(SessionTag::class.java)?.takeIf { it.kind == kind }
        val snapshot = when (kind) {
            RequestKind.Api, RequestKind.Rpc -> tag?.snapshot
            RequestKind.Image, RequestKind.Download -> null
        }
        val headers = RequestHeaders.effective(original, kind, snapshot, environment)
        val builder = original.newBuilder()
        for (index in 0 until original.headers.size) {
            builder.removeHeader(original.headers.name(index))
        }
        headers.forEach { (name, value) -> builder.header(name, value) }
        return chain.proceed(builder.build())
    }
}

internal sealed interface ExecuteResult {
    data class Ok(
        val status: Int,
        val headers: Headers,
        val body: ByteArray,
        val finalUrl: HttpUrl,
        val request: Request,
        val attempts: Int,
    ) : ExecuteResult

    data class Failure(
        val failure: ApiResult.Failure,
        val attempts: Int,
        val uncertain: Boolean,
    ) : ExecuteResult
}

private class CompositeTrustManager(
    private val primary: X509TrustManager,
    private val secondary: X509TrustManager,
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        primary.checkClientTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        try {
            primary.checkServerTrusted(chain, authType)
        } catch (primaryFailure: CertificateException) {
            try {
                secondary.checkServerTrusted(chain, authType)
            } catch (_: CertificateException) {
                throw primaryFailure
            }
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> =
        primary.acceptedIssuers + secondary.acceptedIssuers
}

class HttpClients(
    val router: SessionRouter,
    val environment: NetworkEnvironment = NetworkEnvironment(),
    val timeouts: NetworkTimeouts = NetworkTimeouts(),
    val retryPolicy: RetryPolicy = RetryPolicy(),
    val diagnostics: Diagnostics = Diagnostics.None,
    val waiter: BackoffWaiter = BackoffWaiter.Default,
    proxy: Proxy? = null,
    http2Enabled: Boolean = false,
    certificatePolicy: CertificatePolicy = CertificatePolicy.Strict,
) {
    private data class ClientSet(
        val api: OkHttpClient,
        val rpc: OkHttpClient,
        val image: OkHttpClient,
        val download: OkHttpClient,
    )

    private val policyLock = Any()
    @Volatile private var currentRetryPolicy: RetryPolicy = retryPolicy
    @Volatile private var currentProxy: Proxy? = proxy
    @Volatile private var currentHttp2Enabled: Boolean = http2Enabled
    @Volatile private var currentCertificatePolicy: CertificatePolicy = certificatePolicy
    @Volatile private var clients: ClientSet = buildClients(proxy, http2Enabled, certificatePolicy)

    val api: OkHttpClient get() = clients.api
    val rpc: OkHttpClient get() = clients.rpc
    val image: OkHttpClient get() = clients.image
    val download: OkHttpClient get() = clients.download

    fun updatePolicy(policy: NetworkPolicy) {
        val nextProxy = policy.proxyOrNull()
        val nextHttp2 = policy.http2Enabled
        val nextCertificate = policy.certificatePolicy
        synchronized(policyLock) {
            currentRetryPolicy = policy.toRetryPolicy()
            if (nextProxy == currentProxy && nextHttp2 == currentHttp2Enabled && nextCertificate == currentCertificatePolicy) {
                return
            }
            val previous = clients
            currentProxy = nextProxy
            currentHttp2Enabled = nextHttp2
            currentCertificatePolicy = nextCertificate
            clients = buildClients(nextProxy, nextHttp2, nextCertificate)
            previous.api.connectionPool.evictAll()
            previous.rpc.connectionPool.evictAll()
            previous.image.connectionPool.evictAll()
            previous.download.connectionPool.evictAll()
        }
    }

    private fun buildClients(
        proxyOverride: Proxy?,
        http2: Boolean,
        certificate: CertificatePolicy,
    ): ClientSet = ClientSet(
        api = clientBuilder(RequestKind.Api, proxyOverride, http2, certificate)
            .followRedirects(false)
            .followSslRedirects(false)
            .build(),
        rpc = clientBuilder(RequestKind.Rpc, proxyOverride, http2, certificate)
            .followRedirects(false)
            .followSslRedirects(false)
            .build(),
        image = clientBuilder(RequestKind.Image, proxyOverride, http2, certificate)
            .followRedirects(true)
            .followSslRedirects(true)
            .build(),
        download = clientBuilder(RequestKind.Download, proxyOverride, http2, certificate)
            .followRedirects(true)
            .followSslRedirects(true)
            .build(),
    )

    private fun clientBuilder(
        kind: RequestKind,
        proxyOverride: Proxy?,
        http2: Boolean,
        certificate: CertificatePolicy,
    ): OkHttpClient.Builder {
        val allowUserTrust = if (certificate == CertificatePolicy.AllowUser) allowUserTrustManager() else null
        return OkHttpClient.Builder()
            .connectTimeout(timeouts.connectMillis, TimeUnit.MILLISECONDS)
            .readTimeout(timeouts.readMillis, TimeUnit.MILLISECONDS)
            .writeTimeout(timeouts.writeMillis, TimeUnit.MILLISECONDS)
            .callTimeout(timeouts.callTimeoutMillis, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .apply {
                if (proxyOverride != null) proxy(proxyOverride)
                protocols(
                    if (http2) listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)
                    else listOf(Protocol.HTTP_1_1),
                )
                if (allowUserTrust != null) {
                    val sslContext = SSLContext.getInstance("TLS")
                    sslContext.init(null, arrayOf<TrustManager>(allowUserTrust), null)
                    sslSocketFactory(sslContext.socketFactory, allowUserTrust)
                }
            }
            .addInterceptor(SessionAuthInterceptor(environment, kind))
    }

    private fun allowUserTrustManager(): X509TrustManager? {
        val defaultFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        defaultFactory.init(null as KeyStore?)
        val primary = defaultFactory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull() ?: return null
        val userStore = runCatching {
            KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        }.getOrNull() ?: return null
        val userFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        userFactory.init(userStore)
        val secondary = userFactory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull() ?: return null
        return CompositeTrustManager(primary, secondary)
    }

    fun bind(kind: RequestKind, role: AccountRole, request: Request): Request =
        request.newBuilder()
            .tag(SessionTag::class.java, SessionTag(router.snapshot(role), kind))
            .build()

    internal fun logFailure(request: Request, kind: RequestKind, status: Int?, diagnosticId: String?) {
        val snapshot = request.tag(SessionTag::class.java)?.snapshot
        val headers = RequestHeaders.effective(request, kind, snapshot, environment)
        val message = Redaction.formatError(
            method = request.method,
            url = request.url.toString(),
            status = status,
            headers = headers.map { it.key to it.value },
            diagnosticId = diagnosticId,
        )
        diagnostics.logError("biliglass.net", message)
    }

    internal suspend fun execute(
        client: OkHttpClient,
        kind: RequestKind,
        bareRequest: Request,
        role: AccountRole?,
        readOnly: Boolean,
        followRedirects: Boolean,
    ): ExecuteResult {
        val initial = if (role != null) {
            bareRequest.newBuilder()
                .tag(SessionTag::class.java, SessionTag(router.snapshot(role), kind))
                .build()
        } else {
            bareRequest
        }
        val snapshot = initial.tag(SessionTag::class.java)?.snapshot
        val activeRetryPolicy = currentRetryPolicy
        val maxAttempts = if (readOnly) activeRetryPolicy.maxAttempts else 1
        var lastFailure: ExecuteResult.Failure? = null
        var attempt = 1
        while (attempt <= maxAttempts) {
            if (attempt > 1 && snapshot != null && !router.isCurrent(snapshot)) {
                val error = DomainError.LoginExpired(message = "账号已切换，请求已取消", diagnosticId = "session-changed")
                return ExecuteResult.Failure(
                    failure = ApiResult.Failure(error, FailureLayer.Transport, diagnostic = "session-changed"),
                    attempts = attempt - 1,
                    uncertain = false,
                )
            }
            when (val hop = executeHops(client, initial, readOnly, followRedirects)) {
                is HopOutcome.TransportFailure -> {
                    val error = BilibiliErrorMapper.mapTransport(hop.error)
                    logFailure(hop.request, kind, null, error.diagnosticId ?: hop.error.javaClass.simpleName)
                    if (readOnly && attempt < maxAttempts) {
                        waiter.waitMillis(activeRetryPolicy.delayMillisFor(attempt - 1))
                        attempt++
                        continue
                    }
                    lastFailure = ExecuteResult.Failure(
                        failure = ApiResult.Failure(
                            error = error,
                            layer = FailureLayer.Transport,
                            diagnostic = error.diagnosticId,
                        ),
                        attempts = attempt,
                        uncertain = !readOnly,
                    )
                    return lastFailure
                }
                is HopOutcome.ProtocolFailure -> {
                    logFailure(
                        hop.request,
                        kind,
                        hop.failure.httpStatus,
                        hop.failure.diagnostic ?: hop.failure.error.diagnosticId,
                    )
                    return ExecuteResult.Failure(hop.failure, attempt, hop.uncertain)
                }
                is HopOutcome.Response -> {
                    val status = hop.code
                    if (status in 200..299) {
                        return ExecuteResult.Ok(
                            status = status,
                            headers = hop.headers,
                            body = hop.body,
                            finalUrl = hop.finalUrl,
                            request = hop.request,
                            attempts = attempt,
                        )
                    }
                    val retryableStatus = status == 408 || status == 429 || (status in 500..599 && status != 501)
                    if (readOnly && retryableStatus && attempt < maxAttempts) {
                        logFailure(hop.request, kind, status, "http-$status")
                        val retryAfter = parseRetryAfterMillis(hop.headers["Retry-After"])
                        waiter.waitMillis(activeRetryPolicy.delayMillisFor(attempt - 1, retryAfter))
                        attempt++
                        continue
                    }
                    val error = BilibiliErrorMapper.mapHttp(status)
                    logFailure(hop.request, kind, status, error.diagnosticId)
                    return ExecuteResult.Failure(
                        failure = ApiResult.Failure(
                            error = error,
                            layer = FailureLayer.Http,
                            httpStatus = status,
                            diagnostic = error.diagnosticId,
                        ),
                        attempts = attempt,
                        uncertain = !readOnly && retryableStatus,
                    )
                }
            }
        }
        return lastFailure ?: ExecuteResult.Failure(
            failure = ApiResult.Failure(
                error = DomainError.ProtocolFailure(message = "请求失败", diagnosticId = "retry-exhausted"),
                layer = FailureLayer.Transport,
                diagnostic = "retry-exhausted",
            ),
            attempts = maxAttempts,
            uncertain = !readOnly,
        )
    }

    private suspend fun executeHops(
        client: OkHttpClient,
        initial: Request,
        readOnly: Boolean,
        followRedirects: Boolean,
    ): HopOutcome {
        var current = initial
        var redirects = 0
        while (true) {
            when (val outcome = client.newCall(current).awaitBytes()) {
                is CallOutcome.Failure -> return HopOutcome.TransportFailure(outcome.error, current)
                is CallOutcome.Response -> {
                    val status = outcome.code
                    val isRedirect = status in 300..399 && status != 304
                    if (!isRedirect) {
                        return HopOutcome.Response(
                            code = outcome.code,
                            headers = outcome.headers,
                            body = outcome.body,
                            finalUrl = current.url,
                            request = current,
                        )
                    }
                    if (!followRedirects || !readOnly) {
                        val error = DomainError.ProtocolFailure(
                            message = "写请求收到重定向，未自动重放",
                            diagnosticId = "redirect-write",
                        )
                        return HopOutcome.ProtocolFailure(
                            failure = ApiResult.Failure(
                                error = error,
                                layer = FailureLayer.Http,
                                httpStatus = status,
                                diagnostic = "redirect-write",
                            ),
                            request = current,
                            uncertain = !readOnly,
                        )
                    }
                    val location = outcome.headers["Location"]
                    if (location.isNullOrBlank()) {
                        return HopOutcome.ProtocolFailure(
                            failure = ApiResult.Failure(
                                error = DomainError.ProtocolFailure("重定向缺少 Location", "redirect-no-location"),
                                layer = FailureLayer.Protocol,
                                httpStatus = status,
                                diagnostic = "redirect-no-location",
                            ),
                            request = current,
                            uncertain = false,
                        )
                    }
                    if (redirects >= environment.maxRedirects) {
                        return HopOutcome.ProtocolFailure(
                            failure = ApiResult.Failure(
                                error = DomainError.ProtocolFailure("重定向次数超过上限", "too-many-redirects"),
                                layer = FailureLayer.Protocol,
                                httpStatus = status,
                                diagnostic = "too-many-redirects",
                            ),
                            request = current,
                            uncertain = false,
                        )
                    }
                    val target = current.url.resolve(location)
                    if (target == null || (target.scheme != "http" && target.scheme != "https")) {
                        return HopOutcome.ProtocolFailure(
                            failure = ApiResult.Failure(
                                error = DomainError.ProtocolFailure("重定向地址无效", "redirect-invalid"),
                                layer = FailureLayer.Protocol,
                                httpStatus = status,
                                diagnostic = "redirect-invalid",
                            ),
                            request = current,
                            uncertain = false,
                        )
                    }
                    val switchToGet = status == 303 ||
                        ((status == 301 || status == 302) && current.method != "GET" && current.method != "HEAD")
                    val builder = current.newBuilder().url(target)
                    if (switchToGet) {
                        builder.method("GET", null)
                        builder.removeHeader("Content-Type")
                        builder.removeHeader("Content-Length")
                        builder.removeHeader("Transfer-Encoding")
                    }
                    for (index in 0 until current.headers.size) {
                        val name = current.headers.name(index)
                        if (NetworkHeaders.isSensitiveRequestHeader(name)) builder.removeHeader(name)
                    }
                    current = builder.build()
                    redirects++
                }
            }
        }
    }

    private fun parseRetryAfterMillis(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds -> return (seconds * 1000L).coerceAtLeast(0) }
        return runCatching {
            val target = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME)
            (target.toInstant().toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0)
        }.getOrNull()
    }
}

private sealed interface HopOutcome {
    data class Response(
        val code: Int,
        val headers: Headers,
        val body: ByteArray,
        val finalUrl: HttpUrl,
        val request: Request,
    ) : HopOutcome

    data class TransportFailure(val error: IOException, val request: Request) : HopOutcome

    data class ProtocolFailure(
        val failure: ApiResult.Failure,
        val request: Request,
        val uncertain: Boolean,
    ) : HopOutcome
}

private sealed interface CallOutcome {
    data class Response(val code: Int, val headers: Headers, val body: ByteArray) : CallOutcome
    data class Failure(val error: IOException) : CallOutcome
}

private suspend fun Call.awaitBytes(): CallOutcome = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resume(CallOutcome.Failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val body = response.body?.bytes() ?: ByteArray(0)
                    val headers = response.headers
                    val code = response.code
                    response.close()
                    if (continuation.isActive) continuation.resume(CallOutcome.Response(code, headers, body))
                } catch (error: IOException) {
                    response.close()
                    if (continuation.isActive) continuation.resume(CallOutcome.Failure(error))
                } catch (error: Throwable) {
                    response.close()
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        },
    )
}

class ApiClient(
    private val clients: HttpClients,
    val parser: ApiEnvelopeParser = ApiEnvelopeParser(),
    private val environment: NetworkEnvironment = clients.environment,
) {
    suspend fun getEnvelope(
        role: AccountRole,
        path: String,
        query: Map<String, String> = emptyMap(),
        queryKey: String = path,
        allowNullData: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): ApiResult<ApiEnvelope> {
        val url = buildUrl(environment.apiBaseUrl, path, query)
        val request = Request.Builder().url(url).get().apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        return executeEnvelope(role, request, readOnly = true, followRedirects = true, allowNullData)
    }

    /** Fetches raw bytes (for example protobuf danmaku segments) with the same session policy. */
    suspend fun getBytes(
        role: AccountRole,
        path: String,
        query: Map<String, String> = emptyMap(),
    ): ApiResult<ByteArray> {
        val url = buildUrl(environment.apiBaseUrl, path, query)
        val request = Request.Builder().url(url).get().build()
        return when (
            val result = clients.execute(
                client = clients.api,
                kind = RequestKind.Api,
                bareRequest = request,
                role = role,
                readOnly = true,
                followRedirects = true,
            )
        ) {
            is ExecuteResult.Failure -> result.failure
            is ExecuteResult.Ok -> {
                if (result.body.isEmpty()) {
                    val error = DomainError.ProtocolFailure(
                        message = "服务器返回空响应",
                        diagnosticId = "empty-response",
                    )
                    clients.logFailure(result.request, RequestKind.Api, result.status, error.diagnosticId)
                    ApiResult.Failure(
                        error = error,
                        layer = FailureLayer.EmptyResponse,
                        httpStatus = result.status,
                        diagnostic = "empty-response",
                    )
                } else {
                    ApiResult.Success(result.body, httpStatus = result.status)
                }
            }
        }
    }

    suspend fun postForm(
        role: AccountRole,
        path: String,
        form: Map<String, String> = emptyMap(),
        query: Map<String, String> = emptyMap(),
        queryKey: String = path,
        readOnly: Boolean = false,
        allowNullData: Boolean = true,
    ): ApiResult<ApiEnvelope> {
        val url = buildUrl(environment.apiBaseUrl, path, query)
        val body = FormBody.Builder().apply {
            form.forEach { (name, value) -> add(name, value) }
        }.build()
        val request = Request.Builder().url(url).post(body).build()
        return executeEnvelope(role, request, readOnly, followRedirects = readOnly, allowNullData)
    }

    suspend fun postJson(
        role: AccountRole,
        path: String,
        jsonBody: String,
        query: Map<String, String> = emptyMap(),
        queryKey: String = path,
        readOnly: Boolean = false,
        allowNullData: Boolean = true,
    ): ApiResult<ApiEnvelope> {
        val url = buildUrl(environment.apiBaseUrl, path, query)
        val body = jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        return executeEnvelope(role, request, readOnly, followRedirects = readOnly, allowNullData)
    }

    suspend fun <T> write(
        role: AccountRole,
        method: ApiHttpMethod,
        path: String,
        query: Map<String, String> = emptyMap(),
        form: Map<String, String>? = null,
        jsonBody: String? = null,
        allowNullData: Boolean = true,
        statusQuery: (suspend () -> WriteOutcome<T>)? = null,
        parse: (ApiEnvelope) -> ApiResult<T>,
    ): WriteOutcome<T> {
        val url = buildUrl(environment.apiBaseUrl, path, query)
        val body: RequestBody = when {
            jsonBody != null -> jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType())
            form != null -> FormBody.Builder().apply {
                form.forEach { (name, value) -> add(name, value) }
            }.build()
            else -> ByteArray(0).toRequestBody(null)
        }
        val request = Request.Builder().url(url).method(method.name, body).build()
        val result = clients.execute(
            client = clients.api,
            kind = RequestKind.Api,
            bareRequest = request,
            role = role,
            readOnly = false,
            followRedirects = false,
        )
        return when (result) {
            is ExecuteResult.Failure -> if (result.uncertain) {
                resolveUncertain(statusQuery, result.failure.error)
            } else {
                WriteOutcome.Rejected(result.failure.error, result.failure.layer)
            }
            is ExecuteResult.Ok -> {
                if (result.body.isEmpty()) {
                    val error = DomainError.ProtocolFailure(
                        message = "写请求返回空响应",
                        diagnosticId = "empty-write-response",
                    )
                    clients.logFailure(result.request, RequestKind.Api, result.status, error.diagnosticId)
                    resolveUncertain(statusQuery, error)
                } else {
                    when (val envelope = parser.parse(result.body.decodeToString(), allowNullData)) {
                        is ApiResult.Success -> when (val parsed = parse(envelope.value)) {
                            is ApiResult.Success -> WriteOutcome.Confirmed(parsed.value)
                            is ApiResult.Failure -> if (parsed.layer == FailureLayer.Business) {
                                WriteOutcome.Rejected(parsed.error, parsed.layer)
                            } else {
                                clients.logFailure(
                                    result.request,
                                    RequestKind.Api,
                                    result.status,
                                    parsed.diagnostic ?: parsed.error.diagnosticId,
                                )
                                resolveUncertain(statusQuery, parsed.error)
                            }
                        }
                        is ApiResult.Failure -> if (envelope.layer == FailureLayer.Business) {
                            clients.logFailure(
                                result.request,
                                RequestKind.Api,
                                result.status,
                                envelope.diagnostic ?: envelope.error.diagnosticId,
                            )
                            WriteOutcome.Rejected(envelope.error, envelope.layer)
                        } else {
                            clients.logFailure(
                                result.request,
                                RequestKind.Api,
                                result.status,
                                envelope.diagnostic ?: envelope.error.diagnosticId,
                            )
                            resolveUncertain(statusQuery, envelope.error)
                        }
                    }
                }
            }
        }
    }

    private suspend fun executeEnvelope(
        role: AccountRole,
        request: Request,
        readOnly: Boolean,
        followRedirects: Boolean,
        allowNullData: Boolean,
    ): ApiResult<ApiEnvelope> {
        val result = clients.execute(
            client = clients.api,
            kind = RequestKind.Api,
            bareRequest = request,
            role = role,
            readOnly = readOnly,
            followRedirects = followRedirects,
        )
        return when (result) {
            is ExecuteResult.Failure -> result.failure
            is ExecuteResult.Ok -> parseResponse(result, allowNullData)
        }
    }

    private fun parseResponse(result: ExecuteResult.Ok, allowNullData: Boolean): ApiResult<ApiEnvelope> {
        if (result.body.isEmpty()) {
            val error = DomainError.ProtocolFailure(
                message = "服务器返回空响应",
                diagnosticId = "empty-response",
            )
            clients.logFailure(result.request, RequestKind.Api, result.status, error.diagnosticId)
            return ApiResult.Failure(
                error = error,
                layer = FailureLayer.EmptyResponse,
                httpStatus = result.status,
                diagnostic = "empty-response",
            )
        }
        return when (val parsed = parser.parse(result.body.decodeToString(), allowNullData)) {
            is ApiResult.Success -> {
                val headers = result.headers.toMultimap()
                    .mapKeys { it.key.lowercase() }
                parsed.copy(
                    value = parsed.value.copy(responseHeaders = headers),
                    httpStatus = result.status,
                )
            }
            is ApiResult.Failure -> {
                clients.logFailure(
                    result.request,
                    RequestKind.Api,
                    result.status,
                    parsed.diagnostic ?: parsed.error.diagnosticId,
                )
                parsed.copy(httpStatus = result.status)
            }
        }
    }

    private suspend fun <T> resolveUncertain(
        statusQuery: (suspend () -> WriteOutcome<T>)?,
        error: DomainError,
    ): WriteOutcome<T> {
        if (statusQuery != null) {
            val checked = try {
                statusQuery()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (checked != null) return checked
        }
        return WriteOutcome.Uncertain(error, error.diagnosticId ?: "uncertain")
    }

    private fun buildUrl(base: HttpUrl, path: String, query: Map<String, String>): HttpUrl {
        val url = if (path.startsWith("http://") || path.startsWith("https://")) {
            path.toHttpUrl()
        } else {
            base.resolve(path) ?: error("cannot resolve path: $path")
        }
        if (query.isEmpty()) return url
        return url.newBuilder().apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
    }
}
