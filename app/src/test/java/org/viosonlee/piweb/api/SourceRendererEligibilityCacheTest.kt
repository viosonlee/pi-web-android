package org.viosonlee.piweb.api

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SourceRendererEligibilityCacheTest {
    private val eligible = SourceRendererEligibility.Eligible(SourceRendererOrigin.GATEWAY)

    @Test fun laterBlockRecoversFromUnverifiedManifestAfterBoundedBackoff() = runBlocking {
        var time = 0L
        var calls = 0
        val cache = SourceRendererEligibilityCache({ time }) {
            if (++calls == 1) SourceRendererEligibility.RawOnly(SourceRendererUnavailable.UNVERIFIED_MANIFEST)
            else eligible
        }
        assertFalse(cache.isEligible())
        time = 1_999
        assertFalse(cache.isEligible())
        assertEquals(1, calls)
        time = 2_000
        assertTrue(cache.isEligible())
        assertTrue(cache.isEligible())
        assertEquals(2, calls)
    }

    @Test fun knownAbsenceAndUnsupportedCompositionStayRawWithinTheSameScope() = runBlocking {
        for (reason in listOf(SourceRendererUnavailable.NOT_PUBLISHED, SourceRendererUnavailable.UNSUPPORTED_COMPOSITION)) {
            var time = 0L
            var calls = 0
            val cache = SourceRendererEligibilityCache({ time }) {
                calls++
                SourceRendererEligibility.RawOnly(reason)
            }
            assertFalse(cache.isEligible())
            time = 20_000
            assertFalse(cache.isEligible())
            assertEquals(1, calls)
        }
    }

    @Test fun transportFailureStaysRawWithoutPoisoningLaterLookup() = runBlocking {
        var time = 0L
        var calls = 0
        val cache = SourceRendererEligibilityCache({ time }) {
            if (++calls == 1) throw IOException("offline")
            eligible
        }
        assertFalse(cache.isEligible())
        assertFalse(cache.isEligible())
        assertEquals(1, calls)
        time = 2_000
        assertTrue(cache.isEligible())
    }

    @Test fun cancellationPropagatesWithoutCachingOrCooldown() = runBlocking {
        var calls = 0
        val cache = SourceRendererEligibilityCache({ 0L }) {
            if (++calls == 1) throw CancellationException()
            eligible
        }
        try {
            cache.isEligible()
            fail("Expected cancellation")
        } catch (_: CancellationException) {
            assertTrue(cache.isEligible())
            assertEquals(2, calls)
        }
    }
}
