package org.viosonlee.piweb.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiRequestEpochTest {
    @Test fun queuedOutputExitErrorAndReadyCannotMutateReplacementConnection() {
        val epoch = UiRequestEpoch()
        val first = epoch.advance()
        val events = mutableListOf<String>()
        fun enqueue(token: Long, event: String): () -> Unit = {
            if (epoch.current(token)) events.add(event)
        }
        val late = listOf("output A", "exit A", "error A", "ready A", "closed A")
            .map { enqueue(first, it) }
        epoch.advance() // ユーザーが端末 B を選んだ時点で取り消す。
        val second = epoch.advance()
        enqueue(second, "ready B")()
        epoch.invalidate(first) // A の遅い dispose も B を無効化しない。
        late.forEach { it() }
        enqueue(second, "output B")()
        assertEquals(listOf("ready B", "output B"), events)
    }

    @Test fun everyNavigationInvalidatesSlowResultEvenAtTheSamePath() {
        val epoch = UiRequestEpoch()
        repeat(5) { // 戻る・ルート・パンくず・子ディレクトリ・更新
            val read = epoch.advance()
            assertTrue(epoch.current(read))
            epoch.advance()
            assertFalse(epoch.current(read))
        }
    }

    @Test fun abandonedReadCannotOverrideLaterReadOfSameFile() {
        val epoch = UiRequestEpoch()
        val oldRead = epoch.advance()
        val newRead = epoch.advance()
        assertTrue(epoch.current(newRead))
        epoch.invalidate(oldRead)
        assertFalse(epoch.current(oldRead))
        assertTrue(epoch.current(newRead))
    }
}
