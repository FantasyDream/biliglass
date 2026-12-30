package dev.biliglass.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.biliglass.data.download.OfflineDocumentsProvider
import dev.biliglass.designsystem.theme.ThemeMode
import dev.biliglass.designsystem.theme.ThemeOptions
import dev.biliglass.designsystem.theme.VisualStyle
import dev.biliglass.navigation.RootTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

enum class AppNavigationStyle(val stableKey: String) {
    Auto("auto"),
    BottomBar("bottom_bar"),
    Rail("rail"),
    ;

    companion object {
        fun fromStableKey(key: String?): AppNavigationStyle =
            entries.firstOrNull { it.stableKey == key } ?: Auto
    }
}

enum class PlaybackQuality(val stableKey: String, val qn: Int?, val label: String) {
    Auto("auto", null, "自动"),
    HdrVivid("hdr_vivid", 129, "HDR Vivid"),
    Q8k("8k", 127, "8K"),
    DolbyVision("dolby_vision", 126, "杜比视界"),
    Hdr("hdr", 125, "HDR"),
    Q4k("4k", 120, "4K"),
    Q1080p60("1080p60", 116, "1080P 60帧"),
    Q1080pPlus("1080p+", 112, "1080P 高码率"),
    Restored("restored", 100, "智能修复"),
    Q1080p("1080p", 80, "1080P"),
    Q720p60("720p60", 74, "720P 60帧"),
    Q720p("720p", 64, "720P"),
    Q480p("480p", 32, "480P"),
    Q360p("360p", 16, "360P"),
    Q240p("240p", 6, "240P"),
    ;

    companion object {
        fun fromStableKey(key: String?): PlaybackQuality =
            entries.firstOrNull { it.stableKey == key } ?: Auto
    }
}

enum class CodecPreference(val stableKey: String) {
    Auto("auto"),
    Avc("avc"),
    Hevc("hevc"),
    Av1("av1"),
    ;

    companion object {
        fun fromStableKey(key: String?): CodecPreference =
            entries.firstOrNull { it.stableKey == key } ?: Auto
    }
}

enum class ProxyMode(val stableKey: String, val label: String) {
    System("system", "跟随系统"),
    Direct("direct", "直连"),
    Manual("manual", "手动代理"),
    ;

    companion object {
        fun fromStableKey(key: String?): ProxyMode =
            entries.firstOrNull { it.stableKey == key } ?: System
    }
}

enum class CertificatePolicy(val stableKey: String, val label: String) {
    Strict("strict", "严格校验"),
    AllowUser("allow_user", "信任用户证书"),
    ;

    companion object {
        fun fromStableKey(key: String?): CertificatePolicy =
            entries.firstOrNull { it.stableKey == key } ?: Strict
    }
}

enum class LogLevel(val stableKey: String, val label: String) {
    Error("error", "错误"),
    Warn("warn", "警告"),
    Info("info", "信息"),
    Debug("debug", "调试"),
    ;

    companion object {
        fun fromStableKey(key: String?): LogLevel =
            entries.firstOrNull { it.stableKey == key } ?: Info
    }
}

enum class RecommendFilterDefault(val stableKey: String, val label: String) {
    Off("off", "不过滤"),
    Basic("basic", "基础过滤"),
    Strict("strict", "严格过滤"),
    ;

    companion object {
        fun fromStableKey(key: String?): RecommendFilterDefault =
            entries.firstOrNull { it.stableKey == key } ?: Basic
    }
}

fun ThemeMode.toStableKey(): String = when (this) {
    ThemeMode.System -> "system"
    ThemeMode.Light -> "light"
    ThemeMode.Dark -> "dark"
}

fun themeModeFromStableKey(key: String?): ThemeMode = when (key) {
    "light" -> ThemeMode.Light
    "dark" -> ThemeMode.Dark
    else -> ThemeMode.System
}

data class DanmakuSettings(
    val enabled: Boolean = true,
    val opacity: Float = 1.0f,
    val fontScale: Float = 1.0f,
    val speedSeconds: Float = 7.0f,
    val showArea: Float = 0.5f,
    val merge: Boolean = false,
    val showVip: Boolean = true,
)

data class MessageSettings(
    val notifyReplies: Boolean = true,
    val notifyMentions: Boolean = true,
    val notifyLikes: Boolean = true,
    val notifySystem: Boolean = true,
    val notifyWhispers: Boolean = true,
    val showUnfollowed: Boolean = true,
    val autoDownloadImages: Boolean = false,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val blockedKeywords: List<String> = emptyList(),
)

data class DeviceSettings(
    val themeMode: ThemeMode = ThemeMode.System,
    val visualStyle: VisualStyle = VisualStyle.SoftGlass,
    val dynamicColor: Boolean = false,
    val pureBlack: Boolean = false,
    val translucent: Boolean = false,
    val reduceMotion: Boolean = false,
    val textScale: Float? = null,
    val navigationStyle: AppNavigationStyle = AppNavigationStyle.Auto,
    val rootTabId: String = RootTab.Home.id,
    val homeTabId: String = "recommend",
    val homeTabOrder: String = "recommend,hot,category,bangumi,cinema",
    val hiddenHomeTabs: Set<String> = emptySet(),
    val recommendSource: String = "web",
    val feedAnchorIndex: Int = 0,
    val feedAnchorId: String? = null,
    val feedAnchorOffset: Int = 0,
    val fontWeight: Int = 400,
    val rootTabOrder: String = "home,live,dynamics,mine",
    val hiddenRootTabs: Set<String> = emptySet(),
    val cardWidthDp: Int = 0,
    val recommendFilterDefault: RecommendFilterDefault = RecommendFilterDefault.Basic,
    val recommendBlockWords: String = "",
    val recommendMinDurationSeconds: Int = 0,
    val recommendMinPlay: Int = 0,
    val recommendMinLikeRatio: Float = 0f,
    val recommendExemptFollowed: Boolean = true,
    val recommendFilterRelated: Boolean = true,
    val networkRetryCount: Int = 2,
    val networkRetryDelayMs: Int = 500,
    val proxyMode: ProxyMode = ProxyMode.System,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val http2Enabled: Boolean = false,
    val certificatePolicy: CertificatePolicy = CertificatePolicy.Strict,
    val loggingEnabled: Boolean = true,
    val logLevel: LogLevel = LogLevel.Info,
    val privacySaveHistory: Boolean = true,
    val privacyIncognito: Boolean = false,
    val privacySearchHistory: Boolean = true,
    val privacyPersonalizedRecommend: Boolean = true,
    val autoUpdateCheck: Boolean = true,
    val updateUrl: String = "",
    val cacheLimitMb: Int = 512,
    val danmaku: DanmakuSettings = DanmakuSettings(),
    val message: MessageSettings = MessageSettings(),
    val customFontFamily: String = "",
    val vibrationEnabled: Boolean = true,
    val refreshRateMode: String = "system",
    val linkUnknownPolicy: String = "web",
    val dynamicDefaultTab: String = "all",
    val dynamicShowInteraction: Boolean = true,
    val dynamicAutoRefreshMinutes: Int = 0,
    val recommendBanRegex: String = "",
    val commentShowByDefault: Boolean = false,
    val commentSortType: String = "hot",
    val replySortType: String = "time",
    val messageGlobalDnd: Boolean = false,
    val messageImPushEnabled: Boolean = true,
    val messageShowSourceBadge: Boolean = true,
    val offlineDocumentsProviderEnabled: Boolean = false,
) {
    fun themeOptions(systemDark: Boolean): ThemeOptions = ThemeOptions(
        dark = when (themeMode) {
            ThemeMode.Dark -> true
            ThemeMode.Light -> false
            ThemeMode.System -> systemDark
        },
        mode = themeMode,
        visualStyle = visualStyle,
        dynamicColor = dynamicColor,
        pureBlack = pureBlack,
        translucent = translucent,
        reduceMotion = reduceMotion,
        textScale = textScale,
        fontWeight = fontWeight,
    )

    fun orderedRootTabs(): List<RootTab> {
        val byId = RootTab.entries.associateBy { it.id }
        return normalizeRootTabOrder(rootTabOrder).split(',').mapNotNull { byId[it.trim()] }
    }

    fun visibleRootTabs(): List<RootTab> =
        orderedRootTabs().filterNot { it.id in hiddenRootTabs }.ifEmpty { listOf(RootTab.Home) }

    fun orderedHomeTabs(): List<String> = normalizeHomeTabOrder(homeTabOrder).split(',').filter { it.isNotBlank() }

    fun visibleHomeTabs(): List<String> =
        orderedHomeTabs().filterNot { it in hiddenHomeTabs }.ifEmpty { listOf("recommend") }
}

data class PlaybackSettings(
    val quality: PlaybackQuality = PlaybackQuality.Auto,
    val codec: CodecPreference = CodecPreference.Auto,
    val preferDash: Boolean = true,
    val autoPlayNext: Boolean = true,
    val rememberProgress: Boolean = true,
    val speed: Float = 1.0f,
    val longPressSpeed: Float = 3.0f,
    val gestureSeek: Boolean = true,
    val autoFullscreen: Boolean = false,
    val backgroundPlay: Boolean = true,
    val autoPiP: Boolean = false,
    val sleepTimerMinutes: Int = 0,
    val videoQualityCellular: PlaybackQuality = PlaybackQuality.Auto,
    val audioQuality: String = "auto",
    val audioQualityCellular: String = "auto",
    val hardwareDecoding: String = "auto",
    val cdnService: String = "auto",
    val disableAudioCdn: Boolean = false,
    val bufferSeconds: Float = 16f,
    val liveBufferSeconds: Float = 0f,
    val horizontalScreenDefault: Boolean = false,
    val gestureReverse: Boolean = false,
    val doubleTapSeek: Boolean = true,
    val showBatteryLevel: Boolean = true,
)

data class AccountSettings(
    val playback: PlaybackSettings = PlaybackSettings(),
    val historyPaused: Boolean = false,
)

data class LocalDataSettings(
    val blacklistMids: List<Long> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val localComments: List<String> = emptyList(),
)

data class PreferencesArchiveSnapshot(
    val values: Map<String, String>,
    val localData: LocalDataSettings = LocalDataSettings(),
    val customFontFamily: String = "",
)

data class ArchiveApplyReport(
    val appliedKeys: List<String>,
    val rejected: Map<String, String>,
)

/** Stable preference key names shared by the settings catalog, migration and archive codec. */
object PreferenceKeys {
    const val THEME_MODE = "theme.mode.v1"
    const val THEME_VISUAL_STYLE = "theme.visualStyle"
    const val THEME_DYNAMIC_COLOR = "theme.dynamic_color"
    const val THEME_PURE_BLACK = "theme.pure_black"
    const val THEME_TRANSLUCENT = "theme.translucent"
    const val THEME_REDUCE_MOTION = "theme.reduce_motion"
    const val THEME_TEXT_SCALE = "theme.text_scale"
    const val THEME_FONT_WEIGHT = "theme.font_weight"
    const val DISPLAY_CARD_WIDTH = "display.card_width"
    const val NAV_STYLE = "nav.style.v1"
    const val NAV_ROOT_TAB = "nav.root_tab"
    const val NAV_HOME_TAB = "nav.home_tab"
    const val NAV_HOME_TAB_ORDER = "nav.home_tab_order"
    const val NAV_HIDDEN_HOME_TABS = "nav.hidden_home_tabs"
    const val NAV_RECOMMEND_SOURCE = "nav.recommend_source"
    const val NAV_ROOT_TAB_ORDER = "nav.root_tab_order"
    const val NAV_HIDDEN_ROOT_TABS = "nav.hidden_root_tabs"
    const val FILTER_DEFAULT = "filter.recommend_default"
    const val FILTER_BLOCK_WORDS = "filter.block_words"
    const val FILTER_BAN_REGEX = "filter.ban_regex"
    const val FILTER_MIN_DURATION = "filter.min_duration_sec"
    const val FILTER_MIN_PLAY = "filter.min_play"
    const val FILTER_MIN_LIKE_RATIO = "filter.min_like_ratio"
    const val FILTER_EXEMPT_FOLLOWED = "filter.exempt_followed"
    const val FILTER_APPLY_RELATED = "filter.apply_related"
    const val NETWORK_RETRY_COUNT = "network.retry_count"
    const val NETWORK_RETRY_DELAY_MS = "network.retry_delay_ms"
    const val NETWORK_PROXY_MODE = "network.proxy_mode"
    const val NETWORK_PROXY_HOST = "network.proxy_host"
    const val NETWORK_PROXY_PORT = "network.proxy_port"
    const val NETWORK_HTTP2 = "network.http2"
    const val NETWORK_CERTIFICATE_POLICY = "network.certificate_policy"
    const val LOGGING_ENABLED = "logging.enabled"
    const val LOGGING_LEVEL = "logging.level"
    const val PRIVACY_SAVE_HISTORY = "privacy.save_history"
    const val PRIVACY_INCOGNITO = "privacy.incognito"
    const val PRIVACY_SEARCH_HISTORY = "privacy.search_history"
    const val PRIVACY_PERSONALIZED_RECOMMEND = "privacy.personalized_recommend"
    const val PRIVACY_OFFLINE_DOCUMENTS_PROVIDER = "privacy.offline_documents_provider"
    const val LINK_UNKNOWN_POLICY = "link.unknown_policy"
    const val ABOUT_AUTO_UPDATE = "about.auto_update"
    const val ABOUT_UPDATE_URL = "about.update_url"
    const val STORAGE_CACHE_LIMIT_MB = "storage.cache_limit_mb"
    const val DANMAKU_ENABLED = "danmaku.enabled"
    const val DANMAKU_OPACITY = "danmaku.opacity"
    const val DANMAKU_FONT_SCALE = "danmaku.font_scale"
    const val DANMAKU_SPEED_SECONDS = "danmaku.speed_seconds"
    const val DANMAKU_SHOW_AREA = "danmaku.show_area"
    const val DANMAKU_MERGE = "danmaku.merge"
    const val DANMAKU_SHOW_VIP = "danmaku.show_vip"
    const val DISPLAY_VIBRATION = "display.vibration"
    const val DISPLAY_REFRESH_RATE = "display.refresh_rate"
    const val DYNAMICS_DEFAULT_TAB = "dynamics.default_tab"
    const val DYNAMICS_SHOW_INTERACTION = "dynamics.show_interaction"
    const val DYNAMICS_AUTO_REFRESH_MIN = "dynamics.auto_refresh_min"
    const val COMMENT_SHOW_BY_DEFAULT = "comment.show_by_default"
    const val COMMENT_SORT_TYPE = "comment.sort_type"
    const val REPLY_SORT_TYPE = "reply.sort_type"
    const val MESSAGE_NOTIFY_REPLIES = "message.notify_replies"
    const val MESSAGE_NOTIFY_MENTIONS = "message.notify_mentions"
    const val MESSAGE_NOTIFY_LIKES = "message.notify_likes"
    const val MESSAGE_NOTIFY_SYSTEM = "message.notify_system"
    const val MESSAGE_NOTIFY_WHISPERS = "message.notify_whispers"
    const val MESSAGE_SHOW_UNFOLLOWED = "message.show_unfollowed"
    const val MESSAGE_AUTO_DOWNLOAD_IMAGES = "message.auto_download_images"
    const val MESSAGE_SOUND = "message.sound"
    const val MESSAGE_VIBRATION = "message.vibration"
    const val MESSAGE_BLOCKED_KEYWORDS = "message.blocked_keywords"
    const val MESSAGE_GLOBAL_DND = "message.global_dnd"
    const val MESSAGE_IM_PUSH = "message.im_push"
    const val MESSAGE_SHOW_SOURCE_BADGE = "message.show_source_badge"
    const val FONT_CUSTOM_FAMILY = "font.custom_family"
    const val PLAYBACK_QUALITY = "playback.quality"
    const val PLAYBACK_CODEC = "playback.codec"
    const val PLAYBACK_PREFER_DASH = "playback.prefer_dash"
    const val PLAYBACK_AUTO_NEXT = "playback.auto_next"
    const val PLAYBACK_REMEMBER_PROGRESS = "playback.remember_progress"
    const val PLAYBACK_SPEED = "playback.speed"
    const val PLAYBACK_LONG_PRESS_SPEED = "playback.long_press_speed"
    const val PLAYBACK_GESTURE_SEEK = "playback.gesture_seek"
    const val PLAYBACK_AUTO_FULLSCREEN = "playback.auto_fullscreen"
    const val PLAYBACK_BACKGROUND_PLAY = "playback.background_play"
    const val PLAYBACK_AUTO_PIP = "playback.auto_pip"
    const val PLAYBACK_SLEEP_TIMER_MINUTES = "playback.sleep_timer_minutes"
    const val PLAYBACK_VIDEO_QUALITY_CELLULAR = "playback.video_quality_cellular"
    const val PLAYBACK_AUDIO_QUALITY = "playback.audio_quality"
    const val PLAYBACK_AUDIO_QUALITY_CELLULAR = "playback.audio_quality_cellular"
    const val PLAYBACK_HARDWARE_DECODING = "playback.hardware_decoding"
    const val PLAYBACK_CDN_SERVICE = "playback.cdn_service"
    const val PLAYBACK_DISABLE_AUDIO_CDN = "playback.disable_audio_cdn"
    const val PLAYBACK_BUFFER_SECONDS = "playback.buffer_seconds"
    const val PLAYBACK_LIVE_BUFFER_SECONDS = "playback.live_buffer_seconds"
    const val PLAYBACK_HORIZONTAL_SCREEN = "playback.horizontal_screen"
    const val PLAYBACK_GESTURE_REVERSE = "playback.gesture_reverse"
    const val PLAYBACK_DOUBLE_TAP_SEEK = "playback.double_tap_seek"
    const val PLAYBACK_SHOW_BATTERY = "playback.show_battery"
    const val PLAYBACK_HISTORY_PAUSED = "history.paused"
}

