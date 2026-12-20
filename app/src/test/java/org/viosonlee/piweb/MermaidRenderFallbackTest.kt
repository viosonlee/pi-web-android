package org.viosonlee.piweb.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MermaidRenderFallbackTest {
    @Test fun synchronousProviderFailuresReturnRawFallback() = runBlocking {
        assertNull(renderMermaidSafely<Int> { throw IllegalStateException("provider closed") })
        assertNull(renderMermaidSafely<Int> { throw NoClassDefFoundError("provider missing") })
        assertTrue(renderMermaidSafely { 42 } == 42)
    }

    @Test fun cancellationIsNotInterpretedAsAProviderFailure() {
        val expected = CancellationException("left preview")
        val actual = assertThrows(CancellationException::class.java) {
            runBlocking { renderMermaidSafely { throw expected } }
        }
        assertSame(expected, actual)
    }
}
