package dev.biliglass.data.archive

import dev.biliglass.data.storage.LocalDataSettings
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.data.storage.PreferencesArchiveSnapshot
import dev.biliglass.data.storage.PreferencesStore
import dev.biliglass.data.storage.toStableKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class SettingsArchiveTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { stream ->
            entries.forEach { (name, bytes) ->
                stream.putNextEntry(ZipEntry(name))
                stream.write(bytes)
                stream.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun storedZipAllowingDuplicates(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        entries.forEach { (name, bytes) ->
            offsets += out.size()
            val nameBytes = name.encodeToByteArray()
            val crc = CRC32().apply { update(bytes) }.value
            out.writeLe32(0x04034b50)
            out.writeLe16(20)
            out.writeLe16(0)
            out.writeLe16(0)
            out.writeLe16(0)
            out.writeLe16(0)
            out.writeLe32(crc.toInt())
            out.writeLe32(bytes.size)
            out.writeLe32(bytes.size)
            out.writeLe16(nameBytes.size)
            out.writeLe16(0)
            out.write(nameBytes)
            out.write(bytes)
        }
        val centralOffset = out.size()
        entries.forEachIndexed { index, (name, bytes) ->
            val nameBytes = name.encodeToByteArray()
            val crc = CRC32().apply { update(bytes) }.value
            central.writeLe32(0x02014b50)
            central.writeLe16(20)
            central.writeLe16(20)
            central.writeLe16(0)
            central.writeLe16(0)
            central.writeLe16(0)
            central.writeLe16(0)
            central.writeLe32(crc.toInt())
            central.writeLe32(bytes.size)
            central.writeLe32(bytes.size)
            central.writeLe16(nameBytes.size)
            central.writeLe16(0)
            central.writeLe16(0)
            central.writeLe16(0)
            central.writeLe16(0)
            central.writeLe32(0)
            central.writeLe32(offsets[index])
            central.write(nameBytes)
        }
        val centralBytes = central.toByteArray()
        out.write(centralBytes)
        out.writeLe32(0x06054b50)
        out.writeLe16(0)
        out.writeLe16(0)
        out.writeLe16(entries.size)
        out.writeLe16(entries.size)
        out.writeLe32(centralBytes.size)
        out.writeLe32(centralOffset)
        out.writeLe16(0)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeLe16(value: Int) {
        write(value and 0xff)
        write((value ushr 8) and 0xff)
    }

    private fun ByteArrayOutputStream.writeLe32(value: Int) {
        write(value and 0xff)
        write((value ushr 8) and 0xff)
        write((value ushr 16) and 0xff)
        write((value ushr 24) and 0xff)
    }

    @Test
    fun exportInspectPreservesWhitelistMetadataFontAndRedactsAccount() {
        val archive = SettingsArchive(clock = { 1_700_000_000_000L })
        val snapshot = PreferencesArchiveSnapshot(
            values = mapOf(
                PreferenceKeys.THEME_MODE to "dark",
                PreferenceKeys.PLAYBACK_QUALITY to "1080p",
                PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS to "[\"广告\"]",
                "unknown.not.exported" to "drop-me",
            ),
            localData = LocalDataSettings(
                blacklistMids = listOf(11L, 22L),
                searchHistory = listOf("kotlin"),
                localComments = listOf("本地评论"),
            ),
            customFontFamily = "custom.ttf",
        )
        val bytes = archive.export(
            snapshot = snapshot,
            appVersion = "0.1.0",
            accountMetadata = ArchiveAccountMetadata(mainAccountPresent = true),
            fontName = "custom.ttf",
            fontBytes = byteArrayOf(1, 2, 3, 4),
        )
        val inspected = archive.inspect(bytes)
        assertTrue(inspected is ArchiveInspectResult.Success)
        val data = (inspected as ArchiveInspectResult.Success).archive
        assertEquals(SETTINGS_ARCHIVE_SCHEMA, data.meta.schema)
        assertEquals(SETTINGS_ARCHIVE_VERSION, data.meta.version)
        assertEquals(1_700_000_000_000L, data.meta.time)
        assertTrue(data.meta.includesFont)
        assertTrue(data.meta.redacted)
        assertEquals("dark", data.snapshot.values[PreferenceKeys.THEME_MODE])
        assertEquals("1080p", data.snapshot.values[PreferenceKeys.PLAYBACK_QUALITY])
        assertFalse(data.snapshot.values.containsKey("unknown.not.exported"))
        assertEquals(listOf(11L, 22L), data.snapshot.localData.blacklistMids)
        assertEquals(listOf("kotlin"), data.snapshot.localData.searchHistory)
        assertEquals(listOf("本地评论"), data.snapshot.localData.localComments)
        assertEquals("custom.ttf", data.fontName)
        assertTrue(data.fontBytes!!.contentEquals(byteArrayOf(1, 2, 3, 4)))
        assertTrue(data.accountMetadata!!.redacted)
        assertTrue(data.toString().contains("ArchiveAccountMetadata"))

        val encoded = String(bytes, Charsets.ISO_8859_1)
        assertFalse(encoded.contains("SESSDATA="))
        assertFalse(encoded.contains("bili_jct="))
        assertFalse(encoded.contains("access_key="))
        assertTrue(archive.preview(data, snapshot.copy(values = snapshot.values + (PreferenceKeys.THEME_MODE to "light")))
            .conflicts.any { it.key == PreferenceKeys.THEME_MODE })
    }

    @Test
    fun zipSlipAbsolutePathDuplicateAndCorruptArchivesAreRejected() {
        val archive = SettingsArchive(clock = { 1L })
        val meta = """{"type":"$SETTINGS_ARCHIVE_TYPE","schema":1,"version":1,"time":123,"redacted":true}""".encodeToByteArray()
        val settings = """{"values":{"theme.mode.v1":"dark"}}""".encodeToByteArray()
        val traversal = archive.inspect(zip(listOf("meta.json" to meta, "settings.json" to settings, "../evil.txt" to byteArrayOf(1))))
        assertTrue(traversal is ArchiveInspectResult.Rejected)
        val absolute = archive.inspect(zip(listOf("meta.json" to meta, "settings.json" to settings, "/etc/passwd" to byteArrayOf(1))))
        assertTrue(absolute is ArchiveInspectResult.Rejected)
        val duplicate = archive.inspect(
            storedZipAllowingDuplicates(listOf("meta.json" to meta, "meta.json" to meta, "settings.json" to settings)),
        )
        assertTrue(duplicate is ArchiveInspectResult.Rejected)
        val unknown = archive.inspect(zip(listOf("meta.json" to meta, "settings.json" to settings, "extra.bin" to byteArrayOf(1))))
        assertTrue(unknown is ArchiveInspectResult.Rejected)
        val corrupted = archive.inspect(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00))
        assertTrue(corrupted is ArchiveInspectResult.Rejected)
        val missingMeta = archive.inspect(zip(listOf("settings.json" to settings)))
        assertTrue(missingMeta is ArchiveInspectResult.Rejected)
    }

    @Test
    fun exportedPreferenceSnapshotRoundTripsEveryKnownKeyIncludingHiddenTabs(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("roundtrip")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
        store.applyArchiveSnapshot(
            "user:7",
            mapOf(
                PreferenceKeys.NAV_HIDDEN_ROOT_TABS to "mine",
                PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS to "[\"广告\"]",
                PreferenceKeys.THEME_MODE to "dark",
            ),
        )
        val snapshot = store.exportArchiveSnapshot("user:7")
        val archive = SettingsArchive(clock = { 1_800_000_000_000L })
        val inspected = archive.inspect(archive.export(snapshot))
        assertTrue(inspected is ArchiveInspectResult.Success)
        val data = (inspected as ArchiveInspectResult.Success).archive
        assertEquals("mine", data.snapshot.values[PreferenceKeys.NAV_HIDDEN_ROOT_TABS])
        assertEquals("[\"广告\"]", data.snapshot.values[PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS])
        val imported = archive.import(
            preferencesStore = store,
            owner = "user:8",
            archive = data,
            defaultChoice = ArchiveConflictChoice.Overwrite,
        )
        assertTrue(imported is ArchiveImportResult.Success)
        assertTrue("mine" in store.deviceSettingsNow().hiddenRootTabs)
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test
    fun expandedSizeLimitsAndUnsupportedSchemaAreRejected() {
        val meta = """{"type":"$SETTINGS_ARCHIVE_TYPE","schema":1,"version":1,"time":123,"redacted":true}""".encodeToByteArray()
        val largeSingle = SettingsArchive(maxSingleFileBytes = 16, maxTotalBytes = 1024, clock = { 1L })
        val oversized = zip(listOf("meta.json" to meta, "settings.json" to ByteArray(100) { 'a'.code.toByte() }))
        assertTrue(largeSingle.inspect(oversized) is ArchiveInspectResult.Rejected)

        val smallTotal = SettingsArchive(maxSingleFileBytes = 100, maxTotalBytes = 120, clock = { 1L })
        val tooMuchTotal = zip(
            listOf(
                "meta.json" to meta,
                "settings.json" to ByteArray(70) { 'a'.code.toByte() },
                "local-data.json" to ByteArray(70) { 'b'.code.toByte() },
            ),
        )
        assertTrue(smallTotal.inspect(tooMuchTotal) is ArchiveInspectResult.Rejected)

        val unsupported = """{"type":"$SETTINGS_ARCHIVE_TYPE","schema":99,"version":1,"time":123}""".encodeToByteArray()
        val rejected = SettingsArchive(clock = { 1L }).inspect(zip(listOf("meta.json" to unsupported, "settings.json" to "{}".encodeToByteArray())))
        assertTrue(rejected is ArchiveInspectResult.Rejected)
    }

    @Test
    fun tamperedArchiveContentIsRejectedByHash() {
        val archive = SettingsArchive(clock = { 1_700_000_000_000L })
        val snapshot = PreferencesArchiveSnapshot(
            values = mapOf(PreferenceKeys.THEME_MODE to "dark"),
        )
        val exported = archive.export(snapshot)
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(exported.inputStream()).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break
                entries[entry.name] = stream.readBytes()
            }
        }
        val settingsKey = entries.keys.first { it == "settings.json" }
        val tampered = String(entries.getValue(settingsKey)).replace("dark", "light")
        entries[settingsKey] = tampered.encodeToByteArray()
        val tamperedZip = zip(entries.map { it.key to it.value })
        val inspected = archive.inspect(tamperedZip)
        assertTrue(inspected is ArchiveInspectResult.Rejected)
        assertTrue((inspected as ArchiveInspectResult.Rejected).message.contains("哈希"))

        val strippedMeta = entries["meta.json"]!!.decodeToString()
            .replace(Regex("\"contentHash\":\"[0-9a-f]+\""), "\"contentHash\":\"\"")
        val stripped = zip(entries.map { (key, value) ->
            key to if (key == "meta.json") strippedMeta.encodeToByteArray() else value
        })
        val missingHash = archive.inspect(stripped)
        assertTrue(missingHash is ArchiveInspectResult.Rejected)
        assertTrue((missingHash as ArchiveInspectResult.Rejected).message.contains("哈希"))
    }

    @Test
    fun importResolvesConflictsAndRollsBackWhenFontCommitFails(): Unit = runBlocking {
        val directory = temporaryFolder.newFolder("import")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferencesStore.createForFiles(
            File(directory, "device.preferences_pb"),
            File(directory, "accounts.preferences_pb"),
            scope,
        )
        store.applyArchiveSnapshot(
            "user:1",
            mapOf(
                PreferenceKeys.THEME_MODE to "light",
                PreferenceKeys.NETWORK_RETRY_COUNT to "2",
            ),
        )
        val local = store.exportArchiveSnapshot("user:1")
        val archiveData = SettingsArchiveData(
            meta = ArchiveMeta(time = 99L, appVersion = "test"),
            snapshot = local.copy(
                values = local.values + mapOf(
                    PreferenceKeys.THEME_MODE to "dark",
                    PreferenceKeys.NETWORK_RETRY_COUNT to "4",
                ),
                localData = LocalDataSettings(blacklistMids = listOf(7L), searchHistory = listOf("imported")),
            ),
        )
        val archive = SettingsArchive()
        val preview = archive.preview(archiveData, local)
        assertTrue(preview.conflicts.any { it.key == PreferenceKeys.THEME_MODE })
        val keepLocal = archive.import(
            preferencesStore = store,
            owner = "user:1",
            archive = archiveData,
            defaultChoice = ArchiveConflictChoice.KeepLocal,
        )
        assertTrue(keepLocal is ArchiveImportResult.Success)
        assertEquals("light", store.deviceSettingsNow().themeMode.toStableKey())
        assertEquals(2, store.deviceSettingsNow().networkRetryCount)
        assertTrue(store.localDataNow().blacklistMids.isEmpty())

        val overwrite = archive.import(
            preferencesStore = store,
            owner = "user:1",
            archive = archiveData,
            choices = mapOf(
                PreferenceKeys.THEME_MODE to ArchiveConflictChoice.Overwrite,
                PreferenceKeys.NETWORK_RETRY_COUNT to ArchiveConflictChoice.Overwrite,
                "__local_data__" to ArchiveConflictChoice.Overwrite,
            ),
        )
        assertTrue(overwrite is ArchiveImportResult.Success)
        assertEquals("dark", store.deviceSettingsNow().themeMode.toStableKey())
        assertEquals(4, store.deviceSettingsNow().networkRetryCount)
        assertEquals(listOf(7L), store.localDataNow().blacklistMids)

        val fontArchive = archiveData.copy(fontName = "font.ttf", fontBytes = byteArrayOf(1, 2, 3))
        val failed = archive.import(
            preferencesStore = store,
            owner = "user:1",
            archive = fontArchive,
            choices = mapOf(PreferenceKeys.THEME_MODE to ArchiveConflictChoice.Overwrite),
            commitFont = { _, _ -> throw IOException("simulated font failure") },
        )
        assertTrue(failed is ArchiveImportResult.Failed)
        assertTrue((failed as ArchiveImportResult.Failed).rolledBack)
        assertEquals("dark", store.deviceSettingsNow().themeMode.toStableKey())
        assertEquals(4, store.deviceSettingsNow().networkRetryCount)

        val invalid = archiveData.copy(snapshot = archiveData.snapshot.copy(values = archiveData.snapshot.values + (PreferenceKeys.THEME_MODE to "not-a-mode")))
        val rejected = archive.import(
            preferencesStore = store,
            owner = "user:1",
            archive = invalid,
            choices = mapOf(PreferenceKeys.THEME_MODE to ArchiveConflictChoice.Overwrite),
        )
        assertTrue(rejected is ArchiveImportResult.Rejected)
        assertEquals("dark", store.deviceSettingsNow().themeMode.toStableKey())
        scope.coroutineContext[Job]?.cancelAndJoin()
    }
}
