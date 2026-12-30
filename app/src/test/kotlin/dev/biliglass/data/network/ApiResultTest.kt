package dev.biliglass.data.network

import dev.biliglass.data.common.DomainError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiResultTest {
    private val parser = ApiEnvelopeParser()

    @Test
    fun httpStatusMapsToLayeredDomainErrors() {
        assertTrue(BilibiliErrorMapper.mapHttp(401) is DomainError.LoginExpired)
        assertTrue(BilibiliErrorMapper.mapHttp(403) is DomainError.Permission)
        assertEquals("http-404", (BilibiliErrorMapper.mapHttp(404) as DomainError.Unavailable).code)
        assertTrue(BilibiliErrorMapper.mapHttp(412) is DomainError.Verification)
        assertTrue(BilibiliErrorMapper.mapHttp(429) is DomainError.RateLimited)
        assertTrue(BilibiliErrorMapper.mapHttp(408) is DomainError.Timeout)
        val server = BilibiliErrorMapper.mapHttp(503) as DomainError.ProtocolFailure
        assertTrue(server.retryable)
        assertEquals("http-503", server.diagnosticId)
    }

    @Test
    fun businessCodesMapWithDiagnosticsAndPreserveMessage() {
        assertTrue(BilibiliErrorMapper.mapBusiness(-101, "账号未登录") is DomainError.LoginExpired)
        assertTrue(BilibiliErrorMapper.mapBusiness(-352, null) is DomainError.Verification)
        assertTrue(BilibiliErrorMapper.mapBusiness(-509, null) is DomainError.RateLimited)
        assertTrue(BilibiliErrorMapper.mapBusiness(-799, null) is DomainError.RateLimited)
        assertTrue(BilibiliErrorMapper.mapBusiness(62002, "稿件不可见") is DomainError.Unavailable)
        val unknown = BilibiliErrorMapper.mapBusiness(-12345, null) as DomainError.BusinessRejected
        assertEquals("bili:-12345", unknown.diagnosticId)
        assertTrue(unknown.message.contains("-12345"))
        val withMessage = BilibiliErrorMapper.mapBusiness(-12345, "自定义错误") as DomainError.BusinessRejected
        assertEquals("自定义错误", withMessage.message)
        assertEquals("bili:-12345", withMessage.diagnosticId)
    }

    @Test
    fun transportExceptionsMapToOfflineTimeoutOrProtocolFailure() {
        assertTrue(BilibiliErrorMapper.mapTransport(java.net.UnknownHostException()) is DomainError.Offline)
        assertTrue(BilibiliErrorMapper.mapTransport(java.net.SocketTimeoutException()) is DomainError.Timeout)
        assertTrue(BilibiliErrorMapper.mapTransport(java.io.InterruptedIOException()) is DomainError.Timeout)
        assertTrue(BilibiliErrorMapper.mapTransport(javax.net.ssl.SSLHandshakeException("x")) is DomainError.Offline)
        assertEquals("IllegalStateException", BilibiliErrorMapper.mapTransport(IllegalStateException()).diagnosticId)
    }

    @Test
    fun envelopeParserSeparatesSuccessBusinessEmptyAndProtocolFailures() {
        val success = parser.parse("""{"code":0,"message":"0","data":{"x":1}}""")
        assertTrue(success is ApiResult.Success)
        assertEquals(0, (success as ApiResult.Success).businessCode)
        assertTrue(success.value.data != null)

        val nullAllowed = parser.parse("""{"code":0,"data":null}""", allowNullData = true)
        assertTrue(nullAllowed is ApiResult.Success)
        val nullRejected = parser.parse("""{"code":0,"data":null}""", allowNullData = false)
        val nullFailure = nullRejected as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, nullFailure.layer)
        assertEquals("empty-data", nullFailure.diagnostic)

        val empty = parser.parse("  \n")
        val emptyFailure = empty as ApiResult.Failure
        assertEquals(FailureLayer.EmptyResponse, emptyFailure.layer)
        assertEquals("empty-response", emptyFailure.diagnostic)

        val invalidJson = parser.parse("{not-json") as ApiResult.Failure
        assertEquals(FailureLayer.Protocol, invalidJson.layer)
        assertEquals("invalid-json", invalidJson.diagnostic)

        val missingCode = parser.parse("""{"message":"0"}""") as ApiResult.Failure
        assertEquals("missing-code", missingCode.diagnostic)

        val business = parser.parse("""{"code":-101,"message":"账号未登录","data":null}""") as ApiResult.Failure
        assertEquals(FailureLayer.Business, business.layer)
        assertEquals(-101, business.businessCode)
        assertTrue(business.error is DomainError.LoginExpired)
        assertEquals("账号未登录", business.error.message)

        val stringCode = parser.parse("""{"code":"0","data":{}}""")
        assertTrue(stringCode is ApiResult.Success)

        val resultOnly = parser.parse("""{"code":0,"result":{"season_id":9}}""", allowNullData = false)
        assertTrue(resultOnly is ApiResult.Success)
        assertTrue((resultOnly as ApiResult.Success).value.data != null)
    }

    @Test
    fun exactLongHelperRejectsFloatAndExponentNotation() {
        val json = Json.parseToJsonElement("9007199254740993") as JsonPrimitive
        assertEquals(9007199254740993L, json.asExactLong())
        assertEquals(9007199254740993L, (Json.parseToJsonElement("\"9007199254740993\"") as JsonPrimitive).asExactLong())
        assertNull((Json.parseToJsonElement("9007199254740992.0") as JsonPrimitive).asExactLong())
        assertNull((Json.parseToJsonElement("1e3") as JsonPrimitive).asExactLong())
        assertNull((Json.parseToJsonElement("1.5") as JsonPrimitive).asExactLong())
    }

    @Test
    fun redactionHidesCookiesAuthorizationAndSignedQueryParameters() {
        val redactedUrl = Redaction.redactUrl(
            "https://user:pass@api.example.invalid/path?sign=topsecret&token=tok123&access_key=key456&foo=visible&mid=1001",
        )
        listOf("topsecret", "tok123", "key456", "user:pass").forEach {
            assertFalse(redactedUrl.contains(it))
        }
        assertTrue(redactedUrl.contains("sign=[REDACTED]"))
        assertTrue(redactedUrl.contains("foo=visible"))
        assertTrue(redactedUrl.contains("mid=1001"))

        val headers = Redaction.redactHeaders(
            listOf(
                "Cookie" to "SESSDATA=secret-cookie",
                "Authorization" to "identify_v1 secret-token",
                "x-bili-metadata-bin" to "secret-metadata",
                "User-Agent" to "agent",
            ),
        )
        val joined = headers.joinToString(" ")
        listOf("secret-cookie", "secret-token", "secret-metadata").forEach {
            assertFalse(joined.contains(it))
        }
        assertTrue(joined.contains("Cookie=[REDACTED]"))
        assertTrue(joined.contains("User-Agent=agent"))

        val formatted = Redaction.formatError(
            method = "GET",
            url = "https://api.example.invalid/x?sign=topsecret",
            status = 500,
            headers = listOf("Cookie" to "SESSDATA=secret-cookie"),
            diagnosticId = "http-500",
        )
        assertFalse(formatted.contains("topsecret"))
        assertFalse(formatted.contains("secret-cookie"))
        assertTrue(formatted.contains("sign=[REDACTED]"))
        assertTrue(formatted.contains("Cookie=[REDACTED]"))
    }
}
