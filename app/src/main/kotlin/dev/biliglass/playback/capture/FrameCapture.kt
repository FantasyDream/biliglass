package dev.biliglass.playback.capture

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class CaptureResult(
    val success: Boolean,
    val uri: Uri? = null,
    val file: File? = null,
    val width: Int = 0,
    val height: Int = 0,
    val reason: String? = null,
)

/** PixelCopy-backed frame capture with explicit degradation for secure or unready surfaces. */
object FrameCapture {
    suspend fun captureBitmap(surfaceView: SurfaceView): Pair<Bitmap?, String?> {
        if (!surfaceView.holder.surface.isValid) return null to "画面尚未就绪，请稍后重试"
        val width = surfaceView.width
        val height = surfaceView.height
        if (width <= 0 || height <= 0) return null to "画面尺寸无效"
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val recycled = AtomicBoolean(false)
        fun recycleOnce() {
            if (recycled.compareAndSet(false, true)) bitmap.recycle()
        }
        val outcome = suspendCancellableCoroutine<Int> { continuation ->
            continuation.invokeOnCancellation { recycleOnce() }
            try {
                PixelCopy.request(
                    surfaceView,
                    bitmap,
                    { result ->
                        if (continuation.isActive) {
                            continuation.resume(result)
                        } else {
                            recycleOnce()
                        }
                    },
                    Handler(Looper.getMainLooper()),
                )
            } catch (error: Throwable) {
                if (continuation.isActive) {
                    continuation.resume(PixelCopy.ERROR_UNKNOWN)
                } else {
                    recycleOnce()
                }
            }
        }
        if (outcome == PixelCopy.SUCCESS) {
            return if (recycled.get()) null to "截帧已取消" else bitmap to null
        }
        recycleOnce()
        val reason = when (outcome) {
            PixelCopy.ERROR_SOURCE_INVALID -> "当前画面受保护或 Surface 不可读取"
            PixelCopy.ERROR_TIMEOUT -> "截取画面超时"
            PixelCopy.ERROR_DESTINATION_INVALID -> "截帧目标无效"
            else -> "PixelCopy 失败（$outcome），当前表面可能不支持截取"
        }
        return null to reason
    }

    suspend fun savePng(context: Context, bitmap: Bitmap): CaptureResult = withContext(Dispatchers.IO) {
        val name = "BiliGlass_${timestamp()}.png"
        saveBitmap(context, bitmap, name, Bitmap.CompressFormat.PNG, "image/png")
    }

    suspend fun saveGif(context: Context, bytes: ByteArray, width: Int, height: Int): CaptureResult =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "BiliGlass_${timestamp()}.gif")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/BiliGlass")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
                    ?: return@withContext CaptureResult(false, width = width, height = height, reason = "无法创建图片文件")
                runCatching {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }.onFailure {
                    resolver.delete(uri, null, null)
                    return@withContext CaptureResult(false, width = width, height = height, reason = "GIF 保存失败")
                }
                CaptureResult(true, uri = uri, width = width, height = height)
            } else {
                val directory = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
                    "BiliGlass",
                ).apply { mkdirs() }
                val file = File(directory, "BiliGlass_${timestamp()}.gif")
                runCatching { FileOutputStream(file).use { it.write(bytes) } }.fold(
                    onSuccess = { CaptureResult(true, uri = Uri.fromFile(file), file = file, width = width, height = height) },
                    onFailure = { CaptureResult(false, width = width, height = height, reason = "GIF 写入失败") },
                )
            }
        }

    fun scaleForGif(bitmap: Bitmap, maxWidth: Int = 480, maxHeight: Int = 270): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return bitmap
        val ratio = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height, 1f)
        if (ratio >= 1f) return bitmap
        val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
        val targetHeight = (height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        Canvas(scaled).drawBitmap(bitmap, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return scaled
    }

    fun isBlack(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 16).coerceAtLeast(1)
        val stepY = (bitmap.height / 16).coerceAtLeast(1)
        var nonBlack = 0
        var total = 0
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val alpha = (pixel ushr 24) and 0xFF
                val r = (pixel ushr 16) and 0xFF
                val g = (pixel ushr 8) and 0xFF
                val b = pixel and 0xFF
                if (alpha > 8 && (r > 8 || g > 8 || b > 8)) nonBlack++
                total++
                x += stepX
            }
            y += stepY
        }
        return total > 0 && nonBlack == 0
    }

    private fun saveBitmap(
        context: Context,
        bitmap: Bitmap,
        name: String,
        format: Bitmap.CompressFormat,
        mime: String,
    ): CaptureResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/BiliGlass")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
                ?: return CaptureResult(false, reason = "无法创建图片文件")
            val ok = runCatching {
                resolver.openOutputStream(uri)?.use { bitmap.compress(format, 100, it) } == true
            }.getOrDefault(false)
            if (!ok) {
                resolver.delete(uri, null, null)
                return CaptureResult(false, reason = "图片编码失败")
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return CaptureResult(true, uri = uri, width = bitmap.width, height = bitmap.height)
        }
        val directory = File(
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
            "BiliGlass",
        ).apply { mkdirs() }
        val file = File(directory, name)
        val ok = runCatching { FileOutputStream(file).use { bitmap.compress(format, 100, it) } }.getOrDefault(false)
        return if (ok) {
            CaptureResult(true, uri = Uri.fromFile(file), file = file, width = bitmap.width, height = bitmap.height)
        } else {
            CaptureResult(false, reason = "图片写入失败")
        }
    }

    private fun timestamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
}
