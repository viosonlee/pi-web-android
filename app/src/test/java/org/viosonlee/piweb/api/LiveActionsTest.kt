package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveActionsTest {
    private val session = SessionInfo("s","/work","Demo","","",0,"",false)

    @Test fun shellIsDistinctFromFileSearchAndStreamMatchesHistory() {
        assertTrue(isShellInput(" !ls"))
        assertTrue(isShellInput("!!echo"))
        assertFalse(isShellInput("!@source"))
        val history = JSONObject("""{"role":"bashExecution","excludeFromContext":true,"command":"demo","output":"abc","exitCode":1,"truncated":true,"fullOutputPath":"out.log"}""")
        val rows = mutableListOf<ChatMessage>()
        rows.shellEvent(JSONObject(history.toString()).put("type","shell.start"))
        for (chunk in listOf("a","bc")) rows.shellEvent(JSONObject().put("type","shell.chunk").put("chunk",chunk))
        rows.shellEvent(JSONObject(history.toString()).put("type","shell.end"))
        assertEquals(PiWebClient.parseMessage(history).plainText,rows.single().plainText)
        assertTrue(rows.single().plainText.contains("out.log"))
    }

    @Test fun scopedWarningAndMultiFileFolderRequests() = runBlocking {
        MockWebServer().use { server ->
            val client = PiWebClient(ServerProfile("fixture",server.url("/").toString(),"")).forMachine("remote")
            val status = PiWebClient.parseStatus(JSONObject("""{"warnings":[{"message":"quota","dismiss":{"id":"quota"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"warnings":[]}"""))
            assertTrue(client.sessionAction(session,"dismiss",dismiss=status.warnings.single().dismiss).warnings.isEmpty())
            val dismiss = server.takeRequest()
            assertEquals("/api/machines/remote/sessions/s/warnings/dismiss",dismiss.path)
            assertEquals("quota", JSONObject(dismiss.body.readUtf8()).getString("dismissId"))
            server.enqueue(MockResponse().setBody("""{"attachments":[{"path":"f/a.png"},{"path":"f/hello world.txt"}]}"""))
            val payload = JSONArray("""[{"kind":"image","data":"YQ=="},{"kind":"file","data":"Yg=="}]""")
            val saved = client.saveAttachments(session,payload,folder="f")
            val request = server.takeRequest()
            assertEquals("/api/machines/remote/sessions/s/attachments",request.path)
            val input = JSONObject(request.body.readUtf8())
            assertEquals("f",input.getString("folder"))
            assertEquals(2,input.getJSONArray("attachments").length())
            assertEquals("f/hello world.txt",saved.last().path)
        }
    }
}
