package org.viosonlee.piweb.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorkspaceProviderIdentityTest {
    @Test fun absentAndMalformedProviderStayDistinct() {
        assertEquals(WorkspaceProviderIdentity.Folder, parseWorkspaceProviderIdentity(JSONObject()))
        assertEquals(
            WorkspaceProviderIdentity.Unverified,
            parseWorkspaceProviderIdentity(JSONObject().put("provider", JSONObject.NULL)),
        )
        assertEquals(
            WorkspaceProviderIdentity.Unverified,
            parseWorkspaceProviderIdentity(JSONObject().put("provider", JSONObject().put("pluginId", "../raw"))),
        )
        assertEquals(
            WorkspaceProviderIdentity.Unverified,
            parseWorkspaceProviderIdentity(JSONObject().put("provider", JSONObject().put("pluginId", 99))),
        )
    }

    @Test fun remoteWorkspaceListReadsProviderWithoutMakingItRemovalAuthority() = runBlocking {
        MockWebServer().use { server ->
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("far")
            server.enqueue(MockResponse().setBody("""
                {"workspaces":[
                    {"id":"main","projectId":"p","path":"/work","label":"Main","isMain":true},
                    {"id":"view","projectId":"p","path":"/view","label":"View","isMain":false,
                     "provider":{"pluginId":"pi-web.git","capabilities":{"remove":false},"metadata":{"opaque":true}}},
                    {"id":"wrong","projectId":"different","path":"/view","label":"Other","isMain":false,
                     "provider":{"pluginId":"other","capabilities":{}}}
                ]}""".trimIndent()))
            val rows = client.workspaces("p", requireIdentity = true)
            assertEquals(listOf("main", "view"), rows.map { it.id })
            assertEquals(WorkspaceProviderIdentity.Folder, rows[0].provider)
            assertEquals(WorkspaceProviderIdentity.Plugin("pi-web.git"), rows[1].provider)
            assertNull(rows[1].removal)
            val req = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("GET", req.method)
            assertEquals("/api/machines/far/projects/p/workspaces", req.path)
        }
    }
    @Test fun presentProviderRequiresBooleanRemoveAndObjectMetadata() {
        fun row(provider: JSONObject) = JSONObject().put("provider", provider)
        fun valid() = JSONObject().put("pluginId", "pi-web.git")
            .put("capabilities", JSONObject().put("remove", false))
        val malformed = listOf(
            JSONObject().put("pluginId", "pi-web.git"),
            valid().put("capabilities", JSONObject()),
            valid().put("capabilities", JSONObject().put("remove", "false")),
            valid().put("metadata", org.json.JSONArray()),
            valid().put("metadata", JSONObject.NULL),
        )
        malformed.forEach { assertEquals(WorkspaceProviderIdentity.Unverified, parseWorkspaceProviderIdentity(row(it))) }
        assertEquals(WorkspaceProviderIdentity.Plugin("pi-web.git"),
            parseWorkspaceProviderIdentity(row(valid().put("metadata", JSONObject()))))
    }

    @Test fun legacyListRetainsMalformedRowWithoutCertifyingItsInfoIdentity() = runBlocking {
        MockWebServer().use { server ->
            val item = """{"workspaces":[{"id":"w","path":42,"label":"Malformed","isMain":"true"}]}"""
            server.enqueue(MockResponse().setBody(item))
            server.enqueue(MockResponse().setBody(item))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
                .forMachine("far")
            val visible = client.workspaces("p").single()
            assertFalse(visible.infoIdentityVerified)
            assertFalse(visible.routeIdentityVerified)
            assertFalse(visible.canOpenScopedWorkspace(Project("p", "Fixture", "/repo")))
            assertTrue(client.workspaces("p", requireIdentity = true).isEmpty())
        }
    }

    @Test fun legacyWorkspaceListingSkipsMissingAndNumericIdsWithoutDroppingGoodRows() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"workspaces":[null,{"projectId":"p","path":"/bad","isMain":false},
                  {"id":42,"projectId":"p","path":"/numeric","isMain":false},
                  {"id":"good","projectId":"p","path":"/work","label":"Directory","isMain":true}]}""",
            ))
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val rows = client.workspaces("p")
            assertEquals(listOf("good"), rows.map { it.id })
            assertTrue(rows.single().canOpenScopedWorkspace("p"))
        }
    }

}