private object DeviceKeys {
    val themeMode = stringPreferencesKey(PreferenceKeys.THEME_MODE)
    val visualStyle = stringPreferencesKey(PreferenceKeys.THEME_VISUAL_STYLE)
    val dynamicColor = booleanPreferencesKey(PreferenceKeys.THEME_DYNAMIC_COLOR)
    val pureBlack = booleanPreferencesKey(PreferenceKeys.THEME_PURE_BLACK)
    val translucent = booleanPreferencesKey(PreferenceKeys.THEME_TRANSLUCENT)
    val reduceMotion = booleanPreferencesKey(PreferenceKeys.THEME_REDUCE_MOTION)
    val textScale = floatPreferencesKey(PreferenceKeys.THEME_TEXT_SCALE)
    val fontWeight = intPreferencesKey(PreferenceKeys.THEME_FONT_WEIGHT)
    val cardWidthDp = intPreferencesKey(PreferenceKeys.DISPLAY_CARD_WIDTH)
    val navigationStyle = stringPreferencesKey(PreferenceKeys.NAV_STYLE)
    val rootTabId = stringPreferencesKey(PreferenceKeys.NAV_ROOT_TAB)
    val homeTabId = stringPreferencesKey(PreferenceKeys.NAV_HOME_TAB)
    val homeTabOrder = stringPreferencesKey(PreferenceKeys.NAV_HOME_TAB_ORDER)
    val hiddenHomeTabs = stringSetPreferencesKey(PreferenceKeys.NAV_HIDDEN_HOME_TABS)
    val recommendSource = stringPreferencesKey(PreferenceKeys.NAV_RECOMMEND_SOURCE)
    val rootTabOrder = stringPreferencesKey(PreferenceKeys.NAV_ROOT_TAB_ORDER)
    val hiddenRootTabs = stringSetPreferencesKey(PreferenceKeys.NAV_HIDDEN_ROOT_TABS)
    val feedAnchorIndex = intPreferencesKey("feed.anchor.index")
    val feedAnchorId = stringPreferencesKey("feed.anchor.id")
    val feedAnchorOffset = intPreferencesKey("feed.anchor.offset")
    val legacyMigrated = booleanPreferencesKey("migration.legacy_v1")
    val recommendFilterDefault = stringPreferencesKey(PreferenceKeys.FILTER_DEFAULT)
    val recommendBlockWords = stringPreferencesKey(PreferenceKeys.FILTER_BLOCK_WORDS)
    val recommendMinDuration = intPreferencesKey(PreferenceKeys.FILTER_MIN_DURATION)
    val recommendMinPlay = intPreferencesKey(PreferenceKeys.FILTER_MIN_PLAY)
    val recommendMinLikeRatio = floatPreferencesKey(PreferenceKeys.FILTER_MIN_LIKE_RATIO)
    val recommendExemptFollowed = booleanPreferencesKey(PreferenceKeys.FILTER_EXEMPT_FOLLOWED)
    val recommendFilterRelated = booleanPreferencesKey(PreferenceKeys.FILTER_APPLY_RELATED)
    val networkRetryCount = intPreferencesKey(PreferenceKeys.NETWORK_RETRY_COUNT)
    val networkRetryDelayMs = intPreferencesKey(PreferenceKeys.NETWORK_RETRY_DELAY_MS)
    val proxyMode = stringPreferencesKey(PreferenceKeys.NETWORK_PROXY_MODE)
    val proxyHost = stringPreferencesKey(PreferenceKeys.NETWORK_PROXY_HOST)
    val proxyPort = intPreferencesKey(PreferenceKeys.NETWORK_PROXY_PORT)
    val http2Enabled = booleanPreferencesKey(PreferenceKeys.NETWORK_HTTP2)
    val certificatePolicy = stringPreferencesKey(PreferenceKeys.NETWORK_CERTIFICATE_POLICY)
    val loggingEnabled = booleanPreferencesKey(PreferenceKeys.LOGGING_ENABLED)
    val logLevel = stringPreferencesKey(PreferenceKeys.LOGGING_LEVEL)
    val privacySaveHistory = booleanPreferencesKey(PreferenceKeys.PRIVACY_SAVE_HISTORY)
    val privacyIncognito = booleanPreferencesKey(PreferenceKeys.PRIVACY_INCOGNITO)
    val privacySearchHistory = booleanPreferencesKey(PreferenceKeys.PRIVACY_SEARCH_HISTORY)
    val privacyPersonalizedRecommend = booleanPreferencesKey(PreferenceKeys.PRIVACY_PERSONALIZED_RECOMMEND)
    val offlineDocumentsProviderEnabled = booleanPreferencesKey(PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER)
    val autoUpdateCheck = booleanPreferencesKey(PreferenceKeys.ABOUT_AUTO_UPDATE)
    val updateUrl = stringPreferencesKey(PreferenceKeys.ABOUT_UPDATE_URL)
    val cacheLimitMb = intPreferencesKey(PreferenceKeys.STORAGE_CACHE_LIMIT_MB)
    val danmakuEnabled = booleanPreferencesKey(PreferenceKeys.DANMAKU_ENABLED)
    val danmakuOpacity = floatPreferencesKey(PreferenceKeys.DANMAKU_OPACITY)
    val danmakuFontScale = floatPreferencesKey(PreferenceKeys.DANMAKU_FONT_SCALE)
    val danmakuSpeed = floatPreferencesKey(PreferenceKeys.DANMAKU_SPEED_SECONDS)
    val danmakuShowArea = floatPreferencesKey(PreferenceKeys.DANMAKU_SHOW_AREA)
    val danmakuMerge = booleanPreferencesKey(PreferenceKeys.DANMAKU_MERGE)
    val danmakuShowVip = booleanPreferencesKey(PreferenceKeys.DANMAKU_SHOW_VIP)
    val messageNotifyReplies = booleanPreferencesKey(PreferenceKeys.MESSAGE_NOTIFY_REPLIES)
    val messageNotifyMentions = booleanPreferencesKey(PreferenceKeys.MESSAGE_NOTIFY_MENTIONS)
    val messageNotifyLikes = booleanPreferencesKey(PreferenceKeys.MESSAGE_NOTIFY_LIKES)
    val messageNotifySystem = booleanPreferencesKey(PreferenceKeys.MESSAGE_NOTIFY_SYSTEM)
    val messageNotifyWhispers = booleanPreferencesKey(PreferenceKeys.MESSAGE_NOTIFY_WHISPERS)
    val messageShowUnfollowed = booleanPreferencesKey(PreferenceKeys.MESSAGE_SHOW_UNFOLLOWED)
    val messageAutoDownloadImages = booleanPreferencesKey(PreferenceKeys.MESSAGE_AUTO_DOWNLOAD_IMAGES)
    val messageSound = booleanPreferencesKey(PreferenceKeys.MESSAGE_SOUND)
    val messageVibration = booleanPreferencesKey(PreferenceKeys.MESSAGE_VIBRATION)
    val messageBlockedKeywords = stringPreferencesKey(PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS)
    val customFontFamily = stringPreferencesKey(PreferenceKeys.FONT_CUSTOM_FAMILY)
    val vibrationEnabled = booleanPreferencesKey(PreferenceKeys.DISPLAY_VIBRATION)
    val refreshRateMode = stringPreferencesKey(PreferenceKeys.DISPLAY_REFRESH_RATE)
    val linkUnknownPolicy = stringPreferencesKey(PreferenceKeys.LINK_UNKNOWN_POLICY)
    val dynamicDefaultTab = stringPreferencesKey(PreferenceKeys.DYNAMICS_DEFAULT_TAB)
    val dynamicShowInteraction = booleanPreferencesKey(PreferenceKeys.DYNAMICS_SHOW_INTERACTION)
    val dynamicAutoRefreshMinutes = intPreferencesKey(PreferenceKeys.DYNAMICS_AUTO_REFRESH_MIN)
    val recommendBanRegex = stringPreferencesKey(PreferenceKeys.FILTER_BAN_REGEX)
    val commentShowByDefault = booleanPreferencesKey(PreferenceKeys.COMMENT_SHOW_BY_DEFAULT)
    val commentSortType = stringPreferencesKey(PreferenceKeys.COMMENT_SORT_TYPE)
    val replySortType = stringPreferencesKey(PreferenceKeys.REPLY_SORT_TYPE)
    val messageGlobalDnd = booleanPreferencesKey(PreferenceKeys.MESSAGE_GLOBAL_DND)
    val messageImPush = booleanPreferencesKey(PreferenceKeys.MESSAGE_IM_PUSH)
    val messageShowSourceBadge = booleanPreferencesKey(PreferenceKeys.MESSAGE_SHOW_SOURCE_BADGE)
    val localBlacklist = stringPreferencesKey("local.blacklist")
    val localSearchHistory = stringPreferencesKey("local.search_history")
    val localComments = stringPreferencesKey("local.comments")
}

private val listJson = Json { ignoreUnknownKeys = true }

private fun encodeStringList(values: List<String>): String =
    listJson.encodeToString(ListSerializer(String.serializer()), values)

private fun decodeStringList(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        listJson.decodeFromString(ListSerializer(String.serializer()), raw)
    }.getOrDefault(emptyList())
}

private fun encodeLongList(values: List<Long>): String =
    listJson.encodeToString(ListSerializer(Long.serializer()), values)

private fun decodeLongList(raw: String?): List<Long> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        listJson.decodeFromString(ListSerializer(Long.serializer()), raw)
    }.getOrDefault(emptyList())
}

/** Old preference value reader retained for migration and rollback diagnostics. */
data class LegacyDevicePreferences(
    val themeMode: ThemeMode = ThemeMode.System,
    val pureBlack: Boolean = false,
    val textScale: Float? = null,
    val navigationStyle: AppNavigationStyle = AppNavigationStyle.Auto,
    val rootTabId: String? = null,
    val dynamicColor: Boolean? = null,
    val reduceMotion: Boolean? = null,
    val fontWeight: Int? = null,
    val rootTabOrder: String? = null,
    val cardWidthDp: Int? = null,
    val recommendFilterDefault: RecommendFilterDefault? = null,
    val recommendBlockWords: String? = null,
    val recommendMinDurationSeconds: Int? = null,
    val recommendMinPlay: Int? = null,
    val recommendMinLikeRatio: Float? = null,
    val recommendExemptFollowed: Boolean? = null,
    val recommendFilterRelated: Boolean? = null,
    val networkRetryCount: Int? = null,
    val networkRetryDelayMs: Int? = null,
    val proxyMode: ProxyMode? = null,
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val http2Enabled: Boolean? = null,
    val certificatePolicy: CertificatePolicy? = null,
    val loggingEnabled: Boolean? = null,
    val privacySearchHistory: Boolean? = null,
    val offlineDocumentsProviderEnabled: Boolean? = null,
    val autoUpdateCheck: Boolean? = null,
    val danmaku: DanmakuSettings? = null,
    val customFontFamily: String? = null,
    val homeTabId: String? = null,
    val recommendSource: String? = null,
    val homeTabOrder: String? = null,
    val hiddenHomeTabs: Set<String>? = null,
    val vibrationEnabled: Boolean? = null,
    val refreshRateMode: String? = null,
    val linkUnknownPolicy: String? = null,
    val dynamicDefaultTab: String? = null,
    val dynamicShowInteraction: Boolean? = null,
    val dynamicAutoRefreshMinutes: Int? = null,
    val recommendBanRegex: String? = null,
    val commentShowByDefault: Boolean? = null,
    val commentSortType: String? = null,
    val replySortType: String? = null,
    val messageGlobalDnd: Boolean? = null,
    val messageImPushEnabled: Boolean? = null,
    val messageShowSourceBadge: Boolean? = null,
)

data class LegacyPlaybackPreferences(
    val quality: PlaybackQuality = PlaybackQuality.Auto,
    val codec: CodecPreference = CodecPreference.Auto,
    val autoPlayNext: Boolean = true,
    val rememberProgress: Boolean = true,
    val preferDash: Boolean? = null,
    val speed: Float? = null,
    val longPressSpeed: Float? = null,
    val gestureSeek: Boolean? = null,
    val autoFullscreen: Boolean? = null,
    val backgroundPlay: Boolean? = null,
    val autoPiP: Boolean? = null,
    val sleepTimerMinutes: Int? = null,
    val videoQualityCellular: PlaybackQuality = PlaybackQuality.Auto,
    val audioQuality: String? = null,
    val audioQualityCellular: String? = null,
    val hardwareDecoding: String? = null,
    val cdnService: String? = null,
    val disableAudioCdn: Boolean? = null,
    val bufferSeconds: Float? = null,
    val liveBufferSeconds: Float? = null,
    val horizontalScreenDefault: Boolean? = null,
    val gestureReverse: Boolean? = null,
    val doubleTapSeek: Boolean? = null,
    val showBatteryLevel: Boolean? = null,
)

