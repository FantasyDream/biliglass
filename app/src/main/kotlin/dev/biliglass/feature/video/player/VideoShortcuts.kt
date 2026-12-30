package dev.biliglass.feature.video.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import dev.biliglass.feature.video.VideoDetailUiState
import dev.biliglass.feature.video.VideoDetailViewModel
import dev.biliglass.playback.PlaybackState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val SEEK_HOLD_DELAY_MS = 200L
private const val TRIPLE_HOLD_DELAY_MS = 200L
private const val VOLUME_HOLD_REPEAT_MS = 150L
private const val MOUSE_DRAG_SLOP_PX = 12f
private const val WHEEL_VOLUME_DENOMINATOR = 4_000f
private const val SPEED_EPSILON = 0.0001f

internal val DEFAULT_PLAYBACK_SPEED_PRESETS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f)

internal enum class PlaybackShortcutCommand {
    TogglePlay,
    ToggleFullscreen,
    ToggleDanmaku,
    EnterPictureInPicture,
    ToggleLock,
    ToggleMute,
    CapturePng,
    AcceptOrSendDanmaku,
    PreviousPage,
    NextPage,
    SpeedDown,
    SpeedUp,
    Speed1,
    Speed2,
    SeekBackward,
    SeekForward,
    VolumeUp,
    VolumeDown,
    Coin,
    Favorite,
    ViewLater,
    RelationMenu,
    TripleLike,
    Triple,
}

internal enum class VolumeDirection(val adjust: Int) {
    Raise(AudioManager.ADJUST_RAISE),
    Lower(AudioManager.ADJUST_LOWER),
}

internal sealed interface ShortcutEffect {
    data class SeekTo(val positionMs: Long) : ShortcutEffect
    data class SetSpeed(
        val speed: Float,
        val apply: Boolean = true,
        val announce: Boolean = true,
    ) : ShortcutEffect
    data class AdjustVolume(val direction: VolumeDirection) : ShortcutEffect
    data class SetVolumeFraction(val fraction: Float) : ShortcutEffect
    data class ShowHint(val text: String) : ShortcutEffect
    data object TogglePlay : ShortcutEffect
    data object ToggleFullscreen : ShortcutEffect
    data object ToggleDanmaku : ShortcutEffect
    data object EnterPictureInPicture : ShortcutEffect
    data object ToggleLock : ShortcutEffect
    data object ToggleMute : ShortcutEffect
    data object CapturePng : ShortcutEffect
    data object AcceptOrSendDanmaku : ShortcutEffect
    data object PreviousPage : ShortcutEffect
    data object NextPage : ShortcutEffect
    data object BeginTemporarySpeed : ShortcutEffect
    data object EndTemporarySpeed : ShortcutEffect
    data object Coin : ShortcutEffect
    data object Favorite : ShortcutEffect
    data object ViewLater : ShortcutEffect
    data object RelationMenu : ShortcutEffect
    data object Triple : ShortcutEffect
    data object Like : ShortcutEffect
}

internal data class PlaybackShortcutContext(
    val positionMs: Long,
    val durationMs: Long,
    val seekStepSeconds: Int,
    val playbackSpeed: Float,
    val isPlaying: Boolean,
    val temporarySpeedActive: Boolean,
    val locked: Boolean = false,
    val isFullscreen: Boolean = false,
)

internal data class ShortcutResult(
    val handled: Boolean,
    val effects: List<ShortcutEffect> = emptyList(),
)

internal fun playbackShortcutCommand(keyCode: Int, shiftPressed: Boolean): PlaybackShortcutCommand? = when (keyCode) {
    KeyEvent.KEYCODE_SPACE -> PlaybackShortcutCommand.TogglePlay
    KeyEvent.KEYCODE_F -> PlaybackShortcutCommand.ToggleFullscreen
    KeyEvent.KEYCODE_D -> PlaybackShortcutCommand.ToggleDanmaku
    KeyEvent.KEYCODE_P -> PlaybackShortcutCommand.EnterPictureInPicture
    KeyEvent.KEYCODE_L -> PlaybackShortcutCommand.ToggleLock
    KeyEvent.KEYCODE_M -> PlaybackShortcutCommand.ToggleMute
    KeyEvent.KEYCODE_S -> PlaybackShortcutCommand.CapturePng
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> PlaybackShortcutCommand.AcceptOrSendDanmaku
    KeyEvent.KEYCODE_LEFT_BRACKET -> PlaybackShortcutCommand.PreviousPage
    KeyEvent.KEYCODE_RIGHT_BRACKET -> PlaybackShortcutCommand.NextPage
    KeyEvent.KEYCODE_COMMA -> PlaybackShortcutCommand.SpeedDown
    KeyEvent.KEYCODE_PERIOD -> PlaybackShortcutCommand.SpeedUp
    KeyEvent.KEYCODE_1 -> if (shiftPressed) PlaybackShortcutCommand.Speed1 else null
    KeyEvent.KEYCODE_2 -> if (shiftPressed) PlaybackShortcutCommand.Speed2 else null
    KeyEvent.KEYCODE_DPAD_LEFT -> PlaybackShortcutCommand.SeekBackward
    KeyEvent.KEYCODE_DPAD_RIGHT -> PlaybackShortcutCommand.SeekForward
    KeyEvent.KEYCODE_DPAD_UP -> PlaybackShortcutCommand.VolumeUp
    KeyEvent.KEYCODE_DPAD_DOWN -> PlaybackShortcutCommand.VolumeDown
    KeyEvent.KEYCODE_W -> PlaybackShortcutCommand.Coin
    KeyEvent.KEYCODE_E -> PlaybackShortcutCommand.Favorite
    KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_V -> PlaybackShortcutCommand.ViewLater
    KeyEvent.KEYCODE_G -> PlaybackShortcutCommand.RelationMenu
    // Q retains PiliPlus's short-press Like fallback; R only arms the triple hold.
    KeyEvent.KEYCODE_Q -> PlaybackShortcutCommand.TripleLike
    KeyEvent.KEYCODE_R -> PlaybackShortcutCommand.Triple
    else -> null
}

