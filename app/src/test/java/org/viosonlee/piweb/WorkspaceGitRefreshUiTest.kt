package org.viosonlee.piweb

import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.WorkspaceGitScreen

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class WorkspaceGitRefreshUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun automaticStatusClosesRemovedDiffAndStopsWhenActivityIsHidden() {
        MockWebServer().use { server ->
            val hidden = AtomicBoolean(false)
            val statusCount = AtomicInteger()
            val missingStatus = AtomicInteger()
            val diffAfterMissing = AtomicInteger()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.pathSegments?.last()) {
                    "manifest.json" -> MockResponse().setBody("""{"plugins":[{"id":"git","pairedRequestVersion":1,"backendRevision":"rev"}]}""")
                    "status" -> {
                        statusCount.incrementAndGet()
                        if (hidden.get()) {
                            missingStatus.incrementAndGet()
                            MockResponse().setBody("""{"isGitRepo":true,"hash":"empty","files":[]}""")
                        } else MockResponse().setBody("""{"isGitRepo":true,"hash":"present","files":[{"path":"fixture.txt","index":"unmodified","workingTree":"modified"}]}""")
                    }
                    "diff" -> {
                        if (missingStatus.get() > 0) diffAfterMissing.incrementAndGet()
                        MockResponse().setBody("""{"path":"fixture.txt","staged":false,"hash":"v","diff":"+snapshot","truncated":false}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), ""))
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                WorkspaceGitScreen(client, Project("p", "项目", "/work"),
                    Workspace("w", "p", "/work", "", true), refreshIntervalMillis = 700) {}
            } } } }
            waitText("fixture.txt")
            ui.onNodeWithText("fixture.txt").performClick()
            waitText("+snapshot")
            hidden.set(true)
            ui.waitUntil(6000) {
                // The screen uses Android Main for callbacks and timing; advance that looper,
                // not the Compose-only clock or wall sleep.
                shadowOf(Looper.getMainLooper()).idleFor(800, TimeUnit.MILLISECONDS)
                missingStatus.get() > 0
            }
            waitText("没有待提交的文件变更。")
            ui.onNodeWithText("+snapshot").assertDoesNotExist()
            assertEquals(0, diffAfterMissing.get())

            ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            val pausedCount = statusCount.get()
            shadowOf(Looper.getMainLooper()).idleFor(1600, TimeUnit.MILLISECONDS)
            assertEquals(pausedCount, statusCount.get())
            ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            ui.waitUntil(6000) {
                shadowOf(Looper.getMainLooper()).idle()
                statusCount.get() > pausedCount
            }
            waitText("没有待提交的文件变更。")
            ui.onNodeWithText("+snapshot").assertDoesNotExist()
            assertEquals(0, diffAfterMissing.get())
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }

    private fun waitText(value: String) = ui.waitUntil(6000) {
        ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
    }
}
