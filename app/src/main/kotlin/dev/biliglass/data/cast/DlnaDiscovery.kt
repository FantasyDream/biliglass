package dev.biliglass.data.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

interface SsdpSocket {
    fun send(request: ByteArray, address: InetSocketAddress)
    fun receive(buffer: ByteArray): String
    fun close()
}

fun interface SsdpSocketFactory {
    fun open(): SsdpSocket
}

class UdpSsdpSocket(
    private val receiveTimeoutMillis: Int = 500,
    private val onClose: () -> Unit = {},
) : SsdpSocket {
    private val socket = DatagramSocket()
    private val closed = AtomicBoolean(false)

    init {
        runCatching { socket.soTimeout = receiveTimeoutMillis }
        runCatching { socket.reuseAddress = true }
    }

    override fun send(request: ByteArray, address: InetSocketAddress) {
        socket.send(DatagramPacket(request, request.size, address))
    }

    override fun receive(buffer: ByteArray): String {
        val packet = DatagramPacket(buffer, buffer.size)
        socket.receive(packet)
        return String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        runCatching { onClose() }
    }
}

sealed interface DlnaDiscoveryEvent {
    data class Devices(val devices: List<DlnaDevice>) : DlnaDiscoveryEvent
    data class PermissionDenied(val message: String) : DlnaDiscoveryEvent
    data class NetworkError(val message: String) : DlnaDiscoveryEvent
    data class Finished(val devices: List<DlnaDevice>) : DlnaDiscoveryEvent
}

object SsdpParser {
    const val SSDP_ADDRESS = "239.255.255.250"
    const val SSDP_PORT = 1900
    const val MEDIA_RENDERER_ST = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val AV_TRANSPORT_ST = "urn:schemas-upnp-org:service:AVTransport:1"
    private val cacheMaxAge = Regex("max-age\\s*=\\s*(\\d+)", RegexOption.IGNORE_CASE)

    fun buildMSearch(
        searchTarget: String = MEDIA_RENDERER_ST,
        mxSeconds: Int = 2,
    ): String = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: ${mxSeconds.coerceIn(1, 5)}\r\n")
        append("ST: $searchTarget\r\n")
        append("USER-AGENT: Android/UPnP/1.0 BiliGlass/0.1\r\n")
        append("\r\n")
    }

    fun parseResponse(raw: String): SsdpSearchResponse? {
        if (raw.isBlank()) return null
        val lines = raw.split("\r\n", "\n").map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || !lines.first().startsWith("HTTP/1.1 200", ignoreCase = true)) return null
        val headers = linkedMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) return@forEach
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            if (name.isNotEmpty()) headers[name] = value
        }
        val location = headers["location"]?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: return null
        return SsdpSearchResponse(
            location = location,
            usn = headers["usn"],
            st = headers["st"],
            cacheMaxAgeSec = headers["cache-control"]?.let(::parseCacheMaxAge),
            server = headers["server"],
            date = headers["date"],
            raw = raw,
        )
    }

    fun parseCacheMaxAge(header: String?): Long? =
        header?.let { cacheMaxAge.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() }
            ?.takeIf { it >= 0L }

    fun isCandidate(response: SsdpSearchResponse): Boolean {
        val haystack = listOfNotNull(response.st, response.usn).joinToString(" ").lowercase()
        if (haystack.contains("mediaserver") || haystack.contains("printer")) return false
        return haystack.contains("mediarenderer") ||
            haystack.contains("avtransport") ||
            haystack.contains("upnp:rootdevice") ||
            haystack.contains("uuid:")
    }
}

class DlnaDeviceCache(
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val defaultTtlSeconds: Long = 1_800L,
) {
    private data class Entry(val device: DlnaDevice, val expiresAtMillis: Long)

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    fun put(device: DlnaDevice, cacheMaxAgeSec: Long? = null) {
        val ttl = (cacheMaxAgeSec ?: device.cacheMaxAgeSec.takeIf { it > 0L } ?: defaultTtlSeconds)
            .coerceAtLeast(0L)
        synchronized(lock) {
            entries[device.stableId] = Entry(device, clockMillis() + ttl * 1000L)
        }
    }

    fun fresh(stableId: String): DlnaDevice? = synchronized(lock) {
        val entry = entries[stableId] ?: return@synchronized null
        if (clockMillis() >= entry.expiresAtMillis) {
            entries.remove(stableId)
            null
        } else {
            entry.device
        }
    }

    fun snapshot(): List<DlnaDevice> = synchronized(lock) {
        val now = clockMillis()
        entries.entries.removeAll { it.value.expiresAtMillis <= now }
        entries.values.map { it.device }.sortedBy { it.friendlyName }
    }

    fun clear() = synchronized(lock) { entries.clear() }
}

/**
 * SSDP M-SEARCH discovery. Results are deduplicated by stable UDN and filtered to devices that
 * identify as MediaRenderer/AVTransport. [cancel] closes the active UDP socket immediately.
 */
