package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.ui.TranscriptViewport
import org.viosonlee.piweb.ui.restoreTranscriptRow

class TranscriptHistoryTest {
    private fun record(id: String) = """{"role":"user","entryId":"$id","content":"$id"}"""
    private fun page(start: Int, total: Int, vararg rows: String) = parseTranscriptHistoryPage(
        JSONObject("""{"start":$start,"total":$total,"messages":[${rows.joinToString(",")}]}"""),
        requireCursor = true,
    )

    @Test fun paginationUsesRawIndexesButOnlyPrependsVisibleRows() {
        val tail = page(2, 4, record("c"), record("d"))
        val older = page(0, 4, record("a"), """{"role":"custom","display":false,"customType":"pi-web.guard"}""")
        val merged = checkNotNull(tail.prependEarlier(older))
        assertEquals(0, merged.start)
        assertEquals(4, merged.end)
        assertEquals(listOf("a", "c", "d"), merged.messages.map { it.entryId })
        assertNull(tail.prependEarlier(page(0, 4, record("a"))))
        assertNull(tail.prependEarlier(page(1, 4, record("b"), record("c"))))
        assertNull(tail.prependEarlier(page(0, 3, record("a"), record("b"))))
        val anchor = TranscriptViewport(messageIndex = 0, scrollOffset = -45)
        assertEquals(1, anchor.afterPrepend(older.messages.size, headerCount = 0))
        assertEquals(-45, anchor.scrollOffset)
        assertEquals(1, restoreTranscriptRow(tail.messages.first(), merged.messages))
    }

    @Test fun reconnectKeepsOnlyHistoryProvenToBelongToTheSameProjection() {
        val history = page(0, 4, record("a"), record("b"), record("c"), record("d"))
        val fresh = page(2, 5, record("c"), record("d"), record("e"))
        assertEquals(listOf("a", "b", "c", "d", "e"), history.mergeFreshTail(fresh).messages.map { it.entryId })
        val changed = page(2, 5, record("x"), record("d"), record("e"))
        assertEquals(changed, history.mergeFreshTail(changed))
        val disjoint = page(4, 5, record("e"))
        assertEquals(disjoint, history.mergeFreshTail(disjoint))
        val rewound = page(1, 3, record("b"), record("c"))
        assertEquals(rewound, history.mergeFreshTail(rewound))
    }

    @Test fun earlierHistoryUsesMachineBeforeAndMediaReferenceContract() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"start":1,"total":108,"messages":[${record("prior")}]}"""))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=test")).forMachine("remote")
            val s = SessionInfo("s/1", "/work folder", null, "", "", 0, "", false)
            val page = client.earlierTranscript(s, before = 2, limit = 1)
            assertEquals(1, page.start)
            assertEquals(108, page.total)
            assertEquals("prior", page.messages.single().entryId)
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/api/machines/remote/sessions/s%2F1/messages?cwd=%2Fwork+folder&limit=1&before=2&media=reference", request.path)
            assertEquals("pi_auth=test", request.getHeader("Cookie"))
        }
    }
}
