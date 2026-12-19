package org.viosonlee.piweb

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.UpdateChecker
import org.viosonlee.piweb.ui.UpdateWorkspace

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdateEntryTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun settingsRejectInsecureFeedAndRememberDisabledState() {
        val prefs = ui.activity.getSharedPreferences("updates", Context.MODE_PRIVATE)
        ui.onNodeWithText("应用更新").performClick()
        ui.onNodeWithText("HTTPS 更新清单地址").performTextInput("http://invalid.test/latest.json")
        ui.onNodeWithText("保存并检查更新").performClick()
        ui.onNodeWithText("请输入不含凭据", substring = true).assertExists()
        assertFalse(prefs.contains("url"))
        ui.onNodeWithText("关闭自动更新").performClick()
        ui.onNodeWithText("已关闭自动更新").assertExists()
        assertEquals("", prefs.getString("url", null))
        ui.onNodeWithText("关闭").performClick()
        ui.onNodeWithText("保存并连接").assertExists()
    }

    @Test fun bindWorkspaceAndFindNewVersionAgainOnStartup() {
        val profile = ServerProfile("test", "https://gateway.test", "pi_auth=fixture")
        val workspace = UpdateWorkspace(profile.baseUrl, "far", "p", "w")
        val manifest = """{"tag_name":"v0.4.0-1000","assets":[{"name":"pi-web-android-1000.apk","digest":"sha256:${"0".repeat(64)}"}]}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals(workspace.url("latest.json"), chain.request().url.toString())
            assertEquals(profile.cookie, chain.request().header("Cookie"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(manifest.toResponseBody("application/json".toMediaType())).build()
        }.build()

        fun launchCheck(manual: Boolean) {
            ui.runOnUiThread {
                ui.activity.setContent {
                    androidx.compose.runtime.key(manual) {
                        var open by remember { mutableStateOf(true) }
                        if (open) UpdateChecker(profile, manual, if (manual) workspace else null, http) { open = false }
                    }
                }
            }
        }
        fun awaitPrompt() {
            ui.waitUntil(5000) { ui.onAllNodesWithText("立即更新").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("新版本 v0.4.0-1000").assertExists()
        }

        launchCheck(true)
        ui.onNodeWithText("使用此工作区的 pi-web-updates 目录").performClick()
        ui.onNodeWithText("保存并检查更新").performClick()
        awaitPrompt()
        val prefs = ui.activity.getSharedPreferences("updates", Context.MODE_PRIVATE)
        assertEquals(workspace, UpdateWorkspace.decode(prefs.getString("workspace", null)!!))
        ui.onNodeWithText("稍后").performClick()
        ui.onNodeWithText("立即更新").assertDoesNotExist()
        launchCheck(false)
        awaitPrompt()
    }
}
