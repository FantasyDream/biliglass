package dev.biliglass.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

class FontLibraryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun ttfBytes(extraBytes: Int = 16): ByteArray =
        byteArrayOf(0, 1, 0, 0) + ByteArray(extraBytes) { 0x41.toByte() }

    private fun otfBytes(extraBytes: Int = 16): ByteArray =
        "OTTO".encodeToByteArray() + ByteArray(extraBytes) { 0x42.toByte() }

    private fun ttcBytes(extraBytes: Int = 16): ByteArray =
        "ttcf".encodeToByteArray() + ByteArray(extraBytes) { 0x43.toByte() }

    @Test
    fun acceptsSupportedFontMagicHeaders() {
        assertTrue(FontLibrary.isValidFontHeader(byteArrayOf(0, 1, 0, 0)))
        assertTrue(FontLibrary.isValidFontHeader("OTTO".encodeToByteArray()))
        assertTrue(FontLibrary.isValidFontHeader("true".encodeToByteArray()))
        assertTrue(FontLibrary.isValidFontHeader("typ1".encodeToByteArray()))
        assertTrue(FontLibrary.isValidFontHeader("ttcf".encodeToByteArray()))
        assertFalse(FontLibrary.isValidFontHeader(byteArrayOf(0, 1, 0)))
        assertFalse(FontLibrary.isValidFontHeader("NOPE".encodeToByteArray()))
    }

    @Test
    fun importsBytesAndStreamsThenListsOnlyValidFonts() {
        val directory = temporaryFolder.newFolder("valid")
        val library = FontLibrary(directory)
        val ttf = ttfBytes()
        val otf = otfBytes()
        val ttc = ttcBytes()

        val first = library.importFont("A.ttf", ttf)
        assertTrue(first is FontImportResult.Success)
        assertFalse((first as FontImportResult.Success).replaced)

        val second = library.importFont("b.otf", ByteArrayInputStream(otf))
        assertTrue(second is FontImportResult.Success)
        val third = library.importFont("c.TTC", ttc)
        assertTrue(third is FontImportResult.Success)

        assertEquals(listOf("A.ttf", "b.otf", "c.TTC"), library.listFonts().map { it.name })
        assertTrue(library.exists("A.ttf"))
        assertTrue(library.selectedFontExists("b.otf"))
        assertNotNull(library.resolve("c.TTC"))
        assertNull(library.resolve("missing.ttf"))
        assertTrue(ttf.contentEquals(File(directory, "A.ttf").readBytes()))
        assertTrue(otf.contentEquals(File(directory, "b.otf").readBytes()))
        assertTrue(ttc.contentEquals(File(directory, "c.TTC").readBytes()))
    }

    @Test
    fun rejectsInvalidMagicExtensionsAndEmptyFiles() {
        val directory = temporaryFolder.newFolder("invalid")
        val library = FontLibrary(directory)

        assertTrue(library.importFont("not-font.ttf", "NOPE".encodeToByteArray()) is FontImportResult.Failure)
        assertTrue(library.importFont("fake.png", ttfBytes()) is FontImportResult.Failure)
        assertTrue(library.importFont("font", ttfBytes()) is FontImportResult.Failure)
        assertTrue(library.importFont("short.ttf", byteArrayOf(0, 1)) is FontImportResult.Failure)
        assertTrue(library.importFont("empty.ttf", ByteArray(0)) is FontImportResult.Failure)
        val invalidStream = library.importFont("stream-invalid.ttf", ByteArrayInputStream("bad!".encodeToByteArray()))
        assertTrue(invalidStream is FontImportResult.Failure)
        assertTrue(library.listFonts().isEmpty())
        assertEquals(emptyList<String>(), directory.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun rejectsPathTraversalAndNeverTouchesFilesOutsideFontDirectory() {
        val root = temporaryFolder.root
        val directory = File(root, "fonts").apply { mkdirs() }
        val outside = File(root, "escape.ttf").apply { writeBytes(ttfBytes()) }
        val originalOutside = outside.readBytes()
        val library = FontLibrary(directory)

        val unsafeNames = listOf(
            "../escape.ttf",
            "..\\escape.ttf",
            "/tmp/escape.ttf",
            "nested/evil.ttf",
            "C:\\evil.ttf",
            ".hidden.ttf",
            "bad..name.ttf",
        )
        unsafeNames.forEach { name ->
            val result = library.importFont(name, otfBytes())
            assertTrue("expected rejection for $name", result is FontImportResult.Failure)
        }

        assertFalse(library.deleteFont("../escape.ttf"))
        assertTrue(outside.exists())
        assertTrue(originalOutside.contentEquals(outside.readBytes()))
        assertTrue(library.listFonts().isEmpty())
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun duplicateNamesRequireExplicitOverwriteAndLeaveNoTemporaryFiles() {
        val directory = temporaryFolder.newFolder("duplicate")
        val library = FontLibrary(directory)
        val original = ttfBytes(extraBytes = 4)
        val replacement = ttfBytes(extraBytes = 8)

        assertTrue(library.importFont("same.ttf", original) is FontImportResult.Success)
        val duplicate = library.importFont("same.ttf", replacement)
        assertTrue(duplicate is FontImportResult.Failure)
        assertTrue(original.contentEquals(File(directory, "same.ttf").readBytes()))
        val duplicateStream = library.importFont("same.ttf", ByteArrayInputStream(replacement))
        assertTrue(duplicateStream is FontImportResult.Failure)

        val overwritten = library.importFont("same.ttf", replacement, overwrite = true)
        assertTrue(overwritten is FontImportResult.Success)
        assertTrue((overwritten as FontImportResult.Success).replaced)
        assertTrue(replacement.contentEquals(File(directory, "same.ttf").readBytes()))
        assertEquals(listOf("same.ttf"), directory.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun enforcesConfiguredSizeLimitForBytesAndStreams() {
        val directory = temporaryFolder.newFolder("size")
        val library = FontLibrary(directory, maxFontBytes = 8)
        assertEquals(16L * 1024L * 1024L, FontLibrary.MAX_FONT_BYTES)

        assertTrue(library.importFont("ok.ttf", ttfBytes(extraBytes = 4)) is FontImportResult.Success)
        assertTrue(library.importFont("big.ttf", ttfBytes(extraBytes = 5)) is FontImportResult.Failure)
        val oversizedStream = library.importFont("big-stream.ttf", ByteArrayInputStream(ttfBytes(extraBytes = 5)))
        assertTrue(oversizedStream is FontImportResult.Failure)

        val unboundedInput = object : InputStream() {
            override fun read(): Int = 0

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = length
        }
        assertTrue(library.importFont("infinite.ttf", unboundedInput) is FontImportResult.Failure)
        assertFalse(File(directory, "big.ttf").exists())
        assertFalse(File(directory, "big-stream.ttf").exists())
        assertFalse(File(directory, "infinite.ttf").exists())
    }

    @Test
    fun listsFilteredFontsAndDeleteRemovesOnlyRequestedFont() {
        val directory = temporaryFolder.newFolder("delete")
        File(directory, "corrupt.ttf").writeBytes("not a font".encodeToByteArray())
        File(directory, "wrong.txt").writeBytes(ttfBytes())
        File(directory, "valid.ttf").writeBytes(ttfBytes())
        File(directory, "valid.otf").writeBytes(otfBytes())
        File(directory, "folder.ttf").mkdirs()
        val library = FontLibrary(directory)

        assertEquals(listOf("valid.otf", "valid.ttf"), library.listFonts().map { it.name })
        assertNull(library.resolve("corrupt.ttf"))
        assertNull(library.resolve("wrong.txt"))
        assertTrue(library.deleteFont("valid.ttf"))
        assertFalse(library.deleteFont("valid.ttf"))
        assertFalse(library.exists("valid.ttf"))
        assertTrue(library.selectedFontExists("valid.otf"))
        assertFalse(File(directory, "valid.ttf").exists())
        assertTrue(File(directory, "valid.otf").exists())
    }
}
