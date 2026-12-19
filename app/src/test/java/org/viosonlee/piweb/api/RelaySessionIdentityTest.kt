package org.viosonlee.piweb.api

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RelaySessionIdentityTest {
    @Test fun catalogKeepsOnlyTheTypedBrowserPublicRelayLinkForLiveAndArchivedRows() {
        val path = "handoffs/50% + # 中"
        val metadata = envelope(path)
        for (archived in listOf(false, true)) {
            val row = parseCatalogSession(JSONObject().put("id", "fixture").put("cwd", "/w")
                .put("archived", archived).put("metadata", metadata))
            assertEquals(archived, row.info.archived)
            val link = requireNotNull(row.relay)
            assertEquals(path, link.packetPath)
            assertEquals("50% + # 中", link.relayName)
            assertEquals("A.8-x_y", link.leg)
        }
        assertNull(RelaySessionIdentity.fromMetadata(JSONObject().put("other-namespace", metadata.get(KEY))))
    }

    @Test fun rejectsWrongTypesVersionsNamesAndLegsWithoutCoercion() {
        val path = "handoff/log"
        fun fields(vararg changes: Pair<String, Any>): RelaySessionIdentity? {
            val result = envelope(path)
            for ((k, v) in changes) result.getJSONObject(KEY).put(k, v)
            return RelaySessionIdentity.fromMetadata(result)
        }
        for (bad in listOf("1", 1.25, 0, 2, true, JSONObject.NULL)) assertNull(fields("version" to bad))
        assertNotNull(fields("version" to 1.0))
        assertNull(fields("packetPath" to 1))
        assertNull(fields("relayName" to "another"))
        for (bad in listOf("", "_01", "abc/xyz", "a\n", "x".repeat(33), 2)) assertNull(fields("leg" to bad))
    }

    @Test fun rejectsOutsideScopeOrNonCanonicalPathButKeepsLiteralSpecialCharacters() {
        for (path in listOf("", "/absolute/packet", "C:/packet", "c:packet", "~/packet", "~",
            "dir//packet", "dir/./packet", "dir/../packet", "dir/packet/", " dir/packet", "dir/packet ",
            "dir/\u00A0packet", "dir/\uFEFFpacket", "dir\\packet", "dir/p\u001Fa", "dir/p\u007Fa", "a".repeat(4097))) {
            assertNull(path, RelaySessionIdentity.fromMetadata(envelope(path)))
        }
        assertNotNull(RelaySessionIdentity.fromMetadata(envelope("a".repeat(4096))))
        assertNotNull(RelaySessionIdentity.fromMetadata(envelope("outside-default/%2e%2e + # 中")))
    }

    private fun envelope(path: String) = JSONObject().put(KEY, JSONObject().put("version", 1)
        .put("packetPath", path).put("relayName", path.substringAfterLast('/')).put("leg", "A.8-x_y"))

    private companion object { const val KEY = "@jmfederico/pi-relay" }
}
