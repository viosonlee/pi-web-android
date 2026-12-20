package org.viosonlee.piweb

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-mdpi")
class MachineNavigationUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun reopensTheLastVerifiedRemoteConversationAfterActivityRecreation() {
        MockWebServer().use { server ->
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            val origin = server.url("/").toString().trimEnd('/')
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val route = request.requestUrl?.encodedPath
                    return MockResponse().setBody(when (route) {
                        "/api/machines" -> """{"machines":[{"id":"far","name":"远程主机","kind":"remote"}]}"""
                        "/api/machines/far/projects" -> """[{"id":"p","name":"远程项目","path":"/work"}]"""
                        "/api/machines/far/projects/p/workspaces" ->
                            """{"workspaces":[{"id":"w","projectId":"p","path":"/work","isMain":true}]}"""
                        "/api/machines/far/sessions" -> """[{"id":"s","cwd":"/work","name":"已记住的远程归档","archived":true}]"""
                        "/api/machines/far/sessions/s/messages" ->
                            """{"start":0,"total":1,"messages":[{"role":"user","entryId":"e","content":"远程归档内容"}]}"""
                        else -> "[]"
                    })
                }
            }
            val context = ui.activity.applicationContext
            val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)
            val pending = context.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
            try {
                assertTrue(prefs.edit().clear().putString("baseUrl", origin).putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                waitVisible("项目")
                val target = CompletionTarget(origin, "far", "p", "w", "/work", "s")
                assertTrue(pending.edit().putString("open:navigation-fixture", target.encode()).commit())
                val intent = Intent(ui.activity, MainActivity::class.java).putExtra("pi-web-completion", "navigation-fixture")
                ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
                waitVisible("远程归档内容")
                assertFalse(pending.contains("open:navigation-fixture"))
                ui.waitForIdle()

                ui.activityRule.scenario.recreate()
                waitVisible("远程归档内容")
                ui.onNodeWithText("已归档 · 只读").assertIsDisplayed()
                assertEquals(2, requests.count { it.requestUrl?.encodedPath == "/api/machines/far/sessions/s/messages" })
                assertTrue(requests.none { it.requestUrl?.encodedPath == "/api/machines/local/sessions/s/messages" })
            } finally {
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
                pending.edit().remove("open:navigation-fixture").commit()
            }
        }
    }

    @Test fun explicitMachineSelectionWinsOverAnOlderAutomaticRestore() {
        MockWebServer().use { server ->
            val origin = server.url("/").toString().trimEnd('/')
            val block = java.util.concurrent.atomic.AtomicBoolean(false)
            val seen = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val requests = CopyOnWriteArrayList<RecordedRequest>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.requestUrl?.encodedPath
                    if (path == "/api/machines/far/projects/p/workspaces" && block.get()) {
                        seen.countDown()
                        if (!release.await(20, java.util.concurrent.TimeUnit.SECONDS)) {
                            return MockResponse().setResponseCode(504)
                        }
                    }
                    return MockResponse().setBody(when (path) {
                        "/api/machines" -> """{"machines":[{"id":"far","name":"远程主机","kind":"remote"}]}"""
                        "/api/machines/local/projects" -> """[{"id":"p","name":"本机项目","path":"/local"}]"""
                        "/api/machines/local/projects/p/workspaces" -> """{"workspaces":[]}"""
                        "/api/machines/far/projects" -> """[{"id":"p","name":"远程项目","path":"/work"}]"""
                        "/api/machines/far/projects/p/workspaces" ->
                            """{"workspaces":[{"id":"w","projectId":"p","path":"/work","isMain":true}]}"""
                        "/api/machines/far/sessions" -> """[{"id":"s","cwd":"/work","name":"远程归档","archived":true}]"""
                        "/api/machines/far/sessions/s/messages" ->
                            """{"start":0,"total":1,"messages":[{"role":"user","entryId":"e","content":"远程归档内容"}]}"""
                        else -> "[]"
                    })
                }
            }
            val context = ui.activity.applicationContext
            val prefs = context.getSharedPreferences("servers", Context.MODE_PRIVATE)
            val pending = context.getSharedPreferences("pi-web-completion", Context.MODE_PRIVATE)
            try {
                assertTrue(prefs.edit().clear().putString("baseUrl", origin).putString("cookie", "pi_auth=fixture")
                    .putString("readingIncarnation", UUID.randomUUID().toString()).commit())
                ui.activityRule.scenario.recreate()
                waitVisible("本机项目")
                val target = CompletionTarget(origin, "far", "p", "w", "/work", "s")
                assertTrue(pending.edit().putString("open:stale-machine", target.encode()).commit())
                val intent = Intent(ui.activity, MainActivity::class.java).putExtra("pi-web-completion", "stale-machine")
                ui.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent) }
                waitVisible("远程归档内容")
                ui.waitForIdle()

                block.set(true)
                ui.activityRule.scenario.recreate()
                ui.waitUntil(8000) { seen.count == 0L }
                ui.onNodeWithContentDescription("切换机器").performClick()
                ui.onNodeWithText("本机").performClick()
                waitVisible("本机项目")
                release.countDown()
                ui.waitForIdle()
                ui.onNodeWithText("本机项目").assertIsDisplayed()
                ui.onNodeWithText("远程归档内容").assertDoesNotExist()
                assertEquals(1, requests.count { it.requestUrl?.encodedPath == "/api/machines/far/sessions/s/messages" })
            } finally {
                release.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
                ui.waitForIdle()
                prefs.edit().clear().commit()
                pending.edit().remove("open:stale-machine").commit()
            }
        }
    }

    private fun waitVisible(label: String) {
        ui.waitUntil(8000) {
            ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() && ui.onNodeWithText(label).isDisplayed()
        }
    }
}
