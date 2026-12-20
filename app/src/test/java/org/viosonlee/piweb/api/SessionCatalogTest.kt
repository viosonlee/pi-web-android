package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.viosonlee.piweb.ui.CatalogSection
import org.viosonlee.piweb.ui.CatalogSelection
import org.viosonlee.piweb.ui.catalogBatchOutcome
import org.viosonlee.piweb.ui.orderCatalogRows

class SessionCatalogTest {
    private fun row(id: String, cwd: String = "/repo", archived: Boolean = false, persisted: Boolean = true,
                    agent: Boolean = false, parent: String? = null) =
        CatalogSession(SessionInfo(id, cwd, null, "", "", 0, "", archived), persisted, agent, parent)

    private fun MockWebServer.client() = PiWebClient(ServerProfile("test", url("/").toString(), "pi_auth=test"))
        .forMachine("machine / east")

    @Test fun selectionStaysInScopeAndDoesNotArchiveUnknownRows() {
        val active = row("same")
        val archived = row("same", "/other", archived = true)
        val transient = row("new", persisted = false)
        val choices = listOf(active, archived, transient)

        val current = CatalogSelection(CatalogSection.CURRENT).selectAll(choices)
        assertEquals(setOf(active.key, transient.key), current.keys)
        assertEquals(listOf(active), current.targets(CatalogBulkAction.ARCHIVE, choices))
        assertEquals(current, current.toggle(archived))
        assertTrue(current.targets(CatalogBulkAction.DELETE_ARCHIVED, choices).isEmpty())
        assertTrue(current.reconcile(listOf(archived)).keys.isEmpty())

        val archive = CatalogSelection(CatalogSection.ARCHIVED).selectAll(choices)
        assertEquals(listOf(archived), archive.targets(CatalogBulkAction.DELETE_ARCHIVED, choices))
        assertTrue(archive.targets(CatalogBulkAction.ARCHIVE, choices).isEmpty())
    }

    @Test fun partialBatchCannotChangeFailedUnreportedOrAmbiguousRows() {
        val success = row("s")
        val busy = row("b")
        val missing = row("m")
        val firstDuplicate = row("dup")
        val otherDuplicate = row("dup", "/other")
        val targets = listOf(success, busy, missing, firstDuplicate, otherDuplicate)
        val response = CatalogBulkResult(setOf("s", "b", "dup"), listOf(CatalogBulkFailure("b", "busy")))

        val outcome = catalogBatchOutcome(targets, response)
        assertEquals(listOf(success), outcome.succeeded)
        assertEquals(targets.drop(1), outcome.unsuccessful)
    }

    @Test fun bulkArchiveAndDeleteUseExactMachineRoutesAndPreservePerSessionCwd() = runBlocking {
        MockWebServer().use { server ->
            val client = server.client()
            val items = listOf(CatalogSessionKey("one", "/root one"), CatalogSessionKey("two", "/root two"))
            server.enqueue(MockResponse().setBody("""{"archived":true,"archivedSessionIds":["one"],"failures":[{"sessionId":"two","error":"busy"}],"generatedAt":"now"}"""))
            server.enqueue(MockResponse().setBody("""{"deleted":true,"deletedSessionIds":["one"],"failures":[],"generatedAt":"now"}"""))

            val archived = client.mutateSessionCatalog(CatalogBulkAction.ARCHIVE, items + items.first())
            assertEquals(setOf("one"), archived.succeededIds)
            assertEquals(listOf(CatalogBulkFailure("two", "busy")), archived.failures)
            val archiveRequest = server.takeRequest()
            assertEquals("POST", archiveRequest.method)
            assertEquals("/api/machines/machine%20%2F%20east/sessions/bulk/archive", archiveRequest.path)
            assertEquals("pi_auth=test", archiveRequest.getHeader("Cookie"))
            val submitted = JSONObject(archiveRequest.body.readUtf8()).getJSONArray("sessions")
            assertEquals(2, submitted.length())
            assertEquals("two", submitted.getJSONObject(1).getString("id"))
            assertEquals("/root two", submitted.getJSONObject(1).getString("cwd"))

            assertEquals(setOf("one"), client.mutateSessionCatalog(CatalogBulkAction.DELETE_ARCHIVED, items.take(1)).succeededIds)
            assertEquals("/api/machines/machine%20%2F%20east/sessions/bulk/delete-archived", server.takeRequest().path)
        }
    }

    @Test fun catalogReadsSourcePersistenceAndDoesNotInferItFromMessageCount() {
        val unknown = parseCatalogSession(JSONObject("""{"id":"a","cwd":"/repo","messageCount":10}"""))
        val persisted = parseCatalogSession(JSONObject("""{"id":"b","cwd":"/repo","persisted":true,"agentSubsession":true,"parentSessionPath":"parent"}"""))
        assertFalse(unknown.canArchive)
        assertTrue(persisted.canArchive)
        assertFalse(persisted.canMarkUnread)
        assertFalse(persisted.canPin)
    }

