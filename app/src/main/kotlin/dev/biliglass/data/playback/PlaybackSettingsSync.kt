package dev.biliglass.data.playback

import android.content.Context
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.DanmakuSettings as DeviceDanmakuSettings
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.data.danmaku.DanmakuLayoutSettings
import dev.biliglass.data.danmaku.DanmakuSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Source values read from the Settings page before they are reconciled into player stores. */
@Serializable
data class PlaybackSourceSnapshot(
    val quality: String = PlaybackQuality.Auto.stableKey,
    val videoQualityCellular: String = PlaybackQuality.Auto.stableKey,
    val audioQuality: String = "auto",
    val audioQualityCellular: String = "auto",
    val codec: String = CodecPreference.Auto.stableKey,
    val preferDash: Boolean = true,
    val autoPlayNext: Boolean = true,
    val rememberProgress: Boolean = true,
    val speed: Float = 1f,
    val longPressSpeed: Float = 3f,
    val gestureSeek: Boolean = true,
    val doubleTapSeek: Boolean = true,
    val gestureReverse: Boolean = false,
    val autoFullscreen: Boolean = false,
    val backgroundPlay: Boolean = true,
    val autoPiP: Boolean = false,
    val sleepTimerMinutes: Int? = null,
    val danmakuEnabled: Boolean = true,
    val danmakuOpacity: Float = 1f,
    val danmakuFontScale: Float = 1f,
    val danmakuSpeedSeconds: Float = 7f,
    val danmakuShowArea: Float = 0.5f,
    val danmakuMerge: Boolean = false,
    val danmakuShowVip: Boolean = true,
    val hardwareDecoding: String = "auto",
    val cdnService: String = "auto",
    val disableAudioCdn: Boolean = false,
    val bufferSeconds: Float = 16f,
    val liveBufferSeconds: Float = 0f,
    val horizontalScreenDefault: Boolean = false,
    val showBatteryLevel: Boolean = true,
)

object PlaybackSourceMapper {
    fun snapshot(
        playback: PlaybackSettings,
        danmaku: DeviceDanmakuSettings,
    ): PlaybackSourceSnapshot = PlaybackSourceSnapshot(
        quality = playback.quality.stableKey,
        videoQualityCellular = playback.videoQualityCellular.stableKey,
        audioQuality = playback.audioQuality.trim().lowercase().ifEmpty { "auto" },
        audioQualityCellular = playback.audioQualityCellular.trim().lowercase().ifEmpty { "auto" },
        codec = playback.codec.stableKey,
        preferDash = playback.preferDash,
        autoPlayNext = playback.autoPlayNext,
        rememberProgress = playback.rememberProgress,
        speed = playback.speed.takeIf { it.isFinite() }?.coerceIn(0.25f, 4f) ?: 1f,
        longPressSpeed = playback.longPressSpeed.takeIf { it.isFinite() }?.coerceIn(1f, 4f) ?: 3f,
        gestureSeek = playback.gestureSeek,
        doubleTapSeek = playback.doubleTapSeek,
        gestureReverse = playback.gestureReverse,
        autoFullscreen = playback.autoFullscreen,
        backgroundPlay = playback.backgroundPlay,
        autoPiP = playback.autoPiP,
        sleepTimerMinutes = playback.sleepTimerMinutes.takeIf { it > 0 },
        danmakuEnabled = danmaku.enabled,
        danmakuOpacity = danmaku.opacity.coerceIn(0f, 1f),
        danmakuFontScale = danmaku.fontScale.coerceIn(0.5f, 2f),
        danmakuSpeedSeconds = danmaku.speedSeconds.coerceIn(2f, 15f),
        danmakuShowArea = danmaku.showArea.coerceIn(0f, 1f),
        danmakuMerge = danmaku.merge,
        danmakuShowVip = danmaku.showVip,
        hardwareDecoding = playback.hardwareDecoding.trim().lowercase().ifEmpty { "auto" },
        cdnService = playback.cdnService.trim().lowercase().ifEmpty { "auto" },
        disableAudioCdn = playback.disableAudioCdn,
        bufferSeconds = playback.bufferSeconds.takeIf { it.isFinite() }?.coerceIn(0f, 120f) ?: 16f,
        liveBufferSeconds = playback.liveBufferSeconds.takeIf { it.isFinite() }?.coerceIn(0f, 120f) ?: 0f,
        horizontalScreenDefault = playback.horizontalScreenDefault,
        showBatteryLevel = playback.showBatteryLevel,
    )
}