object LegacySettingsReader {
    fun readDevice(prefs: Map<String, Any?>): LegacyDevicePreferences {
        val themeKey = prefs["theme"]?.toString()?.lowercase()
        val themeModeKey = prefs["themeMode"]
        val themeMode = when {
            themeKey == "light" -> ThemeMode.Light
            themeKey == "dark" || themeKey == "amoled" -> ThemeMode.Dark
            themeModeKey is Number -> when (themeModeKey.toInt()) {
                0 -> ThemeMode.Light
                1 -> ThemeMode.Dark
                else -> ThemeMode.System
            }
            themeModeKey?.toString()?.lowercase() in setOf("light", "dark", "system") ->
                themeModeFromStableKey(themeModeKey.toString().lowercase())
            else -> ThemeMode.System
        }
        val fontRaw = prefs["font_scale"] ?: prefs["fontSize"] ?: prefs["textScale"] ?: prefs["defaultTextScale"]
        val textScale = when (fontRaw) {
            is Number -> fontRaw.toFloat()
            is String -> fontRaw.toFloatOrNull()
            else -> null
        }?.takeIf { it in 0.8f..2.0f }
        val navKey = prefs["navigation_mode"]?.toString()?.lowercase()
        val style = when (navKey) {
            "bottom", "bottom_bar" -> AppNavigationStyle.BottomBar
            "rail", "side" -> AppNavigationStyle.Rail
            else -> if (readBoolean(prefs["useSideBar"]) == true) AppNavigationStyle.Rail else AppNavigationStyle.Auto
        }
        val tab = when (val raw = prefs["default_tab"]) {
            is Number -> when (raw.toInt()) {
                0 -> RootTab.Home.id
                1 -> RootTab.Dynamics.id
                2 -> RootTab.Mine.id
                3 -> RootTab.Live.id
                else -> null
            }
            is String -> RootTab.entries.firstOrNull { it.id == raw || it.label == raw }?.id
            else -> null
        } ?: when (val raw = prefs["defaultHomePage"]) {
            // PiliPlus `defaultHomePage` indexes NavigationBarType (home, dynamics, mine).
            is Number -> when (raw.toInt()) {
                0 -> RootTab.Home.id
                1 -> RootTab.Dynamics.id
                2 -> RootTab.Mine.id
                3 -> RootTab.Live.id
                else -> null
            }
            is String -> when (val normalized = raw.trim().lowercase()) {
                "0" -> RootTab.Home.id
                "1" -> RootTab.Dynamics.id
                "2" -> RootTab.Mine.id
                "3", "live" -> RootTab.Live.id
                else -> RootTab.entries.firstOrNull { it.id == normalized || it.label == raw.trim() }?.id
            }
            else -> null
        }
        val pureBlack = themeKey == "amoled" || readBoolean(prefs["isPureBlackTheme"]) == true
        val cardWidth = readInt(prefs["smallCardWidth"]) ?: readInt(prefs["recommendCardWidth"])
        val danmakuEnabled = readBoolean(prefs["enableShowDanmaku"])
        val danmakuOpacity = readFloat(prefs["danmakuOpacity"])
        val danmakuFontScale = readFloat(prefs["danmakuFontScale"])
        val danmakuSpeed = readFloat(prefs["danmakuDuration"])
        val danmakuArea = readFloat(prefs["danmakuShowArea"])
        val danmaku = if (
            danmakuEnabled != null || danmakuOpacity != null || danmakuFontScale != null ||
            danmakuSpeed != null || danmakuArea != null || prefs.containsKey("mergeDanmaku")
        ) {
            DanmakuSettings(
                enabled = danmakuEnabled ?: true,
                opacity = danmakuOpacity ?: 1.0f,
                fontScale = danmakuFontScale ?: 1.0f,
                speedSeconds = danmakuSpeed ?: 7.0f,
                showArea = danmakuArea ?: 0.5f,
                merge = readBoolean(prefs["mergeDanmaku"]) ?: false,
                showVip = readBoolean(prefs["showVipDanmaku"]) ?: true,
            ).sanitized()
        } else {
            null
        }
        val legacyHasFilterRules = !prefs["banWordForRecommend"]?.toString().isNullOrBlank() ||
            !prefs["banRegex"]?.toString().isNullOrBlank() ||
            (readInt(prefs["minDurationForRcmd"]) ?: 0) > 0 ||
            (readInt(prefs["minPlayForRcmd"]) ?: 0) > 0 ||
            (readFloat(prefs["minLikeRatioForRecommend"]) ?: 0f) > 0f
        val filterDefault = when (prefs["enableFilter"]?.let(::readBoolean)) {
            true -> RecommendFilterDefault.Strict
            false -> RecommendFilterDefault.Off
            else -> if (legacyHasFilterRules) RecommendFilterDefault.Basic else null
        }
        val homeTab = readHomeTab(prefs["homePage"] ?: prefs["default_home"] ?: prefs["homeTab"])
        val homeOrder = normalizeLegacyHomeOrder(prefs["homeTabSort"] ?: prefs["homeChannelSort"] ?: prefs["home_tab_sort"])
        val hiddenHome = normalizeLegacyHomeHidden(prefs["homeTabHide"] ?: prefs["hiddenHomeTabs"] ?: prefs["home_tab_hide"])
        val refreshRate = when (prefs["refreshRateMode"]?.toString()?.lowercase() ?: prefs["refreshRate"]?.toString()?.lowercase()) {
            "high", "120", "90", "max" -> "high"
            "standard", "60", "normal" -> "standard"
            "system", "auto", null -> "system"
            else -> null
        }
        val dynamicDefault = prefs["defaultDynamicType"]?.toString()?.lowercase()?.let { raw ->
            when (raw) {
                "all", "0" -> "all"
                "video", "1" -> "video"
                "pgc", "2" -> "pgc"
                "article", "3" -> "article"
                "topic" -> "topic"
                "recommend" -> "recommend"
                else -> null
            }
        }
        val commentSort = when (prefs["replySortType"]?.toString()?.lowercase()) {
            "0", "time" -> "time"
            "1", "hot" -> "hot"
            else -> null
        }
        val replySort = when (prefs["reply2SortType"]?.toString()?.lowercase()) {
            "0", "time" -> "time"
            "1", "hot" -> "hot"
            else -> null
        }
        val recommendSource = when (val raw = prefs["rcmdSource"]) {
            is Number -> when (raw.toInt()) {
                0 -> "app"
                1 -> "web"
                2 -> "desktop"
                else -> null
            }
            is String -> when (raw.trim().lowercase()) {
                "0", "app" -> "app"
                "1", "web" -> "web"
                "2", "desktop" -> "desktop"
                else -> null
            }
            else -> when (readBoolean(prefs["appRcmd"])) {
                true -> "app"
                false -> "web"
                null -> null
            }
        }
        val linkPolicy = when (prefs["unknownLinkPolicy"]?.toString()?.lowercase() ?: prefs["linkUnknownPolicy"]?.toString()?.lowercase()) {
            "browser", "external" -> "browser"
            "web", "webview", "internal" -> "web"
            else -> null
        }
        return LegacyDevicePreferences(
            themeMode = themeMode,
            pureBlack = pureBlack,
            textScale = textScale,
            navigationStyle = style,
            rootTabId = tab,
            dynamicColor = readBoolean(prefs["dynamicColor"]),
            reduceMotion = readBoolean(prefs["reduceMotion"] ?: prefs["disableAnimations"]),
            fontWeight = parseFontWeight(prefs["appFontWeightV2"] ?: prefs["fontWeight"]),
            rootTabOrder = normalizeLegacyTabOrder(prefs["navBarSort"] ?: prefs["tabBarSort"]),
            cardWidthDp = cardWidth?.takeIf { it >= 0 },
            recommendFilterDefault = filterDefault,
            recommendBlockWords = prefs["banWordForRecommend"]?.toString() ?: prefs["banWordForRcmd"]?.toString(),
            recommendMinDurationSeconds = readInt(prefs["minDurationForRcmd"]),
            recommendMinPlay = readInt(prefs["minPlayForRcmd"]),
            recommendMinLikeRatio = readFloat(prefs["minLikeRatioForRecommend"]),
            recommendExemptFollowed = readBoolean(prefs["exemptFilterForFollowed"]),
            recommendFilterRelated = readBoolean(prefs["applyFilterToRelatedVideos"]),
            networkRetryCount = readInt(prefs["retryCount"]),
            networkRetryDelayMs = readInt(prefs["retryDelay"]),
            proxyMode = when {
                readBoolean(prefs["enableSystemProxy"]) == true -> ProxyMode.System
                readBoolean(prefs["enableSystemProxy"]) == false -> ProxyMode.Direct
                !prefs["systemProxyHost"]?.toString().isNullOrBlank() -> ProxyMode.Manual
                else -> null
            },
            proxyHost = prefs["systemProxyHost"]?.toString()?.takeIf { it.isNotBlank() },
            proxyPort = readInt(prefs["systemProxyPort"]),
            http2Enabled = readBoolean(prefs["enableHttp2"]),
            certificatePolicy = when (readBoolean(prefs["badCertificateCallback"])) {
                true -> CertificatePolicy.AllowUser
                false -> CertificatePolicy.Strict
                null -> null
            },
            loggingEnabled = readBoolean(prefs["enableLog"]),
            privacySearchHistory = readBoolean(prefs["recordSearchHistory"]),
            offlineDocumentsProviderEnabled = readBoolean(
                prefs["enableDocProvider"] ?: prefs["offlineDocumentsProvider"] ?: prefs["enableDocumentsProvider"],
            ),
            autoUpdateCheck = readBoolean(prefs["autoUpdate"]),
            danmaku = danmaku,
            customFontFamily = prefs["appFont"]?.toString()?.takeIf { it.isNotBlank() },
            homeTabId = homeTab,
            recommendSource = recommendSource,
            homeTabOrder = homeOrder,
            hiddenHomeTabs = hiddenHome,
            vibrationEnabled = readBoolean(prefs["vibrate"] ?: prefs["vibration"]),
            refreshRateMode = refreshRate,
            linkUnknownPolicy = linkPolicy,
            dynamicDefaultTab = dynamicDefault,
            dynamicShowInteraction = readBoolean(prefs["showDynInteraction"]),
            dynamicAutoRefreshMinutes = readInt(prefs["dynamicPeriod"])?.takeIf { it in 0..1440 },
            recommendBanRegex = prefs["banRegex"]?.toString()?.takeIf { it.isNotBlank() },
            commentShowByDefault = readBoolean(prefs["defaultShowComment"]),
            commentSortType = commentSort,
            replySortType = replySort,
            messageGlobalDnd = readBoolean(prefs["msgDnd"] ?: prefs["disableMsg"]),
            messageImPushEnabled = readBoolean(prefs["imPush"]),
            messageShowSourceBadge = readBoolean(prefs["showMsgSourceBadge"])
                ?: prefs["msgBadgeMode"]?.let { readInt(it)?.let { mode -> mode != 0 } },
        )
    }

    fun readPlayback(prefs: Map<String, Any?>): LegacyPlaybackPreferences {
        val quality = when (prefs["play_quality"]?.toString() ?: prefs["defaultVideoQa"]?.toString()) {
            "80", "112", "116", "120", "125", "126", "127", "1080p", "high", "1080p60", "4k" -> PlaybackQuality.Q1080p
            "64", "720p" -> PlaybackQuality.Q720p
            "32", "16", "480p", "360p", "low" -> PlaybackQuality.Q480p
            else -> PlaybackQuality.Auto
        }
        val codec = when (
            (prefs["video_codec"] ?: prefs["preferCodecs"] ?: prefs["preferCodecsCellular"])
                ?.toString()?.lowercase()
        ) {
            "1", "avc", "h264" -> CodecPreference.Avc
            "2", "hevc", "h265" -> CodecPreference.Hevc
            "3", "av1" -> CodecPreference.Av1
            else -> CodecPreference.Auto
        }
        val autoNext = readBoolean(prefs["auto_play"]) ?: readBoolean(prefs["autoPlayEnable"]) ?: true
        val remember = readBoolean(prefs["remember_progress"]) ?: true
        val cellularQuality = when (prefs["defaultVideoQaCellular"]?.toString()) {
            "80", "1080p", "high" -> PlaybackQuality.Q1080p
            "64", "720p" -> PlaybackQuality.Q720p
            "32", "480p", "low" -> PlaybackQuality.Q480p
            else -> PlaybackQuality.Auto
        }
        val audioQuality = when (prefs["defaultAudioQa"]?.toString()) {
            "30280", "hiRes", "hires" -> "hires"
            "30250", "dolby" -> "dolby"
            "30232", "192", "192k" -> "192k"
            "30216", "132", "132k" -> "132k"
            "64", "64k" -> "64k"
            else -> null
        }
        val audioQualityCellular = when (prefs["defaultAudioQaCellular"]?.toString()) {
            "30280", "hiRes", "hires" -> "hires"
            "30232", "192", "192k" -> "192k"
            "30216", "132", "132k" -> "132k"
            "64", "64k" -> "64k"
            else -> null
        }
        val hardware = when (prefs["hardwareDecoding"]?.toString()?.lowercase()) {
            "true", "1", "hw", "hardware", "khwdec" -> "hw"
            "false", "0", "sw", "software", "none" -> "sw"
            "auto", "2" -> "auto"
            else -> null
        }
        val cdn = when (prefs["CDNService"]?.toString()?.lowercase()) {
            "0", "auto" -> "auto"
            "1", "pcdn" -> "pcdn"
            "2", "bilibili", "origin" -> "bilibili"
            else -> null
        }
        return LegacyPlaybackPreferences(
            quality = quality,
            codec = codec,
            autoPlayNext = autoNext,
            rememberProgress = remember,
            preferDash = readBoolean(prefs["preferDash"]),
            speed = readFloat(prefs["playSpeedDefault"]),
            longPressSpeed = readFloat(prefs["longPressSpeedDefault"]),
            gestureSeek = readBoolean(prefs["enableSlideVolumeBrightness"])
                ?: readBoolean(prefs["enableSlideFS"]),
            autoFullscreen = readBoolean(prefs["enableAutoEnter"]),
            backgroundPlay = readBoolean(prefs["enableBackgroundPlay"])
                ?: readBoolean(prefs["continuePlayInBackground"]),
            autoPiP = readBoolean(prefs["autoPiP"]),
            sleepTimerMinutes = readInt(prefs["sleepTimerMinutes"]),
            videoQualityCellular = cellularQuality,
            audioQuality = audioQuality,
            audioQualityCellular = audioQualityCellular,
            hardwareDecoding = hardware,
            cdnService = cdn,
            disableAudioCdn = readBoolean(prefs["disableAudioCDN"]),
            bufferSeconds = readFloat(prefs["bufferSec"]),
            liveBufferSeconds = readFloat(prefs["liveBufferSec"]),
            horizontalScreenDefault = readBoolean(prefs["horizontalScreen"]),
            gestureReverse = readBoolean(prefs["fullScreenGestureReverse"]),
            doubleTapSeek = readBoolean(prefs["enableQuickDouble"]),
            showBatteryLevel = readBoolean(prefs["showBatteryLevel"]),
        )
    }

