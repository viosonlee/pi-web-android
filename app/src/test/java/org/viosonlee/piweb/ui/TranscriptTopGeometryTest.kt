package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranscriptTopGeometryTest {
    @Test fun rowZeroOffsetAndMeasuredHeaderMakeRowOneARealPartOfTopZone() {
        assertEquals(40, TranscriptTopGeometry(0, 40, 14).estimate(null, 64))
        assertEquals(62, TranscriptTopGeometry(1, 0, 14).estimate(48, 64))
        assertEquals(64, TranscriptTopGeometry(1, 2, 14).estimate(48, 64))
        assertEquals(65, TranscriptTopGeometry(1, 3, 14).estimate(48, 64))
    }

    @Test fun unknownHiddenRowsSupplyOnlyCertifiedOutsideLowerBounds() {
        assertNull(TranscriptTopGeometry(1, 0, 14).estimate(null, 64))
        assertNull(TranscriptTopGeometry(2, 0, 14).estimate(24, 64))
        assertEquals(76, TranscriptTopGeometry(2, 0, 14).estimate(48, 64))
        assertEquals(70, TranscriptTopGeometry(5, 0, 14).estimate(null, 64))
    }
}
