package dev.biliglass.data.network

import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.CertificatePolicy
import dev.biliglass.data.storage.ProxyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy

class NetworkPolicyTest {
    @Test
    fun proxyModesMapToSystemDirectAndManualProxy() {
        assertNull(NetworkPolicy(proxyMode = ProxyMode.System).proxyOrNull())
        assertSame(Proxy.NO_PROXY, NetworkPolicy(proxyMode = ProxyMode.Direct).proxyOrNull())
        val manual = NetworkPolicy(
            proxyMode = ProxyMode.Manual,
            proxyHost = "127.0.0.1",
            proxyPort = 7890,
        ).proxyOrNull()
        assertTrue(manual is Proxy)
        assertEquals(Proxy.Type.HTTP, manual?.type())
        val address = manual?.address() as InetSocketAddress
        assertEquals("127.0.0.1", address.hostString)
        assertEquals(7890, address.port)
        assertNull(NetworkPolicy(proxyMode = ProxyMode.Manual, proxyHost = "", proxyPort = 7890).proxyOrNull())
        assertNull(NetworkPolicy(proxyMode = ProxyMode.Manual, proxyHost = "localhost", proxyPort = 0).proxyOrNull())
    }

    @Test
    fun retryCountAndDelayAreBoundedForReadRetries() {
        val policy = NetworkPolicy(retryCount = 5, retryDelayMs = 10_000)
        val retry = policy.toRetryPolicy()
        assertEquals(6, retry.maxAttempts)
        assertEquals(5_000L, retry.baseDelayMillis)
        assertTrue(retry.maxDelayMillis <= 10_000L)
        assertEquals(1, NetworkPolicy(retryCount = -3).toRetryPolicy().maxAttempts)
    }

    @Test
    fun mapsDeviceSettingsIntoImmutableSnapshot() {
        val settings = DeviceSettings(
            proxyMode = ProxyMode.Manual,
            proxyHost = "proxy.local",
            proxyPort = 1080,
            networkRetryCount = 3,
            networkRetryDelayMs = 700,
            http2Enabled = true,
            certificatePolicy = CertificatePolicy.AllowUser,
        )
        val policy = NetworkPolicy.from(settings)
        assertEquals(ProxyMode.Manual, policy.proxyMode)
        assertEquals("proxy.local", policy.proxyHost)
        assertEquals(1080, policy.proxyPort)
        assertEquals(3, policy.retryCount)
        assertEquals(700L, policy.retryDelayMs)
        assertTrue(policy.http2Enabled)
        assertEquals(CertificatePolicy.AllowUser, policy.certificatePolicy)
    }
}