internal fun stepPlaybackSpeed(
    current: Float,
    increase: Boolean,
    presets: List<Float> = DEFAULT_PLAYBACK_SPEED_PRESETS,
): Float {
    if (!current.isFinite()) return 1f
    return if (increase) {
        presets.filter { it > current }.minOrNull() ?: current
    } else {
        presets.filter { it < current }.maxOrNull() ?: current
    }
}

internal fun scrollVolumeSteps(scrollDeltaY: Float, maxVolume: Int): Int {
    if (!scrollDeltaY.isFinite() || abs(scrollDeltaY) < 0.01f || maxVolume <= 0) return 0
    val magnitude = (abs(scrollDeltaY) * maxVolume / WHEEL_VOLUME_DENOMINATOR)
        .roundToInt()
        .coerceIn(1, maxVolume)
    return if (scrollDeltaY > 0f) -magnitude else magnitude
}

internal class VideoShortcutStateMachine {
    private data class LeftSeekHold(
        val startMs: Long,
        var targetMs: Long,
        var ticked: Boolean = false,
    )

    private var leftHold: LeftSeekHold? = null
    private var rightHeld = false
    private var rightSuppressed = false
    private var rightOwnsTemporarySpeed = false
    private var volumeDirection: VolumeDirection? = null
    private var tripleHeld = false
    private var tripleTriggered = false
    private var tripleShortEffect: ShortcutEffect? = null

    val isLeftHeld: Boolean get() = leftHold != null
    val isRightThresholdPending: Boolean get() = rightHeld && !rightSuppressed && !rightOwnsTemporarySpeed
    val isVolumeHeld: Boolean get() = volumeDirection != null
    val isTriplePending: Boolean get() = tripleHeld && !tripleTriggered

