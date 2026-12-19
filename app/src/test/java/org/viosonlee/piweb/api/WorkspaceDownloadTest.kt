package org.viosonlee.piweb.api

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WorkspaceDownloadTest {
    @Test fun downloadsExactBytesThroughScopedAttachmentRoute() = runBlocking {
        MockWebServer().use { server ->
            val scratch = File.createTempFile("workspace-test-", ".tmp")
            try {
                val bytes = byteArrayOf(0, 0x7f, 0xff.toByte())
                server.enqueue(MockResponse().setHeader("Content-Disposition", "attachment; filename=fixture.bin")
                    .setBody(Buffer().write(bytes)))
                val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=fixture"))
                    .forMachine("remote / one")
                val progress = mutableListOf<WorkspaceDownloadProgress>()
                assertEquals(3L, client.downloadWorkspaceFile("p / one", "w 1", "files/a b+#.bin", scratch, progress::add))
                assertArrayEquals(bytes, scratch.readBytes())
                assertEquals(WorkspaceDownloadProgress(0, 3), progress.first())
                assertEquals(WorkspaceDownloadProgress(3, 3), progress.last())
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("pi_auth=fixture", request.getHeader("Cookie"))
                assertEquals("identity", request.getHeader("Accept-Encoding"))
                assertEquals("/api/machines/remote%20%2F%20one/projects/p%20%2F%20one/workspaces/w%201/file/preview",
                    request.requestUrl?.encodedPath)
                assertEquals("files/a b+#.bin", request.requestUrl?.queryParameter("path"))
                assertEquals("1", request.requestUrl?.queryParameter("download"))
            } finally {
                scratch.delete()
            }
        }
    }

    @Test fun refusesRedirectPreviewAndInterruptedContentWithoutLeavingAScratchFile() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { outside ->
                val client = PiWebClient(ServerProfile("test", server.url("/").toString(), "pi_auth=fixture"))
                val responses = listOf(
                    MockResponse().setResponseCode(302).setHeader("Location", outside.url("/auth")),
                    MockResponse().setBody("not an attachment"),
                    MockResponse().setHeader("Content-Disposition", "attachment")
                        .setBody("x".repeat(512 * 1024)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
                )
                for (response in responses) {
                    val scratch = File.createTempFile("workspace-test-", ".tmp")
                    try {
                        server.enqueue(response)
                        assertTrue(runCatching { client.downloadWorkspaceFile("p", "w", "a", scratch) {} }
                            .exceptionOrNull() is PiWebException)
                        assertFalse(scratch.exists())
                    } finally {
                        scratch.delete()
                    }
                }
                assertEquals(0, outside.requestCount)
                val request = server.takeRequest()
                assertEquals("/api/machines/local/projects/p/workspaces/w/file/preview", request.requestUrl?.encodedPath)
            }
        }
    }

    @Test fun cancellationNeverReturnsASavableFile() = runBlocking {
        MockWebServer().use { server ->
            val scratch = File.createTempFile("workspace-test-", ".tmp")
            try {
                server.enqueue(MockResponse().setHeadersDelay(2, TimeUnit.SECONDS)
                    .setHeader("Content-Disposition", "attachment").setBody("delayed"))
                val client = PiWebClient(ServerProfile("test", server.url("/").toString(), ""))
                val download = async { client.downloadWorkspaceFile("p", "w", "a", scratch) {} }
                assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(3, TimeUnit.SECONDS) })
                download.cancelAndJoin()
                assertTrue(download.isCancelled)
                // The caller owns the scratch file if cancellation arrived before the callback completed.
                if (scratch.exists()) assertEquals(0, scratch.length())
            } finally {
                scratch.delete()
            }
        }
    }
}
