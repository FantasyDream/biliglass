package dev.biliglass.feature.video.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertFailsWith

class VideoHeatTest {
    @Test
    fun requestsPbpCurveAndNormalizesBucketsByPeak() = runTest {
        val transport = FakeTransport {
            PreviewHttpResponse(
                statusCode = 200,
                contentType = "application/json; charset=utf-8",
                body = """
                    {
                      "modules": [
                        {
                          "name": "pbp",
                          "params": {
                            "data": {
                              "step_sec": 9,
                              "events": {"default": [0, 30, 10, 15]}
                            }
                          }
                        }
                      ]
                    }
                """.trimIndent().encodeToByteArray(),
            )
        }

        val curve = loadVideoHeat(80433022L, 137649199L, "BV1GJ411x7h7", transport)
        assertEquals(9000L, curve.stepMs)
        val samples = curve.samples
        val visible = curve.visible(20_000L)
        assertEquals(3, visible.size)
        assertEquals(listOf(9000L), heatPeaks(visible, 20_000L, curve.stepMs))

        val request = transport.requests.single()
        assertEquals("https", request.scheme)
        assertEquals("bvc.bilivideo.com", request.host)
        assertEquals("/pbp/data", request.encodedPath)
        assertEquals("80433022", request.queryParameter("aid"))
        assertEquals("137649199", request.queryParameter("cid"))
        assertEquals("loader", request.queryParameter("r"))
        assertEquals("BV1GJ411x7h7", request.queryParameter("bvid"))
        assertEquals("https://www.bilibili.com", transport.headers["origin"])
        assertEquals("https://www.bilibili.com/video/BV1GJ411x7h7", transport.headers["referer"])
        assertTrue(transport.headers.getValue("user-agent").startsWith("Mozilla/5.0"))
        assertTrue(transport.maxBytes > 0)

        assertEquals(4, samples.size)
        assertEquals(0f, samples[0], 0.0001f)
        assertEquals(1f, samples[1], 0.0001f)
        assertEquals(1f / 3f, samples[2], 0.0001f)
        assertEquals(0.5f, samples[3], 0.0001f)
    }

    @Test
    fun acceptsDirectAndDataEnvelopePayloads() {
        val direct = """
            {"step_sec":21,"events":{"default":[2.5,5,0]}}
        """.trimIndent().encodeToByteArray()
        val envelope = """
            {"code":0,"data":{"step_sec":2,"events":{"default":[4,1]}}}
        """.trimIndent().encodeToByteArray()

        val directSamples = parseVideoHeatResponse(direct).samples
        assertEquals(3, directSamples.size)
        assertEquals(0.5f, directSamples[0], 0.0001f)
        assertEquals(1f, directSamples[1], 0.0001f)
        assertEquals(0f, directSamples[2], 0.0001f)

        val envelopeSamples = parseVideoHeatResponse(envelope).samples
        assertEquals(2, envelopeSamples.size)
        assertEquals(1f, envelopeSamples[0], 0.0001f)
        assertEquals(0.25f, envelopeSamples[1], 0.0001f)
    }

    @Test
    fun parsesNestedModulesAndStringifiedPbpPayloads() {
        val encodedPayload = """
            {"step_sec":3,"events":{"default":"[2,4]"}}
        """.trimIndent().replace("\"", "\\\"")
        val body = """
            {
              "code": 0,
              "data": {
                "modules": [
                  {
                    "name": "other",
                    "params": {"data": {"step_sec": 1, "events": {"default": [99]}}}
                  },
                  {
                    "name": "pbp",
                    "params": {"data": "$encodedPayload"}
                  }
                ]
              }
            }
        """.trimIndent().encodeToByteArray()

        val curve = parseVideoHeatResponse(body)
        assertEquals(3000L, curve.stepMs)
        assertEquals(listOf(0.5f, 1f), curve.samples)
    }

    @Test
    fun pbpModuleDoesNotFallBackToAnUnrelatedModule() {
        val body = """
            {
              "modules": [
                {
                  "name": "unrelated",
                  "params": {"data": {"step_sec": 1, "events": {"default": [1, 2]}}}
                },
                {
                  "name": "pbp",
                  "params": {"data": {"step_sec": 0, "events": {"default": []}}}
                }
              ]
            }
        """.trimIndent().encodeToByteArray()

        assertTrue(parseVideoHeatResponse(body).samples.isEmpty())
    }

    @Test
    fun returnsEmptyForMissingOrInvalidCurveData() {
        val malformed = listOf(
            "",
            "not-json",
            """{"step_sec":0,"events":{"default":[1]}}""",
            """{"step_sec":-2,"events":{"default":[1]}}""",
            """{"step_sec":2,"events":{"default":[]}}""",
            """{"step_sec":2,"events":{"default":[0,0]}}""",
            """{"step_sec":2,"events":{"default":[1,-1]}}""",
            """{"step_sec":2,"events":{"default":[1,null]}}""",
            """{"step_sec":2}""",
            """{"modules":[]}""",
        )

        malformed.forEach { body ->
            assertTrue("expected empty for $body", parseVideoHeatResponse(body.encodeToByteArray()).samples.isEmpty())
        }
    }

    @Test
    fun invalidIdsNeverCallTransport() = runTest {
        var calls = 0
        val transport = FakeTransport {
            calls += 1
            error("network must not be used")
        }

        assertTrue(loadVideoHeat(0L, 42L, transport).samples.isEmpty())
        assertTrue(loadVideoHeat(42L, 0L, transport).samples.isEmpty())
        assertTrue(loadVideoHeat(-1L, -1L, transport).samples.isEmpty())
        assertEquals(0, calls)
    }

    @Test
    fun httpAndTransportFailuresBecomeEmptyData() = runTest {
        val notFound = FakeTransport {
            PreviewHttpResponse(404, "text/html", byteArrayOf())
        }
        val failure = FakeTransport {
            error("offline")
        }

        assertTrue(loadVideoHeat(42L, 43L, notFound).samples.isEmpty())
        assertTrue(loadVideoHeat(42L, 43L, failure).samples.isEmpty())
    }

    @Test
    fun cancellationIsNotSwallowed() = runTest {
        val transport = FakeTransport {
            throw CancellationException("cancelled")
        }

        assertFailsWith<CancellationException> {
            loadVideoHeat(42L, 43L, transport)
        }
    }

    private class FakeTransport(
        private val responder: suspend (HttpUrl) -> PreviewHttpResponse,
    ) : PreviewHttpTransport {
        val requests = mutableListOf<HttpUrl>()
        var headers: Map<String, String> = emptyMap()
            private set
        var maxBytes: Int = 0
            private set

        override suspend fun get(
            url: HttpUrl,
            headers: Map<String, String>,
            maxBytes: Int,
        ): PreviewHttpResponse {
            requests += url
            this.headers = headers
            this.maxBytes = maxBytes
            return responder(url)
        }
    }
}
