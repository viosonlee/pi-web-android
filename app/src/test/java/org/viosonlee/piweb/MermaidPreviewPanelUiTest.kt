package org.viosonlee.piweb

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.viosonlee.piweb.ui.LocalMermaidPreviewScope
import org.viosonlee.piweb.ui.MarkdownText
import org.viosonlee.piweb.ui.MermaidPreviewPanel
import org.viosonlee.piweb.ui.MermaidPreviewScope
import org.viosonlee.piweb.ui.MermaidSurface
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class MermaidPreviewPanelUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun aStreamedFenceStaysRawAndAClosedFenceRequiresATapBeforeRendering() {
        val exact = "flowchart TD\r\n  A-->B"
        val text = mutableStateOf("```mermaid\r\n$exact")
        val rendered = mutableListOf<String>()
        val scope = MermaidPreviewScope({ true }, object : MermaidSurface {
            @Composable override fun Content(source: String, onComplete: (Boolean) -> Unit) {
                LaunchedEffect(source) { rendered += source; onComplete(true) }
                Text("图表夹具")
            }
        })
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            CompositionLocalProvider(LocalMermaidPreviewScope provides scope) { MarkdownText(text.value) }
        } } } }
        try {
            ui.onNodeWithText("生成图表").assertDoesNotExist()
            assertTrue(rendered.isEmpty())
            ui.runOnUiThread { text.value += "\r\n```" }
            waitVisible("生成图表")
            assertTrue(rendered.isEmpty())
            ui.onNodeWithText("语法高亮").performClick()
            waitVisible("关闭高亮")
            ui.onNodeWithText(exact).assertIsDisplayed()
            assertTrue(rendered.isEmpty())
            ui.onNodeWithText("生成图表").performClick()
            waitVisible("图表夹具")
            assertEquals(listOf(exact), rendered)
            ui.onNodeWithText("复制代码").performClick()
            val clipboard = ui.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(exact, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            ui.onNodeWithText("查看原文").performClick()
            ui.onNodeWithText("图表夹具").assertDoesNotExist()
            waitVisible("生成图表")
        } finally { ui.runOnUiThread { ui.activity.setContent {} } }
    }

    @Test fun aFailedFileDiagramKeepsTheOriginalSourceAndDoesNotRetryByItself() {
        val source = "flowchart TD\nA-->B"
        val rendered = mutableListOf<String>()
        val scope = MermaidPreviewScope({ true }, object : MermaidSurface {
            @Composable override fun Content(source: String, onComplete: (Boolean) -> Unit) {
                LaunchedEffect(source) { rendered += source; onComplete(false) }
            }
        })
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            CompositionLocalProvider(LocalMermaidPreviewScope provides scope) {
                MermaidPreviewPanel(source = source, filename = "fixture.MERMAID", complete = true) { Text("原文夹具") }
            }
        } } } }
        try {
            waitVisible("生成图表")
            ui.onNodeWithText("生成图表").performClick()
            waitVisible("无法生成图表，原文仍可查看和复制。")
            ui.onNodeWithText("原文夹具").assertIsDisplayed()
            assertEquals(listOf(source), rendered)
        } finally { ui.runOnUiThread { ui.activity.setContent {} } }
    }

    @Test fun absentMermaidCapabilityKeepsOnlyRawSourceAndDoesNotLaunchAProvider() {
        val checked = java.util.concurrent.atomic.AtomicBoolean()
        val rendered = java.util.concurrent.atomic.AtomicBoolean()
        val source = "flowchart TD\nA-->B"
        val scope = MermaidPreviewScope({ checked.set(true); false }, object : MermaidSurface {
            @Composable override fun Content(source: String, onComplete: (Boolean) -> Unit) {
                LaunchedEffect(source) { rendered.set(true) }
            }
        })
        ui.runOnUiThread { ui.activity.setContent { PiWebTheme { Surface {
            CompositionLocalProvider(LocalMermaidPreviewScope provides scope) {
                MermaidPreviewPanel(source, marker = "mermaid", complete = true) { Text(source) }
            }
        } } } }
        try {
            ui.waitUntil(6000) { checked.get() }
            ui.onNodeWithText(source).assertIsDisplayed()
            ui.onNodeWithText("语法高亮").assertDoesNotExist()
            ui.onNodeWithText("生成图表").assertDoesNotExist()
            assertFalse(rendered.get())
        } finally { ui.runOnUiThread { ui.activity.setContent {} } }
    }

    private fun waitVisible(value: String) {
        ui.waitUntil(6000) {
            ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() && ui.onNodeWithText(value).isDisplayed()
        }
    }
}
