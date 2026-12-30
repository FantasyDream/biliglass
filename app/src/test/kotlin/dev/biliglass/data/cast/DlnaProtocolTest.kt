package dev.biliglass.data.cast

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

class DlnaProtocolTest {
    private class FakeSsdpSocket(
        private val responses: ArrayDeque<String>,
        private val onTimeout: () -> Unit,
    ) : SsdpSocket {
        val sent = mutableListOf<ByteArray>()
        var closed = false

        override fun send(request: ByteArray, address: InetSocketAddress) {
            sent.add(request)
        }

        override fun receive(buffer: ByteArray): String {
            val next = responses.removeFirstOrNull() ?: run {
                onTimeout()
                throw SocketTimeoutException("no more responses")
            }
            val bytes = next.toByteArray()
            bytes.copyInto(buffer)
            return next
        }

        override fun close() {
            closed = true
        }
    }

    private fun ssdpResponse(
        location: String,
        st: String,
        usn: String,
        maxAge: Int = 1800,
    ): String = buildString {
        append("HTTP/1.1 200 OK\r\n")
        append("CACHE-CONTROL: max-age=$maxAge\r\n")
        append("LOCATION: $location\r\n")
        append("ST: $st\r\n")
        append("USN: $usn\r\n")
        append("SERVER: Test/1.0 UPnP/1.1\r\n")
        append("\r\n")
    }

    private fun testDevice(): DlnaDevice = DlnaDevice(
        udn = "uuid:tv-1",
        friendlyName = "客厅电视",
        location = "http://192.168.1.20:49152/desc.xml",
        controlUrl = "http://192.168.1.20:49152/upnp/control/AVTransport1",
        deviceType = SsdpParser.MEDIA_RENDERER_ST,
        manufacturer = "TestCo",
        modelName = "Render 1",
        services = listOf(
            DlnaService(
                serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
                serviceId = "urn:upnp-org:serviceId:AVTransport",
                controlUrl = "http://192.168.1.20:49152/upnp/control/AVTransport1",
            ),
            DlnaService(
                serviceType = "urn:schemas-upnp-org:service:RenderingControl:1",
                serviceId = "urn:upnp-org:serviceId:RenderingControl",
                controlUrl = "http://192.168.1.20:49152/upnp/control/RenderingControl1",
            ),
        ),
    )