    fun onKeyDown(
        command: PlaybackShortcutCommand,
        repeated: Boolean,
        context: PlaybackShortcutContext,
    ): ShortcutResult {
        if (context.locked && command == PlaybackShortcutCommand.ToggleFullscreen && context.isFullscreen) {
            val effects = cancelHolds().toMutableList()
            if (!repeated) {
                effects += ShortcutEffect.ToggleLock
                effects += ShortcutEffect.ToggleFullscreen
            }
            return ShortcutResult(handled = true, effects = effects)
        }
        if (context.locked && command != PlaybackShortcutCommand.ToggleLock) {
            return ShortcutResult(handled = false, effects = cancelHolds())
        }
        if (command != PlaybackShortcutCommand.TripleLike &&
            command != PlaybackShortcutCommand.Triple &&
            tripleHeld
        ) {
            tripleHeld = false
            tripleTriggered = false
            tripleShortEffect = null
        }
        return when (command) {
            PlaybackShortcutCommand.SeekBackward -> {
                if (!repeated && leftHold == null) {
                    leftHold = LeftSeekHold(context.positionMs, context.positionMs)
                }
                ShortcutResult(handled = true)
            }
            PlaybackShortcutCommand.SeekForward -> {
                if (!repeated && !rightHeld) {
                    rightHeld = true
                    rightSuppressed = context.temporarySpeedActive
                    rightOwnsTemporarySpeed = false
                }
                ShortcutResult(handled = true)
            }
            PlaybackShortcutCommand.VolumeUp,
            PlaybackShortcutCommand.VolumeDown,
            -> {
                val direction = if (command == PlaybackShortcutCommand.VolumeUp) VolumeDirection.Raise else VolumeDirection.Lower
                if (repeated || volumeDirection != null) {
                    ShortcutResult(handled = true)
                } else {
                    volumeDirection = direction
                    ShortcutResult(handled = true, effects = listOf(ShortcutEffect.AdjustVolume(direction)))
                }
            }
            PlaybackShortcutCommand.SpeedDown,
            PlaybackShortcutCommand.SpeedUp,
            -> {
                if (repeated || context.temporarySpeedActive || rightOwnsTemporarySpeed) {
                    ShortcutResult(handled = true)
                } else {
                    val next = stepPlaybackSpeed(
                        current = context.playbackSpeed,
                        increase = command == PlaybackShortcutCommand.SpeedUp,
                    )
                    val changed = abs(next - context.playbackSpeed) >= SPEED_EPSILON
                    ShortcutResult(
                        handled = true,
                        effects = listOf(ShortcutEffect.SetSpeed(next, apply = changed, announce = true)),
                    )
                }
            }
            PlaybackShortcutCommand.Speed1,
            PlaybackShortcutCommand.Speed2,
            -> {
                if (repeated) return ShortcutResult(handled = true)
                val target = if (command == PlaybackShortcutCommand.Speed1) 1f else 2f
                val effects = if (rightOwnsTemporarySpeed) {
                    rightHeld = false
                    rightSuppressed = false
                    rightOwnsTemporarySpeed = false
                    listOf(ShortcutEffect.EndTemporarySpeed, ShortcutEffect.SetSpeed(target, announce = true))
                } else {
                    listOf(ShortcutEffect.SetSpeed(target, announce = true))
                }
                ShortcutResult(handled = true, effects = effects)
            }
            PlaybackShortcutCommand.TripleLike,
            PlaybackShortcutCommand.Triple,
            -> {
                if (!repeated && !tripleHeld) {
                    tripleHeld = true
                    tripleTriggered = false
                    tripleShortEffect = if (command == PlaybackShortcutCommand.TripleLike) {
                        ShortcutEffect.Like
                    } else {
                        null
                    }
                }
                ShortcutResult(handled = true)
            }
            PlaybackShortcutCommand.ToggleLock -> {
                val effects = cancelHolds().toMutableList()
                if (!repeated && (context.locked || context.isFullscreen)) effects += ShortcutEffect.ToggleLock
                ShortcutResult(handled = true, effects = effects)
            }
            else -> {
                if (repeated) {
                    ShortcutResult(handled = true)
                } else {
                    val effect = when (command) {
                        PlaybackShortcutCommand.TogglePlay -> ShortcutEffect.TogglePlay
                        PlaybackShortcutCommand.ToggleFullscreen -> ShortcutEffect.ToggleFullscreen
                        PlaybackShortcutCommand.ToggleDanmaku -> ShortcutEffect.ToggleDanmaku
                        PlaybackShortcutCommand.EnterPictureInPicture ->
                            ShortcutEffect.EnterPictureInPicture.takeIf { !context.isFullscreen }
                        PlaybackShortcutCommand.ToggleMute -> ShortcutEffect.ToggleMute
                        PlaybackShortcutCommand.CapturePng ->
                            ShortcutEffect.CapturePng.takeIf { context.isFullscreen }
                        PlaybackShortcutCommand.AcceptOrSendDanmaku -> ShortcutEffect.AcceptOrSendDanmaku
                        PlaybackShortcutCommand.PreviousPage -> ShortcutEffect.PreviousPage
                        PlaybackShortcutCommand.NextPage -> ShortcutEffect.NextPage
                        PlaybackShortcutCommand.Coin -> ShortcutEffect.Coin
                        PlaybackShortcutCommand.Favorite -> ShortcutEffect.Favorite
                        PlaybackShortcutCommand.ViewLater -> ShortcutEffect.ViewLater
                        PlaybackShortcutCommand.RelationMenu -> ShortcutEffect.RelationMenu
                        PlaybackShortcutCommand.TripleLike,
                        PlaybackShortcutCommand.Triple,
                        -> null
                    }
                    ShortcutResult(handled = true, effects = listOfNotNull(effect))
                }
            }
        }
    }

    fun onKeyUp(
        command: PlaybackShortcutCommand,
        context: PlaybackShortcutContext,
    ): ShortcutResult = when (command) {
        PlaybackShortcutCommand.SeekBackward -> {
            val hold = leftHold ?: return ShortcutResult(handled = false)
            leftHold = null
            val effects = if (!hold.ticked && context.durationMs > 0L) {
                listOf(ShortcutEffect.SeekTo((hold.startMs - seekStepMs(context)).coerceIn(0L, context.durationMs)))
            } else {
                emptyList()
            }
            ShortcutResult(handled = true, effects = effects)
        }
        PlaybackShortcutCommand.SeekForward -> {
            if (!rightHeld) return ShortcutResult(handled = false)
            val ownsSpeed = rightOwnsTemporarySpeed
            val suppressed = rightSuppressed || context.temporarySpeedActive
            rightHeld = false
            rightSuppressed = false
            rightOwnsTemporarySpeed = false
            when {
                ownsSpeed -> ShortcutResult(handled = true, effects = listOf(ShortcutEffect.EndTemporarySpeed))
                suppressed -> ShortcutResult(handled = true)
                context.durationMs > 0L -> {
                    val target = (context.positionMs + seekStepMs(context)).coerceIn(0L, context.durationMs)
                    ShortcutResult(handled = true, effects = listOf(ShortcutEffect.SeekTo(target)))
                }
                else -> ShortcutResult(handled = true)
            }
        }
        PlaybackShortcutCommand.VolumeUp -> {
            if (volumeDirection != VolumeDirection.Raise) return ShortcutResult(handled = false)
            volumeDirection = null
            ShortcutResult(handled = true)
        }
        PlaybackShortcutCommand.VolumeDown -> {
            if (volumeDirection != VolumeDirection.Lower) return ShortcutResult(handled = false)
            volumeDirection = null
            ShortcutResult(handled = true)
        }
        PlaybackShortcutCommand.TripleLike,
        PlaybackShortcutCommand.Triple,
        -> {
            if (!tripleHeld) return ShortcutResult(handled = false)
            val effect = tripleShortEffect.takeIf { !tripleTriggered }
            tripleHeld = false
            tripleTriggered = false
            tripleShortEffect = null
            ShortcutResult(handled = true, effects = listOfNotNull(effect))
        }
        else -> ShortcutResult(handled = false)
    }

