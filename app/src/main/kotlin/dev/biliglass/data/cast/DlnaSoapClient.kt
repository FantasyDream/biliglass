package dev.biliglass.data.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

interface DlnaControlApi {
    suspend fun setAvTransportUri(service: DlnaService, uri: String, metadata: String): DlnaSoapResult
    suspend fun play(service: DlnaService): DlnaSoapResult
    suspend fun pause(service: DlnaService): DlnaSoapResult
    suspend fun stop(service: DlnaService): DlnaSoapResult
    suspend fun seek(service: DlnaService, positionMs: Long): DlnaSoapResult
    suspend fun getTransportInfo(service: DlnaService): DlnaSoapResult
    suspend fun getPositionInfo(service: DlnaService): DlnaSoapResult
    suspend fun setVolume(renderingService: DlnaService, volume: Int): DlnaSoapResult
}

object DlnaSoapEnvelope {
    private val argumentName = Regex("[A-Za-z_][A-Za-z0-9_.-]*")

    fun build(
        serviceType: String,
        action: String,
        arguments: List<Pair<String, String>> = emptyList(),
    ): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" ")
        append("s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
        append("<s:Body>")
        append("<u:").append(action).append(" xmlns:u=\"").append(escape(serviceType)).append("\">")
        arguments.forEach { (name, value) ->
            require(argumentName.matches(name)) { "invalid SOAP argument name" }
            append("<").append(name).append(">")
            append(escape(value))
            append("</").append(name).append(">")
        }
        append("</u:").append(action).append(">")
        append("</s:Body>")
        append("</s:Envelope>")
    }

    fun soapAction(serviceType: String, action: String): String = "\"$serviceType#$action\""

    fun escape(value: String): String = buildString(value.length + 16) {
        value.forEach { character ->
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(character)
            }
        }
    }

    fun didlMetadata(resource: CastResource): String {
        val mime = resource.mimeType?.takeIf { it.isNotBlank() } ?: when (resource.protocol) {
            CastResourceProtocol.Hls -> "application/vnd.apple.mpegurl"
            else -> "video/mp4"
        }
        val id = escape(resource.contentId.ifBlank { "0" })
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
            "<item id=\"$id\" parentID=\"0\" restricted=\"1\">" +
            "<dc:title>${escape(resource.title)}</dc:title>" +
            "<upnp:class>object.item.videoItem</upnp:class>" +
            "<res protocolInfo=\"http-get:*:${escape(mime)}:*\">${escape(resource.uri)}</res>" +
            "</item></DIDL-Lite>"
    }
}

object DlnaSoapParser {
    fun parseValues(xml: String): Map<String, String> {
        val document = DlnaXml.parse(xml) ?: return emptyMap()
        val root = document.documentElement ?: return emptyMap()
        val result = linkedMapOf<String, String>()
        fun record(element: org.w3c.dom.Element) {
            val name = DlnaXml.localName(element)
            val value = element.textContent?.trim().orEmpty()
            if (name.isNotBlank() && value.isNotEmpty() && name !in result) {
                result[name] = value
            }
        }
        val nodes = root.getElementsByTagName("*")
        // Single-node responses keep the value in the document element itself, which
        // getElementsByTagName("*") does not include.
        if (nodes.length == 0) record(root)
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? org.w3c.dom.Element ?: continue
            record(element)
        }
        return result
    }

    fun parseFault(xml: String): DlnaError.SoapFault? {
        val document = DlnaXml.parse(xml) ?: return null
        val root = document.documentElement ?: return null
        val fault = if (DlnaXml.localName(root).equals("Fault", ignoreCase = true)) {
            root
        } else {
            DlnaXml.descendants(root, "Fault").firstOrNull() ?: return null
        }
        val code = DlnaXml.descendantText(fault, "errorCode")
            ?: DlnaXml.descendantText(fault, "faultcode")
        val description = DlnaXml.descendantText(fault, "errorDescription")
            ?: DlnaXml.descendantText(fault, "faultstring")
            ?: "接收端返回 SOAP 错误"
        return DlnaError.SoapFault(code = code, message = description)
    }

    fun parseTransportInfo(xml: String): DlnaTransportInfo? {
        val values = parseValues(xml)
        val state = values["CurrentTransportState"] ?: return null
        return DlnaTransportInfo(state = state, status = values["CurrentTransportStatus"])
    }

    fun parsePositionInfo(xml: String): DlnaPositionInfo? {
        val values = parseValues(xml)
        val hasPositionField = listOf("Track", "TrackDuration", "RelTime", "AbsTime", "TrackURI")
            .any { it in values }
        if (!hasPositionField) return null
        return DlnaPositionInfo(
            track = values["Track"]?.toIntOrNull(),
            durationMs = parseDlnaTime(values["TrackDuration"]) ?: 0L,
            positionMs = parseDlnaTime(values["RelTime"]) ?: parseDlnaTime(values["AbsTime"]) ?: 0L,
            trackUri = values["TrackURI"]?.takeIf { it != "NOT_IMPLEMENTED" },
        )
    }

    fun parseDlnaTime(raw: String?): Long? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("NOT_IMPLEMENTED", ignoreCase = true) }
            ?: return null
        val parts = value.split(':')
        if (parts.size !in 2..3) return null
        val secondsPart = parts.last()
        val seconds = secondsPart.substringBefore('.').toLongOrNull() ?: return null
        val millis = secondsPart.substringAfter('.', "").padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        val minutes = parts.getOrNull(parts.size - 2)?.toLongOrNull() ?: return null
        val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
        if (hours < 0L || minutes < 0L || seconds < 0L || minutes >= 60L || seconds >= 60L) return null
        return ((hours * 60L + minutes) * 60L + seconds) * 1000L + millis
    }

    fun formatDlnaTime(millis: Long): String {
        val safe = millis.coerceAtLeast(0L)
        val totalSeconds = safe / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return "%02d:%02d:%02d".format(hours, minutes, seconds)
    }
}

