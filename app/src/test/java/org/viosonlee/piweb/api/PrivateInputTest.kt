package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrivateInputTest {
    private val session = SessionInfo("s","/work","Demo","","",0,"",false)
    private val workspace = Workspace("w","p","/work","",true)
    private val record = """{"requestId":"00000000-0000-0000-0000-000000000000","sessionId":"s","status":"waiting","purpose":"测试","destination":"sample.txt"}"""
    private val message = """{"role":"toolResult","toolName":"request_private_input","details":{"privateInput":$record}}"""
    private val manifest = """{"plugins":[{"id":"private-input","pairedRequestVersion":1,"backendRevision":"fixture"}]}"""

    @Test fun acceptsOnlySuccessfulRequestsWithValidIdentifiers() {
        assertNull(privateRequest(JSONObject(message).put("isError",true)))
        assertNull(privateRequest(JSONObject(message).put("role","user")))
        assertNull(privateRequest(JSONObject(message.replace("00000000-","bad"))))
        assertEquals("sample.txt",PiWebClient.parseMessage(JSONObject(message)).privateRecord?.destination)
    }

    @Test fun noLeakNoRetryAndNoChangedDestination() = runBlocking {
        MockWebServer().use { server ->
            val client = PiWebClient(ServerProfile("test",server.url("/").toString(),"")).forMachine("far")
            val row = privateRequest(JSONObject(message))!!
            val sample = "synthetic-INPUT-ONLY"
            assertTrue(runCatching { client.privateInput(workspace,session.copy(id="other"),row,"submit",sample) }.isFailure)
            assertTrue(runCatching { client.privateInput(workspace,session,row,"submit","测".repeat(22000)) }.isFailure)
            assertEquals(0,server.requestCount)
            server.enqueue(MockResponse().setBody(manifest))
            server.enqueue(MockResponse().setResponseCode(503).setBody(sample))
            val error = runCatching { client.privateInput(workspace,session,row,"submit",sample) }.exceptionOrNull()!!
            assertNull(error.cause)
            assertFalse(error.stackTraceToString().contains(sample))
            assertEquals(2,server.requestCount)
            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("/api/machines/far/paired-plugin-backends/private-input/projects/p/workspaces/w/submit",request.path)
            val input = JSONObject(request.body.readUtf8()).getJSONObject("input")
            assertEquals(sample,input.getString("secret"))
            assertEquals("sample.txt",input.getString("confirmedDestination"))
            server.enqueue(MockResponse().setBody(manifest))
            server.enqueue(MockResponse().setBody("""{"record":${record.replace("sample.txt","other.txt")}}"""))
            assertTrue(runCatching { client.privateInput(workspace,session,row,"status") }.isFailure)
            server.takeRequest()
            assertFalse(server.takeRequest().body.readUtf8().contains(sample))
        }
    }
}
