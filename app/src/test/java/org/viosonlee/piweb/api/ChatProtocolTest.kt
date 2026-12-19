package org.viosonlee.piweb.api

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ChatProtocolTest {
    @Test
    fun dialogsUseServerIdsAndOnlyOrderedStatusCanReplaceTheList() {
        val first = JSONObject("""{"dialogId":"a","kind":"input","title":"A"}""")
        val second = JSONObject("""{"dialogId":"b","kind":"confirm","title":"B"}""")
        val snapshot = PiWebClient.parseStatus(JSONObject().put("pendingDialogs", JSONArray().put(first)))

        val afterOpen = snapshot.openDialog(parsePendingDialog(second))
        val afterClose = afterOpen.closeDialog("a")
        assertEquals(listOf("b"), afterClose.pendingDialogs.map { it.dialogId })
        assertEquals(afterClose, afterClose.closeDialog("a"))
        assertEquals(afterClose, afterClose.openDialog(parsePendingDialog(second)))
        assertTrue(PiWebClient.parseStatus(JSONObject()).pendingDialogs.isEmpty())
    }

    @Test
    fun passiveTranscriptBannersDoNotHideAPendingAskButAnswersDo() {
        val ask = JSONObject("""{"role":"toolResult","details":{"ask":{"askId":"ask_1","questions":[{"id":"q1","question":"Continue?"}]}}}""")
        val banner = JSONObject("""{"role":"custom","customType":"status-banner"}""")
        val answer = JSONObject("""{"role":"custom","customType":"pi-web.ask.answers"}""")
        val history = JSONArray().put(ask).put(banner)
        assertEquals("ask_1", pendingTranscriptAsk(history)?.askId)
        assertNull(pendingTranscriptAsk(history.put(answer)))
        assertNull(pendingTranscriptAsk(JSONArray().put(ask).put(JSONObject().put("role", "assistant"))))
    }

    @Test
    fun referenceImagesUseAnAuthenticatedSessionScopedRouteAndRespectTheSizeLimit() {
        val id = "a".repeat(64)
        val message = JSONObject("""{"role":"user","content":[{"type":"image","mediaId":"$id","byteSize":48,"mimeType":"image/png"}]}""")
        val part = PiWebClient.parseMessage(message).parts.single()
        assertEquals(PartKind.IMAGE, part.kind)
        val ref = part.image as SessionImage.Reference
        val session = SessionInfo("s/1", "/srv/a b", null, "", "", 0, "", false)
        assertEquals(
            "api/machines/remote%20host/sessions/s%2F1/media/$id?cwd=%2Fsrv%2Fa+b",
            sessionImagePath(session, ref, "remote host"),
        )
        assertNull(SessionImage.from("../$id", "", 1))
        assertNull(SessionImage.from(id, "", MAX_SESSION_IMAGE_BYTES + 1))
        assertEquals(SessionImage.Inline("eA=="), SessionImage.from("", "eA==", 1))
    }

    @Test
    fun snapshotAndReferencedImageReuseTheSameGatewayCredential() = runBlocking {
        val id = "b".repeat(64)
        MockWebServer().use { fixtures ->
            fixtures.enqueue(MockResponse().setBody("""
                {"seq":12,"page":{"messages":[{"role":"user","content":[{"type":"image","mediaId":"$id","byteSize":3}]}]},
                "status":{"pendingDialogs":[{"dialogId":"dialog_1","kind":"confirm","title":"Continue?"}]}}
            """.trimIndent()))
            fixtures.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(1, 2, 3))))
            val profile = ServerProfile("test", fixtures.url("/").toString(), "pi_auth=fixture")
            val client = PiWebClient(profile).forMachine("remote")
            val session = SessionInfo("session_1", "/work/app", null, "", "", 0, "", false)
            val snapshot = client.transcriptSnapshot(session)
            assertEquals(listOf("dialog_1"), snapshot.status.pendingDialogs.map { it.dialogId })
            val media = snapshot.messages.single().parts.single().image as SessionImage.Reference
            assertTrue(byteArrayOf(1, 2, 3).contentEquals(client.sessionImage(session, media)))
            val seen = List(2) { requireNotNull(fixtures.takeRequest(2, TimeUnit.SECONDS)) }
            assertEquals(listOf(
                "/api/machines/remote/sessions/session_1/transcript-snapshot?cwd=%2Fwork%2Fapp&limit=100&media=reference",
                "/api/machines/remote/sessions/session_1/media/$id?cwd=%2Fwork%2Fapp",
            ), seen.map { it.path })
            assertTrue(seen.all { it.getHeader("Cookie") == "pi_auth=fixture" })
        }
    }
}