    fun onLeftHoldTick(context: PlaybackShortcutContext): List<ShortcutEffect> {
        val hold = leftHold ?: return emptyList()
        if (context.durationMs <= 0L) return emptyList()
        val previous = hold.targetMs
        hold.targetMs = (hold.targetMs - seekStepMs(context)).coerceIn(0L, context.durationMs)
        hold.ticked = true
        return if (hold.targetMs == previous) emptyList() else listOf(ShortcutEffect.SeekTo(hold.targetMs))
    }

    fun onRightHoldThreshold(context: PlaybackShortcutContext): List<ShortcutEffect> {
        if (!rightHeld || rightOwnsTemporarySpeed) return emptyList()
        if (rightSuppressed || context.temporarySpeedActive) {
            rightSuppressed = true
            return emptyList()
        }
        if (!context.isPlaying) return emptyList()
        rightOwnsTemporarySpeed = true
        return listOf(ShortcutEffect.BeginTemporarySpeed)
    }

    fun onVolumeHoldTick(direction: VolumeDirection): List<ShortcutEffect> =
        if (volumeDirection == direction) listOf(ShortcutEffect.AdjustVolume(direction)) else emptyList()

    fun onTripleHoldThreshold(): List<ShortcutEffect> {
        if (!tripleHeld || tripleTriggered) return emptyList()
        tripleTriggered = true
        return listOf(ShortcutEffect.Triple)
    }

    fun cancelHolds(): List<ShortcutEffect> {
        leftHold = null
        volumeDirection = null
        rightHeld = false
        rightSuppressed = false
        tripleHeld = false
        tripleTriggered = false
        tripleShortEffect = null
        val restoreSpeed = rightOwnsTemporarySpeed
        rightOwnsTemporarySpeed = false
        return if (restoreSpeed) listOf(ShortcutEffect.EndTemporarySpeed) else emptyList()
    }

    private fun seekStepMs(context: PlaybackShortcutContext): Long =
        context.seekStepSeconds.coerceIn(1, 30).toLong() * 1_000L
}

internal enum class PointerButton {
    Primary,
    Middle,
    Secondary,
}

internal data class PointerResult(
    val handled: Boolean,
    val effects: List<ShortcutEffect> = emptyList(),
)

internal class DesktopMouseStateMachine {
    private var activeButton: PointerButton? = null
    private var primaryDown = false
    private var primaryMoved = false
    private var primaryCaptured = false
    private var pressX = 0f
    private var pressY = 0f

    val isTracking: Boolean get() = activeButton != null

    fun press(button: PointerButton, x: Float, y: Float, allowPrimary: Boolean): PointerResult {
        if (activeButton != null) return PointerResult(handled = false)
        return when (button) {
            PointerButton.Primary -> {
                if (!allowPrimary) {
                    PointerResult(handled = false)
                } else {
                    activeButton = button
                    primaryDown = true
                    primaryMoved = false
                    primaryCaptured = true
                    pressX = x
                    pressY = y
                    PointerResult(handled = true)
                }
            }
            PointerButton.Middle,
            PointerButton.Secondary,
            -> {
                activeButton = button
                primaryDown = false
                primaryMoved = false
                primaryCaptured = false
                PointerResult(handled = true)
            }
        }
    }

    fun move(x: Float, y: Float): PointerResult {
        val button = activeButton ?: return PointerResult(handled = false)
        if (button == PointerButton.Primary && primaryDown &&
            hypot((x - pressX).toDouble(), (y - pressY).toDouble()) > MOUSE_DRAG_SLOP_PX
        ) {
            primaryMoved = true
        }
        return PointerResult(handled = true)
    }

    fun release(): PointerResult {
        val button = activeButton ?: return PointerResult(handled = false)
        val captured = if (button == PointerButton.Primary) primaryCaptured else true
        val moved = primaryMoved
        clear()
        if (!captured) return PointerResult(handled = false)
        val effect = when (button) {
            PointerButton.Middle,
            PointerButton.Secondary,
            -> ShortcutEffect.ToggleFullscreen
            PointerButton.Primary -> if (moved) null else ShortcutEffect.TogglePlay
        }
        return PointerResult(handled = true, effects = listOfNotNull(effect))
    }

