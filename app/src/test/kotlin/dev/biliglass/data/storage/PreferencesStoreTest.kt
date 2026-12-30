package dev.biliglass.data.storage

import dev.biliglass.designsystem.theme.ThemeMode
import dev.biliglass.navigation.RootTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PreferencesStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test
    fun deviceAndAccountSettingsSurviveStoreRecreationWithConsistentFirstFrame(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("settings")
        val deviceFile = File(directory, "device.preferences_pb")
        val accountFile = File(directory, "accounts.preferences_pb")
        val scope1 = newScope()
        val store1 = PreferencesStore.createForFiles(deviceFile, accountFile, scope1)

        store1.updateTheme { current ->
            current.copy(
                themeMode = ThemeMode.Dark,
                dynamicColor = true,
                pureBlack = true,
                translucent = true,
                reduceMotion = true,
            )
        }
        store1.updateTextScale(1.25f)
        store1.updateNavigation(
            rootTabId = "dynamics",
            homeTabId = "live",
            style = AppNavigationStyle.Rail,
        )
        store1.updateFeedAnchor(index = 7, id = "occ-7", offset = 42)
        store1.updatePlayback("user:1001") { playback ->
            playback.copy(
                quality = PlaybackQuality.Q720p,
                codec = CodecPreference.Hevc,
                preferDash = false,
                autoPlayNext = false,
                rememberProgress = true,
            )
        }
        store1.updateAccount("user:1001") { it.copy(historyPaused = true) }

        val savedDevice = store1.deviceSettingsNow()
        val savedAccount = store1.accountSettingsNow("user:1001")
        scope1.coroutineContext[Job]?.cancelAndJoin()

        // Simulate process death and a new first frame with the same files.
        val scope2 = newScope()
        val store2 = PreferencesStore.createForFiles(deviceFile, accountFile, scope2)
        val firstDevice = withTimeout(5_000) { store2.deviceSettings.first() }
        val firstAccount = withTimeout(5_000) { store2.accountSettings("user:1001").first() }
        assertEquals(savedDevice, firstDevice)
        assertEquals(savedAccount, firstAccount)
        assertEquals(ThemeMode.Dark, firstDevice.themeMode)
        assertTrue(firstDevice.pureBlack)
        assertEquals(1.25f, firstDevice.textScale)
        assertEquals(AppNavigationStyle.Rail, firstDevice.navigationStyle)
        assertEquals("dynamics", firstDevice.rootTabId)
        assertEquals("recommend", firstDevice.homeTabId)
        assertTrue("live" !in firstDevice.homeTabOrder)
        assertEquals(listOf(RootTab.Home, RootTab.Live, RootTab.Dynamics, RootTab.Mine), firstDevice.orderedRootTabs())
        assertEquals(7, firstDevice.feedAnchorIndex)
        assertEquals("occ-7", firstDevice.feedAnchorId)
        assertEquals(42, firstDevice.feedAnchorOffset)

        val options = firstDevice.themeOptions(systemDark = false)
        assertTrue(options.dark)
        assertEquals(ThemeMode.Dark, options.mode)
        assertTrue(options.pureBlack)
        assertTrue(options.dynamicColor)
        assertTrue(options.translucent)
        assertTrue(options.reduceMotion)
        assertEquals(1.25f, options.textScale)

        assertEquals(PlaybackQuality.Q720p, firstAccount.playback.quality)
        assertEquals(CodecPreference.Hevc, firstAccount.playback.codec)
        assertFalse(firstAccount.playback.preferDash)
        assertFalse(firstAccount.playback.autoPlayNext)
        assertTrue(firstAccount.playback.rememberProgress)
        assertTrue(firstAccount.historyPaused)

        // Account settings are isolated per owner; another account and anonymous keep defaults.
        assertEquals(AccountSettings(), store2.accountSettingsNow("user:2002"))
        assertEquals(AccountSettings(), store2.accountSettingsNow("anon"))
        scope2.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun systemThemeFollowsSystemAndTextScaleCanResetToSystem(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("theme")
        val scope = newScope()
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
        val defaults = store.deviceSettingsNow()
        assertEquals(ThemeMode.System, defaults.themeMode)
        assertFalse(defaults.themeOptions(systemDark = true).dark == false)
        assertTrue(defaults.themeOptions(systemDark = true).dark)
        assertFalse(defaults.themeOptions(systemDark = false).dark)
        assertNull(defaults.themeOptions(systemDark = false).textScale)

        store.updateDevice { it.copy(themeMode = ThemeMode.Light) }
        assertFalse(store.deviceSettingsNow().themeOptions(systemDark = true).dark)
        store.updateTextScale(9.0f) // out of accepted range -> reset to system
        assertNull(store.deviceSettingsNow().textScale)
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun legacyReaderRemainsAvailableAndMigrationIsOneShot(): Unit = runBlocking {
        val legacyDevice = mapOf<String, Any?>(
            "theme" to "amoled",
            "font_scale" to "1.25",
            "navigation_mode" to "side",
            "default_tab" to 1,
        )
        val readDevice = LegacySettingsReader.readDevice(legacyDevice)
        assertEquals(ThemeMode.Dark, readDevice.themeMode)
        assertTrue(readDevice.pureBlack)
        assertEquals(1.25f, readDevice.textScale)
        assertEquals(AppNavigationStyle.Rail, readDevice.navigationStyle)
        assertEquals("dynamics", readDevice.rootTabId)

        val directory = temporaryFolder.newFolder("migration")
        val scope = newScope()
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
        store.migrateLegacyDevice(legacyDevice)
        val migrated = store.deviceSettingsNow()
        assertEquals(ThemeMode.Dark, migrated.themeMode)
        assertTrue(migrated.pureBlack)
        assertEquals(1.25f, migrated.textScale)
        assertEquals(AppNavigationStyle.Rail, migrated.navigationStyle)
        assertEquals("dynamics", migrated.rootTabId)

        store.migrateLegacyDevice(mapOf("theme" to "light", "font_scale" to 2.0f))
        val afterSecondMigrate = store.deviceSettingsNow()
        assertEquals(ThemeMode.Dark, afterSecondMigrate.themeMode)
        assertEquals(1.25f, afterSecondMigrate.textScale)

        val legacyPlayback = mapOf<String, Any?>(
            "play_quality" to "64",
            "video_codec" to "hevc",
            "auto_play" to false,
            "remember_progress" to false,
        )
        val readPlayback = LegacySettingsReader.readPlayback(legacyPlayback)
        assertEquals(PlaybackQuality.Q720p, readPlayback.quality)
        assertEquals(CodecPreference.Hevc, readPlayback.codec)
        assertFalse(readPlayback.autoPlayNext)
        assertFalse(readPlayback.rememberProgress)
        store.migrateLegacyPlayback("user:1001", legacyPlayback)
        val migratedPlayback = store.accountSettingsNow("user:1001").playback
        assertEquals(PlaybackQuality.Q720p, migratedPlayback.quality)
        assertEquals(CodecPreference.Hevc, migratedPlayback.codec)
        assertFalse(migratedPlayback.autoPlayNext)
        assertFalse(migratedPlayback.rememberProgress)
        store.migrateLegacyPlayback("user:1001", mapOf("play_quality" to "32"))
        assertEquals(PlaybackQuality.Q720p, store.accountSettingsNow("user:1001").playback.quality)
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun enumStableKeysUseWireStringsAndUnknownFallsBack() {
        assertEquals(ThemeMode.Dark, themeModeFromStableKey("dark"))
        assertEquals(ThemeMode.System, themeModeFromStableKey("future-mode"))
        assertEquals(AppNavigationStyle.BottomBar, AppNavigationStyle.fromStableKey("bottom_bar"))
        assertEquals(AppNavigationStyle.Auto, AppNavigationStyle.fromStableKey("2"))
        assertEquals(PlaybackQuality.Q1080p, PlaybackQuality.fromStableKey("1080p"))
        assertEquals(CodecPreference.Av1, CodecPreference.fromStableKey("av1"))
        assertEquals(CodecPreference.Auto, CodecPreference.fromStableKey("future-codec"))
    }

    @Test
    fun legacyLiveHomePreferencesMigrateToFourRootFiveChannelModel(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("legacy_live_navigation")
        val scope = newScope()
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )

        store.updateDevice { current ->
            current.copy(
                rootTabId = "home",
                homeTabId = "live",
                homeTabOrder = "recommend,hot,live,category,bangumi,cinema",
                hiddenHomeTabs = emptySet(),
                rootTabOrder = "home,dynamics,mine",
            )
        }
        val migrated = store.deviceSettingsNow()
        assertEquals(RootTab.Live.id, migrated.rootTabId)
        assertEquals("recommend", migrated.homeTabId)
        assertEquals("recommend,hot,category,bangumi,cinema", migrated.homeTabOrder)
        assertTrue("live" !in migrated.orderedHomeTabs())
        assertEquals(
            listOf(RootTab.Home, RootTab.Live, RootTab.Dynamics, RootTab.Mine),
            migrated.orderedRootTabs(),
        )

        store.updateDevice { current ->
            current.copy(
                rootTabId = "home",
                homeTabId = "live",
                homeTabOrder = "recommend,hot,live,category,bangumi,cinema",
                hiddenHomeTabs = setOf("live"),
                rootTabOrder = "home,live,dynamics,mine",
            )
        }
        val hiddenLive = store.deviceSettingsNow()
        assertTrue(RootTab.Live.id in hiddenLive.hiddenRootTabs)
        assertTrue("live" !in hiddenLive.hiddenHomeTabs)
        assertFalse(hiddenLive.visibleRootTabs().any { it == RootTab.Live })
        assertEquals(RootTab.Home.id, hiddenLive.rootTabId)
        assertEquals("recommend", hiddenLive.homeTabId)

        store.updateDevice { current ->
            current.copy(
                rootTabId = "dynamics",
                homeTabId = "live",
                homeTabOrder = "cinema,recommend,hot,live,category,bangumi",
                hiddenHomeTabs = emptySet(),
                hiddenRootTabs = emptySet(),
                rootTabOrder = "mine,home,dynamics",
            )
        }
        val custom = store.deviceSettingsNow()
        assertEquals(RootTab.Dynamics.id, custom.rootTabId)
        assertEquals("cinema", custom.homeTabId)
        assertEquals("cinema,recommend,hot,category,bangumi", custom.homeTabOrder)
        assertEquals("mine,home,live,dynamics", custom.rootTabOrder)
        assertEquals(
            listOf(RootTab.Mine, RootTab.Home, RootTab.Live, RootTab.Dynamics),
            custom.orderedRootTabs(),
        )
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun legacyMigrationMovesLiveHomeChannelToLiveRootWhenApplicable(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("legacy_live_migration")
        val scope = newScope()
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
        store.migrateLegacyDevice(
            mapOf(
                "defaultHomePage" to 0,
                "homePage" to "live",
                "homeTabSort" to listOf("cinema", "recommend", "live", "hot", "category", "bangumi"),
            ),
        )
        val migrated = store.deviceSettingsNow()
        assertEquals(RootTab.Live.id, migrated.rootTabId)
        assertEquals("cinema", migrated.homeTabId)
        assertEquals("cinema,recommend,hot,category,bangumi", migrated.homeTabOrder)
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun offlineDocumentsProviderDefaultsOffAndSyncsArchiveMigrationAndListener(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("offline_documents")
        val scope = newScope()
        val observed = mutableListOf<Boolean>()
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        ) { settings ->
            observed += settings.offlineDocumentsProviderEnabled
        }
        assertFalse(store.deviceSettingsNow().offlineDocumentsProviderEnabled)

        store.updateDevice { it.copy(offlineDocumentsProviderEnabled = true) }
        assertTrue(store.deviceSettingsNow().offlineDocumentsProviderEnabled)
        assertEquals(true, observed.lastOrNull())

        val snapshot = store.exportArchiveSnapshot("user:1")
        assertEquals("true", snapshot.values[PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER])
        val report = store.applyArchiveSnapshot(
            "user:1",
            mapOf(PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER to "false"),
        )
        assertTrue(report.rejected.isEmpty())
        assertFalse(store.deviceSettingsNow().offlineDocumentsProviderEnabled)
        assertEquals(false, observed.lastOrNull())

        assertEquals(
            true,
            LegacySettingsReader.readDevice(mapOf("enableDocProvider" to true)).offlineDocumentsProviderEnabled,
        )
        val migrationDirectory = temporaryFolder.newFolder("offline_documents_migration")
        val migratedStore = PreferencesStore.createForFiles(
            File(migrationDirectory, "device.preferences_pb"),
            File(migrationDirectory, "accounts.preferences_pb"),
            scope,
        )
        migratedStore.migrateLegacyDevice(mapOf("enableDocProvider" to true))
        assertTrue(migratedStore.deviceSettingsNow().offlineDocumentsProviderEnabled)
        scope.coroutineContext[Job]?.cancelAndJoin()
    }
}
