package org.viosonlee.piweb.api

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskPluginsTest {
    private val workspace = Workspace("w","p","/fixture","",true)
    private val manifest = """{"plugins":[{"id":"scheduled-tasks","pairedRequestVersion":1,"backendRevision":"rev"}]}"""
    private fun client(server: MockWebServer) =
        PiWebClient(ServerProfile("fixture", server.url("/").toString(), "")).forMachine("far")

    @Test fun rejectsInvalidOrAmbiguousCommands() {
        val row = """{"id":"build","title":"Build","command":"echo demo"}"""
        fun read(rows: String) = parseTasks("""{"version":1,"tasks":[$rows]}""")
        assertFalse(read(row).single().confirm)
        for (bad in listOf("$row,$row",row.replace("build","../build"),row.replace("echo demo","  "),
            row.replace("\"id\"", "\"confirm\":1,\"id\""))) {
            assertTrue(runCatching { read(bad) }.isFailure)
        }
    }

    @Test fun disabledPluginCannotReadFilesOrLaunchCommands() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"plugins":[]}"""))
            val failure = runCatching { client(server).workspaceTasks(workspace) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("未启用"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun confirmCannotExecuteAChangedTask() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"plugins":[{"id":"workspace-tasks"}]}"""))
            server.enqueue(MockResponse().setBody(JSONObject().put("content",
                """{"version":1,"tasks":[{"id":"build","title":"Build","command":"echo altered"}]}""").toString()))
            val old = WorkspaceTask("build","Build","echo original",null,null,false)
            assertTrue(runCatching { TaskRunner(client(server),workspace).run(old) }.isFailure)
            assertEquals(2,server.requestCount)
        }
    }

    @Test fun scopedHistoryCarriesSnapshotAndExclusiveEndDate() = runBlocking {
        MockWebServer().use { server ->
            val client = client(server)
            val filter = ScheduleFilter(true,scope="当前工作区",from="2026-03-01",through="2026-03-01",status="failed")
            repeat(2) { index ->
                server.enqueue(MockResponse().setBody(manifest))
                server.enqueue(MockResponse().setBody("""{"executions":[],"nextOffset":${(index+1)*20},"snapshot":321}"""))
            }
            val page = client.schedule(workspace,filter,SchedulePage()).second!!
            client.schedule(workspace,filter,page)
            repeat(3) { server.takeRequest() }
            val request = server.takeRequest()
            assertEquals("/api/machines/far/paired-plugin-backends/scheduled-tasks/history",request.path)
            val input = JSONObject(request.body.readUtf8()).getJSONObject("input")
            assertEquals(321,input.getLong("snapshot"))
            assertEquals(20,input.getInt("offset"))
            assertEquals("p",input.getString("projectId"))
            assertEquals("w",input.getString("workspaceId"))
            assertEquals("failed",input.getString("status"))
            val zone = java.time.ZoneId.systemDefault()
            assertEquals(java.time.LocalDate.parse("2026-03-02").atStartOfDay(zone).toInstant(),
                java.time.Instant.parse(input.getString("before")))
        }
    }

    @Test fun overviewUsesTheExecutionSnapshotRatherThanTheCurrentTaskTarget() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(manifest))
            val task = JSONObject("""{"id":"job","name":"job","projectId":"p","workspaceId":"w","timezone":"UTC","archived":false,"paused":false,"schedule":{"kind":"once","at":"2026-09-01T00:00:00Z"}}""")
            val run = JSONObject("""{"status":"completed","trigger":"scheduled","createdAt":"2026-09-01T00:00:00Z","sessionId":"chat"}""")
                .put("task", JSONObject().put("id", "job").put("projectId", "old-project").put("workspaceId", "old-workspace"))
            val response = JSONObject().put("tasks", org.json.JSONArray().put(task.put("latestExecution", run)))
            server.enqueue(MockResponse().setBody(response.toString()))
            val item = client(server).schedule(workspace, ScheduleFilter(), SchedulePage()).first.single()
            assertEquals(ScheduledConversationRef("far", "old-project", "old-workspace", "chat"), item.conversation)
            run.put("task", JSONObject().put("id", "other-job").put("projectId", "old-project").put("workspaceId", "old-workspace"))
            server.enqueue(MockResponse().setBody(manifest))
            server.enqueue(MockResponse().setBody(response.toString()))
            assertNull(client(server).schedule(workspace, ScheduleFilter(), SchedulePage()).first.single().conversation)
        }
    }

    @Test fun aReferenceFromAnotherMachineDoesNotPerformAnyLookup() = runBlocking {
        MockWebServer().use { server ->
            assertNull(client(server).resolveScheduledConversation(ScheduledConversationRef("local", "p", "w", "s")))
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun notificationLookupPreservesExplicitRootAndRejectsMovedWorkspaceBeforeReadingItsSessions() = runBlocking {
        MockWebServer().use { server ->
            val projectRow = """[{"id":"p","name":"当前项目","path":"/fixture"}]"""
            val workspaceRow = """{"workspaces":[{"id":"w","projectId":"p","path":"/fixture","isMain":true,"effectiveConfig":{"uploads":{"defaultFolder":""}}}]}"""
            val ref = ScheduledConversationRef("far", "p", "w", "s")
            server.enqueue(MockResponse().setBody(projectRow))
            server.enqueue(MockResponse().setBody(workspaceRow))
            assertNull(client(server).resolveScopedConversation(ref, "/path-recorded-in-notification"))
            assertEquals(2, server.requestCount)
            server.enqueue(MockResponse().setBody(projectRow))
            server.enqueue(MockResponse().setBody(workspaceRow))
            server.enqueue(MockResponse().setBody("""[{"id":"s","cwd":"/fixture","archived":true}]"""))
            val resolved = requireNotNull(client(server).resolveScopedConversation(ref, "/fixture"))
            assertEquals("", resolved.workspace.uploadsFolder)
            assertEquals("当前项目", resolved.project.name)
            assertTrue(resolved.session.archived)
            assertEquals(5, server.requestCount)
        }
    }
}
