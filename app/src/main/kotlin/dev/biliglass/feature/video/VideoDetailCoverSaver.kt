package dev.biliglass.feature.video

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.biliglass.BiliGlassApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

internal sealed interface VideoDetailCoverSaveResult {
    data class Saved(
        val displayName: String,
        val uri: Uri,
        val galleryVisible: Boolean,
    ) : VideoDetailCoverSaveResult
    data class Failed(val message: String) : VideoDetailCoverSaveResult
}

/** Saves the remote video cover or an offline copy into device picture storage. */
internal suspend fun saveVideoDetailCover(
    context: Context,
    app: BiliGlassApp,
    offlineCoverPath: String?,
    coverUrl: String?,
    bvid: String,
): VideoDetailCoverSaveResult = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    val localBytes = offlineCoverPath?.let { readLocalCoverBytes(appContext, it) }
    val remoteUrl = normalizeVideoDetailImageUrl(coverUrl)
    val loaded = when {
        localBytes != null && localBytes.isNotEmpty() -> {
            val mime = detectVideoCoverMime(localBytes)
                ?: return@withContext VideoDetailCoverSaveResult.Failed("本地封面格式不受支持")
            CoverPayload(localBytes, mime)
        }
        remoteUrl != null -> when (val remote = fetchRemoteCover(app, remoteUrl)) {
            is RemoteCoverResult.Success -> CoverPayload(remote.bytes, remote.mime)
            is RemoteCoverResult.Failure -> return@withContext VideoDetailCoverSaveResult.Failed(remote.message)
        }
        else -> return@withContext VideoDetailCoverSaveResult.Failed("当前视频没有可保存的封面")
    }
    val displayName = buildVideoDetailCoverName(bvid, loaded.mime)
    persistCover(appContext, loaded.bytes, loaded.mime, displayName)
}

private data class CoverPayload(val bytes: ByteArray, val mime: String)

private sealed interface RemoteCoverResult {
    data class Success(val bytes: ByteArray, val mime: String) : RemoteCoverResult
    data class Failure(val message: String) : RemoteCoverResult
}

private fun fetchRemoteCover(app: BiliGlassApp, url: String): RemoteCoverResult {
    val request = Request.Builder()
        .url(url)
        .header("Referer", "https://www.bilibili.com/")
        .header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/gif,*/*;q=0.8")
        .get()
        .build()
    return try {
        app.httpClients.image.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return RemoteCoverResult.Failure("封面下载失败（HTTP ${response.code}）")
            }
            val body = response.body ?: return RemoteCoverResult.Failure("封面内容为空")
            if (body.contentLength() > VIDEO_DETAIL_COVER_MAX_BYTES) {
                return RemoteCoverResult.Failure("封面文件过大，已取消保存")
            }
            val bytes = body.byteStream().use { readLimited(it, VIDEO_DETAIL_COVER_MAX_BYTES) }
                ?: return RemoteCoverResult.Failure("封面下载失败")
            val mime = detectVideoCoverMime(bytes)
                ?: return RemoteCoverResult.Failure("封面内容无效，已取消保存")
            RemoteCoverResult.Success(bytes, mime)
        }
    } catch (_: IOException) {
        RemoteCoverResult.Failure("封面下载失败，请检查网络连接")
    } catch (_: IllegalArgumentException) {
        RemoteCoverResult.Failure("封面地址无效")
    } catch (_: SecurityException) {
        RemoteCoverResult.Failure("无法访问封面资源")
    }
}

private fun readLocalCoverBytes(context: Context, rawPath: String): ByteArray? {
    val path = rawPath.trim()
    if (path.isEmpty()) return null
    return runCatching {
        if (path.startsWith("content://")) {
            context.contentResolver.openInputStream(Uri.parse(path))?.use {
                readLimited(it, VIDEO_DETAIL_COVER_MAX_BYTES)
            }
        } else {
            val file = if (path.startsWith("file://")) {
                Uri.parse(path).path?.let(::File)
            } else {
                File(path)
            }
            if (file == null || !file.isFile || file.length() <= 0L) return@runCatching null
            if (file.length() > VIDEO_DETAIL_COVER_MAX_BYTES) return@runCatching null
            file.inputStream().use { readLimited(it, VIDEO_DETAIL_COVER_MAX_BYTES) }
        }
    }.getOrNull()
}

private fun readLimited(input: InputStream, maxBytes: Long): ByteArray? {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) continue
        total += count
        if (total > maxBytes) return null
        output.write(buffer, 0, count)
    }
    val bytes = output.toByteArray()
    return bytes.takeIf { it.isNotEmpty() }
}

private fun persistCover(
    context: Context,
    bytes: ByteArray,
    mime: String,
    displayName: String,
): VideoDetailCoverSaveResult {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        return persistWithMediaStore(context, bytes, mime, displayName)
    }
    val baseDirectory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
    val directory = File(baseDirectory, "BiliGlass")
    if (!directory.exists() && !directory.mkdirs()) {
        return VideoDetailCoverSaveResult.Failed("无法创建封面保存目录")
    }
    val target = uniqueFile(directory, displayName)
    val written = runCatching {
        FileOutputStream(target).use { stream -> stream.write(bytes) }
    }.isSuccess
    if (!written) return VideoDetailCoverSaveResult.Failed("封面写入失败，请检查存储空间")
    MediaScannerConnection.scanFile(
        context.applicationContext,
        arrayOf(target.absolutePath),
        arrayOf(mime),
        null,
    )
    return VideoDetailCoverSaveResult.Saved(
        displayName = target.name,
        uri = Uri.fromFile(target),
        galleryVisible = false,
    )
}

private fun persistWithMediaStore(
    context: Context,
    bytes: ByteArray,
    mime: String,
    displayName: String,
): VideoDetailCoverSaveResult {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return VideoDetailCoverSaveResult.Failed("当前系统不支持直接保存到相册")
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/BiliGlass")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = runCatching {
        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }.getOrNull() ?: return VideoDetailCoverSaveResult.Failed("无法创建相册图片")
    val written = runCatching {
        resolver.openOutputStream(uri, "w")?.use { stream ->
            stream.write(bytes)
            true
        } ?: false
    }.getOrDefault(false)
    if (!written) {
        runCatching { resolver.delete(uri, null, null) }
        return VideoDetailCoverSaveResult.Failed("封面写入失败，请检查存储空间")
    }
    val published = runCatching {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null) > 0
    }.getOrDefault(false)
    if (!published) {
        runCatching { resolver.delete(uri, null, null) }
        return VideoDetailCoverSaveResult.Failed("无法完成封面保存")
    }
    return VideoDetailCoverSaveResult.Saved(
        displayName = displayName,
        uri = uri,
        galleryVisible = true,
    )
}

private fun uniqueFile(directory: File, requestedName: String): File {
    val first = File(directory, requestedName)
    if (!first.exists()) return first
    val dot = requestedName.lastIndexOf('.')
    val stem = if (dot > 0) requestedName.substring(0, dot) else requestedName
    val extension = if (dot > 0) requestedName.substring(dot) else ""
    var index = 1
    while (true) {
        val candidate = File(directory, "${stem}_$index$extension")
        if (!candidate.exists()) return candidate
        index++
    }
}
