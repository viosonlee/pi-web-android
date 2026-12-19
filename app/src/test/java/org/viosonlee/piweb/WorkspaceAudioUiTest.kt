package org.viosonlee.piweb

import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.Project
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.api.Workspace
import org.viosonlee.piweb.ui.AudioPreviewPlayer
import org.viosonlee.piweb.ui.AudioPreviewState
import org.viosonlee.piweb.ui.FilesScreen
import org.viosonlee.piweb.ui.PiWebTheme
import org.viosonlee.piweb.ui.WorkspaceAudioPreview

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkspaceAudioUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun loadedAudioWaitsForPlayCommitsASeekAndClosesWhenLeaving() {
        val fake = FakePlayer()
        val downloads = AtomicInteger()
        val showing = mutableStateOf(true)
        render { if (showing.value) WorkspaceAudioPreview({ fake }, true, { downloads.incrementAndGet() }) }
        await("正在读取音频…")
        ui.onNodeWithText("播放").assertDoesNotExist()
        ui.runOnIdle { fake.state.value = AudioPreviewState(prepared = true, durationMs = 4000) }
        await("播放")
        assertEquals(0, fake.playClicks.get())
        ui.onNodeWithText("播放").performClick()
        await("暂停")
        ui.onNodeWithContentDescription("音频播放进度").performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(2000f))
        }
        assertEquals(listOf(2000L), fake.seeks)
        ui.onNodeWithText("暂停").performClick()
        await("播放")
        assertEquals(2, fake.playClicks.get())
        ui.runOnIdle { fake.state.value = AudioPreviewState(failed = true) }
        await("无法预览音频，可下载到设备后播放。")
        ui.onNodeWithText("下载到设备").assertIsEnabled().performClick()
        assertEquals(1, downloads.get())
        ui.runOnIdle { showing.value = false }
        ui.waitForIdle()
        assertEquals(1, fake.closed.get())
    }

    @Test fun filesRoutesAudioToTheCurrentMachineAndKeepsDownloadWhenThePluginIsMissing() {
        MockWebServer().use { server ->
            val paths = CopyOnWriteArrayList<String>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    paths.add(path)
                    return when {
                        path == "/api/machines/far/projects/p/workspaces/w/tree" ->
                            MockResponse().setBody("""{"path":"","entries":[{"name":"voice.WAV","path":"voice.WAV","type":"file","size":20}]}""")
                        path == "/api/machines/far/pi-web-plugins/manifest.json" -> MockResponse().setBody("""{"plugins":[]}""")
                        path == "/api/machines/far/projects/p/workspaces/w/file/preview" -> {
                            check(request.requestUrl!!.queryParameter("path") == "voice.WAV")
                            check(request.requestUrl!!.queryParameter("download") == "1")
                            MockResponse().setHeader("Content-Disposition", "attachment; filename=voice.WAV")
                                .setBody("fixture audio bytes")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "fixture")).forMachine("far")
            val project = Project("p", "项目", "/p")
            val workspace = Workspace("w", "p", "/p", "main", true)
            render { FilesScreen(client, project, workspace) {} }
            await("voice.WAV")
            ui.onNodeWithText("voice.WAV").performClick()
            await("无法预览音频，可下载到设备后播放。")
            ui.onNodeWithText("下载到设备").assertIsEnabled()
            ui.onNodeWithText("编辑").assertDoesNotExist()
            assertTrue("/api/machines/far/pi-web-plugins/manifest.json" in paths)
            assertFalse(paths.any { it.endsWith("/file") || it.contains("audio.read") })
            ui.onNodeWithText("下载到设备").performClick()
            await("选择保存位置")
            assertEquals(1, paths.count { it == "/api/machines/far/projects/p/workspaces/w/file/preview" })
            ui.onNodeWithText("取消").performClick()
            ui.onNodeWithContentDescription("返回").performClick()
            await("根目录")
            render { }
        }
    }

    private class FakePlayer : AudioPreviewPlayer {
        override val state = MutableStateFlow(AudioPreviewState())
        val playClicks = AtomicInteger()
        val closed = AtomicInteger()
        val seeks = CopyOnWriteArrayList<Long>()
        override fun playOrPause() {
            playClicks.incrementAndGet()
            state.value = state.value.copy(playing = !state.value.playing)
        }
        override fun pause() { state.value = state.value.copy(playing = false) }
        override fun seekTo(positionMs: Long) { seeks += positionMs }
        override fun setForeground(foreground: Boolean) { if (!foreground) pause() }
        override fun close() { closed.incrementAndGet() }
    }

    private fun render(content: @Composable () -> Unit) {
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface { content() } } } }
    }

    private fun await(label: String) =
        ui.waitUntil(10000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
}
