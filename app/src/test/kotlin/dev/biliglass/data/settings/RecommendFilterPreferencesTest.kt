package dev.biliglass.data.settings

import dev.biliglass.data.discovery.DiscoveryFilter
import dev.biliglass.data.storage.PreferencesStore
import dev.biliglass.data.storage.RecommendFilterDefault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecommendFilterPreferencesTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun newStore(name: String, scope: CoroutineScope): PreferencesStore {
        val directory = temporaryFolder.newFolder(name)
        return PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
    }

    @Test
    fun deviceSettingsMapAllDiscoveryFilterFieldsIncludingBanRegex(): Unit = runBlocking {
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = newStore("mapping", jobScope)
        val filter = DiscoveryFilter(
            enabled = true,
            minDurationSec = 30,
            minPlayCount = 5_000,
            minLikeRatioPercent = 4,
            banWords = listOf("广告", "刷屏"),
            banRegex = "^推广",
            exemptFollowed = false,
            applyToRelated = true,
        )
        store.updateRecommendFilter(filter)
        val settings = store.deviceSettingsNow()
        assertEquals(30, settings.recommendMinDurationSeconds)
        assertEquals(5_000, settings.recommendMinPlay)
        assertEquals(4f, settings.recommendMinLikeRatio)
        assertEquals("广告,刷屏", settings.recommendBlockWords)
        assertEquals("^推广", settings.recommendBanRegex)
        assertFalse(settings.recommendExemptFollowed)
        assertTrue(settings.recommendFilterRelated)
        assertEquals(filter, store.recommendFilterFlow().first())
        assertEquals("^推广", store.recommendFilterNow().banRegex)

        store.updateRecommendFilter(filter.copy(enabled = false))
        assertEquals(RecommendFilterDefault.Off, store.deviceSettingsNow().recommendFilterDefault)
        // Sub-fields are kept while disabled so re-enabling restores the user's selection.
        assertEquals("^推广", store.deviceSettingsNow().recommendBanRegex)
        jobScope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun legacyDiscoveryJsonMigratesOnlyWhenDeviceFilterIsPristine(): Unit = runBlocking {
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = newStore("migration", jobScope)
        val legacyFile = File(temporaryFolder.root, "filter.json")
        legacyFile.writeText("""{"enabled":true,"minDurationSec":45,"banRegex":"spam","banWords":["广告"]}""")

        assertTrue(store.migrateLegacyDiscoveryFilter(legacyFile))
        val migrated = store.deviceSettingsNow()
        assertEquals(45, migrated.recommendMinDurationSeconds)
        assertEquals("spam", migrated.recommendBanRegex)
        assertEquals("广告", migrated.recommendBlockWords)

        // A modified device filter is not clobbered by a stale legacy file without force.
        store.updateDevice { it.copy(recommendBanRegex = "newer") }
        assertFalse(store.migrateLegacyDiscoveryFilter(legacyFile))
        assertEquals("newer", store.deviceSettingsNow().recommendBanRegex)
        jobScope.coroutineContext[Job]?.cancelAndJoin()
    }
}
