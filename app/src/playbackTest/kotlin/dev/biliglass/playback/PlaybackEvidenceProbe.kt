package dev.biliglass.playback

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.os.Build
import android.view.Display
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Device-only fixture checks shared with the self-instrumenting benchmark. */
object PlaybackEvidenceProbe {
    data class Result(val report: JSONObject, val passed: Boolean)

    fun run(context: Context): Result {
        val assets = context.assets
        val manifest = assets.open("playback/samples.json").bufferedReader().use { JSONObject(it.readText()) }
        val failures = JSONArray()
        val loads = JSONObject()
        val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
        val support = JSONObject()
        for (mime in listOf("video/avc", "video/hevc", "video/av01", "audio/mp4a-latm")) {
            support.put(mime, JSONArray(decoders.filter { mime in it.supportedTypes }.map { it.name }))
        }
        val entries = manifest.getJSONArray("assets")
        val samples = manifest.getJSONArray("samples")
        if (manifest.getInt("schemaVersion") != 1 || manifest.getString("matrixVersion") != "2026-12-24.p01" ||
            entries.length() != 24 || samples.length() != 14
        ) failures.put("Unexpected fixture matrix")

        val verified = mutableSetOf<String>()
        val buffer = ByteArray(64 * 1024)
        for (index in 0 until entries.length()) {
            val entry = entries.getJSONObject(index)
            val path = entry.getString("path")
            runCatching {
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                assets.open(path).use { stream ->
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        bytes += count
                    }
                }
                check(bytes == entry.getLong("bytes")) { "size mismatch" }
                check(digest.digest().joinToString("") { "%02x".format(it) } == entry.getString("sha256")) {
                    "hash mismatch"
                }
                verified.add(path)
            }.onFailure { failures.put("$path: ${it.message}") }
        }
        for (index in 0 until samples.length()) {
            val sample = samples.getJSONObject(index)
            val id = sample.getString("id")
            runCatching {
                val kind = sample.getString("kind")
                val paths = when (kind) {
                    "expired" -> {
                        // Network expiry belongs to the HTTP fixture server, not MediaExtractor.
                        check(sample.getInt("expectedHttpStatus") == 403)
                        loads.put(id, "HTTP fixture metadata only")
                        return@runCatching
                    }
                    "offline_dual" -> listOf("videoAsset", "audioAsset").map { sample.getJSONObject(it).getString("path") }
                    else -> listOf(sample.getString("uri").removePrefix("asset:///"))
                }
                val tracks = JSONArray()
                for (path in paths) {
                    check(path in verified) { "unverified asset $path" }
                    when (kind) {
                        "dash", "hls" -> {
                            val text = assets.open(path).bufferedReader().use { it.readText() }
                            check(if (kind == "dash") "<MPD" in text else text.startsWith("#EXTM3U"))
                            tracks.put("manifest")
                        }
                        "flv" -> {
                            check(assets.open(path).use { it.read() == 70 && it.read() == 76 && it.read() == 86 })
                            tracks.put("FLV header")
                        }
                        else -> {
                            val extractor = MediaExtractor()
                            try {
                                assets.openFd(path).use { extractor.setDataSource(it) }
                                check(extractor.trackCount > 0) { "no tracks" }
                                for (track in 0 until extractor.trackCount) {
                                    tracks.put(extractor.getTrackFormat(track).getString("mime"))
                                }
                            } finally {
                                extractor.release()
                            }
                        }
                    }
                }
                loads.put(id, tracks)
            }.onFailure { failures.put("$id: ${it.message}") }
        }
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val report = JSONObject()
            .put("matrixVersion", manifest.getString("matrixVersion"))
            .put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("refreshRate", display?.refreshRate)
            .put("decoders", support)
            .put("verifiedAssets", verified.size)
            .put("samples", loads)
            .put("failures", failures)
        File(context.filesDir, "playback-evidence.json").writeText(report.toString(2))
        return Result(report, failures.length() == 0)
    }
}
