package dev.biliglass.data.offline

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

fun interface DiskSpaceChecker {
    fun usableBytes(directory: File): Long

    companion object {
        val Default = DiskSpaceChecker { directory ->
            val probe = if (directory.exists()) directory else directory.parentFile ?: directory
            runCatching { probe.usableSpace }.getOrDefault(Long.MAX_VALUE)
        }
    }
}

data class RangeDownloadRequest(
    val urls: List<String>,
    val destination: File,
    val headers: Map<String, String> = emptyMap(),
    val expectedBytes: Long = 0L,
    val existingEtag: String? = null,
    val reserveBytes: Long = 0L,
    val diskSpaceChecker: DiskSpaceChecker = DiskSpaceChecker.Default,
)

enum class RangeFailureReason {
    Network,
    Http,
    RemoteRejected,
    NotFound,
    DiskFull,
    SizeMismatch,
    Integrity,
    Cancelled,
    InvalidRequest,
}

data class RangeDownloadResult(
    val bytesWritten: Long,
    val totalBytes: Long,
    val sha256: String,
    val etag: String? = null,
    val restarted: Boolean = false,
)

sealed interface RangeDownloadOutcome {
    data class Completed(val result: RangeDownloadResult) : RangeDownloadOutcome
    data class Failure(
        val reason: RangeFailureReason,
        val message: String,
        val httpStatus: Int? = null,
        val retryable: Boolean = false,
    ) : RangeDownloadOutcome
}

