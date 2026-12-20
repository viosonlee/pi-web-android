package org.viosonlee.piweb.ui

import androidx.javascriptengine.JavaScriptSandbox
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in instrumentation using the installed provider and APK gzip, with only local inert fixtures.
 * Pass requireJavaScriptProvider=true when this run must certify the real provider.
 */
@RunWith(AndroidJUnit4::class)
class OfflineCodeHighlighterDeviceTest {
    @Before fun requireSupportedSandbox() {
        val supported = JavaScriptSandbox.isSupported()
        val required = InstrumentationRegistry.getArguments().getString("requireJavaScriptProvider") == "true"
        val unavailable = "AndroidX JavaScriptSandbox provider unavailable; real highlighting was not exercised"
        if (!supported && required) fail(unavailable)
        assumeTrue(unavailable, supported)
    }

    @Test fun packagedHighlighterReturnsUtf16KeywordOffsetsThroughTheProvider() = runBlocking {
        val engine = OfflineCodeHighlighter(InstrumentationRegistry.getInstrumentation().targetContext)
        val fixtures = listOf(
            Triple("// 😀\nval snow = \"雪\"\n", "demo.kt", "val"),
            Triple("// 😀\nconst snow = \"雪\";\n", "demo.js", "const"),
        )
        for ((source, filename, keyword) in fixtures) {
            val start = source.indexOf(keyword)
            val spans = engine.highlight(source, language = null, basename = filename)
            assertNotNull("Supported provider did not return the packaged tokenizer's spans for $filename", spans)
            assertTrue(
                "Expected UTF-16 keyword span at $start for $filename",
                spans.orEmpty().contains(SyntaxStyleSpan(start, start + keyword.length, SyntaxStyleKind.KEYWORD)),
            )
        }
    }

    @Test fun plaintextFallsBackToRawEvenForAKnownFilename() = runBlocking {
        val engine = OfflineCodeHighlighter(InstrumentationRegistry.getInstrumentation().targetContext)
        assertNull(engine.highlight("Plain 😀 résumé\n", language = "plaintext", basename = "demo.kt"))
    }
}
