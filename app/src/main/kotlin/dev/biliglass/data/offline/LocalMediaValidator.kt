package dev.biliglass.data.offline

import java.io.File

data class LocalMediaValidation(
    val valid: Boolean,
    val issue: OfflineIntegrityIssue? = null,
    val detail: String = "",
    val sha256: String? = null,
    val signature: String? = null,
)

/** Verifies offline files by length, content hash and a lightweight container signature. */
object LocalMediaValidator {
    fun validate(
        file: File,
        expectedBytes: Long,
        expectedSha256: String?,
        expectedSignature: String? = null,
        verifyHash: Boolean = true,
    ): LocalMediaValidation {
        if (!file.exists() || !file.isFile) {
            return LocalMediaValidation(false, OfflineIntegrityIssue.MissingFile, "文件不存在")
        }
        val length = runCatching { file.length() }.getOrNull()
            ?: return LocalMediaValidation(false, OfflineIntegrityIssue.Unreadable, "无法读取文件")
        if (expectedBytes > 0L && length != expectedBytes) {
            return LocalMediaValidation(
                valid = false,
                issue = OfflineIntegrityIssue.SizeMismatch,
                detail = "长度不一致：实际 $length，清单 $expectedBytes",
            )
        }
        val sha = if (verifyHash && !expectedSha256.isNullOrBlank()) {
            val actual = runCatching { file.sha256Hex() }.getOrNull()
                ?: return LocalMediaValidation(false, OfflineIntegrityIssue.Unreadable, "无法计算校验和")
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                return LocalMediaValidation(
                    valid = false,
                    issue = OfflineIntegrityIssue.HashMismatch,
                    detail = "SHA-256 校验失败",
                    sha256 = actual,
                )
            }
            actual
        } else {
            null
        }
        val signature = detectSignature(file)
        if (!expectedSignature.isNullOrBlank() && expectedSignature != "unknown" && signature != expectedSignature) {
            return LocalMediaValidation(
                valid = false,
                issue = OfflineIntegrityIssue.HashMismatch,
                detail = "媒体标识不一致：$signature != $expectedSignature",
                sha256 = sha,
                signature = signature,
            )
        }
        return LocalMediaValidation(true, sha256 = sha, signature = signature)
    }

    fun detectSignature(file: File): String {
        val header = ByteArray(64)
        val read = runCatching {
            file.inputStream().use { input -> input.read(header) }
        }.getOrDefault(-1)
        if (read < 4) return "unknown"
        val ascii = header.copyOfRange(0, minOf(read, header.size)).toString(Charsets.ISO_8859_1)
        val trimmed = ascii.removePrefix("\u00EF\u00BB\u00BF").trimStart {
            it == ' ' || it == '\t' || it == '\r' || it == '\n' || it == '\uFEFF'
        }
        return when {
            ascii.startsWith("FLV") -> "flv"
            ascii.length >= 8 && (ascii.substring(4, 8) == "ftyp" || ascii.substring(4, 8) == "styp") -> "ftyp"
            ascii.startsWith("\u001A\u0045\u00DF\u00A3") -> "matroska"
            read >= 1 && (header[0].toInt() and 0xFF) == 0x47 -> "mpegts"
            trimmed.startsWith("{") || trimmed.startsWith("[") -> "json"
            trimmed.startsWith("<") -> "xml"
            ascii.startsWith("ID3") -> "mp3"
            ascii.startsWith("\u00FF\u00FB") || ascii.startsWith("\u00FF\u00F3") ||
                ascii.startsWith("\u00FF\u00F2") -> "mp3"
            ascii.startsWith("fLaC") -> "flac"
            ascii.startsWith("OggS") -> "ogg"
            ascii.startsWith("GIF8") -> "gif"
            ascii.length >= 12 && ascii.startsWith("RIFF") && ascii.substring(8, 12) == "WEBP" -> "webp"
            ascii.length >= 12 && ascii.startsWith("RIFF") && ascii.substring(8, 12) == "WAVE" -> "wav"
            trimmed.startsWith("#EXTM3U") -> "m3u8"
            ascii.startsWith("\u00FF\u00D8") -> "jpeg"
            ascii.startsWith("\u0089PNG") -> "png"
            else -> "unknown"
        }
    }

    fun isErrorDocument(signature: String?): Boolean =
        signature == "json" || signature == "xml"
}
