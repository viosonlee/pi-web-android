package org.viosonlee.piweb.api

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceBinaryUploadTest {
    @Test
    fun workspaceCatalogKeepsScopedDirectoryIncludingExplicitRoot() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"workspaces":[
                    {"id":"root","effectiveConfig":{"uploads":{"defaultFolder":""}}},
                    {"id":"configured","effectiveConfig":{"uploads":{"defaultFolder":"a/b"}}},
                    {"id":"missing","effectiveConfig":{"uploads":{"defaultFolder":false}}}
                ]}
            """.trimIndent()))
            val suggestions = gateway(server).forMachine("remote 1").workspaces("p")
            assertEquals(listOf("", "a/b", null), suggestions.map { it.uploadsFolder })
            assertEquals("/api/machines/remote%201/projects/p/workspaces", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        }
    }

    @Test
    fun opaqueBytesGoToRemoteWorkspaceWithoutOverwriteOrCreatingDirectories() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"path":"folder/file +.json","created":true}"""))
            val client = gateway(server).forMachine("remote 1")
            val input = byteArrayOf(0, 13, 10, -1, -8, 39)
            val sent = mutableListOf<WorkspaceUploadProgress>()

            val saved = client.uploadWorkspaceFile(
                "p/1", "w 2", "folder", "file +.json", input.size.toLong(), false, false,
                { ByteArrayInputStream(input) }, { sent += it },
            )

            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("folder/file +.json", saved)
            assertEquals("PUT", request.method)
            assertEquals(
                "/api/machines/remote%201/projects/p%2F1/workspaces/w%202/file" +
                    "?path=folder%2Ffile%20%2B.json&createDirs=false&overwrite=false",
                request.path,
            )
            assertEquals("application/octet-stream", request.getHeader("Content-Type"))
            assertEquals("pi_auth=example", request.getHeader("Cookie"))
            assertArrayEquals(input, request.body.readByteArray())
            assertEquals(WorkspaceUploadProgress(0, 6), sent.first())
            assertEquals(WorkspaceUploadProgress(6, 6), sent.last())
        }
    }

    @Test
    fun conflictsAreReportedWithoutRetryingAnOverwrite() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"File already exists: old.bin"}"""))
            val client = gateway(server)
            val result = runCatching {
                client.uploadWorkspaceFile("p", "w", "", "old.bin", null, false, false, { ByteArrayInputStream(byteArrayOf(1)) }, {})
            }
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("未覆盖"))
            assertEquals(1, server.requestCount)
            assertEquals("false", server.takeRequest(2, TimeUnit.SECONDS)?.requestUrl?.queryParameter("overwrite"))
        }
    }

    @Test
    fun genericErrorsWithCollisionTextDoNotClaimFileWasNotSaved() = runBlocking {
        MockWebServer().use { server ->
            for (detail in listOf("EIO after write: File already exists: old.bin", "File already exists: different.bin")) {
                server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"$detail"}"""))
                val error = runCatching {
                    gateway(server).uploadWorkspaceFile(
                        "p", "w", "", "old.bin", null, true, false, { ByteArrayInputStream(byteArrayOf(1)) }, {},
                    )
                }.exceptionOrNull()
                assertTrue(error is WorkspaceUploadUnconfirmed)
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun onlyOptedInOverwriteAcceptsAFalseBooleanForTheExactRequestedPath() = runBlocking {
        data class Fixture(val overwrite: Boolean, val reply: String, val accepted: Boolean)
        val fixtures = listOf(
            Fixture(false, """{"path":"reports/a.bin","created":false}""", false),
            Fixture(true, """{"path":"reports/a.bin","created":false}""", true),
            Fixture(true, """{"path":"reports/a.bin","created":true}""", true),
            Fixture(true, """{"path":"reports/a.bin","created":"false"}""", false),
            Fixture(true, """{"path":"reports/other.bin","created":false}""", false),
            Fixture(true, """{"path":"reports/a.bin"}""", false),
        )
        MockWebServer().use { server ->
            for (fixture in fixtures) {
                server.enqueue(MockResponse().setBody(fixture.reply))
                val result = runCatching {
                    gateway(server).uploadWorkspaceFile(
                        "p", "w", "reports", "a.bin", null, false, fixture.overwrite,
                        { ByteArrayInputStream(byteArrayOf(1)) }, {},
                    )
                }
                if (fixture.accepted) assertEquals("reports/a.bin", result.getOrThrow())
                else assertTrue(result.exceptionOrNull() is WorkspaceUploadUnconfirmed)
                val request = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals(fixture.overwrite.toString(), request.requestUrl?.queryParameter("overwrite"))
                assertEquals("reports/a.bin", request.requestUrl?.queryParameter("path"))
            }
            assertEquals(fixtures.size, server.requestCount)
        }
    }

    @Test
    fun optionalGatewayUploadPreferenceFallsBackWithoutFollowingRedirects() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/elsewhere"))
            val client = gateway(server).forMachine("far")
            assertEquals(BUILTIN_UPLOAD_FOLDER, client.gatewayUploadFolder())
            assertEquals(1, server.requestCount)
            assertEquals("/api/config", server.takeRequest(2, TimeUnit.SECONDS)?.path)
        }
    }

    @Test
    fun optionalGatewayUploadPreferenceHasBoundedResponseAndWait() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"effectiveConfig":{"uploads":{"defaultFolder":"custom"}},"ignored":"${"a".repeat(256 * 1024)}"}""",
            ))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val client = gateway(server)
            assertEquals(BUILTIN_UPLOAD_FOLDER, client.gatewayUploadFolder())
            assertEquals(BUILTIN_UPLOAD_FOLDER, kotlinx.coroutines.withTimeout(6_000) { client.gatewayUploadFolder() })
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun cancellationClosesAnActiveChosenStream() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val entered = CountDownLatch(1)
            val closed = CountDownLatch(1)
            val source = object : InputStream() {
                override fun read(): Int {
                    entered.countDown()
                    return if (closed.await(8, TimeUnit.SECONDS)) -1 else error("read never cancelled")
                }
                override fun close() { closed.countDown() }
            }
            val job = launch {
                gateway(server).uploadWorkspaceFile("p", "w", "", "pending.bin", null, false, false, { source }, {})
            }
            try {
                assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
                job.cancelAndJoin()
                assertTrue(withContext(Dispatchers.IO) { closed.await(5, TimeUnit.SECONDS) })
                assertTrue(job.isCancelled)
            } finally {
                if (!job.isCompleted) job.cancelAndJoin()
            }
        }
    }

    @Test
    fun fileNamesCannotEscapeTheChosenDirectory() {
        assertEquals("reports/file.bin", uploadDestination("reports", "file.bin"))
        assertEquals("file.bin", uploadDestination("", "file.bin"))
        for (bad in listOf("./reports", "/reports", "~/reports", "C:/reports", "c:reports", "a//b", "a/b/", "a\\b", "a\u0000b")) {
            assertThrows(IllegalArgumentException::class.java) { uploadDestination(bad, "file.bin") }
        }
        assertThrows(IllegalArgumentException::class.java) { uploadDestination("reports", "../file.bin") }
        assertThrows(IllegalArgumentException::class.java) { uploadDestination("reports", "a\\b") }
        assertThrows(IllegalArgumentException::class.java) { uploadDestination("reports/../other", "file.bin") }
    }

    @Test
    fun reviewOnlyTrimsOuterSpacingAndNeverHidesUnsafeRawPaths() {
        assertEquals("", normalizeUploadReviewDirectory("    "))
        assertEquals("", normalizeUploadReviewDirectory(""))
        assertEquals("Reports/Quarter  Two", normalizeUploadReviewDirectory("  Reports/Quarter  Two   "))
        assertEquals("中文", normalizeUploadReviewDirectory("\u00A0中文\uFEFF"))
        for (bad in listOf("  /reports ", "  ~/reports ", "  C:/reports ", "  ../reports  ",
            " a/../b ", " a//b ", " a/./b ", " a\\b ", " \ta ", "a\n ", " a\u0000b ")) {
            assertThrows(IllegalArgumentException::class.java) { normalizeUploadReviewDirectory(bad) }
        }
    }

    private fun gateway(server: MockWebServer) =
        PiWebClient(ServerProfile("gateway", server.url("/").toString(), "pi_auth=example"))

}