class DlnaDiscovery(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val socketFactory: SsdpSocketFactory = SsdpSocketFactory { UdpSsdpSocket() },
    private val describe: suspend (SsdpSearchResponse) -> DlnaDevice? = { response -> placeholderDevice(response) },
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val searchTargets: List<String> = listOf(SsdpParser.MEDIA_RENDERER_ST, SsdpParser.AV_TRANSPORT_ST),
) {
    private val active = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    @Volatile private var currentSocket: SsdpSocket? = null
    @Volatile private var runId = 0L
    val deviceCache: DlnaDeviceCache = DlnaDeviceCache(clockMillis)

    fun search(timeoutMillis: Long = 20_000L): Flow<DlnaDiscoveryEvent> = flow {
        val previous = currentSocket
        currentSocket = null
        runCatching { previous?.close() }
        val thisRun = generation.incrementAndGet()
        runId = thisRun
        active.set(true)
        val devices = LinkedHashMap<String, DlnaDevice>()
        val deadline = clockMillis() + timeoutMillis.coerceAtLeast(0L)
        var socket: SsdpSocket? = null
        try {
            val opened = socketFactory.open()
            socket = opened
            currentSocket = opened
            val address = InetSocketAddress(InetAddress.getByName(SsdpParser.SSDP_ADDRESS), SsdpParser.SSDP_PORT)
            searchTargets.distinct().forEach { target ->
                opened.send(SsdpParser.buildMSearch(target).encodeToByteArray(), address)
            }
            val buffer = ByteArray(16 * 1024)
            while (isRunActive(thisRun) && clockMillis() < deadline) {
                val raw = try {
                    opened.receive(buffer)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                if (!isRunActive(thisRun)) break
                val response = SsdpParser.parseResponse(raw) ?: continue
                if (!SsdpParser.isCandidate(response)) continue
                val responseKey = response.stableKey
                if (devices.values.any { it.udn == responseKey || it.location == response.location }) continue
                val cached = deviceCache.fresh(responseKey)
                    ?: deviceCache.snapshot().firstOrNull { it.location == response.location }
                val described = if (cached != null) {
                    null
                } else {
                    try {
                        describe(response)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        null
                    }
                }
                val device = cached ?: described ?: continue
                if (!isPlayableRenderer(device, response)) continue
                if (devices.containsKey(device.stableId)) continue
                devices[device.stableId] = device
                if (cached == null) deviceCache.put(device, response.cacheMaxAgeSec)
                emit(
                    DlnaDiscoveryEvent.Devices(
                        devices.values.sortedWith(compareBy<DlnaDevice> { it.friendlyName.lowercase() }.thenBy { it.udn }),
                    ),
                )
            }
            if (isRunActive(thisRun)) {
                emit(
                    DlnaDiscoveryEvent.Finished(
                        devices.values.sortedWith(compareBy<DlnaDevice> { it.friendlyName.lowercase() }.thenBy { it.udn }),
                    ),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (security: SecurityException) {
            if (isRunActive(thisRun)) {
                emit(DlnaDiscoveryEvent.PermissionDenied("需要局域网/附近设备权限才能搜索投屏设备"))
            }
        } catch (_: SocketException) {
            if (isRunActive(thisRun)) {
                emit(DlnaDiscoveryEvent.NetworkError("搜索设备失败，请检查局域网连接"))
            }
        } catch (_: IOException) {
            if (isRunActive(thisRun)) {
                emit(DlnaDiscoveryEvent.NetworkError("搜索设备失败，请检查局域网连接"))
            }
        } finally {
            if (generation.get() == thisRun) {
                active.set(false)
                if (currentSocket === socket) currentSocket = null
            }
            runCatching { socket?.close() }
        }
    }.flowOn(ioDispatcher)

    fun cancel() {
        generation.incrementAndGet()
        active.set(false)
        val socket = currentSocket
        currentSocket = null
        runCatching { socket?.close() }
    }

    private fun isRunActive(thisRun: Long): Boolean = active.get() && generation.get() == thisRun

    companion object {
        private fun isPlayableRenderer(device: DlnaDevice, response: SsdpSearchResponse): Boolean {
            val saysAvTransport = response.st?.contains("AVTransport", ignoreCase = true) == true ||
                response.usn?.contains("AVTransport", ignoreCase = true) == true
            return device.isMediaRenderer || device.avTransportService != null || saysAvTransport
        }

        private fun placeholderDevice(response: SsdpSearchResponse): DlnaDevice? {
            val st = response.st.orEmpty()
            val mediaRenderer = st.contains("MediaRenderer", ignoreCase = true)
            val avTransport = st.contains("AVTransport", ignoreCase = true)
            if (!mediaRenderer && !avTransport) return null
            val host = runCatching { URI(response.location).host }.getOrNull().orEmpty().ifBlank { "DLNA 设备" }
            val udn = response.stableKey.takeIf { it.startsWith("uuid:", ignoreCase = true) }
                ?: "uuid:${response.location.hashCode().toUInt().toString(16)}"
            return DlnaDevice(
                udn = udn,
                friendlyName = host,
                location = response.location,
                deviceType = if (mediaRenderer) SsdpParser.MEDIA_RENDERER_ST else SsdpParser.AV_TRANSPORT_ST,
                services = if (avTransport) {
                    listOf(DlnaService(serviceType = SsdpParser.AV_TRANSPORT_ST, controlUrl = ""))
                } else {
                    emptyList()
                },
                lastSeenAtMillis = 0L,
                cacheMaxAgeSec = response.cacheMaxAgeSec ?: 0L,
            )
        }
    }
}
