package dev.biliglass.data.playback

import android.content.Context
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class PlaybackRepeatMode {
    Off,
    One,
    All,
}

@Serializable
enum class AudioNormalizationMode {
    Off,
    Dynamic,
    Loudness,
    Custom,
}

@Serializable
data class PlaybackPreferences(
    val quality: String = PlaybackQuality.Auto.stableKey,
    /** Settings wifi/default quality, kept so a temporary in-player choice can be detected. */
    val settingsQuality: String = PlaybackQuality.Auto.stableKey,
    val videoQualityCellular: String = PlaybackQuality.Auto.stableKey,
    val audioQuality: String = "auto",
    val audioQualityCellular: String = "auto",
    val codec: String = CodecPreference.Auto.stableKey,
    val preferDash: Boolean = true,
    val autoPlayNext: Boolean = true,
    val rememberProgress: Boolean = true,
    val audioQualityId: Int? = null,
    val speed: Float = 1f,
    val longPressSpeed: Float = 3f,
    val gestureSeek: Boolean = true,
    val doubleTapSeek: Boolean = true,
    val gestureReverse: Boolean = false,
    val autoFullscreen: Boolean = false,
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.Off,
    val autoPictureInPicture: Boolean = false,
    val backgroundPlayback: Boolean = false,
    val gestureBrightness: Boolean = true,
    val gestureVolume: Boolean = true,
    val skipCategories: List<String> = listOf(
        "intro",
        "outro",
        "sponsor",
        "selfpromo",
        "interaction",
        "music_offtopic",
    ),
    val autoSkip: Boolean = true,
    val skipNotify: Boolean = true,
    val audioNormalization: AudioNormalizationMode = AudioNormalizationMode.Off,
    val volumeBoost: Float = 1f,
    val superResolutionRequested: Boolean = false,
    val sleepTimerMinutes: Int? = null,
    val subtitleLanguage: String? = null,
    val translationLanguage: String? = null,
    val videoAspectRatio: String = "fit",
    val sponsorBlockUserId: String? = null,
    val hardwareDecoding: String = "auto",
    val cdnService: String = "auto",
    val disableAudioCdn: Boolean = false,
    val bufferSeconds: Float = 16f,
    val liveBufferSeconds: Float = 0f,
    val horizontalScreenDefault: Boolean = false,
    val fullscreenOrientation: String = "auto",
    val showBatteryLevel: Boolean = true,
    val seekStepSeconds: Int = 5,
    val relativeSlide: Boolean = false,
    val slideSeconds: Int = 90,
    val slidePercent: Int = 90,
    val doubleLongPressSpeed: Boolean = false,
    val showSeekPreview: Boolean = true,
    val showChapterBar: Boolean = true,
    val longPressDelayMs: Int = 450,
    val persistentProgress: Boolean = true,
    val bottomControls: List<String> = emptyList(),
    val progressVisibility: String = "always",
    val controlsTimeoutSeconds: Int = 3,
    val showPlayerClock: Boolean = true,
    val pinchZoom: Boolean = true,
    val autoPlayRelated: Boolean = false,
    val mirrorHorizontal: Boolean = false,
    val mirrorVertical: Boolean = false,
) {
    fun toPlaybackSettings(): PlaybackSettings = PlaybackSettings(
        quality = PlaybackQuality.fromStableKey(quality),
        videoQualityCellular = PlaybackQuality.fromStableKey(videoQualityCellular),
        audioQuality = audioQuality,
        audioQualityCellular = audioQualityCellular,
        codec = CodecPreference.fromStableKey(codec),
        preferDash = preferDash,
        autoPlayNext = autoPlayNext,
        rememberProgress = rememberProgress,
        speed = speed,
        longPressSpeed = longPressSpeed,
        gestureSeek = gestureSeek,
        autoFullscreen = autoFullscreen,
        backgroundPlay = backgroundPlayback,
        autoPiP = autoPictureInPicture,
        sleepTimerMinutes = sleepTimerMinutes ?: 0,
        hardwareDecoding = hardwareDecoding,
        cdnService = cdnService,
        disableAudioCdn = disableAudioCdn,
        bufferSeconds = bufferSeconds,
        liveBufferSeconds = liveBufferSeconds,
        horizontalScreenDefault = horizontalScreenDefault,
        gestureReverse = gestureReverse,
        doubleTapSeek = doubleTapSeek,
        showBatteryLevel = showBatteryLevel,
    )

    fun sanitized(): PlaybackPreferences = copy(
        quality = PlaybackQuality.fromStableKey(quality).stableKey,
        settingsQuality = PlaybackQuality.fromStableKey(settingsQuality).stableKey,
        videoQualityCellular = PlaybackQuality.fromStableKey(videoQualityCellular).stableKey,
        audioQuality = sanitizeChoice(audioQuality, AUDIO_QUALITY_CHOICES, "auto"),
        audioQualityCellular = sanitizeChoice(audioQualityCellular, AUDIO_QUALITY_CHOICES, "auto"),
        codec = CodecPreference.fromStableKey(codec).stableKey,
        speed = speed.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f,
        progressVisibility = progressVisibility.takeIf { it == "fullscreen" || it == "inline" } ?: "always",
        longPressDelayMs = longPressDelayMs.coerceIn(250, 1000),
        longPressSpeed = longPressSpeed.takeIf { it.isFinite() && it in 1f..4f } ?: 3f,
        volumeBoost = volumeBoost.takeIf { it.isFinite() }?.coerceIn(1f, 3f) ?: 1f,
        sleepTimerMinutes = sleepTimerMinutes?.takeIf { it in 1..24 * 60 },
        skipCategories = skipCategories.map(String::trim).filter(String::isNotEmpty).distinct().take(32),
        videoAspectRatio = videoAspectRatio.takeIf { it in setOf("fit", "16:9", "4:3", "fill", "cover", "width", "height", "original", "down") } ?: "fit",
        sponsorBlockUserId = sponsorBlockUserId?.trim()?.take(64)?.takeIf { it.isNotEmpty() },
        hardwareDecoding = sanitizeChoice(hardwareDecoding, setOf("auto", "hw", "sw"), "auto"),
        cdnService = sanitizeChoice(cdnService, setOf("auto", "pcdn", "bilibili"), "auto"),
        bufferSeconds = bufferSeconds.takeIf { it.isFinite() }?.coerceIn(0f, 120f) ?: 16f,
        liveBufferSeconds = liveBufferSeconds.takeIf { it.isFinite() }?.coerceIn(0f, 120f) ?: 0f,
        seekStepSeconds = seekStepSeconds.coerceIn(SEEK_STEP_SECONDS_RANGE),
        slideSeconds = slideSeconds.coerceIn(SLIDE_SECONDS_RANGE),
        slidePercent = slidePercent.coerceIn(SLIDE_PERCENT_RANGE),
        controlsTimeoutSeconds = controlsTimeoutSeconds.coerceIn(CONTROLS_TIMEOUT_SECONDS_RANGE),
    )

}

