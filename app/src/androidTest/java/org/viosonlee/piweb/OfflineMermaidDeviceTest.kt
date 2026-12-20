package org.viosonlee.piweb

import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.viosonlee.piweb.ui.MermaidImageSize
import org.viosonlee.piweb.ui.OfflineMermaidWebView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class OfflineMermaidDeviceTest {
    @Test fun thePackagedRendererDecodesAnInertFlowchartInAndroidWebView() {
        val ready = CountDownLatch(1)
        val output = AtomicReference<MermaidImageSize?>()
        val labels = AtomicReference<JSONObject?>()
        var owner: OfflineMermaidWebView? = null
        var rendering: Job? = null
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val host = OfflineMermaidWebView(activity)
                    owner = host
                    val window = FrameLayout(activity)
                    window.addView(host.view, FrameLayout.LayoutParams(640, 480))
                    activity.setContentView(window)
                    rendering = CoroutineScope(Dispatchers.Main).launch {
                        output.set(host.render(
                            "flowchart TD\naccTitle: Process overview\naccDescr: Work starts then finishes\nA[开始]-->B[完成]", 640,
                        ))
                        host.view.evaluateJavascript(
                            """(() => {
                                const image = document.getElementById("diagram");
                                const label = document.getElementById(image.getAttribute("aria-describedby"));
                                return {title: image.alt, description: label?.textContent ?? null};
                            })()""".trimIndent(),
                        ) { value ->
                            labels.set(runCatching { JSONObject(value) }.getOrNull())
                            ready.countDown()
                        }
                    }
                }
                assertTrue("Android WebView did not complete the pinned local render", ready.await(35, TimeUnit.SECONDS))
                val dimensions = output.get()
                assertNotNull("Android WebView could not decode the generated inert image", dimensions)
                assertTrue(dimensions!!.width > 1 && dimensions.height > 1)
                assertEquals("Process overview", labels.get()?.optString("title"))
                assertEquals("Work starts then finishes", labels.get()?.optString("description"))
            } finally {
                scenario.onActivity {
                    rendering?.cancel()
                    owner?.dispose()
                }
            }
        }
    }
}
