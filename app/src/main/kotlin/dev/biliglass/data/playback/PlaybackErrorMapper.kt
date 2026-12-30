package dev.biliglass.data.playback

import dev.biliglass.data.common.DomainError
import dev.biliglass.playback.MediaError

/** Converts network/business failures into the single media error model used by the player. */
object PlaybackErrorMapper {
    fun toMediaError(error: DomainError): MediaError = when (error) {
        is DomainError.Offline -> MediaError.Network(error.message, diagnosticId = error.diagnosticId ?: "offline")
        is DomainError.Timeout -> MediaError.Network(
            message = error.message,
            timeout = true,
            diagnosticId = error.diagnosticId ?: "timeout",
        )
        is DomainError.LoginExpired -> MediaError.Permission(
            message = error.message,
            diagnosticId = error.diagnosticId ?: "login-expired",
        )
        is DomainError.Permission -> MediaError.Permission(
            message = error.message,
            diagnosticId = error.diagnosticId ?: "permission",
        )
        is DomainError.RateLimited -> MediaError.Network(
            message = error.message,
            httpStatus = 429,
            diagnosticId = error.diagnosticId ?: "rate-limited",
        )
        is DomainError.Verification -> MediaError.Permission(
            message = error.message,
            diagnosticId = error.diagnosticId ?: "verification",
        )
        is DomainError.Unavailable -> MediaError.Unsupported(
            message = error.message,
            detail = error.code,
            diagnosticId = error.diagnosticId ?: error.code,
        )
        is DomainError.BusinessRejected -> MediaError.Unknown(
            message = error.message,
            diagnosticId = error.diagnosticId ?: "business-rejected",
        )
        is DomainError.ProtocolFailure -> MediaError.Network(
            message = error.message,
            diagnosticId = error.diagnosticId ?: "protocol",
        )
    }

    fun explain(error: MediaError): String = when (error) {
        is MediaError.Expired -> "播放地址已过期，请重试取流"
        is MediaError.Permission -> error.message
        is MediaError.Unsupported -> error.message
        is MediaError.Network -> if (error.timeout) "网络超时，请检查连接" else error.message
        is MediaError.Storage -> error.message
        is MediaError.Cancelled -> error.message
        is MediaError.Unknown -> error.message
    }
}
