package org.viosonlee.piweb.ui

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.viosonlee.piweb.api.ServerProfile

class UpdateFeedTest {
    @get:Rule val tmp = TemporaryFolder()
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val tls = HandshakeCertificates.Builder().heldCertificate(cert).addTrustedCertificate(cert.certificate).build()
    private val server = MockWebServer().apply {
        // setChunkedBody encodes HTTP/1.1 chunk frames. HTTP/2 has its own DATA framing.
        protocols = listOf(Protocol.HTTP_1_1)
        useHttps(tls.sslSocketFactory(), false)
    }
    private val http = OkHttpClient.Builder().sslSocketFactory(tls.sslSocketFactory(), tls.trustManager).build()
    private val profile = ServerProfile("gateway", server.url("/nested").toString(), "pi_auth=fixture")
    private val workspace = UpdateWorkspace(profile.baseUrl, "remote host", "p", "w")
    private val privateFeed = UpdateFeed(workspace, profile, http)
    private val publicFeed = UpdateFeed(null, profile, http)
    private val url = server.url("/latest.json").toString()
    private val apk = server.url("/pi.apk").toString()
    private val digest = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val manifest = """{"tag_name":"v0.3.3-10","assets":[{"name":"pi-web-android-10.apk","browser_download_url":"$apk","digest":"$digest"}]}"""

    @After fun close() = server.shutdown()

    @Test fun privateWorkspacePinsOriginMachineAndFileIgnoringAssetLinks() = runBlocking {
        assertEquals(workspace, UpdateWorkspace.decode(workspace.encode()))
        server.enqueue(MockResponse().setBody(manifest.replace(apk, "https://other.test/malicious.apk")))
        server.enqueue(MockResponse().setChunkedBody("abc", 1))
        val info = (privateFeed.checkForUpdateResult("", 9) as UpdateResult.Available).info
        var verified = false
        val file = privateFeed.downloadApk(tmp.root, info, { verified = it.readText() == "abc" }, {})
        assertTrue(verified)
        assertEquals("abc", file.readText())
        for (name in listOf("latest.json", "pi-web-android-10.apk")) {
            val request = server.takeRequest()
            assertEquals("/nested/api/machines/remote%20host/projects/p/workspaces/w/file/preview?path=pi-web-updates%2F$name&download=1", request.path)
            assertEquals(profile.cookie, request.getHeader("Cookie"))
        }
    }

    @Test fun switchingGatewayOrReceivingRedirectNeverForwardsCredentials() = runBlocking {
        val switched = UpdateFeed(workspace, profile.copy(baseUrl = "https://other.test"), http)
        assertTrue(switched.checkForUpdateResult("", 9) is UpdateResult.Failed)
        assertEquals(0, server.requestCount)
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", apk))
        assertTrue(privateFeed.checkForUpdateResult("", 9) is UpdateResult.Failed)
        assertEquals(1, server.requestCount)
    }

    @Test fun externalSourceNeverGetsLoginAndCorruptDownloadsAreDeletedBeforeInstall() = runBlocking {
        server.enqueue(MockResponse().setBody(manifest))
        server.enqueue(MockResponse().setBody("corrupt"))
        val info = (publicFeed.checkForUpdateResult(url, 9) as UpdateResult.Available).info
        val error = runCatching { publicFeed.downloadApk(tmp.root, info, { fail() }, {}) }.exceptionOrNull()
        assertEquals("安装包摘要不匹配", error?.message)
        assertTrue(tmp.root.walk().none { it.isFile })
        repeat(2) { assertNull(server.takeRequest().getHeader("Cookie")) }
    }

    @Test fun errorsCannotMasqueradeAsUpToDate() = runBlocking {
        assertEquals(UpdateResult.Disabled, publicFeed.checkForUpdateResult("", 9))
        for (bad in listOf("http://host/", "https://u:p@host/", "$url?token=test", "$url#fragment")) {
            assertTrue(publicFeed.checkForUpdateResult(bad, 9) is UpdateResult.Failed)
        }
        assertEquals(0, server.requestCount)
        for (bad in listOf(MockResponse().setResponseCode(404), MockResponse().setBody(""),
            MockResponse().setBody("""{"tag_name":"10"}"""), MockResponse().setBody("""{"tag_name":"v0.3.3-10"}"""),
            MockResponse().setBody(manifest.replace(apk, "http://invalid.test/")))) {
            server.enqueue(bad)
            assertTrue(publicFeed.checkForUpdateResult(url, 9) is UpdateResult.Failed)
        }
        server.enqueue(MockResponse().setBody(manifest))
        assertEquals(UpdateResult.UpToDate, publicFeed.checkForUpdateResult(url, 10))
    }

    @Test fun refuseUnrelatedUnsignedMismatchedOrDowngradedPackages() {
        val installed = ApkIdentity("org.viosonlee.piweb", 9, setOf("test"))
        val next = installed.copy(code = 10)
        verifyUpgrade(installed, next, 10)
        for (bad in listOf(next.copy(name = "other"), next.copy(signers = setOf("different")),
            next.copy(signers = emptySet()), next.copy(code = 11), installed)) {
            assertThrows(IllegalStateException::class.java) { verifyUpgrade(installed, bad, 10) }
        }
        assertThrows(IllegalStateException::class.java) { verifyUpgrade(installed, installed, 9) }
    }
}
