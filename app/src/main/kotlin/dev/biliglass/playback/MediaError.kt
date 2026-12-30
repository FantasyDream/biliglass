package dev.biliglass.playback

/**
 * Unified media error model. Retryability is explicit: an expired signed URL is never disguised
 * as a retryable network failure, and unsupported codecs/fields are never retried blindly.
 */
sealed interface MediaError {
    val message: String
    val retryable: Boolean
    val diagnosticId: String

    data class Cancelled(
        override val message: String = "播放已取消",
        override val diagnosticId: String = "cancelled",
    ) : MediaError {
        override val retryable: Boolean = false
    }

    data class Network(
        override val message: String = "网络连接失败",
        val httpStatus: Int? = null,
        val timeout: Boolean = false,
        override val diagnosticId: String = "network",
    ) : MediaError {
        override val retryable: Boolean = true
    }

    /** Signed media URL expired: refresh the address instead of retrying the same URL. */
    data class Expired(
        override val message: String = "播放地址已过期",
        val httpStatus: Int? = null,
        override val diagnosticId: String = "expired",
    ) : MediaError {
        override val retryable: Boolean = false
        val requiresUrlRefresh: Boolean = true
    }

    data class Unsupported(
        override val message: String,
        val detail: String? = null,
        override val diagnosticId: String = "unsupported",
    ) : MediaError {
        override val retryable: Boolean = false
    }

    data class Permission(
        override val message: String = "没有播放权限",
        val httpStatus: Int? = null,
        override val diagnosticId: String = "permission",
    ) : MediaError {
        override val retryable: Boolean = false
    }

    data class Storage(
        override val message: String = "本地存储错误",
        override val diagnosticId: String = "storage",
    ) : MediaError {
        override val retryable: Boolean = false
    }

    data class Unknown(
        override val message: String = "未知播放错误",
        override val diagnosticId: String = "unknown",
    ) : MediaError {
        override val retryable: Boolean = false
    }
}

object MediaErrorMapper {
    fun fromHttpStatus(status: Int): MediaError = when (status) {
        401 -> MediaError.Permission("未授权访问媒体", status, "http-401")
        403, 410 -> MediaError.Expired("播放地址已失效", status, "http-$status")
        404 -> MediaError.Unsupported("媒体资源不存在", "http-404", "http-404")
        400, 405, 416 -> MediaError.Unsupported("媒体请求或范围无效", "http-$status", "http-$status")
        408 -> MediaError.Network("媒体请求超时", status, timeout = true, diagnosticId = "http-408")
        429 -> MediaError.Network("媒体请求被限流", status, diagnosticId = "http-429")
        451 -> MediaError.Permission("媒体因法律原因不可用", status, "http-451")
        in 500..599 -> MediaError.Network("媒体服务暂时不可用", status, diagnosticId = "http-$status")
        else -> MediaError.Network("媒体请求失败", status, diagnosticId = "http-$status")
    }

    fun fromThrowable(error: Throwable): MediaError = when (error) {
        is java.net.SocketTimeoutException -> MediaError.Network(
            "媒体请求超时",
            timeout = true,
            diagnosticId = "timeout",
        )
        is java.io.FileNotFoundException -> MediaError.Storage("媒体文件不存在", "file-not-found")
        is java.net.MalformedURLException -> MediaError.Unsupported(
            message = "播放地址格式无效",
            detail = "malformed-url",
            diagnosticId = "malformed-url",
        )
        is java.net.UnknownHostException,
        is java.net.ConnectException,
        is java.net.SocketException,
        is java.io.IOException,
        -> MediaError.Network("网络连接失败", diagnosticId = "network")
        is SecurityException -> MediaError.Permission("没有读取媒体的权限", diagnosticId = "security")
        is UnsupportedOperationException -> MediaError.Unsupported(
            message = error.message ?: "不支持的操作",
            detail = "unsupported-operation",
            diagnosticId = "unsupported-operation",
        )
        else -> MediaError.Unknown(
            "媒体播放失败: ${error.javaClass.simpleName}",
            diagnosticId = error.javaClass.simpleName,
        )
    }

    fun fromBusinessCode(code: Int, message: String?): MediaError {
        val text = message?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        val diagnostic = "bili:$code"
        return when (code) {
            0 -> MediaError.Unknown("业务码 0 不应映射为错误", "business-zero")
            -101 -> MediaError.Permission(text ?: "账号未登录", diagnosticId = diagnostic)
            -403, -10403 -> MediaError.Permission(text ?: "版权、地区或账号权限受限", diagnosticId = diagnostic)
            87008 -> MediaError.Permission(text ?: "该视频可能需要充电或付费观看", diagnosticId = diagnostic)
            -404, 62002, 62004, 62012 -> MediaError.Unsupported(
                message = text ?: "内容不可用",
                detail = diagnostic,
                diagnosticId = diagnostic,
            )
            -352, -412 -> MediaError.Permission(text ?: "需要验证", diagnosticId = diagnostic)
            -509, -799, 429 -> MediaError.Network(
                message = text ?: "请求过于频繁",
                httpStatus = 429,
                diagnosticId = diagnostic,
            )
            else -> MediaError.Unknown(text ?: "取流失败 ($code)", diagnostic)
        }
    }
}