    private fun readBoolean(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> when (value.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
        else -> null
    }

    private fun readInt(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull() ?: value.trim().toFloatOrNull()?.toInt()
        else -> null
    }

    private fun readFloat(value: Any?): Float? = when (value) {
        is Number -> value.toFloat()
        is String -> value.trim().toFloatOrNull()
        else -> null
    }?.takeIf { !it.isNaN() && !it.isInfinite() }

    private fun parseFontWeight(value: Any?): Int? {
        val number = readInt(value) ?: return null
        return when (number) {
            in 300..700 -> number
            in 3..7 -> number * 100
            else -> null
        }
    }

    private fun normalizeLegacyTabOrder(raw: Any?): String? {
        val ids = when (raw) {
            is Iterable<*> -> raw.mapNotNull { it?.toString() }
            is String -> raw.split(',', '|', ';').map { it.trim() }
            else -> return null
        }.filter { id -> RootTab.entries.any { it.id == id } }
        return ids.takeIf { it.isNotEmpty() }?.joinToString(",")?.let(::normalizeRootTabOrder)
    }

    private val legacyHomeTabIds = listOf("recommend", "hot", "live", "category", "bangumi", "cinema")
    private val knownHomeTabs = listOf("recommend", "hot", "category", "bangumi", "cinema")

    private fun readHomeTab(raw: Any?): String? = when (raw) {
        is Number -> legacyHomeTabIds.getOrNull(raw.toInt())
        is String -> {
            val normalized = raw.trim().lowercase()
            legacyHomeTabIds.firstOrNull { it == normalized }
                ?: when (normalized) {
                    "推荐", "0" -> "recommend"
                    "热门", "1" -> "hot"
                    "直播", "2" -> "live"
                    "分区", "3" -> "category"
                    "番剧", "4" -> "bangumi"
                    "影视", "5" -> "cinema"
                    else -> null
                }
        }
        else -> null
    }

    private fun normalizeLegacyHomeOrder(raw: Any?): String? {
        val ids = when (raw) {
            is Iterable<*> -> raw.mapNotNull { it?.toString() }
            is String -> raw.split(',', '|', ';').map { it.trim() }
            else -> return null
        }.mapNotNull(::readHomeTab)
        val ordered = linkedSetOf<String>().apply { ids.forEach(::add) }
        knownHomeTabs.forEach { ordered.add(it) }
        return ordered.joinToString(",")
    }

    private fun normalizeLegacyHomeHidden(raw: Any?): Set<String>? {
        val ids = when (raw) {
            is Iterable<*> -> raw.mapNotNull { it?.toString() }
            is String -> raw.split(',', '|', ';').map { it.trim() }
            else -> return null
        }.mapNotNull(::readHomeTab).toSet()
        return ids.takeIf { it.isNotEmpty() }
    }
}

/**
 * DataStore for device-level and per-account settings. Stable string keys are used for every enum;
 * the first emission already contains persisted values (callers hold the splash screen until it).
 */
class PreferencesStore(
    private val deviceDataStore: DataStore<Preferences>,
    private val accountDataStore: DataStore<Preferences>,
    private val onDeviceSettingsChanged: ((DeviceSettings) -> Unit)? = null,
) {
    private val safeDeviceFlow: Flow<Preferences> = deviceDataStore.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }
    private val safeAccountFlow: Flow<Preferences> = accountDataStore.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    val deviceSettings: Flow<DeviceSettings> = safeDeviceFlow.map { prefs ->
        deviceSettingsFrom(prefs).sanitized()
    }

    suspend fun deviceSettingsNow(): DeviceSettings = deviceSettings.first()

    suspend fun updateDevice(transform: (DeviceSettings) -> DeviceSettings) {
        var updated: DeviceSettings? = null
        deviceDataStore.edit { prefs ->
            val next = transform(deviceSettingsFrom(prefs)).sanitized()
            prefs.writeDevice(next)
            updated = next
        }
        updated?.let(::notifyDeviceSettingsChanged)
    }

    suspend fun updateTheme(transform: (DeviceSettings) -> DeviceSettings) = updateDevice(transform)

    suspend fun updateTextScale(scale: Float?) {
        updateDevice { it.copy(textScale = scale?.takeIf { value -> value in 0.8f..2.0f && !value.isNaN() }) }
    }

    suspend fun updateNavigation(
        rootTabId: String? = null,
        homeTabId: String? = null,
        style: AppNavigationStyle? = null,
    ) {
        updateDevice { current ->
            current.copy(
                rootTabId = rootTabId?.takeIf { id -> RootTab.entries.any { it.id == id } } ?: current.rootTabId,
                homeTabId = homeTabId?.takeIf { it.isNotBlank() } ?: current.homeTabId,
                navigationStyle = style ?: current.navigationStyle,
            )
        }
    }

    suspend fun updateFeedAnchor(index: Int, id: String?, offset: Int) {
        updateDevice { current ->
            current.copy(
                feedAnchorIndex = index.coerceAtLeast(0),
                feedAnchorId = id,
                feedAnchorOffset = offset.coerceAtLeast(0),
            )
        }
    }

    suspend fun updateDanmaku(transform: (DanmakuSettings) -> DanmakuSettings) {
        updateDevice { it.copy(danmaku = transform(it.danmaku).sanitized()) }
    }

    fun accountSettings(owner: String): Flow<AccountSettings> =
        safeAccountFlow.map { prefs -> accountSettingsFrom(prefs, owner) }

    suspend fun accountSettingsNow(owner: String): AccountSettings = accountSettings(owner).first()

    suspend fun updateAccount(owner: String, transform: (AccountSettings) -> AccountSettings) {
        accountDataStore.edit { prefs ->
            val updated = transform(accountSettingsFrom(prefs, owner))
            prefs.writeAccount(owner, updated.copy(playback = updated.playback.sanitized()))
        }
    }

    suspend fun updatePlayback(owner: String, transform: (PlaybackSettings) -> PlaybackSettings) {
        updateAccount(owner) { it.copy(playback = transform(it.playback).sanitized()) }
    }

    val localData: Flow<LocalDataSettings> = safeDeviceFlow.map(::localDataFrom)

    suspend fun localDataNow(): LocalDataSettings = localData.first()

    suspend fun updateLocalData(transform: (LocalDataSettings) -> LocalDataSettings) {
        deviceDataStore.edit { prefs ->
            prefs.writeLocalData(transform(localDataFrom(prefs)).sanitized())
        }
    }

    suspend fun exportArchiveSnapshot(owner: String): PreferencesArchiveSnapshot {
        val device = deviceSettingsNow()
        val account = accountSettingsNow(owner)
        val local = localDataNow()
        val playback = account.playback
        val values = linkedMapOf(
            PreferenceKeys.THEME_MODE to device.themeMode.toStableKey(),
            PreferenceKeys.THEME_VISUAL_STYLE to device.visualStyle.toStableKey(),
            PreferenceKeys.THEME_DYNAMIC_COLOR to device.dynamicColor.toString(),
            PreferenceKeys.THEME_PURE_BLACK to device.pureBlack.toString(),
            PreferenceKeys.THEME_TRANSLUCENT to device.translucent.toString(),
            PreferenceKeys.THEME_REDUCE_MOTION to device.reduceMotion.toString(),
            PreferenceKeys.THEME_TEXT_SCALE to (device.textScale?.toString() ?: ""),
            PreferenceKeys.THEME_FONT_WEIGHT to device.fontWeight.toString(),
            PreferenceKeys.DISPLAY_CARD_WIDTH to device.cardWidthDp.toString(),
            PreferenceKeys.NAV_STYLE to device.navigationStyle.stableKey,
            PreferenceKeys.NAV_ROOT_TAB to device.rootTabId,
            PreferenceKeys.NAV_HOME_TAB to device.homeTabId,
            PreferenceKeys.NAV_HOME_TAB_ORDER to device.homeTabOrder,
            PreferenceKeys.NAV_HIDDEN_HOME_TABS to device.hiddenHomeTabs.sorted().joinToString(","),
            PreferenceKeys.NAV_RECOMMEND_SOURCE to device.recommendSource,
            PreferenceKeys.NAV_ROOT_TAB_ORDER to device.rootTabOrder,
            PreferenceKeys.NAV_HIDDEN_ROOT_TABS to device.hiddenRootTabs.sorted().joinToString(","),
            PreferenceKeys.FILTER_DEFAULT to device.recommendFilterDefault.stableKey,
            PreferenceKeys.FILTER_BLOCK_WORDS to device.recommendBlockWords,
            PreferenceKeys.FILTER_BAN_REGEX to device.recommendBanRegex,
            PreferenceKeys.FILTER_MIN_DURATION to device.recommendMinDurationSeconds.toString(),
            PreferenceKeys.FILTER_MIN_PLAY to device.recommendMinPlay.toString(),
            PreferenceKeys.FILTER_MIN_LIKE_RATIO to device.recommendMinLikeRatio.toString(),
            PreferenceKeys.FILTER_EXEMPT_FOLLOWED to device.recommendExemptFollowed.toString(),
            PreferenceKeys.FILTER_APPLY_RELATED to device.recommendFilterRelated.toString(),
            PreferenceKeys.NETWORK_RETRY_COUNT to device.networkRetryCount.toString(),
            PreferenceKeys.NETWORK_RETRY_DELAY_MS to device.networkRetryDelayMs.toString(),
            PreferenceKeys.NETWORK_PROXY_MODE to device.proxyMode.stableKey,
            PreferenceKeys.NETWORK_PROXY_HOST to device.proxyHost,
            PreferenceKeys.NETWORK_PROXY_PORT to device.proxyPort.toString(),
            PreferenceKeys.NETWORK_HTTP2 to device.http2Enabled.toString(),
            PreferenceKeys.NETWORK_CERTIFICATE_POLICY to device.certificatePolicy.stableKey,
            PreferenceKeys.LOGGING_ENABLED to device.loggingEnabled.toString(),
            PreferenceKeys.LOGGING_LEVEL to device.logLevel.stableKey,
            PreferenceKeys.PRIVACY_SAVE_HISTORY to device.privacySaveHistory.toString(),
            PreferenceKeys.PRIVACY_INCOGNITO to device.privacyIncognito.toString(),
            PreferenceKeys.PRIVACY_SEARCH_HISTORY to device.privacySearchHistory.toString(),
            PreferenceKeys.PRIVACY_PERSONALIZED_RECOMMEND to device.privacyPersonalizedRecommend.toString(),
            PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER to device.offlineDocumentsProviderEnabled.toString(),
            PreferenceKeys.LINK_UNKNOWN_POLICY to device.linkUnknownPolicy,
            PreferenceKeys.DISPLAY_VIBRATION to device.vibrationEnabled.toString(),
            PreferenceKeys.DISPLAY_REFRESH_RATE to device.refreshRateMode,
            PreferenceKeys.DYNAMICS_DEFAULT_TAB to device.dynamicDefaultTab,
            PreferenceKeys.DYNAMICS_SHOW_INTERACTION to device.dynamicShowInteraction.toString(),
            PreferenceKeys.DYNAMICS_AUTO_REFRESH_MIN to device.dynamicAutoRefreshMinutes.toString(),
            PreferenceKeys.COMMENT_SHOW_BY_DEFAULT to device.commentShowByDefault.toString(),
            PreferenceKeys.COMMENT_SORT_TYPE to device.commentSortType,
            PreferenceKeys.REPLY_SORT_TYPE to device.replySortType,
            PreferenceKeys.ABOUT_AUTO_UPDATE to device.autoUpdateCheck.toString(),
            PreferenceKeys.ABOUT_UPDATE_URL to device.updateUrl,
            PreferenceKeys.STORAGE_CACHE_LIMIT_MB to device.cacheLimitMb.toString(),
            PreferenceKeys.DANMAKU_ENABLED to device.danmaku.enabled.toString(),
            PreferenceKeys.DANMAKU_OPACITY to device.danmaku.opacity.toString(),
            PreferenceKeys.DANMAKU_FONT_SCALE to device.danmaku.fontScale.toString(),
            PreferenceKeys.DANMAKU_SPEED_SECONDS to device.danmaku.speedSeconds.toString(),
            PreferenceKeys.DANMAKU_SHOW_AREA to device.danmaku.showArea.toString(),
            PreferenceKeys.DANMAKU_MERGE to device.danmaku.merge.toString(),
            PreferenceKeys.DANMAKU_SHOW_VIP to device.danmaku.showVip.toString(),
            PreferenceKeys.MESSAGE_NOTIFY_REPLIES to device.message.notifyReplies.toString(),
            PreferenceKeys.MESSAGE_NOTIFY_MENTIONS to device.message.notifyMentions.toString(),
            PreferenceKeys.MESSAGE_NOTIFY_LIKES to device.message.notifyLikes.toString(),
            PreferenceKeys.MESSAGE_NOTIFY_SYSTEM to device.message.notifySystem.toString(),
            PreferenceKeys.MESSAGE_NOTIFY_WHISPERS to device.message.notifyWhispers.toString(),
            PreferenceKeys.MESSAGE_SHOW_UNFOLLOWED to device.message.showUnfollowed.toString(),
            PreferenceKeys.MESSAGE_AUTO_DOWNLOAD_IMAGES to device.message.autoDownloadImages.toString(),
            PreferenceKeys.MESSAGE_SOUND to device.message.soundEnabled.toString(),
            PreferenceKeys.MESSAGE_VIBRATION to device.message.vibrationEnabled.toString(),
            PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS to encodeStringList(device.message.blockedKeywords),
            PreferenceKeys.MESSAGE_GLOBAL_DND to device.messageGlobalDnd.toString(),
            PreferenceKeys.MESSAGE_IM_PUSH to device.messageImPushEnabled.toString(),
            PreferenceKeys.MESSAGE_SHOW_SOURCE_BADGE to device.messageShowSourceBadge.toString(),
            PreferenceKeys.FONT_CUSTOM_FAMILY to device.customFontFamily,
            PreferenceKeys.PLAYBACK_QUALITY to playback.quality.stableKey,
            PreferenceKeys.PLAYBACK_CODEC to playback.codec.stableKey,
            PreferenceKeys.PLAYBACK_PREFER_DASH to playback.preferDash.toString(),
            PreferenceKeys.PLAYBACK_AUTO_NEXT to playback.autoPlayNext.toString(),
            PreferenceKeys.PLAYBACK_REMEMBER_PROGRESS to playback.rememberProgress.toString(),
            PreferenceKeys.PLAYBACK_SPEED to playback.speed.toString(),
            PreferenceKeys.PLAYBACK_LONG_PRESS_SPEED to playback.longPressSpeed.toString(),
            PreferenceKeys.PLAYBACK_GESTURE_SEEK to playback.gestureSeek.toString(),
            PreferenceKeys.PLAYBACK_AUTO_FULLSCREEN to playback.autoFullscreen.toString(),
            PreferenceKeys.PLAYBACK_BACKGROUND_PLAY to playback.backgroundPlay.toString(),
            PreferenceKeys.PLAYBACK_AUTO_PIP to playback.autoPiP.toString(),
            PreferenceKeys.PLAYBACK_SLEEP_TIMER_MINUTES to playback.sleepTimerMinutes.toString(),
            PreferenceKeys.PLAYBACK_VIDEO_QUALITY_CELLULAR to playback.videoQualityCellular.stableKey,
            PreferenceKeys.PLAYBACK_AUDIO_QUALITY to playback.audioQuality,
            PreferenceKeys.PLAYBACK_AUDIO_QUALITY_CELLULAR to playback.audioQualityCellular,
            PreferenceKeys.PLAYBACK_HARDWARE_DECODING to playback.hardwareDecoding,
            PreferenceKeys.PLAYBACK_CDN_SERVICE to playback.cdnService,
            PreferenceKeys.PLAYBACK_DISABLE_AUDIO_CDN to playback.disableAudioCdn.toString(),
            PreferenceKeys.PLAYBACK_BUFFER_SECONDS to playback.bufferSeconds.toString(),
            PreferenceKeys.PLAYBACK_LIVE_BUFFER_SECONDS to playback.liveBufferSeconds.toString(),
            PreferenceKeys.PLAYBACK_HORIZONTAL_SCREEN to playback.horizontalScreenDefault.toString(),
            PreferenceKeys.PLAYBACK_GESTURE_REVERSE to playback.gestureReverse.toString(),
            PreferenceKeys.PLAYBACK_DOUBLE_TAP_SEEK to playback.doubleTapSeek.toString(),
            PreferenceKeys.PLAYBACK_SHOW_BATTERY to playback.showBatteryLevel.toString(),
            PreferenceKeys.PLAYBACK_HISTORY_PAUSED to account.historyPaused.toString(),
        )
        return PreferencesArchiveSnapshot(values, local, device.customFontFamily)
    }

