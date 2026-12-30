package dev.biliglass.data.network

import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.CertificatePolicy
import dev.biliglass.data.storage.ProxyMode
import java.net.InetSocketAddress
import java.net.Proxy

/** Immutable snapshot of user network settings used when building the OkHttp request pool. */
data class NetworkPolicy(
    val proxyMode: ProxyMode = ProxyMode.System,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val retryCount: Int = 2,
    val retryDelayMs: Long = 500L,
    val http2Enabled: Boolean = false,
    val certificatePolicy: CertificatePolicy = CertificatePolicy.Strict,
) {
    fun proxyOrNull(): Proxy? = when (proxyMode) {
        ProxyMode.System -> null
        ProxyMode.Direct -> Proxy.NO_PROXY
        ProxyMode.Manual -> {
            val host = proxyHost.trim()
            if (host.isEmpty() || proxyPort !in 1..65_535) null
            else Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, proxyPort))
        }
    }

    fun toRetryPolicy(): RetryPolicy {
        val attempts = retryCount.coerceIn(0, 5) + 1
        val delay = retryDelayMs.coerceIn(0L, 5_000L)
        return RetryPolicy(
            maxAttempts = attempts,
            baseDelayMillis = delay,
            maxDelayMillis = maxOf(delay * 4, 1_000L).coerceAtMost(10_000L),
        )
    }

    companion object {
        fun from(settings: DeviceSettings): NetworkPolicy = NetworkPolicy(
            proxyMode = settings.proxyMode,
            proxyHost = settings.proxyHost,
            proxyPort = settings.proxyPort,
            retryCount = settings.networkRetryCount,
            retryDelayMs = settings.networkRetryDelayMs.toLong(),
            http2Enabled = settings.http2Enabled,
            certificatePolicy = settings.certificatePolicy,
        )
    }
}