    @Test fun pinUpdatesCarryRevisionKeepHiddenIdsAndRespectOrder() = runBlocking {
        MockWebServer().use { server ->
            val client = server.client()
            server.enqueue(MockResponse().setBody("""{"ids":["c","hidden"],"revision":8}"""))
            val initial = client.sessionCatalogPins("project 1", "workspace #1")
            assertEquals("/api/machines/machine%20%2F%20east/navigation/projects/project%201/workspaces/workspace%20%231/session-pins",
                server.takeRequest().path)
            assertEquals(listOf("c", "a", "b"), orderCatalogRows(listOf(row("a"), row("b"), row("c")), initial).map { it.info.id })

            server.enqueue(MockResponse().setBody("""{"ids":["c","hidden","b"],"revision":9}"""))
            val saved = client.saveSessionCatalogPins("project 1", "workspace #1", initial.toggle("b"))
            assertEquals(9L, saved.revision)
            val written = server.takeRequest()
            assertEquals("PUT", written.method)
            val payload = JSONObject(written.body.readUtf8())
            assertEquals(8L, payload.getLong("revision"))
            assertEquals("hidden", payload.getJSONArray("ids").getString(1))

            val moved = saved.move("b", -1)
            assertEquals(listOf("c", "b", "hidden"), moved.ids)
            server.enqueue(MockResponse().setBody("""{"ids":["c","b","hidden"],"revision":10}"""))
            val reordered = client.saveSessionCatalogPins("project 1", "workspace #1", moved)
            val moveRequest = server.takeRequest()
            assertEquals("PUT", moveRequest.method)
            assertEquals(9L, JSONObject(moveRequest.body.readUtf8()).getLong("revision"))
            assertEquals(listOf("c", "b", "hidden"), reordered.ids)
            assertEquals(saved, saved.move("missing", 1))
            assertEquals(saved, saved.move("c", -1))

            server.enqueue(MockResponse().setResponseCode(409).setBody("""{"ids":["others"],"revision":11,"error":"conflict"}"""))
            val failed = runCatching { client.saveSessionCatalogPins("project 1", "workspace #1", saved.toggle("b")) }
            assertTrue(failed.isFailure)
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun pinMoveSwapsOnlyTheAdjacentEntryAndKeepsRevision() {
        val pins = CatalogPins(listOf("a", "b", "c"), 7)
        assertEquals(listOf("b", "a", "c"), pins.move("a", 1).ids)
        assertEquals(listOf("a", "c", "b"), pins.move("b", 1).ids)
        assertEquals(7L, pins.move("b", -1).revision)
        assertEquals(pins, pins.move("a", -1))
        assertEquals(pins, pins.move("c", 1))
    }

    @Test fun markReadAcknowledgesOnlyTheCompletionObservedByTheUser() = runBlocking {
        MockWebServer().use { server ->
            val client = server.client()
            val key = CatalogSessionKey("session / 1", "/repo")
            val other = CatalogSessionKey(key.id, "/other")
            server.enqueue(MockResponse().setBody("""{"catalogId":"epoch-1","catalogRevision":8,"sessions":[{"sessionId":"session / 1","cwd":"/repo","completionOrder":5,"completedAt":"now"}]}"""))
            val observed = client.sessionUnreadCatalog()
            assertEquals("/api/machines/machine%20%2F%20east/sessions/unread", server.takeRequest().path)
            assertNull(client.acknowledgeCatalogSession(other, observed))
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"catalogId":"epoch-1","catalogRevision":10,"sessions":[{"sessionId":"session / 1","cwd":"/repo","completionOrder":9,"completedAt":"later"}]}"""))
            val next = requireNotNull(client.acknowledgeCatalogSession(key, observed))
            assertEquals(9L, next.completionOrders[key])
            val request = server.takeRequest()
            assertEquals("/api/machines/machine%20%2F%20east/sessions/session%20%2F%201/unread/acknowledge", request.path)
            val body = JSONObject(request.body.readUtf8())
            assertEquals("epoch-1", body.getString("catalogId"))
            assertEquals(5L, body.getLong("throughCompletionOrder"))
            assertEquals("/repo", body.getString("cwd"))
        }
    }

    @Test fun renameRequiresExplicitAcknowledgementAndSendsTrimmedName() = runBlocking {
        assertNull(catalogRenameName("   ", null))
        assertNull(catalogRenameName(" same ", "same"))
        MockWebServer().use { server ->
            val client = server.client()
            val key = CatalogSessionKey("session / 1", "/repo")
            assertTrue(runCatching { client.renameCatalogSession(key, "  ") }.isFailure)
            assertEquals(0, server.requestCount)

            server.enqueue(MockResponse().setBody("""{"accepted":false}"""))
            assertTrue(runCatching { client.renameCatalogSession(key, "  新名字  ") }.isFailure)
            val rejected = server.takeRequest()
            assertEquals("POST", rejected.method)
            assertEquals("/api/machines/machine%20%2F%20east/sessions/session%20%2F%201/name", rejected.path)
            val body = JSONObject(rejected.body.readUtf8())
            assertEquals("新名字", body.getString("name"))
            assertEquals("/repo", body.getString("cwd"))

            server.enqueue(MockResponse().setBody("""{"accepted":true}"""))
            client.renameCatalogSession(key, "新名字")
            assertEquals(2, server.requestCount)
        }
    }
}