    @Test
    fun buildsMSearchAndParsesSsdpResponses() {
        val search = SsdpParser.buildMSearch()
        assertTrue(search.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(search.contains("HOST: 239.255.255.250:1900\r\n"))
        assertTrue(search.contains("MAN: \"ssdp:discover\"\r\n"))
        assertTrue(search.contains("MX: 2\r\n"))
        assertTrue(search.contains("ST: ${SsdpParser.MEDIA_RENDERER_ST}\r\n"))
        assertTrue(search.endsWith("\r\n\r\n"))

        val raw = ssdpResponse(
            location = "http://192.168.1.20:49152/desc.xml",
            st = SsdpParser.MEDIA_RENDERER_ST,
            usn = "uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1",
            maxAge = 1800,
        )
        val parsed = SsdpParser.parseResponse(raw)
        assertNotNull(parsed)
        val response = parsed!!
        assertEquals("http://192.168.1.20:49152/desc.xml", response.location)
        assertEquals("uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1", response.usn)
        assertEquals(SsdpParser.MEDIA_RENDERER_ST, response.st)
        assertEquals(1800L, response.cacheMaxAgeSec)
        assertEquals("uuid:abc", response.stableKey)
        assertTrue(SsdpParser.isCandidate(response))

        assertFalse(
            SsdpParser.isCandidate(
                response.copy(
                    st = "urn:schemas-upnp-org:device:MediaServer:1",
                    usn = "uuid:abc::urn:schemas-upnp-org:device:MediaServer:1",
                ),
            ),
        )
        assertFalse(SsdpParser.isCandidate(response.copy(st = "Printer", usn = "uuid:abc")))
        assertTrue(SsdpParser.isCandidate(response.copy(st = "upnp:rootdevice", usn = "uuid:abc::upnp:rootdevice")))
        assertNull(SsdpParser.parseResponse("NOTIFY * HTTP/1.1\r\nLOCATION: http://x\r\n\r\n"))
        assertNull(SsdpParser.parseResponse(raw.replace("LOCATION:", "X-LOCATION:")))
        assertNull(SsdpParser.parseResponse(raw.replace("http://", "ftp://")))
        assertNull(SsdpParser.parseCacheMaxAge("no-cache"))
        assertEquals(90L, SsdpParser.parseCacheMaxAge("public, max-age=90"))
    }

    @Test
    fun discoveryCollectsDeduplicatesFiltersAndFinishes() = runBlocking {
        val rendererRaw = ssdpResponse(
            location = "http://192.168.1.20:49152/desc.xml",
            st = SsdpParser.MEDIA_RENDERER_ST,
            usn = "uuid:abc::urn:schemas-upnp-org:device:MediaRenderer:1",
        )
        val responses = ArrayDeque<String>().apply {
            addLast(rendererRaw)
            addLast(rendererRaw)
            addLast(
                ssdpResponse(
                    location = "http://192.168.1.21:1234/desc.xml",
                    st = "urn:schemas-upnp-org:device:MediaServer:1",
                    usn = "uuid:server::urn:schemas-upnp-org:device:MediaServer:1",
                ),
            )
        }
        var now = 0L
        var describeCalls = 0
        val socketHolder = mutableListOf<FakeSsdpSocket>()
        val discovery = DlnaDiscovery(
            ioDispatcher = Dispatchers.Unconfined,
            socketFactory = SsdpSocketFactory {
                FakeSsdpSocket(responses) { now += 1_000L }.also { socketHolder.add(it) }
            },
            describe = { response ->
                describeCalls++
                DlnaDevice(
                    udn = "uuid:abc",
                    friendlyName = "客厅电视",
                    location = response.location,
                    deviceType = SsdpParser.MEDIA_RENDERER_ST,
                    controlUrl = "http://192.168.1.20:49152/av",
                    services = listOf(
                        DlnaService(
                            serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
                            controlUrl = "http://192.168.1.20:49152/av",
                        ),
                    ),
                )
            },
            clockMillis = { now },
            searchTargets = listOf(SsdpParser.MEDIA_RENDERER_ST),
        )

        val events = discovery.search(timeoutMillis = 2_000L).toList()
        assertEquals(1, describeCalls)
        val deviceEvents = events.filterIsInstance<DlnaDiscoveryEvent.Devices>()
        assertEquals(1, deviceEvents.size)
        assertEquals("客厅电视", deviceEvents.single().devices.single().friendlyName)
        val finished = events.filterIsInstance<DlnaDiscoveryEvent.Finished>().single()
        assertEquals(1, finished.devices.size)
        assertEquals(1, socketHolder.single().sent.size)
        assertTrue(socketHolder.single().closed)
        assertEquals(1, discovery.deviceCache.snapshot().size)
    }

    @Test
    fun cancelClosesActiveDiscoverySocket() = runBlocking {
        val opened = CompletableDeferred<FakeSsdpSocket>()
        val discovery = DlnaDiscovery(
            ioDispatcher = Dispatchers.Default,
            socketFactory = SsdpSocketFactory {
                FakeSsdpSocket(ArrayDeque<String>()) { Thread.sleep(5) }.also { opened.complete(it) }
            },
            describe = { null },
            clockMillis = { 0L },
            searchTargets = listOf(SsdpParser.MEDIA_RENDERER_ST),
        )
        val job = launch(Dispatchers.Default) { discovery.search(timeoutMillis = 10_000L).collect { } }
        val socket = opened.await()
        discovery.cancel()
        withTimeout(2_000L) { job.join() }
        assertTrue(socket.closed)
    }

    @Test
    fun parsesDeviceDescriptionAndScpdWithRelativeUrls() {
        val location = "http://192.168.1.20:49152/upnp/device/desc.xml"
        val xml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName>客厅电视 &amp; 音箱</friendlyName>
                <manufacturer>TestCo</manufacturer>
                <modelName>Render 1</modelName>
                <UDN>uuid:abc-123</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                    <controlURL>/upnp/control/AVTransport1</controlURL>
                    <eventSubURL>/upnp/event/AVTransport1</eventSubURL>
                    <SCPDURL>AVTransport1.xml</SCPDURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
                    <controlURL>../control/RenderingControl1</controlURL>
                    <SCPDURL>RenderingControl1.xml</SCPDURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val parsedDevice = DlnaDescriptionParser.parse(xml, location, nowMillis = 500L)
        assertNotNull(parsedDevice)
        val device = parsedDevice!!
        assertEquals("uuid:abc-123", device.udn)
        assertEquals("客厅电视 & 音箱", device.friendlyName)
        assertEquals("TestCo", device.manufacturer)
        assertEquals("Render 1", device.modelName)
        assertEquals(500L, device.lastSeenAtMillis)
        assertEquals(2, device.services.size)
        val av = device.avTransportService
        assertNotNull(av)
        val avService = av!!
        assertEquals("http://192.168.1.20:49152/upnp/control/AVTransport1", avService.controlUrl)
        assertEquals("http://192.168.1.20:49152/upnp/event/AVTransport1", avService.eventSubUrl)
        assertEquals("http://192.168.1.20:49152/upnp/device/AVTransport1.xml", avService.scpdUrl)
        assertEquals(
            "http://192.168.1.20:49152/upnp/control/RenderingControl1",
            device.renderingControlService?.controlUrl,
        )
        psiCheck(device)

        val scpdXml = """
            <scpd xmlns="urn:schemas-upnp-org:service-1-0">
              <actionList>
                <action><name>SetAVTransportURI</name></action>
                <action><name>Play</name></action>
                <action><name>Seek</name></action>
                <action><name>GetPositionInfo</name></action>
              </actionList>
              <serviceStateTable>
                <stateVariable><name>TransportState</name></stateVariable>
                <stateVariable><name>CurrentTrackURI</name></stateVariable>
                <stateVariable>
                  <name>SinkProtocolInfo</name>
                  <defaultValue>http-get:*:video/mp4:*,http-get:*:application/vnd.apple.mpegurl:*</defaultValue>
                </stateVariable>
              </serviceStateTable>
            </scpd>
        """.trimIndent()
        val scpd = DlnaScpdParser.parse(scpdXml)
        assertNotNull(scpd)
        val parsedScpd = scpd!!
        assertTrue(parsedScpd.actions.containsAll(setOf("SetAVTransportURI", "Play", "Seek", "GetPositionInfo")))
        assertTrue(parsedScpd.stateVariables.containsAll(setOf("TransportState", "CurrentTrackURI")))
        assertEquals(
            setOf("http-get:*:video/mp4:*", "http-get:*:application/vnd.apple.mpegurl:*"),
            parsedScpd.sinkProtocolInfo,
        )
    }

    private fun psiCheck(device: DlnaDevice) {
        assertTrue(device.isMediaRenderer)
        assertTrue(device.supportsAvTransport)
        assertEquals(device.avTransportService?.controlUrl, device.primaryControlUrl)
    }

    @Test
    fun buildsEscapedSoapEnvelopesAndDidlMetadata() {
        val serviceType = "urn:schemas-upnp-org:service:AVTransport:1"
        val uri = "http://192.168.1.2:8080/video.mp4?token=a&b=<2>"
        val envelope = DlnaSoapEnvelope.build(
            serviceType = serviceType,
            action = "SetAVTransportURI",
            arguments = listOf(
                "InstanceID" to "0",
                "CurrentURI" to uri,
                "CurrentURIMetaData" to "<DIDL-Lite/>",
            ),
        )
        assertTrue(envelope.contains("<u:SetAVTransportURI xmlns:u=\"$serviceType\">"))
        assertTrue(envelope.contains("<CurrentURI>http://192.168.1.2:8080/video.mp4?token=a&amp;b=&lt;2&gt;</CurrentURI>"))
        assertTrue(envelope.contains("&lt;DIDL-Lite/&gt;"))
        assertEquals("\"$serviceType#SetAVTransportURI\"", DlnaSoapEnvelope.soapAction(serviceType, "SetAVTransportURI"))
        assertEquals("a&amp;b&lt;c&gt;&quot;d&apos;", DlnaSoapEnvelope.escape("a&b<c>\"d'"))

        val resource = CastResource.create(
            contentId = "BV1<&>",
            title = "标题 & <测试>",
            uri = uri,
            mimeType = "video/mp4",
        )
        val didl = DlnaSoapEnvelope.didlMetadata(resource)
        assertTrue(didl.startsWith("<DIDL-Lite"))
        assertTrue(didl.contains("<dc:title>标题 &amp; &lt;测试&gt;</dc:title>"))
        assertTrue(didl.contains("<res protocolInfo=\"http-get:*:video/mp4:*\">http://192.168.1.2:8080/video.mp4?token=a&amp;b=&lt;2&gt;</res>"))
    }

    @Test
    fun parsesSoapFaultTransportPositionAndDlnaTime() {
        val faultXml = """
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
              <s:Body>
                <s:Fault>
                  <faultcode>s:Client</faultcode>
                  <faultstring>UPnPError</faultstring>
                  <detail>
                    <UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
                      <errorCode>714</errorCode>
                      <errorDescription>Illegal MIME-type</errorDescription>
                    </UPnPError>
                  </detail>
                </s:Fault>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val fault = DlnaSoapParser.parseFault(faultXml)
        assertNotNull(fault)
        val parsedFault = fault!!
        assertEquals("714", parsedFault.code)
        assertEquals("Illegal MIME-type", parsedFault.message)
        assertNull(DlnaSoapParser.parseFault("<ok/>"))

        val transport = DlnaSoapParser.parseTransportInfo(
            "<Response><CurrentTransportState>PLAYING</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus></Response>",
        )
        assertNotNull(transport)
        val parsedTransport = transport!!
        assertTrue(parsedTransport.isPlaying)
        assertFalse(parsedTransport.isPaused)
        assertFalse(parsedTransport.isStopped)
        val paused = DlnaSoapParser.parseTransportInfo("<CurrentTransportState>PAUSED_PLAYBACK</CurrentTransportState>")
        assertTrue(paused!!.isPaused)
        val stopped = DlnaSoapParser.parseTransportInfo("<CurrentTransportState>STOPPED</CurrentTransportState>")
        assertTrue(stopped!!.isStopped)
        assertNull(DlnaSoapParser.parseTransportInfo("<Response/>"))
        assertNull(
            DlnaSoapParser.parsePositionInfo(
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>" +
                    "<u:GetPositionInfoResponse xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\"/>" +
                    "</s:Body></s:Envelope>",
            ),
        )

        val position = DlnaSoapParser.parsePositionInfo(
            "<Response><Track>1</Track><TrackDuration>0:01:02</TrackDuration>" +
                "<RelTime>0:00:07.250</RelTime><TrackURI>http://x/y</TrackURI></Response>",
        )
        assertNotNull(position)
        val parsedPosition = position!!
        assertEquals(1, parsedPosition.track)
        assertEquals(62_000L, parsedPosition.durationMs)
        assertEquals(7_250L, parsedPosition.positionMs)
        assertEquals("http://x/y", parsedPosition.trackUri)
        assertEquals(62_000L, DlnaSoapParser.parseDlnaTime("0:01:02"))
        assertEquals(3_661_000L, DlnaSoapParser.parseDlnaTime("1:01:01"))
        assertNull(DlnaSoapParser.parseDlnaTime("NOT_IMPLEMENTED"))
        assertNull(DlnaSoapParser.parseDlnaTime("bad"))
        assertEquals(3_661_000L, DlnaSoapParser.parseDlnaTime(DlnaSoapParser.formatDlnaTime(3_661_000L)))
        assertEquals("01:01:01", DlnaSoapParser.formatDlnaTime(3_661_000L))

        assertNull(DlnaSoapParser.parseTransportInfo("<Response/>"))
        assertNull(DlnaSoapParser.parseTransportInfo("<CurrentTransportState></CurrentTransportState>"))
        assertNull(DlnaSoapParser.parsePositionInfo(""))
        assertNull(DlnaSoapParser.parsePositionInfo("<Response/>"))
        assertNull(DlnaSoapParser.parseFault(""))
        val rootFault = DlnaSoapParser.parseFault(
            "<Fault><faultcode>s:Client</faultcode><faultstring>Bad request</faultstring></Fault>",
        )
        assertNotNull(rootFault)
        assertEquals("s:Client", rootFault!!.code)
        assertEquals("Bad request", rootFault.message)
    }

    @Test
    fun compatibilityRejectsDashLocalExpiredAndUnsupportedDevices() {
        val device = testDevice()
        val now = 1_000L
        val progressive = CastResource.create(
            contentId = "BV1",
            title = "视频",
            uri = "http://192.168.1.2:8080/video.mp4",
            mimeType = "video/mp4",
        )
        assertTrue(CastCompatibilityPolicy.evaluate(progressive, device, now).compatible)
        val hls = CastResource.create(
            contentId = "BV1",
            title = "视频",
            uri = "https://cdn.example/live/index.m3u8",
            mimeType = "application/vnd.apple.mpegurl",
        )
        val hlsResult = CastCompatibilityPolicy.evaluate(hls, device, now)
        assertTrue(hlsResult.compatible)
        assertEquals(CastResourceProtocol.Hls, hlsResult.protocol)

        val dash = CastResource.create("BV1", "视频", "https://cdn.example/video.mpd", "application/dash+xml")
        val dashResult = CastCompatibilityPolicy.evaluate(dash, device, now)
        assertFalse(dashResult.compatible)
        assertTrue(dashResult.reason.orEmpty().contains("DASH"))

        val local = CastResource.create("BV1", "视频", "file:///sdcard/a.mp4", "video/mp4")
        val localResult = CastCompatibilityPolicy.evaluate(local, device, now)
        assertFalse(localResult.compatible)
        assertTrue(localResult.reason.orEmpty().contains("本地"))

        val expired = progressive.copy(expiresAtMillis = 500L)
        val expiredResult = CastCompatibilityPolicy.evaluate(expired, device, now)
        assertFalse(expiredResult.compatible)
        assertTrue(expiredResult.reason.orEmpty().contains("过期"))

        val loopback = CastResource.create("BV1", "视频", "http://127.0.0.1:8080/a.mp4", "video/mp4")
        assertFalse(CastCompatibilityPolicy.evaluate(loopback, device, now).compatible)

        val noAv = device.copy(services = emptyList(), controlUrl = "", deviceType = "urn:schemas-upnp-org:device:Basic:1")
        assertFalse(CastCompatibilityPolicy.evaluate(progressive, noAv, now).compatible)

        val credentialed = progressive.copy(headers = mapOf("Referer" to "https://www.bilibili.com/"))
        val warning = CastCompatibilityPolicy.evaluate(credentialed, device, now)
        assertTrue(warning.compatible)
        assertTrue(warning.warnings.isNotEmpty())

        val capableDevice = device.copy(
            avTransportActions = setOf("SetAVTransportURI", "Play", "Pause", "Stop", "Seek"),
        )
        assertTrue(CastCompatibilityPolicy.evaluate(progressive, capableDevice, now).compatible)
        val missingPlay = CastCompatibilityPolicy.evaluate(
            progressive,
            device.copy(avTransportActions = setOf("SetAVTransportURI")),
            now,
        )
        assertFalse(missingPlay.compatible)
        assertTrue(missingPlay.reason.orEmpty().contains("AVTransport"))

        val mp4Only = capableDevice.copy(sinkProtocolInfo = setOf("http-get:*:video/mp4:*"))
        assertTrue(CastCompatibilityPolicy.evaluate(progressive, mp4Only, now).compatible)
        val rejectedHls = CastCompatibilityPolicy.evaluate(hls, mp4Only, now)
        assertFalse(rejectedHls.compatible)
        assertTrue(rejectedHls.reason.orEmpty().contains("SinkProtocolInfo"))
        val wildcard = capableDevice.copy(sinkProtocolInfo = setOf("http-get:*:video/*:*"))
        assertTrue(CastCompatibilityPolicy.evaluate(progressive, wildcard, now).compatible)
        val anyMime = capableDevice.copy(sinkProtocolInfo = setOf("http-get:*:*:*"))
        assertTrue(CastCompatibilityPolicy.evaluate(hls, anyMime, now).compatible)
    }

    @Test
    fun fetchDeviceReadsAvTransportScpdActions() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val description = """
                <root xmlns="urn:schemas-upnp-org:device-1-0">
                  <device>
                    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                    <friendlyName>Scpd Renderer</friendlyName>
                    <UDN>uuid:scpd-renderer</UDN>
                    <serviceList>
                      <service>
                        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                        <controlURL>/control/av</controlURL>
                        <SCPDURL>/av-scpd.xml</SCPDURL>
                      </service>
                    </serviceList>
                  </device>
                </root>
            """.trimIndent()
            val scpd = """
                <scpd xmlns="urn:schemas-upnp-org:service-1-0">
                  <actionList>
                    <action><name>SetAVTransportURI</name></action>
                    <action><name>Play</name></action>
                    <action><name>Pause</name></action>
                  </actionList>
                </scpd>
            """.trimIndent()
            server.enqueue(MockResponse().setResponseCode(200).setBody(description))
            server.enqueue(MockResponse().setResponseCode(200).setBody(scpd))
            val repository = DlnaRepository(OkHttpClient.Builder().build())
            val device = repository.fetchDevice(server.url("/desc.xml").toString())
            assertNotNull(device)
            val parsed = device!!
            assertEquals("uuid:scpd-renderer", parsed.udn)
            assertTrue(parsed.supportsAvTransportAction("Play"))
            assertFalse(parsed.supportsAvTransportAction("Seek"))
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun deviceCacheRespectsTtl() {
        var now = 0L
        val cache = DlnaDeviceCache(clockMillis = { now })
        val device = testDevice()
        cache.put(device, cacheMaxAgeSec = 10L)
        assertNotNull(cache.fresh(device.stableId))
        now = 9_000L
        assertNotNull(cache.fresh(device.stableId))
        now = 10_000L
        assertNull(cache.fresh(device.stableId))
        assertTrue(cache.snapshot().isEmpty())
    }
}
