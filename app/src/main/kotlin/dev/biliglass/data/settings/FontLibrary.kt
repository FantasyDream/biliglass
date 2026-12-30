package dev.biliglass.data.settings

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.CopyOption
import java.nio.file.Files
import java.nio.file.StandardCopyOption

sealed interface FontImportResult {
    data class Success(val fileName: String, val replaced: Boolean) : FontImportResult
    data class Failure(val message: String) : FontImportResult
}

/** Validates and manages app-private custom font files without depending on Android APIs. */
class FontLibrary(
    private val fontDir: File,
    private val maxFontBytes: Long = MAX_FONT_BYTES,
) {
    init {
        require(maxFontBytes in 1L..MAX_FONT_BYTES) { "maxFontBytes out of range" }
    }

    fun listFonts(): List<File> {
        if (!fontDir.isDirectory) return emptyList()
        val root = canonicalRoot() ?: return emptyList()
        return fontDir.listFiles().orEmpty()
            .filter { file ->
                file.isFile &&
                    safeFontName(file.name) == file.name &&
                    isInsideRoot(file, root) &&
                    isValidFontFile(file, maxFontBytes)
            }
            .sortedWith(compareBy({ it.name.lowercase() }, { it.name }))
    }

    @Synchronized
    fun importFont(fileName: String, bytes: ByteArray, overwrite: Boolean = false): FontImportResult {
        val safeName = safeFontName(fileName)
            ?: return FontImportResult.Failure("字体名称无效或格式不受支持")
        return importValidated(safeName, bytes, overwrite)
    }

    @Synchronized
    fun importFont(fileName: String, input: InputStream, overwrite: Boolean = false): FontImportResult {
        val safeName = safeFontName(fileName)
            ?: return FontImportResult.Failure("字体名称无效或格式不受支持")
        val bytes = try {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                total += read
                if (total > maxFontBytes) {
                    return FontImportResult.Failure("字体文件超过大小上限")
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        } catch (_: IOException) {
            return FontImportResult.Failure("读取字体文件失败")
        }
        return importValidated(safeName, bytes, overwrite)
    }

    @Synchronized
    fun deleteFont(fileName: String): Boolean {
        val root = canonicalRoot(create = false) ?: return false
        val safeName = safeFontName(fileName) ?: return false
        val target = targetFor(safeName, root) ?: return false
        if (!target.isFile) return false
        return runCatching { target.delete() }.getOrDefault(false)
    }

    fun resolve(fileName: String?): File? {
        val safeName = safeFontName(fileName ?: return null) ?: return null
        val root = canonicalRoot(create = false) ?: return null
        val target = targetFor(safeName, root) ?: return null
        return target.takeIf {
            it.isFile && it.length() in 1L..maxFontBytes && isValidFontFile(it, maxFontBytes)
        }
    }

    fun exists(fileName: String?): Boolean = resolve(fileName) != null

    fun selectedFontExists(selectedName: String?): Boolean = exists(selectedName)

    private fun importValidated(
        safeName: String,
        bytes: ByteArray,
        overwrite: Boolean,
    ): FontImportResult {
        if (bytes.isEmpty()) return FontImportResult.Failure("字体文件为空")
        if (bytes.size.toLong() > maxFontBytes) {
            return FontImportResult.Failure("字体文件超过大小上限")
        }
        if (!isValidFontHeader(bytes)) {
            return FontImportResult.Failure("文件不是有效的 TTF、OTF 或 TTC 字体")
        }
        val root = canonicalRoot(create = true) ?: return FontImportResult.Failure("字体目录不可用")
        val target = targetFor(safeName, root) ?: return FontImportResult.Failure("字体名称无效")
        val replaced = target.exists()
        if (replaced && !overwrite) {
            return FontImportResult.Failure("已存在同名字体：$safeName")
        }
        if (!writeAtomically(target, bytes, overwrite)) {
            return FontImportResult.Failure("写入字体文件失败")
        }
        return FontImportResult.Success(safeName, replaced)
    }

    private fun writeAtomically(target: File, bytes: ByteArray, overwrite: Boolean): Boolean {
        val directory = target.parentFile ?: return false
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
        val temp = runCatching { File.createTempFile(".font-import-", ".tmp", directory) }.getOrNull()
            ?: return false
        return try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            val options = if (overwrite) {
                arrayOf<CopyOption>(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                arrayOf<CopyOption>(StandardCopyOption.ATOMIC_MOVE)
            }
            try {
                Files.move(temp.toPath(), target.toPath(), *options)
            } catch (_: AtomicMoveNotSupportedException) {
                val fallback = if (overwrite) {
                    arrayOf<CopyOption>(StandardCopyOption.REPLACE_EXISTING)
                } else {
                    emptyArray<CopyOption>()
                }
                Files.move(temp.toPath(), target.toPath(), *fallback)
            }
            true
        } catch (_: IOException) {
            false
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun ensureFontDirectory(): Boolean =
        fontDir.isDirectory || fontDir.mkdirs() || fontDir.isDirectory

    private fun canonicalRoot(create: Boolean = false): File? = runCatching {
        when {
            create && !ensureFontDirectory() -> null
            !create && !fontDir.isDirectory -> null
            else -> fontDir.canonicalFile
        }
    }.getOrNull()

    private fun targetFor(safeName: String, root: File): File? {
        val target = File(root, safeName)
        val canonical = runCatching { target.canonicalFile }.getOrNull() ?: return null
        return target.takeIf { isInsideRoot(canonical, root) }
    }

    private fun isInsideRoot(file: File, root: File): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return canonical.parentFile == root
    }

    companion object {
        const val MAX_FONT_BYTES = 16L * 1024L * 1024L
        private const val MAX_FONT_NAME_LENGTH = 96
        private val EXTENSIONS = setOf("ttf", "otf", "ttc")
        private val SAFE_NAME = Regex("[A-Za-z0-9._-]{1,$MAX_FONT_NAME_LENGTH}")
        private val MAGIC_TAGS = setOf("OTTO", "true", "typ1", "ttcf")

        fun safeFontName(rawName: String): String? {
            val name = rawName.trim()
            if (name.isEmpty() || name.length > MAX_FONT_NAME_LENGTH) return null
            if (name.startsWith('.') || name.contains("..")) return null
            if (name.any { it == '/' || it == '\\' } || !SAFE_NAME.matches(name)) return null
            val extension = name.substringAfterLast('.', "").lowercase()
            if (extension !in EXTENSIONS) return null
            return name
        }

        fun isValidFontHeader(header: ByteArray): Boolean {
            if (header.size < 4) return false
            val sfntV1 = header[0] == 0.toByte() && header[1] == 1.toByte() &&
                header[2] == 0.toByte() && header[3] == 0.toByte()
            if (sfntV1) return true
            val tag = String(header, 0, 4, Charsets.ISO_8859_1)
            return tag in MAGIC_TAGS
        }

        fun isValidFontFile(file: File, maxBytes: Long = MAX_FONT_BYTES): Boolean = runCatching {
            if (!file.isFile || file.length() !in 1L..maxBytes) return@runCatching false
            val header = ByteArray(4)
            FileInputStream(file).use { input ->
                if (input.read(header) != header.size) return@runCatching false
            }
            isValidFontHeader(header)
        }.getOrDefault(false)
    }
}
