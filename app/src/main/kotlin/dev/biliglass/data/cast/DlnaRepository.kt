package dev.biliglass.data.cast

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class DlnaScpd(
    val actions: Set<String>,
    val stateVariables: Set<String>,
    val sinkProtocolInfo: Set<String>? = null,
)

class DlnaRepository(
    client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val socketFactory: SsdpSocketFactory? = null,
) {
    private val httpClient = client.newBuilder()
        .connectTimeout(5L, TimeUnit.SECONDS)
        .readTimeout(6L, TimeUnit.SECONDS)
        .writeTimeout(5L, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun fetchDevice(
        location: String,
        response: SsdpSearchResponse? = null,
    ): DlnaDevice? {
        if (!location.startsWith("http://", ignoreCase = true) && !location.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val request = Request.Builder()
            .url(location)
            .get()
            .header("User-Agent", "Android/UPnP/1.0 BiliGlass/0.1")
            .build()
        val call = httpClient.newCall(request)
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        return try {
            withContext(ioDispatcher) {
                currentCoroutineContext().ensureActive()
                call.execute().use { result ->
                    if (!result.isSuccessful) return@use null
                    val body = result.body?.string()?.takeIf { it.isNotBlank() } ?: return@use null
                    if (body.length > MAX_DESCRIPTION_CHARS) return@use null
                    val parsed = DlnaDescriptionParser.parse(
                        xml = body,
                        location = location,
                        response = response,
                        nowMillis = clockMillis(),
                    )?.takeIf { it.avTransportService != null } ?: return@use null
                    val scpd = parsed.avTransportService?.let { service -> fetchScpd(service) }
                    parsed.copy(
                        avTransportActions = scpd?.actions,
                        sinkProtocolInfo = scpd?.sinkProtocolInfo,
                    )
                }
            }
        } catch (_: IOException) {
            null
        } finally {
            cancellation?.dispose()
        }
    }

    suspend fun fetchScpd(service: DlnaService): DlnaScpd? {
        val url = service.scpdUrl?.takeIf { it.isNotBlank() } ?: return null
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", "Android/UPnP/1.0 BiliGlass/0.1")
            .build()
        val call = httpClient.newCall(request)
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        return try {
            withContext(ioDispatcher) {
                currentCoroutineContext().ensureActive()
                call.execute().use { result ->
                    if (!result.isSuccessful) return@use null
                    val body = result.body?.string()?.takeIf { it.isNotBlank() } ?: return@use null
                    if (body.length > MAX_DESCRIPTION_CHARS) return@use null
                    DlnaScpdParser.parse(body)
                }
            }
        } catch (_: IOException) {
            null
        } finally {
            cancellation?.dispose()
        }
    }

    fun newDiscovery(): DlnaDiscovery = DlnaDiscovery(
        ioDispatcher = ioDispatcher,
        socketFactory = socketFactory ?: SsdpSocketFactory { UdpSsdpSocket() },
        describe = { response -> resolveResponse(response) },
        clockMillis = clockMillis,
    )

    suspend fun resolveResponse(response: SsdpSearchResponse): DlnaDevice? =
        fetchDevice(response.location, response)?.takeIf { it.avTransportService != null }

    suspend fun rediscover(
        udn: String,
        timeoutMillis: Long = 5_000L,
    ): DlnaDevice? {
        val discovery = newDiscovery()
        var found: DlnaDevice? = null
        try {
            withTimeoutOrNull(timeoutMillis.coerceAtLeast(250L)) {
                discovery.search(timeoutMillis).collect { event ->
                    if (event is DlnaDiscoveryEvent.Devices) {
                        val match = event.devices.firstOrNull { it.udn == udn }
                        if (match != null) {
                            found = match
                            discovery.cancel()
                        }
                    }
                }
            }
        } finally {
            discovery.cancel()
        }
        return found?.takeIf { it.udn == udn }
    }

    private companion object {
        const val MAX_DESCRIPTION_CHARS = 2 * 1024 * 1024
    }
}

internal object DlnaXml {
    fun parse(xml: String): Document? {
        if (xml.isBlank()) return null
        val factory = DocumentBuilderFactory.newInstance()
        runCatching { factory.isNamespaceAware = false }
        runCatching { factory.isExpandEntityReferences = false }
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        val builder = runCatching { factory.newDocumentBuilder() }.getOrNull() ?: return null
        runCatching {
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        }
        return runCatching { builder.parse(InputSource(StringReader(xml))) }.getOrNull()
    }

    fun localName(node: Node): String = (node.localName ?: node.nodeName).substringAfter(':')

    fun childElements(element: Element, name: String? = null): List<Element> {
        val result = mutableListOf<Element>()
        val children = element.childNodes
        for (index in 0 until children.length) {
            val node = children.item(index)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val child = node as Element
            if (name == null || localName(child).equals(name, ignoreCase = true)) result.add(child)
        }
        return result
    }

    fun childText(element: Element, name: String): String? =
        childElements(element, name)
            .firstOrNull()
            ?.textContent
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun descendants(element: Element, name: String): List<Element> {
        val nodes = element.getElementsByTagName("*")
        val result = mutableListOf<Element>()
        for (index in 0 until nodes.length) {
            val node = nodes.item(index) as? Element ?: continue
            if (localName(node).equals(name, ignoreCase = true)) result.add(node)
        }
        return result
    }

    fun descendantText(element: Element, name: String): String? =
        descendants(element, name)
            .firstOrNull { it.textContent?.isNotBlank() == true }
            ?.textContent
            ?.trim()
}

object DlnaDescriptionParser {
    fun parse(
        xml: String,
        location: String,
        response: SsdpSearchResponse? = null,
        nowMillis: Long = 0L,
    ): DlnaDevice? {
        val document = DlnaXml.parse(xml) ?: return null
        val root = document.documentElement ?: return null
        fun servicesOf(element: Element): List<DlnaService> {
            val serviceLists = DlnaXml.childElements(element, "serviceList")
            val serviceElements = if (serviceLists.isNotEmpty()) {
                serviceLists.flatMap { DlnaXml.childElements(it, "service") }
            } else {
                DlnaXml.descendants(element, "service")
            }
            return serviceElements.mapNotNull { serviceElement ->
                val serviceType = DlnaXml.childText(serviceElement, "serviceType") ?: return@mapNotNull null
                val controlRaw = DlnaXml.childText(serviceElement, "controlURL") ?: return@mapNotNull null
                val controlUrl = resolveUrl(location, controlRaw) ?: return@mapNotNull null
                val eventUrl = DlnaXml.childText(serviceElement, "eventSubURL")?.let { resolveUrl(location, it) }
                val scpdUrl = DlnaXml.childText(serviceElement, "SCPDURL")?.let { resolveUrl(location, it) }
                DlnaService(
                    serviceType = serviceType,
                    serviceId = DlnaXml.childText(serviceElement, "serviceId"),
                    controlUrl = controlUrl,
                    eventSubUrl = eventUrl,
                    scpdUrl = scpdUrl,
                )
            }
        }
        val deviceElements = buildList {
            if (DlnaXml.localName(root).equals("device", ignoreCase = true)) add(root)
            addAll(DlnaXml.descendants(root, "device"))
        }.ifEmpty { listOf(root) }
        val candidates = deviceElements.map { element -> element to servicesOf(element) }
        val (deviceElement, services) = candidates.firstOrNull { (_, services) ->
            services.any { it.serviceType.contains("AVTransport", ignoreCase = true) }
        } ?: candidates.first()
        val deviceType = DlnaXml.childText(deviceElement, "deviceType")
            ?: DlnaXml.descendantText(deviceElement, "deviceType")
        val friendlyName = DlnaXml.childText(deviceElement, "friendlyName")
            ?: DlnaXml.descendantText(deviceElement, "friendlyName")
            ?: runCatching { URI(location).host }.getOrNull()
            ?: "DLNA 设备"
        val rawUdn = DlnaXml.childText(deviceElement, "UDN")
            ?: DlnaXml.descendantText(deviceElement, "UDN")
            ?: response?.usn?.substringBefore("::")
            ?: return null
        val udn = rawUdn.trim().let { if (it.startsWith("uuid:", ignoreCase = true)) it else "uuid:$it" }
        val avTransport = services.firstOrNull { it.serviceType.contains("AVTransport", ignoreCase = true) }
        return DlnaDevice(
            udn = udn,
            friendlyName = friendlyName,
            location = location,
            controlUrl = avTransport?.controlUrl.orEmpty(),
            scpdUrl = avTransport?.scpdUrl,
            deviceType = deviceType,
            manufacturer = DlnaXml.childText(deviceElement, "manufacturer"),
            modelName = DlnaXml.childText(deviceElement, "modelName"),
            services = services,
            lastSeenAtMillis = nowMillis,
            cacheMaxAgeSec = response?.cacheMaxAgeSec ?: 0L,
        )
    }

    fun resolveUrl(baseLocation: String, raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("_urn:schemas-upnp-org:service:")) {
            value = "./$value"
        }
        val resolved = runCatching { URI(baseLocation).resolve(value).toString() }.getOrNull() ?: return null
        return resolved.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
    }
}

object DlnaScpdParser {
    fun parse(xml: String): DlnaScpd? {
        val document = DlnaXml.parse(xml) ?: return null
        val root = document.documentElement ?: return null
        val actions = DlnaXml.descendants(root, "action")
            .mapNotNull { DlnaXml.childText(it, "name") ?: DlnaXml.descendantText(it, "name") }
            .toSet()
        val variables = DlnaXml.descendants(root, "stateVariable")
        val stateVariables = variables
            .mapNotNull { DlnaXml.childText(it, "name") ?: DlnaXml.descendantText(it, "name") }
            .toSet()
        val sinkProtocolInfo = variables
            .filter { variable -> DlnaXml.childText(variable, "name").equals("SinkProtocolInfo", ignoreCase = true) }
            .flatMap { variable ->
                val allowedList = DlnaXml.childElements(variable, "allowedValueList").firstOrNull()
                val raw = DlnaXml.childText(variable, "defaultValue")
                    ?: allowedList
                        ?.let { list -> DlnaXml.childElements(list, "allowedValue").joinToString(",") { it.textContent.orEmpty() } }
                    ?: ""
                raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            }
            .toSet()
            .takeIf { it.isNotEmpty() }
        return DlnaScpd(actions = actions, stateVariables = stateVariables, sinkProtocolInfo = sinkProtocolInfo)
    }
}
