package dev.biliglass.feature.video

import dev.biliglass.data.cast.CastResourceProtocol
import dev.biliglass.data.download.DownloadEnqueueResult
import dev.biliglass.data.download.DownloadTaskState
import dev.biliglass.data.download.OfflineDownloadRequestFactory
import dev.biliglass.data.offline.OfflineManifest
import dev.biliglass.data.playback.PlaybackPreferences
import dev.biliglass.data.playback.PlaybackSettingsReconciler
import dev.biliglass.data.playback.PlaybackSourceMapper
import dev.biliglass.data.storage.CodecPreference
import dev.biliglass.data.storage.DanmakuSettings as DeviceDanmakuSettings
import dev.biliglass.data.storage.PlaybackQuality
import dev.biliglass.data.storage.PlaybackSettings
import dev.biliglass.data.video.PgcEpisode
import dev.biliglass.data.video.PgcExtras
import dev.biliglass.playback.MediaCodec
import dev.biliglass.playback.MediaSourceKind
import dev.biliglass.playback.MediaTimeBase
import dev.biliglass.playback.MediaTrack
import dev.biliglass.playback.Playable
import dev.biliglass.playback.TrackKind
import dev.biliglass.data.danmaku.DanmakuSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackIntegrationTest {
    @Test
    fun pgcDetailSynthesizesPagesAndSelectsPlaybackTarget() {
        val extras = PgcExtras(
            seasonId = 88L,
            title = "示例番剧",
            episodes = listOf(
                PgcEpisode(
                    epId = 1001L,
                    aid = 11L,
                    cid = 2001L,
                    title = "1",
                    longTitle = "第一集",
                    durationMs = 120_000L,
                    badge = "会员",
                ),
                PgcEpisode(
                    epId = 1002L,
                    aid = 12L,
                    cid = 2002L,
                    title = "2",
                    longTitle = "第二集",
                    durationMs = 90_000L,
                ),
            ),
            ratingScore = 9.5f,
            reviewCount = 1234L,
            followCount = 5678L,
        )
        val build = PgcDetailSupport.build(
            extras = extras,
            fallbackBvid = null,
            fallbackAid = null,
            fallbackCid = null,
            requestedPage = 2,
            requestedEpId = null,
            requestedSeasonId = 88L,
        )
        assertNotNull(build)
        val result = build!!
        assertEquals(1, result.selectedIndex)
        assertEquals("示例番剧", result.detail.title)
        assertEquals(12L, result.detail.aid)
        assertEquals(2002L, result.detail.cid)
        assertEquals(0L, result.detail.owner.mid)
        assertEquals(2, result.detail.pages.size)
        assertEquals("第一集", result.detail.pages[0].part)
        assertEquals(120L, result.detail.pages[0].durationSeconds)
        assertEquals(1002L, result.target?.epId)
        assertEquals(88L, result.target?.seasonId)
        assertEquals(2002L, result.target?.cid)
        assertEquals("pgc:88:1002", result.target?.contentKey)

        val byEp = PgcDetailSupport.build(
            extras = extras,
            fallbackBvid = "BV1xx",
            fallbackAid = null,
            fallbackCid = null,
            requestedPage = 1,
            requestedEpId = 1002L,
            requestedSeasonId = 88L,
        )!!
        assertEquals(1, byEp.selectedIndex)
        assertEquals("pgc:88:1002", byEp.target?.contentKey)
        assertTrue(PgcDetailSupport.isPgcMode(epId = 1001L, seasonId = null))
        assertTrue(PgcDetailSupport.isPgcMode(epId = null, seasonId = 88L))
        assertFalse(PgcDetailSupport.isPgcMode(epId = null, seasonId = null))
    }

    @Test
    fun pgcDetailFallsBackToInitialCidWhenEpisodeListIsEmpty() {
        val extras = PgcExtras(seasonId = 7L, title = "空分集", episodes = emptyList(), safeEmptyReason = "暂无可播放分集")
        val build = PgcDetailSupport.build(
            extras = extras,
            fallbackBvid = null,
            fallbackAid = 33L,
            fallbackCid = 444L,
            requestedPage = 1,
            requestedEpId = 555L,
            requestedSeasonId = 7L,
        )!!
        assertEquals(1, build.detail.pages.size)
        assertEquals(444L, build.detail.pages.single().cid)
        assertEquals(555L, build.target?.epId)
        assertEquals(444L, build.target?.cid)
        assertEquals("pgc:7:555", build.target?.contentKey)

        val target = PgcDetailSupport.targetForPage(
            extras = extras,
            pageIndex = 0,
            requestedEpId = 555L,
            requestedSeasonId = 7L,
            fallbackCid = 444L,
        )
        assertEquals("pgc:7:555", target?.contentKey)
        assertNull(
            PgcDetailSupport.build(
                extras = extras,
                fallbackBvid = null,
                fallbackAid = null,
                fallbackCid = null,
                requestedPage = 1,
                requestedEpId = 555L,
                requestedSeasonId = 7L,
            ),
        )
    }

    @Test
    fun offlineManifestProducesMinimalDetailWithoutNetworkFields() {
        val manifest = OfflineManifest(
            taskId = "dl-task-1",
            owner = "user:1",
            contentKind = "video",
            contentId = "BV1offline",
            cid = 4001L,
            page = 3,
            title = "离线标题",
            partTitle = "第三集",
            durationMs = 125_000L,
            createdAt = 1L,
            completedAt = 2L,
            tracks = emptyList(),
        )
        val detail = OfflineDetailSupport.buildDetail(manifest)
        assertEquals("BV1offline", detail.bvid)
        assertEquals(0L, detail.aid)
        assertEquals(4001L, detail.cid)
        assertEquals("离线标题", detail.title)
        assertEquals(1, detail.pages.size)
        assertEquals(3, detail.pages.single().page)
        assertEquals("第三集", detail.pages.single().part)
        assertEquals(125L, detail.durationSec)
        assertEquals("BV1offline", OfflineDetailSupport.contentKey(manifest))
        val fallbackManifest = manifest.copy(contentId = "", taskId = "dl-task-2")
        assertEquals("dl-task-2", OfflineDetailSupport.contentKey(fallbackManifest))
    }

    @Test
    fun castResourceOnlyAcceptsDirectProgressiveOrHlsSources() {
        val progressive = testPlayable(
            kind = MediaSourceKind.Progressive,
            url = "https://cdn.example/video.mp4",
            mimeType = "video/mp4",
            muxed = true,
        )
        val ready = PlayerCastResourceFactory.fromPlayable(progressive, "测试视频")
        assertTrue(ready is CastResourceBuild.Ready)
        val resource = (ready as CastResourceBuild.Ready).resource
        assertEquals("BV1test:123", resource.contentId)
        assertEquals("测试视频", resource.title)
        assertEquals("https://cdn.example/video.mp4", resource.uri)
        assertEquals("video/mp4", resource.mimeType)
        assertEquals(CastResourceProtocol.Progressive, resource.protocol)
        assertEquals(60_000L, resource.durationMs)
        assertEquals("https://www.bilibili.com/", resource.headers["Referer"])

        val hls = testPlayable(
            kind = MediaSourceKind.Hls,
            url = "https://cdn.example/master.m3u8",
            mimeType = "application/x-mpegURL",
            muxed = true,
        )
        val hlsReady = PlayerCastResourceFactory.fromPlayable(hls, "HLS") as CastResourceBuild.Ready
        assertEquals(CastResourceProtocol.Hls, hlsReady.resource.protocol)
        assertTrue(hlsReady.resource.mimeType!!.contains("mpegurl", ignoreCase = true))

        val dash = testPlayable(
            kind = MediaSourceKind.Dash,
            url = "https://cdn.example/video.mpd",
            mimeType = "application/dash+xml",
            muxed = true,
        )
        val dashResult = PlayerCastResourceFactory.fromPlayable(dash, "DASH")
        assertTrue(dashResult is CastResourceBuild.Unavailable)
        assertTrue((dashResult as CastResourceBuild.Unavailable).reason.contains("DASH"))

        val local = testPlayable(
            kind = MediaSourceKind.LocalFile,
            url = "file:///tmp/video.mp4",
            mimeType = "video/mp4",
            muxed = true,
        )
        assertTrue(PlayerCastResourceFactory.fromPlayable(local, "本地") is CastResourceBuild.Unavailable)
    }

    @Test
    fun downloadRequestFactoryBuildsOwnerScopedRequestAndRejectsUnsupportedSources() {
        val progressive = testPlayable(
            kind = MediaSourceKind.Progressive,
            url = "https://cdn.example/video.mp4",
            mimeType = "video/mp4",
            muxed = true,
        )
        val request = OfflineDownloadRequestFactory.fromPlayable(
            playable = progressive,
            owner = "user:1",
            title = "标题",
            partTitle = "P2",
            page = 2,
            coverUrl = null,
        )
        assertNotNull(request)
        assertEquals("user:1", request!!.owner)
        assertEquals("BV1test", request.contentId)
        assertEquals(123L, request.cid)
        assertEquals(2, request.page)
        assertEquals("标题", request.title)
        assertEquals("P2", request.partTitle)
        assertTrue(request.tracks.any { it.kind == "video" })
        assertNull(
            OfflineDownloadRequestFactory.fromPlayable(
                playable = progressive,
                owner = "",
                title = "标题",
            ),
        )
        val hls = testPlayable(
            kind = MediaSourceKind.Hls,
            url = "https://cdn.example/master.m3u8",
            mimeType = "application/vnd.apple.mpegurl",
            muxed = true,
        )
        assertNull(OfflineDownloadRequestFactory.fromPlayable(hls, owner = "user:1", title = "HLS"))
        assertEquals(
            "该视频已在本地缓存中",
            PlayerDownloadSupport.messageFor(
                DownloadEnqueueResult.Existing("dl-1", DownloadTaskState.Completed),
            ),
        )
        assertEquals(
            "该视频已在缓存队列中",
            PlayerDownloadSupport.messageFor(
                DownloadEnqueueResult.Existing("dl-1", DownloadTaskState.Queued),
            ),
        )
        assertEquals(
            "当前账号与下载账号不一致",
            PlayerDownloadSupport.messageFor(DownloadEnqueueResult.Rejected("当前账号与下载账号不一致")),
        )
    }

    @Test
    fun settingsReconcilerMapsSourcesWhilePreservingPlayerTemporaryChoices() {
        val sourcePlayback = PlaybackSettings(
            quality = PlaybackQuality.Q720p,
            codec = CodecPreference.Hevc,
            preferDash = false,
            autoPlayNext = false,
            rememberProgress = false,
            speed = 1.5f,
            longPressSpeed = 2.5f,
            gestureSeek = false,
            autoFullscreen = true,
            backgroundPlay = false,
            autoPiP = true,
            sleepTimerMinutes = 30,
        )
        val deviceDanmaku = DeviceDanmakuSettings(
            enabled = false,
            opacity = 0.6f,
            fontScale = 1.5f,
            speedSeconds = 14f,
            showArea = 0.8f,
            merge = true,
            showVip = false,
        )
        val source = PlaybackSourceMapper.snapshot(sourcePlayback, deviceDanmaku)
        val first = PlaybackSettingsReconciler.reconcilePlayback(PlaybackPreferences(), source, null)
        assertEquals("720p", first.quality)
        assertEquals("hevc", first.codec)
        assertFalse(first.preferDash)
        assertFalse(first.autoPlayNext)
        assertFalse(first.rememberProgress)
        assertEquals(1.5f, first.speed)
        assertEquals(2.5f, first.longPressSpeed)
        assertFalse(first.gestureSeek)
        assertTrue(first.autoFullscreen)
        assertFalse(first.backgroundPlayback)
        assertTrue(first.autoPictureInPicture)
        assertEquals(30, first.sleepTimerMinutes ?: -1)

        val playerChoice = first.copy(
            quality = "480p",
            speed = 1.25f,
            autoPictureInPicture = false,
            longPressSpeed = 3.5f,
        )
        val unchanged = PlaybackSettingsReconciler.reconcilePlayback(playerChoice, source, source)
        assertEquals(playerChoice, unchanged)

        val changedSource = PlaybackSourceMapper.snapshot(
            sourcePlayback.copy(
                quality = PlaybackQuality.Q1080p,
                speed = 2f,
                longPressSpeed = 4f,
            ),
            deviceDanmaku,
        )
        val updated = PlaybackSettingsReconciler.reconcilePlayback(playerChoice, changedSource, source)
        assertEquals("1080p", updated.quality)
        assertEquals(2f, updated.speed)
        assertEquals(4f, updated.longPressSpeed)
        assertFalse(updated.autoPictureInPicture)

        val danmakuFirst = PlaybackSettingsReconciler.reconcileDanmaku(
            current = DanmakuSettings(),
            source = source,
            previous = null,
        )
        assertFalse(danmakuFirst.enabled)
        assertEquals(0.6f, danmakuFirst.portrait.opacity, 0.001f)
        assertEquals(24f, danmakuFirst.portrait.fontSizeSp, 0.001f)
        assertEquals(30f, danmakuFirst.fullscreen.fontSizeSp, 0.001f)
        assertEquals(0.8f, danmakuFirst.portrait.bottomFraction, 0.001f)
        assertTrue(danmakuFirst.portrait.mergeDuplicates)
        assertFalse(danmakuFirst.portrait.colorDanmaku)

        val customDanmaku = danmakuFirst.copy(
            enabled = true,
            portrait = danmakuFirst.portrait.copy(fontSizeSp = 30f),
        )
        val preserved = PlaybackSettingsReconciler.reconcileDanmaku(customDanmaku, source, source)
        assertEquals(customDanmaku, preserved)
        val changedDanmakuSource = source.copy(danmakuOpacity = 0.4f)
        val changedDanmaku = PlaybackSettingsReconciler.reconcileDanmaku(
            customDanmaku,
            changedDanmakuSource,
            source,
        )
        assertEquals(0.4f, changedDanmaku.portrait.opacity, 0.001f)
        assertEquals(30f, changedDanmaku.portrait.fontSizeSp, 0.001f)
    }

    @Test
    fun commentActionPolicyHandlesOptimisticReactionsAndAuthorGates() {
        val initial = CommentReaction()
        val liked = CommentActionPolicy.toggleLike(initial, likeCount = 5L, target = true)
        assertEquals(CommentReaction(liked = true, disliked = false), liked.reaction)
        assertEquals(6L, liked.likeCount)
        assertEquals(6L, CommentActionPolicy.toggleLike(liked.reaction, 6L, target = true).likeCount)

        val disliked = CommentActionPolicy.toggleDislike(liked.reaction, liked.likeCount, target = true)
        assertFalse(disliked.reaction.liked)
        assertTrue(disliked.reaction.disliked)
        assertEquals(5L, disliked.likeCount)
        assertEquals(0L, CommentActionPolicy.toggleLike(initial, 0L, target = false).likeCount)

        assertTrue(CommentActionPolicy.canDelete(replyMid = 7L, contentOwnerMid = 9L, accountId = 7L))
        assertTrue(CommentActionPolicy.canDelete(replyMid = 7L, contentOwnerMid = 9L, accountId = 9L))
        assertFalse(CommentActionPolicy.canDelete(replyMid = 7L, contentOwnerMid = 9L, accountId = 8L))
        assertFalse(CommentActionPolicy.canDelete(replyMid = 7L, contentOwnerMid = 9L, accountId = null))
        assertTrue(CommentActionPolicy.canPin(contentOwnerMid = 9L, accountId = 9L))
        assertFalse(CommentActionPolicy.canPin(contentOwnerMid = 9L, accountId = 8L))
        assertFalse(CommentActionPolicy.canPin(contentOwnerMid = 0L, accountId = 0L))
    }

    private fun testPlayable(
        kind: MediaSourceKind,
        url: String,
        mimeType: String,
        muxed: Boolean,
    ): Playable {
        val video = MediaTrack(
            kind = TrackKind.Video,
            sourceKind = kind,
            codec = MediaCodec.Avc,
            mimeType = mimeType,
            urls = listOf(url),
            qualityId = 80,
            muxedAudio = muxed,
        )
        return Playable(
            contentId = "BV1test",
            cid = 123L,
            sourceKind = kind,
            tracks = listOf(video),
            headers = mapOf("Referer" to "https://www.bilibili.com/"),
            expiresAtMillis = 123_456L,
            timeBase = MediaTimeBase(durationMs = 60_000L),
        )
    }
}
