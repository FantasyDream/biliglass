package dev.biliglass.data.common

import androidx.compose.runtime.Immutable

/** Request identity bound when a request is sent. Account switches advance [sessionEpoch]. */
@Immutable
data class RequestScope(
    val role: String = "main",
    val accountId: Long? = null,
    val sessionEpoch: Long = 0,
    val queryKey: String = "",
)

/** One page of a paginated source. Cursors are opaque to callers. */
@Immutable
data class PageSlice<T>(
    val items: List<T>,
    val nextCursor: String?,
    val hasMore: Boolean,
)

/** A domain failure with a user-facing message and a redacted diagnostic id. */
sealed interface DomainError {
    val message: String
    val diagnosticId: String?
    val retryable: Boolean

    data class Offline(override val message: String = "网络已断开", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = true
    }

    data class Timeout(override val message: String = "请求超时", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = true
    }

    data class Verification(override val message: String = "需要验证", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = false
    }

    data class LoginExpired(override val message: String = "登录已过期", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = false
    }

    data class Permission(override val message: String = "没有权限", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = false
    }

    data class RateLimited(override val message: String = "操作过于频繁", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = true
    }

    data class BusinessRejected(override val message: String, override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = false
    }

    data class ProtocolFailure(override val message: String = "数据解析失败", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = true
    }

    data class Unavailable(val code: String, override val message: String = "内容不可用", override val diagnosticId: String? = null) : DomainError {
        override val retryable: Boolean = false
    }
}

/** Transport/domain error wrapper used by repositories and controllers. */
class DomainException(val error: DomainError) : Exception(error.message)

fun Throwable.toDomainError(): DomainError = when (this) {
    is DomainException -> error
    is java.net.SocketTimeoutException -> DomainError.Timeout()
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketException -> DomainError.Offline()
    is javax.net.ssl.SSLException -> DomainError.Offline()
    is java.io.InterruptedIOException -> DomainError.Timeout()
    is IllegalArgumentException -> DomainError.ProtocolFailure()
    else -> DomainError.ProtocolFailure(diagnosticId = javaClass.simpleName)
}