    /**
     * Validates every key before writing. Invalid entries are left untouched and reported; a
     * failure while writing account data rolls device/local data back to the previous snapshot.
     */
    suspend fun applyArchiveSnapshot(
        owner: String,
        values: Map<String, String>,
        localData: LocalDataSettings? = null,
    ): ArchiveApplyReport {
        val oldDevice = deviceSettingsNow()
        val oldAccount = accountSettingsNow(owner)
        val oldLocal = localDataNow()
        var device = oldDevice
        var account = oldAccount
        val rejected = linkedMapOf<String, String>()
        fun reject(key: String, reason: String) { rejected[key] = reason }
        fun boolValue(key: String, raw: String): Boolean? = when (raw.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> {
                reject(key, "不是布尔值")
                null
            }
        }
        fun intValue(key: String, raw: String): Int? {
            val parsed = raw.trim().toIntOrNull()
            if (parsed == null) reject(key, "不是整数")
            return parsed
        }
        fun floatValue(key: String, raw: String): Float? {
            val parsed = raw.trim().toFloatOrNull()?.takeIf { !it.isNaN() && !it.isInfinite() }
            if (parsed == null) reject(key, "不是有效数值")
            return parsed
        }
        fun choiceValue(key: String, raw: String, allowed: Set<String>): String? {
            val normalized = raw.trim().lowercase()
            if (normalized !in allowed) {
                reject(key, "不支持的选项")
                return null
            }
            return normalized
        }

        for ((key, raw) in values) {
            when (key) {
                PreferenceKeys.THEME_MODE -> when (raw.trim().lowercase()) {
                    "system" -> device = device.copy(themeMode = ThemeMode.System)
                    "light" -> device = device.copy(themeMode = ThemeMode.Light)
                    "dark" -> device = device.copy(themeMode = ThemeMode.Dark)
                    else -> reject(key, "未知主题模式")
                }
                PreferenceKeys.THEME_VISUAL_STYLE -> when (raw.trim().lowercase()) {
                    "soft_light" -> device = device.copy(visualStyle = VisualStyle.SoftGlass)
                    "quiet" -> device = device.copy(visualStyle = VisualStyle.PureMinimal)
                    else -> reject(key, "未知界面风格")
                }
                PreferenceKeys.THEME_DYNAMIC_COLOR -> boolValue(key, raw)?.let { device = device.copy(dynamicColor = it) }
                PreferenceKeys.THEME_PURE_BLACK -> boolValue(key, raw)?.let { device = device.copy(pureBlack = it) }
                PreferenceKeys.THEME_TRANSLUCENT -> boolValue(key, raw)?.let { device = device.copy(translucent = it) }
                PreferenceKeys.THEME_REDUCE_MOTION -> boolValue(key, raw)?.let { device = device.copy(reduceMotion = it) }
                PreferenceKeys.THEME_TEXT_SCALE -> if (raw.isBlank() || raw.equals("system", true)) {
                    device = device.copy(textScale = null)
                } else {
                    floatValue(key, raw)?.let { device = device.copy(textScale = it.coerceIn(0.8f, 2.0f)) }
                }
                PreferenceKeys.THEME_FONT_WEIGHT -> intValue(key, raw)?.let { device = device.copy(fontWeight = it.coerceIn(300, 700)) }
                PreferenceKeys.DISPLAY_CARD_WIDTH -> intValue(key, raw)?.let { device = device.copy(cardWidthDp = it.coerceIn(0, 720)) }
                PreferenceKeys.NAV_STYLE -> when (raw.trim().lowercase()) {
                    "auto" -> device = device.copy(navigationStyle = AppNavigationStyle.Auto)
                    "bottom_bar" -> device = device.copy(navigationStyle = AppNavigationStyle.BottomBar)
                    "rail" -> device = device.copy(navigationStyle = AppNavigationStyle.Rail)
                    else -> reject(key, "未知导航样式")
                }
                PreferenceKeys.NAV_ROOT_TAB -> if (RootTab.entries.any { it.id == raw.trim() }) {
                    device = device.copy(rootTabId = raw.trim())
                } else {
                    reject(key, "未知默认标签")
                }
                PreferenceKeys.NAV_HOME_TAB -> if (raw.isNotBlank() && raw.length <= 64) {
                    device = device.copy(homeTabId = raw.trim())
                } else {
                    reject(key, "首页标签无效")
                }
                PreferenceKeys.NAV_HOME_TAB_ORDER -> device = device.copy(homeTabOrder = normalizeHomeTabOrder(raw))
                PreferenceKeys.NAV_HIDDEN_HOME_TABS -> {
                    val requested = raw.split(',').map { it.trim().lowercase() }
                    val legacyLive = if (RootTab.Live.id in requested) setOf(RootTab.Live.id) else emptySet()
                    device = device.copy(
                        hiddenHomeTabs = normalizeHomeTabHidden(raw) + legacyLive,
                    )
                }
                PreferenceKeys.NAV_RECOMMEND_SOURCE -> device = device.copy(
                    recommendSource = sanitizeChoice(raw, setOf("web", "desktop", "app"), "web"),
                )
                PreferenceKeys.NAV_ROOT_TAB_ORDER -> device = device.copy(rootTabOrder = normalizeRootTabOrder(raw))
                PreferenceKeys.NAV_HIDDEN_ROOT_TABS -> device = device.copy(
                    hiddenRootTabs = raw.split(',').map { it.trim() }
                        .filter { id -> RootTab.entries.any { it.id == id } }.toSet(),
                )
                PreferenceKeys.FILTER_DEFAULT -> when (raw.trim().lowercase()) {
                    "off" -> device = device.copy(recommendFilterDefault = RecommendFilterDefault.Off)
                    "basic" -> device = device.copy(recommendFilterDefault = RecommendFilterDefault.Basic)
                    "strict" -> device = device.copy(recommendFilterDefault = RecommendFilterDefault.Strict)
                    else -> reject(key, "未知过滤档位")
                }
                PreferenceKeys.FILTER_BLOCK_WORDS -> if (raw.length <= 2048) {
                    device = device.copy(recommendBlockWords = raw.take(512))
                } else {
                    reject(key, "屏蔽词过长")
                }
                PreferenceKeys.FILTER_BAN_REGEX -> if (raw.length <= 512) {
                    val pattern = raw.trim().take(500)
                    if (pattern.isNotBlank() && runCatching { Regex(pattern) }.isFailure) {
                        reject(key, "正则表达式非法")
                    } else {
                        device = device.copy(recommendBanRegex = pattern)
                    }
                } else {
                    reject(key, "过滤正则过长")
                }
                PreferenceKeys.FILTER_MIN_DURATION -> intValue(key, raw)?.let { device = device.copy(recommendMinDurationSeconds = it.coerceIn(0, 86_400)) }
                PreferenceKeys.FILTER_MIN_PLAY -> intValue(key, raw)?.let { device = device.copy(recommendMinPlay = it.coerceIn(0, 1_000_000_000)) }
                PreferenceKeys.FILTER_MIN_LIKE_RATIO -> floatValue(key, raw)?.let { device = device.copy(recommendMinLikeRatio = it.coerceIn(0f, 100f)) }
                PreferenceKeys.FILTER_EXEMPT_FOLLOWED -> boolValue(key, raw)?.let { device = device.copy(recommendExemptFollowed = it) }
                PreferenceKeys.FILTER_APPLY_RELATED -> boolValue(key, raw)?.let { device = device.copy(recommendFilterRelated = it) }
                PreferenceKeys.NETWORK_RETRY_COUNT -> intValue(key, raw)?.let { device = device.copy(networkRetryCount = it.coerceIn(0, 5)) }
                PreferenceKeys.NETWORK_RETRY_DELAY_MS -> intValue(key, raw)?.let { device = device.copy(networkRetryDelayMs = it.coerceIn(0, 5_000)) }
                PreferenceKeys.NETWORK_PROXY_MODE -> when (raw.trim().lowercase()) {
                    "system" -> device = device.copy(proxyMode = ProxyMode.System)
                    "direct" -> device = device.copy(proxyMode = ProxyMode.Direct)
                    "manual" -> device = device.copy(proxyMode = ProxyMode.Manual)
                    else -> reject(key, "未知代理模式")
                }
                PreferenceKeys.NETWORK_PROXY_HOST -> if (raw.length <= 512) {
                    device = device.copy(proxyHost = raw.trim().take(255))
                } else {
                    reject(key, "代理地址过长")
                }
                PreferenceKeys.NETWORK_PROXY_PORT -> intValue(key, raw)?.let { device = device.copy(proxyPort = it.coerceIn(0, 65_535)) }
                PreferenceKeys.NETWORK_HTTP2 -> boolValue(key, raw)?.let { device = device.copy(http2Enabled = it) }
                PreferenceKeys.NETWORK_CERTIFICATE_POLICY -> when (raw.trim().lowercase()) {
                    "strict" -> device = device.copy(certificatePolicy = CertificatePolicy.Strict)
                    "allow_user" -> device = device.copy(certificatePolicy = CertificatePolicy.AllowUser)
                    else -> reject(key, "未知证书策略")
                }
                PreferenceKeys.LOGGING_ENABLED -> boolValue(key, raw)?.let { device = device.copy(loggingEnabled = it) }
                PreferenceKeys.LOGGING_LEVEL -> LogLevel.entries.firstOrNull { it.stableKey == raw.trim().lowercase() }?.let {
                    device = device.copy(logLevel = it)
                } ?: reject(key, "未知日志级别")
                PreferenceKeys.PRIVACY_SAVE_HISTORY -> boolValue(key, raw)?.let { device = device.copy(privacySaveHistory = it) }
                PreferenceKeys.PRIVACY_INCOGNITO -> boolValue(key, raw)?.let { device = device.copy(privacyIncognito = it) }
                PreferenceKeys.PRIVACY_SEARCH_HISTORY -> boolValue(key, raw)?.let { device = device.copy(privacySearchHistory = it) }
                PreferenceKeys.PRIVACY_PERSONALIZED_RECOMMEND -> boolValue(key, raw)?.let { device = device.copy(privacyPersonalizedRecommend = it) }
                PreferenceKeys.PRIVACY_OFFLINE_DOCUMENTS_PROVIDER -> boolValue(key, raw)?.let {
                    device = device.copy(offlineDocumentsProviderEnabled = it)
                }
                PreferenceKeys.LINK_UNKNOWN_POLICY -> choiceValue(key, raw, setOf("web", "browser"))?.let {
                    device = device.copy(linkUnknownPolicy = it)
                }
                PreferenceKeys.DISPLAY_VIBRATION -> boolValue(key, raw)?.let { device = device.copy(vibrationEnabled = it) }
                PreferenceKeys.DISPLAY_REFRESH_RATE -> choiceValue(key, raw, setOf("system", "high", "standard"))?.let {
                    device = device.copy(refreshRateMode = it)
                }
                PreferenceKeys.DYNAMICS_DEFAULT_TAB -> choiceValue(key, raw, setOf("all", "video", "article", "topic", "pgc", "recommend"))?.let {
                    device = device.copy(dynamicDefaultTab = it)
                }
                PreferenceKeys.DYNAMICS_SHOW_INTERACTION -> boolValue(key, raw)?.let { device = device.copy(dynamicShowInteraction = it) }
                PreferenceKeys.DYNAMICS_AUTO_REFRESH_MIN -> intValue(key, raw)?.let {
                    device = device.copy(dynamicAutoRefreshMinutes = it.coerceIn(0, 1440))
                }
                PreferenceKeys.COMMENT_SHOW_BY_DEFAULT -> boolValue(key, raw)?.let { device = device.copy(commentShowByDefault = it) }
                PreferenceKeys.COMMENT_SORT_TYPE -> choiceValue(key, raw, setOf("hot", "time"))?.let {
                    device = device.copy(commentSortType = it)
                }
                PreferenceKeys.REPLY_SORT_TYPE -> choiceValue(key, raw, setOf("hot", "time"))?.let {
                    device = device.copy(replySortType = it)
                }
                PreferenceKeys.ABOUT_AUTO_UPDATE -> boolValue(key, raw)?.let { device = device.copy(autoUpdateCheck = it) }
                PreferenceKeys.ABOUT_UPDATE_URL -> if (raw.length <= 2048) device = device.copy(updateUrl = raw.trim()) else reject(key, "更新地址过长")
                PreferenceKeys.STORAGE_CACHE_LIMIT_MB -> intValue(key, raw)?.let { device = device.copy(cacheLimitMb = it.coerceIn(64, 8192)) }
                PreferenceKeys.DANMAKU_ENABLED -> boolValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(enabled = it)) }
                PreferenceKeys.DANMAKU_OPACITY -> floatValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(opacity = it.coerceIn(0f, 1f))) }
                PreferenceKeys.DANMAKU_FONT_SCALE -> floatValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(fontScale = it.coerceIn(0.5f, 2.0f))) }
                PreferenceKeys.DANMAKU_SPEED_SECONDS -> floatValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(speedSeconds = it.coerceIn(2f, 15f))) }
                PreferenceKeys.DANMAKU_SHOW_AREA -> floatValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(showArea = it.coerceIn(0f, 1f))) }
                PreferenceKeys.DANMAKU_MERGE -> boolValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(merge = it)) }
                PreferenceKeys.DANMAKU_SHOW_VIP -> boolValue(key, raw)?.let { device = device.copy(danmaku = device.danmaku.copy(showVip = it)) }
                PreferenceKeys.MESSAGE_NOTIFY_REPLIES -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(notifyReplies = it)) }
                PreferenceKeys.MESSAGE_NOTIFY_MENTIONS -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(notifyMentions = it)) }
                PreferenceKeys.MESSAGE_NOTIFY_LIKES -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(notifyLikes = it)) }
                PreferenceKeys.MESSAGE_NOTIFY_SYSTEM -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(notifySystem = it)) }
                PreferenceKeys.MESSAGE_NOTIFY_WHISPERS -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(notifyWhispers = it)) }
                PreferenceKeys.MESSAGE_SHOW_UNFOLLOWED -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(showUnfollowed = it)) }
                PreferenceKeys.MESSAGE_AUTO_DOWNLOAD_IMAGES -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(autoDownloadImages = it)) }
                PreferenceKeys.MESSAGE_SOUND -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(soundEnabled = it)) }
                PreferenceKeys.MESSAGE_VIBRATION -> boolValue(key, raw)?.let { device = device.copy(message = device.message.copy(vibrationEnabled = it)) }
                PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS -> {
                    val parsed = if (raw.isBlank()) {
                        emptyList()
                    } else {
                        runCatching {
                            listJson.decodeFromString(ListSerializer(String.serializer()), raw)
                        }.getOrNull()
                    }
                    if (raw.isNotBlank() && parsed == null) {
                        reject(key, "关键词列表格式错误")
                    } else {
                        device = device.copy(message = device.message.copy(blockedKeywords = parsed.orEmpty()))
                    }
                }
                PreferenceKeys.MESSAGE_GLOBAL_DND -> boolValue(key, raw)?.let { device = device.copy(messageGlobalDnd = it) }
                PreferenceKeys.MESSAGE_IM_PUSH -> boolValue(key, raw)?.let { device = device.copy(messageImPushEnabled = it) }
                PreferenceKeys.MESSAGE_SHOW_SOURCE_BADGE -> boolValue(key, raw)?.let { device = device.copy(messageShowSourceBadge = it) }
                PreferenceKeys.FONT_CUSTOM_FAMILY -> if (raw.length <= 256) device = device.copy(customFontFamily = raw.trim()) else reject(key, "字体名过长")
                PreferenceKeys.PLAYBACK_QUALITY -> PlaybackQuality.entries.firstOrNull { it.stableKey == raw.trim().lowercase() }?.let {
                    account = account.copy(playback = account.playback.copy(quality = it))
                } ?: reject(key, "未知画质")
                PreferenceKeys.PLAYBACK_CODEC -> CodecPreference.entries.firstOrNull { it.stableKey == raw.trim().lowercase() }?.let {
                    account = account.copy(playback = account.playback.copy(codec = it))
                } ?: reject(key, "未知编码")
                PreferenceKeys.PLAYBACK_PREFER_DASH -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(preferDash = it)) }
                PreferenceKeys.PLAYBACK_AUTO_NEXT -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(autoPlayNext = it)) }
                PreferenceKeys.PLAYBACK_REMEMBER_PROGRESS -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(rememberProgress = it)) }
                PreferenceKeys.PLAYBACK_SPEED -> floatValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(speed = it.coerceIn(0.25f, 4.0f))) }
                PreferenceKeys.PLAYBACK_LONG_PRESS_SPEED -> floatValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(longPressSpeed = it.coerceIn(1.0f, 4.0f))) }
                PreferenceKeys.PLAYBACK_GESTURE_SEEK -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(gestureSeek = it)) }
                PreferenceKeys.PLAYBACK_AUTO_FULLSCREEN -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(autoFullscreen = it)) }
                PreferenceKeys.PLAYBACK_BACKGROUND_PLAY -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(backgroundPlay = it)) }
                PreferenceKeys.PLAYBACK_AUTO_PIP -> boolValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(autoPiP = it)) }
                PreferenceKeys.PLAYBACK_SLEEP_TIMER_MINUTES -> intValue(key, raw)?.let { account = account.copy(playback = account.playback.copy(sleepTimerMinutes = it.coerceIn(0, 240))) }
                PreferenceKeys.PLAYBACK_VIDEO_QUALITY_CELLULAR -> PlaybackQuality.entries.firstOrNull { it.stableKey == raw.trim().lowercase() }?.let {
                    account = account.copy(playback = account.playback.copy(videoQualityCellular = it))
                } ?: reject(key, "未知蜂窝画质")
                PreferenceKeys.PLAYBACK_AUDIO_QUALITY -> choiceValue(key, raw, setOf("auto", "hires", "dolby", "192k", "132k", "64k"))?.let {
                    account = account.copy(playback = account.playback.copy(audioQuality = it))
                }
                PreferenceKeys.PLAYBACK_AUDIO_QUALITY_CELLULAR -> choiceValue(key, raw, setOf("auto", "hires", "192k", "132k", "64k"))?.let {
                    account = account.copy(playback = account.playback.copy(audioQualityCellular = it))
                }
                PreferenceKeys.PLAYBACK_HARDWARE_DECODING -> choiceValue(key, raw, setOf("auto", "hw", "sw"))?.let {
                    account = account.copy(playback = account.playback.copy(hardwareDecoding = it))
                }
                PreferenceKeys.PLAYBACK_CDN_SERVICE -> choiceValue(key, raw, setOf("auto", "pcdn", "bilibili"))?.let {
                    account = account.copy(playback = account.playback.copy(cdnService = it))
                }
                PreferenceKeys.PLAYBACK_DISABLE_AUDIO_CDN -> boolValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(disableAudioCdn = it))
                }
                PreferenceKeys.PLAYBACK_BUFFER_SECONDS -> floatValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(bufferSeconds = it.coerceIn(0f, 120f)))
                }
                PreferenceKeys.PLAYBACK_LIVE_BUFFER_SECONDS -> floatValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(liveBufferSeconds = it.coerceIn(0f, 120f)))
                }
                PreferenceKeys.PLAYBACK_HORIZONTAL_SCREEN -> boolValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(horizontalScreenDefault = it))
                }
                PreferenceKeys.PLAYBACK_GESTURE_REVERSE -> boolValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(gestureReverse = it))
                }
                PreferenceKeys.PLAYBACK_DOUBLE_TAP_SEEK -> boolValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(doubleTapSeek = it))
                }
                PreferenceKeys.PLAYBACK_SHOW_BATTERY -> boolValue(key, raw)?.let {
                    account = account.copy(playback = account.playback.copy(showBatteryLevel = it))
                }
                PreferenceKeys.PLAYBACK_HISTORY_PAUSED -> boolValue(key, raw)?.let { account = account.copy(historyPaused = it) }
                else -> reject(key, "未知设置键")
            }
        }

        if (rejected.isNotEmpty()) {
            return ArchiveApplyReport(appliedKeys = emptyList(), rejected = rejected)
        }
        val effectiveLocal = (localData ?: oldLocal).sanitized()
        val newDevice = device.sanitized()
        val newAccount = account.copy(playback = account.playback.sanitized())
        try {
            if (newDevice != oldDevice || effectiveLocal != oldLocal) {
                deviceDataStore.edit { prefs ->
                    prefs.writeDevice(newDevice)
                    prefs.writeLocalData(effectiveLocal)
                }
            }
            if (newAccount != oldAccount) {
                accountDataStore.edit { prefs -> prefs.writeAccount(owner, newAccount) }
            }
        } catch (error: Throwable) {
            runCatching {
                deviceDataStore.edit { prefs ->
                    prefs.writeDevice(oldDevice)
                    prefs.writeLocalData(oldLocal)
                }
            }
            runCatching { accountDataStore.edit { prefs -> prefs.writeAccount(owner, oldAccount) } }
            notifyDeviceSettingsChanged(oldDevice)
            throw error
        }
        notifyDeviceSettingsChanged(newDevice)
        return ArchiveApplyReport(
            appliedKeys = values.keys.filterNot { rejected.containsKey(it) },
            rejected = rejected,
        )
    }

    /** Idempotent one-shot migration; old reader stays available for legacy diagnostics/rollback. */
    suspend fun migrateLegacyDevice(legacy: Map<String, Any?>) {
        var migrated: DeviceSettings? = null
        deviceDataStore.edit { prefs ->
            if (prefs[DeviceKeys.legacyMigrated] == true) return@edit
            val old = LegacySettingsReader.readDevice(legacy)
            val current = deviceSettingsFrom(prefs)
            val merged = current.copy(
                themeMode = prefs[DeviceKeys.themeMode]?.let(::themeModeFromStableKey) ?: old.themeMode,
                pureBlack = prefs[DeviceKeys.pureBlack] ?: old.pureBlack,
                textScale = prefs[DeviceKeys.textScale]?.takeIf { it in 0.8f..2.0f } ?: old.textScale,
                navigationStyle = prefs[DeviceKeys.navigationStyle]?.let(AppNavigationStyle::fromStableKey)
                    ?: old.navigationStyle,
                rootTabId = prefs[DeviceKeys.rootTabId] ?: old.rootTabId ?: current.rootTabId,
                dynamicColor = prefs[DeviceKeys.dynamicColor] ?: old.dynamicColor ?: current.dynamicColor,
                reduceMotion = prefs[DeviceKeys.reduceMotion] ?: old.reduceMotion ?: current.reduceMotion,
                fontWeight = prefs[DeviceKeys.fontWeight] ?: old.fontWeight ?: current.fontWeight,
                rootTabOrder = prefs[DeviceKeys.rootTabOrder] ?: old.rootTabOrder ?: current.rootTabOrder,
                cardWidthDp = prefs[DeviceKeys.cardWidthDp] ?: old.cardWidthDp ?: current.cardWidthDp,
                recommendFilterDefault = prefs[DeviceKeys.recommendFilterDefault]?.let(RecommendFilterDefault::fromStableKey)
                    ?: old.recommendFilterDefault ?: current.recommendFilterDefault,
                recommendBlockWords = prefs[DeviceKeys.recommendBlockWords] ?: old.recommendBlockWords ?: current.recommendBlockWords,
                recommendMinDurationSeconds = prefs[DeviceKeys.recommendMinDuration]
                    ?: old.recommendMinDurationSeconds ?: current.recommendMinDurationSeconds,
                recommendMinPlay = prefs[DeviceKeys.recommendMinPlay] ?: old.recommendMinPlay ?: current.recommendMinPlay,
                recommendMinLikeRatio = prefs[DeviceKeys.recommendMinLikeRatio]
                    ?: old.recommendMinLikeRatio ?: current.recommendMinLikeRatio,
                recommendExemptFollowed = prefs[DeviceKeys.recommendExemptFollowed]
                    ?: old.recommendExemptFollowed ?: current.recommendExemptFollowed,
                recommendFilterRelated = prefs[DeviceKeys.recommendFilterRelated]
                    ?: old.recommendFilterRelated ?: current.recommendFilterRelated,
                networkRetryCount = prefs[DeviceKeys.networkRetryCount] ?: old.networkRetryCount ?: current.networkRetryCount,
                networkRetryDelayMs = prefs[DeviceKeys.networkRetryDelayMs]
                    ?: old.networkRetryDelayMs ?: current.networkRetryDelayMs,
                proxyMode = prefs[DeviceKeys.proxyMode]?.let(ProxyMode::fromStableKey) ?: old.proxyMode ?: current.proxyMode,
                proxyHost = prefs[DeviceKeys.proxyHost] ?: old.proxyHost ?: current.proxyHost,
                proxyPort = prefs[DeviceKeys.proxyPort] ?: old.proxyPort ?: current.proxyPort,
                http2Enabled = prefs[DeviceKeys.http2Enabled] ?: old.http2Enabled ?: current.http2Enabled,
                certificatePolicy = prefs[DeviceKeys.certificatePolicy]?.let(CertificatePolicy::fromStableKey)
                    ?: old.certificatePolicy ?: current.certificatePolicy,
                loggingEnabled = prefs[DeviceKeys.loggingEnabled] ?: old.loggingEnabled ?: current.loggingEnabled,
                privacySearchHistory = prefs[DeviceKeys.privacySearchHistory]
                    ?: old.privacySearchHistory ?: current.privacySearchHistory,
                offlineDocumentsProviderEnabled = prefs[DeviceKeys.offlineDocumentsProviderEnabled]
                    ?: old.offlineDocumentsProviderEnabled ?: current.offlineDocumentsProviderEnabled,
                autoUpdateCheck = prefs[DeviceKeys.autoUpdateCheck] ?: old.autoUpdateCheck ?: current.autoUpdateCheck,
                danmaku = old.danmaku ?: current.danmaku,
                customFontFamily = prefs[DeviceKeys.customFontFamily] ?: old.customFontFamily ?: current.customFontFamily,
                homeTabId = prefs[DeviceKeys.homeTabId] ?: old.homeTabId ?: current.homeTabId,
                homeTabOrder = prefs[DeviceKeys.homeTabOrder] ?: old.homeTabOrder ?: current.homeTabOrder,
                hiddenHomeTabs = prefs[DeviceKeys.hiddenHomeTabs] ?: old.hiddenHomeTabs ?: current.hiddenHomeTabs,
                recommendSource = prefs[DeviceKeys.recommendSource] ?: old.recommendSource ?: current.recommendSource,
                vibrationEnabled = prefs[DeviceKeys.vibrationEnabled] ?: old.vibrationEnabled ?: current.vibrationEnabled,
                refreshRateMode = prefs[DeviceKeys.refreshRateMode] ?: old.refreshRateMode ?: current.refreshRateMode,
                linkUnknownPolicy = prefs[DeviceKeys.linkUnknownPolicy] ?: old.linkUnknownPolicy ?: current.linkUnknownPolicy,
                dynamicDefaultTab = prefs[DeviceKeys.dynamicDefaultTab] ?: old.dynamicDefaultTab ?: current.dynamicDefaultTab,
                dynamicShowInteraction = prefs[DeviceKeys.dynamicShowInteraction]
                    ?: old.dynamicShowInteraction ?: current.dynamicShowInteraction,
                dynamicAutoRefreshMinutes = prefs[DeviceKeys.dynamicAutoRefreshMinutes]
                    ?: old.dynamicAutoRefreshMinutes ?: current.dynamicAutoRefreshMinutes,
                recommendBanRegex = prefs[DeviceKeys.recommendBanRegex] ?: old.recommendBanRegex ?: current.recommendBanRegex,
                commentShowByDefault = prefs[DeviceKeys.commentShowByDefault]
                    ?: old.commentShowByDefault ?: current.commentShowByDefault,
                commentSortType = prefs[DeviceKeys.commentSortType] ?: old.commentSortType ?: current.commentSortType,
                replySortType = prefs[DeviceKeys.replySortType] ?: old.replySortType ?: current.replySortType,
                messageGlobalDnd = prefs[DeviceKeys.messageGlobalDnd] ?: old.messageGlobalDnd ?: current.messageGlobalDnd,
                messageImPushEnabled = prefs[DeviceKeys.messageImPush]
                    ?: old.messageImPushEnabled ?: current.messageImPushEnabled,
                messageShowSourceBadge = prefs[DeviceKeys.messageShowSourceBadge]
                    ?: old.messageShowSourceBadge ?: current.messageShowSourceBadge,
            ).sanitized()
            prefs.writeDevice(merged)
            prefs[DeviceKeys.legacyMigrated] = true
            migrated = merged
        }
        migrated?.let(::notifyDeviceSettingsChanged)
    }

    suspend fun migrateLegacyPlayback(owner: String, legacy: Map<String, Any?>) {
        accountDataStore.edit { prefs ->
            val migratedKey = accountKey(owner, "migration.legacy_v1")
            if (prefs[migratedKey] == "done") return@edit
            val old = LegacySettingsReader.readPlayback(legacy)
            val current = accountSettingsFrom(prefs, owner).playback
            val newPlayback = current.copy(
                quality = old.quality,
                codec = old.codec,
                preferDash = old.preferDash ?: current.preferDash,
                autoPlayNext = old.autoPlayNext,
                rememberProgress = old.rememberProgress,
                speed = old.speed ?: current.speed,
                longPressSpeed = old.longPressSpeed ?: current.longPressSpeed,
                gestureSeek = old.gestureSeek ?: current.gestureSeek,
                autoFullscreen = old.autoFullscreen ?: current.autoFullscreen,
                backgroundPlay = old.backgroundPlay ?: current.backgroundPlay,
                autoPiP = old.autoPiP ?: current.autoPiP,
                sleepTimerMinutes = old.sleepTimerMinutes ?: current.sleepTimerMinutes,
                videoQualityCellular = old.videoQualityCellular,
                audioQuality = old.audioQuality ?: current.audioQuality,
                audioQualityCellular = old.audioQualityCellular ?: current.audioQualityCellular,
                hardwareDecoding = old.hardwareDecoding ?: current.hardwareDecoding,
                cdnService = old.cdnService ?: current.cdnService,
                disableAudioCdn = old.disableAudioCdn ?: current.disableAudioCdn,
                bufferSeconds = old.bufferSeconds ?: current.bufferSeconds,
                liveBufferSeconds = old.liveBufferSeconds ?: current.liveBufferSeconds,
                horizontalScreenDefault = old.horizontalScreenDefault ?: current.horizontalScreenDefault,
                gestureReverse = old.gestureReverse ?: current.gestureReverse,
                doubleTapSeek = old.doubleTapSeek ?: current.doubleTapSeek,
                showBatteryLevel = old.showBatteryLevel ?: current.showBatteryLevel,
            ).sanitized()
            prefs.writeAccount(owner, accountSettingsFrom(prefs, owner).copy(playback = newPlayback))
            prefs[migratedKey] = "done"
        }
    }

    companion object {
        fun create(context: Context): PreferencesStore {
            val directory = File(context.filesDir, "settings").apply { mkdirs() }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val appContext = context.applicationContext
            return createForFiles(
                deviceFile = File(directory, "device.preferences_pb"),
                accountFile = File(directory, "accounts.preferences_pb"),
                scope = scope,
                onDeviceSettingsChanged = { settings ->
                    OfflineDocumentsProvider.setEnabled(appContext, settings.offlineDocumentsProviderEnabled)
                },
            )
        }

        fun createForFiles(
            deviceFile: File,
            accountFile: File,
            scope: CoroutineScope,
            onDeviceSettingsChanged: ((DeviceSettings) -> Unit)? = null,
        ): PreferencesStore {
            deviceFile.parentFile?.mkdirs()
            accountFile.parentFile?.mkdirs()
            val deviceStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { deviceFile },
            )
            val accountStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { accountFile },
            )
            return PreferencesStore(deviceStore, accountStore, onDeviceSettingsChanged)
        }
    }

    private fun notifyDeviceSettingsChanged(settings: DeviceSettings) {
        runCatching { onDeviceSettingsChanged?.invoke(settings) }
    }
}

