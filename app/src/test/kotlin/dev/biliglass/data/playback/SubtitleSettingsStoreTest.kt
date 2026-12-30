package dev.biliglass.data.playback

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.UUID

class SubtitleSettingsStoreTest {
    private fun tempFile(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "biliglass-subtitle-settings-${UUID.randomUUID()}")
        dir.mkdirs()
        return File(dir, "subtitle-settings.json")
    }

    @Test
    fun defaultsUseSmallWhiteTextWithShadowAndAreHidden() {
        val defaults = SubtitleStyleSettings()
        assertEquals(false, defaults.enabled)
        assertEquals(15f, defaults.fontSizeSp)
        assertEquals(19f, defaults.fullscreenFontSizeSp)
        assertEquals(0f, defaults.strokeWidth)
        assertEquals(0f, defaults.backgroundOpacity)
        assertEquals(0xFFFFFFFFL, defaults.textColorArgb)
    }

    @Test
    fun legacyDefaultsMigrateToTheNewWhiteTextStyleAndAreHidden() = runTest {
        val file = tempFile()
        try {
            file.writeText(
                """{"enabled":true,"fontSizeSp":18.0,"fullscreenFontSizeSp":22.0,"fontWeight":700,"strokeWidth":2.2,"textOpacity":1.0,"backgroundOpacity":0.55,"bottomMarginDp":64.0,"horizontalMarginDp":16.0,"offsetX":0.0,"offsetY":0.0,"textColorArgb":4294967295,"strokeColorArgb":4278190080,"selectedLanguage":null,"showTranslation":false,"translationTargetLanguage":null}""",
            )
            val loaded = SubtitleSettingsStore(file).load()

            assertEquals(false, loaded.enabled)
            assertEquals(15f, loaded.fontSizeSp)
            assertEquals(19f, loaded.fullscreenFontSizeSp)
            assertEquals(0f, loaded.strokeWidth)
            assertEquals(0f, loaded.backgroundOpacity)
            assertEquals(0xFFFFFFFFL, loaded.textColorArgb)
            assertEquals(SubtitleStyleSettings.CurrentStyleVersion, loaded.styleVersion)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun legacyCustomValuesSurviveMigrationAndCurrentVersionIsUntouched() = runTest {
        val file = tempFile()
        try {
            file.writeText(
                """{"enabled":true,"fontSizeSp":30.0,"fullscreenFontSizeSp":22.0,"fontWeight":600,"strokeWidth":2.2,"textOpacity":0.8,"backgroundOpacity":0.2,"bottomMarginDp":80.0,"horizontalMarginDp":16.0,"offsetX":0.0,"offsetY":0.0,"textColorArgb":4288407551,"strokeColorArgb":4278190080}""",
            )
            val migrated = SubtitleSettingsStore(file).load()
            assertEquals(30f, migrated.fontSizeSp)
            assertEquals(19f, migrated.fullscreenFontSizeSp)
            assertEquals(0.2f, migrated.backgroundOpacity)
            assertEquals(0xFF9BE7FFL, migrated.textColorArgb)

            val store = SubtitleSettingsStore(file)
            store.update { it.copy(backgroundOpacity = 0.55f, textColorArgb = 0xFFFFFFFFL, fontSizeSp = 18f) }
            val reloaded = SubtitleSettingsStore(file).load()
            assertEquals(18f, reloaded.fontSizeSp)
            assertEquals(0.55f, reloaded.backgroundOpacity)
            assertEquals(0xFFFFFFFFL, reloaded.textColorArgb)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun previousBlackDefaultMigratesToWhiteAndHidden() = runTest {
        val file = tempFile()
        try {
            file.writeText(
                """{"enabled":true,"fontSizeSp":15.0,"fullscreenFontSizeSp":19.0,"fontWeight":700,"strokeWidth":0.0,"textOpacity":1.0,"backgroundOpacity":0.0,"bottomMarginDp":64.0,"horizontalMarginDp":16.0,"offsetX":0.0,"offsetY":0.0,"textColorArgb":4278190080,"strokeColorArgb":4278190080,"styleVersion":2}""",
            )
            val loaded = SubtitleSettingsStore(file).load()

            assertEquals(false, loaded.enabled)
            assertEquals(0xFFFFFFFFL, loaded.textColorArgb)
            assertEquals(SubtitleStyleSettings.CurrentStyleVersion, loaded.styleVersion)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun enablingSubtitlesPersistsAcrossReload() = runTest {
        val file = tempFile()
        try {
            val store = SubtitleSettingsStore(file)
            store.load()
            val enabled = store.update { it.copy(enabled = true) }

            assertEquals(true, enabled.enabled)
            assertEquals(true, SubtitleSettingsStore(file).load().enabled)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }
}
