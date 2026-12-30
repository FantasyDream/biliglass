package dev.biliglass.feature.video.player

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoShortcutsTest {
    private fun context(
        positionMs: Long = 20_000L,
        durationMs: Long = 120_000L,
        seekStepSeconds: Int = 5,
        playbackSpeed: Float = 1f,
        isPlaying: Boolean = true,
        temporarySpeedActive: Boolean = false,
        locked: Boolean = false,
        isFullscreen: Boolean = false,
    ) = PlaybackShortcutContext(
        positionMs = positionMs,
        durationMs = durationMs,
        seekStepSeconds = seekStepSeconds,
        playbackSpeed = playbackSpeed,
        isPlaying = isPlaying,
        temporarySpeedActive = temporarySpeedActive,
        locked = locked,
        isFullscreen = isFullscreen,
    )

    @Test fun commandMappingCoversPlaybackAndAccountKeys() {
        assertEquals(PlaybackShortcutCommand.TogglePlay, playbackShortcutCommand(KeyEvent.KEYCODE_SPACE, false))
        assertEquals(PlaybackShortcutCommand.ToggleFullscreen, playbackShortcutCommand(KeyEvent.KEYCODE_F, false))
        assertEquals(PlaybackShortcutCommand.ToggleFullscreen, playbackShortcutCommand(KeyEvent.KEYCODE_F, true))
        assertEquals(PlaybackShortcutCommand.Speed1, playbackShortcutCommand(KeyEvent.KEYCODE_1, true))
        assertEquals(PlaybackShortcutCommand.Speed2, playbackShortcutCommand(KeyEvent.KEYCODE_2, true))
        assertNull(playbackShortcutCommand(KeyEvent.KEYCODE_1, false))
        assertNull(playbackShortcutCommand(KeyEvent.KEYCODE_2, false))
        assertEquals(PlaybackShortcutCommand.Coin, playbackShortcutCommand(KeyEvent.KEYCODE_W, false))
        assertEquals(PlaybackShortcutCommand.Favorite, playbackShortcutCommand(KeyEvent.KEYCODE_E, false))
        assertEquals(PlaybackShortcutCommand.ViewLater, playbackShortcutCommand(KeyEvent.KEYCODE_T, false))
        assertEquals(PlaybackShortcutCommand.ViewLater, playbackShortcutCommand(KeyEvent.KEYCODE_V, true))
        assertEquals(PlaybackShortcutCommand.RelationMenu, playbackShortcutCommand(KeyEvent.KEYCODE_G, false))
        assertEquals(PlaybackShortcutCommand.TripleLike, playbackShortcutCommand(KeyEvent.KEYCODE_Q, false))
        assertEquals(PlaybackShortcutCommand.Triple, playbackShortcutCommand(KeyEvent.KEYCODE_R, true))
        assertNull(playbackShortcutCommand(KeyEvent.KEYCODE_Z, false))
    }

    @Test fun leftArrowShortPressSeeksBackByConfiguredStep() {
        val machine = VideoShortcutStateMachine()
        val down = machine.onKeyDown(PlaybackShortcutCommand.SeekBackward, repeated = false, context = context())
        assertTrue(down.handled)
        assertTrue(down.effects.isEmpty())

        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekBackward, context = context())
        assertTrue(up.handled)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.SeekTo(15_000L)), up.effects)
    }

    @Test fun leftArrowLongPressIgnoresKeyRepeatAndSeeksEveryHoldTick() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekBackward, repeated = false, context = context())
        val repeat = machine.onKeyDown(PlaybackShortcutCommand.SeekBackward, repeated = true, context = context())
        assertTrue(repeat.effects.isEmpty())
        assertTrue(machine.isLeftHeld)

        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.SeekTo(15_000L)),
            machine.onLeftHoldTick(context(positionMs = 19_000L)),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.SeekTo(10_000L)),
            machine.onLeftHoldTick(context(positionMs = 18_000L)),
        )
        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekBackward, context = context(positionMs = 18_000L))
        assertTrue(up.handled)
        assertTrue(up.effects.isEmpty())
        assertFalse(machine.isLeftHeld)
        assertTrue(machine.onLeftHoldTick(context()).isEmpty())
    }

    @Test fun leftArrowSeekClampsToDurationAndBoundary() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekBackward, repeated = false, context = context(positionMs = 3_000L))
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.SeekTo(0L)),
            machine.onKeyUp(PlaybackShortcutCommand.SeekBackward, context = context(positionMs = 3_000L)).effects,
        )

        val machineAtStart = VideoShortcutStateMachine()
        machineAtStart.onKeyDown(
            PlaybackShortcutCommand.SeekBackward,
            repeated = false,
            context = context(positionMs = 0L),
        )
        assertTrue(machineAtStart.onLeftHoldTick(context(positionMs = 0L)).isEmpty())
        assertTrue(machineAtStart.onKeyUp(PlaybackShortcutCommand.SeekBackward, context(positionMs = 0L)).effects.isEmpty())
    }

    @Test fun rightArrowShortPressCommitsForwardSeekOnRelease() {
        val machine = VideoShortcutStateMachine()
        val down = machine.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = false, context = context())
        assertTrue(down.handled)
        assertTrue(down.effects.isEmpty())
        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekForward, context(positionMs = 21_000L))
        assertTrue(up.handled)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.SeekTo(26_000L)), up.effects)
    }

    @Test fun rightArrowLongPressStartsTemporarySpeedAndRestoresOnRelease() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = false, context = context())
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.BeginTemporarySpeed),
            machine.onRightHoldThreshold(context(isPlaying = true)),
        )
        assertTrue(machine.onRightHoldThreshold(context(isPlaying = true)).isEmpty())
        assertTrue(
            machine.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = true, context = context(temporarySpeedActive = true))
                .effects.isEmpty(),
        )
        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekForward, context(temporarySpeedActive = true))
        assertTrue(up.handled)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.EndTemporarySpeed), up.effects)
    }

    @Test fun rightArrowLongPressWhilePausedFallsBackToSingleStep() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = false, context = context(isPlaying = false))
        assertTrue(machine.onRightHoldThreshold(context(isPlaying = false)).isEmpty())
        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekForward, context(isPlaying = false))
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.SeekTo(25_000L)), up.effects)
    }

    @Test fun rightArrowDoesNotOwnOrRestoreExistingTouchLongPressSpeed() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(
            PlaybackShortcutCommand.SeekForward,
            repeated = false,
            context = context(temporarySpeedActive = true),
        )
        assertTrue(machine.onRightHoldThreshold(context(temporarySpeedActive = true)).isEmpty())
        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekForward, context(temporarySpeedActive = true))
        assertTrue(up.handled)
        assertTrue(up.effects.isEmpty())
    }

    @Test fun cancelAndLockRestoreOnlyOwnedTemporarySpeedOnce() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = false, context = context())
        machine.onRightHoldThreshold(context())
        val locked = machine.onKeyDown(
            PlaybackShortcutCommand.TogglePlay,
            repeated = false,
            context = context(locked = true, temporarySpeedActive = true),
        )
        assertFalse(locked.handled)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.EndTemporarySpeed), locked.effects)
        assertTrue(machine.cancelHolds().isEmpty())

        val notOwned = VideoShortcutStateMachine()
        notOwned.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = false, context = context())
        assertTrue(notOwned.cancelHolds().isEmpty())
    }

    @Test fun lockingCancelsLeftHoldAndDisablesNonLockCommands() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekBackward, repeated = false, context = context())
        val blocked = machine.onKeyDown(
            PlaybackShortcutCommand.ToggleMute,
            repeated = false,
            context = context(locked = true),
        )
        assertFalse(blocked.handled)
        assertFalse(machine.isLeftHeld)
        assertFalse(machine.onKeyUp(PlaybackShortcutCommand.SeekBackward, context(locked = true)).handled)

        val unlock = machine.onKeyDown(
            PlaybackShortcutCommand.ToggleLock,
            repeated = false,
            context = context(locked = true),
        )
        assertTrue(unlock.handled)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.ToggleLock), unlock.effects)
    }

    @Test fun commaAndPeriodWalkPresetSpeedsAndStopAtBoundaries() {
        assertEquals(1.25f, stepPlaybackSpeed(1f, increase = true), 0.0001f)
        assertEquals(0.75f, stepPlaybackSpeed(1f, increase = false), 0.0001f)
        assertEquals(0.5f, stepPlaybackSpeed(0.25f, increase = true), 0.0001f)
        assertEquals(3f, stepPlaybackSpeed(4f, increase = false), 0.0001f)
        assertEquals(3f, stepPlaybackSpeed(3f, increase = true), 0.0001f)
        assertEquals(0.5f, stepPlaybackSpeed(0.5f, increase = false), 0.0001f)

        val machine = VideoShortcutStateMachine()
        val up = machine.onKeyDown(
            PlaybackShortcutCommand.SpeedUp,
            repeated = false,
            context = context(playbackSpeed = 1f),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.SetSpeed(1.25f, apply = true, announce = true)),
            up.effects,
        )
        val boundary = machine.onKeyDown(
            PlaybackShortcutCommand.SpeedUp,
            repeated = false,
            context = context(playbackSpeed = 3f),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.SetSpeed(3f, apply = false, announce = true)),
            boundary.effects,
        )
    }

    @Test fun speedStepKeysRestoreRightHoldBeforeApplyingFixedSpeed() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.SeekForward, repeated = false, context = context())
        machine.onRightHoldThreshold(context())
        val result = machine.onKeyDown(
            PlaybackShortcutCommand.Speed2,
            repeated = false,
            context = context(playbackSpeed = 2f, temporarySpeedActive = true),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.EndTemporarySpeed, ShortcutEffect.SetSpeed(2f)),
            result.effects,
        )
        assertTrue(machine.onKeyUp(PlaybackShortcutCommand.SeekForward, context()).effects.isEmpty())
    }

    @Test fun volumeKeysAdjustImmediatelyAndContinueOnlyUntilKeyUp() {
        val machine = VideoShortcutStateMachine()
        val down = machine.onKeyDown(
            PlaybackShortcutCommand.VolumeUp,
            repeated = false,
            context = context(),
        )
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.AdjustVolume(VolumeDirection.Raise)), down.effects)
        assertTrue(
            machine.onKeyDown(PlaybackShortcutCommand.VolumeUp, repeated = true, context = context())
                .effects.isEmpty(),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.AdjustVolume(VolumeDirection.Raise)),
            machine.onVolumeHoldTick(VolumeDirection.Raise),
        )
        assertTrue(machine.onKeyUp(PlaybackShortcutCommand.VolumeUp, context()).handled)
        assertTrue(machine.onVolumeHoldTick(VolumeDirection.Raise).isEmpty())

        val lower = machine.onKeyDown(
            PlaybackShortcutCommand.VolumeDown,
            repeated = false,
            context = context(),
        )
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.AdjustVolume(VolumeDirection.Lower)), lower.effects)
        machine.cancelHolds()
        assertTrue(machine.onVolumeHoldTick(VolumeDirection.Lower).isEmpty())
    }

    @Test fun mouseMiddleAndSecondaryToggleFullscreenAfterReleaseAndCancelClearsPending() {
        val machine = DesktopMouseStateMachine()
        val secondary = machine.press(PointerButton.Secondary, 10f, 10f, allowPrimary = false)
        assertTrue(secondary.handled)
        assertTrue(secondary.effects.isEmpty())
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.ToggleFullscreen),
            machine.release().effects,
        )

        val middle = machine.press(PointerButton.Middle, 10f, 10f, allowPrimary = false)
        assertTrue(middle.handled)
        assertTrue(machine.cancel())
        assertFalse(machine.isTracking)
        assertFalse(machine.release().handled)
    }

    @Test fun primaryMouseClickTogglesPlaybackOnlyWhenCapturedWithoutDrag() {
        val machine = DesktopMouseStateMachine()
        assertTrue(machine.press(PointerButton.Primary, 20f, 20f, allowPrimary = true).handled)
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.TogglePlay),
            machine.release().effects,
        )

        machine.press(PointerButton.Primary, 20f, 20f, allowPrimary = true)
        assertTrue(machine.move(80f, 20f).handled)
        assertTrue(machine.release().effects.isEmpty())

        val passthroughMachine = DesktopMouseStateMachine()
        assertFalse(passthroughMachine.press(PointerButton.Primary, 20f, 20f, allowPrimary = false).handled)
        assertFalse(passthroughMachine.release().handled)
    }

    @Test fun wheelVolumeStepsMatchDirectionAndClampMagnitude() {
        assertEquals(1, scrollVolumeSteps(-0.1f, 15))
        assertEquals(-1, scrollVolumeSteps(0.1f, 15))
        assertEquals(-15, scrollVolumeSteps(4_000f, 15))
        assertEquals(15, scrollVolumeSteps(-8_000f, 15))
        assertEquals(0, scrollVolumeSteps(0f, 15))
        assertEquals(0, scrollVolumeSteps(1f, 0))
    }

    @Test fun trackpadHorizontalPanSeeksAndVerticalPanChangesNormalizedVolume() {
        val horizontal = TrackpadPanStateMachine()
        horizontal.start(positionMs = 20_000L, volumeFraction = 0.5f)
        val seekEffects = horizontal.update(
            dx = 100f,
            dy = 0f,
            context = TrackpadPanContext(
                widthPx = 1_200f,
                heightPx = 800f,
                durationMs = 120_000L,
                relativeSlide = false,
                slideSeconds = 90,
                slidePercent = 90,
            ),
        )
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.SeekTo(27_500L)), seekEffects)
        horizontal.end()
        assertTrue(horizontal.update(100f, 0f, trackpadContext()).isEmpty())

        val vertical = TrackpadPanStateMachine()
        vertical.start(positionMs = 20_000L, volumeFraction = 0.5f)
        val volumeEffects = vertical.update(dx = 0f, dy = -100f, context = trackpadContext())
        assertEquals(1, volumeEffects.size)
        assertEquals(0.7f, (volumeEffects.single() as ShortcutEffect.SetVolumeFraction).fraction, 0.0001f)
    }

    @Test fun trackpadRelativePanUsesConfiguredSlidePercent() {
        val machine = TrackpadPanStateMachine()
        machine.start(positionMs = 60_000L, volumeFraction = 0.5f)
        val effects = machine.update(
            dx = -100f,
            dy = 0f,
            context = TrackpadPanContext(
                widthPx = 1_200f,
                heightPx = 800f,
                durationMs = 120_000L,
                relativeSlide = true,
                slideSeconds = 90,
                slidePercent = 50,
            ),
        )
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.SeekTo(55_000L)), effects)
    }


    @Test fun tripleShortPressLikesAndHoldThresholdTriggersTripleOnce() {
        val short = VideoShortcutStateMachine()
        assertTrue(short.onKeyDown(PlaybackShortcutCommand.TripleLike, repeated = false, context = context()).handled)
        assertTrue(short.isTriplePending)
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.Like),
            short.onKeyUp(PlaybackShortcutCommand.TripleLike, context()).effects,
        )

        val rShort = VideoShortcutStateMachine()
        rShort.onKeyDown(PlaybackShortcutCommand.Triple, repeated = false, context = context())
        assertTrue(rShort.onKeyUp(PlaybackShortcutCommand.Triple, context()).effects.isEmpty())

        val held = VideoShortcutStateMachine()
        held.onKeyDown(PlaybackShortcutCommand.Triple, repeated = false, context = context())
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.Triple), held.onTripleHoldThreshold())
        assertTrue(held.onTripleHoldThreshold().isEmpty())
        assertFalse(held.isTriplePending)
        assertTrue(held.onKeyUp(PlaybackShortcutCommand.Triple, context()).effects.isEmpty())
    }

    @Test fun anotherKeyCancelsPendingTripleWithoutFiringShortPressLike() {
        val machine = VideoShortcutStateMachine()
        machine.onKeyDown(PlaybackShortcutCommand.TripleLike, repeated = false, context = context())
        val coin = machine.onKeyDown(PlaybackShortcutCommand.Coin, repeated = false, context = context())
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.Coin), coin.effects)
        assertFalse(machine.isTriplePending)
        assertTrue(machine.onTripleHoldThreshold().isEmpty())
        assertTrue(machine.onKeyUp(PlaybackShortcutCommand.TripleLike, context()).effects.isEmpty())
    }

    @Test fun accountActionKeysEmitOneEffectAndIgnoreRepeatUntilRelease() {
        val machine = VideoShortcutStateMachine()
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.Coin),
            machine.onKeyDown(PlaybackShortcutCommand.Coin, repeated = false, context = context()).effects,
        )
        assertTrue(machine.onKeyDown(PlaybackShortcutCommand.Coin, repeated = true, context = context()).effects.isEmpty())
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.Favorite),
            machine.onKeyDown(PlaybackShortcutCommand.Favorite, repeated = false, context = context()).effects,
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.ViewLater),
            machine.onKeyDown(PlaybackShortcutCommand.ViewLater, repeated = false, context = context()).effects,
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.RelationMenu),
            machine.onKeyDown(PlaybackShortcutCommand.RelationMenu, repeated = false, context = context()).effects,
        )
    }

    @Test fun fullscreenShortcutGatesMatchPiliPlusWhileLockAlwaysAllowsUnlock() {
        val lockInline = VideoShortcutStateMachine().onKeyDown(
            PlaybackShortcutCommand.ToggleLock,
            repeated = false,
            context = context(isFullscreen = false),
        )
        assertTrue(lockInline.handled)
        assertTrue(lockInline.effects.isEmpty())

        val lockFullscreen = VideoShortcutStateMachine().onKeyDown(
            PlaybackShortcutCommand.ToggleLock,
            repeated = false,
            context = context(isFullscreen = true),
        )
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.ToggleLock), lockFullscreen.effects)

        val unlock = VideoShortcutStateMachine().onKeyDown(
            PlaybackShortcutCommand.ToggleLock,
            repeated = false,
            context = context(locked = true, isFullscreen = false),
        )
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.ToggleLock), unlock.effects)

        assertTrue(
            VideoShortcutStateMachine().onKeyDown(
                PlaybackShortcutCommand.EnterPictureInPicture,
                repeated = false,
                context = context(isFullscreen = true),
            ).effects.isEmpty(),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.EnterPictureInPicture),
            VideoShortcutStateMachine().onKeyDown(
                PlaybackShortcutCommand.EnterPictureInPicture,
                repeated = false,
                context = context(isFullscreen = false),
            ).effects,
        )
        assertTrue(
            VideoShortcutStateMachine().onKeyDown(
                PlaybackShortcutCommand.CapturePng,
                repeated = false,
                context = context(isFullscreen = false),
            ).effects.isEmpty(),
        )
        assertEquals(
            listOf<ShortcutEffect>(ShortcutEffect.CapturePng),
            VideoShortcutStateMachine().onKeyDown(
                PlaybackShortcutCommand.CapturePng,
                repeated = false,
                context = context(isFullscreen = true),
            ).effects,
        )
    }


    @Test fun fullscreenKeyWhileLockedInFullscreenUnlocksAndExitsTogether() {
        val machine = VideoShortcutStateMachine()
        val down = machine.onKeyDown(
            PlaybackShortcutCommand.ToggleFullscreen,
            repeated = false,
            context = context(locked = true, isFullscreen = true),
        )
        assertTrue(down.handled)
        assertEquals(
            listOf<ShortcutEffect>(
                ShortcutEffect.ToggleLock,
                ShortcutEffect.ToggleFullscreen,
            ),
            down.effects,
        )

        val inline = VideoShortcutStateMachine().onKeyDown(
            PlaybackShortcutCommand.ToggleFullscreen,
            repeated = false,
            context = context(locked = true, isFullscreen = false),
        )
        assertFalse(inline.handled)
    }

    @Test fun leftArrowWithoutDurationStillPairsDownAndUpEvents() {
        val machine = VideoShortcutStateMachine()
        val noDuration = context(durationMs = 0L)
        assertTrue(machine.onKeyDown(PlaybackShortcutCommand.SeekBackward, repeated = false, context = noDuration).handled)
        val up = machine.onKeyUp(PlaybackShortcutCommand.SeekBackward, context = noDuration)
        assertTrue(up.handled)
        assertTrue(up.effects.isEmpty())
        assertFalse(machine.isLeftHeld)
    }

    @Test fun mouseReleaseKeepsClickGuardAcrossBacktrackingAndButtons() {
        val machine = DesktopMouseStateMachine()
        assertTrue(machine.press(PointerButton.Primary, 100f, 100f, allowPrimary = true).handled)
        assertTrue(machine.move(110f, 105f).handled)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.TogglePlay), machine.release().effects)

        machine.press(PointerButton.Primary, 100f, 100f, allowPrimary = true)
        assertTrue(machine.move(200f, 100f).handled)
        assertTrue(machine.move(100f, 100f).handled)
        assertTrue(machine.release().effects.isEmpty())

        machine.press(PointerButton.Secondary, 0f, 0f, allowPrimary = false)
        machine.move(500f, 500f)
        assertEquals(listOf<ShortcutEffect>(ShortcutEffect.ToggleFullscreen), machine.release().effects)
    }

    @Test fun trackpadPanRespectsSeekAndVolumeGesturePreferences() {
        val noSeek = TrackpadPanStateMachine()
        noSeek.start(positionMs = 20_000L, volumeFraction = 0.5f)
        assertTrue(
            noSeek.update(
                dx = 100f,
                dy = 0f,
                context = trackpadContext().copy(seekEnabled = false),
            ).isEmpty(),
        )

        val noVolume = TrackpadPanStateMachine()
        noVolume.start(positionMs = 20_000L, volumeFraction = 0.5f)
        assertTrue(
            noVolume.update(
                dx = 0f,
                dy = -100f,
                context = trackpadContext().copy(volumeEnabled = false),
            ).isEmpty(),
        )
    }

    private fun trackpadContext() = TrackpadPanContext(
        widthPx = 1_200f,
        heightPx = 1_000f,
        durationMs = 120_000L,
        relativeSlide = false,
        slideSeconds = 90,
        slidePercent = 90,
    )
}
