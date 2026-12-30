package dev.biliglass.data.archive

import dev.biliglass.data.session.CredentialCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume

@Serializable
data class WebDavConfig(
    val baseUrl: String = "",
    val remotePath: String = "BiliGlass/settings.zip",
    val username: String = "",
    val password: String = "",
    val lastEtag: String? = null,
    val lastUploadHash: String? = null,
) {
    override fun toString(): String =
        "WebDavConfig(baseUrl=$baseUrl, remotePath=$remotePath, username=$username, " +
            "password=${if (password.isEmpty()) "empty" else "[REDACTED]"})"
}

/** Encrypted-at-rest WebDAV configuration; credentials never touch plaintext disk. */
class WebDavConfigStore(
    private val file: File,
    private val cipher: CredentialCipher,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun load(): WebDavConfig? = withContext(ioDispatcher) {
        if (!file.exists()) return@withContext null
        val plaintext = runCatching { cipher.decrypt(file.readBytes()) }.getOrNull() ?: return@withContext null
        runCatching { json.decodeFromString<WebDavConfig>(plaintext.decodeToString()) }.getOrNull()
    }

    suspend fun save(config: WebDavConfig) = withContext(ioDispatcher) {
        file.parentFile?.mkdirs()
        val encrypted = cipher.encrypt(json.encodeToString(config).encodeToByteArray())
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeBytes(encrypted)
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                throw IOException("无法保存 WebDAV 配置")
            }
        }
    }

    suspend fun clear() = withContext(ioDispatcher) { file.delete() }
}

data class WebDavResource(
    val href: String,
    val isCollection: Boolean = false,
    val contentLength: Long? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val lastModifiedEpochMs: Long? = null,
)

data class WebDavDownload(
    val bytes: ByteArray,
    val resource: WebDavResource,
) {
    val sha256: String get() = sha256Hex(bytes)
}

sealed interface WebDavResult<out T> {
    data class Success<T>(val value: T) : WebDavResult<T>
    data class Conflict(
        val remote: WebDavResource?,
        val message: String = "远端文件已更新，需要确认覆盖",
    ) : WebDavResult<Nothing>
    data class NotFound(val message: String = "远端文件不存在") : WebDavResult<Nothing>
    data class Unauthorized(val message: String = "WebDAV 认证失败，请检查用户名或密码") : WebDavResult<Nothing>
    data class Failure(
        val message: String,
        val status: Int? = null,
        val uncertain: Boolean = false,
    ) : WebDavResult<Nothing>
}

/**
 * Minimal WebDAV client over OkHttp. Basic Auth is sent only to the configured origin, redirects
 * are disabled to avoid credential leakage, and writes are never replayed automatically.
 */
