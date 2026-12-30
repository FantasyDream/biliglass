package dev.biliglass.playback

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import dev.biliglass.playback.media3.Media3ErrorMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
class MediaErrorTest {
    @Test
    fun httpStatusMappingSeparatesExpiryPermissionUnsupportedAndNetwork() {
        val forbidden = MediaErrorMapper.fromHttpStatus(403)
        assertTrue(forbidden is MediaError.Expired)
        forbidden as MediaError.Expired
        assertEquals(403, forbidden.httpStatus)
        assertFalse(forbidden.retryable)
        assertTrue(forbidden.requiresUrlRefresh)

        val gone = MediaErrorMapper.fromHttpStatus(410)
        assertTrue(gone is MediaError.Expired)
        assertFalse(gone.retryable)

        val unauthorized = MediaErrorMapper.fromHttpStatus(401)
        assertTrue(unauthorized is MediaError.Permission)
        assertFalse(unauthorized.retryable)

        val notFound = MediaErrorMapper.fromHttpStatus(404)
        assertTrue(notFound is MediaError.Unsupported)
        assertFalse(notFound.retryable)

        val rangeNotSatisfiable = MediaErrorMapper.fromHttpStatus(416)
        assertTrue(rangeNotSatisfiable is MediaError.Unsupported)
        assertFalse(rangeNotSatisfiable.retryable)

        val unavailableByLaw = MediaErrorMapper.fromHttpStatus(451)
        assertTrue(unavailableByLaw is MediaError.Permission)
        assertFalse(unavailableByLaw.retryable)

        val timeout = MediaErrorMapper.fromHttpStatus(408)
        assertTrue(timeout is MediaError.Network)
        assertTrue(timeout.retryable)
        assertTrue((timeout as MediaError.Network).timeout)

        listOf(429, 500, 503).forEach { status ->
            val error = MediaErrorMapper.fromHttpStatus(status)
            assertTrue(error is MediaError.Network)
            assertTrue(error.retryable)
            assertEquals(status, (error as MediaError.Network).httpStatus)
        }
    }

    @Test
    fun throwableMappingPreservesRetryabilityBoundary() {
        val timeout = MediaErrorMapper.fromThrowable(SocketTimeoutException("slow"))
        assertTrue(timeout is MediaError.Network)
        assertTrue(timeout.retryable)
        assertTrue((timeout as MediaError.Network).timeout)

        val offline = MediaErrorMapper.fromThrowable(UnknownHostException("offline"))
        assertTrue(offline is MediaError.Network)
        assertTrue(offline.retryable)

        val missingFile = MediaErrorMapper.fromThrowable(java.io.FileNotFoundException("gone.mp4"))
        assertTrue(missingFile is MediaError.Storage)
        assertFalse(missingFile.retryable)

        val permission = MediaErrorMapper.fromThrowable(SecurityException("denied"))
        assertTrue(permission is MediaError.Permission)
        assertFalse(permission.retryable)

        val unsupported = MediaErrorMapper.fromThrowable(UnsupportedOperationException("no decoder"))
        assertTrue(unsupported is MediaError.Unsupported)
        assertFalse(unsupported.retryable)

        val unknown = MediaErrorMapper.fromThrowable(IllegalArgumentException("bad"))
        assertTrue(unknown is MediaError.Unknown)
        assertFalse(unknown.retryable)
    }

    @Test
    fun businessCodesNeverBecomeRetryableWithoutRateLimitOrServerSignal() {
        val login = MediaErrorMapper.fromBusinessCode(-101, null)
        assertTrue(login is MediaError.Permission)
        assertFalse(login.retryable)

        val denied = MediaErrorMapper.fromBusinessCode(-403, "版权限制")
        assertTrue(denied is MediaError.Permission)
        assertEquals("版权限制", denied.message)

        val unavailable = MediaErrorMapper.fromBusinessCode(62004, "稿件不可见")
        assertTrue(unavailable is MediaError.Unsupported)
        assertFalse(unavailable.retryable)

        val limited = MediaErrorMapper.fromBusinessCode(-509, null)
        assertTrue(limited is MediaError.Network)
        assertTrue(limited.retryable)
        assertEquals(429, (limited as MediaError.Network).httpStatus)

        val unknown = MediaErrorMapper.fromBusinessCode(-9999, "未知错误")
        assertTrue(unknown is MediaError.Unknown)
        assertFalse(unknown.retryable)
        assertEquals("bili:-9999", unknown.diagnosticId)
    }

    @Test
    fun media3Http403BecomesNonRetryableExpiredInsteadOfNetwork() {
        val cause = HttpDataSource.InvalidResponseCodeException(
            403,
            "Forbidden",
            null,
            emptyMap(),
            DataSpec(Uri.parse("https://cdn.example.invalid/video.m4s?sign=REDACTED")),
            ByteArray(0),
        )
        val error = Media3ErrorMapper.map(
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            cause,
            "ERROR_CODE_IO_BAD_HTTP_STATUS",
        )
        assertTrue(error is MediaError.Expired)
        error as MediaError.Expired
        assertEquals(403, error.httpStatus)
        assertFalse(error.retryable)
        assertTrue(error.requiresUrlRefresh)
        assertFalse(error.message.contains("REDACTED"))
    }

    @Test
    fun media3ErrorCodesPreserveCodecAuthAndNetworkDistinctions() {
        val timeout = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
        assertTrue(timeout is MediaError.Network)
        assertTrue(timeout.retryable)
        assertTrue((timeout as MediaError.Network).timeout)

        val unknownContainer = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)
        assertTrue(unknownContainer is MediaError.Unsupported)
        assertFalse(unknownContainer.retryable)

        val codec = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
        assertTrue(codec is MediaError.Unsupported)
        assertEquals("unsupported-codec", (codec as MediaError.Unsupported).detail)
        assertFalse(codec.retryable)

        val authExpired = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED)
        assertTrue(authExpired is MediaError.Expired)
        assertNull((authExpired as MediaError.Expired).httpStatus)
        assertFalse(authExpired.retryable)

        val drmExpired = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED)
        assertTrue(drmExpired is MediaError.Expired)
        assertFalse(drmExpired.retryable)

        val drmUnsupported = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED)
        assertTrue(drmUnsupported is MediaError.Unsupported)
        assertFalse(drmUnsupported.retryable)

        val missingFile = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        assertTrue(missingFile is MediaError.Storage)
        assertFalse(missingFile.retryable)

        val unknown = Media3ErrorMapper.map(PlaybackException.ERROR_CODE_INVALID_STATE)
        assertTrue(unknown is MediaError.Unknown)
        assertFalse(unknown.retryable)
    }
}
