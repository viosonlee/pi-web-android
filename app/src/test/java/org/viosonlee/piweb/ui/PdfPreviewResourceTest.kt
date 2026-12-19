package org.viosonlee.piweb.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

class PdfPreviewResourceTest {
    @Test
    fun cancellationBeforeMainReceivesResourceStillClosesIt() {
        val ui = QueueDispatcher()
        val io = QueueDispatcher()
        val events = mutableListOf<String>()
        val job = CoroutineScope(ui).launch {
            withPdfPreviewResource(io, open = {
                events += "open"
                PdfPreviewResource(Unit) { events += "close" }
            }) { events += "received" }
        }

        ui.runOne()
        io.runOne()
        // IO は完了したが Main は復帰キューを処理していない。
        job.cancel()
        assertEquals(listOf("open"), events)
        ui.runOne()
        io.runOne()
        ui.runOne()

        assertEquals(listOf("open", "close"), events)
        assertTrue(job.isCancelled)
        assertTrue(job.isCompleted)
    }

    @Test
    fun cancellationAfterHandoffReleasesExactlyOnce() {
        val ui = QueueDispatcher()
        val io = QueueDispatcher()
        var closes = 0
        var handedOff = false
        lateinit var resource: PdfPreviewResource<Unit>
        val job = CoroutineScope(ui).launch {
            withPdfPreviewResource(io, open = {
                PdfPreviewResource(Unit) { closes++ }
            }) {
                resource = it
                handedOff = true
                awaitCancellation()
            }
        }

        ui.runOne()
        io.runOne()
        ui.runOne()
        assertTrue(handedOff)
        job.cancel()
        ui.runOne()
        io.runOne()
        ui.runOne()
        resource.close()

        assertEquals(1, closes)
        try {
            resource.access { fail("Released renderer must not be used") }
            fail("Expected a closed resource error")
        } catch (_: IllegalStateException) {
            // 解放後の描画を拒否する。
        }
    }

    @Test
    fun renderingAndCloseAreSerialized() {
        val rendering = CountDownLatch(1)
        val finishRendering = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val released = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val resource = PdfPreviewResource(Unit) { released.countDown() }
        try {
            val render = executor.submit {
                resource.access {
                    rendering.countDown()
                    assertTrue(finishRendering.await(3, TimeUnit.SECONDS))
                }
            }
            assertTrue(rendering.await(2, TimeUnit.SECONDS))
            val close = executor.submit {
                closing.countDown()
                resource.close()
            }
            assertTrue(closing.await(2, TimeUnit.SECONDS))
            assertFalse(released.await(100, TimeUnit.MILLISECONDS))
            finishRendering.countDown()
            render.get(2, TimeUnit.SECONDS)
            close.get(2, TimeUnit.SECONDS)
            assertEquals(0L, released.count)
        } finally {
            finishRendering.countDown()
            executor.shutdownNow()
        }
    }

    private class QueueDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runOne() = tasks.removeFirst().run()
    }
}
