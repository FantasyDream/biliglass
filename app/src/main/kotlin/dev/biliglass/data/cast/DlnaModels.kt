package dev.biliglass.data.cast

data class DlnaService(
    val serviceType: String,
    val serviceId: String? = null,
    val controlUrl: String,
    val eventSubUrl: String? = null,
    val scpdUrl: String? = null,
)

data class DlnaDevice(
    val udn: String,
    val friendlyName: String,
    val location: String,
    val controlUrl: String = "",
    val scpdUrl: String? = null,
    val deviceType: String? = null,
    val manufacturer: String? = null,
    val modelName: String? = null,
    val services: List<DlnaService> = emptyList(),
    /** AVTransport actions advertised by SCPD; null means SCPD was unavailable/unknown. */
    val avTransportActions: Set<String>? = null,
    /** SinkProtocolInfo entries advertised by AVTransport SCPD; null means capability is unknown. */
    val sinkProtocolInfo: Set<String>? = null,
    val lastSeenAtMillis: Long = 0L,
    val cacheMaxAgeSec: Long = 0L,
) {
    val stableId: String get() = udn.takeIf { it.isNotBlank() } ?: location
    val avTransportService: DlnaService?
        get() = services.firstOrNull { it.serviceType.contains("AVTransport", ignoreCase = true) }
    val renderingControlService: DlnaService?
        get() = services.firstOrNull { it.serviceType.contains("RenderingControl", ignoreCase = true) }
    val primaryControlUrl: String
        get() = avTransportService?.controlUrl?.takeIf { it.isNotBlank() } ?: controlUrl
    val isMediaRenderer: Boolean
        get() = deviceType?.contains("MediaRenderer", ignoreCase = true) == true ||
            avTransportService != null
    val supportsAvTransport: Boolean
        get() = avTransportService != null || controlUrl.isNotBlank()

    fun supportsAvTransportAction(action: String): Boolean {
        val actions = avTransportActions ?: return true
        return actions.any { it.equals(action, ignoreCase = true) }
    }
}

data class SsdpSearchResponse(
    val location: String,
    val usn: String? = null,
    val st: String? = null,
    val cacheMaxAgeSec: Long? = null,
    val server: String? = null,
    val date: String? = null,
    val raw: String = "",
) {
    val stableKey: String
        get() = usn?.trim()?.takeIf { it.isNotEmpty() }?.substringBefore("::")?.takeIf { it.isNotBlank() }
            ?: location
}

enum class CastResourceProtocol {
    Progressive,
    Hls,
    Dash,
    LocalFile,
    Other,
}

data class CastResource(
    val contentId: String,
    val title: String,
    val uri: String,
    val mimeType: String? = null,
    val protocol: CastResourceProtocol = CastResourceProtocol.Other,
    val expiresAtMillis: Long? = null,
    val headers: Map<String, String> = emptyMap(),
    val durationMs: Long? = null,
) {
    companion object {
        fun create(
            contentId: String,
            title: String,
            uri: String,
            mimeType: String? = null,
            expiresAtMillis: Long? = null,
            headers: Map<String, String> = emptyMap(),
            durationMs: Long? = null,
        ): CastResource = CastResource(
            contentId = contentId,
            title = title,
            uri = uri.trim(),
            mimeType = mimeType,
            protocol = CastCompatibilityPolicy.inferProtocol(uri, mimeType),
            expiresAtMillis = expiresAtMillis,
            headers = headers,
            durationMs = durationMs,
        )
    }
}

data class CastCompatibilityResult(
    val compatible: Boolean,
    val protocol: CastResourceProtocol,
    val reason: String? = null,
    val warnings: List<String> = emptyList(),
)

sealed interface DlnaError {
    val message: String

    data class Timeout(override val message: String = "接收端响应超时") : DlnaError
    data class Network(override val message: String = "无法连接接收端") : DlnaError
    data class Http(val status: Int, override val message: String = "接收端返回错误 ($status)") : DlnaError
    data class SoapFault(val code: String?, override val message: String) : DlnaError
    data class InvalidResponse(override val message: String = "接收端响应格式异常") : DlnaError
    data class Incompatible(override val message: String) : DlnaError
    data class Closed(override val message: String = "投屏会话已断开") : DlnaError
}

data class DlnaTransportInfo(
    val state: String,
    val status: String? = null,
) {
    val isPlaying: Boolean get() = state.equals("PLAYING", ignoreCase = true)
    val isPaused: Boolean get() = state.equals("PAUSED_PLAYBACK", ignoreCase = true) ||
        state.equals("PAUSED", ignoreCase = true)
    val isStopped: Boolean get() = state.equals("STOPPED", ignoreCase = true) ||
        state.equals("NO_MEDIA_PRESENT", ignoreCase = true)
}

data class DlnaPositionInfo(
    val track: Int? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val trackUri: String? = null,
)

sealed interface DlnaSoapResult {
    data class Success(val body: String) : DlnaSoapResult
    data class Failure(val error: DlnaError) : DlnaSoapResult
}

sealed interface DlnaCommandResult {
    data object Success : DlnaCommandResult
    data class Failure(val error: DlnaError, val recoverable: Boolean = false) : DlnaCommandResult
    data class Incompatible(val reason: String) : DlnaCommandResult
}

data class DlnaHandover(
    val deviceUdn: String,
    val positionMs: Long,
    val durationMs: Long,
    val wasPlaying: Boolean,
    val remoteStopped: Boolean,
    val reason: String? = null,
)

data class DlnaReconnectPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMillis: Long = 1_000L,
    val maxDelayMillis: Long = 8_000L,
    val multiplier: Double = 2.0,
) {
    init {
        require(maxAttempts >= 0) { "maxAttempts must not be negative" }
        require(baseDelayMillis >= 0L) { "baseDelayMillis must not be negative" }
        require(maxDelayMillis >= baseDelayMillis) { "maxDelayMillis must be >= baseDelayMillis" }
        require(multiplier >= 1.0) { "multiplier must be >= 1.0" }
    }

    fun delayMillis(attempt: Int): Long {
        val exponent = (attempt.coerceAtLeast(1) - 1).coerceAtMost(20)
        var value = baseDelayMillis.toDouble()
        repeat(exponent) { value *= multiplier }
        return value.toLong().coerceAtMost(maxDelayMillis)
    }
}
