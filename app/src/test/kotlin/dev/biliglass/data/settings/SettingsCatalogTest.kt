package dev.biliglass.data.settings

import dev.biliglass.data.storage.AppNavigationStyle
import dev.biliglass.data.storage.CertificatePolicy
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.LegacySettingsReader
import dev.biliglass.data.storage.LogLevel
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.data.storage.PreferencesStore
import dev.biliglass.data.storage.ProxyMode
import dev.biliglass.data.storage.RecommendFilterDefault
import dev.biliglass.designsystem.theme.ThemeMode
import dev.biliglass.navigation.RootTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SettingsCatalogTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun newStore(name: String, scope: CoroutineScope): PreferencesStore {
        val directory = temporaryFolder.newFolder(name)
        return PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
    }

    @Test
    fun catalogSearchFindsNameKeyAndAliasAcrossRequiredSections() {
        assertTrue(SettingsCatalog.search("深色").any { it.key == PreferenceKeys.THEME_MODE })
        assertTrue(SettingsCatalog.search("dark").any { it.key == PreferenceKeys.THEME_MODE })
        assertTrue(SettingsCatalog.search("playback.quality").any { it.key == PreferenceKeys.PLAYBACK_QUALITY })
        assertTrue(SettingsCatalog.search("appFontWeightV2").any { it.key == PreferenceKeys.THEME_FONT_WEIGHT })
        assertTrue(SettingsCatalog.search("retryCount").any { it.key == PreferenceKeys.NETWORK_RETRY_COUNT })
        assertTrue(SettingsCatalog.search("消息与私信").any { it.key == "action.message_settings" })
        assertTrue(SettingsCatalog.search("内容过滤").any { it.key == "discovery_filter_settings" })
        assertTrue(SettingsCatalog.search("默认画质").any { it.key == PreferenceKeys.PLAYBACK_QUALITY })
        assertTrue(SettingsCatalog.search("日志").any { it.key == "action.logs" })
        assertTrue(SettingsCatalog.search("不存在的设置xyz").isEmpty())
        val sections = SettingsCatalog.sectionsWith(SettingsCatalog.all()).map { it.first }
        assertEquals(SettingsSection.entries.toList(), sections)
        assertEquals(9, sections.size)
        for (entry in SettingsCatalog.all()) {
            assertNotNull(entry.title)
            assertNotNull(entry.subtitle)
            assertTrue(entry.key.isNotBlank())
        }
    }

    @Test
    fun groupsCoverAllSectionsInThreeOrderedGroups() {
        val groups = SettingsCatalog.groups()
        assertEquals(listOf("界面与导航", "播放与网络", "隐私与数据"), groups.map { it.title })
        assertEquals(3, groups.map { it.id }.distinct().size)
        assertEquals(
            listOf(
                listOf(SettingsSection.Appearance, SettingsSection.Typography, SettingsSection.Navigation),
                listOf(SettingsSection.Playback, SettingsSection.Danmaku, SettingsSection.Network),
                listOf(SettingsSection.Privacy, SettingsSection.Storage, SettingsSection.Diagnostics),
            ),
            groups.map { it.sections },
        )
        val allGrouped = groups.flatMap { it.sections }
        assertEquals(SettingsSection.entries.toList(), allGrouped)
        assertEquals(SettingsSection.entries.size, allGrouped.distinct().size)
    }

    @Test
    fun discoveryFilterActionIsSearchableAndNavigationOptionsMatchNewModel() {
        val filterEntry = SettingsCatalog.find("discovery_filter_settings")
        assertNotNull(filterEntry)
        assertEquals(SettingsSection.Privacy, filterEntry!!.section)
        assertEquals(SettingControl.Action, filterEntry.control)
        assertEquals("内容过滤", filterEntry.title)
        assertTrue(SettingsCatalog.search("内容过滤").any { it.key == "discovery_filter_settings" })

        val rootTabEntry = SettingsCatalog.find(PreferenceKeys.NAV_ROOT_TAB)!!
        assertEquals(listOf("home", "live", "dynamics", "mine"), rootTabEntry.options.map { it.value })
        val homeTabEntry = SettingsCatalog.find(PreferenceKeys.NAV_HOME_TAB)!!
        assertEquals(listOf("recommend", "hot", "category", "bangumi", "cinema"), homeTabEntry.options.map { it.value })
        assertFalse(homeTabEntry.options.any { it.value == "live" })
    }

    @Test
    fun defaultsRangesAndInvalidValuesAreSanitized(): Unit = runBlocking {
        val jobScope = scope()
        val store = newStore("ranges", jobScope)
        val defaults = store.deviceSettingsNow()
        assertEquals(ThemeMode.System, defaults.themeMode)
        assertEquals(AppNavigationStyle.Auto, defaults.navigationStyle)
        assertEquals(400, defaults.fontWeight)
        assertEquals(512, defaults.cacheLimitMb)
        assertEquals(2, defaults.networkRetryCount)
        assertEquals(PlaybackQuality.Auto, store.accountSettingsNow("anon").playback.quality)
        assertEquals(CodecPreference.Auto, store.accountSettingsNow("anon").playback.codec)

        store.updateDevice { current ->
            current.copy(
                fontWeight = 999,
                cardWidthDp = -20,
                rootTabOrder = "mine,invalid,mine",
                networkRetryCount = 99,
                networkRetryDelayMs = -1,
                proxyMode = ProxyMode.Manual,
                proxyHost = "  proxy.local  ",
                proxyPort = 99999,
                certificatePolicy = CertificatePolicy.AllowUser,
                logLevel = LogLevel.Debug,
                cacheLimitMb = 1,
                recommendFilterDefault = RecommendFilterDefault.Strict,
                recommendMinLikeRatio = 999f,
                danmaku = current.danmaku.copy(opacity = 8f, fontScale = 0.1f, speedSeconds = 100f, showArea = -3f),
            )
        }
        val sanitized = store.deviceSettingsNow()
        assertEquals(700, sanitized.fontWeight)
        assertEquals(0, sanitized.cardWidthDp)
        assertEquals("mine,home,live,dynamics", sanitized.rootTabOrder)
        assertEquals(5, sanitized.networkRetryCount)
        assertEquals(0, sanitized.networkRetryDelayMs)
        assertEquals("proxy.local", sanitized.proxyHost)
        assertEquals(65_535, sanitized.proxyPort)
        assertEquals(CertificatePolicy.AllowUser, sanitized.certificatePolicy)
        assertEquals(LogLevel.Debug, sanitized.logLevel)
        assertEquals(64, sanitized.cacheLimitMb)
        assertEquals(RecommendFilterDefault.Strict, sanitized.recommendFilterDefault)
        assertEquals(100f, sanitized.recommendMinLikeRatio)
        assertEquals(1f, sanitized.danmaku.opacity)
        assertEquals(0.5f, sanitized.danmaku.fontScale)
        assertEquals(15f, sanitized.danmaku.speedSeconds)
        assertEquals(0f, sanitized.danmaku.showArea)
        assertEquals(listOf(RootTab.Mine, RootTab.Home, RootTab.Live, RootTab.Dynamics), sanitized.orderedRootTabs())

        store.updatePlayback("user:42") { it.copy(speed = 99f, longPressSpeed = 0f, sleepTimerMinutes = 999) }
        val playback = store.accountSettingsNow("user:42").playback
        assertEquals(4f, playback.speed)
        assertEquals(1f, playback.longPressSpeed)
        assertEquals(240, playback.sleepTimerMinutes)
        jobScope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun archiveApplyIsAtomicAndRejectsUnknownKeys(): Unit = runBlocking {
        val jobScope = scope()
        val store = newStore("atomic", jobScope)
        store.applyArchiveSnapshot("user:7", mapOf(PreferenceKeys.THEME_MODE to "dark"))
        assertEquals(ThemeMode.Dark, store.deviceSettingsNow().themeMode)
        val rejected = store.applyArchiveSnapshot(
            "user:7",
            mapOf(
                PreferenceKeys.THEME_MODE to "light",
                PreferenceKeys.PLAYBACK_QUALITY to "1080p",
                "unknown.secret.key" to "x",
            ),
        )
        assertTrue(rejected.appliedKeys.isEmpty())
        assertTrue(rejected.rejected.containsKey("unknown.secret.key"))
        assertEquals(ThemeMode.Dark, store.deviceSettingsNow().themeMode)
        assertEquals(PlaybackQuality.Auto, store.accountSettingsNow("user:7").playback.quality)
        val accepted = store.applyArchiveSnapshot(
            "user:7",
            mapOf(
                PreferenceKeys.THEME_MODE to "light",
                PreferenceKeys.PLAYBACK_QUALITY to "1080p",
                PreferenceKeys.NETWORK_PROXY_PORT to "99999",
            ),
        )
        assertTrue(accepted.rejected.isEmpty())
        assertEquals(ThemeMode.Light, store.deviceSettingsNow().themeMode)
        assertEquals(PlaybackQuality.Q1080p, store.accountSettingsNow("user:7").playback.quality)
        assertEquals(65_535, store.deviceSettingsNow().proxyPort)
        jobScope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun legacyReaderMapsOldKeysAndSanitizesValues() {
        val legacy = mapOf<String, Any?>(
            "theme" to "amoled",
            "font_scale" to "1.5",
            "navigation_mode" to "bottom",
            "default_tab" to "mine",
            "enableShowDanmaku" to false,
            "danmakuOpacity" to 0.4,
            "banWordForRecommend" to "广告,刷屏",
            "retryCount" to 4,
            "enableHttp2" to true,
            "badCertificateCallback" to true,
            "recordSearchHistory" to false,
            "play_quality" to "80",
            "video_codec" to "av1",
            "playSpeedDefault" to 10f,
        )
        val device = LegacySettingsReader.readDevice(legacy)
        assertEquals(ThemeMode.Dark, device.themeMode)
        assertTrue(device.pureBlack == true)
        assertEquals(1.5f, device.textScale)
        assertEquals(AppNavigationStyle.BottomBar, device.navigationStyle)
        assertEquals("mine", device.rootTabId)
        assertEquals(false, device.danmaku?.enabled)
        assertEquals(0.4f, device.danmaku?.opacity)
        assertEquals("广告,刷屏", device.recommendBlockWords)
        assertEquals(4, device.networkRetryCount)
        assertEquals(true, device.http2Enabled)
        assertEquals(CertificatePolicy.AllowUser, device.certificatePolicy)
        assertEquals(false, device.privacySearchHistory)
        val playback = LegacySettingsReader.readPlayback(legacy)
        assertEquals(PlaybackQuality.Q1080p, playback.quality)
        assertEquals(CodecPreference.Av1, playback.codec)
        assertEquals(10f, playback.speed)
    }

    @Test
    fun deviceNavigationHelpersKeepAtLeastOneVisibleTab() {
        val settings = DeviceSettings(
            rootTabOrder = "dynamics,home,mine",
            hiddenRootTabs = setOf("home"),
            rootTabId = "dynamics",
        )
        assertEquals(listOf(RootTab.Dynamics, RootTab.Home, RootTab.Live, RootTab.Mine), settings.orderedRootTabs())
        assertFalse(settings.visibleRootTabs().any { it == RootTab.Home })
        assertEquals(RootTab.Dynamics, settings.visibleRootTabs().first())
        assertEquals(listOf(RootTab.Dynamics, RootTab.Live, RootTab.Mine), settings.visibleRootTabs())
        val defaults = DeviceSettings()
        assertEquals("recommend,hot,category,bangumi,cinema", defaults.homeTabOrder)
        assertEquals("home,live,dynamics,mine", defaults.rootTabOrder)
        assertEquals(RootTab.entries.toList(), defaults.orderedRootTabs())
    }

    @Test
    fun legacyAdditionalKeysMapToTypedSettings() {
        val device = LegacySettingsReader.readDevice(
            mapOf(
                "useSideBar" to true,
                "defaultTextScale" to "1.2",
                "msgBadgeMode" to 0,
                "banRegex" to "^推广",
                "refreshRate" to "120",
            ),
        )
        assertEquals(AppNavigationStyle.Rail, device.navigationStyle)
        assertEquals(1.2f, device.textScale)
        assertEquals(false, device.messageShowSourceBadge)
        assertEquals("^推广", device.recommendBanRegex)
        assertEquals("high", device.refreshRateMode)
        assertEquals("app", LegacySettingsReader.readDevice(mapOf("appRcmd" to true)).recommendSource)
        assertEquals("web", LegacySettingsReader.readDevice(mapOf("appRcmd" to false)).recommendSource)
        assertNull(LegacySettingsReader.readDevice(mapOf("appRcmd" to false)).recommendFilterDefault)
        assertEquals("desktop", LegacySettingsReader.readDevice(mapOf("rcmdSource" to 2)).recommendSource)
        val piliTab = LegacySettingsReader.readDevice(mapOf("defaultHomePage" to 1))
        assertEquals("dynamics", piliTab.rootTabId)
        assertNull(piliTab.homeTabId)
        assertEquals("home", LegacySettingsReader.readDevice(mapOf("defaultHomePage" to 0)).rootTabId)
        assertEquals("mine", LegacySettingsReader.readDevice(mapOf("defaultHomePage" to 2)).rootTabId)
        assertEquals("live", LegacySettingsReader.readDevice(mapOf("defaultHomePage" to "live")).rootTabId)
        assertEquals("pgc", LegacySettingsReader.readDevice(mapOf("defaultDynamicType" to 2)).dynamicDefaultTab)
        assertEquals("article", LegacySettingsReader.readDevice(mapOf("defaultDynamicType" to 3)).dynamicDefaultTab)
        assertEquals("time", LegacySettingsReader.readDevice(mapOf("replySortType" to 0)).commentSortType)
        assertEquals("hot", LegacySettingsReader.readDevice(mapOf("replySortType" to 1)).commentSortType)
        assertEquals("time", LegacySettingsReader.readDevice(mapOf("reply2SortType" to 0)).replySortType)
        assertEquals("hot", LegacySettingsReader.readDevice(mapOf("reply2SortType" to 1)).replySortType)

        val playback = LegacySettingsReader.readPlayback(
            mapOf(
                "defaultVideoQa" to "64",
                "preferCodecs" to "2",
                "bufferSec" to 8f,
            ),
        )
        assertEquals(PlaybackQuality.Q720p, playback.quality)
        assertEquals(CodecPreference.Hevc, playback.codec)
        assertEquals(8f, playback.bufferSeconds)
    }

    @Test
    fun parentDependenciesDisableChildrenAndAliasesAreSearchable() {
        assertTrue(SettingsCatalog.search("disableLikeMsg").any { it.key == PreferenceKeys.MESSAGE_NOTIFY_LIKES })
        assertTrue(SettingsCatalog.search("banRegex").any { it.key == PreferenceKeys.FILTER_BAN_REGEX })
        assertTrue(SettingsCatalog.search("深色 主题").any { it.key == PreferenceKeys.THEME_MODE })
        val regexEntry = SettingsCatalog.find(PreferenceKeys.FILTER_BAN_REGEX)!!
        assertFalse(regexEntry.enabledFor(mapOf(PreferenceKeys.FILTER_DEFAULT to "off")))
        assertTrue(regexEntry.enabledFor(mapOf(PreferenceKeys.FILTER_DEFAULT to "basic")))
        val notifyEntry = SettingsCatalog.find(PreferenceKeys.MESSAGE_NOTIFY_REPLIES)!!
        assertFalse(notifyEntry.enabledFor(mapOf(PreferenceKeys.MESSAGE_GLOBAL_DND to "true")))
        assertTrue(notifyEntry.enabledFor(mapOf(PreferenceKeys.MESSAGE_GLOBAL_DND to "false")))
    }

    @Test
    fun legacyNumericThemeModeMatchesPiliPlusEnumOrder() {
        assertEquals(ThemeMode.Light, LegacySettingsReader.readDevice(mapOf("themeMode" to 0)).themeMode)
        assertEquals(ThemeMode.Dark, LegacySettingsReader.readDevice(mapOf("themeMode" to 1)).themeMode)
        assertEquals(ThemeMode.System, LegacySettingsReader.readDevice(mapOf("themeMode" to 2)).themeMode)
    }

    @Test
    fun offlineDocumentsProviderSwitchIsSearchableAndDisabledByDefault() {
        val entry = SettingsCatalog.find(PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER)
        assertNotNull(entry)
        assertEquals(SettingControl.Toggle, entry!!.control)
        assertEquals(SettingsSection.Privacy, entry.section)
        assertTrue(SettingsCatalog.search("离线文档").any { it.key == PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER })
        assertTrue(SettingsCatalog.search("enableDocProvider").any { it.key == PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER })
        assertFalse(DeviceSettings().offlineDocumentsProviderEnabled)
    }
}