/**
 * Reconciles Settings values into independent player stores. When a previous source snapshot
 * exists, only Settings fields that actually changed overwrite the store, so player-only
 * temporary choices survive until the user changes the corresponding Settings entry. On the
 * first sync, store fields still at their defaults adopt the Settings values.
 */
object PlaybackSettingsReconciler {
    fun reconcilePlayback(
        current: PlaybackPreferences,
        source: PlaybackSourceSnapshot,
        previous: PlaybackSourceSnapshot?,
    ): PlaybackPreferences {
        val defaults = PlaybackPreferences()
        fun <T> choose(currentValue: T, defaultValue: T, sourceValue: T, previousValue: T?): T =
            if (previous != null) {
                if (previousValue != sourceValue) sourceValue else currentValue
            } else if (currentValue == defaultValue) {
                sourceValue
            } else {
                currentValue
            }
        return current.copy(
            quality = choose(current.quality, defaults.quality, source.quality, previous?.quality),
            settingsQuality = source.quality,
            videoQualityCellular = choose(
                current.videoQualityCellular,
                defaults.videoQualityCellular,
                source.videoQualityCellular,
                previous?.videoQualityCellular,
            ),
            audioQuality = choose(
                current.audioQuality,
                defaults.audioQuality,
                source.audioQuality,
                previous?.audioQuality,
            ),
            audioQualityCellular = choose(
                current.audioQualityCellular,
                defaults.audioQualityCellular,
                source.audioQualityCellular,
                previous?.audioQualityCellular,
            ),
            codec = choose(current.codec, defaults.codec, source.codec, previous?.codec),
            preferDash = choose(current.preferDash, defaults.preferDash, source.preferDash, previous?.preferDash),
            autoPlayNext = choose(current.autoPlayNext, defaults.autoPlayNext, source.autoPlayNext, previous?.autoPlayNext),
            rememberProgress = choose(
                current.rememberProgress,
                defaults.rememberProgress,
                source.rememberProgress,
                previous?.rememberProgress,
            ),
            speed = choose(current.speed, defaults.speed, source.speed, previous?.speed),
            longPressSpeed = choose(
                current.longPressSpeed,
                defaults.longPressSpeed,
                source.longPressSpeed,
                previous?.longPressSpeed,
            ),
            gestureSeek = choose(current.gestureSeek, defaults.gestureSeek, source.gestureSeek, previous?.gestureSeek),
            doubleTapSeek = choose(
                current.doubleTapSeek,
                defaults.doubleTapSeek,
                source.doubleTapSeek,
                previous?.doubleTapSeek,
            ),
            gestureReverse = choose(
                current.gestureReverse,
                defaults.gestureReverse,
                source.gestureReverse,
                previous?.gestureReverse,
            ),
            autoFullscreen = choose(
                current.autoFullscreen,
                defaults.autoFullscreen,
                source.autoFullscreen,
                previous?.autoFullscreen,
            ),
            backgroundPlayback = choose(
                current.backgroundPlayback,
                defaults.backgroundPlayback,
                source.backgroundPlay,
                previous?.backgroundPlay,
            ),
            autoPictureInPicture = choose(
                current.autoPictureInPicture,
                defaults.autoPictureInPicture,
                source.autoPiP,
                previous?.autoPiP,
            ),
            sleepTimerMinutes = choose(
                current.sleepTimerMinutes,
                defaults.sleepTimerMinutes,
                source.sleepTimerMinutes,
                previous?.sleepTimerMinutes,
            ),
            hardwareDecoding = choose(
                current.hardwareDecoding,
                defaults.hardwareDecoding,
                source.hardwareDecoding,
                previous?.hardwareDecoding,
            ),
            cdnService = choose(
                current.cdnService,
                defaults.cdnService,
                source.cdnService,
                previous?.cdnService,
            ),
            disableAudioCdn = choose(
                current.disableAudioCdn,
                defaults.disableAudioCdn,
                source.disableAudioCdn,
                previous?.disableAudioCdn,
            ),
            bufferSeconds = choose(
                current.bufferSeconds,
                defaults.bufferSeconds,
                source.bufferSeconds,
                previous?.bufferSeconds,
            ),
            liveBufferSeconds = choose(
                current.liveBufferSeconds,
                defaults.liveBufferSeconds,
                source.liveBufferSeconds,
                previous?.liveBufferSeconds,
            ),
            horizontalScreenDefault = choose(
                current.horizontalScreenDefault,
                defaults.horizontalScreenDefault,
                source.horizontalScreenDefault,
                previous?.horizontalScreenDefault,
            ),
            showBatteryLevel = choose(
                current.showBatteryLevel,
                defaults.showBatteryLevel,
                source.showBatteryLevel,
                previous?.showBatteryLevel,
            ),
        ).sanitized()
    }