private val AUDIO_QUALITY_CHOICES = setOf("auto", "hires", "dolby", "192k", "132k", "64k")
private val SEEK_STEP_SECONDS_RANGE = 1..30
private val SLIDE_SECONDS_RANGE = 5..300
private val SLIDE_PERCENT_RANGE = 5..100
private val CONTROLS_TIMEOUT_SECONDS_RANGE = 1..60

private fun sanitizeChoice(raw: String, allowed: Set<String>, fallback: String): String =
    raw.trim().lowercase().takeIf { it in allowed } ?: fallback

/**
 * Independent JSON store for player-specific choices that are intentionally kept outside the
 * shared PreferencesStore file. Writes are atomic (temp file + rename) and serialized by a Mutex.
 */
class PlaybackPreferenceStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val mutex = Mutex()
    private val _settings = MutableStateFlow(PlaybackPreferences())
    val settings: StateFlow<PlaybackPreferences> = _settings.asStateFlow()

    suspend fun load(): PlaybackPreferences = mutex.withLock {
        val loaded = runCatching {
            if (!file.isFile) PlaybackPreferences() else json.decodeFromString<PlaybackPreferences>(file.readText())
        }.getOrDefault(PlaybackPreferences()).sanitized()
        _settings.value = loaded
        loaded
    }

    /** Reads the persisted preferences synchronously for service/player construction. */
    fun peek(): PlaybackPreferences = runCatching {
        if (!file.isFile) PlaybackPreferences() else json.decodeFromString<PlaybackPreferences>(file.readText())
    }.getOrDefault(PlaybackPreferences()).sanitized()

    suspend fun update(transform: (PlaybackPreferences) -> PlaybackPreferences): PlaybackPreferences =
        mutex.withLock {
            val next = transform(_settings.value).sanitized()
            withContext(Dispatchers.IO) {
                runCatching { persist(next) }
                _settings.value = next
            }
            next
        }

    private fun persist(value: PlaybackPreferences) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(value))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    companion object {
        // All playback surfaces must share the same flow and write lock.
        private var shared: PlaybackPreferenceStore? = null

        @Synchronized
        fun create(context: Context): PlaybackPreferenceStore =
            shared ?: PlaybackPreferenceStore(File(context.filesDir, "playback/preferences.json"))
                .also { shared = it }
    }
}

