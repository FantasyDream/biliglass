package dev.biliglass.data.settings

import dev.biliglass.data.discovery.DiscoveryFilter
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.PreferencesStore
import dev.biliglass.data.storage.RecommendFilterDefault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.File

/** Splits the persisted block-word textarea into normalized words. */
fun DeviceSettings.recommendBlockWordList(): List<String> =
    recommendBlockWords
        .split(',', '，', '\n', '\r', ';', '；')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()

/**
 * Single-source projection from PreferencesStore device settings to the runtime discovery filter.
 * Includes [DeviceSettings.recommendBanRegex] so the old PiliPlus key is never dropped.
 */
fun DeviceSettings.toDiscoveryFilter(): DiscoveryFilter = DiscoveryFilter(
    enabled = recommendFilterDefault != RecommendFilterDefault.Off,
    minDurationSec = recommendMinDurationSeconds,
    minPlayCount = recommendMinPlay.toLong().coerceAtLeast(0L),
    minLikeRatioPercent = recommendMinLikeRatio.toInt().coerceIn(0, 100),
    banWords = recommendBlockWordList(),
    banRegex = recommendBanRegex,
    exemptFollowed = recommendExemptFollowed,
    applyToRelated = recommendFilterRelated,
).sanitized()

/** Writes a runtime filter back into device settings while preserving the user's tier choice. */
fun DiscoveryFilter.applyTo(settings: DeviceSettings): DeviceSettings {
    val safe = sanitized()
    val tier = when {
        !safe.enabled -> RecommendFilterDefault.Off
        settings.recommendFilterDefault == RecommendFilterDefault.Off -> RecommendFilterDefault.Basic
        else -> settings.recommendFilterDefault
    }
    return settings.copy(
        recommendFilterDefault = tier,
        recommendBlockWords = safe.banWords.joinToString(","),
        recommendBanRegex = safe.banRegex,
        recommendMinDurationSeconds = safe.minDurationSec,
        recommendMinPlay = safe.minPlayCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        recommendMinLikeRatio = safe.minLikeRatioPercent.toFloat(),
        recommendExemptFollowed = safe.exemptFollowed,
        recommendFilterRelated = safe.applyToRelated,
    )
}

/** Live filter stream backed directly by PreferencesStore (the single source of truth). */
fun PreferencesStore.recommendFilterFlow(): Flow<DiscoveryFilter> =
    deviceSettings.map { it.toDiscoveryFilter() }

suspend fun PreferencesStore.recommendFilterNow(): DiscoveryFilter =
    deviceSettingsNow().toDiscoveryFilter()

/** Persists a filter edit idempotently back to DeviceSettings. */
suspend fun PreferencesStore.updateRecommendFilter(filter: DiscoveryFilter) {
    val next = filter.sanitized()
    updateDevice { current ->
        if (current.toDiscoveryFilter() == next) current else next.applyTo(current)
    }
}

/**
 * One-time migration from the legacy DiscoveryStorage JSON file into PreferencesStore.
 * Existing non-default device settings win unless [force] is true so a stale file never
 * clobbers newer settings. Returns true when a filter was imported.
 */
suspend fun PreferencesStore.migrateLegacyDiscoveryFilter(file: File, force: Boolean = false): Boolean {
    if (!file.isFile) return false
    val legacy = runCatching {
        Json { ignoreUnknownKeys = true }.decodeFromString<DiscoveryFilter>(file.readText())
    }.getOrNull()?.sanitized() ?: return false
    val current = deviceSettingsNow()
    val pristine = current.recommendFilterDefault == RecommendFilterDefault.Basic &&
        current.recommendBlockWords.isBlank() &&
        current.recommendBanRegex.isBlank() &&
        current.recommendMinDurationSeconds == 0 &&
        current.recommendMinPlay == 0 &&
        current.recommendMinLikeRatio == 0f &&
        current.recommendExemptFollowed &&
        current.recommendFilterRelated
    if (!force && !pristine) return false
    updateDevice { legacy.applyTo(it) }
    return true
}
