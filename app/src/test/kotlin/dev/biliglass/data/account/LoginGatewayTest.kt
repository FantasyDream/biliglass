package dev.biliglass.data.account

import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.CredentialPersistence
import dev.biliglass.data.session.SessionRouter
import dev.biliglass.data.session.StoredSessionData
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LoginGatewayTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var gateway: LoginGateway

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = AccountStore()
        gateway = createGateway(store)
    }

    private fun createGateway(accountStore: AccountStore): LoginGateway {
        val router = SessionRouter(accountStore)
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        val clients = HttpClients(
            router = router,
            environment = environment,
            waiter = BackoffWaiter { },
        )
        return LoginGateway(
            api = ApiClient(clients),
            accountStore = accountStore,
            passportBaseUrl = server.url("/"),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun pollSuccess(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .addHeader("Set-Cookie", "SESSDATA=sess-value; Path=/; HttpOnly")
        .addHeader("Set-Cookie", "bili_jct=csrf-value; Path=/")
        .addHeader("Set-Cookie", "DedeUserID=42; Path=/")
        .setBody(
            """{"code":0,"message":"OK","data":{"code":0,"message":"成功",""" +
                """"url":"https://www.bilibili.com/?DedeUserID=42&SESSDATA=sess-value&bili_jct=csrf-value",""" +
                """"refresh_token":"refresh-1"}}""",
        )

    private fun navSuccess(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody("""{"code":0,"message":"OK","data":{"isLogin":true,"mid":42,"uname":"测试用户","face":""}}""")

    @Test
    fun confirmedPollPersistsCredentialsAndReturnsProfile() = runTest {
        server.enqueue(pollSuccess())
        server.enqueue(navSuccess())
        val result = gateway.pollQr("key-1")
        assertTrue(result is ApiResult.Success)
        val outcome = (result as ApiResult.Success).value as QrPollOutcome.Confirmed
        assertEquals(42L, outcome.accountId)
        assertEquals("测试用户", outcome.profile?.uname)
        val snapshot = store.snapshot(AccountRole.Main)
        assertEquals(42L, snapshot.accountId)
        assertEquals("sess-value", snapshot.credentials?.cookies?.get("SESSDATA"))
        assertEquals("csrf-value", snapshot.credentials?.cookies?.get("bili_jct"))
        assertEquals("refresh-1", snapshot.credentials?.refreshToken)
        val pollRequest = server.takeRequest()
        assertEquals("/x/passport-login/web/qrcode/poll", pollRequest.requestUrl?.encodedPath)
        assertEquals("key-1", pollRequest.requestUrl?.queryParameter("qrcode_key"))
    }

    @Test
    fun persistenceFailureReturnsFailureInsteadOfThrowing() = runTest {
        val failingStore = AccountStore(
            persistence = object : CredentialPersistence {
                override suspend fun load(): StoredSessionData? = null
                override suspend fun save(data: StoredSessionData) {
                    error("keystore unavailable")
                }
            },
        )
        val failingGateway = createGateway(failingStore)
        server.enqueue(pollSuccess())
        val result = failingGateway.pollQr("key-1")
        assertTrue(result is ApiResult.Failure)
        assertEquals("credential-persist-failed", (result as ApiResult.Failure).diagnostic)
        assertNull(failingStore.snapshot(AccountRole.Main).accountId)
    }

    @Test
    fun addingNewAccountWhileMainLoggedInPreservesMainSlot() = runTest {
        store.setRole(
            AccountRole.Main,
            AccountCredentials(
                accountId = 7L,
                cookies = mapOf("SESSDATA" to "old", "bili_jct" to "old-csrf", "DedeUserID" to "7"),
            ),
        )
        server.enqueue(pollSuccess())
        val polled = gateway.pollQr("key-1")
        assertTrue(polled is ApiResult.Success)
        val outcome = (polled as ApiResult.Success).value as QrPollOutcome.Confirmed
        assertEquals(42L, outcome.accountId)
        assertEquals(7L, store.snapshot(AccountRole.Main).accountId)
        assertEquals("old", store.snapshot(AccountRole.Main).credentials?.cookies?.get("SESSDATA"))
        val stored = store.accountCredentials(42L)
        assertNotNull(stored)
        assertEquals("sess-value", stored?.cookies?.get("SESSDATA"))
        val request = server.takeRequest()
        assertEquals("/x/passport-login/web/qrcode/poll", request.requestUrl?.encodedPath)
    }

    @Test
    fun importingCookieWhileMainLoggedInKeepsMainAndStoresNewAccount() = runTest {
        store.setRole(
            AccountRole.Main,
            AccountCredentials(
                accountId = 7L,
                cookies = mapOf("SESSDATA" to "old", "bili_jct" to "old-csrf", "DedeUserID" to "7"),
            ),
        )
        server.enqueue(navSuccess())
        val result = gateway.importCookie("SESSDATA=new-sess; bili_jct=new-csrf; DedeUserID=42")
        assertTrue(result is ApiResult.Success)
        assertEquals(42L, (result as ApiResult.Success).value.accountId)
        assertEquals(7L, store.snapshot(AccountRole.Main).accountId)
        val stored = store.accountCredentials(42L)
        assertNotNull(stored)
        assertEquals("new-sess", stored?.cookies?.get("SESSDATA"))
        server.takeRequest()
    }
}