/** Resumable HTTP downloader with Range/If-Range and strict Content-Range validation. */
class HttpRangeDownloader(
    private val clientProvider: () -> OkHttpClient,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(
        client: OkHttpClient,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this({ client }, dispatcher)

    suspend fun download(
        request: RangeDownloadRequest,
        onEtag: (String) -> Unit = {},
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): RangeDownloadOutcome {
        val urls = request.urls.map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()
        if (urls.isEmpty()) {
            return RangeDownloadOutcome.Failure(
                reason = RangeFailureReason.InvalidRequest,
                message = "没有可下载的地址",
            )
        }
        var lastFailure: RangeDownloadOutcome.Failure? = null
        for (url in urls) {
            when (val outcome = attempt(url, request, onProgress, onEtag, forceZero = false, restarted = false)) {
                is RangeDownloadOutcome.Completed -> return outcome
                is RangeDownloadOutcome.Failure -> {
                    lastFailure = outcome
                    if (!outcome.retryable) return outcome
                }
            }
        }
        return lastFailure ?: RangeDownloadOutcome.Failure(
            reason = RangeFailureReason.Network,
            message = "下载失败",
            retryable = true,
        )
    }

    private suspend fun attempt(
        url: String,
        request: RangeDownloadRequest,
        onProgress: (Long, Long) -> Unit,
        onEtag: (String) -> Unit,
        forceZero: Boolean,
        restarted: Boolean,
    ): RangeDownloadOutcome = withContext(dispatcher) {
        currentCoroutineContext().ensureActive()
        val destination = request.destination
        val parent = destination.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return@withContext RangeDownloadOutcome.Failure(
                reason = RangeFailureReason.DiskFull,
                message = "无法创建下载目录",
            )
        }
        val existingSize = if (!forceZero && destination.isFile) destination.length() else 0L
        val remaining = request.expectedBytes.takeIf { it > existingSize && it > 0L }?.minus(existingSize)
        val usable = request.diskSpaceChecker.usableBytes(parent ?: destination)
        val required = (remaining ?: 1L) + request.reserveBytes
        if (usable in 0 until required) {
            return@withContext RangeDownloadOutcome.Failure(
                reason = RangeFailureReason.DiskFull,
                message = "存储空间不足",
            )
        }

        val builder = Request.Builder().url(url).get()
        for ((name, value) in request.headers) {
            if (!name.equals("Range", ignoreCase = true) && !name.equals("If-Range", ignoreCase = true)) {
                runCatching { builder.header(name, value) }
            }
        }
        if (existingSize > 0L) {
            builder.header("Range", "bytes=$existingSize-")
            request.existingEtag?.takeIf { it.isNotBlank() }?.let { builder.header("If-Range", it) }
        }
        val call = clientProvider().newCall(builder.build())
        val job = currentCoroutineContext()[Job]
        val cancellation = job?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
        try {
            val response = try {
                call.execute()
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                return@withContext RangeDownloadOutcome.Failure(
                    reason = if (isNoSpace(error)) RangeFailureReason.DiskFull else RangeFailureReason.Network,
                    message = if (isNoSpace(error)) "存储空间不足" else "网络下载失败",
                    retryable = !isNoSpace(error),
                )
            }
            response.use { result ->
                val code = result.code
                if (code == 200 || code == 206 || code == 416) {
                    result.header("ETag")?.trim()?.takeIf { it.isNotEmpty() }?.let(onEtag)
                }
                if (code == 401 || code == 403 || code == 410) {
                    return@use RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.RemoteRejected,
                        message = "下载地址被拒绝 ($code)",
                        httpStatus = code,
                        retryable = true,
                    )
                }
                if (code == 404) {
                    return@use RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.NotFound,
                        message = "下载内容不存在",
                        httpStatus = code,
                        retryable = true,
                    )
                }
                if (code == 416) {
                    val total = parseContentRangeTotal(result.header("Content-Range"))
                    if (existingSize > 0L && total != null && total == existingSize) {
                        val validation = validateComplete(destination, request.expectedBytes)
                        if (validation != null) return@use validation
                        return@use RangeDownloadOutcome.Completed(
                            RangeDownloadResult(
                                bytesWritten = existingSize,
                                totalBytes = total,
                                sha256 = destination.sha256Hex(),
                                etag = result.header("ETag") ?: request.existingEtag,
                                restarted = restarted,
                            ),
                        )
                    }
                    if (!forceZero) {
                        destination.delete()
                        return@use attempt(url, request, onProgress, onEtag, forceZero = true, restarted = true)
                    }
                    return@use RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.Integrity,
                        message = "服务器拒绝恢复请求 (416)",
                        httpStatus = code,
                    )
                }
                if (code != 200 && code != 206) {
                    return@use RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.Http,
                        message = "下载失败 (HTTP $code)",
                        httpStatus = code,
                        retryable = code == 408 || code == 429 || code in 500..599,
                    )
                }
                val body = result.body ?: return@use RangeDownloadOutcome.Failure(
                    reason = RangeFailureReason.Integrity,
                    message = "下载响应为空",
                    httpStatus = code,
                )
                var append = existingSize > 0L
                var totalBytes: Long = -1L
                if (code == 206) {
                    val range = parseContentRange(result.header("Content-Range"))
                        ?: return@use RangeDownloadOutcome.Failure(
                            reason = RangeFailureReason.Integrity,
                            message = "206 响应缺少有效 Content-Range",
                            httpStatus = code,
                        )
                    if (range.start != existingSize) {
                        if (!forceZero) {
                            destination.delete()
                            return@use attempt(url, request, onProgress, onEtag, forceZero = true, restarted = true)
                        }
                        return@use RangeDownloadOutcome.Failure(
                            reason = RangeFailureReason.Integrity,
                            message = "Content-Range 起点与本地文件不一致",
                            httpStatus = code,
                        )
                    }
                    totalBytes = range.total
                    if (request.expectedBytes > 0L && totalBytes > 0L && totalBytes != request.expectedBytes) {
                        return@use RangeDownloadOutcome.Failure(
                            reason = RangeFailureReason.SizeMismatch,
                            message = "服务器总长度与预期不一致",
                            httpStatus = code,
                        )
                    }
                } else {
                    append = false
                    totalBytes = result.header("Content-Length")?.toLongOrNull()
                        ?.takeIf { it >= 0L }
                        ?: request.expectedBytes.takeIf { it > 0L }
                        ?: -1L
                }

                var written = if (append) existingSize else 0L
                val initialTotal = totalBytes
                if (initialTotal > 0L) {
                    val remainingBytes = (initialTotal - written).coerceAtLeast(1L)
                    val usableForBody = request.diskSpaceChecker.usableBytes(parent ?: destination)
                    val requiredForBody = remainingBytes + request.reserveBytes
                    if (usableForBody in 0 until requiredForBody) {
                        return@use RangeDownloadOutcome.Failure(
                            reason = RangeFailureReason.DiskFull,
                            message = "存储空间不足",
                            httpStatus = code,
                        )
                    }
                }
                onProgress(written, if (initialTotal > 0L) initialTotal else request.expectedBytes)
                try {
                    FileOutputStream(destination, append).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                written += read
                                onProgress(written, if (initialTotal > 0L) initialTotal else request.expectedBytes)
                            }
                            output.flush()
                        }
                    }
                } catch (error: IOException) {
                    currentCoroutineContext().ensureActive()
                    return@use RangeDownloadOutcome.Failure(
                        reason = if (isNoSpace(error)) RangeFailureReason.DiskFull else RangeFailureReason.Network,
                        message = if (isNoSpace(error)) "存储空间不足" else "下载中断",
                        retryable = !isNoSpace(error),
                    )
                }
                if (request.expectedBytes > 0L && written != request.expectedBytes) {
                    return@use RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.SizeMismatch,
                        message = "下载长度不一致：$written / ${request.expectedBytes}",
                        httpStatus = code,
                    )
                }
                if (totalBytes > 0L && written != totalBytes) {
                    return@use RangeDownloadOutcome.Failure(
                        reason = RangeFailureReason.SizeMismatch,
                        message = "文件长度与 Content-Range 不一致",
                        httpStatus = code,
                    )
                }
                val finalTotal = if (totalBytes > 0L) totalBytes else written
                RangeDownloadOutcome.Completed(
                    RangeDownloadResult(
                        bytesWritten = written,
                        totalBytes = finalTotal,
                        sha256 = destination.sha256Hex(),
                        etag = result.header("ETag") ?: request.existingEtag,
                        restarted = restarted || (code == 200 && existingSize > 0L),
                    ),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            RangeDownloadOutcome.Failure(
                reason = if (isNoSpace(error)) RangeFailureReason.DiskFull else RangeFailureReason.Network,
                message = if (isNoSpace(error)) "存储空间不足" else "下载中断",
                retryable = !isNoSpace(error),
            )
        } finally {
            cancellation?.dispose()
        }
    }

    private fun validateComplete(destination: File, expectedBytes: Long): RangeDownloadOutcome.Failure? {
        if (!destination.isFile) {
            return RangeDownloadOutcome.Failure(RangeFailureReason.Integrity, "已下载文件不存在")
        }
        if (expectedBytes > 0L && destination.length() != expectedBytes) {
            return RangeDownloadOutcome.Failure(RangeFailureReason.SizeMismatch, "已下载文件长度不一致")
        }
        return null
    }

    private data class ContentRange(
        val start: Long,
        val end: Long,
        val total: Long,
    )

    private fun parseContentRange(raw: String?): ContentRange? {
        val match = CONTENT_RANGE.matchEntire(raw?.trim().orEmpty()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
            ?: if (match.groupValues[3] == "*") -1L else return null
        if (start < 0L || end < start || (total >= 0L && end >= total)) return null
        return ContentRange(start, end, total)
    }

    private fun parseContentRangeTotal(raw: String?): Long? {
        val match = UNSATISFIED_RANGE.matchEntire(raw?.trim().orEmpty()) ?: return null
        return match.groupValues[1].takeIf { it != "*" }?.toLongOrNull()
    }

    private fun isNoSpace(error: IOException): Boolean {
        val message = error.message?.lowercase().orEmpty()
        return message.contains("no space left", ignoreCase = true) ||
            message.contains("enospc", ignoreCase = true) ||
            message.contains("disk full", ignoreCase = true)
    }

    private companion object {
        val CONTENT_RANGE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
        val UNSATISFIED_RANGE = Regex("bytes\\s+\\*/(\\d+|\\*)", RegexOption.IGNORE_CASE)
    }
}
