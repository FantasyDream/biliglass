package dev.biliglass.data.network

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.BiliProtoContracts
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.session.SessionRouter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertFailsWith

@OptIn(ExperimentalCoroutinesApi::class)
class RpcTransportTest {
    private lateinit var server: MockWebServer
    private lateinit var store: AccountStore
    private lateinit var router: SessionRouter
    private lateinit var diagnostics: RecordingDiagnostics
    private lateinit var clients: HttpClients
    private lateinit var transport: RpcTransport
    private val delays = CopyOnWriteArrayList<Long>()
    private val viewMethod = RpcMethod(
        path = "/bilibili.app.viewunite.v1.View/View",
        requestType = BiliGrpcDescriptors.VIEW,
        responseType = BiliGrpcDescriptors.VIEW_REPLY,
    )

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start(InetAddress.getByName("localhost"), 0) }
        store = AccountStore()
        router = SessionRouter(store)
        diagnostics = RecordingDiagnostics()
        val environment = NetworkEnvironment(
            apiBaseUrl = server.url("/"),
            appBaseUrl = server.url("/"),
            webBaseUrl = server.url("/"),
            credentialHostSuffixes = emptySet(),
            credentialHosts = setOf("localhost"),
        )
        clients = HttpClients(
            router = router,
            environment = environment,
            timeouts = NetworkTimeouts(
                connectMillis = 1_000,
                readMillis = 1_000,
                writeMillis = 1_000,
                callTimeoutMillis = 4_000,
            ),
            retryPolicy = RetryPolicy(maxAttempts = 3, baseDelayMillis = 25, maxDelayMillis = 100),
            diagnostics = diagnostics,
            waiter = BackoffWaiter { delays.add(it) },
        )
        transport = RpcTransport(clients, environment)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun account() = AccountCredentials(
        accountId = 1001L,
        cookies = mapOf("SESSDATA" to "sess-A"),
        accessKey = "access-A",
        buvid = "buvid-A",
    )

    private fun grpcOk(frame: ByteArray): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/grpc")
            .setHeader("Grpc-Status", "0")
            .setBody(Buffer().write(frame))

    private fun readResource(path: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) { "missing resource: $path" }
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText().trim() }

    @Test
    fun frameEncodingAndDecodingValidatesPrefixLengthFlagsAndLimits() {
        val small = ByteArray(32) { it.toByte() }
        val smallFrame = RpcFraming.encode(small)
        assertEquals(0, smallFrame[0].toInt())
        assertEquals(32, frameLength(smallFrame))
        assertArrayEquals(small, RpcFraming.decode(smallFrame))

        val large = ByteArray(512) { (it % 251).toByte() }
        val largeFrame = RpcFraming.encode(large)
        assertEquals(1, largeFrame[0].toInt())
        assertEquals(largeFrame.size - 5, frameLength(largeFrame))
        assertTrue(largeFrame.size < large.size)
        assertArrayEquals(large, RpcFraming.decode(largeFrame))

        assertFailsWith<RpcProtocolException> { RpcFraming.decode(byteArrayOf(0, 0, 0)) }
        assertFailsWith<RpcProtocolException> { RpcFraming.decode(byteArrayOf(2, 0, 0, 0, 1, 9)) }
        assertFailsWith<RpcProtocolException> { RpcFraming.decode(smallFrame.copyOf(smallFrame.size - 1)) }
        assertFailsWith<RpcProtocolException> { RpcFraming.decode(smallFrame + 0) }
        val hugeLength = byteArrayOf(0, 0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()) + ByteArray(4)
        assertFailsWith<RpcProtocolException> { RpcFraming.decode(hugeLength) }

        val bombFrame = frameWith(1, RpcFraming.gzip(ByteArray(1_000_000)))
        assertFailsWith<RpcProtocolException> {
            RpcFraming.decode(
                bombFrame,
                RpcFrameLimits(maxWireBytes = 2_000_000, maxDecodedBytes = 4096),
            )
        }
        assertFailsWith<RpcProtocolException> {
            RpcFraming.decode(
                frameWith(0, ByteArray(200)),
                RpcFrameLimits(maxWireBytes = 1_000, maxDecodedBytes = 128),
            )
        }
        assertFailsWith<RpcProtocolException> {
            RpcFraming.encode(ByteArray(100), RpcFrameLimits(maxWireBytes = 10, maxDecodedBytes = 200))
        }
    }

    @Test
    fun fixedRpcRequestFrameSampleDecodesExactly() {
        val sampleFrame = Base64.getDecoder().decode(readResource("contracts/rpc_view_request_frame.b64"))
        val payload = RpcFraming.decode(sampleFrame)
        val snapshot = BiliProtoContracts.decodeViewReq(payload)
        assertEquals(9007199254740993L, snapshot.aid)
        assertEquals("BV1fixedSample", snapshot.bvid)
        val reencoded = RpcFraming.encode(
            BiliProtoContracts.encodeViewReq(snapshot.aid, snapshot.bvid),
        )
        assertArrayEquals(sampleFrame, reencoded)
    }

    @Test
    fun statusDetailsHeaderParsesFixedSampleAndFallsBackGracefully() {
        val sample = readResource("contracts/grpc_status_details.b64")
        val parsed = RpcStatusHeaders.parse("2", "UNKNOWN", sample)
        assertEquals(2, parsed.grpcCode)
        assertEquals(-400, parsed.detailCode)
        assertEquals("请求错误", parsed.message)
        assertEquals(1, parsed.details.size)

        val withoutPadding = RpcStatusHeaders.parse("2", "UNKNOWN", sample.trimEnd('='))
        assertEquals(-400, withoutPadding.detailCode)
        assertEquals("请求错误", withoutPadding.message)

        val grpcMessageOnly = RpcStatusHeaders.parse("14", "Service%20Unavailable", null)
        assertNull(grpcMessageOnly.detailCode)
        assertEquals("Service Unavailable", grpcMessageOnly.message)

        val invalidBase64 = RpcStatusHeaders.parse("2", "fallback", "not-base64-%%%")
        assertNull(invalidBase64.detailCode)
        assertEquals("not-base64-%%%", invalidBase64.message)

        val mapped = RpcErrorMapper.map(parsed)
        assertTrue(mapped is DomainError.BusinessRejected)
        assertEquals("bili:-400", mapped.diagnosticId)
        assertEquals("请求错误", mapped.message)
    }

    @Test
    fun unarySuccessUsesGrpcHeadersWithoutCookiesAndDecodesResponse() = runTest {
        store.setRole(AccountRole.Main, account())
        val replyPayload = BiliProtoContracts.encodeViewReq(aid = 42L, bvid = "BVreply")
        val frame = RpcFraming.encode(replyPayload)
        server.enqueue(
            grpcOk(frame)
                .setHeader("Grpc-Encoding", "gzip"),
        )
        val requestPayload = BiliProtoContracts.encodeViewReq(aid = 9007199254740993L, bvid = "BVreq")
        val result = transport.unary(AccountRole.Main, viewMethod, requestPayload) { bytes ->
            BiliProtoContracts.decodeViewReq(bytes)
        }
        val success = result as ApiResult.Success
        assertEquals(42L, success.value.aid)
        assertEquals("BVreply", success.value.bvid)

        val recorded = server.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull(recorded)
        assertEquals("POST", recorded!!.method)
        assertEquals("/bilibili.app.viewunite.v1.View/View", recorded.path)
        assertEquals("application/grpc", recorded.getHeader("Content-Type"))
        assertEquals("gzip", recorded.getHeader("grpc-encoding"))
        assertEquals("gzip,identity", recorded.getHeader("grpc-accept-encoding"))
        assertNull(recorded.getHeader("Cookie"))
        assertEquals("identify_v1 access-A", recorded.getHeader("Authorization"))
        assertEquals("buvid-A", recorded.getHeader("buvid"))
        val sent = BiliProtoContracts.decodeViewReq(RpcFraming.decode(recorded.body.readByteArray()))
        assertEquals(9007199254740993L, sent.aid)
        assertEquals("BVreq", sent.bvid)
    }

    @Test
    fun anonymousVideoRpcSendsNoAuthorizationOrCookie() = runTest {
        store.setRole(AccountRole.Main, account())
        server.enqueue(grpcOk(RpcFraming.encode(ByteArray(0))))
        val result = transport.unary(AccountRole.Video, viewMethod, byteArrayOf()) { it.size }
        assertTrue(result is ApiResult.Success)
        val recorded = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertNull(recorded.getHeader("Cookie"))
        assertNull(recorded.getHeader("Authorization"))
        assertNull(recorded.getHeader("buvid"))
        assertEquals("application/grpc", recorded.getHeader("Content-Type"))
    }

    @Test
    fun gzipResponseFrameIsDecodedTransparently() = runTest {
        val big = ByteArray(256) { (it % 200).toByte() }
        val frame = RpcFraming.encode(big)
        assertEquals(1, frame[0].toInt())
        server.enqueue(grpcOk(frame))
        val result = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { it.size }
        assertEquals(256, (result as ApiResult.Success).value)
    }

    @Test
    fun rpcStatusErrorParsesDetailsAndDoesNotRetryEvenWhenReadOnly() = runTest {
        store.setRole(AccountRole.Main, account())
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setHeader("Grpc-Status", "2")
                .setHeader("Grpc-Status-Details-Bin", readResource("contracts/grpc_status_details.b64")),
        )
        val result = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit }
        val failure = result as ApiResult.Failure
        assertEquals(FailureLayer.Rpc, failure.layer)
        assertEquals(2, failure.rpcStatus)
        assertTrue(failure.error is DomainError.BusinessRejected)
        assertEquals("请求错误", failure.error.message)
        assertEquals("bili:-400", failure.error.diagnosticId)
        assertEquals(1, server.requestCount)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun rpcGrpcStatusCodeMapsAuthenticationAndUnavailable() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setHeader("Grpc-Status", "16")
                .setHeader("Grpc-Message", "login%20expired"),
        )
        val authFailure = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit } as ApiResult.Failure
        assertEquals(FailureLayer.Rpc, authFailure.layer)
        assertEquals(16, authFailure.rpcStatus)
        assertTrue(authFailure.error is DomainError.LoginExpired)
        assertEquals("login expired", authFailure.error.message)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setHeader("Grpc-Status", "14")
                .setHeader("Grpc-Message", "unavailable"),
        )
        val unavailable = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit } as ApiResult.Failure
        assertTrue(unavailable.error is DomainError.ProtocolFailure)
        assertEquals("rpc:14", unavailable.error.diagnosticId)
    }

    @Test
    fun rpcProtocolValidationRejectsWrongContentTypeMissingStatusEmptyAndTruncatedFrames() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setHeader("Grpc-Status", "0")
                .setBody("{}"),
        )
        val wrongType = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit } as ApiResult.Failure
        assertEquals(FailureLayer.Protocol, wrongType.layer)
        assertEquals("rpc-content-type", wrongType.diagnostic)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setBody(""),
        )
        val missingStatus = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit } as ApiResult.Failure
        assertEquals(FailureLayer.Rpc, missingStatus.layer)
        assertEquals("rpc-missing-status", missingStatus.diagnostic)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setHeader("Grpc-Status", "0")
                .setBody(""),
        )
        val empty = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit } as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, empty.layer)
        assertEquals("rpc-empty-response", empty.diagnostic)

        val frame = RpcFraming.encode(ByteArray(16))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/grpc")
                .setHeader("Grpc-Status", "0")
                .setBody(Buffer().write(frame.copyOf(frame.size - 2))),
        )
        val truncated = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { _ -> Unit } as ApiResult.Failure
        assertEquals(FailureLayer.Protocol, truncated.layer)
        assertEquals("rpc-frame-decode", truncated.diagnostic)
    }

    @Test
    fun rpcReadOnlyRetriesOnRetryableHttpButWriteRpcNeverRetries() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(grpcOk(RpcFraming.encode(ByteArray(0))))
        val retried = transport.unary(AccountRole.Main, viewMethod, byteArrayOf()) { it.size }
        assertTrue(retried is ApiResult.Success)
        assertEquals(2, server.requestCount)
        assertEquals(listOf(25L), delays.toList())

        val writeMethod = viewMethod.copy(readOnly = false)
        server.enqueue(MockResponse().setResponseCode(503))
        val writeResult = transport.unary(AccountRole.Main, writeMethod, byteArrayOf()) { _ -> Unit }
        val writeFailure = writeResult as ApiResult.Failure
        assertEquals(FailureLayer.Http, writeFailure.layer)
        assertEquals(503, writeFailure.httpStatus)
        assertEquals(1, server.requestCount - 2)
        assertEquals(1, delays.size)
    }

    @Test
    fun rpcDecodeLimitsAndInputLimitsRejectOversizedPayloads() = runTest {
        val big = ByteArray(256)
        val frame = RpcFraming.encode(big)
        server.enqueue(grpcOk(frame))
        val limited = RpcTransport(
            clients,
            clients.environment,
            RpcFrameLimits(maxWireBytes = 2_000, maxDecodedBytes = 128),
        )
        val decodedFailure = limited.unary(AccountRole.Main, viewMethod, byteArrayOf()) { it.size } as ApiResult.Failure
        assertEquals(FailureLayer.Protocol, decodedFailure.layer)
        assertEquals("rpc-frame-decode", decodedFailure.diagnostic)

        val before = server.requestCount
        val inputFailure = limited.unary(
            AccountRole.Main,
            viewMethod,
            ByteArray(200),
            RpcFrameLimits(maxWireBytes = 2_000, maxDecodedBytes = 128),
        ) { it.size } as ApiResult.Failure
        assertEquals(FailureLayer.Protocol, inputFailure.layer)
        assertEquals("rpc-frame-encode", inputFailure.diagnostic)
        assertEquals(before, server.requestCount)
    }

    @Test
    fun descriptorsAreTraceableAndMethodPathMustBeAbsolute() {
        assertTrue(BiliGrpcDescriptors.STATUS.source.contains("PiliPlus"))
        assertTrue(BiliGrpcDescriptors.VIEW_REPLY.fullName.startsWith("bilibili.app.viewunite.v1"))
        assertFailsWith<IllegalArgumentException> {
            RpcMethod("relative/path", BiliGrpcDescriptors.VIEW, BiliGrpcDescriptors.VIEW_REPLY)
        }
        assertFailsWith<IllegalArgumentException> {
            ProtoDescriptor(" ", "source")
        }
    }

    private fun frameLength(frame: ByteArray): Int =
        ((frame[1].toInt() and 0xFF) shl 24) or
            ((frame[2].toInt() and 0xFF) shl 16) or
            ((frame[3].toInt() and 0xFF) shl 8) or
            (frame[4].toInt() and 0xFF)

    private fun frameWith(flag: Int, body: ByteArray): ByteArray {
        val frame = ByteArray(5 + body.size)
        frame[0] = flag.toByte()
        frame[1] = ((body.size ushr 24) and 0xFF).toByte()
        frame[2] = ((body.size ushr 16) and 0xFF).toByte()
        frame[3] = ((body.size ushr 8) and 0xFF).toByte()
        frame[4] = (body.size and 0xFF).toByte()
        body.copyInto(frame, 5)
        return frame
    }
}