private fun normalizeRootTabOrder(raw: String): String {
    val seen = linkedSetOf<String>()
    val knownRaw = raw.split(',').map { it.trim() }.filter { id -> RootTab.entries.any { it.id == id } }
    // An intermediate build appended the new live root after the legacy three-root default.
    // Restore the documented order so upgrades land on 首页/直播/动态/我的.
    if (knownRaw == listOf("home", "dynamics", "mine", "live")) {
        return "home,live,dynamics,mine"
    }
    val legacyWithoutLive = RootTab.Live.id !in knownRaw
    knownRaw.forEach { seen.add(it) }
    if (legacyWithoutLive) {
        val homeIndex = seen.indexOf(RootTab.Home.id)
        if (homeIndex >= 0) {
            val ordered = seen.toMutableList()
            ordered.add((homeIndex + 1).coerceIn(0, ordered.size), RootTab.Live.id)
            seen.clear()
            seen.addAll(ordered)
        }
    }
    RootTab.entries.forEach { seen.add(it.id) }
    return seen.joinToString(",")
}

private val homeTabIds = listOf("recommend", "hot", "category", "bangumi", "cinema")

private fun normalizeHomeTabOrder(raw: String): String {
    val seen = linkedSetOf<String>()
    raw.split(',').map { it.trim().lowercase() }.forEach { id ->
        if (id in homeTabIds) seen.add(id)
    }
    homeTabIds.forEach { seen.add(it) }
    return seen.joinToString(",")
}

