package org.viosonlee.piweb

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedProfileReadingMigrationTest {
    private val url = "https://fixture.example"
    private val cookie = "pi_auth=fictitious-fixture"
    private fun settings() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("reading-test-${UUID.randomUUID()}", Context.MODE_PRIVATE)

    private fun row(address: String, value: String) = JSONObject()
        .put("name", "Fixture").put("baseUrl", address).put("cookie", value)

    @Test fun anExactLegacyAliasGetsOnlyOnePersistentLocallyGeneratedId() {
        val prefs = settings()
        val unreadable = "enc:v1:malformed-fixture"
        val fixtures = JSONArray().put(row(url, cookie)).put(row("https://other.example", unreadable))
        assertTrue(prefs.edit().putString("baseUrl", url).putString("name", "Fixture")
            .putString("cookie", cookie).putString("profiles", fixtures.toString()).commit())
        assertNull(loadAndMigrateProfiles(prefs).current?.readingIncarnation)
        assertFalse(prefs.contains("readingIncarnation"))
        val selected = loadAndMigrateProfiles(prefs, allocateReadingIds = true)
        val id = checkNotNull(selected.current?.readingIncarnation)
        assertEquals(4, id.version())
        assertEquals(id.toString(), prefs.getString("readingIncarnation", null))
        val written = JSONArray(prefs.getString("profiles", null))
        assertEquals(id.toString(), written.getJSONObject(0).getString("readingIncarnation"))
        assertEquals(unreadable, written.getJSONObject(1).getString("cookie"))
        assertFalse(written.getJSONObject(1).has("readingIncarnation"))
        assertEquals(cookie, selected.current?.credential?.cookie)
        assertEquals(id, loadAndMigrateProfiles(prefs).current?.readingIncarnation)
        assertEquals(id, loadAndMigrateProfiles(prefs, allocateReadingIds = true).current?.readingIncarnation)
    }

    @Test fun duplicateAddressOrDifferentCredentialDoesNotAcquireTheActiveBookmarkScope() {
        for (fixtures in listOf(
            JSONArray().put(row(url, cookie)).put(row(url, "pi_auth=another-fixture")),
            JSONArray().put(row(url, "pi_auth=another-fixture")),
        )) {
            val prefs = settings()
            assertTrue(prefs.edit().putString("baseUrl", url).putString("name", "Fixture")
                .putString("cookie", cookie).putString("profiles", fixtures.toString()).commit())
            val selected = loadAndMigrateProfiles(prefs, allocateReadingIds = true)
            assertNull(selected.current?.readingIncarnation)
            assertFalse(prefs.contains("readingIncarnation"))
            val written = JSONArray(prefs.getString("profiles", null))
            assertEquals(fixtures.length(), written.length())
            for (i in 0 until written.length()) assertFalse(written.getJSONObject(i).has("readingIncarnation"))
            assertEquals(cookie, selected.current?.credential?.cookie)
        }
    }
}
