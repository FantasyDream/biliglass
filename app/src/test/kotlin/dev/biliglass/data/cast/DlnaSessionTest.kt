package dev.biliglass.data.cast

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DlnaSessionTest {
    private class FakeControlApi : DlnaControlApi {
        val calls = mutableListOf<String>()
        var setUriResult: DlnaSoapResult = DlnaSoapResult.Success("<ok/>")
        var playResult: DlnaSoapResult = DlnaSoapResult.Success("<ok/>")
        var pauseResult: DlnaSoapResult = DlnaSoapResult.Success("<ok/>")
        var stopResult: DlnaSoapResult = DlnaSoapResult.Success("<ok/>")
        var seekResult: DlnaSoapResult = DlnaSoapResult.Success("<ok/>")
        var transportResult: DlnaSoapResult = DlnaSoapResult.Success(
            "<Response><CurrentTransportState>PLAYING</CurrentTransportState></Response>",
        )
        var positionResult: DlnaSoapResult = DlnaSoapResult.Success(
            "<Response><RelTime>0:00:00</RelTime></Response>",
        )
        var volumeResult: DlnaSoapResult = DlnaSoapResult.Success("<ok/>")
        @Volatile var lastSeekMs: Long? = null

        override suspend fun setAvTransportUri(service: DlnaService, uri: String, metadata: String): DlnaSoapResult {
            calls.add("SetAVTransportURI:$uri")
            return setUriResult
        }

        override suspend fun play(service: DlnaService): DlnaSoapResult {
            calls.add("Play")
            return playResult
        }

        override suspend fun pause(service: DlnaService): DlnaSoapResult {
            calls.add("Pause")
            return pauseResult
        }

        override suspend fun stop(service: DlnaService): DlnaSoapResult {
            calls.add("Stop")
            return stopResult
        }

        override suspend fun seek(service: DlnaService, positionMs: Long): DlnaSoapResult {
            calls.add("Seek:$positionMs")
            lastSeekMs = positionMs
            return seekResult
        }

        override suspend fun getTransportInfo(service: DlnaService): DlnaSoapResult {
            calls.add("GetTransportInfo")
            return transportResult
        }

        override suspend fun getPositionInfo(service: DlnaService): DlnaSoapResult {
            calls.add("GetPositionInfo")
            return positionResult
        }

        override suspend fun setVolume(renderingService: DlnaService, volume: Int): DlnaSoapResult {
            calls.add("SetVolume:$volume")
            return volumeResult
        }
    }

    private fun testDevice(): DlnaDevice = DlnaDevice(
        udn = "uuid:tv-1",
        friendlyName = "客厅电视",
        location = "http://192.168.1.20:49152/desc.xml",
        controlUrl = "http://192.168.1.20:49152/upnp/control/AVTransport1",
        deviceType = SsdpParser.MEDIA_RENDERER_ST,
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

    private fun testResource(): CastResource = CastResource.create(
        contentId = "BV1TEST",
        title = "测试视频",
        uri = "http://192.168.1.2:8080/video.mp4",
        mimeType = "video/mp4",
        durationMs = 120_000L,
    )

    @Test
    fun connectPlayPauseSeekVolumeAndDisconnectHandover() = runTest {
        val api = FakeControlApi()
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertEquals(DlnaSessionPhase.Connected, session.state.value.phase)
        assertEquals("SetAVTransportURI:http://192.168.1.2:8080/video.mp4", api.calls.first())

        assertTrue(session.play() is DlnaCommandResult.Success)
        assertEquals(DlnaSessionPhase.Playing, session.state.value.phase)
        assertTrue(session.pause() is DlnaCommandResult.Success)
        assertEquals(DlnaSessionPhase.Paused, session.state.value.phase)
        assertTrue(session.seek(5_000L) is DlnaCommandResult.Success)
        assertEquals(5_000L, session.state.value.positionMs)
        assertTrue(session.setVolume(150) is DlnaCommandResult.Success)
        assertEquals("SetVolume:100", api.calls.last())

        api.transportResult = DlnaSoapResult.Success(
            "<Response><CurrentTransportState>PLAYING</CurrentTransportState></Response>",
        )
        api.positionResult = DlnaSoapResult.Success(
            "<Response><RelTime>0:00:07.500</RelTime><TrackDuration>0:02:00</TrackDuration></Response>",
        )
        val handover = session.disconnect()
        assertEquals("uuid:tv-1", handover.deviceUdn)
        assertEquals(7_500L, handover.positionMs)
        assertEquals(120_000L, handover.durationMs)
        assertTrue(handover.wasPlaying)
        assertTrue(handover.remoteStopped)
        assertEquals(DlnaSessionPhase.Disconnected, session.state.value.phase)
        assertTrue(api.calls.contains("Pause"))
        assertTrue(api.calls.contains("GetTransportInfo"))
        assertTrue(api.calls.contains("GetPositionInfo"))
    }

    @Test
    fun networkFailureReconnectsSameUdnAndRestoresLastPosition() = runTest {
        val api = FakeControlApi()
        val device = testDevice()
        val resolverCalls = mutableListOf<String>()
        val session = DlnaSession(
            initialDevice = device,
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            deviceResolver = { udn ->
                resolverCalls.add(udn)
                device
            },
            resourceProvider = { testResource() },
            reconnectPolicy = DlnaReconnectPolicy(
                maxAttempts = 3,
                baseDelayMillis = 100L,
                maxDelayMillis = 400L,
                multiplier = 2.0,
            ),
            clockMillis = { testScheduler.currentTime },
            pollingIntervalMillis = 0L,
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        api.positionResult = DlnaSoapResult.Success("<Response><RelTime>0:00:04.200</RelTime></Response>")
        assertTrue(session.syncPosition() is DlnaCommandResult.Success)
        assertEquals(4_200L, session.state.value.positionMs)

        api.positionResult = DlnaSoapResult.Failure(DlnaError.Network())
        val failed = session.syncPosition()
        assertTrue(failed is DlnaCommandResult.Failure)
        assertTrue((failed as DlnaCommandResult.Failure).recoverable)
        assertEquals(DlnaSessionPhase.Reconnecting, session.state.value.phase)
        assertEquals(1, session.state.value.attempt)
        assertEquals(100L, session.state.value.retryDelayMs)

        runCurrent()
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(listOf("uuid:tv-1"), resolverCalls)
        assertEquals(DlnaSessionPhase.Playing, session.state.value.phase)
        assertEquals(4_200L, api.lastSeekMs)
        assertEquals(4_200L, session.state.value.positionMs)
        assertFalse(session.state.value.canResume)
        assertTrue(api.calls.contains("Seek:4200"))
        assertEquals(
            "http://192.168.1.2:8080/video.mp4",
            api.calls.last { it.startsWith("SetAVTransportURI:") }.substringAfter("SetAVTransportURI:"),
        )
    }

    @Test
    fun reconnectGivesUpAfterMaxAttemptsAndOffersResume() = runTest {
        val api = FakeControlApi()
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            deviceResolver = { null },
            reconnectPolicy = DlnaReconnectPolicy(
                maxAttempts = 2,
                baseDelayMillis = 100L,
                maxDelayMillis = 200L,
                multiplier = 2.0,
            ),
            clockMillis = { testScheduler.currentTime },
            pollingIntervalMillis = 0L,
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        api.positionResult = DlnaSoapResult.Failure(DlnaError.Timeout())
        assertTrue(session.syncPosition() is DlnaCommandResult.Failure)
        assertEquals(DlnaSessionPhase.Reconnecting, session.state.value.phase)

        runCurrent()
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(DlnaSessionPhase.Reconnecting, session.state.value.phase)
        assertEquals(2, session.state.value.attempt)
        assertEquals(200L, session.state.value.retryDelayMs)

        advanceTimeBy(200L)
        runCurrent()
        assertEquals(DlnaSessionPhase.Disconnected, session.state.value.phase)
        assertTrue(session.state.value.canResume)
        assertTrue(session.state.value.message?.contains("未能重新发现同一接收端") == true)
    }

    @Test
    fun manualResumeAfterReconnectFailureRediscoversAndSeeksToLastPosition() = runTest {
        val api = FakeControlApi()
        val device = testDevice()
        var allowResolve = false
        val resolverCalls = mutableListOf<String>()
        val session = DlnaSession(
            initialDevice = device,
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            deviceResolver = { udn ->
                resolverCalls.add(udn)
                if (allowResolve) device else null
            },
            resourceProvider = { testResource() },
            reconnectPolicy = DlnaReconnectPolicy(
                maxAttempts = 1,
                baseDelayMillis = 100L,
                maxDelayMillis = 100L,
                multiplier = 2.0,
            ),
            clockMillis = { testScheduler.currentTime },
            pollingIntervalMillis = 0L,
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        api.positionResult = DlnaSoapResult.Success("<Response><RelTime>0:00:05.500</RelTime></Response>")
        assertTrue(session.syncPosition() is DlnaCommandResult.Success)
        api.positionResult = DlnaSoapResult.Failure(DlnaError.Timeout())
        assertTrue(session.syncPosition() is DlnaCommandResult.Failure)
        runCurrent()
        advanceTimeBy(100L)
        runCurrent()
        assertEquals(DlnaSessionPhase.Disconnected, session.state.value.phase)
        assertTrue(session.state.value.canResume)
        assertEquals(5_500L, session.state.value.positionMs)

        allowResolve = true
        assertTrue(session.play() is DlnaCommandResult.Success)
        assertEquals(DlnaSessionPhase.Playing, session.state.value.phase)
        assertEquals(5_500L, api.lastSeekMs)
        assertEquals(5_500L, session.state.value.positionMs)
        assertEquals(listOf("uuid:tv-1", "uuid:tv-1"), resolverCalls)
    }

    @Test
    fun incompatibleLocalResourceFailsWithoutControllingReceiver() = runTest {
        val api = FakeControlApi()
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = CastResource.create(
                contentId = "BV1TEST",
                title = "本地视频",
                uri = "file:///sdcard/Movies/a.mp4",
                mimeType = "video/mp4",
            ),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        val result = session.connect()
        assertTrue(result is DlnaCommandResult.Incompatible)
        assertTrue((result as DlnaCommandResult.Incompatible).reason.contains("本地"))
        assertEquals(DlnaSessionPhase.Failed, session.state.value.phase)
        assertFalse(session.state.value.canResume)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun soapFailureMarksSessionFailedForNonRecoverableErrors() = runTest {
        val api = FakeControlApi()
        api.setUriResult = DlnaSoapResult.Failure(DlnaError.SoapFault("714", "Illegal MIME-type"))
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        val result = session.connect()
        assertTrue(result is DlnaCommandResult.Failure)
        assertFalse((result as DlnaCommandResult.Failure).recoverable)
        assertEquals(DlnaSessionPhase.Failed, session.state.value.phase)
        assertEquals("Illegal MIME-type", session.state.value.message)
    }

    @Test
    fun switchResourceUpdatesReceiverAndResetsPosition() = runTest {
        val api = FakeControlApi()
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        assertTrue(session.seek(9_000L) is DlnaCommandResult.Success)
        assertEquals(9_000L, session.state.value.positionMs)

        val next = CastResource.create(
            contentId = "BV1NEXT",
            title = "下一集",
            uri = "http://192.168.1.2:8080/episode2.m3u8",
            mimeType = "application/vnd.apple.mpegurl",
            durationMs = 90_000L,
        )
        assertTrue(session.switchResource(next) is DlnaCommandResult.Success)
        assertEquals(DlnaSessionPhase.Connected, session.state.value.phase)
        assertEquals(0L, session.state.value.positionMs)
        assertEquals(90_000L, session.state.value.durationMs)
        assertEquals("SetAVTransportURI:http://192.168.1.2:8080/episode2.m3u8", api.calls.last())

        val incompatible = CastResource.create(
            contentId = "BV1LOCAL",
            title = "本地",
            uri = "file:///sdcard/local.mp4",
            mimeType = "video/mp4",
        )
        val rejected = session.switchResource(incompatible)
        assertTrue(rejected is DlnaCommandResult.Incompatible)
        assertEquals(DlnaSessionPhase.Connected, session.state.value.phase)
    }

    @Test
    fun disconnectDoesNotResumeLocalWhenRemoteStopCannotBeConfirmed() = runTest {
        val api = FakeControlApi()
        api.transportResult = DlnaSoapResult.Success(
            "<Response><CurrentTransportState>PLAYING</CurrentTransportState></Response>",
        )
        api.positionResult = DlnaSoapResult.Success(
            "<Response><RelTime>0:00:07.500</RelTime><TrackDuration>0:02:00</TrackDuration></Response>",
        )
        api.pauseResult = DlnaSoapResult.Failure(DlnaError.Network())
        api.stopResult = DlnaSoapResult.Failure(DlnaError.Network())
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)

        val handover = session.disconnect()
        assertEquals(7_500L, handover.positionMs)
        assertFalse(handover.remoteStopped)
        assertFalse(handover.wasPlaying)
        assertTrue(handover.reason.orEmpty().isNotBlank())
        assertEquals(DlnaSessionPhase.Disconnected, session.state.value.phase)
    }

    @Test
    fun disconnectDuringReconnectStopsRemoteAndResumesAtLastPosition() = runTest {
        val api = FakeControlApi()
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        api.positionResult = DlnaSoapResult.Success(
            "<Response><RelTime>0:00:04.200</RelTime></Response>",
        )
        assertTrue(session.syncPosition() is DlnaCommandResult.Success)
        api.positionResult = DlnaSoapResult.Failure(DlnaError.Network())
        assertTrue(session.syncPosition() is DlnaCommandResult.Failure)
        assertEquals(DlnaSessionPhase.Reconnecting, session.state.value.phase)
        assertEquals(4_200L, session.state.value.positionMs)

        api.pauseResult = DlnaSoapResult.Success("<ok/>")
        val handover = session.disconnect()
        assertEquals(4_200L, handover.positionMs)
        assertTrue(handover.remoteStopped)
        assertTrue(handover.wasPlaying)
        assertTrue(api.calls.contains("Pause"))
        assertEquals(DlnaSessionPhase.Disconnected, session.state.value.phase)
    }

    @Test
    fun disconnectTreatsPausedReceiverAsStoppedWithoutExtraControl() = runTest {
        val api = FakeControlApi()
        val session = DlnaSession(
            initialDevice = testDevice(),
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        api.transportResult = DlnaSoapResult.Success(
            "<Response><CurrentTransportState>PAUSED_PLAYBACK</CurrentTransportState></Response>",
        )
        api.pauseResult = DlnaSoapResult.Failure(DlnaError.SoapFault("701", "pause failed"))
        api.stopResult = DlnaSoapResult.Failure(DlnaError.SoapFault("701", "stop failed"))

        val handover = session.disconnect()
        assertTrue(handover.remoteStopped)
        assertFalse(handover.wasPlaying)
        assertTrue(api.calls.none { it == "Pause" || it == "Stop" })
        assertEquals(DlnaSessionPhase.Disconnected, session.state.value.phase)
    }

    @Test
    fun unsupportedScpdActionReturnsIncompatibleWithoutCallingReceiver() = runTest {
        val api = FakeControlApi()
        val device = testDevice().copy(
            avTransportActions = setOf("SetAVTransportURI", "Play", "Pause", "Stop"),
        )
        val session = DlnaSession(
            initialDevice = device,
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            pollingIntervalMillis = 0L,
            clockMillis = { testScheduler.currentTime },
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        val result = session.seek(5_000L)
        assertTrue(result is DlnaCommandResult.Incompatible)
        assertTrue((result as DlnaCommandResult.Incompatible).reason.contains("Seek"))
        assertTrue(api.calls.none { it.startsWith("Seek:") })
        assertEquals(DlnaSessionPhase.Playing, session.state.value.phase)
    }

    @Test
    fun reconnectWhilePausedRestoresPositionWithoutStartingPlayback() = runTest {
        val api = FakeControlApi()
        val device = testDevice()
        val session = DlnaSession(
            initialDevice = device,
            initialResource = testResource(),
            controlApi = api,
            scope = backgroundScope,
            deviceResolver = { device },
            resourceProvider = { testResource() },
            reconnectPolicy = DlnaReconnectPolicy(
                maxAttempts = 3,
                baseDelayMillis = 100L,
                maxDelayMillis = 400L,
                multiplier = 2.0,
            ),
            clockMillis = { testScheduler.currentTime },
            pollingIntervalMillis = 0L,
        )
        assertTrue(session.connect() is DlnaCommandResult.Success)
        assertTrue(session.play() is DlnaCommandResult.Success)
        assertTrue(session.seek(3_000L) is DlnaCommandResult.Success)
        assertTrue(session.pause() is DlnaCommandResult.Success)
        assertEquals(DlnaSessionPhase.Paused, session.state.value.phase)
        val playCallsBeforeDrop = api.calls.count { it == "Play" }

        api.positionResult = DlnaSoapResult.Failure(DlnaError.Network())
        assertTrue(session.syncPosition() is DlnaCommandResult.Failure)
        assertEquals(DlnaSessionPhase.Reconnecting, session.state.value.phase)
        runCurrent()
        advanceTimeBy(100L)
        runCurrent()

        assertEquals(DlnaSessionPhase.Paused, session.state.value.phase)
        assertEquals(3_000L, session.state.value.positionMs)
        assertEquals(3_000L, api.lastSeekMs)
        assertEquals(playCallsBeforeDrop, api.calls.count { it == "Play" })
        assertTrue(api.calls.any { it.startsWith("SetAVTransportURI:") })
    }
}
