package dev.biliglass

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.feed.RecommendSource
import dev.biliglass.feature.feed.FeedAnchorConfig
import dev.biliglass.feature.shell.BiliGlassRoot
import dev.biliglass.feature.shell.ShellTabConfig
import dev.biliglass.feature.shell.migratedLegacy
import dev.biliglass.navigation.UnknownLinkPolicy
import dev.biliglass.platform.android.DisplayRefreshMode
import dev.biliglass.platform.android.ShareText
import dev.biliglass.platform.android.CustomFont
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val linkEvents = MutableStateFlow<String?>(null)
    private val settingsReady = MutableStateFlow(false)
    private var lastIntentRef: Intent? = null
    private var lastDeliveredLink: String? = null
    private var lastDeliveredAtMillis = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setKeepOnScreenCondition { !settingsReady.value }
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            deliverLink(intent, allowDuplicate = true)
        }
        enableEdgeToEdge()
        val app = application as BiliGlassApp
        lifecycleScope.launch {
            app.awaitStartupPrepared()
            // Read the first settings outside Compose so a blocked first frame cannot deadlock
            // the splash screen. A read failure falls back to defaults instead of hanging.
            val initialSettings = runCatching {
                app.preferencesStore.deviceSettings.first()
            }.getOrDefault(DeviceSettings())
            runCatching { app.configureNetwork(initialSettings) }
            applyRefreshRateMode(initialSettings.refreshRateMode)
            setContent {
                val settings = app.preferencesStore.deviceSettings
                    .collectAsState(initial = initialSettings).value
                LaunchedEffect(settings.refreshRateMode) {
                    applyRefreshRateMode(settings.refreshRateMode)
                }
                val link = linkEvents.collectAsState().value
                val systemDark = isSystemInDarkTheme()
                val scope = rememberCoroutineScope()
                val customFont = remember(settings.customFontFamily) {
                    CustomFont.loadFamily(this@MainActivity, settings.customFontFamily)
                }
                BiliGlassRoot(
                    options = settings.themeOptions(systemDark).copy(fontFamily = customFont),
                    initialLink = link,
                    onLinkConsumed = { linkEvents.value = null },
                    initialRootTabId = settings.rootTabId,
                    initialHomeTabId = settings.homeTabId,
                    initialFeedAnchor = FeedAnchorConfig(
                        index = settings.feedAnchorIndex,
                        id = settings.feedAnchorId,
                        offset = settings.feedAnchorOffset,
                    ),
                    navigationStyle = settings.navigationStyle,
                    tabConfig = ShellTabConfig(
                        rootOrder = settings.rootTabOrder.split(',').map(String::trim).filter(String::isNotEmpty),
                        hiddenRoots = settings.hiddenRootTabs,
                        defaultRootId = settings.rootTabId,
                        homeOrder = settings.orderedHomeTabs(),
                        hiddenHome = settings.hiddenHomeTabs,
                        defaultHomeId = settings.homeTabId,
                        recommendSource = RecommendSource.fromKey(settings.recommendSource),
                    ).migratedLegacy(),
                    linkUnknownPolicy = UnknownLinkPolicy.fromSetting(settings.linkUnknownPolicy),
                    hapticsEnabled = settings.vibrationEnabled,
                    onNavigationPreferenceChanged = { rootTabId, homeTabId ->
                        scope.launch {
                            app.preferencesStore.updateNavigation(
                                rootTabId = rootTabId,
                                homeTabId = homeTabId,
                            )
                        }
                    },
                    onFeedAnchorChanged = { index, id, offset ->
                        scope.launch {
                            app.preferencesStore.updateFeedAnchor(index, id, offset)
                        }
                    },
                )
            }
            settingsReady.value = true
        }
    }

    private fun applyRefreshRateMode(mode: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        runCatching {
            val normalized = mode.trim().lowercase()
            val modes = if (normalized == DisplayRefreshMode.High || normalized == DisplayRefreshMode.Standard) {
                supportedDisplayModes()
            } else {
                emptyList()
            }
            val targetId = DisplayRefreshMode.preferredDisplayModeId(normalized, modes)
            val params = window.attributes
            if (params.preferredDisplayModeId != targetId) {
                params.preferredDisplayModeId = targetId
                window.attributes = params
            }
        }
    }

    private fun supportedDisplayModes(): List<DisplayRefreshMode.Mode> = runCatching {
        val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        activeDisplay?.supportedModes
            ?.map { DisplayRefreshMode.Mode(it.modeId, it.refreshRate) }
            .orEmpty()
    }.getOrDefault(emptyList())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliverLink(intent)
    }

    private fun deliverLink(intent: Intent?, allowDuplicate: Boolean = false) {
        val link = extractLink(intent)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val now = SystemClock.elapsedRealtime()
        val sameIntent = intent != null && intent === lastIntentRef
        val duplicate = !allowDuplicate && link == lastDeliveredLink &&
            (sameIntent || now - lastDeliveredAtMillis in 0..LINK_REDELIVERY_WINDOW_MS)
        if (duplicate) return
        lastIntentRef = intent
        lastDeliveredLink = link
        lastDeliveredAtMillis = now
        linkEvents.value = link
    }

    private fun extractLink(intent: Intent?): String? {
        intent ?: return null
        return when (intent.action) {
            Intent.ACTION_SEND -> extractSendText(intent)
            Intent.ACTION_SEND_MULTIPLE -> extractSendMultiple(intent)
            Intent.ACTION_PROCESS_TEXT -> ShareText.extractLink(
                runCatching { intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) }.getOrNull(),
            )
            else -> intent.dataString
        }
    }

    private fun extractSendText(intent: Intent): String? {
        val text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT) }.getOrNull()
        ShareText.extractLink(text)?.let { return it }
        val clip = intent.clipData ?: return null
        for (index in 0 until clip.itemCount) {
            val value = runCatching { clip.getItemAt(index).coerceToText(this) }.getOrNull()
            ShareText.extractLink(value)?.let { return it }
        }
        return null
    }

    private fun extractSendMultiple(intent: Intent): String? {
        val clip = intent.clipData
        if (clip != null) {
            for (index in 0 until clip.itemCount) {
                val value = runCatching { clip.getItemAt(index).coerceToText(this) }.getOrNull()
                ShareText.extractLink(value)?.let { return it }
            }
        }
        return when (val extra = intent.extras?.get(Intent.EXTRA_TEXT)) {
            is CharSequence -> ShareText.extractLink(extra)
            is Iterable<*> -> extra.firstNotNullOfOrNull { item ->
                (item as? CharSequence)?.let(ShareText::extractLink)
            }
            is Array<*> -> extra.firstNotNullOfOrNull { item ->
                (item as? CharSequence)?.let(ShareText::extractLink)
            }
            else -> null
        }
    }

    private companion object {
        const val LINK_REDELIVERY_WINDOW_MS = 750L
    }
}
