package dev.biliglass.data.member

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.RetryPolicy
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.settings.BiliEndpoints
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MemberRepositoryTest {
    private lateinit var server: MockWebServer

    private fun ok(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setBody(body)

    private fun createRepo(accessKey: String? = "access-token"): MemberRepository {
        val store = AccountStore()
        val credentials = AccountCredentials(
            accountId = 1001,
            cookies = mapOf("SESSDATA" to "sess", "bili_jct" to "csrf-token"),
            accessKey = accessKey,
        )
        runBlocking { store.setRole(AccountRole.Main, credentials) }
        val clients = HttpClients(
            router = SessionRouter(store),
            environment = NetworkEnvironment(
                apiBaseUrl = server.url("/"),
                appBaseUrl = server.url("/"),
                webBaseUrl = server.url("/"),
                credentialHostSuffixes = emptySet(),
                credentialHosts = setOf("localhost"),
            ),
            retryPolicy = RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        val endpoints = BiliEndpoints.all(server.url("/").toString().trimEnd('/'))
        return MemberRepository(
            api = ApiClient(clients),
            httpClients = clients,
            endpoints = endpoints,
            wbi = WbiSigner(clients, navUrl = endpoints.api("/x/web-interface/nav")),
        )
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun cardLoadsProfileRelationAndStats() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok(
                """{"code":0,"data":{"follower":9001,"archive_count":12,"card":{
                  "mid":"42","name":"空间主人","face":"//i0.hdslb.com/face.jpg","sign":"简介",
                  "level_info":{"current_level":6},"Official":{"title":"认证"},
                  "vip":{"label":{"text":"年度大会员"}},"relation":{"is_follow":1,"is_followed":0,"status":6}
                }}}""",
            ),
        )
        server.enqueue(ok("""{"code":0,"data":{"attribute":6,"special":0}}"""))
        server.enqueue(ok("""{"code":0,"data":{"following":321,"follower":9001}}"""))
        val result = repo.loadCard(42L)
        assertTrue(result is ApiResult.Success)
        val card = (result as ApiResult.Success).value
        assertEquals(42L, card.mid)
        assertEquals("空间主人", card.name)
        assertEquals("https://i0.hdslb.com/face.jpg", card.face)
        assertEquals("简介", card.sign)
        assertEquals(9001L, card.fans)
        assertEquals(321L, card.following)
        assertEquals(12L, card.archiveCount)
        assertEquals(6, card.level)
        assertEquals("认证", card.officialText)
        assertEquals("年度大会员", card.vipLabel)
        assertTrue(card.isFollowed)
        assertTrue(card.isFollowedBy)
        assertEquals("/x/web-interface/card", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/x/relation", server.takeRequest().requestUrl?.encodedPath)
        assertEquals("/x/relation/stat", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun favoriteResourcesExposeFolderOwnerFavStateAndTotal() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok(
                """{"code":0,"data":{"info":{"id":777,"fid":12,"mid":42,"attr":0,
                   "title":"公开收藏夹","cover":"//i0.hdslb.com/fav.jpg","media_count":9,
                   "fav_state":1,"upper":{"mid":42,"name":"UP主"}},
                   "medias":[{"id":100,"type":2,"title":"视频","cover":"//i0.hdslb.com/v.jpg",
                   "duration":125,"upper":{"name":"作者"},"bvid":"BV1fav","aid":100,"ogv":{"season_id":5}}],
                   "has_more":false}}""",
            ),
        )
        val result = repo.loadFavoriteResources(777L, page = 1)
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        val folder = page.folder!!
        assertEquals(777L, folder.mediaId)
        assertEquals(42L, folder.ownerMid)
        assertEquals("UP主", folder.ownerName)
        assertTrue(folder.favState)
        assertTrue(folder.isPublic)
        assertEquals(9L, page.total)
        assertEquals("BV1fav", page.items.single().bvid)
        assertEquals(5L, page.items.single().seasonId)
    }

    @Test
    fun toggleFavoriteFolderPostsMediaIdAndCsrf() = runTest {
        val repo = createRepo()
        server.enqueue(ok("""{"code":0,"data":null}"""))
        val outcome = repo.setFavoriteFolderCollected(777L, collect = true)
        assertTrue(outcome is WriteOutcome.Confirmed)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/x/v3/fav/folder/fav", request.requestUrl?.encodedPath)
        val body = request.body.readUtf8()
        assertTrue(body.contains("media_id=777"))
        assertTrue(body.contains("csrf=csrf-token"))
    }

    @Test
    fun spaceVideoUsesWbiAndFallsBackToUnsignedOnBusinessFailure() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok("""{"code":-101,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""),
        )
        server.enqueue(ok("""{"code":-412,"message":"请求被拦截","data":null}"""))
        server.enqueue(
            ok(
                """{"code":0,"data":{"page":{"count":1},"list":{"vlist":[
                  {"bvid":"BV1space","aid":123,"cid":456,"title":"空间视频","pic":"//i0.hdslb.com/v.jpg","length":"03:21",
                   "author":"UP","play":1500,"danmaku":25}
                ]}}}""",
            ),
        )
        val result = repo.loadVideos(42L, page = 1, pageSize = 30)
        assertTrue(result is ApiResult.Success)
        val page = (result as ApiResult.Success).value
        assertFalse(page.hasMore)
        val video = page.items.single()
        assertEquals("BV1space", video.bvid)
        assertEquals(123L, video.aid)
        assertEquals(456L, video.cid)
        assertEquals("空间视频", video.title)
        assertEquals("https://i0.hdslb.com/v.jpg", video.cover)
        assertEquals(1500L, video.playCount)
        val nav = server.takeRequest()
        val primary = server.takeRequest()
        val fallback = server.takeRequest()
        assertEquals("/x/web-interface/nav", nav.requestUrl?.encodedPath)
        assertEquals("/x/space/wbi/arc/search", primary.requestUrl?.encodedPath)
        assertTrue(primary.requestUrl?.queryParameter("w_rid") != null)
        assertEquals("/x/space/arc/search", fallback.requestUrl?.encodedPath)
        assertEquals("42", fallback.requestUrl?.queryParameter("mid"))
    }

    @Test
    fun profileUpdateWithoutAccessKeyAndGifAvatarAreRejectedWithoutRequests() = runTest {
        val repo = createRepo(accessKey = null)
        val profile = repo.updateProfileField(ProfileField.Nickname, "新昵称")
        assertTrue(profile is WriteOutcome.Rejected)
        val error = (profile as WriteOutcome.Rejected).error
        assertTrue(error is DomainError.Permission)
        assertEquals("missing-access-key", error.diagnosticId)
        val avatar = repo.updateAvatar("GIF89a-data".encodeToByteArray(), "avatar.gif", "image/gif")
        assertTrue(avatar is WriteOutcome.Rejected)
        assertEquals("gif-not-supported", (avatar as WriteOutcome.Rejected).error.diagnosticId)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun followAndSpacePrivacyUseExpectedEndpointsAndReverseFlags() = runTest {
        val repo = createRepo()
        server.enqueue(ok("""{"code":0,"data":null}"""))
        val follow = repo.follow(42L, true)
        assertTrue(follow is WriteOutcome.Confirmed)
        val followRequest = server.takeRequest()
        assertEquals("/x/relation/modify", followRequest.requestUrl?.encodedPath)
        val form = followRequest.body.readUtf8()
        assertTrue(form.contains("fid=42"))
        assertTrue(form.contains("act=1"))
        assertTrue(form.contains("csrf=csrf-token"))

        server.enqueue(
            ok(
                """{"code":0,"data":{"privacy":{"fav_video":1,"disable_following":0,"close_space_medal":1,"live_playback":0}}}""",
            ),
        )
        val privacy = repo.loadSpacePrivacy()
        assertTrue(privacy is ApiResult.Success)
        val items = (privacy as ApiResult.Success).value.items
        assertTrue(items.first { it.key == "fav_video" }.enabled)
        assertTrue(items.first { it.key == "disable_following" }.enabled)
        assertTrue(items.first { it.key == "live_playback" }.enabled == false)
        assertEquals("/x/space/setting/app", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun privacyUpdateSubmitsOnlyChangedKeysAndMedalsUseLiveEndpoints() = runTest {
        val repo = createRepo()
        server.enqueue(ok("""{"code":0,"data":null}"""))
        val update = repo.updateSpacePrivacy(mapOf("fav_video" to 0))
        assertTrue(update is WriteOutcome.Confirmed)
        val privacyRequest = server.takeRequest()
        assertEquals("/x/space/privacy/batch/modify", privacyRequest.requestUrl?.encodedPath)
        val form = privacyRequest.body.readUtf8()
        assertTrue(form.contains("fav_video=0"))
        assertTrue(form.contains("csrf=csrf-token"))
        assertFalse(form.contains("bangumi="))

        server.enqueue(ok("""{"code":0,"data":null}"""))
        assertTrue(repo.wearFansMedal(88L) is WriteOutcome.Confirmed)
        val wear = server.takeRequest()
        assertEquals("/xlive/app-ucenter/v1/fansMedal/wear", wear.requestUrl?.encodedPath)
        assertTrue(wear.body.readUtf8().contains("medal_id=88"))

        server.enqueue(ok("""{"code":0,"data":null}"""))
        assertTrue(repo.takeOffFansMedal() is WriteOutcome.Confirmed)
        assertEquals(
            "/xlive/app-ucenter/v1/fansMedal/take_off",
            server.takeRequest().requestUrl?.encodedPath,
        )
    }

    @Test
    fun spaceArticlesAndFavoritesParsePiliPlusFields() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok(
                """{"code":0,"data":{"count":1,"item":[{"title":"专栏标题","uri":"https://www.bilibili.com/read/cv123",
                  "origin_image_urls":["//i0.hdslb.com/c.jpg"],"stats":{"view":10},"publish_time_text":"昨天"}]}}""",
            ),
        )
        val articles = (repo.loadArticles(42L, 1, 10) as ApiResult.Success).value
        val article = articles.items.single()
        assertEquals(123L, article.cvid)
        assertEquals("专栏标题", article.title)
        assertEquals("https://i0.hdslb.com/c.jpg", article.cover)
        val articleRequest = server.takeRequest()
        assertEquals("/x/v2/space/article", articleRequest.requestUrl?.encodedPath)
        assertEquals("42", articleRequest.requestUrl?.queryParameter("vmid"))

        server.enqueue(
            ok(
                """{"code":0,"data":{"count":2,"has_more":false,"list":[
                  {"media_id":1,"fid":2,"title":"公开夹","attr":0,"media_count":3},
                  {"media_id":4,"fid":5,"title":"私密夹","attr":1,"media_count":4}]}}""",
            ),
        )
        val favorites = (repo.loadFavorites(42L, 1, 20) as ApiResult.Success).value
        assertTrue(favorites.items.first { it.mediaId == 1L }.isPublic)
        assertFalse(favorites.items.first { it.mediaId == 4L }.isPublic)
        assertFalse(favorites.hasMore)
    }

    @Test
    fun spaceComicUsesParamAndOpensMangaUrl() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok(
                """{"code":0,"data":{"count":1,"item":[{"title":"漫画标题","cover":"//i0.hdslb.com/m.jpg",
                  "param":"12345","styles":"奇幻","label":"连载中"}]}}""",
            ),
        )
        val page = (repo.loadComic(42L, 1) as ApiResult.Success).value
        val comic = page.items.single()
        assertEquals("12345", comic.id)
        assertEquals("https://manga.bilibili.com/detail/mc12345", comic.url)
        assertTrue(comic.subtitle.orEmpty().contains("奇幻"))
        assertTrue(comic.subtitle.orEmpty().contains("连载中"))
        assertEquals("/x/v2/space/comic", server.takeRequest().requestUrl?.encodedPath)
    }

    @Test
    fun medalPanelUsesUinfoNameAndAnchorMid() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok(
                """{"code":0,"data":{"list":[{"medal":{"intimacy":100,"wearing_status":1},
                  "anchor_info":{"nick_name":"主播A","mid":888,"face":"//i0.hdslb.com/a.jpg"},
                  "uinfo_medal":{"id":77,"name":"勋章A","level":5,"ruid":888}}],
                  "page_info":{"has_more":false}}}""",
            ),
        )
        val page = (repo.loadMedals(42L, 1) as ApiResult.Success).value
        val medal = page.items.single()
        assertEquals("勋章A", medal.title)
        assertEquals(77L, medal.medalId)
        assertEquals(888L, medal.mid)
        assertEquals("https://i0.hdslb.com/a.jpg", medal.cover)
        assertTrue(medal.wearing == true)
    }

    @Test
    fun setUserTagsSendsZeroWhenClearingGroups() = runTest {
        val repo = createRepo()
        server.enqueue(ok("""{"code":0,"data":null}"""))
        val outcome = repo.setUserTags(42L, emptyList())
        assertTrue(outcome is WriteOutcome.Confirmed)
        val request = server.takeRequest()
        assertEquals("/x/relation/tags/addUsers", request.requestUrl?.encodedPath)
        assertTrue(request.body.readUtf8().contains("tagids=0"))
    }

    @Test
    fun favoriteResourcesUsePiliPlusFavEndpointAndParseMetadata() = runTest {
        val repo = createRepo()
        server.enqueue(
            ok(
                """{"code":0,"data":{"info":{"media_count":2},"has_more":false,"medias":[
                  {"id":100,"type":2,"title":"收藏视频","cover":"//i0.hdslb.com/v.jpg","duration":125,
                   "bvid":"BV1fav","upper":{"name":"UP"},"cnt_info":{"collect":9}},
                  {"id":200,"type":12,"title":"收藏专栏","cover":"//i0.hdslb.com/a.jpg"}]}}""",
            ),
        )
        val page = (repo.loadFavoriteResources(77L, 1, 20) as ApiResult.Success).value
        assertEquals(2, page.items.size)
        assertEquals(2L, page.total)
        val video = page.items.first { it.id == 100L }
        assertEquals("收藏视频", video.title)
        assertEquals("https://i0.hdslb.com/v.jpg", video.cover)
        assertEquals("2:05", video.durationText)
        assertEquals("BV1fav", video.bvid)
        assertEquals("UP", video.author)
        assertEquals(12, page.items.first { it.id == 200L }.type)
        val request = server.takeRequest()
        assertEquals("/x/v3/fav/resource/list", request.requestUrl?.encodedPath)
        assertEquals("77", request.requestUrl?.queryParameter("media_id"))
        assertEquals("web", request.requestUrl?.queryParameter("platform"))
    }

    @Test
    fun loadMyProfileFallsBackToWebAccountAndUpgradesHttpAvatar() = runTest {
        val repo = createRepo()
        server.enqueue(ok("""{"code":-400,"message":"请求错误"}"""))
        server.enqueue(
            ok("""{"code":0,"data":{"mid":420001,"uname":"测试用户","sign":"签名","sex":"女","birthday":"2000-01-01"}}"""),
        )
        server.enqueue(
            ok("""{"code":0,"data":{"card":{"mid":"420001","name":"测试用户","face":"http://i0.hdslb.com/face.jpg","level_info":{"current_level":6}}}}"""),
        )
        server.enqueue(ok("""{"code":0,"data":{"attribute":0}}"""))
        server.enqueue(ok("""{"code":0,"data":{"follower":6,"following":281}}"""))

        val profile = (repo.loadMyProfile() as ApiResult.Success).value
        assertEquals(420001L, profile.mid)
        assertEquals("测试用户", profile.name)
        assertEquals(2, profile.sex)
        assertEquals("https://i0.hdslb.com/face.jpg", profile.face)
        assertEquals(6, profile.level)
    }
}
