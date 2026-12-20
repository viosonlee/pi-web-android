package org.viosonlee.piweb.ui

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID

private const val MAX_BOOKMARK_BYTES = 32_768

internal sealed interface BookmarkDiskRead {
    data object Missing : BookmarkDiskRead
    data object Unavailable : BookmarkDiskRead
    data class Ready(val records: TranscriptBookmarkRecords) : BookmarkDiskRead
}

/** Blocking app-private operations. Call only on IO; reads and writes are serialized process-wide. */
internal class TranscriptBookmarkDisk internal constructor(private val root: File) {
    constructor(context: Context) : this(context.applicationContext.noBackupFilesDir)

    private fun target(id: UUID): File? = transcriptBookmarkFileName(id)?.let { File(root, it) }
    private fun siblings(base: File) = listOf(File(root, base.name + ".new"), File(root, base.name + ".bak"))
    private fun missing(file: File): Boolean = Files.notExists(file.toPath(), NOFOLLOW_LINKS)
    private fun normalRoot(): Boolean = Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)

    fun read(id: UUID): BookmarkDiskRead = synchronized(lock) {
        target(id)?.let(::readLocked) ?: BookmarkDiskRead.Unavailable
    }

    private fun readLocked(base: File): BookmarkDiskRead = try {
        when {
            !normalRoot() || !siblings(base).all(::missing) -> BookmarkDiskRead.Unavailable
            missing(base) -> BookmarkDiskRead.Missing
            !Files.isRegularFile(base.toPath(), NOFOLLOW_LINKS) -> BookmarkDiskRead.Unavailable
            else -> readBase(base)
        }
    } catch (_: Exception) {
        BookmarkDiskRead.Unavailable
    }

    private fun readBase(base: File): BookmarkDiskRead {
        val bytes = ByteArray(MAX_BOOKMARK_BYTES + 1)
        val length = Files.newInputStream(base.toPath(), NOFOLLOW_LINKS).use { input ->
            var used = 0
            while (used < bytes.size) {
                val got = input.read(bytes, used, bytes.size - used)
                if (got == -1) break
                if (got == 0) return BookmarkDiskRead.Unavailable
                used += got
            }
            used
        }
        if (length > MAX_BOOKMARK_BYTES) return BookmarkDiskRead.Unavailable
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, 0, length)).toString()
        val records = TranscriptBookmarkRecords.decode(text) ?: return BookmarkDiskRead.Unavailable
        if (records.encode() != text) return BookmarkDiskRead.Unavailable
        return BookmarkDiskRead.Ready(records)
    }

    /** Updates a single scope's mark without losing concurrent updates to other scopes. */
    fun store(scope: BookmarkScope, bookmark: ReadingBookmark): Boolean = synchronized(lock) {
        val key = bookmarkStorageKey(scope) ?: return@synchronized false
        val base = target(scope.connection) ?: return@synchronized false
        val existing = when (val loaded = readLocked(base)) {
            BookmarkDiskRead.Unavailable -> return@synchronized false
            BookmarkDiskRead.Missing -> TranscriptBookmarkRecords.empty()
            is BookmarkDiskRead.Ready -> loaded.records
        }
        val changed = existing.withBookmark(key, bookmark) ?: return@synchronized false
        val text = changed.encode()
        if (existing.encode() == text) return@synchronized true
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BOOKMARK_BYTES) return@synchronized false
        val pending = siblings(base).first().toPath()
        try {
            FileChannel.open(pending, WRITE, CREATE_NEW, NOFOLLOW_LINKS).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) {
                    if (channel.write(buffer) <= 0) return@synchronized false
                }
                channel.force(true)
            }
            // No delete-and-rename fallback: if the filesystem cannot replace atomically,
            // leave the old base and candidate intact and treat the scope as unavailable.
            Files.move(pending, base.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: Exception) {
            return@synchronized false
        }
        (readLocked(base) as? BookmarkDiskRead.Ready)?.records?.encode() == text
    }

    /** Only for an explicitly retired exact connection, never for read/write recovery. */
    fun purge(id: UUID): Boolean = synchronized(lock) {
        val base = target(id) ?: return@synchronized false
        if (!normalRoot()) return@synchronized false
        try {
            val files = siblings(base) + base
            for (file in files) Files.deleteIfExists(file.toPath())
            files.all(::missing)
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        val lock = Any()
    }
}