class WebDavClient(
    private val config: WebDavConfig,
    private val client: OkHttpClient = defaultHttpClient(),
) {
    private val baseUrl: HttpUrl? = config.baseUrl.trim().takeIf { it.isNotEmpty() }?.toHttpUrlOrNull()

    fun validateConfig(): String? {
        val parsed = baseUrl ?: return "WebDAV 地址无效，只支持 http/https"
        if (parsed.scheme != "http" && parsed.scheme != "https") return "WebDAV 地址只支持 http/https"
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return "请不要在 URL 中直接填写用户名或密码"
        if (parsed.query != null || parsed.fragment != null) return "WebDAV 地址不能包含查询参数或片段"
        return null
    }

    suspend fun testConnection(): WebDavResult<Unit> {
        validateConfig()?.let { return WebDavResult.Failure(it) }
        return when (val result = propfindResource(remotePath = null, depth = 0)) {
            is WebDavResult.Success -> WebDavResult.Success(Unit)
            is WebDavResult.Conflict -> WebDavResult.Success(Unit)
            is WebDavResult.NotFound -> WebDavResult.Failure("WebDAV 根目录不存在", status = 404)
            is WebDavResult.Unauthorized -> result
            is WebDavResult.Failure -> result
        }
    }

    suspend fun propfind(remotePath: String? = config.remotePath, depth: Int = 0): WebDavResult<WebDavResource?> =
        propfindResource(remotePath, depth).let { result ->
            when (result) {
                is WebDavResult.Success -> WebDavResult.Success(result.value)
                else -> result
            }
        }

    suspend fun propfindList(remotePath: String? = config.remotePath, depth: Int = 1): WebDavResult<List<WebDavResource>> {
        val url = resolve(remotePath) ?: return WebDavResult.Failure("WebDAV 地址或远端路径无效")
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = authBuilder(url)
            .method("PROPFIND", body)
            .header("Depth", depth.coerceIn(0, 1).toString())
            .build()
        return when (val response = execute(request, maxBytes = 4L * 1024L * 1024L)) {
            is WebDavHttp.Failure -> mapNetworkFailure(response.error, response.uncertain, response.timeout)
            is WebDavHttp.Response -> when (response.code) {
                207, 200 -> parseMultiStatus(response.body.decodeToString(), response.code)
                404, 410 -> WebDavResult.NotFound()
                401, 403 -> WebDavResult.Unauthorized()
                else -> WebDavResult.Failure("WebDAV 列目录失败（HTTP ${response.code}）", response.code)
            }
        }
    }

    private suspend fun propfindResource(remotePath: String?, depth: Int): WebDavResult<WebDavResource?> {
        validateConfig()?.let { return WebDavResult.Failure(it) }
        val url = resolve(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val body = PROPFIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType())
        val request = authBuilder(url)
            .method("PROPFIND", body)
            .header("Depth", depth.coerceIn(0, 1).toString())
            .build()
        return when (val response = execute(request, maxBytes = 4L * 1024L * 1024L)) {
            is WebDavHttp.Failure -> mapNetworkFailure(response.error, response.uncertain, response.timeout)
            is WebDavHttp.Response -> when (response.code) {
                207, 200 -> when (val parsed = parseMultiStatus(response.body.decodeToString(), response.code)) {
                    is WebDavResult.Success -> WebDavResult.Success(parsed.value.firstOrNull())
                    is WebDavResult.Conflict -> parsed
                    is WebDavResult.NotFound -> parsed
                    is WebDavResult.Unauthorized -> parsed
                    is WebDavResult.Failure -> parsed
                }
                404, 410 -> WebDavResult.NotFound()
                401, 403 -> WebDavResult.Unauthorized()
                else -> WebDavResult.Failure("WebDAV 查询失败（HTTP ${response.code}）", response.code)
            }
        }
    }

    suspend fun mkcol(remotePath: String? = null): WebDavResult<Unit> {
        validateConfig()?.let { return WebDavResult.Failure(it) }
        val url = resolve(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val request = authBuilder(url).method("MKCOL", ByteArray(0).toRequestBody(null)).build()
        return when (val response = execute(request, maxBytes = 64L * 1024L)) {
            is WebDavHttp.Failure -> mapNetworkFailure(response.error, response.uncertain, response.timeout)
            is WebDavHttp.Response -> when (response.code) {
                200, 201, 204, 405 -> WebDavResult.Success(Unit)
                401, 403 -> WebDavResult.Unauthorized()
                else -> WebDavResult.Failure("创建 WebDAV 目录失败（HTTP ${response.code}）", response.code)
            }
        }
    }

    suspend fun ensureParentCollections(remotePath: String = config.remotePath): WebDavResult<Unit> {
        val normalized = normalizeRelativePath(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.size <= 1) return WebDavResult.Success(Unit)
        var current = ""
        for (segment in segments.dropLast(1)) {
            current = if (current.isEmpty()) segment else "$current/$segment"
            when (val result = mkcol(current)) {
                is WebDavResult.Success -> Unit
                is WebDavResult.Failure -> return result
                is WebDavResult.Unauthorized -> return result
                else -> return WebDavResult.Failure("创建 WebDAV 目录失败")
            }
        }
        return WebDavResult.Success(Unit)
    }

    suspend fun upload(
        bytes: ByteArray,
        remotePath: String = config.remotePath,
        contentType: String = "application/zip",
        overwrite: Boolean = false,
        expectedEtag: String? = null,
        expectedLastModified: String? = null,
        maxBytes: Long = SETTINGS_ARCHIVE_MAX_TOTAL_BYTES + 1024L * 1024L,
    ): WebDavResult<WebDavResource> {
        validateConfig()?.let { return WebDavResult.Failure(it) }
        if (bytes.isEmpty()) return WebDavResult.Failure("上传内容为空")
        if (bytes.size.toLong() > maxBytes) return WebDavResult.Failure("上传文件超过大小上限")
        if (normalizeRelativePath(remotePath) == null) return WebDavResult.Failure("WebDAV 远端路径无效")
        when (val parents = ensureParentCollections(remotePath)) {
            is WebDavResult.Success -> Unit
            is WebDavResult.Failure -> return parents
            is WebDavResult.Unauthorized -> return parents
            else -> return WebDavResult.Failure("准备 WebDAV 目录失败")
        }
        val url = resolve(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val existing = when (val found = propfindResource(remotePath, 0)) {
            is WebDavResult.Success -> found.value
            is WebDavResult.NotFound -> null
            is WebDavResult.Failure -> return found
            is WebDavResult.Unauthorized -> return found
            is WebDavResult.Conflict -> found.remote
        }
        if (existing != null && !overwrite) {
            return WebDavResult.Conflict(existing)
        }
        if (existing != null && (expectedEtag != null || expectedLastModified != null)) {
            val etagUnchanged = expectedEtag == null || existing.etag == expectedEtag
            val modifiedUnchanged = expectedLastModified == null || existing.lastModified == expectedLastModified
            if (!etagUnchanged || !modifiedUnchanged) {
                return WebDavResult.Conflict(existing, "上传期间远端文件已变化，请重新确认覆盖")
            }
        }
        val normalizedPath = normalizeRelativePath(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val tempPath = buildTempPath(normalizedPath)
        val tempUrl = resolve(tempPath) ?: return WebDavResult.Failure("WebDAV 临时路径无效")
        val putTemp = authBuilder(tempUrl)
            .put(bytes.toRequestBody(contentType.toMediaType()))
            .header("If-None-Match", "*")
            .build()
        when (val putResponse = execute(putTemp, maxBytes = 64L * 1024L)) {
            is WebDavHttp.Failure -> return mapNetworkFailure(putResponse.error, putResponse.uncertain, putResponse.timeout)
            is WebDavHttp.Response -> if (putResponse.code !in 200..299) {
                cleanupTemp(tempPath)
                return when (putResponse.code) {
                    401, 403 -> WebDavResult.Unauthorized()
                    else -> WebDavResult.Failure("上传临时文件到 WebDAV 失败（HTTP ${putResponse.code}）", putResponse.code)
                }
            }
        }
        val moveBuilder = authBuilder(tempUrl)
            .method(
                "MOVE",
                null,
            )
            .header("Destination", url.toString())
            .header("Overwrite", if (existing != null && overwrite) "T" else "F")
        if (existing != null) {
            // Conditional MOVE checks must target Destination, not the temporary source URL.
            existing.etag?.takeIf { it.isNotBlank() }?.let { etag ->
                val quoted = if (etag.startsWith("\"")) etag else "\"$etag\""
                moveBuilder.header("If", "<$url> ([$quoted])")
            }
        }
        val moved = execute(moveBuilder.build(), maxBytes = 64L * 1024L)
        return when (moved) {
            is WebDavHttp.Failure -> {
                cleanupTemp(tempPath)
                mapNetworkFailure(moved.error, moved.uncertain, moved.timeout)
            }
            is WebDavHttp.Response -> when (moved.code) {
                200, 201, 204 -> WebDavResult.Success(
                    resolveUploadedResource(
                        remotePath = normalizedPath,
                        url = url,
                        headerEtag = moved.header("ETag"),
                        headerLastModified = moved.header("Last-Modified"),
                        existing = existing,
                        size = bytes.size.toLong(),
                    ),
                )
                412 -> {
                    cleanupTemp(tempPath)
                    WebDavResult.Conflict(existing ?: WebDavResource(href = url.encodedPath))
                }
                401, 403 -> {
                    cleanupTemp(tempPath)
                    WebDavResult.Unauthorized()
                }
                405, 501 -> {
                    cleanupTemp(tempPath)
                    uploadDirect(url, existing, bytes, contentType, overwrite, normalizedPath)
                }
                else -> {
                    cleanupTemp(tempPath)
                    WebDavResult.Failure("提交 WebDAV 文件失败（HTTP ${moved.code}）", moved.code)
                }
            }
        }
    }

    private suspend fun uploadDirect(
        url: HttpUrl,
        existing: WebDavResource?,
        bytes: ByteArray,
        contentType: String,
        overwrite: Boolean,
        remotePath: String,
    ): WebDavResult<WebDavResource> {
        val builder = authBuilder(url).put(bytes.toRequestBody(contentType.toMediaType()))
        if (existing == null || !overwrite) {
            builder.header("If-None-Match", "*")
        } else {
            existing.etag?.takeIf { it.isNotBlank() }?.let { builder.header("If-Match", it) }
                ?: existing.lastModified?.takeIf { it.isNotBlank() }?.let { builder.header("If-Unmodified-Since", it) }
        }
        return when (val response = execute(builder.build(), maxBytes = 64L * 1024L)) {
            is WebDavHttp.Failure -> mapNetworkFailure(response.error, response.uncertain, response.timeout)
            is WebDavHttp.Response -> when (response.code) {
                200, 201, 204 -> WebDavResult.Success(
                    resolveUploadedResource(
                        remotePath = remotePath,
                        url = url,
                        headerEtag = response.header("ETag"),
                        headerLastModified = response.header("Last-Modified"),
                        existing = existing,
                        size = bytes.size.toLong(),
                    ),
                )
                412 -> WebDavResult.Conflict(existing ?: WebDavResource(href = url.encodedPath))
                401, 403 -> WebDavResult.Unauthorized()
                else -> WebDavResult.Failure("上传到 WebDAV 失败（HTTP ${response.code}）", response.code)
            }
        }
    }

    private suspend fun cleanupTemp(tempPath: String) {
        val url = resolve(tempPath) ?: return
        runCatching { execute(authBuilder(url).delete().build(), maxBytes = 64L * 1024L) }
    }

    /** Some servers omit ETag on MOVE/PUT; read the new metadata once so later conflict checks work. */
    private suspend fun resolveUploadedResource(
        remotePath: String,
        url: HttpUrl,
        headerEtag: String?,
        headerLastModified: String?,
        existing: WebDavResource?,
        size: Long,
    ): WebDavResource {
        if (!headerEtag.isNullOrBlank()) {
            return WebDavResource(
                href = url.encodedPath,
                etag = headerEtag,
                lastModified = headerLastModified ?: existing?.lastModified,
                lastModifiedEpochMs = parseHttpDate(headerLastModified ?: existing?.lastModified),
                contentLength = size,
            )
        }
        val fresh = when (val probed = propfindResource(remotePath.ifBlank { null }, 0)) {
            is WebDavResult.Success -> probed.value
            else -> null
        }
        val lastModified = headerLastModified ?: fresh?.lastModified ?: existing?.lastModified
        return WebDavResource(
            href = url.encodedPath,
            isCollection = false,
            contentLength = size,
            etag = fresh?.etag,
            lastModified = lastModified,
            lastModifiedEpochMs = fresh?.lastModifiedEpochMs ?: parseHttpDate(lastModified),
        )
    }

    private fun buildTempPath(normalizedPath: String): String {
        val directory = normalizedPath.substringBeforeLast('/', "")
        val name = normalizedPath.substringAfterLast('/')
        val tempName = ".$name.${System.nanoTime()}.upload.tmp"
        return if (directory.isEmpty()) tempName else "$directory/$tempName"
    }

    suspend fun download(
        remotePath: String = config.remotePath,
        maxBytes: Long = SETTINGS_ARCHIVE_MAX_TOTAL_BYTES + 1024L * 1024L,
    ): WebDavResult<WebDavDownload> {
        validateConfig()?.let { return WebDavResult.Failure(it) }
        val url = resolve(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val request = authBuilder(url).get().build()
        return when (val response = execute(request, maxBytes = maxBytes)) {
            is WebDavHttp.Failure -> mapNetworkFailure(response.error, response.uncertain, response.timeout)
            is WebDavHttp.Response -> when (response.code) {
                200 -> {
                    if (response.truncated) {
                        WebDavResult.Failure("远端文件超过下载大小上限")
                    } else {
                        WebDavResult.Success(
                            WebDavDownload(
                                bytes = response.body,
                                resource = WebDavResource(
                                    href = url.encodedPath,
                                    contentLength = response.body.size.toLong(),
                                    etag = response.header("ETag"),
                                    lastModified = response.header("Last-Modified"),
                                    lastModifiedEpochMs = parseHttpDate(response.header("Last-Modified")),
                                ),
                            ),
                        )
                    }
                }
                404, 410 -> WebDavResult.NotFound()
                401, 403 -> WebDavResult.Unauthorized()
                else -> WebDavResult.Failure("从 WebDAV 下载失败（HTTP ${response.code}）", response.code)
            }
        }
    }

    suspend fun delete(remotePath: String = config.remotePath): WebDavResult<Unit> {
        validateConfig()?.let { return WebDavResult.Failure(it) }
        val url = resolve(remotePath) ?: return WebDavResult.Failure("WebDAV 远端路径无效")
        val request = authBuilder(url).delete().build()
        return when (val response = execute(request, maxBytes = 64L * 1024L)) {
            is WebDavHttp.Failure -> mapNetworkFailure(response.error, response.uncertain, response.timeout)
            is WebDavHttp.Response -> when (response.code) {
                200, 204 -> WebDavResult.Success(Unit)
                404, 410 -> WebDavResult.NotFound()
                401, 403 -> WebDavResult.Unauthorized()
                else -> WebDavResult.Failure("删除 WebDAV 文件失败（HTTP ${response.code}）", response.code)
            }
        }
    }

    private fun authBuilder(url: HttpUrl): Request.Builder {
        val builder = Request.Builder().url(url).header("User-Agent", "BiliGlass-WebDAV/1.0")
        if (config.username.isNotBlank() || config.password.isNotEmpty()) {
            builder.header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
        }
        return builder
    }

    private fun resolve(remotePath: String?): HttpUrl? {
        val base = baseUrl ?: return null
        if (remotePath == null || remotePath.isBlank()) return base
        val normalized = normalizeRelativePath(remotePath) ?: return null
        val builder = base.newBuilder().encodedPath(base.encodedPath.trimEnd('/').ifEmpty { "/" })
        normalized.split('/').filter { it.isNotEmpty() }.forEach { segment ->
            builder.addPathSegment(segment)
        }
        return builder.build()
    }

    private fun normalizeRelativePath(path: String): String? {
        val cleaned = path.trim().replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty()) return ""
        val segments = cleaned.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return segments.joinToString("/")
    }

    private fun parseMultiStatus(xml: String, statusCode: Int): WebDavResult<List<WebDavResource>> {
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                isExpandEntityReferences = false
            }
            val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            val responseNodes = document.getElementsByTagNameNS("*", "response")
            val resources = mutableListOf<WebDavResource>()
            for (index in 0 until responseNodes.length) {
                val response = responseNodes.item(index) as? Element ?: continue
                val href = response.firstChildElement("href")?.textContent?.trim().orEmpty()
                val prop = firstDescendant(response, "prop")
                val etag = prop?.firstChildElement("getetag")?.textContent?.trim()?.takeIf { it.isNotEmpty() }
                val lastModified = prop?.firstChildElement("getlastmodified")?.textContent?.trim()?.takeIf { it.isNotEmpty() }
                val length = prop?.firstChildElement("getcontentlength")?.textContent?.trim()?.toLongOrNull()
                val resourceType = prop?.firstChildElement("resourcetype")
                val isCollection = resourceType?.firstChildElement("collection") != null
                resources += WebDavResource(
                    href = href,
                    isCollection = isCollection,
                    contentLength = length,
                    etag = etag,
                    lastModified = lastModified,
                    lastModifiedEpochMs = parseHttpDate(lastModified),
                )
            }
            if (resources.isEmpty() && statusCode == 200) {
                WebDavResult.Success(listOf(WebDavResource(href = "")))
            } else {
                WebDavResult.Success(resources)
            }
        } catch (_: Exception) {
            WebDavResult.Failure("WebDAV 返回的 XML 格式无效")
        }
    }

    private fun Element.firstChildElement(localName: String): Element? {
        val nodes = getElementsByTagNameNS("*", localName)
        return if (nodes.length > 0) nodes.item(0) as? Element else null
    }

    private fun firstDescendant(parent: Element, localName: String): Element? {
        val nodes = parent.getElementsByTagNameNS("*", localName)
        return if (nodes.length > 0) nodes.item(0) as? Element else null
    }

    private suspend fun execute(request: Request, maxBytes: Long): WebDavHttp {
        val call = client.newCall(request)
        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { runCatching { call.cancel() } }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resume(
                                WebDavHttp.Failure(e, uncertain = request.method !in setOf("GET", "PROPFIND"), timeout = false),
                            )
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            try {
                                val body = response.body?.byteStream()
                                val out = java.io.ByteArrayOutputStream()
                                var total = 0L
                                var truncated = false
                                if (body != null) {
                                    val buffer = ByteArray(16 * 1024)
                                    while (true) {
                                        val read = body.read(buffer)
                                        if (read < 0) break
                                        total += read
                                        if (total > maxBytes) {
                                            truncated = true
                                            break
                                        }
                                        out.write(buffer, 0, read)
                                    }
                                }
                                val headers = response.headers.toMultimap()
                                    .mapKeys { it.key.lowercase() }
                                    .mapValues { it.value.firstOrNull().orEmpty() }
                                if (continuation.isActive) {
                                    continuation.resume(
                                        WebDavHttp.Response(response.code, headers, out.toByteArray(), truncated),
                                    )
                                }
                            } catch (error: IOException) {
                                if (continuation.isActive) {
                                    continuation.resume(
                                        WebDavHttp.Failure(error, uncertain = request.method !in setOf("GET", "PROPFIND"), timeout = false),
                                    )
                                }
                            }
                        }
                    }
                })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            WebDavHttp.Failure(
                error as? IOException ?: IOException(error.message ?: "WebDAV request failed"),
                uncertain = false,
                timeout = false,
            )
        }
    }

    private fun mapNetworkFailure(error: Throwable, uncertain: Boolean, timeout: Boolean): WebDavResult.Failure {
        val message = when (error) {
            is java.net.SocketTimeoutException -> "WebDAV 连接超时"
            is java.net.UnknownHostException, is java.net.ConnectException -> "无法连接 WebDAV 服务器"
            is javax.net.ssl.SSLException -> "WebDAV TLS 校验失败"
            else -> if (timeout) "WebDAV 请求超时" else "WebDAV 网络请求失败"
        }
        return WebDavResult.Failure(message, uncertain = uncertain)
    }

    private sealed interface WebDavHttp {
        data class Response(
            val code: Int,
            val headers: Map<String, String>,
            val body: ByteArray,
            val truncated: Boolean,
        ) : WebDavHttp {
            fun header(name: String): String? = headers[name.lowercase()]
        }

        data class Failure(val error: Throwable, val uncertain: Boolean, val timeout: Boolean) : WebDavHttp
    }

    companion object {
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:resourcetype/>
    <D:getcontentlength/>
    <D:getetag/>
    <D:getlastmodified/>
  </D:prop>
</D:propfind>"""

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    }
}

private fun parseHttpDate(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return runCatching {
        ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrNull()
}
