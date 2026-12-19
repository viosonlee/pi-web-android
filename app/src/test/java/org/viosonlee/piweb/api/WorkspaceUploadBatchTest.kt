package org.viosonlee.piweb.api

import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class WorkspaceUploadBatchTest {
    @Test fun mixedResultsKeepOrderScopeExactBytesAndNeverRetry() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(saved("folder/first.bin"))
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"File already exists: folder/duplicate.bin"}"""))
            server.enqueue(saved("folder/third # + %.bin"))
            val batch = batch(server, "first.bin", "duplicate.bin", "third # + %.bin")
            batch.run()
            assertEquals(listOf(WorkspaceUploadState.SAVED, WorkspaceUploadState.REJECTED, WorkspaceUploadState.SAVED),
                batch.rows.value.map { it.state })
            assertTrue(batch.rows.value[1].detail.orEmpty().contains("未覆盖"))
            assertEquals(listOf("folder/first.bin", null, "folder/third # + %.bin"), batch.rows.value.map { it.savedPath })
            listOf("folder/first.bin", "folder/duplicate.bin", "folder/third # + %.bin").forEachIndexed { i, path ->
                val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                val url = request.requestUrl!!
                assertEquals("PUT", request.method)
                assertEquals("/gateway/api/machines/remote%20machine/projects/p/workspaces/w/file", url.encodedPath)
                assertEquals(path, url.queryParameter("path"))
                assertEquals("false", url.queryParameter("createDirs"))
                assertEquals("false", url.queryParameter("overwrite"))
                assertEquals("application/octet-stream", request.getHeader("Content-Type"))
                assertArrayEquals(byteArrayOf(0, i.toByte(), -1), request.body.readByteArray())
            }
            assertEquals(3, server.requestCount)
            assertTrue(runCatching { batch.run() }.exceptionOrNull() is IllegalStateException)
        }
    }

    @Test fun interruptionKeepsConfirmedFilesAndDoesNotStartPendingFiles() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(saved("folder/a"))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val batch = batch(server, "a", "b", "c")
            val running = launch { batch.run() }
            try {
                withContext(Dispatchers.IO) {
                    assertEquals("folder/a", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.queryParameter("path"))
                    assertEquals("folder/b", server.takeRequest(3, TimeUnit.SECONDS)?.requestUrl?.queryParameter("path"))
                }
                running.cancelAndJoin()
                assertEquals(listOf(WorkspaceUploadState.SAVED, WorkspaceUploadState.UNCONFIRMED,
                    WorkspaceUploadState.NOT_STARTED), batch.rows.value.map { it.state })
                assertEquals(listOf("folder/a", null, null), batch.rows.value.map { it.savedPath })
                assertEquals(2, server.requestCount)
            } finally {
                running.cancelAndJoin()
            }
        }
    }

    @Test fun onlyExactTypedReceiptsConfirmAndRedirectsOrDropsAreNeverFollowedUp() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(saved("unsafe-other-target"))
            server.enqueue(MockResponse().setBody("""{"path":"folder/coerced","created":"true"}"""))
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/never-hit")))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            server.enqueue(MockResponse().setBody(Buffer().writeUtf8(" ".repeat(65_537))))
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"EIO: simulated write error"}"""))
            server.enqueue(saved("folder/final"))
            val names = arrayOf("mismatch", "coerced", "redirect", "dropped", "large", "write-error", "final")
            val batch = batch(server, *names)
            batch.run()
            assertEquals(List(6) { WorkspaceUploadState.UNCONFIRMED } + WorkspaceUploadState.SAVED,
                batch.rows.value.map { it.state })
            assertEquals(listOf("folder/final"), batch.rows.value.mapNotNull { it.savedPath })
            assertEquals(7, server.requestCount)
            assertEquals(names.map { "folder/$it" }, List(7) {
                server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl?.queryParameter("path")
            })
        }
    }

    @Test fun duplicateOrUnsafeDestinationsDoNotBecomeTransfers() {
        assertEquals(listOf("folder/a", "folder/b"), uploadBatchDestinations("folder", listOf("a ", "b")))
        assertThrows(IllegalArgumentException::class.java) { uploadBatchDestinations("folder", listOf("a", " a ")) }
        assertThrows(IllegalArgumentException::class.java) { uploadBatchDestinations("~/external", listOf("x")) }
        assertThrows(IllegalArgumentException::class.java) { uploadBatchDestinations("D:/external", listOf("x")) }
        assertThrows(IllegalArgumentException::class.java) { uploadBatchDestinations("", listOf("D:x")) }
    }

    private fun batch(server: MockWebServer, vararg names: String) =
        WorkspaceUploadBatch(
            PiWebClient(ServerProfile("fixture", server.url("/gateway/").toString(), "pi_auth=fixture"))
                .forMachine("remote machine"), "p", "w", "folder",
            names.mapIndexed { i, name -> WorkspaceUploadSource(name, 3) { ByteArrayInputStream(byteArrayOf(0, i.toByte(), -1)) } },
        )

    private fun saved(path: String) = MockResponse().setBody(org.json.JSONObject().put("path", path).put("created", true).toString())
}
