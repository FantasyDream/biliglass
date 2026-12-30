package dev.biliglass.data.video

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoContentRepositoryTest {
    private val repository = VideoContentRepository(
        ApiClient(
            HttpClients(
                router = SessionRouter(AccountStore()),
                environment = NetworkEnvironment(
                    apiBaseUrl = "https://api.bilibili.com/".toHttpUrl(),
                    appBaseUrl = "https://app.bilibili.com/".toHttpUrl(),
                    webBaseUrl = "https://www.bilibili.com/".toHttpUrl(),
                    credentialHostSuffixes = emptySet(),
                    credentialHosts = setOf("bilibili.com"),
                ),
                waiter = BackoffWaiter { },
            ),
        ),
    )

    private fun envelope(json: String): ApiEnvelope =
        ApiEnvelope(code = 0, message = "OK", data = Json.parseToJsonElement(json))

    @Test
    fun classifyRecognizesInteractivePgcClassroomAndMusic() {
        assertEquals(
            VideoContentKind.Interactive,
            repository.classifyVideo(Json.parseToJsonElement("""{"interaction":{"graph_version":9},"bvid":"BV1x"}""") as kotlinx.serialization.json.JsonObject).kind,
        )
        assertEquals(
            VideoContentKind.Pgc,
            repository.classifyVideo(Json.parseToJsonElement("""{"ep_id":1001,"season_id":88}""") as kotlinx.serialization.json.JsonObject).kind,
        )
        assertEquals(
            VideoContentKind.Classroom,
            repository.classifyVideo(Json.parseToJsonElement("""{"course_id":12,"aid":3}""") as kotlinx.serialization.json.JsonObject).kind,
        )
        assertEquals(
            VideoContentKind.AudioMusic,
            repository.classifyVideo(Json.parseToJsonElement("""{"music_id":"music-1"}""") as kotlinx.serialization.json.JsonObject).kind,
        )
    }

    @Test
    fun interactionEdgesParseChoicesAndRejectUnavailableNodes() {
        val info = repository.parseInteraction(
            envelope = envelope(
                """{"edge_id":5,"version":"v1","edges":{"questions":[{"id":1,"question":"选择分支","duration":5,"choices":[
                {"id":11,"cid":200,"aid":300,"option":"A","cover":"//i0.hdslb.com/a.jpg","is_default":1},
                {"id":12,"cid":201,"option":"隐藏","is_hidden":1}]}]}}""",
            ),
            graphVersion = 9L,
            edgeId = 4L,
        )
        assertEquals(5L, info.edgeId)
        assertEquals("v1", info.versionId)
        assertEquals(1, info.questions.size)
        assertEquals(5_000L, info.questions.single().durationMs)
        val choices = info.questions.single().choices
        assertEquals(2, choices.size)
        assertEquals("https://i0.hdslb.com/a.jpg", choices.first().cover)
        assertTrue(choices.first().isDefault)
        assertTrue(choices.last().isUnavailable)

        val coordinator = InteractionBranchCoordinator(graphVersion = 9L, versionId = "v1")
        val first = coordinator.select(choices.first())
        assertTrue(first is InteractionBranchCoordinator.BranchResult.Selected)
        assertTrue(coordinator.select(choices.last()) is InteractionBranchCoordinator.BranchResult.Rejected)
        val stale = coordinator.select(choices.first().copy(isUnavailable = false), responseVersion = "v2")
        assertTrue(stale is InteractionBranchCoordinator.BranchResult.Rejected)
        val second = coordinator.select(choices.first().copy(cid = 202))
        assertTrue(second is InteractionBranchCoordinator.BranchResult.Selected)
        assertEquals(1, (second as InteractionBranchCoordinator.BranchResult.Selected).historyDepth)
        val back = coordinator.back()
        assertTrue(back is InteractionBranchCoordinator.BranchResult.Selected)
        assertTrue(coordinator.canGoBack.not())
    }

    @Test
    fun classroomParserHandlesSectionsPaidFlagsAndSafeEmptyState() {
        val season = repository.parseClassroom(
            envelope = envelope(
                """{"result":{"season_id":44,"title":"课堂","sections":[{"episodes":[
                {"ep_id":101,"aid":10,"cid":20,"title":"第一课","long_title":"第一课长标题","duration":120,"pay":1,"bad":0}]}]}}""",
            ),
            requestedSeasonId = 44L,
        )
        assertEquals("课堂", season.title)
        assertEquals(1, season.episodes.size)
        val episode = season.episodes.single()
        assertEquals(101L, episode.epId)
        assertEquals(120_000L, episode.durationMs)
        assertTrue(episode.paid)
        assertNull(season.safeEmptyReason)

        val empty = repository.parseClassroom(envelope("""{"result":{}}"""), requestedSeasonId = 45L)
        assertTrue(empty.episodes.isEmpty())
        assertEquals("暂无可播放课堂分集", empty.safeEmptyReason)
    }

    @Test
    fun musicParserKeepsDurationUnitsAndSafeDegradation() {
        val music = repository.parseMusic(
            envelope = envelope(
                """{"music":{"music_title":"原声","music_author":"作者","music_cover":"//i0.hdslb.com/b.jpg","music_duration":180,"aid":7,"cid":8,
                "music_relation":{"music_relation":3},"music_comment":{"oid":9,"page_type":2},"music_publish":"2024-01-01"}}""",
            ),
            musicId = "m-1",
        )
        assertEquals("原声", music.title)
        assertEquals("作者", music.author)
        assertEquals("https://i0.hdslb.com/b.jpg", music.cover)
        assertEquals(180_000L, music.durationMs)
        assertEquals(9L, music.commentOid)
        assertEquals(2, music.commentPageType)
        assertEquals(3, music.relation)
        assertNull(music.safeEmptyReason)

        val empty = repository.parseMusic(envelope("""{}"""), musicId = "missing")
        assertEquals("音乐信息为空或接口不可用", empty.safeEmptyReason)
    }

    @Test
    fun musicParserReadsPiliPlusOriginArtistAndMvFields() {
        val music = repository.parseMusic(
            envelope(
                """{"music_title":"夜曲","origin_artist":"周杰伦","artists_list":[{"name":"周杰伦"},{"name":"方文山"}],
                "mv_cover":"//i0.hdslb.com/mv.jpg","mv_aid":55,"mv_bvid":"BV1mv","mv_cid":66,
                "music_comment":{"oid":9,"page_type":47},"music_relation":2}""",
            ),
            musicId = "m-2",
        )
        assertEquals("夜曲", music.title)
        assertEquals("周杰伦", music.author)
        assertEquals("https://i0.hdslb.com/mv.jpg", music.cover)
        assertEquals(55L, music.aid)
        assertEquals("BV1mv", music.bvid)
        assertEquals(66L, music.cid)
        assertEquals(9L, music.commentOid)
        assertEquals(47, music.commentPageType)
        assertEquals(2, music.relation)
        assertNull(music.safeEmptyReason)

        val artistOnly = repository.parseMusic(
            envelope("""{"music_title":"无原唱字段","artists_list":[{"name":"甲"},{"name":"乙"}]}"""),
            musicId = "m-3",
        )
        assertEquals("甲 / 乙", artistOnly.author)
    }

    @Test
    fun classroomParserAcceptsSingularSectionAndMillisDuration() {
        val season = repository.parseClassroom(
            envelope(
                """{"result":{"season_id":46,"title":"课堂2","section":[{"episodes":[
                {"ep_id":102,"aid":11,"cid":21,"title":"课时","duration":125000}]}]}}""",
            ),
            requestedSeasonId = 46L,
        )
        assertEquals(1, season.episodes.size)
        assertEquals(125_000L, season.episodes.single().durationMs)
    }
}
