package dev.biliglass.data.settings

import dev.biliglass.data.storage.PreferencesStore
import java.io.File

/**
 * Single entry point for BiliGlassApp startup migration: device legacy keys, per-account
 * playback legacy keys and the pre-existing DiscoveryStorage filter JSON. Every step is
 * idempotent and preserves values that were already written to PreferencesStore.
 */
object LegacySettingsMigrator {
    suspend fun migrate(
        store: PreferencesStore,
        owner: String,
        deviceLegacy: Map<String, Any?>,
        playbackLegacy: Map<String, Any?> = deviceLegacy,
        legacyDiscoveryFilterFile: File? = null,
    ) {
        store.migrateLegacyDevice(deviceLegacy)
        store.migrateLegacyPlayback(owner, playbackLegacy)
        if (legacyDiscoveryFilterFile != null) {
            store.migrateLegacyDiscoveryFilter(legacyDiscoveryFilterFile)
        }
    }
}