    fun cancel(): Boolean {
        val tracked = activeButton != null
        clear()
        return tracked
    }

    private fun clear() {
        activeButton = null
        primaryDown = false
        primaryMoved = false
        primaryCaptured = false
        pressX = 0f
        pressY = 0f
    }
}

internal data class TrackpadPanContext(
    val widthPx: Float,
    val heightPx: Float,
    val durationMs: Long,
    val relativeSlide: Boolean,
    val slideSeconds: Int,
    val slidePercent: Int,
    val seekEnabled: Boolean = true,
    val volumeEnabled: Boolean = true,
)

internal class TrackpadPanStateMachine {
    private var active = false
    private var axis: TrackpadPanAxis? = null
    private var accumulatedX = 0f
    private var accumulatedY = 0f
    private var seekTargetMs = 0L
    private var volumeTarget = 0f

    val isActive: Boolean get() = active

    fun start(positionMs: Long, volumeFraction: Float) {
        active = true
        axis = null
        accumulatedX = 0f
        accumulatedY = 0f
        seekTargetMs = positionMs.coerceAtLeast(0L)
        volumeTarget = volumeFraction.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
    }

    fun update(dx: Float, dy: Float, context: TrackpadPanContext): List<ShortcutEffect> {
        if (!active || !dx.isFinite() || !dy.isFinite()) return emptyList()
        if (context.widthPx <= 0f || context.heightPx <= 0f) return emptyList()
        if (axis == null) {
            accumulatedX += dx
            accumulatedY += dy
            if (hypot(accumulatedX.toDouble(), accumulatedY.toDouble()) < 1.0) return emptyList()
            axis = when {
                abs(accumulatedX) > abs(accumulatedY) * 3f -> TrackpadPanAxis.Horizontal
                abs(accumulatedY) > abs(accumulatedX) * 3f -> TrackpadPanAxis.Volume
                else -> return emptyList()
            }
        }
        return when (axis) {
            TrackpadPanAxis.Horizontal -> {
                if (!context.seekEnabled || context.durationMs <= 0L) return emptyList()
                val fraction = if (context.relativeSlide) {
                    context.slidePercent.coerceIn(1, 100) / 100f
                } else {
                    context.slideSeconds.coerceAtLeast(1) * 1_000f / context.durationMs
                }
                val msPerPixel = context.durationMs * fraction / context.widthPx
                val next = (seekTargetMs + (dx * msPerPixel).roundToLong()).coerceIn(0L, context.durationMs)
                if (next == seekTargetMs) {
                    emptyList()
                } else {
                    seekTargetMs = next
                    listOf(ShortcutEffect.SeekTo(next))
                }
            }
            TrackpadPanAxis.Volume -> {
                if (!context.volumeEnabled) return emptyList()
                val next = (volumeTarget - dy / (context.heightPx * 0.5f)).coerceIn(0f, 1f)
                if (abs(next - volumeTarget) < SPEED_EPSILON) {
                    emptyList()
                } else {
                    volumeTarget = next
                    listOf(ShortcutEffect.SetVolumeFraction(next))
                }
            }
            null -> emptyList()
        }
    }

    fun end() {
        active = false
        axis = null
        accumulatedX = 0f
        accumulatedY = 0f
    }
}

private enum class TrackpadPanAxis {
    Horizontal,
    Volume,
}

private class ShortcutTimers {
    var left: Job? = null
    var right: Job? = null
    var volume: Job? = null
    var triple: Job? = null

    fun cancelAll() {
        left?.cancel()
        right?.cancel()
        volume?.cancel()
        triple?.cancel()
        left = null
        right = null
        volume = null
        triple = null
    }
}

private class ShortcutToast(context: Context) {
    private val appContext = context.applicationContext
    private var current: Toast? = null

    fun show(text: String) {
        current?.cancel()
        current = Toast.makeText(appContext, text, Toast.LENGTH_SHORT).also(Toast::show)
    }

    fun cancel() {
        current?.cancel()
        current = null
    }
}

