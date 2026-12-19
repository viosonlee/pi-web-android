package org.viosonlee.piweb.api

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.ui.toggleRelayDirectory

class WorkspaceRelaysTest {
    private val root = ".pi-web/relays"

    @Test fun manifestIsMachineScopedAndAbsenceIsNotAnErrorOrAFileRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(response("""{"plugins":[{"id":"different"}]}"""))
            server.enqueue(response("""{"error":"Path does not exist"}""").setResponseCode(403))
            assertNull(client(server).workspaceRelays("p", "w"))
            val noPermission = runCatching { client(server).workspaceRelays("p", "w") }.exceptionOrNull()
            assertTrue(noPermission is IOException && noPermission.message.orEmpty().contains("HTTP 403"))
            assertEquals(2, server.requestCount)
            repeat(2) {
                val request = server.takeRequest()
                assertEquals("/gateway/api/machines/far%20one/pi-web-plugins/manifest.json", request.path)
                assertEquals("GET", request.method)
            }
        }
    }

    @Test fun rootMissingVersusForbiddenRedirectAndUnknownFailureAreDistinct() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(manifest())
            server.enqueue(response("""{"error":"Path does not exist"}""").setResponseCode(400))
            server.enqueue(response("""{"error":"Path is not a directory"}""").setResponseCode(400))
            server.enqueue(response("""{"error":"Path does not exist"}""").setResponseCode(403))
            server.enqueue(response("""{"error":"Unknown workspace"}""").setResponseCode(404))
            server.enqueue(response("").setResponseCode(302).setHeader("Location", "/different-scope"))
            val api = requireNotNull(client(server, "local").workspaceRelays("p", "w"))
            repeat(2) { assertEquals(RelayIndex(emptyList(), false), api.index()) }
            for (status in listOf(403, 404, 302)) {
                val error = runCatching { api.index() }.exceptionOrNull()
                assertTrue(error is IOException && error.message.orEmpty().contains("HTTP $status"))
            }
            assertEquals(6, server.requestCount)
            assertEquals("/gateway/pi-web-plugins/manifest.json", server.takeRequest().path)
        }
    }

    @Test fun orderingScopeAndOnlyListedRegularDocumentsWithLiteralContent() = runBlocking {
        MockWebServer().use { server ->
            val stamp = "2026-12-09T14:45:00.000Z"
            val packet = "$root/Alpha + 日本"
            server.enqueue(manifest())
            server.enqueue(listing(root,
                entry(root, "Beta", "directory", stamp),
                entry(root, "old", "directory", "2026-11-01T01:00:00Z"),
                entry(root, "Alpha + 日本", "directory", stamp),
                entry(root, "invalid date", "directory", "absent"),
                entry(root, "notes.md", "file"),
                entry(root, "symlink", "symlink"),
                entry(root, "foreign", "directory").put("path", "notes/foreign"),
            ))
            server.enqueue(listing(packet,
                entry(packet, "log.md", "file"),
                entry(packet, "extra.md", "file"),
                entry(packet, "charter.md", "file"),
                entry(packet, "nested", "directory"),
                entry(packet, "status.md", "file"),
                entry(packet, "operations.md", "file"),
                entry(packet, "linked", "symlink"),
                entry(packet, "typeless", "file").also { it.remove("type") },
                entry(packet, "..", "directory"),
                entry(packet, "ambiguous", "directory"),
                entry(packet, "ambiguous", "symlink"),
            ))
            server.enqueue(listing("$packet/nested",
                entry("$packet/nested", "status.md", "file"),
                entry("$packet/nested", "aaa.txt", "file"),
            ))
            server.enqueue(document("$packet/status.md", "<script>never executed</script>", truncated = true))
            server.enqueue(document("$packet/log.md", "opaque", binary = true))
            server.enqueue(response("""{"error":"Path does not exist"}""").setResponseCode(400))
            server.enqueue(document("$packet/incorrect.md", "mismatch"))
            val api = requireNotNull(client(server).workspaceRelays("p π", "w+1"))
            val index = api.index()
            assertEquals(listOf("Alpha + 日本", "Beta", "old", "invalid date"), index.packets.map { it.name })
            assertTrue(index.partial)
            val tree = api.documents(index.packets.first())
            assertTrue(tree.partial)
            assertEquals(listOf("status.md", "charter.md", "operations.md", "log.md", "extra.md", "aaa.txt", "status.md"),
                tree.files.map { it.name }.toList())
            assertTrue(runCatching { api.read(tree, "$packet/linked") }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { api.read(tree, "notes/private.md") }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(RelayDocument("<script>never executed</script>", false, true), api.read(tree, "$packet/status.md"))
            assertEquals(RelayDocument("", true, false), api.read(tree, "$packet/log.md"))
            assertTrue(runCatching { api.read(tree, "$packet/status.md") }.exceptionOrNull() is MissingRelayPath)
            assertTrue(runCatching { api.read(tree, "$packet/status.md") }.exceptionOrNull() is IOException)
            assertEquals(8, server.requestCount)
            server.takeRequest()
            val expected = listOf(root, packet, "$packet/nested", "$packet/status.md", "$packet/log.md",
                "$packet/status.md", "$packet/status.md")
            expected.forEachIndexed { i, path ->
                val req = server.takeRequest()
                assertEquals("GET", req.method)
                assertEquals("pi_auth=fixture", req.getHeader("Cookie"))
                assertEquals("/gateway/api/machines/far%20one/projects/p%20%CF%80/workspaces/w%2B1/" +
                    if (i < 3) "tree" else "file", req.requestUrl!!.encodedPath)
                assertEquals(path, req.requestUrl!!.queryParameter("path"))
                if (i < 3) assertEquals("full", req.requestUrl!!.queryParameter("metadata"))
            }
        }
    }

    @Test fun walkStopsAtDepthFiveTwoHundredDocumentsAndFiftyChildListings() = runBlocking {
        MockWebServer().use { server ->
            val packet = "$root/packet"
            val paths = mutableListOf<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl?.queryParameter("path") ?: return manifest()
                    synchronized(paths) { paths.add(path) }
                    return when {
                        path == root -> listing(root, entry(root, "packet", "directory"))
                        path == packet -> listing(packet, *(
                            (0..200).map { entry(packet, "file%03d.md".format(it), "file") } +
                                (0..55).map { entry(packet, "d%02d".format(it), "directory") }
                            ).toTypedArray())
                        path.startsWith("$packet/d00") -> listing(path, entry(path, "more", "directory"))
                        path == "$packet/d01" -> response("""{"error":"no permission"}""").setResponseCode(403)
                        else -> listing(path)
                    }
                }
            }
            val api = requireNotNull(client(server).workspaceRelays("p", "w"))
            val result = api.documents(api.index().packets.single())
            assertEquals(200, result.files.count())
            assertTrue(result.partial)
            assertTrue("$packet/d00/more/more/more/more" in paths)
            assertFalse("$packet/d00/more/more/more/more/more" in paths)
            assertEquals(50, synchronized(paths) { paths.count { it.startsWith("$packet/") } })
            assertEquals(56, result.nodes.count { it.directory })
        }
    }

    @Test fun folderSelectionCollapsesOnlySiblingsAndTheirDescendants() {
        val prior = setOf("relay/a", "relay/a/child", "relay/a/child/old")
        assertEquals(setOf("relay/a", "relay/a/sibling"), toggleRelayDirectory(prior, "relay/a/sibling"))
        assertEquals(setOf("relay/b"), toggleRelayDirectory(prior, "relay/b"))
        assertEquals(setOf("relay/a"), toggleRelayDirectory(prior, "relay/a/child"))
    }

    private fun client(server: MockWebServer, machine: String = "far one") =
        PiWebClient(ServerProfile("fixture", server.url("/gateway/").toString(), "pi_auth=fixture")).forMachine(machine)
    private fun manifest() = response("""{"plugins":[{"id":"relays"}]}""")
    private fun response(body: String) = MockResponse().setBody(body)
    private fun entry(parent: String, name: String, type: String, stamp: String? = null) =
        JSONObject().put("name", name).put("path", "$parent/$name").put("type", type).put("modifiedAt", stamp)
    private fun listing(path: String, vararg entries: JSONObject) =
        response(JSONObject().put("path", path).put("entries", JSONArray(entries.toList())).put("truncated", false).toString())
    private fun document(path: String, text: String, binary: Boolean = false, truncated: Boolean = false) =
        response(JSONObject().put("path", path).put("content", text).put("truncated", truncated).put("binary", binary).toString())
}
