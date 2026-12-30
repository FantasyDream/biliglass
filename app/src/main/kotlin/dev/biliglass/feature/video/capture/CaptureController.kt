package dev.biliglass.feature.video.capture

import android.content.Context
import android.view.SurfaceView
import dev.biliglass.playback.capture.CaptureResult
import dev.biliglass.playback.capture.FrameCapture
import dev.biliglass.playback.capture.GifEncoder
import dev.biliglass.playback.capture.GifCapturePolicy
import dev.biliglass.playback.capture.GifFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class CaptureUiState(
    val busy: Boolean = false,
    val message: String? = null,
    val lastResult: CaptureResult? = null,
)

/** Single-flight screenshot/GIF capture controller with bounded sampling and user-visible reasons. */
class CaptureController(
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private var captureJob: Job? = null
    private val _state = MutableStateFlow(CaptureUiState())
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    fun capturePng(context: Context, surfaceView: SurfaceView?) {
        if (surfaceView == null) {
            _state.value = CaptureUiState(message = "视频尚未准备好，无法截帧")
            return
        }
        if (captureJob?.isActive == true) {
            _state.value = _state.value.copy(message = "已有截帧/GIF 任务进行中，请等待或先取消")
            return
        }
        captureJob = scope.launch {
            mutex.withLock {
                if (!isActive) return@withLock
                _state.value = CaptureUiState(busy = true, message = "正在截取画面…")
                val (bitmap, reason) = FrameCapture.captureBitmap(surfaceView)
                if (bitmap == null) {
                    _state.value = CaptureUiState(message = reason ?: "截帧失败")
                    return@withLock
                }
                if (!isActive) {
                    bitmap.recycle()
                    _state.value = CaptureUiState(message = "已取消截帧")
                    return@withLock
                }
                val result = try {
                    FrameCapture.savePng(context, bitmap)
                } finally {
                    bitmap.recycle()
                }
                _state.value = CaptureUiState(
                    message = if (result.success) "截图已保存" else (result.reason ?: "截图保存失败"),
                    lastResult = result,
                )
            }
        }
    }

    fun captureGif(context: Context, surfaceView: SurfaceView?, frameCount: Int = 12, delayMs: Int = 120) {
        if (surfaceView == null) {
            _state.value = CaptureUiState(message = "视频尚未准备好，无法录制 GIF")
            return
        }
        if (captureJob?.isActive == true) {
            _state.value = _state.value.copy(message = "已有截帧/GIF 任务进行中，请等待或先取消")
            return
        }
        captureJob = scope.launch {
            mutex.withLock {
                if (!isActive) return@withLock
                _state.value = CaptureUiState(busy = true, message = "正在录制 GIF…")
                val frames = ArrayList<GifFrame>()
                var width = 0
                var height = 0
                var failure: String? = null
                var nonBlackFrames = 0
                val plan = GifCapturePolicy.plan(maxFrames = frameCount, requestedIntervalMs = delayMs)
                var previousPixels: IntArray? = null
                for (index in 0 until plan.frameCount) {
                    if (!isActive) {
                        _state.value = CaptureUiState(message = "已取消 GIF 录制")
                        return@withLock
                    }
                    if (failure != null) break
                    val (bitmap, reason) = FrameCapture.captureBitmap(surfaceView)
                    if (bitmap == null) {
                        failure = reason ?: "GIF 截帧失败"
                        break
                    }
                    val scaled = FrameCapture.scaleForGif(bitmap, plan.maxWidth, plan.maxHeight)
                    if (scaled !== bitmap) bitmap.recycle()
                    width = scaled.width
                    height = scaled.height
                    val pixels = IntArray(width * height)
                    scaled.getPixels(pixels, 0, width, 0, 0, width, height)
                    if (!FrameCapture.isBlack(scaled)) nonBlackFrames++
                    scaled.recycle()
                    if (GifCapturePolicy.isDuplicate(previousPixels, pixels, plan.duplicateTolerance)) {
                        if (frames.isNotEmpty()) {
                            val last = frames.removeAt(frames.lastIndex)
                            frames.add(last.copy(delayMs = (last.delayMs + plan.intervalMs).coerceAtMost(60_000)))
                        }
                    } else {
                        frames.add(GifFrame(pixels, plan.intervalMs))
                    }
                    previousPixels = pixels
                    if (index < plan.frameCount - 1) kotlinx.coroutines.delay(plan.intervalMs.toLong())
                }
                if (nonBlackFrames == 0 && frames.isNotEmpty()) failure = "GIF 画面为全黑，已取消保存"
                if (failure != null || frames.isEmpty()) {
                    _state.value = CaptureUiState(message = failure ?: "GIF 没有可用帧")
                    return@withLock
                }
                val bytes = withContext(Dispatchers.Default) {
                    runCatching { GifEncoder.encode(width, height, frames) }.getOrNull()
                }
                if (!isActive) {
                    _state.value = CaptureUiState(message = "已取消 GIF 录制")
                    return@withLock
                }
                if (bytes == null || GifCapturePolicy.exceedsByteBudget(bytes.size, plan)) {
                    _state.value = CaptureUiState(
                        message = if (bytes == null) "GIF 编码失败（尺寸或帧数超出限制）" else "GIF 超过大小限制，请缩短录制时间",
                    )
                    return@withLock
                }
                val result = FrameCapture.saveGif(context, bytes, width, height)
                _state.value = CaptureUiState(
                    message = if (result.success) "GIF 已保存" else (result.reason ?: "GIF 保存失败"),
                    lastResult = result,
                )
            }
        }
    }

    fun cancelCapture() {
        captureJob?.cancel()
        captureJob = null
        _state.value = _state.value.copy(busy = false, message = "已取消截帧/GIF")
    }

    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }
}
