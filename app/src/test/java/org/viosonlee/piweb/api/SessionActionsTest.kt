package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionActionsTest {
    private val session = SessionInfo("s", "/repo", null, "", "", 0, "", false)
    private fun MockWebServer.gateway() = PiWebClient(ServerProfile("test", url("/").toString(), "pi_auth=test"))
    private fun event(rev: Int, id: String = "s") = JSONObject("""
        {"type":"notifications.inbox","daemonInstanceId":"d",
        "summary":{"sessionId":"$id","cwd":"/repo","inboxRevision":$rev,"retainedCount":1},
        "dismissThrough":{"order":2,"overflowWatermark":0},
        "delta":{"kind":"added","evictedNotificationId":"old",
        "notification":{"id":"current","severity":"warning","message":"pi-vcc","order":2}}}
    """)

    @Test fun independentInboxRevisionGuardsSessionAndRequiresResyncAcrossGaps() {
        val original = NoticeInbox("d", 1, listOf(SessionNotice("old", "old", "info", 1)), 0, 1, 0)
        val next = requireNotNull(original.applyDelta(session, event(2)))
        assertEquals("pi-vcc", next.notices.single().message)
        assertSame(next, next.applyDelta(session, event(2)))
        assertSame(next, next.applyDelta(session, event(3, "another")))
        assertNull(next.applyDelta(session, event(4)))
        assertNull(next.applyDelta(session, event(3).put("daemonInstanceId", "new")))
    }

    @Test fun hiddenCustomMessagesStayPrivateAndSenderMetadataIsPreserved() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"seq":2,"page":{"messages":[
                {"role":"custom","display":false,"content":"private"},
                {"role":"custom","display":true,"customType":"session.message","content":"envelope",
                 "details":{"sendingSessionId":"other","body":"hello"}}]}}
            """))
            val line = server.gateway().transcriptSnapshot(session).messages.single()
            assertEquals("hello", line.plainText)
            assertEquals("来自会话 · other", line.customLabel)
        }
    }

    @Test fun activeSessionAndPartialFailureCannotLookDeleted() = runBlocking {
        MockWebServer().use { server ->
            val client = server.gateway()
            assertTrue(runCatching { client.deleteArchivedSession(session) }.isFailure)
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"deleted":true,"deletedSessionIds":[],"failures":[{"sessionId":"s","error":"busy"}]}"""))
            assertEquals("busy", runCatching { client.deleteArchivedSession(session.copy(archived = true)) }.exceptionOrNull()?.message)
        }
    }
}
