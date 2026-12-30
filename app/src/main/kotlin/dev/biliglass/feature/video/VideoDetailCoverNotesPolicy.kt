package dev.biliglass.feature.video

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val VIDEO_DETAIL_NOTE_PAGE_SIZE = 10
internal const val VIDEO_DETAIL_NOTE_LIST_PATH = "/x/note/publish/list/archive"
internal const val VIDEO_DETAIL_COVER_MAX_BYTES = 25L * 1024L * 1024L

/** Normalizes Bilibili media addresses without accepting arbitrary URI schemes. */
internal fun normalizeVideoDetailImageUrl(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val withScheme = when {
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
        else -> trimmed
    }
    val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    if (uri.host.isNullOrBlank()) return null
    return withScheme
}

internal fun detectVideoCoverMime(bytes: ByteArray): String? {
    fun at(index: Int): Int = bytes[index].toInt() and 0xFF
    return when {
        bytes.size >= 3 && at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> "image/jpeg"
        bytes.size >= 8 &&
            at(0) == 0x89 &&
            at(1) == 0x50 &&
            at(2) == 0x4E &&
            at(3) == 0x47 &&
            at(4) == 0x0D &&
            at(5) == 0x0A &&
            at(6) == 0x1A &&
            at(7) == 0x0A -> "image/png"
        bytes.size >= 6 &&
            at(0) == 0x47 &&
            at(1) == 0x49 &&
            at(2) == 0x46 &&
            at(3) == 0x38 &&
            (at(4) == 0x37 || at(4) == 0x39) &&
            at(5) == 0x61 -> "image/gif"
        bytes.size >= 12 &&
            at(0) == 0x52 &&
            at(1) == 0x49 &&
            at(2) == 0x46 &&
            at(3) == 0x46 &&
            at(8) == 0x57 &&
            at(9) == 0x45 &&
            at(10) == 0x42 &&
            at(11) == 0x50 -> "image/webp"
        bytes.size >= 2 && at(0) == 0x42 && at(1) == 0x4D -> "image/bmp"
        bytes.size >= 12 &&
            at(4) == 0x66 &&
            at(5) == 0x74 &&
            at(6) == 0x79 &&
            at(7) == 0x70 &&
            at(8) == 0x61 &&
            at(9) == 0x76 &&
            at(10) == 0x69 &&
            (at(11) == 0x66 || at(11) == 0x73) -> "image/avif"
        else -> null
    }
}

internal fun videoDetailCoverExtension(mime: String): String = when (mime.lowercase(Locale.ROOT)) {
    "image/png" -> "png"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/bmp" -> "bmp"
    "image/avif" -> "avif"
    else -> "jpg"
}

internal fun sanitizeVideoCoverStem(raw: String): String {
    val cleaned = raw.trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(48)
    return cleaned.ifBlank { "cover" }
}

internal fun buildVideoDetailCoverName(
    bvid: String,
    mime: String,
    nowMillis: Long = System.currentTimeMillis(),
): String {
    val stem = sanitizeVideoCoverStem(if (bvid.isBlank()) "cover" else bvid)
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(nowMillis))
    return "BiliGlass_${stem}_${timestamp}.${videoDetailCoverExtension(mime)}"
}

internal fun canOpenVideoDetailNotes(aid: Long, isPgc: Boolean): Boolean = !isPgc && aid > 0L

internal fun buildVideoDetailNoteCreateUrl(aid: Long, isSteinGate: Boolean): String? {
    if (aid <= 0L) return null
    return "https://www.bilibili.com/h5/note-app?oid=$aid&pagefrom=ugcvideo&is_stein_gate=${if (isSteinGate) 1 else 0}"
}

internal fun buildVideoDetailNoteReadUrl(cvid: Long): String? =
    if (cvid > 0L) "https://www.bilibili.com/read/cv$cvid" else null

internal fun formatVideoNotePublishedTime(raw: String?): String {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return ""
    val epoch = value.toLongOrNull() ?: return value
    if (epoch <= 0L) return value
    val millis = if (epoch < 10_000_000_000L) epoch * 1000L else epoch
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}
