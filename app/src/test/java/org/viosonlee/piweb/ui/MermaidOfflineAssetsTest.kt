package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test

class MermaidOfflineAssetsTest {
    @Test fun onlyExactPackagedResourcesAreServed() {
        for (item in OfflineMermaidAsset.entries) {
            assertEquals(item, offlineMermaidAssetFor("GET", OFFLINE_MERMAID_ORIGIN + item.route, mainFrame = false))
        }
        assertEquals(OfflineMermaidAsset.Host, offlineMermaidAssetFor("GET", offlineMermaidHostUrl, mainFrame = true))
        assertNull(offlineMermaidAssetFor("GET", OFFLINE_MERMAID_ORIGIN + OfflineMermaidAsset.Engine.route, mainFrame = true))
        assertTrue(OfflineMermaidAsset.Engine.compressed)
    }

    @Test fun doesNotFollowSourcesFromOutsideTheFixedHostOrOtherPaths() {
        val rejected = listOf(
            "https://another.invalid/root/index.html", "http://offline-diagram.invalid/root/index.html",
            "https://offline-diagram.invalid:444/root/index.html", "https://offline-diagram.invalid/root/unknown",
            "$offlineMermaidHostUrl?theme=anything", "$offlineMermaidHostUrl#other",
        )
        for (url in rejected) assertNull(url, offlineMermaidAssetFor("GET", url, mainFrame = false))
        assertNull(offlineMermaidAssetFor("POST", offlineMermaidHostUrl, mainFrame = false))
    }

    @Test fun hostAndFrameDeclareNoOutboundConnectionsAndNoInlineCode() {
        for (item in listOf(OfflineMermaidAsset.Host, OfflineMermaidAsset.Frame)) {
            val headers = item.offlineResponseHeaders()
            val csp = checkNotNull(headers["Content-Security-Policy"])
            assertTrue("connect-src 'none'" in csp)
            assertTrue("base-uri 'none'" in csp)
            assertFalse("script-src 'unsafe-inline'" in csp)
            assertEquals("no-store", headers["Cache-Control"])
        }
    }
}
