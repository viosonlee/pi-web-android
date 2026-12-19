package org.viosonlee.piweb.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class GitRefreshQueueTest {
    @Test fun differentManualRequestsAreNotDroppedWhenWakeSignalsCoalesce() = runBlocking {
        val queue = GitRefreshQueue()
        queue.requestStatus()
        queue.requestDiff()
        queue.requestDiff()
        assertEquals(GitRefreshWork(true, true), queue.next(1000))
        queue.requestStatus()
        assertEquals(GitRefreshWork(true, false), queue.next(1000))
        assertEquals(GitRefreshWork(true, false, automatic = true), queue.next(10))
    }

    @Test fun aVisibleResumeGetsStatusAndPreservesPendingDiff() {
        val queue = GitRefreshQueue()
        queue.requestDiff()
        assertEquals(GitRefreshWork(true, true, automatic = true), queue.onVisible())
        assertEquals(GitRefreshWork(true, false, automatic = true), queue.onVisible())
    }
}
