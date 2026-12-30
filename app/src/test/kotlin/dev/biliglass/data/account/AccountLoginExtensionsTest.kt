package dev.biliglass.data.account

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.NavProfileDto
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.BackoffWaiter
import dev.biliglass.data.network.HttpClients
import dev.biliglass.data.network.NetworkEnvironment
import dev.biliglass.data.network.RetryPolicy
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher

class AccountLoginExtensionsTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var gateway: LoginGateway
    private lateinit var tempDir: java.io.File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = AccountStore()
        gateway = createGateway(store)
        tempDir = Files.createTempDirectory("biliglass-account-test").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        tempDir.deleteRecursively()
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
            retryPolicy = RetryPolicy(maxAttempts = 1),
            waiter = BackoffWaiter { },
        )
        return LoginGateway(
            api = ApiClient(clients),
            accountStore = accountStore,
            passportBaseUrl = server.url("/"),
        )
    }

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun navResponse(mid: Long, uname: String, loggedIn: Boolean = true): MockResponse = json(
        """{"code":0,"message":"OK","data":{"isLogin":$loggedIn,"mid":$mid,"uname":"$uname","face":""}}""",
    )

    @Test
    fun cookieParserHandlesHeaderPrefixQuotesAndValidation() {
        val cookies = CookieStringParser.parse(
            "Cookie: SESSDATA=sess%2C1; bili_jct=\"csrf-1\"; DedeUserID=42; buvid3=b3; bad; =empty\r\n" +
                "unrelated=ok; SESSDATA=override",
        )
        assertEquals("override", cookies["SESSDATA"])
        assertEquals("csrf-1", cookies["bili_jct"])
        assertEquals("42", cookies["DedeUserID"])
        assertEquals("b3", cookies["buvid3"])
        assertFalse(cookies.containsKey("bad"))
        assertEquals(42L, CookieStringParser.accountId(cookies))
        assertEquals(null, CookieStringParser.validate(cookies))

        val missing = CookieStringParser.parse("SESSDATA=x; DedeUserID=42")
        assertTrue(CookieStringParser.validate(missing)?.contains("bili_jct") == true)
        val badMid = CookieStringParser.parse("SESSDATA=x; bili_jct=y; DedeUserID=abc")
        assertTrue(CookieStringParser.validate(badMid)?.contains("DedeUserID") == true)
    }

    @Test
    fun importCookieValidatesViaNavAndPersistsCredentials() = runTest {
        server.enqueue(navResponse(42L, "测试用户"))
        val result = gateway.importCookie(
            "SESSDATA=sess%2C1; bili_jct=csrf-a; DedeUserID=42; buvid3=buvid-1",
        )
        assertTrue(result is ApiResult.Success)
        val session = (result as ApiResult.Success).value
        assertEquals(42L, session.accountId)
        assertEquals("测试用户", session.profile?.uname)
        val snapshot = store.snapshot(AccountRole.Main)
        assertEquals(42L, snapshot.accountId)
        assertEquals("sess%2C1", snapshot.credentials?.cookies?.get("SESSDATA"))
        assertEquals("csrf-a", snapshot.credentials?.cookies?.get("bili_jct"))
        assertEquals("buvid-1", snapshot.credentials?.buvid)
        val request = server.takeRequest()
        assertEquals("/x/web-interface/nav", request.requestUrl?.encodedPath)
        assertTrue(request.getHeader("Cookie")?.contains("SESSDATA=sess%2C1") == true)
    }

    @Test
    fun importCookieFailureRestoresPreviousMainSession() = runTest {
        store.setRole(
            AccountRole.Main,
            AccountCredentials(
                accountId = 7L,
                cookies = mapOf("SESSDATA" to "old", "bili_jct" to "old-csrf", "DedeUserID" to "7"),
            ),
        )
        server.enqueue(navResponse(0L, "", loggedIn = false))
        val result = gateway.importCookie("SESSDATA=new; bili_jct=new-csrf; DedeUserID=42")
        assertTrue(result is ApiResult.Failure)
        val failure = result as ApiResult.Failure
        assertTrue(failure.error is DomainError.BusinessRejected)
        val snapshot = store.snapshot(AccountRole.Main)
        assertEquals(7L, snapshot.accountId)
        assertEquals("old", snapshot.credentials?.cookies?.get("SESSDATA"))
    }

    @Test
    fun passwordLoginEncryptsSaltPlusPasswordWithPassportKey() = runTest {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\\n" +
            Base64.getEncoder().encodeToString(keyPair.public.encoded) +
            "\\n-----END PUBLIC KEY-----"
        server.enqueue(json("""{"code":0,"message":"OK","data":{"hash":"salt-1","key":"$pem"}}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "SESSDATA=sess-p; Path=/; HttpOnly")
                .addHeader("Set-Cookie", "bili_jct=csrf-p; Path=/")
                .addHeader("Set-Cookie", "DedeUserID=42; Path=/")
                .setBody("""{"code":0,"message":"OK","data":{"status":0,"message":"","url":"","refresh_token":"ref-p"}}"""),
        )
        server.enqueue(navResponse(42L, "密码用户"))

        val result = gateway.loginWithPassword("user@example.com", "secret-password")
        assertTrue(result is ApiResult.Success)
        assertEquals(42L, (result as ApiResult.Success).value.accountId)

        val keyRequest = server.takeRequest()
        assertEquals("/x/passport-login/web/key", keyRequest.requestUrl?.encodedPath)
        val loginRequest = server.takeRequest()
        assertEquals("/x/passport-login/web/login", loginRequest.requestUrl?.encodedPath)
        val body = loginRequest.body.readUtf8()
        val fields = body.split('&').associate { part ->
            val key = URLDecoder.decode(part.substringBefore('='), "UTF-8")
            val value = URLDecoder.decode(part.substringAfter('='), "UTF-8")
            key to value
        }
        assertEquals("user@example.com", fields["username"])
        assertEquals("true", fields["keep_cookie"])
        val encrypted = Base64.getDecoder().decode(fields["password"])
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.DECRYPT_MODE, keyPair.private)
        assertEquals("salt-1secret-password", cipher.doFinal(encrypted).decodeToString())
        assertEquals("sess-p", store.snapshot(AccountRole.Main).credentials?.cookies?.get("SESSDATA"))
    }

    @Test
    fun passwordRiskControlMapsToVerificationWithoutFakeSuccess() = runTest {
        server.enqueue(json("""{"code":0,"message":"OK","data":{"hash":"salt-1","key":"bad-key"}}"""))
        val result = gateway.loginWithPassword("user", "password")
        assertTrue(result is ApiResult.Failure)
        assertEquals("password-encrypt-failed", (result as ApiResult.Failure).diagnostic)
        assertEquals(null, store.snapshot(AccountRole.Main).accountId)
    }

    @Test
    fun passwordRiskStatusTwoAlwaysMapsToVerification() {
        val error = LoginRiskMapper.mapStatusMessage(2, "本次登录环境存在风险")
        assertTrue(error is DomainError.Verification)
        assertEquals("login-status:2", error.diagnosticId)
    }

    @Test
    fun smsSendVerificationErrorsAreExplicitAndSmsLoginCanPersist() = runTest {
        server.enqueue(json("""{"code":86002,"message":"请完成验证","data":null}"""))
        val sendResult = gateway.sendSmsCode("13800138000")
        assertTrue(sendResult is ApiResult.Failure)
        val sendFailure = sendResult as ApiResult.Failure
        assertTrue(sendFailure.error is DomainError.Verification)
        assertEquals("login-verify:86002", sendFailure.diagnostic)
        val sendRequest = server.takeRequest()
        assertEquals("/x/passport-login/web/sms/send", sendRequest.requestUrl?.encodedPath)

        server.enqueue(json("""{"code":0,"message":"OK","data":{"recaptcha_url":"https://captcha.invalid","captcha_key":"k"}}"""))
        val captchaResult = gateway.sendSmsCode("13800138000")
        assertTrue(captchaResult is ApiResult.Failure)
        assertTrue((captchaResult as ApiResult.Failure).error is DomainError.Verification)
        assertEquals("sms-captcha-required", captchaResult.diagnostic)
        server.takeRequest()

        server.enqueue(json("""{"code":0,"message":"OK","data":{"captcha_key":"captcha-1","message":"验证码已发送"}}"""))
        val okSend = gateway.sendSmsCode("13800138000")
        assertTrue(okSend is ApiResult.Success)
        assertEquals("captcha-1", (okSend as ApiResult.Success).value.captchaKey)
        server.takeRequest()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "SESSDATA=sess-s; Path=/; HttpOnly")
                .addHeader("Set-Cookie", "bili_jct=csrf-s; Path=/")
                .addHeader("Set-Cookie", "DedeUserID=42; Path=/")
                .setBody("""{"code":0,"message":"OK","data":{"status":0,"message":"","url":"","refresh_token":"ref-s"}}"""),
        )
        server.enqueue(navResponse(42L, "短信用户"))
        val loginResult = gateway.loginBySms("13800138000", "123456", "captcha-1")
        assertTrue(loginResult is ApiResult.Success)
        val loginRequest = server.takeRequest()
        assertEquals("/x/passport-login/web/login/sms", loginRequest.requestUrl?.encodedPath)
        val body = loginRequest.body.readUtf8()
        assertTrue(body.contains("captcha_key=captcha-1"))
        assertTrue(body.contains("code=123456"))
        assertEquals("sess-s", store.snapshot(AccountRole.Main).credentials?.cookies?.get("SESSDATA"))
    }

    @Test
    fun roleRepositoryListsAccountsModesAndPersistsProfilesAndRecords() = runTest {
        val userA = AccountCredentials(
            accountId = 1001L,
            cookies = mapOf("SESSDATA" to "sess-a", "bili_jct" to "csrf-a", "DedeUserID" to "1001"),
        )
        val userB = AccountCredentials(
            accountId = 2002L,
            cookies = mapOf("SESSDATA" to "sess-b", "bili_jct" to "csrf-b", "DedeUserID" to "2002"),
        )
        store.setRole(AccountRole.Main, userA)
        store.setRole(AccountRole.Recommend, userB)
        val repo = AccountRoleRepository(
            accountStore = store,
            directory = tempDir,
            clock = { 1_700_000_000_000L },
            idFactory = { "record-1" },
        )
        repo.rememberProfile(NavProfileDto(isLogin = true, mid = 1001L, uname = "账号A", face = "https://face/a.jpg"))
        repo.recordLogin(LoginMethod.Cookie, success = true, accountId = 1001L, uname = "账号A")

        val state = repo.snapshotState()
        assertEquals(1001L, state.mainAccountId)
        assertEquals(2, state.accounts.size)
        val accountA = state.accounts.first { it.accountId == 1001L }
        assertTrue(accountA.isMain)
        assertEquals("账号A", accountA.uname)
        assertTrue(AccountRole.Main in accountA.roles)
        assertTrue(AccountRole.History in accountA.roles)
        val slotHistory = state.slots.first { it.role == AccountRole.History }
        assertEquals(RoleSlotMode.SharedWithMain, slotHistory.mode)
        val slotMain = state.slots.first { it.role == AccountRole.Main }
        assertEquals(RoleSlotMode.Independent, slotMain.mode)
        val slotRecommend = state.slots.first { it.role == AccountRole.Recommend }
        assertEquals(RoleSlotMode.Independent, slotRecommend.mode)
        assertEquals(2002L, slotRecommend.accountId)
        val slotVideo = state.slots.first { it.role == AccountRole.Video }
        assertEquals(RoleSlotMode.Anonymous, slotVideo.mode)
        assertEquals(1, state.records.size)
        assertEquals("账号A", state.records.single().uname)

        val rawMetadata = java.io.File(tempDir, "accounts_meta.json").readText()
        assertFalse(rawMetadata.contains("SESSDATA"))
        assertFalse(rawMetadata.contains("csrf-a"))

        val reloaded = AccountRoleRepository(store, tempDir).snapshotState()
        assertEquals("账号A", reloaded.records.single().uname)
        assertEquals("账号A", reloaded.accounts.first { it.accountId == 1001L }.uname)

        assertTrue(repo.shareWithMain(AccountRole.Recommend))
        assertEquals(1001L, store.snapshot(AccountRole.Recommend).accountId)
        assertTrue(repo.setAnonymous(AccountRole.Recommend))
        assertEquals(null, store.snapshot(AccountRole.Recommend).accountId)
        assertTrue(repo.assignRole(AccountRole.Recommend, 1001L))
        assertEquals(1001L, store.snapshot(AccountRole.Recommend).accountId)

        assertTrue(repo.assignRole(AccountRole.History, 1001L))
        val explicitHistory = repo.snapshotState().slots.first { it.role == AccountRole.History }
        assertEquals(RoleSlotMode.Independent, explicitHistory.mode)
        assertTrue(repo.shareWithMain(AccountRole.History))
        val sharedHistory = repo.snapshotState().slots.first { it.role == AccountRole.History }
        assertEquals(RoleSlotMode.SharedWithMain, sharedHistory.mode)

        assertTrue(repo.switchMain(2002L))
        assertEquals(2002L, store.snapshot(AccountRole.Main).accountId)
        assertEquals(null, store.snapshot(AccountRole.Video).accountId)

        repo.clearRecords()
        assertTrue(repo.snapshotState().records.isEmpty())
    }

    @Test
    fun roleRepositoryPreservesMainBeforeAnotherLoginAndDeletesAccount() = runTest {
        val userA = AccountCredentials(
            accountId = 1001L,
            cookies = mapOf("SESSDATA" to "sess-a", "bili_jct" to "csrf-a", "DedeUserID" to "1001"),
        )
        store.setRole(AccountRole.Main, userA)
        val repo = AccountRoleRepository(store, tempDir)
        assertTrue(repo.preserveCurrentMain())
        assertEquals(null, store.snapshot(AccountRole.Recommend).accountId)
        assertEquals(1001L, store.accountCredentials(1001L)?.accountId)
        assertTrue(repo.snapshotState().accounts.any { it.accountId == 1001L })
        assertTrue(repo.deleteAccount(1001L))
        assertTrue(repo.snapshotState().accounts.isEmpty())
        assertTrue(store.snapshot(AccountRole.Main).isAnonymous)
    }

    @Test
    fun loginRiskMapperSeparatesVerificationFromCredentialErrors() {
        val verification = LoginRiskMapper.mapBusiness(86002, "请完成验证")
        assertTrue(verification is DomainError.Verification)
        assertEquals("login-verify:86002", verification.diagnosticId)

        val captcha = LoginRiskMapper.mapBusiness(-352, null)
        assertTrue(captcha is DomainError.Verification)
        assertEquals("login-verify:-352", captcha.diagnosticId)

        val wrongPassword = LoginRiskMapper.mapBusiness(-629, null)
        assertTrue(wrongPassword is DomainError.BusinessRejected)
        assertEquals("login:-629", wrongPassword.diagnosticId)
        assertEquals("账号或密码错误", wrongPassword.message)
    }

    @Test
    fun logoutAccountClearsAllRolesButKeepsOtherAccountsAndExplicitHistoryAnonymous() = runTest {
        val userA = AccountCredentials(
            accountId = 1001L,
            cookies = mapOf("SESSDATA" to "sess-a", "bili_jct" to "csrf-a", "DedeUserID" to "1001"),
        )
        val userB = AccountCredentials(
            accountId = 2002L,
            cookies = mapOf("SESSDATA" to "sess-b", "bili_jct" to "csrf-b", "DedeUserID" to "2002"),
        )
        store.setRole(AccountRole.Main, userA)
        store.setRole(AccountRole.Video, userA)
        store.setRole(AccountRole.Recommend, userB)

        store.setAnonymousRole(AccountRole.History)
        val anonymousHistory = store.snapshot(AccountRole.History)
        assertTrue(anonymousHistory.isAnonymous)
        assertEquals(AccountRole.History, anonymousHistory.resolvedFrom)

        assertTrue(store.logoutAccount(1001L))
        assertTrue(store.snapshot(AccountRole.Main).isAnonymous)
        assertTrue(store.snapshot(AccountRole.Video).isAnonymous)
        assertEquals(null, store.accountCredentials(1001L))
        assertEquals(2002L, store.snapshot(AccountRole.Recommend).accountId)
        assertEquals(2002L, store.accountCredentials(2002L)?.accountId)
        assertEquals(1, store.storedAccounts().size)

        val repo = AccountRoleRepository(store, tempDir)
        val state = repo.snapshotState()
        assertEquals(1, state.accounts.size)
        assertEquals(2002L, state.accounts.single().accountId)
        assertEquals(RoleSlotMode.Anonymous, state.slots.first { it.role == AccountRole.History }.mode)
    }

    @Test
    fun logoutAccountRevokesServerSessionThroughOccupiedRoleSlot() = runTest {
        val userA = AccountCredentials(
            accountId = 1001L,
            cookies = mapOf("SESSDATA" to "sess-a", "bili_jct" to "csrf-a", "DedeUserID" to "1001"),
        )
        val userB = AccountCredentials(
            accountId = 2002L,
            cookies = mapOf("SESSDATA" to "sess-b", "bili_jct" to "csrf-b", "DedeUserID" to "2002"),
        )
        store.setRole(AccountRole.Main, userA)
        store.setRole(AccountRole.Video, userB)

        server.enqueue(json("""{"code":0,"message":"0","data":null}"""))
        assertTrue(gateway.logoutAccount(2002L))
        val request = server.takeRequest()
        assertEquals("/login/exit/v2", request.requestUrl?.encodedPath)
        assertTrue(request.getHeader("Cookie").orEmpty().contains("SESSDATA=sess-b"))
        assertTrue(store.snapshot(AccountRole.Video).isAnonymous)
        assertEquals(1001L, store.snapshot(AccountRole.Main).accountId)
        assertEquals(null, store.accountCredentials(2002L))
    }
}
