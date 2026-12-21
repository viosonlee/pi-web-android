package org.viosonlee.piweb

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.viosonlee.piweb.api.PiWebClient
import org.viosonlee.piweb.api.ServerProfile
import org.viosonlee.piweb.ui.PiWebTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectOrderingUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun longPressDragReleasedWithoutRecompositionPersistsAndRestoresProjectOrder() {
        dragAndVerify(unequalHeight = false)
    }

    @Test fun unequalHeightCardsKeepTheirOrderDuringContinuedDragging() {
        dragAndVerify(unequalHeight = true)
    }

    @Test fun multipleThresholdCrossingsAndReleaseInOneBatchPersistTheFinalSlot() {
        dragAndVerify(unequalHeight = false, multiple = true)
    }

    @Test fun holdingTheFirstVisibleCardAfterOneSwapDoesNotKeepAdvancing() {
        dragAndVerify(unequalHeight = false, multiple = true, holdFirstSwap = true)
    }

    private fun dragAndVerify(unequalHeight: Boolean, multiple: Boolean = false, holdFirstSwap: Boolean = false) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/api/machines" -> MockResponse().setBody("""{"machines":[{"id":"local","name":"本机"}]}""")
                    "/api/machines/local/projects" -> MockResponse().setBody(if (multiple)
                        """[{"id":"a","name":"项目甲","path":"/a"},{"id":"b","name":"项目乙","path":"/b"},{"id":"c","name":"项目丙","path":"/c"},{"id":"d","name":"项目丁","path":"/d"}]"""
                        else """[{"id":"a","name":"项目甲","path":"/a"},{"id":"b","name":"项目乙","path":"/b"}]""")
                    "/api/machines/local/projects/a/workspaces",
                    "/api/machines/local/projects/c/workspaces",
                    "/api/machines/local/projects/d/workspaces" -> MockResponse().setBody("""{"workspaces":[]}""")
                    "/api/machines/local/projects/b/workspaces" -> MockResponse().setBody(if (unequalHeight)
                        """{"workspaces":[{"id":"wb","projectId":"b","path":"/b","kind":"main","isMain":true}]}"""
                        else """{"workspaces":[]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val client = PiWebClient(ServerProfile("fixture", server.url("/").toString(), "pi_auth=fixture"))
            val prefs = ui.activity.getSharedPreferences("project-order", Context.MODE_PRIVATE)
            prefs.edit().clear().commit()
            fun show() {
                ui.runOnUiThread {
                    ui.activity.setContent { PiWebTheme { Surface {
                        ProjectsScreen(client, client, "fixture", {}, {}, { _, _ -> }, {})
                    } } }
                }
                ui.waitUntil(7000) {
                    ui.onAllNodesWithText("项目乙").fetchSemanticsNodes().isNotEmpty()
                }
            }
            show()
            val first = ui.onNodeWithContentDescription("长按拖动排序：项目甲")
            val second = ui.onNodeWithContentDescription("长按拖动排序：项目乙")
            val moving = if (unequalHeight || multiple) first else second
            val target = if (multiple && !holdFirstSwap) ui.onNodeWithContentDescription("长按拖动排序：项目丙")
                else if (unequalHeight || holdFirstSwap) second else first
            val delta = target.fetchSemanticsNode().boundsInRoot.center.y -
                moving.fetchSemanticsNode().boundsInRoot.center.y + if (unequalHeight) 80f else if (multiple) 24f else -24f
            val firstDelta = second.fetchSemanticsNode().boundsInRoot.center.y -
                first.fetchSemanticsNode().boundsInRoot.center.y + 24f
            moving.performTouchInput {
                down(center)
                advanceEventTime(700)
                if (multiple && !holdFirstSwap) {
                    moveBy(Offset(0f, firstDelta))
                    moveBy(Offset(0f, delta - firstDelta))
                } else moveBy(Offset(0f, delta))
                // Dispatch the threshold-crossing move and release in one batch: no idle in between.
                if (!unequalHeight && !holdFirstSwap) up()
            }
            if (unequalHeight) {
                repeat(4) {
                    ui.waitForIdle()
                    assertTrue(ui.onNodeWithText("项目乙").fetchSemanticsNode().boundsInRoot.top <
                        ui.onNodeWithText("项目甲").fetchSemanticsNode().boundsInRoot.top)
                    moving.performTouchInput { moveBy(Offset(0f, 1f)) }
                }
                moving.performTouchInput { up() }
            }
            if (holdFirstSwap) {
                repeat(4) {
                    ui.mainClock.advanceTimeBy(250)
                    ui.waitForIdle()
                    val aTop = ui.onNodeWithText("项目甲").fetchSemanticsNode().boundsInRoot.top
                    assertTrue(ui.onNodeWithText("项目乙").fetchSemanticsNode().boundsInRoot.top < aTop)
                    assertTrue(aTop < ui.onNodeWithText("项目丙").fetchSemanticsNode().boundsInRoot.top)
                }
                moving.performTouchInput { up() }
            }
            val expected = if (holdFirstSwap) listOf("b", "a", "c", "d")
                else if (multiple) listOf("b", "c", "a", "d") else listOf("b", "a")
            ui.waitUntil(5000) {
                parseProjectOrder(prefs.getString(client.projectOrderScope, null)) == expected
            }
            assertEquals(expected, parseProjectOrder(prefs.getString(client.projectOrderScope, null)))
            ui.runOnUiThread { ui.activity.setContent {} }
            show()
            assertTrue(ui.onNodeWithText("项目乙").fetchSemanticsNode().boundsInRoot.top <
                ui.onNodeWithText("项目甲").fetchSemanticsNode().boundsInRoot.top)
            if (multiple && !holdFirstSwap) assertTrue(ui.onNodeWithText("项目丙").fetchSemanticsNode().boundsInRoot.top <
                ui.onNodeWithText("项目甲").fetchSemanticsNode().boundsInRoot.top)
            ui.runOnUiThread { ui.activity.setContent {} }
        }
    }
}