class DlnaSoapClient(
    client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    timeoutMillis: Long = 5_000L,
) : DlnaControlApi {
    private val httpClient = client.newBuilder()
        .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun setAvTransportUri(service: DlnaService, uri: String, metadata: String): DlnaSoapResult =
        post(
            service,
            "SetAVTransportURI",
            listOf(
                "InstanceID" to "0",
                "CurrentURI" to uri,
                "CurrentURIMetaData" to metadata,
            ),
        )

    override suspend fun play(service: DlnaService): DlnaSoapResult =
        post(service, "Play", listOf("InstanceID" to "0", "Speed" to "1"))

    override suspend fun pause(service: DlnaService): DlnaSoapResult =
        post(service, "Pause", listOf("InstanceID" to "0"))

    override suspend fun stop(service: DlnaService): DlnaSoapResult =
        post(service, "Stop", listOf("InstanceID" to "0"))

    override suspend fun seek(service: DlnaService, positionMs: Long): DlnaSoapResult =
        post(
            service,
            "Seek",
            listOf(
                "InstanceID" to "0",
                "Unit" to "REL_TIME",
                "Target" to DlnaSoapParser.formatDlnaTime(positionMs),
            ),
        )

    override suspend fun getTransportInfo(service: DlnaService): DlnaSoapResult =
        post(service, "GetTransportInfo", listOf("InstanceID" to "0"))

    override suspend fun getPositionInfo(service: DlnaService): DlnaSoapResult =
        post(service, "GetPositionInfo", listOf("InstanceID" to "0"))

    override suspend fun setVolume(renderingService: DlnaService, volume: Int): DlnaSoapResult =
        post(
            renderingService,
            "SetVolume",
            listOf(
                "InstanceID" to "0",
                "Channel" to "Master",
                "DesiredVolume" to volume.coerceIn(0, 100).toString(),
            ),
        )

    private suspend fun post(
        service: DlnaService,
        action: String,
        arguments: List<Pair<String, String>>,
    ): DlnaSoapResult {
        val url = service.controlUrl.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return DlnaSoapResult.Failure(DlnaError.Incompatible("接收端缺少有效的控制地址"))
        }
        val envelope = DlnaSoapEnvelope.build(service.serviceType, action, arguments)
        val request = Request.Builder()
            .url(url)
            .post(envelope.toRequestBody(XML_MEDIA_TYPE))
            .header("SOAPAction", DlnaSoapEnvelope.soapAction(service.serviceType, action))
            .header("Content-Type", "text/xml; charset=\"utf-8\"")
            .header("Connection", "close")
            .build()
        val call = httpClient.newCall(request)
        val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        return try {
            withContext(ioDispatcher) {
                currentCoroutineContext().ensureActive()
                try {
                    call.execute().use { response ->
                        val body = response.body?.string().orEmpty()
                        val fault = DlnaSoapParser.parseFault(body)
                        if (fault != null) return@use DlnaSoapResult.Failure(fault)
                        if (response.code !in 200..299) {
                            return@use DlnaSoapResult.Failure(DlnaError.Http(response.code))
                        }
                        DlnaSoapResult.Success(body)
                    }
                } catch (_: SocketTimeoutException) {
                    DlnaSoapResult.Failure(DlnaError.Timeout())
                } catch (error: InterruptedIOException) {
                    currentCoroutineContext().ensureActive()
                    if (error is SocketTimeoutException) {
                        DlnaSoapResult.Failure(DlnaError.Timeout())
                    } else {
                        DlnaSoapResult.Failure(DlnaError.Network())
                    }
                } catch (_: IOException) {
                    currentCoroutineContext().ensureActive()
                    DlnaSoapResult.Failure(DlnaError.Network())
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            cancellation?.dispose()
        }
    }

    private companion object {
        val XML_MEDIA_TYPE = "text/xml; charset=utf-8".toMediaType()
    }
}
