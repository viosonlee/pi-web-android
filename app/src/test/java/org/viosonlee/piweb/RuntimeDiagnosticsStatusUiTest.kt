package org.viosonlee.piweb

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.ManageScreen
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-mdpi")
class RuntimeDiagnosticsStatusUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun remoteStatusCopiesOnlyTypedSummaryAndDoesNotPerformAnUpdate() {
        val received = CopyOnWriteArrayList<RecordedRequest>()
        val releaseOptionalStatus = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    received += request
                    val url = request.requestUrl
                    if (request.method != "GET" || url == null) return MockResponse().setResponseCode(405)
                    if (url.encodedPath == "/api/pi-web/status") return MockResponse().setBody(
                        """{"packageName":"local-status","components":{"web":{"component":"web",
                            "available":true,"runtimeVersion":"2.8.0","installation":{"kind":"local"}}},
                            "release":{"latestVersion":"2.8.0"}}""",
                    )
                    if (!url.encodedPath.startsWith("/api/machines/far/"))
                        return MockResponse().setBody("{}")
                    return if (url.encodedPath.endsWith("/pi-web/status")) {
                        MockResponse().setBody(
                            """{"packageName":"@jmfederico/pi-web","generatedAt":"2026-12-20T03:01:02Z",
                                "components":{"web":{"component":"web","label":"Web","runtimeVersion":"1.202612.4",
                                "installedVersion":"1.202612.5","piVersion":"0.50.0","available":true,"stale":true,
                                "installation":{"kind":"docker","dockerMode":"dev","path":"/private/fixture"}}},
                                "release":{"skipped":true},
                                "messages":[{"severity":"warning","title":"private fixture","body":"raw-body-fixture"}]}""",
                        )
                    } else {
                        releaseOptionalStatus.await(10, TimeUnit.SECONDS)
                        MockResponse().setBody("""{"private":"raw-payload-fixture"}""")
                    }
                }
            }
            val gateway = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val remote = gateway.forMachine("far")
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
                ManageScreen(client = gateway, projectClient = remote) {}
            } } } }
            try {
                ui.onNodeWithText("服务器状态").performClick()
                ui.waitUntil(8000) { ui.onAllNodesWithText("复制诊断摘要").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("复制诊断摘要").performClick()
                ui.runOnUiThread {
                    val mgr = ui.activity.getSystemService(ClipboardManager::class.java)
                    val copied = mgr?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    assertTrue(copied.contains("目标：远程机器"))
                    assertTrue(copied.contains("需要重启；Docker（开发）"))
                    assertTrue(copied.contains("版本检查：未检查"))
                    assertFalse(copied.contains("fixture"))
                    assertFalse(copied.contains(server.url("/").toString()))
                    assertTrue(mgr?.primaryClipDescription?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
                }
                assertTrue(received.isNotEmpty())
                assertTrue(received.all { it.method == "GET" && it.requestUrl?.encodedPath?.startsWith("/api/machines/far/") == true })
                assertEquals(1, received.count { it.requestUrl?.encodedPath?.endsWith("/pi-web/status") == true })

                // The optional remote payload is still blocked. Switch to the gateway and confirm that
                // even a later remote response cannot affect the gateway diagnostics.
                ui.onNodeWithContentDescription("返回").performClick()
                ui.onNodeWithText("管理网关本机").performClick()
                ui.onNodeWithText("服务器状态").performClick()
                ui.waitUntil(8000) { ui.onAllNodesWithText("local-status").fetchSemanticsNodes().isNotEmpty() }
                releaseOptionalStatus.countDown()
                ui.onNodeWithText("复制诊断摘要").performClick()
                ui.runOnUiThread {
                    val copy = ui.activity.getSystemService(ClipboardManager::class.java)
                        ?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    assertTrue(copy.contains("目标：本机"))
                    assertTrue(copy.contains("2.8.0"))
                    assertFalse(copy.contains("1.202612.4"))
                    assertFalse(copy.contains("raw-payload-fixture"))
                }
                assertEquals(listOf("/api/machines/far/pi-web/status", "/api/pi-web/status"),
                    received.mapNotNull { it.requestUrl?.encodedPath }.filter { it.endsWith("/pi-web/status") })
                assertTrue(received.all { it.method == "GET" })
            } finally {
                releaseOptionalStatus.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }
    @Test fun oldHttpFailureCannotEndTheNewRefreshOrAppearBesideItsSuccess() {
        val requests = AtomicInteger()
        val releaseOld = CountDownLatch(1)
        val oldResponding = CountDownLatch(1)
        val releaseNew = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.requestUrl?.encodedPath != "/api/pi-web/status") {
                        return MockResponse().setBody("{}")
                    }
                    return when (requests.incrementAndGet()) {
                        1 -> {
                            releaseOld.await(15, TimeUnit.SECONDS)
                            oldResponding.countDown()
                            MockResponse().setResponseCode(500).setBody("""{"error":"stale-status-fixture"}""")
                        }
                        2 -> {
                            releaseNew.await(15, TimeUnit.SECONDS)
                            MockResponse().setBody(
                                """{"packageName":"@jmfederico/pi-web","components":{"web":{"component":"web",
                                    "available":true,"runtimeVersion":"1.5.0"}},"release":{"latestVersion":"1.5.0"}}""",
                            )
                        }
                        else -> MockResponse().setResponseCode(409)
                    }
                }
            }
            val gateway = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { ManageScreen(gateway) {} } } } }
            try {
                ui.onNodeWithText("服务器状态").performClick()
                ui.waitUntil(8000) { requests.get() == 1 }
                ui.onNodeWithContentDescription("刷新").performClick()
                ui.waitUntil(8000) { requests.get() == 2 }
                releaseOld.countDown()
                assertTrue(oldResponding.await(4, TimeUnit.SECONDS))
                val becameVisible = try {
                    ui.waitUntil(1200) {
                        ui.onAllNodesWithText("复制诊断摘要").fetchSemanticsNodes().isNotEmpty() ||
                            ui.onAllNodesWithText("错误：", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    true
                } catch (_: ComposeTimeoutException) {
                    false
                }
                assertFalse("superseded failure surfaced before the new response", becameVisible)
                releaseNew.countDown()
                ui.waitUntil(8000) { ui.onAllNodesWithText("复制诊断摘要").fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithText("错误：", substring = true).assertDoesNotExist()
                ui.onNodeWithText("复制诊断摘要").performClick()
                ui.runOnUiThread {
                    val copied = ui.activity.getSystemService(ClipboardManager::class.java)
                        ?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    assertTrue(copied.contains("1.5.0"))
                    assertFalse(copied.contains("stale-status-fixture"))
                }
                assertEquals(2, requests.get())
            } finally {
                releaseOld.countDown()
                releaseNew.countDown()
                ui.runOnUiThread { ui.activity.setContent {} }
            }
        }
    }

}
