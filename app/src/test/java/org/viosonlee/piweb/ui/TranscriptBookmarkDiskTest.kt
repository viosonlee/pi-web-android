package org.viosonlee.piweb.ui

import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TranscriptBookmarkDiskTest {
    @get:Rule val temp = TemporaryFolder()

    private val a = UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68")
    private val b = UUID.fromString("627d52a2-354d-4109-ae63-4896be5ec2b9")
    private fun scope(id: UUID, session: String = "s") = BookmarkScope(id, "local", "p", "w", session, "/repo")
    private fun file(id: UUID) = File(temp.root, checkNotNull(transcriptBookmarkFileName(id)))
    private fun mark(disk: TranscriptBookmarkDisk, scope: BookmarkScope): ReadingBookmark? =
        (disk.read(scope.connection) as? BookmarkDiskRead.Ready)?.records?.get(checkNotNull(bookmarkStorageKey(scope)))

    @Test fun writesAndUpdatesSeparateExactScopes() {
        val disk = TranscriptBookmarkDisk(temp.root)
        assertEquals(BookmarkDiskRead.Missing, disk.read(a))
        assertTrue(disk.store(scope(a), ReadingBookmark.Bottom))
        val otherSession = scope(a, "other")
        val anchor = ReadingBookmark.Anchor("a".repeat(64), -7)
        assertTrue(disk.store(otherSession, anchor))
        assertEquals(ReadingBookmark.Bottom, mark(disk, scope(a)))
        assertEquals(anchor, mark(disk, otherSession))
        assertEquals(BookmarkDiskRead.Missing, disk.read(b))
        assertTrue(disk.store(scope(a), anchor))
        assertEquals(anchor, mark(disk, scope(a)))
    }

    @Test fun invalidUtf8ExcessSizeAndNoncanonicalJsonAreNotOverwritten() {
        val disk = TranscriptBookmarkDisk(temp.root)
        for (bytes in listOf(byteArrayOf(0xc3.toByte(), 0x28), ByteArray(32_769) { 42 },
            "${TranscriptBookmarkRecords.empty().encode()} tail".toByteArray())) {
            file(a).writeBytes(bytes)
            assertEquals(BookmarkDiskRead.Unavailable, disk.read(a))
            assertFalse(disk.store(scope(a), ReadingBookmark.Bottom))
            assertArrayEquals(bytes, file(a).readBytes())
        }
    }

    @Test fun abandonedWritesStayUnavailableAndPurgeOnlyExactConnection() {
        val disk = TranscriptBookmarkDisk(temp.root)
        assertTrue(disk.store(scope(b), ReadingBookmark.Bottom))
        val pending = File(temp.root, file(a).name + ".new")
        val legacy = File(temp.root, file(a).name + ".bak")
        pending.writeText("pending")
        legacy.writeText("legacy")
        assertEquals(BookmarkDiskRead.Unavailable, disk.read(a))
        assertFalse(disk.store(scope(a), ReadingBookmark.Bottom))
        assertEquals("pending", pending.readText())
        assertEquals("legacy", legacy.readText())
        assertTrue(disk.purge(a))
        assertEquals(BookmarkDiskRead.Missing, disk.read(a))
        assertEquals(ReadingBookmark.Bottom, mark(disk, scope(b)))
    }

    @Test fun invalidNamespaceAndNonfileTargetCannotBeUsed() {
        val disk = TranscriptBookmarkDisk(temp.root)
        val invalid = UUID(0, 0)
        assertEquals(BookmarkDiskRead.Unavailable, disk.read(invalid))
        assertFalse(disk.store(scope(invalid), ReadingBookmark.Bottom))
        assertFalse(disk.purge(invalid))
        assertTrue(file(a).mkdir())
        assertEquals(BookmarkDiskRead.Unavailable, disk.read(a))
        assertFalse(disk.store(scope(a), ReadingBookmark.Bottom))
        assertTrue(file(a).isDirectory)
    }
}
