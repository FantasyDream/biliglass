package dev.biliglass.data.archive

import dev.biliglass.data.session.AesGcmCredentialCipher
import kotlinx.coroutines.test.runTest
import okhttp3.Credentials
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class WebDavClientTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun config() = WebDavConfig(
        baseUrl = server.url("/dav/").toString(),
        remotePath = "BiliGlass/settings.zip",
        username = "alice",
        password = "secret-password",
    )

    private fun propfindXml(etag: String = "\"v1\"", length: Long = 123L): String =
        """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:">
  <D:response>
    <D:href>/dav/BiliGlass/settings.zip</D:href>
    <D:propstat>
      <D:prop>
        <D:resourcetype/>
        <D:getcontentlength>$length</D:getcontentlength>
        <D:getetag>$etag</D:getetag>
        <D:getlastmodified>Wed, 21 Oct 2015 07:28:00 GMT</D:getlastmodified>
      </D:prop>
      <D:status>HTTP/1.1 200 OK</D:status>
    </D:propstat>
  </D:response>
</D:multistatus>"""

    @Test
    fun propfindSendsBasicAuthDepthAndParsesResource() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(207).setBody(propfindXml()),
        )
        val client = WebDavClient(config())
        val result = client.propfind("BiliGlass/settings.zip", depth = 0)
        assertTrue(result is WebDavResult.Success)
        val resource = (result as WebDavResult.Success).value!!
        assertEquals("\"v1\"", resource.etag)
        assertEquals(123L, resource.contentLength)
        assertFalse(resource.isCollection)
        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("/dav/BiliGlass/settings.zip", request.path)
        assertEquals("0", request.getHeader("Depth"))
        assertEquals(Credentials.basic("alice", "secret-password", Charsets.UTF_8), request.getHeader("Authorization"))
        assertTrue(request.body.readUtf8().contains("propfind"))
        assertFalse(request.path!!.contains("secret-password"))
    }

    @Test
    fun uploadDetectsConflictAndSendsConditionalOverwrite() = runTest {
        val client = WebDavClient(config())
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml()))
        val conflict = client.upload(payload, overwrite = false)
        assertTrue(conflict is WebDavResult.Conflict)
        assertEquals("\"v1\"", (conflict as WebDavResult.Conflict).remote?.etag)
        assertEquals("MKCOL", server.takeRequest().method)
        assertEquals("PROPFIND", server.takeRequest().method)
        assertEquals(0, server.requestCount - 2)

        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml()))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(201).setHeader("ETag", "\"v2\""))
        val uploaded = client.upload(payload, overwrite = true)
        assertTrue(uploaded is WebDavResult.Success)
        assertEquals("\"v2\"", (uploaded as WebDavResult.Success).value.etag)
        assertEquals("MKCOL", server.takeRequest().method)
        assertEquals("PROPFIND", server.takeRequest().method)
        val putTemp = server.takeRequest()
        assertEquals("PUT", putTemp.method)
        assertTrue(putTemp.path!!.startsWith("/dav/BiliGlass/.settings.zip."))
        assertTrue(putTemp.path!!.endsWith(".upload.tmp"))
        assertEquals("*", putTemp.getHeader("If-None-Match"))
        assertEquals(Credentials.basic("alice", "secret-password", Charsets.UTF_8), putTemp.getHeader("Authorization"))
        assertTrue(putTemp.body.readByteArray().contentEquals(payload))
        val move = server.takeRequest()
        assertEquals("MOVE", move.method)
        assertEquals(putTemp.path, move.path)
        assertEquals(server.url("/dav/BiliGlass/settings.zip").toString(), move.getHeader("Destination"))
        assertEquals("T", move.getHeader("Overwrite"))
        assertEquals(
            "<${server.url("/dav/BiliGlass/settings.zip")}> ([\"v1\"])",
            move.getHeader("If"),
        )
    }

    @Test
    fun uploadFallsBackToDirectPutWhenMoveUnsupported() = runTest {
        val client = WebDavClient(config())
        val payload = byteArrayOf(9, 8, 7)
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml()))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(201).setHeader("ETag", "\"v3\""))
        val uploaded = client.upload(payload, overwrite = true)
        assertTrue(uploaded is WebDavResult.Success)
        assertEquals("\"v3\"", (uploaded as WebDavResult.Success).value.etag)
        server.takeRequest() // MKCOL
        server.takeRequest() // PROPFIND
        server.takeRequest() // temp PUT
        server.takeRequest() // MOVE
        val cleanup = server.takeRequest()
        assertEquals("DELETE", cleanup.method)
        assertTrue(cleanup.path!!.endsWith(".upload.tmp"))
        val direct = server.takeRequest()
        assertEquals("PUT", direct.method)
        assertEquals("/dav/BiliGlass/settings.zip", direct.path)
        assertEquals("\"v1\"", direct.getHeader("If-Match"))
        assertTrue(direct.body.readByteArray().contentEquals(payload))
    }

    @Test
    fun uploadMoveConflictCleansTempAndReportsConflict() = runTest {
        val client = WebDavClient(config())
        val payload = byteArrayOf(4, 5, 6)
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml()))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(412))
        server.enqueue(MockResponse().setResponseCode(204))
        val result = client.upload(payload, overwrite = true)
        assertTrue(result is WebDavResult.Conflict)
        assertEquals("\"v1\"", (result as WebDavResult.Conflict).remote?.etag)
        server.takeRequest()
        server.takeRequest()
        server.takeRequest()
        server.takeRequest()
        assertEquals("DELETE", server.takeRequest().method)
        assertEquals(5, server.requestCount)
    }

    @Test
    fun overwriteRejectsWhenRemoteEtagChangedSinceConflictPrompt() = runTest {
        val client = WebDavClient(config())
        val payload = byteArrayOf(1, 2, 3)
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml(etag = "\"v2\"")))
        val result = client.upload(
            bytes = payload,
            overwrite = true,
            expectedEtag = "\"v1\"",
        )
        assertTrue(result is WebDavResult.Conflict)
        assertEquals("\"v2\"", (result as WebDavResult.Conflict).remote?.etag)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun downloadDeleteAndUnauthorizedResponsesAreMapped() = runTest {
        val client = WebDavClient(config())
        val body = "archive-bytes".encodeToByteArray()
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("ETag", "\"file\"").setBody(String(body)),
        )
        val downloaded = client.download()
        assertTrue(downloaded is WebDavResult.Success)
        val value = (downloaded as WebDavResult.Success).value
        assertTrue(value.bytes.contentEquals(body))
        assertEquals("\"file\"", value.resource.etag)
        assertEquals(dev.biliglass.data.archive.sha256Hex(body), value.sha256)
        assertEquals("GET", server.takeRequest().method)

        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(client.delete() is WebDavResult.Success)
        assertEquals("DELETE", server.takeRequest().method)

        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(client.propfind() is WebDavResult.Unauthorized)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue(client.download() is WebDavResult.NotFound)
    }

    @Test
    fun credentialsAreEncryptedAtRestAndRedactedInToString() = runTest {
        val cipher = AesGcmCredentialCipher { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        val file = File(temporaryFolder.root, "webdav/config.enc")
        val store = WebDavConfigStore(file, cipher)
        val original = config()
        store.save(original)
        val raw = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("secret-password"))
        assertFalse(raw.contains("alice"))
        assertFalse(raw.contains("localhost"))
        val loaded = store.load()!!
        assertEquals(original, loaded)
        assertFalse(loaded.toString().contains("secret-password"))
        assertTrue(loaded.toString().contains("[REDACTED]"))
        store.clear()
        assertFalse(file.exists())
    }

    @Test
    fun moveWithoutEtagRefreshesMetadataFromPropfind() = runTest {
        val client = WebDavClient(config())
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml(etag = "\"v1\"")))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml(etag = "\"v2\"")))
        val uploaded = client.upload(byteArrayOf(1, 2, 3), overwrite = true)
        assertTrue(uploaded is WebDavResult.Success)
        assertEquals("\"v2\"", (uploaded as WebDavResult.Success).value.etag)
        assertEquals(5, server.requestCount)
    }
}
