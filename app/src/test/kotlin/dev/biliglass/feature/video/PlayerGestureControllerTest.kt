package dev.biliglass.feature.video

import dev.biliglass.feature.video.player.GestureAction
import dev.biliglass.feature.video.player.GestureDragAxis
import dev.biliglass.feature.video.player.GesturePointerKind
import dev.biliglass.feature.video.player.PlayerGestureController
import dev.biliglass.feature.video.player.VerticalGestureRegion
import dev.biliglass.feature.video.player.dominantDragAxis
import dev.biliglass.feature.video.player.fullscreenGestureTarget
import dev.biliglass.feature.video.player.verticalGestureRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerGestureControllerTest {
    @Test
    fun doubleTapLeftRightCenterMapsToSeekAndPlayToggle() {
        val controller = PlayerGestureController(doubleTapSeekMs = 5_000L)
        assertEquals(GestureAction.SeekBy(-5_000L), controller.onDoubleTap(50f, 1_000f, isPlaying = true))
        assertEquals(GestureAction.SeekBy(5_000L), controller.onDoubleTap(950f, 1_000f, isPlaying = true))
        assertEquals(GestureAction.TogglePlay(true), controller.onDoubleTap(500f, 1_000f, isPlaying = true))
        // PiliPlus zones: left 25%, center 50%, right 25%.
        assertEquals(GestureAction.TogglePlay(true), controller.onDoubleTap(300f, 1_000f, isPlaying = true))
    }

    @Test
    fun doubleTapSectionsMatchPiliPlusBoundaryOwnership() {
        val controller = PlayerGestureController(doubleTapSeekMs = 10_000L)

        assertEquals(GestureAction.SeekBy(-10_000L), controller.onDoubleTap(249f, 1_000f, isPlaying = false))
        assertEquals(GestureAction.TogglePlay(false), controller.onDoubleTap(250f, 1_000f, isPlaying = false))
        assertEquals(GestureAction.TogglePlay(false), controller.onDoubleTap(749f, 1_000f, isPlaying = false))
        assertEquals(GestureAction.SeekBy(10_000L), controller.onDoubleTap(750f, 1_000f, isPlaying = false))
    }

    @Test
    fun disabledDoubleTapSeekAlwaysTogglesPlayback() {
        val controller = PlayerGestureController(doubleTapSeekEnabled = false)

        assertEquals(GestureAction.TogglePlay(false), controller.onDoubleTap(50f, 1_000f, isPlaying = false))
        assertEquals(GestureAction.TogglePlay(true), controller.onDoubleTap(500f, 1_000f, isPlaying = true))
        assertEquals(GestureAction.TogglePlay(false), controller.onDoubleTap(950f, 1_000f, isPlaying = false))
    }

    @Test
    fun invalidViewportTogglesControlsInsteadOfSeeking() {
        val controller = PlayerGestureController()

        assertEquals(GestureAction.ToggleControls, controller.onDoubleTap(50f, 0f, isPlaying = true))
        assertEquals(GestureAction.ToggleControls, controller.onDoubleTap(50f, Float.NaN, isPlaying = true))
    }

    @Test
    fun singleAndDoubleTapFollowMouseAndTouchSemantics() {
        val controller = PlayerGestureController(doubleTapSeekEnabled = false)

        assertEquals(GestureAction.TogglePlay(true), controller.onSingleTap(GesturePointerKind.Mouse, isPlaying = true))
        assertEquals(GestureAction.ToggleControls, controller.onSingleTap(GesturePointerKind.Touch, isPlaying = true))
        assertEquals(
            GestureAction.ToggleFullscreen,
            controller.onDoubleTap(950f, 1_000f, isPlaying = true, pointerKind = GesturePointerKind.Mouse),
        )
    }

    @Test
    fun invalidPointerCoordinatesDoNotTriggerSideSeekZones() {
        val controller = PlayerGestureController()

        listOf(-1f, 1_001f, Float.NaN, Float.POSITIVE_INFINITY).forEach { x ->
            assertEquals(GestureAction.ToggleControls, controller.onDoubleTap(x, 1_000f, isPlaying = true))
        }
    }

    @Test
    fun verticalGestureRegionsUseThreeZonesOnMobileAndVolumeOutsideDesktopCenter() {
        assertEquals(VerticalGestureRegion.Brightness, verticalGestureRegion(0f, 900f))
        assertEquals(VerticalGestureRegion.Brightness, verticalGestureRegion(299f, 900f))
        assertEquals(VerticalGestureRegion.Fullscreen, verticalGestureRegion(300f, 900f))
        assertEquals(VerticalGestureRegion.Fullscreen, verticalGestureRegion(599f, 900f))
        assertEquals(VerticalGestureRegion.Volume, verticalGestureRegion(600f, 900f))

        assertEquals(VerticalGestureRegion.Volume, verticalGestureRegion(299f, 900f, desktop = true))
        assertEquals(VerticalGestureRegion.Fullscreen, verticalGestureRegion(300f, 900f, desktop = true))
        assertEquals(VerticalGestureRegion.Volume, verticalGestureRegion(900f, 900f, desktop = true))
        assertEquals(VerticalGestureRegion.Fullscreen, verticalGestureRegion(Float.NaN, 900f, desktop = true))
    }

    @Test
    fun fullscreenVerticalDragHonorsDeadZoneDirectionAndReversePreference() {
        assertNull(fullscreenGestureTarget(-10f, 1_000f, isFullscreen = false))
        assertEquals(true, fullscreenGestureTarget(-60f, 1_000f, isFullscreen = false))
        assertNull(fullscreenGestureTarget(-60f, 1_000f, isFullscreen = true))
        assertEquals(false, fullscreenGestureTarget(60f, 1_000f, isFullscreen = true))
        assertEquals(false, fullscreenGestureTarget(-60f, 1_000f, isFullscreen = true, reverse = true))
        assertEquals(true, fullscreenGestureTarget(60f, 1_000f, isFullscreen = false, reverse = true))
        assertNull(fullscreenGestureTarget(0f, 1_000f, isFullscreen = false))
        assertNull(fullscreenGestureTarget(60f, 0f, isFullscreen = false))
    }

    @Test
    fun dominantDragAxisRequiresStrictThreeToOneOwnership() {
        assertNull(dominantDragAxis(30f, 10f))
        assertNull(dominantDragAxis(10f, 30f))
        assertEquals(GestureDragAxis.Horizontal, dominantDragAxis(31f, 10f))
        assertEquals(GestureDragAxis.Vertical, dominantDragAxis(10f, 31f))
        assertNull(dominantDragAxis(Float.NaN, 10f))
    }
}
