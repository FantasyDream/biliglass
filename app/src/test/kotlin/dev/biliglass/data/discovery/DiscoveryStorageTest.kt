package dev.biliglass.data.discovery

import dev.biliglass.data.feed.FeedItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DiscoveryStorageTest {
    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("biliglass-discovery").toFile()
        DiscoveryRuntime.reset()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
        DiscoveryRuntime.reset()
    }

    @Test
    fun filterSettingsSurviveRepositoryRecreationAndUpdateRuntime() = runBlocking {
        val storage = DiscoveryStorage.createForDirectory(directory)
        val filter = DiscoveryFilter(
            enabled = true,
            minDurationSec = 90,
            minPlayCount = 1000,
            minLikeRatioPercent = 3,
            banWords = listOf(" 标题党 ", "", "切片"),
            banRegex = " 震惊.* ",
            exemptFollowed = false,
            applyToRelated = true,
        )
        val saved = storage.filterRepository.save(filter)
        assertTrue(saved.isSuccess)
        val sanitized = saved.getOrThrow()
        assertEquals(listOf("标题党", "切片"), sanitized.banWords)
        assertEquals("震惊.*", sanitized.banRegex)
        assertEquals(sanitized, DiscoveryRuntime.filter())

        val reloaded = FilterSettingsRepository(File(directory, "filter_settings.json")).loadSync()
        assertEquals(sanitized, reloaded)
        assertEquals(sanitized, DiscoveryRuntime.filter())
    }

    @Test
    fun corruptedFilterFileFallsBackToDefaults() {
        File(directory, "filter_settings.json").writeText("{broken")
        val repository = FilterSettingsRepository(File(directory, "filter_settings.json"))
        val loaded = repository.loadSync()
        assertEquals(DiscoveryFilter(), loaded)
        assertTrue(repository.loadError.value != null)
    }

    @Test
    fun storageCreationDoesNotOverwriteNewerRuntimeFilterFromPreferences() {
        val newer = DiscoveryFilter(enabled = true, banRegex = "新版正则")
        DiscoveryRuntime.updateFilter(newer)
        File(directory, "filter_settings.json").writeText(
            """{"enabled":true,"banRegex":"旧版正则"}""",
        )
        DiscoveryStorage.createForDirectory(directory)
        assertEquals("新版正则", DiscoveryRuntime.filter().banRegex)
    }

    @Test
    fun negativeFeedbackPersistsAndFiltersRecommendations() = runBlocking {
        val storage = DiscoveryStorage.createForDirectory(directory)
        val hidden = FeedItem(
            id = "BV1hidden",
            occurrenceId = "BV1hidden",
            title = "不想看",
            ownerName = "某个 UP",
            coverRes = 0,
            durationSec = 300,
            playCount = 1000,
            danmakuCount = 1,
            bvid = "BV1hidden",
            aid = 9007199254740993L,
            ownerMid = 777L,
        )
        assertTrue(storage.feedbackRepository.markNotInterested(hidden).isSuccess)
        assertTrue(storage.feedbackRepository.blockOwner(hidden).isSuccess)
        assertFalse(keepContent(hidden, FilterContext.Recommend))
        assertFalse(keepContent(hidden.copy(bvid = null, aid = null), FilterContext.Hot))
        assertFalse(keepContent(hidden.copy(title = "另一个", aid = null, bvid = null), FilterContext.Hot))
        assertTrue(keepContent(hidden.copy(bvid = "BVok", aid = 1L, ownerMid = 1L), FilterContext.Recommend))

        val reloaded = FeedbackRepository(File(directory, "negative_feedback.json")).loadSync()
        assertEquals(setOf("BV1hidden"), reloaded.hiddenBvids)
        assertEquals(setOf(9007199254740993L), reloaded.hiddenAids)
        assertEquals(setOf(777L), reloaded.blockedOwnerMids)

        assertTrue(storage.feedbackRepository.clear().isSuccess)
        assertTrue(DiscoveryRuntime.feedback().isEmpty)
        val cleared = FeedbackRepository(File(directory, "negative_feedback.json")).loadSync()
        assertTrue(cleared.isEmpty)
    }

    @Test
    fun blockOwnerUsesNameWhenMidIsMissing() = runBlocking {
        val repository = FeedbackRepository(File(directory, "negative_feedback.json")).apply { loadSync() }
        val item = FeedItem(
            id = "x",
            occurrenceId = "x",
            title = "t",
            ownerName = "匿名作者",
            coverRes = 0,
            durationSec = 10,
            playCount = 1,
            danmakuCount = 0,
        )
        assertTrue(repository.blockOwner(item).isSuccess)
        assertTrue(DiscoveryRuntime.feedback().blockedOwnerNames.contains("匿名作者"))
        assertFalse(keepContent(item, FilterContext.Hot))
    }
}