private fun normalizeHomeTabHidden(raw: String): Set<String> {
    val hidden = raw.split(',').map { it.trim().lowercase() }.filter { it in homeTabIds }.toSet()
    return if (hidden.size >= homeTabIds.size) hidden - homeTabIds.first() else hidden
}

private fun sanitizeChoice(raw: String, allowed: Set<String>, default: String): String {
    val normalized = raw.trim().lowercase()
    return normalized.takeIf { it in allowed } ?: default
}

private fun DeviceSettings.sanitized(): DeviceSettings {
    val legacyHiddenLiveHome = hiddenHomeTabs.any { it.trim().equals(RootTab.Live.id, ignoreCase = true) }
    val legacyLiveHomeTab = homeTabId.trim().equals(RootTab.Live.id, ignoreCase = true)
    val migratedHiddenRoots = hiddenRootTabs
        .map { it.trim() }
        .filter { id -> RootTab.entries.any { it.id == id } }
        .toMutableSet()
        .apply { if (legacyHiddenLiveHome) add(RootTab.Live.id) }
    val normOrder = normalizeRootTabOrder(rootTabOrder)
    val safeHidden = if (migratedHiddenRoots.size >= RootTab.entries.size) {
        migratedHiddenRoots - RootTab.entries.first().id
    } else {
        migratedHiddenRoots
    }
    val visibleIds = normOrder.split(',').filterNot { it in safeHidden }
    val migratedRootTabId = if (
        legacyLiveHomeTab &&
        rootTabId == RootTab.Home.id &&
        RootTab.Live.id in visibleIds
    ) {
        RootTab.Live.id
    } else {
        rootTabId
    }
    val safeRootTab = migratedRootTabId.takeIf { it in visibleIds } ?: visibleIds.firstOrNull() ?: RootTab.Home.id
    val normHomeOrder = normalizeHomeTabOrder(homeTabOrder)
    val knownHiddenHome = hiddenHomeTabs.map { it.trim().lowercase() }.filter { it in homeTabIds }.toSet()
    val safeHiddenHome = if (knownHiddenHome.size >= homeTabIds.size) knownHiddenHome - homeTabIds.first() else knownHiddenHome
    val visibleHomeIds = normHomeOrder.split(',').filterNot { it in safeHiddenHome }
    val safeHomeTab = homeTabId.trim().lowercase().takeIf { it in visibleHomeIds }
        ?: visibleHomeIds.firstOrNull() ?: "recommend"
    return copy(
        textScale = textScale?.takeIf { it in 0.8f..2.0f && !it.isNaN() },
        fontWeight = fontWeight.coerceIn(300, 700),
        cardWidthDp = cardWidthDp.coerceIn(0, 720),
        rootTabId = safeRootTab,
        homeTabId = safeHomeTab,
        homeTabOrder = normHomeOrder,
        hiddenHomeTabs = safeHiddenHome,
        recommendSource = sanitizeChoice(recommendSource, setOf("web", "desktop", "app"), "web"),
        rootTabOrder = normOrder,
        hiddenRootTabs = safeHidden,
        recommendBlockWords = recommendBlockWords.take(512),
        recommendBanRegex = recommendBanRegex.trim().take(500),
        recommendMinDurationSeconds = recommendMinDurationSeconds.coerceIn(0, 86_400),
        recommendMinPlay = recommendMinPlay.coerceIn(0, 1_000_000_000),
        recommendMinLikeRatio = recommendMinLikeRatio.takeIf { !it.isNaN() }?.coerceIn(0f, 100f) ?: 0f,
        networkRetryCount = networkRetryCount.coerceIn(0, 5),
        networkRetryDelayMs = networkRetryDelayMs.coerceIn(0, 5_000),
        proxyHost = proxyHost.trim().take(255),
        proxyPort = proxyPort.coerceIn(0, 65_535),
        updateUrl = updateUrl.trim().take(2048),
        cacheLimitMb = cacheLimitMb.coerceIn(64, 8192),
        danmaku = danmaku.sanitized(),
        message = message.sanitized(),
        customFontFamily = customFontFamily.trim().take(256),
        refreshRateMode = sanitizeChoice(refreshRateMode, setOf("system", "high", "standard"), "system"),
        linkUnknownPolicy = sanitizeChoice(linkUnknownPolicy, setOf("web", "browser"), "web"),
        dynamicDefaultTab = sanitizeChoice(dynamicDefaultTab, setOf("all", "video", "article", "topic", "pgc", "recommend"), "all"),
        dynamicAutoRefreshMinutes = dynamicAutoRefreshMinutes.coerceIn(0, 1440),
        commentSortType = sanitizeChoice(commentSortType, setOf("hot", "time"), "hot"),
        replySortType = sanitizeChoice(replySortType, setOf("hot", "time"), "time"),
        feedAnchorIndex = feedAnchorIndex.coerceAtLeast(0),
        feedAnchorOffset = feedAnchorOffset.coerceAtLeast(0),
    )
}

private fun DanmakuSettings.sanitized(): DanmakuSettings = copy(
    opacity = opacity.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 1f,
    fontScale = fontScale.takeIf { !it.isNaN() }?.coerceIn(0.5f, 2.0f) ?: 1f,
    speedSeconds = speedSeconds.takeIf { !it.isNaN() }?.coerceIn(2f, 15f) ?: 7f,
    showArea = showArea.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0.5f,
)

private fun MessageSettings.sanitized(): MessageSettings = copy(
    blockedKeywords = blockedKeywords
        .map { it.trim().take(50) }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(50),
)

private fun PlaybackSettings.sanitized(): PlaybackSettings = copy(
    speed = speed.takeIf { !it.isNaN() }?.coerceIn(0.25f, 4.0f) ?: 1.0f,
    longPressSpeed = longPressSpeed.takeIf { !it.isNaN() }?.coerceIn(1.0f, 4.0f) ?: 3.0f,
    sleepTimerMinutes = sleepTimerMinutes.coerceIn(0, 240),
    audioQuality = sanitizeChoice(audioQuality, setOf("auto", "hires", "dolby", "192k", "132k", "64k"), "auto"),
    audioQualityCellular = sanitizeChoice(audioQualityCellular, setOf("auto", "hires", "192k", "132k", "64k"), "auto"),
    hardwareDecoding = sanitizeChoice(hardwareDecoding, setOf("auto", "hw", "sw"), "auto"),
    cdnService = sanitizeChoice(cdnService, setOf("auto", "pcdn", "bilibili"), "auto"),
    bufferSeconds = bufferSeconds.takeIf { !it.isNaN() }?.coerceIn(0f, 120f) ?: 16f,
    liveBufferSeconds = liveBufferSeconds.takeIf { !it.isNaN() }?.coerceIn(0f, 120f) ?: 0f,
)

private fun LocalDataSettings.sanitized(): LocalDataSettings = copy(
    blacklistMids = blacklistMids.distinct().take(5_000),
    searchHistory = searchHistory.map { it.trim().take(120) }.filter { it.isNotEmpty() }.distinct().take(500),
    localComments = localComments.map { it.take(2_000) }.filter { it.isNotBlank() }.take(500),
)

private fun deviceSettingsFrom(prefs: Preferences): DeviceSettings = DeviceSettings(
    themeMode = themeModeFromStableKey(prefs[DeviceKeys.themeMode]),
    visualStyle = visualStyleFromStableKey(prefs[DeviceKeys.visualStyle]),
    dynamicColor = prefs[DeviceKeys.dynamicColor] ?: false,
    pureBlack = prefs[DeviceKeys.pureBlack] ?: false,
    translucent = prefs[DeviceKeys.translucent] ?: false,
    reduceMotion = prefs[DeviceKeys.reduceMotion] ?: false,
    textScale = prefs[DeviceKeys.textScale]?.takeIf { it in 0.8f..2.0f },
    navigationStyle = AppNavigationStyle.fromStableKey(prefs[DeviceKeys.navigationStyle]),
    rootTabId = prefs[DeviceKeys.rootTabId]?.takeIf { id -> RootTab.entries.any { it.id == id } } ?: RootTab.Home.id,
    homeTabId = prefs[DeviceKeys.homeTabId] ?: "recommend",
    homeTabOrder = prefs[DeviceKeys.homeTabOrder] ?: homeTabIds.joinToString(","),
    hiddenHomeTabs = prefs[DeviceKeys.hiddenHomeTabs] ?: emptySet(),
    recommendSource = prefs[DeviceKeys.recommendSource] ?: "web",
    feedAnchorIndex = (prefs[DeviceKeys.feedAnchorIndex] ?: 0).coerceAtLeast(0),
    feedAnchorId = prefs[DeviceKeys.feedAnchorId],
    feedAnchorOffset = (prefs[DeviceKeys.feedAnchorOffset] ?: 0).coerceAtLeast(0),
    fontWeight = prefs[DeviceKeys.fontWeight] ?: 400,
    rootTabOrder = prefs[DeviceKeys.rootTabOrder] ?: "home,live,dynamics,mine",
    hiddenRootTabs = prefs[DeviceKeys.hiddenRootTabs] ?: emptySet(),
    cardWidthDp = prefs[DeviceKeys.cardWidthDp] ?: 0,
    recommendFilterDefault = RecommendFilterDefault.fromStableKey(prefs[DeviceKeys.recommendFilterDefault]),
    recommendBlockWords = prefs[DeviceKeys.recommendBlockWords] ?: "",
    recommendMinDurationSeconds = prefs[DeviceKeys.recommendMinDuration] ?: 0,
    recommendMinPlay = prefs[DeviceKeys.recommendMinPlay] ?: 0,
    recommendMinLikeRatio = prefs[DeviceKeys.recommendMinLikeRatio] ?: 0f,
    recommendExemptFollowed = prefs[DeviceKeys.recommendExemptFollowed] ?: true,
    recommendFilterRelated = prefs[DeviceKeys.recommendFilterRelated] ?: true,
    networkRetryCount = prefs[DeviceKeys.networkRetryCount] ?: 2,
    networkRetryDelayMs = prefs[DeviceKeys.networkRetryDelayMs] ?: 500,
    proxyMode = ProxyMode.fromStableKey(prefs[DeviceKeys.proxyMode]),
    proxyHost = prefs[DeviceKeys.proxyHost] ?: "",
    proxyPort = prefs[DeviceKeys.proxyPort] ?: 0,
    http2Enabled = prefs[DeviceKeys.http2Enabled] ?: false,
    certificatePolicy = CertificatePolicy.fromStableKey(prefs[DeviceKeys.certificatePolicy]),
    loggingEnabled = prefs[DeviceKeys.loggingEnabled] ?: true,
    logLevel = LogLevel.fromStableKey(prefs[DeviceKeys.logLevel]),
    privacySaveHistory = prefs[DeviceKeys.privacySaveHistory] ?: true,
    privacyIncognito = prefs[DeviceKeys.privacyIncognito] ?: false,
    privacySearchHistory = prefs[DeviceKeys.privacySearchHistory] ?: true,
    privacyPersonalizedRecommend = prefs[DeviceKeys.privacyPersonalizedRecommend] ?: true,
    offlineDocumentsProviderEnabled = prefs[DeviceKeys.offlineDocumentsProviderEnabled] ?: false,
    autoUpdateCheck = prefs[DeviceKeys.autoUpdateCheck] ?: true,
    updateUrl = prefs[DeviceKeys.updateUrl] ?: "",
    cacheLimitMb = prefs[DeviceKeys.cacheLimitMb] ?: 512,
    danmaku = DanmakuSettings(
        enabled = prefs[DeviceKeys.danmakuEnabled] ?: true,
        opacity = prefs[DeviceKeys.danmakuOpacity] ?: 1.0f,
        fontScale = prefs[DeviceKeys.danmakuFontScale] ?: 1.0f,
        speedSeconds = prefs[DeviceKeys.danmakuSpeed] ?: 7.0f,
        showArea = prefs[DeviceKeys.danmakuShowArea] ?: 0.5f,
        merge = prefs[DeviceKeys.danmakuMerge] ?: false,
        showVip = prefs[DeviceKeys.danmakuShowVip] ?: true,
    ),
    message = MessageSettings(
        notifyReplies = prefs[DeviceKeys.messageNotifyReplies] ?: true,
        notifyMentions = prefs[DeviceKeys.messageNotifyMentions] ?: true,
        notifyLikes = prefs[DeviceKeys.messageNotifyLikes] ?: true,
        notifySystem = prefs[DeviceKeys.messageNotifySystem] ?: true,
        notifyWhispers = prefs[DeviceKeys.messageNotifyWhispers] ?: true,
        showUnfollowed = prefs[DeviceKeys.messageShowUnfollowed] ?: true,
        autoDownloadImages = prefs[DeviceKeys.messageAutoDownloadImages] ?: false,
        soundEnabled = prefs[DeviceKeys.messageSound] ?: true,
        vibrationEnabled = prefs[DeviceKeys.messageVibration] ?: true,
        blockedKeywords = decodeStringList(prefs[DeviceKeys.messageBlockedKeywords]),
    ),
    customFontFamily = prefs[DeviceKeys.customFontFamily] ?: "",
    vibrationEnabled = prefs[DeviceKeys.vibrationEnabled] ?: true,
    refreshRateMode = prefs[DeviceKeys.refreshRateMode] ?: "system",
    linkUnknownPolicy = prefs[DeviceKeys.linkUnknownPolicy] ?: "web",
    dynamicDefaultTab = prefs[DeviceKeys.dynamicDefaultTab] ?: "all",
    dynamicShowInteraction = prefs[DeviceKeys.dynamicShowInteraction] ?: true,
    dynamicAutoRefreshMinutes = prefs[DeviceKeys.dynamicAutoRefreshMinutes] ?: 0,
    recommendBanRegex = prefs[DeviceKeys.recommendBanRegex] ?: "",
    commentShowByDefault = prefs[DeviceKeys.commentShowByDefault] ?: false,
    commentSortType = prefs[DeviceKeys.commentSortType] ?: "hot",
    replySortType = prefs[DeviceKeys.replySortType] ?: "time",
    messageGlobalDnd = prefs[DeviceKeys.messageGlobalDnd] ?: false,
    messageImPushEnabled = prefs[DeviceKeys.messageImPush] ?: true,
    messageShowSourceBadge = prefs[DeviceKeys.messageShowSourceBadge] ?: true,
).sanitized()

