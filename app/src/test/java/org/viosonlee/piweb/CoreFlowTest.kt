package org.viosonlee.piweb

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.api.*

class CoreFlowTest {
    private val token = "a".repeat(64)
    private val session = SessionInfo("s", "/repo x", null, "", "", 0, "", false)

    @Test fun loginKeepsNestedDeploymentAndUsesCredentialOrigin() {
        assertEquals("https://new.test", normalizeBaseUrl("https://old.test", "https://new.test/login/$token"))
        assertEquals("https://new.test", normalizeBaseUrl("https://old.test", "HTTPS://new.test/?token=$token"))
        assertEquals("https://host.test/pi/web", normalizeBaseUrl("https://host.test/pi/web/", token))
        assertEquals("pi_auth=$token", normalizeCookie(token.chunked(32).joinToString("\n")))
        assertEquals("", normalizeCookie("a".repeat(65)))
        assertEquals("", normalizeBaseUrl("https://old.test", "https:/new.test/$token"))
        assertEquals("", normalizeBaseUrl("https://old.test", "https://one.test https://two.test/$token"))
    }

    @Test fun remotePdfPreviewUsesGatewayAndRejectsOversizedChunkedData() = runBlocking {
        MockWebServer().use { server ->
            val client = client(server)
            server.enqueue(MockResponse().setBody("""{"mediaType":"pdf","binary":true}"""))
            server.enqueue(MockResponse().setBody("%PDF-1.4"))
            server.enqueue(MockResponse().setChunkedBody("123456789", 3))
            val path = "doc/a +.pdf"
            assertEquals("pdf", client.readFile("p", "w", path).mediaType)
            assertEquals("%PDF-1.4", client.filePreviewBytes("p", "w", path, 8).decodeToString())
            assertTrue(runCatching { client.filePreviewBytes("p", "w", path, 8) }.exceptionOrNull() is PiWebException)
            for (op in listOf("file", "file/preview", "file/preview")) {
                val request = server.takeRequest()
                assertEquals("/pi/api/machines/far/projects/p/workspaces/w/$op?path=doc%2Fa+%2B.pdf", request.path)
                assertEquals("pi_auth=$token", request.getHeader("Cookie"))
            }
        }
    }

    @Test fun remoteTerminalHandshakeAndEscapedInputStayWithinPeerLimit() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"plugins":[{"id":"pi-web.terminal","backendRevision":"rev"}]}"""))
            val frames = LinkedBlockingQueue<JSONObject>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val frame = JSONObject(text)
                    frames.add(frame)
                    if (frame.getString("kind") == "open") webSocket.send("""{"version":1,"kind":"ready"}""")
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }
            }))
            val connection = TerminalApi(client(server), "p", "w").attach("t", onOutput = {}, onExit = {}, onError = {}, onClosed = {})
            try {
                val input = "\u001b".repeat(16000) + "中文🌲".repeat(500)
                assertTrue(connection.sendInput(input))
                assertEquals("rev", frames.poll(4, TimeUnit.SECONDS)?.getString("revision"))
                assertEquals("/pi/api/machines/far/pi-web-plugins/manifest.json", server.takeRequest().path)
                val request = server.takeRequest()
                assertEquals("/pi/api/machines/far/paired-plugin-backends/pi-web.terminal/projects/p/workspaces/w/channels/terminal.attach", request.path)
                assertEquals("pi_auth=$token", request.getHeader("Cookie"))
                val restored = StringBuilder()
                while (restored.length < input.length) {
                    val data = checkNotNull(frames.poll(4, TimeUnit.SECONDS)).getJSONObject("data")
                    assertTrue(data.toString().toByteArray().size <= 65536)
                    restored.append(data.getString("data"))
                }
                assertEquals(input, restored.toString())
            } finally {
                connection.close()
            }
        }
    }

    private fun client(server: MockWebServer) =
        PiWebClient(ServerProfile("gateway", server.url("/pi/").toString(), "pi_auth=$token")).forMachine("far")

    @Test fun chatReadsTextAndBinaryEventsAndReportsDisconnectOnce() {
        MockWebServer().use { server ->
            val events = LinkedBlockingQueue<String>()
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"type":"assistant.delta","text":"one","seq":8}""")
                    webSocket.send("""{"type":"assistant.delta","text":"two","seq":9}""".encodeUtf8())
                    webSocket.close(1000, "reconnect")
                }
            }))
            client(server).sessionEvents(session, onEvent = { events.add(it.getString("text")) }, onClosed = { events.add("closed") })
            assertEquals(listOf("one", "two", "closed"), List(3) { events.poll(3, TimeUnit.SECONDS) })
            assertNull(events.poll(200, TimeUnit.MILLISECONDS))
            val request = server.takeRequest()
            assertEquals("/pi/api/machines/far/sessions/s/events?cwd=%2Frepo+x&media=reference", request.path)
            assertEquals("pi_auth=$token", request.getHeader("Cookie"))
        }
    }

    @Test fun snapshotReplayMergesPartialAndDoesNotRepeatDeltasAfterReconnect() {
        val messages = mutableListOf(ChatMessage("assistant", listOf(ChatPart(PartKind.TEXT, "seed")), streamId = "id"))
        val replay = SessionReplay(3) { event ->
            appendDelta(messages, PartKind.TEXT, event.getString("text"), "id")
        }
        fun delta(text: String, seq: Int?) = JSONObject().put("text", text).put("seq", seq)
        replay.receive(delta("old", 4))
        replay.receive(delta(" more", 5))
        replay.receive(delta("!", null))
        assertFalse(replay.receive(delta("overflow", 6)))
        replay.join(4)
        replay.receive(delta("duplicate", 5))
        replay.receive(delta(" end", 6))
        assertEquals("seed more! end", messages.single().plainText)
        applyFinalMessage(messages, JSONObject("""{"role":"assistant","streamId":"id","content":"final"}"""))
        assertEquals("final", messages.single().plainText)
    }

    @Test fun nestedGatewayRoutesLoginProjectsPromptAndAbortToSelectedMachine() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[{"id":"p","name":"project"}]"""))
            server.enqueue(MockResponse().setBody("""{"workspaces":[{"id":"w","path":"/repo x"}]}"""))
            server.enqueue(MockResponse().setBody("""[{"id":"s","cwd":"/repo x"}]"""))
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(401))
            val base = normalizeBaseUrl(server.url("/pi/").toString(), token)
            val client = PiWebClient(ServerProfile("gateway", base, normalizeCookie(token))).forMachine("far")
            val project = client.projects().single()
            val workspace = client.workspaces(project.id).single()
            val selected = client.sessions(workspace.path).single()
            client.prompt(selected, "hello")
            client.abort(selected)
            val denied = runCatching { client.projects() }.exceptionOrNull()
            assertTrue(denied is PiWebException && denied.message.orEmpty().contains("401"))
            val routes = listOf("projects", "projects/p/workspaces", "sessions?cwd=%2Frepo+x",
                "sessions/s/prompt", "sessions/s/abort", "projects")
            for (route in routes) {
                val request = server.takeRequest()
                assertEquals("/pi/api/machines/far/$route", request.path)
                assertEquals("pi_auth=$token", request.getHeader("Cookie"))
                if (route.endsWith("prompt") || route.endsWith("abort")) {
                    assertEquals("POST", request.method)
                    val body = JSONObject(request.body.readUtf8())
                    assertEquals("/repo x", body.getString("cwd"))
                    if (route.endsWith("prompt")) assertEquals("hello", body.getString("text"))
                }
            }
        }
    }
}
