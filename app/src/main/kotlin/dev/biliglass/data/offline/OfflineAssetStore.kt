package dev.biliglass.data.offline

import dev.biliglass.data.download.DownloadTrackKind
import java.io.File

/** Reads optional cover, danmaku and playinfo assets without ever escaping the media root. */
class OfflineAssetStore(
    private val manifestStore: DownloadManifestStore,
) {
    fun coverFile(manifest: OfflineManifest): File? =
        manifest.coverRelativePath?.let { resolveAsset(manifest, it, verifyIntegrity = false) }

    fun danmakuFile(manifest: OfflineManifest): File? =
        manifest.danmakuRelativePath?.let { resolveAsset(manifest, it, verifyIntegrity = false) }

    fun playInfoFile(manifest: OfflineManifest): File? =
        manifest.playInfoRelativePath?.let { resolveAsset(manifest, it, verifyIntegrity = false) }

    fun subtitleFiles(manifest: OfflineManifest): List<File> =
        manifest.subtitleRelativePaths.mapNotNull { resolveAsset(manifest, it, verifyIntegrity = false) }

    fun readDanmakuBytes(manifest: OfflineManifest): ByteArray? =
        danmakuFile(manifest)?.let { runCatching { it.readBytes() }.getOrNull() }

    fun readPlayInfoJson(manifest: OfflineManifest): String? =
        playInfoFile(manifest)?.let { runCatching { it.readText() }.getOrNull() }

    fun assetsFor(manifest: OfflineManifest, verifyIntegrity: Boolean = false): OfflinePlayableAssets =
        OfflinePlayableAssets(
            coverFile = manifest.coverRelativePath?.let { resolveAsset(manifest, it, verifyIntegrity) },
            danmakuFile = manifest.danmakuRelativePath?.let { resolveAsset(manifest, it, verifyIntegrity) },
            playInfoFile = manifest.playInfoRelativePath?.let { resolveAsset(manifest, it, verifyIntegrity) },
            subtitleFiles = manifest.subtitleRelativePaths.mapNotNull {
                resolveAsset(manifest, it, verifyIntegrity)
            },
        )

    private fun resolveAsset(
        manifest: OfflineManifest,
        relativePath: String,
        verifyIntegrity: Boolean,
    ): File? {
        val file = manifestStore.resolveMedia(relativePath)?.takeIf { it.isFile } ?: return null
        val length = runCatching { file.length() }.getOrNull() ?: return null
        if (length <= 0L) return null
        val track = manifest.tracks.firstOrNull { it.relativePath == relativePath }
        if (track != null) {
            if (track.bytes > 0L && length != track.bytes) return null
            val signature = LocalMediaValidator.detectSignature(file)
            if (track.kind == DownloadTrackKind.Cover.stableKey && LocalMediaValidator.isErrorDocument(signature)) {
                return null
            }
            if (track.kind == DownloadTrackKind.Danmaku.stableKey && LocalMediaValidator.isErrorDocument(signature)) {
                return null
            }
            if (track.kind != DownloadTrackKind.Subtitle.stableKey && LocalMediaValidator.isErrorDocument(signature)) {
                return null
            }
            if (!track.signature.isNullOrBlank() && track.signature != "unknown" && signature != track.signature) {
                return null
            }
            if (verifyIntegrity && track.sha256.isNotBlank()) {
                val actual = runCatching { file.sha256Hex() }.getOrNull() ?: return null
                if (!actual.equals(track.sha256, ignoreCase = true)) return null
            }
        }
        return file
    }
}
