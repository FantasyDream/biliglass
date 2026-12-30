package dev.biliglass.feature.video.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.biliglass.data.contract.OwnerDto
import dev.biliglass.data.contract.VideoDetailDto
import dev.biliglass.data.contract.VideoPageDto
import dev.biliglass.data.video.VideoExtras
import dev.biliglass.data.video.ViewPoint
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.playback.PlaybackSnapshot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class VideoTimelineTest {
    @get:Rule val rule = createComposeRule()

    private val video = VideoDetailUiState(
        playback = PlaybackSnapshot(cid = 7L, durationMs = 100_000),
        heat = VideoHeatCurve(25000L, listOf(0f, .4f, 1f, .2f)),
    )

    @Test fun chapterBarUsesSelectedPartBeforeEngineReadyAndKeepsSeekSeparate() {
        val seeks = mutableListOf<Long>()
        val state = video.copy(
            playback = PlaybackSnapshot(cid = 6L, durationMs = 10_000),
            detail = VideoDetailDto("BV1Test", 1L, 7L, "", "", OwnerDto(1L, "", null),
                listOf(VideoPageDto(7L, 1, "", 100L)), null),
            extras = VideoExtras(viewPoints = listOf(
                ViewPoint(0, 20_000, "目录", 2), ViewPoint(20_000, 100_000, "正文", 2),
            )),
        )
        rule.setContent {
            PlayerTimeline(state, emptyList(), null, true, {}, { seeks.add(it) }, compact = true)
        }
        rule.onNodeWithTag("player_chapter_bar").assertIsDisplayed().performTouchInput { click(center) }
        rule.onNodeWithTag("player_progress").assertIsDisplayed().performTouchInput { click(center) }
        rule.runOnIdle { assertEquals(listOf(20_000L, 50_000L), seeks) }
    }

    @Test fun heatChaptersAndSeekKeepSameOrderWhenControlsCollapse() {
        val visible = androidx.compose.runtime.mutableStateOf(true)
        val chapters = androidx.compose.runtime.mutableStateOf(true)
        val state = video.copy(extras = VideoExtras(viewPoints = listOf(
            ViewPoint(0, 50_000, "上篇", 2), ViewPoint(50_000, 100_000, "下篇", 2),
        )))
        val seeks = mutableListOf<Long>()
        rule.setContent {
            PlayerTimeline(state.copy(playbackPreferences = state.playbackPreferences.copy(showChapterBar = chapters.value)),
                emptyList(), null, visible.value, {}, { seeks.add(it) })
        }
        fun bounds(tag: String) = rule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val bar = bounds("player_chapter_bar")
        assertTrue(bounds("player_heat_chart").bottom <= bar.top)
        assertTrue(bar.bottom <= bounds("player_progress").top)
        rule.runOnIdle { visible.value = false }
        assertTrue(bounds("player_heat_chart").bottom <= bounds("player_chapter_bar").top)
        rule.onNodeWithTag("player_chapter_bar").performTouchInput { click(Offset(width * .75f, height / 2f)) }
        rule.runOnIdle {
            assertEquals(listOf(50_000L), seeks)
            chapters.value = false
        }
        rule.onNodeWithTag("player_chapter_bar").assertDoesNotExist()
        rule.onNodeWithTag("player_heat_chart").assertIsDisplayed()
    }

    @Test fun narrowChaptersAndTimestampGapsUseThePaintedEndBoundaries() {
        val seeks = mutableListOf<Long>()
        rule.setContent {
            ViewPointSegmentBar(listOf(
                NativeSegment(0, 2_000, "很长的开场章节标题"),
                NativeSegment(10_000, 60_000, "内容"),
                NativeSegment(60_000, 95_000, "片尾"),
            ), 100_000, { seeks.add(it) })
        }
        rule.onNodeWithTag("player_chapter_bar").assertHeightIsEqualTo(15.dp).performTouchInput {
            for (x in listOf(.01f, .05f, .61f, .99f)) click(Offset(width * x, height / 2f))
        }
        rule.runOnIdle { assertEquals(listOf(0L, 10_000L, 60_000L), seeks) }
    }

    @Test fun expandedTrackKeepsTransportCloseInBothLayouts() {
        val compact = androidx.compose.runtime.mutableStateOf(true)
        rule.setContent {
            PlayerTimeline(video, emptyList(), null, true, {}, {}, compact = compact.value)
        }
        rule.onNodeWithTag("player_progress").assertHeightIsEqualTo(12.dp)
        rule.runOnIdle { compact.value = false }
        rule.onNodeWithTag("player_progress").assertHeightIsEqualTo(14.dp)
    }

    @Test fun settingsRowsReturnToTheirParentWhileShortcutsCloseDirectly() {
        val controller = PlayerOverlayController(emptyList(), {}, {})
        controller.togglePanel(PlayerPanel.More)
        rule.setContent {
            SettingEntry("播放倍速", "1×", PlayerPanelIcons.Speed) {
                controller.openSetting(PlayerPanel.Speed)
            }
        }
        rule.onNodeWithText("1×").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(PlayerPanel.Speed, controller.activePanel)
            controller.backFromSetting()
            assertEquals(PlayerPanel.More, controller.activePanel)
            controller.openSetting(PlayerPanel.Captions)
            controller.openSetting(PlayerPanel.Subtitles)
            controller.backFromSetting()
            assertEquals(PlayerPanel.Captions, controller.activePanel)
            controller.backFromSetting()
            assertEquals(PlayerPanel.More, controller.activePanel)
            controller.closePanel()
            controller.togglePanel(PlayerPanel.Speed)
            controller.backFromSetting()
            assertEquals(PlayerPanel.None, controller.activePanel)
        }
    }

    @Test fun liftingFingerSlowsSeekAndCommitsOnce() {
        val seeks = mutableListOf<Long>()
        val modes = mutableListOf<Boolean>()
        rule.setContent {
            VideoTimeline(video, emptyList(), null, true, {}, { seeks.add(it) }, onPrecision = { modes.add(it) })
        }
        rule.onNodeWithTag("player_progress").performTouchInput {
            down(center)
            val lift = with(rule.density) { 52.dp.toPx() }
            moveTo(center - Offset(0f, lift))
            moveTo(center + Offset(width * .25f, -lift))
            up()
        }
        rule.runOnIdle {
            assertEquals(listOf(true, false), modes)
            assertEquals(1, seeks.size)
            assertTrue(seeks.single() in 54_500L..55_500L)
        }
    }

    @Test fun cancelledScrubDiscardsPreview() {
        var preview: Long? = null
        rule.setContent {
            VideoTimeline(video, emptyList(), null, true, { preview = it }, { fail("unexpected seek") })
        }
        rule.onNodeWithTag("player_progress").performTouchInput {
            down(center)
            moveTo(centerRight)
            cancel()
        }
        rule.runOnIdle { assertNull(preview) }
    }

    @Test fun mainProgressTapSeeksExactPositionWithoutChapterSnap() {
        val seeks = mutableListOf<Long>()
        val chapters = listOf(
            NativeSegment(0, 20_000, "目录"),
            NativeSegment(20_000, 60_000, "开机"),
            NativeSegment(60_000, 100_000, "屏幕"),
        )
        rule.setContent {
            VideoTimeline(video, emptyList(), null, true, {}, { seeks.add(it) }, chapters = chapters)
        }
        rule.onNodeWithTag("player_progress").performTouchInput {
            click(Offset(width * .5f, height / 2f))
        }
        rule.runOnIdle { assertEquals(listOf(50_000L), seeks) }
    }

    @Test fun tappingChapterBarJumpsToChapterStart() {
        val seeks = mutableListOf<Long>()
        val segments = listOf(
            NativeSegment(0, 20_000, "目录"),
            NativeSegment(20_000, 60_000, "开机"),
            NativeSegment(60_000, 100_000, "屏幕"),
        )
        rule.setContent {
            ViewPointSegmentBar(
                segments = segments,
                duration = 100_000,
                onSeek = { seeks.add(it) },
                modifier = Modifier.fillMaxWidth().height(15.dp),
            )
        }
        rule.onNodeWithTag("player_chapter_bar").performTouchInput {
            click(Offset(width * .5f, height / 2f))
        }
        rule.runOnIdle { assertEquals(listOf(20_000L), seeks) }
    }
}
