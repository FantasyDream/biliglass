package dev.biliglass.feature.live

import dev.biliglass.data.live.LivePlayInfo
import dev.biliglass.data.live.LiveQualityOption
import dev.biliglass.data.live.LiveStreamVariant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LivePlayerPolicyTest {
    @Test
    fun playerGainUsesFortyIntervalsAndClampsInvalidInput() {
        for (step in 0..40) {
            val gain = (100 + 5 * step) / 100f
            assertEquals(gain, quantizeLivePlayerVolumeBoost(gain))
        }
        assertEquals(1f, quantizeLivePlayerVolumeBoost(Float.NaN))
        assertEquals(1f, quantizeLivePlayerVolumeBoost(-1f))
        assertEquals(1.35f, quantizeLivePlayerVolumeBoost(1.34f))
        assertEquals(3f, quantizeLivePlayerVolumeBoost(4f))
    }

    @Test
    fun qualitiesKeepDeclaredOrderAndDisableUnsupportedChoices() {
        val variant = variant(
            index = 0,
            currentQn = 150,
            acceptQns = listOf(80, 150),
            urls = listOf("https://a.example/live.flv"),
        )
        val state = LiveRoomUiState(
            playInfo = LivePlayInfo(
                roomId = 1L,
                uid = 2L,
                liveStatus = 1,
                qualities = listOf(
                    LiveQualityOption(80, "流畅"),
                    LiveQualityOption(150, "高清"),
                    LiveQualityOption(250, "超清"),
                    LiveQualityOption(400, "蓝光"),
                ),
            ),
            variants = listOf(variant),
        )

        val choices = livePlayerQualityChoices(state)

        assertEquals(listOf(80, 150, 250, 400), choices.map { it.qn })
        assertEquals(listOf(true, true, false, false), choices.map { it.available })
        assertTrue(livePlayerQualityChoices(state.copy(selectedQuality = 400)).last().available)
    }

    @Test
    fun qualitiesFallBackToVariantQnValuesWhenPlayInfoDoesNotDeclareThem() {
        val state = LiveRoomUiState(
            variants = listOf(
                variant(0, currentQn = 10000, acceptQns = listOf(400, 10000)),
                variant(1, currentQn = 150, acceptQns = listOf(150)),
            ),
        )

        val choices = livePlayerQualityChoices(state)

        assertEquals(listOf(10000, 400, 150), choices.map { it.qn })
        assertEquals(listOf("原画", "蓝光", "高清"), choices.map { it.label })
        assertTrue(choices.all { it.available })
    }

    @Test
    fun lineGroupsExposeProtocolFormatCodecAndEveryEndpoint() {
        val variants = listOf(
            variant(
                index = 0,
                protocol = "http_stream",
                format = "flv",
                codec = "avc",
                urls = listOf("https://a.example/live.flv", "http://b.example:8080/backup.flv"),
            ),
            variant(
                index = 1,
                protocol = "http_stream",
                format = "hls",
                codec = "hevc",
                urls = listOf("https://c.example/index.m3u8"),
            ),
            variant(
                index = 2,
                protocol = "hls",
                format = "fmp4",
                codec = " ",
                urls = listOf("https://d.example/live"),
            ),
        )

        val groups = buildLiveLineGroups(variants)

        assertEquals(listOf("http_stream", "hls"), groups.map { it.protocolName })
        assertEquals(listOf("flv", "hls"), groups.first().formats.map { it.formatName })
        val flvCodec = groups.first().formats.first().codecs.single()
        assertEquals("avc", flvCodec.codecName)
        assertEquals(listOf("a.example", "b.example"), flvCodec.endpoints.map { it.host })
        assertEquals(listOf(true, false), flvCodec.endpoints.map { it.isPrimary })
        assertEquals(listOf(0, 1), flvCodec.endpoints.map { it.urlIndex })
        assertEquals("unknown", groups.last().formats.single().codecs.single().codecName)
    }

    @Test
    fun gestureRegionsSplitThePlayerIntoThreeEqualTargets() {
        assertEquals(LiveGestureRegion.Brightness, liveGestureRegion(20f, 300f))
        assertEquals(LiveGestureRegion.Center, liveGestureRegion(150f, 300f))
        assertEquals(LiveGestureRegion.Volume, liveGestureRegion(280f, 300f))
        assertEquals(LiveGestureRegion.Center, liveGestureRegion(40f, 0f))
    }

    @Test
    fun fullscreenGestureRequiresThresholdAndNeverRepeatsCurrentState() {
        assertNull(liveFullscreenGestureTarget(deltaY = -30f, height = 1000f, isFullscreen = false))
        assertEquals(true, liveFullscreenGestureTarget(deltaY = -100f, height = 1000f, isFullscreen = false))
        assertEquals(false, liveFullscreenGestureTarget(deltaY = 100f, height = 1000f, isFullscreen = true))
        assertNull(liveFullscreenGestureTarget(deltaY = -100f, height = 1000f, isFullscreen = true))
        assertNull(liveFullscreenGestureTarget(deltaY = -100f, height = 1000f, isFullscreen = false, reverse = true))
        assertEquals(false, liveFullscreenGestureTarget(deltaY = -100f, height = 1000f, isFullscreen = true, reverse = true))
        assertEquals(true, liveFullscreenGestureTarget(deltaY = 100f, height = 1000f, isFullscreen = false, reverse = true))
    }

    @Test
    fun preferredVariantMatchesPersistedProtocolFormatAndCodec() {
        val variant = variant(0, protocol = "http_stream", format = "flv", codec = "avc")
        val settings = LiveSettingsData(
            preferredProtocol = "HTTP_STREAM",
            preferredFormat = "flv",
            preferredCodec = "AVC",
        )

        assertTrue(liveVariantMatchesPreference(variant, settings))
        assertFalse(liveVariantMatchesPreference(variant.copy(formatName = "hls"), settings))
        assertFalse(liveVariantMatchesPreference(variant, LiveSettingsData()))
    }

    @Test
    fun playerInfoSummarizesPlaybackAndSelectedEndpoint() {
        val variant = variant(0, currentQn = 150, acceptQns = listOf(150), urls = listOf("https://a.example/live.flv", "https://b.example/live.flv"))
        val state = LiveRoomUiState(
            variants = listOf(variant),
            selectedVariantIndex = 0,
            selectedUrlIndex = 1,
            selectedQuality = 150,
            isPlaying = true,
        )

        val info = livePlayerInfoItems(state).associate { it.title to it.value }

        assertEquals("直播中", info["播放状态"])
        assertEquals("高清", info["当前清晰度"])
        assertEquals("HTTP_STREAM · FLV", info["协议与封装"])
        assertEquals("AVC", info["编码"])
        assertEquals("b.example", info["当前地址"])
        assertEquals("0 条", info["备用地址"])
    }

    @Test
    fun formattersHandleElapsedTimeAndCompactCounts() {
        assertEquals("00:00", formatLiveElapsed(0))
        assertEquals("01:05", formatLiveElapsed(65))
        assertEquals("01:01:01", formatLiveElapsed(3661))
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("9999", formatLiveCompactCount(9_999))
            assertEquals("1.0万", formatLiveCompactCount(10_000))
            assertEquals("1.2亿", formatLiveCompactCount(123_456_789))
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    private fun variant(
        index: Int,
        protocol: String = "http_stream",
        format: String = "flv",
        codec: String = "avc",
        currentQn: Int = 150,
        acceptQns: List<Int> = listOf(150),
        urls: List<String> = listOf("https://a.example/live.flv"),
    ) = LiveStreamVariant(
        index = index,
        protocolName = protocol,
        formatName = format,
        codecName = codec,
        currentQn = currentQn,
        acceptQns = acceptQns,
        urls = urls,
        urlLines = emptyList(),
    )
}
