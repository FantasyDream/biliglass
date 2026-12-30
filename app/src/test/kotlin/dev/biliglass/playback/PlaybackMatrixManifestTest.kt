package dev.biliglass.playback

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class PlaybackMatrixManifestTest {
    private val assetsRoot: File by lazy {
        listOf(File("src/fixture/assets"), File("app/src/fixture/assets"))
            .firstOrNull { it.isDirectory }
            ?: error("playback fixture assets not found")
    }

    private fun manifest(): JsonObject =
        Json.parseToJsonElement(File(assetsRoot, "playback/samples.json").readText()).jsonObject

    @Test
    fun manifestCoversRequiredFormatsCodecsAndFeatures() {
        val root = manifest()
        assertEquals(1, root["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals("2026-12-24.p01", root["matrixVersion"]!!.jsonPrimitive.content)
        val samples = root["samples"]!! as JsonArray
        assertEquals(14, samples.size)

        val kinds = samples.map { it.jsonObject["kind"]!!.jsonPrimitive.content }.toSet()
        assertTrue(kinds.containsAll(setOf("progressive", "dash", "hls", "flv", "offline_dual", "expired")))
        val codecs = samples.mapNotNull { it.jsonObject["videoCodec"]?.jsonPrimitive?.content }.toSet()
        assertTrue(codecs.containsAll(setOf("h264", "hevc", "av1")))
        val features = samples.flatMap { item ->
            (item.jsonObject["features"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
        }.toSet()
        assertTrue(features.containsAll(setOf("hdr10", "mid_seek", "offline", "separate_audio_video", "two_audio_tracks")))
        assertEquals(14, samples.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet().size)

        val hdr = samples.first { it.jsonObject["id"]!!.jsonPrimitive.content == "hdr10_hevc" }.jsonObject
        assertEquals("hdr10", hdr["hdr"]!!.jsonPrimitive.content)
        val long = samples.first { it.jsonObject["id"]!!.jsonPrimitive.content == "mid_seek_1080p60_60s" }.jsonObject
        assertEquals(60_000, long["durationMs"]!!.jsonPrimitive.int)
        assertEquals(1920, long["width"]!!.jsonPrimitive.int)
        assertEquals(1080, long["height"]!!.jsonPrimitive.int)
        assertEquals(60, long["fps"]!!.jsonPrimitive.int)
        val expired = samples.first { it.jsonObject["id"]!!.jsonPrimitive.content == "expired_url" }.jsonObject
        assertEquals(403, expired["expectedHttpStatus"]!!.jsonPrimitive.int)
        assertTrue(expired["uri"]!!.jsonPrimitive.content.contains("{testPort}"))
    }

    @Test
    fun everyRegisteredAssetExistsWithMatchingSizeAndSha256() {
        val root = manifest()
        val assets = root["assets"]!! as JsonArray
        assertEquals(24, assets.size)
        for (entry in assets) {
            val asset = entry.jsonObject
            val path = asset["path"]!!.jsonPrimitive.content
            val file = File(assetsRoot, path)
            assertTrue("missing asset $path", file.isFile)
            assertEquals("size mismatch $path", asset["bytes"]!!.jsonPrimitive.long, file.length())
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                .joinToString("") { "%02x".format(it) }
            assertEquals("sha mismatch $path", asset["sha256"]!!.jsonPrimitive.content, digest)
        }
        assertTrue(assets.isNotEmpty())
    }

    @Test
    fun sampleAssetReferencesAreRegistered() {
        val root = manifest()
        val registered = (root["assets"]!! as JsonArray)
            .map { it.jsonObject["path"]!!.jsonPrimitive.content }
            .toSet()
        for (item in root["samples"]!! as JsonArray) {
            val sample = item.jsonObject
            val direct = (sample["assets"] as? JsonArray)?.map { it.jsonObject["path"]!!.jsonPrimitive.content }.orEmpty()
            val video = sample["videoAsset"]?.jsonObject?.get("path")?.jsonPrimitive?.content
            val audio = sample["audioAsset"]?.jsonObject?.get("path")?.jsonPrimitive?.content
            val paths = direct + listOfNotNull(video, audio)
            assertTrue("sample ${sample["id"]} has no asset", paths.isNotEmpty() || sample["kind"]!!.jsonPrimitive.content == "expired")
            paths.forEach { assertTrue("unregistered asset $it", it in registered) }
            if (sample["kind"]!!.jsonPrimitive.content != "expired") {
                assertTrue(sample["uri"]!!.jsonPrimitive.content.startsWith("asset:///") || sample["kind"]!!.jsonPrimitive.content == "offline_dual")
            }
        }
    }
}