    fun reconcileDanmaku(
        current: DanmakuSettings,
        source: PlaybackSourceSnapshot,
        previous: PlaybackSourceSnapshot?,
    ): DanmakuSettings {
        val defaults = DanmakuSettings()
        fun <T> choose(currentValue: T, defaultValue: T, sourceValue: T, previousValue: T?): T =
            if (previous != null) {
                if (previousValue != sourceValue) sourceValue else currentValue
            } else if (currentValue == defaultValue) {
                sourceValue
            } else {
                currentValue
            }
        val sourceSpeed = (7f / source.danmakuSpeedSeconds.coerceAtLeast(1f)).coerceIn(0.25f, 2.5f)
        val previousSpeed = previous?.let { (7f / it.danmakuSpeedSeconds.coerceAtLeast(1f)).coerceIn(0.25f, 2.5f) }
        val sourceBottom = source.danmakuShowArea.coerceIn(0.15f, 0.95f)
        val previousBottom = previous?.danmakuShowArea?.coerceIn(0.15f, 0.95f)

        fun reconcileLayout(
            layout: DanmakuLayoutSettings,
            defaultLayout: DanmakuLayoutSettings,
            baseFontSize: Float,
        ): DanmakuLayoutSettings {
            val sourceFont = baseFontSize * source.danmakuFontScale
            val previousFont = previous?.let { baseFontSize * it.danmakuFontScale }
            return layout.copy(
                opacity = choose(
                    layout.opacity,
                    defaultLayout.opacity,
                    source.danmakuOpacity,
                    previous?.danmakuOpacity,
                ),
                fontSizeSp = choose(layout.fontSizeSp, defaultLayout.fontSizeSp, sourceFont, previousFont),
                speed = choose(layout.speed, defaultLayout.speed, sourceSpeed, previousSpeed),
                bottomFraction = choose(
                    layout.bottomFraction,
                    defaultLayout.bottomFraction,
                    sourceBottom,
                    previousBottom,
                ).coerceAtLeast(layout.topFraction + 0.1f).coerceAtMost(1f),
                mergeDuplicates = choose(
                    layout.mergeDuplicates,
                    defaultLayout.mergeDuplicates,
                    source.danmakuMerge,
                    previous?.danmakuMerge,
                ),
                colorDanmaku = choose(
                    layout.colorDanmaku,
                    defaultLayout.colorDanmaku,
                    source.danmakuShowVip,
                    previous?.danmakuShowVip,
                ),
            )
        }

        return current.copy(
            enabled = choose(current.enabled, defaults.enabled, source.danmakuEnabled, previous?.danmakuEnabled),
            portrait = reconcileLayout(current.portrait, defaults.portrait, baseFontSize = 16f),
            fullscreen = reconcileLayout(current.fullscreen, defaults.fullscreen, baseFontSize = 20f),
        ).sanitized()
    }
}

/** Persists the last Settings snapshot per owner so changed settings can be detected on launch. */
class PlaybackSettingsSyncStore(
    private val file: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    @Serializable
    private data class SyncFile(val sources: Map<String, PlaybackSourceSnapshot> = emptyMap())

    suspend fun last(owner: String): PlaybackSourceSnapshot? = mutex.withLock { read()[owner] }

    suspend fun save(owner: String, snapshot: PlaybackSourceSnapshot) {
        mutex.withLock {
            val next = read().toMutableMap().also { it[owner] = snapshot }
            runCatching {
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(json.encodeToString(SyncFile(next)))
                if (!temp.renameTo(file)) {
                    file.writeText(temp.readText())
                    temp.delete()
                }
            }
        }
    }

    private fun read(): Map<String, PlaybackSourceSnapshot> = runCatching {
        if (!file.isFile) emptyMap()
        else json.decodeFromString<SyncFile>(file.readText()).sources
    }.getOrDefault(emptyMap())

    companion object {
        fun create(context: Context): PlaybackSettingsSyncStore =
            PlaybackSettingsSyncStore(File(context.filesDir, "playback/settings-sync.json"))
    }
}
