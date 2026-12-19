package org.viosonlee.piweb.api

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SessionTreeTest {
    @Test fun activePathAndRequestPreconditionAreTiedToOpenedSnapshot() {
        val tree = parseSessionTree(JSONObject("""
            {"nodes":[
                {"id":"old","parentId":null,"kind":"user","summary":"old"},
                {"id":"a","parentId":"old","kind":"assistant","summary":"a"},
                {"id":"b","parentId":"old","kind":"assistant","summary":"b"}
            ],"activeLeafId":"b","activePathIds":["old","b"]}
        """.trimIndent()))
        assertEquals(listOf(0, 1, 1), tree.rows().map { it.depth })
        assertEquals(listOf(true, false, true), tree.rows().map { it.active })
        assertEquals(SessionTreeTarget("a", "b"), tree.target("a"))
        assertEquals(SessionTreeTarget("a", null), tree.copy(activeLeafId = null).target("a"))
        assertThrows(IllegalArgumentException::class.java) { tree.target("missing") }
    }
}