private fun currentVolumeFraction(audio: AudioManager?): Float {
    val manager = audio ?: return 0f
    val max = runCatching { manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
    if (max <= 0) return 0f
    val current = runCatching { manager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
    return (current.toFloat() / max).coerceIn(0f, 1f)
}

private fun speedHint(speed: Float): String =
    if (abs(speed - speed.roundToInt()) < SPEED_EPSILON) "${speed.roundToInt()}x播放" else "${speed}x播放"

/** Local focus keeps shortcuts out of the comment field and system media-key dispatch. */
@Composable
internal fun Modifier.videoShortcuts(
    vm: VideoDetailViewModel, state: VideoDetailUiState, overlay: PlayerOverlayController,
    activity: Activity?, audio: AudioManager?, enabled: Boolean, toggleMute: () -> Unit,
    onCoin: (() -> Unit)? = null,
    onFavorite: (() -> Unit)? = null,
    onViewLater: (() -> Unit)? = null,
    onRelationMenu: (() -> Unit)? = null,
    onTriple: (() -> Unit)? = null,
    onLike: (() -> Unit)? = null,
): Modifier {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val machine = remember(vm) { VideoShortcutStateMachine() }
    val mouse = remember(vm) { DesktopMouseStateMachine() }
    val trackpad = remember(vm) { TrackpadPanStateMachine() }
    val timers = remember(vm) { ShortcutTimers() }
    val toast = remember(context) { ShortcutToast(context) }
    val currentState = rememberUpdatedState(state)
    val currentVm = rememberUpdatedState(vm)
    val currentOverlay = rememberUpdatedState(overlay)
    val currentActivity = rememberUpdatedState(activity)
    val currentAudio = rememberUpdatedState(audio)
    val currentToggleMute = rememberUpdatedState(toggleMute)
    val currentOnCoin = rememberUpdatedState(onCoin)
    val currentOnFavorite = rememberUpdatedState(onFavorite)
    val currentOnViewLater = rememberUpdatedState(onViewLater)
    val currentOnRelationMenu = rememberUpdatedState(onRelationMenu)
    val currentOnTriple = rememberUpdatedState(onTriple)
    val currentOnLike = rememberUpdatedState(onLike)

    val currentContext: () -> PlaybackShortcutContext = {
        val snapshot = currentState.value
        val player = currentVm.value
        PlaybackShortcutContext(
            positionMs = player.engine.livePositionMs(),
            durationMs = snapshot.playback.durationMs.coerceAtLeast(0L),
            seekStepSeconds = snapshot.playbackPreferences.seekStepSeconds,
            playbackSpeed = snapshot.playbackSpeed,
            isPlaying = snapshot.playback.isPlaying || snapshot.playback.state == PlaybackState.Playing,
            temporarySpeedActive = snapshot.temporarySpeedActive,
            locked = snapshot.locked,
            isFullscreen = snapshot.isFullscreen,
        )
    }
    val latestContext = rememberUpdatedState(currentContext)

    val dispatchEffects: (List<ShortcutEffect>) -> Unit = { effects ->
        val player = currentVm.value
        val snapshot = currentState.value
        effects.forEach { effect ->
            when (effect) {
                is ShortcutEffect.SeekTo -> player.seekTo(effect.positionMs)
                is ShortcutEffect.SetSpeed -> {
                    if (effect.apply) player.setSpeed(effect.speed)
                    if (effect.announce) toast.show(speedHint(effect.speed))
                }
                is ShortcutEffect.AdjustVolume -> {
                    currentAudio.value?.let { manager ->
                        val changed = runCatching {
                            manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, effect.direction.adjust, 0)
                        }.isSuccess
                        if (changed) {
                            val percent = (currentVolumeFraction(manager) * 100f).roundToInt()
                            toast.show("音量 ${percent}%")
                        }
                    }
                }
                is ShortcutEffect.SetVolumeFraction -> {
                    currentAudio.value?.let { manager ->
                        val max = runCatching {
                            manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        }.getOrDefault(0).coerceAtLeast(0)
                        if (max > 0) {
                            val target = (effect.fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
                            val changed = runCatching {
                                manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                            }.isSuccess
                            if (changed) {
                                val percent = (currentVolumeFraction(manager) * 100f).roundToInt()
                                toast.show("音量 ${percent}%")
                            }
                        }
                    }
                }
                is ShortcutEffect.ShowHint -> toast.show(effect.text)
                ShortcutEffect.TogglePlay -> {
                    player.togglePlay()
                    player.setControlsVisible(true)
                }
                ShortcutEffect.ToggleFullscreen -> player.setFullscreen(!snapshot.isFullscreen)
                ShortcutEffect.ToggleDanmaku -> player.setDanmakuEnabled(!snapshot.danmakuEnabled)
                ShortcutEffect.EnterPictureInPicture -> currentActivity.value?.let(PictureInPictureController::enter)
                ShortcutEffect.ToggleLock -> player.setLocked(!snapshot.locked)
                ShortcutEffect.ToggleMute -> currentToggleMute.value()
                ShortcutEffect.CapturePng -> currentActivity.value?.let(player::capturePng)
                ShortcutEffect.AcceptOrSendDanmaku -> {
                    if (snapshot.skipPrompt != null) {
                        player.acceptSkipPrompt()
                    } else {
                        currentOverlay.value.openSendDanmaku(snapshot, player)
                    }
                }
                ShortcutEffect.PreviousPage -> player.previousPage()
                ShortcutEffect.NextPage -> player.nextPage()
                ShortcutEffect.BeginTemporarySpeed -> player.beginTemporarySpeed()
                ShortcutEffect.EndTemporarySpeed -> player.endTemporarySpeed()
                ShortcutEffect.Coin -> currentOnCoin.value?.invoke()
                ShortcutEffect.Favorite -> currentOnFavorite.value?.invoke()
                ShortcutEffect.ViewLater -> currentOnViewLater.value?.invoke()
                ShortcutEffect.RelationMenu -> currentOnRelationMenu.value?.invoke()
                ShortcutEffect.Triple -> currentOnTriple.value?.invoke()
                ShortcutEffect.Like -> currentOnLike.value?.invoke()
            }
        }
    }
    val currentDispatch = rememberUpdatedState(dispatchEffects)

    val cancelActiveHolds: () -> Unit = {
        timers.cancelAll()
        currentDispatch.value(machine.cancelHolds())
    }

    fun startLeftTimer() {
        timers.left?.cancel()
        timers.left = scope.launch {
            delay(SEEK_HOLD_DELAY_MS)
            while (isActive && machine.isLeftHeld) {
                currentDispatch.value(machine.onLeftHoldTick(latestContext.value()))
                delay(SEEK_HOLD_DELAY_MS)
            }
        }
    }

    fun startRightTimer() {
        timers.right?.cancel()
        timers.right = scope.launch {
            delay(SEEK_HOLD_DELAY_MS)
            if (isActive && machine.isRightThresholdPending) {
                currentDispatch.value(machine.onRightHoldThreshold(latestContext.value()))
            }
        }
    }

    fun startVolumeTimer(direction: VolumeDirection) {
        timers.volume?.cancel()
        timers.volume = scope.launch {
            delay(VOLUME_HOLD_REPEAT_MS)
            while (isActive && machine.isVolumeHeld) {
                currentDispatch.value(machine.onVolumeHoldTick(direction))
                delay(VOLUME_HOLD_REPEAT_MS)
            }
        }
    }

    fun startTripleTimer() {
        timers.triple?.cancel()
        timers.triple = scope.launch {
            delay(TRIPLE_HOLD_DELAY_MS)
            if (isActive && machine.isTriplePending) {
                currentDispatch.value(machine.onTripleHoldThreshold())
            }
        }
    }

    val handleKeyEvent: (KeyEvent) -> Boolean = { key ->
        val command = playbackShortcutCommand(key.keyCode, key.isShiftPressed)
        val commandAvailable = when (command) {
            PlaybackShortcutCommand.Coin -> currentOnCoin.value != null
            PlaybackShortcutCommand.Favorite -> currentOnFavorite.value != null
            PlaybackShortcutCommand.ViewLater -> currentOnViewLater.value != null
            PlaybackShortcutCommand.RelationMenu -> currentOnRelationMenu.value != null
            PlaybackShortcutCommand.TripleLike ->
                currentOnTriple.value != null && currentOnLike.value != null
            PlaybackShortcutCommand.Triple -> currentOnTriple.value != null
            else -> true
        }
        when {
            command == null -> false
            !commandAvailable -> false
            key.action == KeyEvent.ACTION_UP -> {
                when (command) {
                    PlaybackShortcutCommand.SeekBackward -> {
                        timers.left?.cancel()
                        timers.left = null
                    }
                    PlaybackShortcutCommand.SeekForward -> {
                        timers.right?.cancel()
                        timers.right = null
                    }
                    PlaybackShortcutCommand.VolumeUp,
                    PlaybackShortcutCommand.VolumeDown,
                    -> {
                        timers.volume?.cancel()
                        timers.volume = null
                    }
                    PlaybackShortcutCommand.TripleLike,
                    PlaybackShortcutCommand.Triple,
                    -> {
                        timers.triple?.cancel()
                        timers.triple = null
                    }
                    else -> Unit
                }
                val result = machine.onKeyUp(command, latestContext.value())
                currentDispatch.value(result.effects)
                result.handled
            }
            key.action == KeyEvent.ACTION_DOWN -> {
                if (key.isCtrlPressed || key.isMetaPressed || key.isAltPressed) {
                    false
                } else {
                    val first = key.repeatCount == 0
                    if (command == PlaybackShortcutCommand.ToggleLock && !currentState.value.locked) {
                        cancelActiveHolds()
                    }
                    val result = machine.onKeyDown(command, repeated = !first, context = latestContext.value())
                    currentDispatch.value(result.effects)
                    if (result.handled) {
                        currentVm.value.setControlsVisible(true)
                        if (first) {
                            when (command) {
                                PlaybackShortcutCommand.SeekBackward -> if (machine.isLeftHeld) startLeftTimer()
                                PlaybackShortcutCommand.SeekForward -> if (machine.isRightThresholdPending) startRightTimer()
                                PlaybackShortcutCommand.VolumeUp -> if (machine.isVolumeHeld) startVolumeTimer(VolumeDirection.Raise)
                                PlaybackShortcutCommand.VolumeDown -> if (machine.isVolumeHeld) startVolumeTimer(VolumeDirection.Lower)
                                PlaybackShortcutCommand.TripleLike,
                                PlaybackShortcutCommand.Triple,
                                -> if (machine.isTriplePending) startTripleTimer()
                                else -> Unit
                            }
                        }
                    }
                    result.handled
                }
            }
            else -> false
        }
    }

    DisposableEffect(vm, toast) {
        onDispose {
            timers.cancelAll()
            if (machine.cancelHolds().any { it == ShortcutEffect.EndTemporarySpeed }) vm.endTemporarySpeed()
            mouse.cancel()
            trackpad.end()
            toast.cancel()
        }
    }
    LaunchedEffect(enabled, state.locked) {
        if (!enabled || state.locked) cancelActiveHolds()
    }
    if (!enabled) return this

    val playerFocus = remember { FocusRequester() }
    LaunchedEffect(playerFocus, state.isFullscreen) { playerFocus.requestFocus() }
    return this
        .focusRequester(playerFocus)
        .onFocusChanged { focus ->
            if (!focus.isFocused) cancelActiveHolds()
        }
        .onKeyEvent { event -> handleKeyEvent(event.nativeKeyEvent) }
        .focusable()
        .pointerInput(enabled, state.locked) {
            if (!enabled || state.locked) return@pointerInput
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        when (event.type) {
                            PointerEventType.Press -> {
                                if (event.changes.none { it.type == PointerType.Mouse }) continue
                                val buttons = event.buttons
                                val button = when {
                                    buttons.isTertiaryPressed -> PointerButton.Middle
                                    buttons.isSecondaryPressed -> PointerButton.Secondary
                                    // Primary taps belong to the surface or its child controls.
                                    buttons.isPrimaryPressed -> null
                                    else -> null
                                } ?: continue
                                val result = mouse.press(
                                    button = button,
                                    x = change.position.x,
                                    y = change.position.y,
                                    allowPrimary = false,
                                )
                                if (result.handled) event.changes.forEach { it.consume() }
                                currentDispatch.value(result.effects)
                            }
                            PointerEventType.Release -> {
                                val result = mouse.release()
                                if (result.handled) event.changes.forEach { it.consume() }
                                currentDispatch.value(result.effects)
                            }
                            PointerEventType.Move -> {
                                if (!mouse.isTracking) continue
                                val result = mouse.move(change.position.x, change.position.y)
                                if (result.handled) event.changes.forEach { it.consume() }
                            }
                            PointerEventType.Scroll -> {
                                val manager = currentAudio.value ?: continue
                                val maxVolume = runCatching {
                                    manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                }.getOrDefault(0)
                                if (maxVolume <= 0) continue
                                val steps = scrollVolumeSteps(change.scrollDelta.y, maxVolume)
                                if (steps == 0) continue
                                event.changes.forEach { it.consume() }
                                val current = runCatching {
                                    manager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                }.getOrDefault(0)
                                val target = (current + steps).coerceIn(0, maxVolume)
                                currentDispatch.value(
                                    listOf(ShortcutEffect.SetVolumeFraction(target.toFloat() / maxVolume)),
                                )
                            }
                            PointerEventType.PanStart -> {
                                val snapshot = currentState.value
                                if (snapshot.locked) continue
                                if (!snapshot.playbackPreferences.gestureSeek &&
                                    !snapshot.playbackPreferences.gestureVolume
                                ) {
                                    continue
                                }
                                trackpad.start(
                                    positionMs = currentVm.value.engine.livePositionMs(),
                                    volumeFraction = currentVolumeFraction(currentAudio.value),
                                )
                                event.changes.forEach { it.consume() }
                            }
                            PointerEventType.PanMove -> {
                                val snapshot = currentState.value
                                if (snapshot.locked) continue
                                if (!snapshot.playbackPreferences.gestureSeek &&
                                    !snapshot.playbackPreferences.gestureVolume
                                ) {
                                    continue
                                }
                                if (!trackpad.isActive) {
                                    trackpad.start(
                                        positionMs = currentVm.value.engine.livePositionMs(),
                                        volumeFraction = currentVolumeFraction(currentAudio.value),
                                    )
                                }
                                val effects = trackpad.update(
                                    dx = change.panOffset.x,
                                    dy = change.panOffset.y,
                                    context = TrackpadPanContext(
                                        widthPx = size.width.toFloat(),
                                        heightPx = size.height.toFloat(),
                                        durationMs = snapshot.playback.durationMs.coerceAtLeast(0L),
                                        relativeSlide = snapshot.playbackPreferences.relativeSlide,
                                        slideSeconds = snapshot.playbackPreferences.slideSeconds,
                                        slidePercent = snapshot.playbackPreferences.slidePercent,
                                        seekEnabled = snapshot.playbackPreferences.gestureSeek,
                                        volumeEnabled = snapshot.playbackPreferences.gestureVolume,
                                    ),
                                )
                                event.changes.forEach { it.consume() }
                                currentDispatch.value(effects)
                            }
                            PointerEventType.PanEnd -> {
                                val wasActive = trackpad.isActive
                                trackpad.end()
                                if (wasActive) event.changes.forEach { it.consume() }
                            }
                            else -> Unit
                        }
                    }
                }
            } finally {
                mouse.cancel()
                trackpad.end()
            }
        }
}