private fun MutablePreferences.writeDevice(settings: DeviceSettings) {
    val safe = settings.sanitized()
    this[DeviceKeys.themeMode] = safe.themeMode.toStableKey()
    this[DeviceKeys.visualStyle] = safe.visualStyle.toStableKey()
    this[DeviceKeys.dynamicColor] = safe.dynamicColor
    this[DeviceKeys.pureBlack] = safe.pureBlack
    this[DeviceKeys.translucent] = safe.translucent
    this[DeviceKeys.reduceMotion] = safe.reduceMotion
    if (safe.textScale == null) remove(DeviceKeys.textScale) else this[DeviceKeys.textScale] = safe.textScale
    this[DeviceKeys.fontWeight] = safe.fontWeight
    this[DeviceKeys.cardWidthDp] = safe.cardWidthDp
    this[DeviceKeys.navigationStyle] = safe.navigationStyle.stableKey
    this[DeviceKeys.rootTabId] = safe.rootTabId
    this[DeviceKeys.homeTabId] = safe.homeTabId
    this[DeviceKeys.homeTabOrder] = safe.homeTabOrder
    this[DeviceKeys.hiddenHomeTabs] = safe.hiddenHomeTabs
    this[DeviceKeys.recommendSource] = safe.recommendSource
    this[DeviceKeys.rootTabOrder] = safe.rootTabOrder
    this[DeviceKeys.hiddenRootTabs] = safe.hiddenRootTabs
    this[DeviceKeys.feedAnchorIndex] = safe.feedAnchorIndex
    if (safe.feedAnchorId == null) remove(DeviceKeys.feedAnchorId) else this[DeviceKeys.feedAnchorId] = safe.feedAnchorId
    this[DeviceKeys.feedAnchorOffset] = safe.feedAnchorOffset
    this[DeviceKeys.recommendFilterDefault] = safe.recommendFilterDefault.stableKey
    this[DeviceKeys.recommendBlockWords] = safe.recommendBlockWords
    this[DeviceKeys.recommendMinDuration] = safe.recommendMinDurationSeconds
    this[DeviceKeys.recommendMinPlay] = safe.recommendMinPlay
    this[DeviceKeys.recommendMinLikeRatio] = safe.recommendMinLikeRatio
    this[DeviceKeys.recommendExemptFollowed] = safe.recommendExemptFollowed
    this[DeviceKeys.recommendFilterRelated] = safe.recommendFilterRelated
    this[DeviceKeys.networkRetryCount] = safe.networkRetryCount
    this[DeviceKeys.networkRetryDelayMs] = safe.networkRetryDelayMs
    this[DeviceKeys.proxyMode] = safe.proxyMode.stableKey
    this[DeviceKeys.proxyHost] = safe.proxyHost
    this[DeviceKeys.proxyPort] = safe.proxyPort
    this[DeviceKeys.http2Enabled] = safe.http2Enabled
    this[DeviceKeys.certificatePolicy] = safe.certificatePolicy.stableKey
    this[DeviceKeys.loggingEnabled] = safe.loggingEnabled
    this[DeviceKeys.logLevel] = safe.logLevel.stableKey
    this[DeviceKeys.privacySaveHistory] = safe.privacySaveHistory
    this[DeviceKeys.privacyIncognito] = safe.privacyIncognito
    this[DeviceKeys.privacySearchHistory] = safe.privacySearchHistory
    this[DeviceKeys.privacyPersonalizedRecommend] = safe.privacyPersonalizedRecommend
    this[DeviceKeys.offlineDocumentsProviderEnabled] = safe.offlineDocumentsProviderEnabled
    this[DeviceKeys.autoUpdateCheck] = safe.autoUpdateCheck
    this[DeviceKeys.updateUrl] = safe.updateUrl
    this[DeviceKeys.cacheLimitMb] = safe.cacheLimitMb
    this[DeviceKeys.danmakuEnabled] = safe.danmaku.enabled
    this[DeviceKeys.danmakuOpacity] = safe.danmaku.opacity
    this[DeviceKeys.danmakuFontScale] = safe.danmaku.fontScale
    this[DeviceKeys.danmakuSpeed] = safe.danmaku.speedSeconds
    this[DeviceKeys.danmakuShowArea] = safe.danmaku.showArea
    this[DeviceKeys.danmakuMerge] = safe.danmaku.merge
    this[DeviceKeys.danmakuShowVip] = safe.danmaku.showVip
    this[DeviceKeys.messageNotifyReplies] = safe.message.notifyReplies
    this[DeviceKeys.messageNotifyMentions] = safe.message.notifyMentions
    this[DeviceKeys.messageNotifyLikes] = safe.message.notifyLikes
    this[DeviceKeys.messageNotifySystem] = safe.message.notifySystem
    this[DeviceKeys.messageNotifyWhispers] = safe.message.notifyWhispers
    this[DeviceKeys.messageShowUnfollowed] = safe.message.showUnfollowed
    this[DeviceKeys.messageAutoDownloadImages] = safe.message.autoDownloadImages
    this[DeviceKeys.messageSound] = safe.message.soundEnabled
    this[DeviceKeys.messageVibration] = safe.message.vibrationEnabled
    this[DeviceKeys.messageBlockedKeywords] = encodeStringList(safe.message.blockedKeywords)
    this[DeviceKeys.customFontFamily] = safe.customFontFamily
    this[DeviceKeys.vibrationEnabled] = safe.vibrationEnabled
    this[DeviceKeys.refreshRateMode] = safe.refreshRateMode
    this[DeviceKeys.linkUnknownPolicy] = safe.linkUnknownPolicy
    this[DeviceKeys.dynamicDefaultTab] = safe.dynamicDefaultTab
    this[DeviceKeys.dynamicShowInteraction] = safe.dynamicShowInteraction
    this[DeviceKeys.dynamicAutoRefreshMinutes] = safe.dynamicAutoRefreshMinutes
    this[DeviceKeys.recommendBanRegex] = safe.recommendBanRegex
    this[DeviceKeys.commentShowByDefault] = safe.commentShowByDefault
    this[DeviceKeys.commentSortType] = safe.commentSortType
    this[DeviceKeys.replySortType] = safe.replySortType
    this[DeviceKeys.messageGlobalDnd] = safe.messageGlobalDnd
    this[DeviceKeys.messageImPush] = safe.messageImPushEnabled
    this[DeviceKeys.messageShowSourceBadge] = safe.messageShowSourceBadge
}

private fun localDataFrom(prefs: Preferences): LocalDataSettings = LocalDataSettings(
    blacklistMids = decodeLongList(prefs[DeviceKeys.localBlacklist]),
    searchHistory = decodeStringList(prefs[DeviceKeys.localSearchHistory]),
    localComments = decodeStringList(prefs[DeviceKeys.localComments]),
).sanitized()

private fun MutablePreferences.writeLocalData(data: LocalDataSettings) {
    val safe = data.sanitized()
    this[DeviceKeys.localBlacklist] = encodeLongList(safe.blacklistMids)
    this[DeviceKeys.localSearchHistory] = encodeStringList(safe.searchHistory)
    this[DeviceKeys.localComments] = encodeStringList(safe.localComments)
}

private fun sanitizeOwner(owner: String): String =
    owner.replace(Regex("[^A-Za-z0-9_]"), "_").ifEmpty { "anon" }

private fun accountKey(owner: String, name: String) =
    stringPreferencesKey("${sanitizeOwner(owner)}.$name")

private fun accountBooleanKey(owner: String, name: String) =
    booleanPreferencesKey("${sanitizeOwner(owner)}.$name")

private fun accountFloatKey(owner: String, name: String) =
    floatPreferencesKey("${sanitizeOwner(owner)}.$name")

private fun accountIntKey(owner: String, name: String) =
    intPreferencesKey("${sanitizeOwner(owner)}.$name")

private fun accountSettingsFrom(prefs: Preferences, owner: String): AccountSettings =
    AccountSettings(
        playback = PlaybackSettings(
            quality = PlaybackQuality.fromStableKey(prefs[accountKey(owner, "playback.quality")]),
            codec = CodecPreference.fromStableKey(prefs[accountKey(owner, "playback.codec")]),
            preferDash = prefs[accountBooleanKey(owner, "playback.prefer_dash")] ?: true,
            autoPlayNext = prefs[accountBooleanKey(owner, "playback.auto_next")] ?: true,
            rememberProgress = prefs[accountBooleanKey(owner, "playback.remember_progress")] ?: true,
            speed = prefs[accountFloatKey(owner, "playback.speed")] ?: 1.0f,
            longPressSpeed = prefs[accountFloatKey(owner, "playback.long_press_speed")] ?: 3.0f,
            gestureSeek = prefs[accountBooleanKey(owner, "playback.gesture_seek")] ?: true,
            autoFullscreen = prefs[accountBooleanKey(owner, "playback.auto_fullscreen")] ?: false,
            backgroundPlay = prefs[accountBooleanKey(owner, "playback.background_play")] ?: true,
            autoPiP = prefs[accountBooleanKey(owner, "playback.auto_pip")] ?: false,
            sleepTimerMinutes = prefs[accountIntKey(owner, "playback.sleep_timer_minutes")] ?: 0,
            videoQualityCellular = PlaybackQuality.fromStableKey(prefs[accountKey(owner, "playback.quality_cellular")]),
            audioQuality = prefs[accountKey(owner, "playback.audio_quality")] ?: "auto",
            audioQualityCellular = prefs[accountKey(owner, "playback.audio_quality_cellular")] ?: "auto",
            hardwareDecoding = prefs[accountKey(owner, "playback.hardware_decoding")] ?: "auto",
            cdnService = prefs[accountKey(owner, "playback.cdn_service")] ?: "auto",
            disableAudioCdn = prefs[accountBooleanKey(owner, "playback.disable_audio_cdn")] ?: false,
            bufferSeconds = prefs[accountFloatKey(owner, "playback.buffer_seconds")] ?: 16f,
            liveBufferSeconds = prefs[accountFloatKey(owner, "playback.live_buffer_seconds")] ?: 0f,
            horizontalScreenDefault = prefs[accountBooleanKey(owner, "playback.horizontal_screen")] ?: false,
            gestureReverse = prefs[accountBooleanKey(owner, "playback.gesture_reverse")] ?: false,
            doubleTapSeek = prefs[accountBooleanKey(owner, "playback.double_tap_seek")] ?: true,
            showBatteryLevel = prefs[accountBooleanKey(owner, "playback.show_battery")] ?: true,
        ).sanitized(),
        historyPaused = prefs[accountBooleanKey(owner, "history.paused")] ?: false,
    )

private fun MutablePreferences.writeAccount(owner: String, settings: AccountSettings) {
    val safe = settings.copy(playback = settings.playback.sanitized())
    this[accountKey(owner, "playback.quality")] = safe.playback.quality.stableKey
    this[accountKey(owner, "playback.codec")] = safe.playback.codec.stableKey
    this[accountBooleanKey(owner, "playback.prefer_dash")] = safe.playback.preferDash
    this[accountBooleanKey(owner, "playback.auto_next")] = safe.playback.autoPlayNext
    this[accountBooleanKey(owner, "playback.remember_progress")] = safe.playback.rememberProgress
    this[accountFloatKey(owner, "playback.speed")] = safe.playback.speed
    this[accountFloatKey(owner, "playback.long_press_speed")] = safe.playback.longPressSpeed
    this[accountBooleanKey(owner, "playback.gesture_seek")] = safe.playback.gestureSeek
    this[accountBooleanKey(owner, "playback.auto_fullscreen")] = safe.playback.autoFullscreen
    this[accountBooleanKey(owner, "playback.background_play")] = safe.playback.backgroundPlay
    this[accountBooleanKey(owner, "playback.auto_pip")] = safe.playback.autoPiP
    this[accountIntKey(owner, "playback.sleep_timer_minutes")] = safe.playback.sleepTimerMinutes
    this[accountKey(owner, "playback.quality_cellular")] = safe.playback.videoQualityCellular.stableKey
    this[accountKey(owner, "playback.audio_quality")] = safe.playback.audioQuality
    this[accountKey(owner, "playback.audio_quality_cellular")] = safe.playback.audioQualityCellular
    this[accountKey(owner, "playback.hardware_decoding")] = safe.playback.hardwareDecoding
    this[accountKey(owner, "playback.cdn_service")] = safe.playback.cdnService
    this[accountBooleanKey(owner, "playback.disable_audio_cdn")] = safe.playback.disableAudioCdn
    this[accountFloatKey(owner, "playback.buffer_seconds")] = safe.playback.bufferSeconds
    this[accountFloatKey(owner, "playback.live_buffer_seconds")] = safe.playback.liveBufferSeconds
    this[accountBooleanKey(owner, "playback.horizontal_screen")] = safe.playback.horizontalScreenDefault
    this[accountBooleanKey(owner, "playback.gesture_reverse")] = safe.playback.gestureReverse
    this[accountBooleanKey(owner, "playback.double_tap_seek")] = safe.playback.doubleTapSeek
    this[accountBooleanKey(owner, "playback.show_battery")] = safe.playback.showBatteryLevel
    this[accountBooleanKey(owner, "history.paused")] = safe.historyPaused
}

fun VisualStyle.toStableKey(): String = when (this) {
    VisualStyle.SoftGlass -> "soft_light"
    VisualStyle.PureMinimal -> "quiet"
}

fun visualStyleFromStableKey(raw: String?): VisualStyle = when (raw?.trim()?.lowercase()) {
    "quiet" -> VisualStyle.PureMinimal
    else -> VisualStyle.SoftGlass
}
