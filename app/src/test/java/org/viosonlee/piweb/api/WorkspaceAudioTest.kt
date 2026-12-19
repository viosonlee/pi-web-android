package org.viosonlee.piweb.api

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceAudioTest {
    private fun manifest(
        items: String = """{"id":"pi-web.audio","pairedResourceVersion":1,"backendRevision":"rev 1+中"}""",
    ) = MockResponse().setBody("""{"plugins":[$items]}""")

    private fun range(start: Long, end: Long, total: Long, bytes: ByteArray) = MockResponse()
        .setResponseCode(206).setBody(Buffer().write(bytes))
        .setHeader("Content-Range", "bytes $start-$end/$total").setHeader("Content-Type", "audio/wav")

    private fun fixture(server: MockWebServer, machine: String = "local") =
        PiWebClient(ServerProfile("fixture", server.url("/nested/base/").toString(), "pi_auth=fixture"))
            .forMachine(machine)

    @Test fun resolvesMediaTypeLikeThePinnedPlugin() {
        assertEquals(listOf("audio/mpeg", "audio/wav", "audio/ogg", "audio/ogg", "audio/mp4", "audio/aac", "audio/flac"),
            listOf("MP3", "wav", "Ogg", "opus", "M4A", "aac", "FLAC").map { workspaceAudioMime("folder/song.$it") })
        assertNull(workspaceAudioMime("folder/song.wav.bin"))
    }

    @Test fun scopedRangesKeepTheGatewayPrefixAndReuseOnlyTheBoundedWindow() = runBlocking {
        MockWebServer().use { server ->
            val total = 190000L
            server.enqueue(manifest())
            server.enqueue(range(0, 0, total, byteArrayOf(1)))
            server.enqueue(range(2, 131073, total, ByteArray(131072) { (it % 127).toByte() }))
            server.enqueue(range(180000, total - 1, total, ByteArray(10000) { 7 }))
            fixture(server, "far machine").workspaceAudioSource("p pi", "w+1", "voice/日本 #+.WAV").use { source ->
                assertEquals(total, source.size())
                val b = ByteArray(9)
                assertEquals(3, source.readAt(2, b, 1, 3))
                assertArrayEquals(byteArrayOf(0, 0, 1, 2, 0, 0, 0, 0, 0), b)
                assertEquals(5, source.readAt(3, b, 0, 5))
                assertEquals(9, source.readAt(180000, b, 0, 9))
                assertTrue(b.all { it == 7.toByte() })
                assertEquals(-1, source.readAt(total, b, 0, b.size))
                assertEquals(0, source.readAt(total, b, 0, 0))
            }
            val init = server.takeRequest()
            assertEquals("/nested/base/api/machines/far%20machine/pi-web-plugins/manifest.json", init.path)
            val reads = List(3) { server.takeRequest() }
            assertEquals(listOf("bytes=0-0", "bytes=2-131073", "bytes=180000-189999"), reads.map { it.getHeader("Range") })
            reads.forEach { req ->
                assertEquals("GET", req.method)
                assertEquals("/nested/base/api/machines/far%20machine/paired-plugin-backends/pi-web.audio/projects/p%20pi/workspaces/w%2B1/resources/audio.read",
                    req.requestUrl!!.encodedPath)
                assertEquals("rev 1+中", req.requestUrl!!.queryParameter("revision"))
                assertEquals("voice/日本 #+.WAV", JSONObject(req.requestUrl!!.queryParameter("input")!!).getString("path"))
                assertEquals("pi_auth=fixture", req.getHeader("Cookie"))
                assertEquals("identity", req.getHeader("Accept-Encoding"))
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun localHasExplicitMachineAndDoesNotFollowARedirect() = runBlocking {
        MockWebServer().use { server ->
            MockWebServer().use { other ->
                server.enqueue(manifest())
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/unexpected")))
                fixture(server).workspaceAudioSource("p", "w", "clip.wav").use { source ->
                    assertTrue(runCatching { source.size() }.exceptionOrNull() is IOException)
                }
                assertEquals("/nested/base/pi-web-plugins/manifest.json", server.takeRequest().path)
                assertTrue(server.takeRequest().path!!.startsWith(
                    "/nested/base/api/machines/local/paired-plugin-backends/pi-web.audio/projects/p/workspaces/w/resources/audio.read?",
                ))
                assertEquals(0, other.requestCount)
            }
        }
    }

    @Test fun wrongVersionDuplicateCapabilityAndUntrustedPathDoNotReachResource() = runBlocking {
        MockWebServer().use { server ->
            val client = fixture(server)
            for (list in listOf(
                """{"id":"pi-web.audio","pairedRequestVersion":1,"backendRevision":"a"}""",
                """{"id":"pi-web.audio","pairedResourceVersion":1,"backendRevision":"a"},{"id":"pi-web.audio","pairedResourceVersion":1,"backendRevision":"b"}""",
            )) {
                server.enqueue(manifest(list))
                assertTrue(runCatching { client.workspaceAudioSource("p", "w", "clip.wav") }.isFailure)
            }
            assertTrue(runCatching { client.workspaceAudioSource("p", "w", "../outside.wav") }.isFailure)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun malformedResponsesNeverBecomeDecoderBytes() = runBlocking {
        MockWebServer().use { server ->
            val rejected = listOf(
                MockResponse().setResponseCode(200).setBody("unbounded"),
                range(1, 1, 10, byteArrayOf(1)),
                range(0, 0, 0, byteArrayOf(1)),
                range(0, 0, 5, byteArrayOf(1)).setHeader("Content-Type", "text/html"),
                range(0, 0, 5, byteArrayOf(1)).setHeader("Content-Encoding", "gzip"),
                range(0, 0, 5, byteArrayOf(1, 2)),
                MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */0"),
            )
            for (bad in rejected) {
                server.enqueue(manifest())
                server.enqueue(bad)
                fixture(server).workspaceAudioSource("p", "w", "clip.wav").use { source ->
                    assertTrue(runCatching { source.size() }.exceptionOrNull() is IOException)
                }
            }
            server.enqueue(manifest())
            server.enqueue(range(0, 0, 5, byteArrayOf(1)))
            server.enqueue(range(1, 4, 6, byteArrayOf(1, 2, 3, 4)))
            fixture(server).workspaceAudioSource("p", "w", "clip.wav").use { source ->
                val into = ByteArray(5) { 99 }
                assertEquals(5L, source.size())
                assertTrue(runCatching { source.readAt(1, into, 0, 5) }.exceptionOrNull() is IOException)
                assertTrue(into.all { it == 99.toByte() })
            }
        }
    }

    @Test fun closeCancelsAnInflightRangeAndRejectsFurtherReads() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(manifest())
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val source = fixture(server).workspaceAudioSource("p", "w", "clip.wav")
            val worker = Executors.newSingleThreadExecutor()
            try {
                val blocked = worker.submit<Boolean> { runCatching { source.size() }.exceptionOrNull() is IOException }
                assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("bytes=0-0", server.takeRequest(2, TimeUnit.SECONDS)?.getHeader("Range"))
                source.close()
                source.close()
                assertTrue(blocked.get(2, TimeUnit.SECONDS))
                assertTrue(runCatching { source.size() }.exceptionOrNull() is IOException)
            } finally {
                source.close()
                worker.shutdownNow()
            }
        }
    }
}