@Serializable
data class LastPlayPage(
    val cid: Long,
    val page: Int,
)

/** Resolves the page to restore without letting a stale stored cid override explicit navigation. */
object LastPlayPageResolver {
    fun resolvePageIndex(
        pageCids: List<Long>,
        explicitCid: Long? = null,
        explicitPage: Int = 1,
        storedCid: Long? = null,
    ): Int {
        if (pageCids.isEmpty()) return 0
        val fallback = (explicitPage - 1).coerceIn(0, pageCids.lastIndex)
        val validExplicitCid = explicitCid?.takeIf { it > 0L }
        val explicitIndex = validExplicitCid?.let(pageCids::indexOf)?.takeIf { it >= 0 }
        if (explicitIndex != null) return explicitIndex
        if (validExplicitCid != null || explicitPage > 1) return fallback
        val storedIndex = storedCid?.takeIf { it > 0L }?.let(pageCids::indexOf)?.takeIf { it >= 0 }
        return storedIndex ?: fallback
    }
}

/**
 * Persists the last played page/cid per account and content in its own JSON file. Keeping this
 * outside [PlaybackPreferences] prevents settings reconciliation from clobbering resume state.
 */
class PlaybackLastPageStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private var entries: MutableMap<String, MutableMap<String, LastPlayPage>> = mutableMapOf()
    private var loaded = false

    suspend fun load() {
        withContext(Dispatchers.IO) {
            synchronized(lock) { ensureLoadedLocked() }
        }
    }

    suspend fun last(owner: String, contentId: String): LastPlayPage? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            ensureLoadedLocked()
            entries[normalizeOwner(owner)]?.get(contentId.trim())
        }
    }

    suspend fun remember(owner: String, contentId: String, cid: Long, page: Int): LastPlayPage? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                ensureLoadedLocked()
                val result = recordLocked(owner, contentId, cid, page) ?: return@synchronized null
                if (result.second) runCatching { persistLocked() }
                result.first
            }
        }

    /** Synchronous update for ViewModel.onCleared, where viewModelScope is already cancelled. */
    fun rememberImmediately(owner: String, contentId: String, cid: Long, page: Int): LastPlayPage? =
        synchronized(lock) {
            ensureLoadedLocked()
            val result = recordLocked(owner, contentId, cid, page) ?: return@synchronized null
            if (result.second) runCatching { persistLocked() }
            result.first
        }

    private fun recordLocked(
        owner: String,
        contentId: String,
        cid: Long,
        page: Int,
    ): Pair<LastPlayPage, Boolean>? {
        val normalizedOwner = normalizeOwner(owner)
        val normalizedContent = contentId.trim()
        if (normalizedOwner.isEmpty() || normalizedContent.isEmpty() || cid <= 0L || page <= 0) return null
        val current = entries[normalizedOwner]?.get(normalizedContent)
        if (current != null && current.cid == cid && current.page == page) {
            return current to false
        }
        val next = LastPlayPage(cid = cid, page = page)
        entries.getOrPut(normalizedOwner) { mutableMapOf() }[normalizedContent] = next
        return next to true
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val decoded: Map<String, Map<String, LastPlayPage>> = runCatching {
            if (!file.isFile) return@runCatching emptyMap<String, Map<String, LastPlayPage>>()
            json.decodeFromString<Map<String, Map<String, LastPlayPage>>>(file.readText())
        }.getOrDefault(emptyMap())
        entries = mutableMapOf()
        for ((owner, byContent) in decoded) {
            val normalizedOwner = normalizeOwner(owner)
            if (normalizedOwner.isEmpty()) continue
            for ((contentId, page) in byContent) {
                val normalizedContent = contentId.trim()
                if (normalizedContent.isNotEmpty() && page.cid > 0L && page.page > 0) {
                    entries.getOrPut(normalizedOwner) { mutableMapOf() }[normalizedContent] = page
                }
            }
        }
    }

    private fun persistLocked() {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        val snapshot: Map<String, Map<String, LastPlayPage>> = entries
        temp.writeText(json.encodeToString(snapshot))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun normalizeOwner(owner: String): String = owner.trim().ifEmpty { "anon" }

    companion object {
        fun create(context: Context): PlaybackLastPageStore =
            PlaybackLastPageStore(File(context.filesDir, "playback/last_pages.json"))
    }
}
