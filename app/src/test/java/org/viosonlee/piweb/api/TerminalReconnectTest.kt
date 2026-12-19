package org.viosonlee.piweb.api

import org.junit.Assert.*
import org.junit.Test

class TerminalReconnectTest {
    @Test fun capsDelaysAndStartsOverAfterAReadyConnection() {
        val backoff = TerminalReconnectBackoff()
        assertEquals(listOf(250L, 500L, 1000L, 2000L, 5000L, 5000L, 5000L),
            List(7) { backoff.nextDelayMillis() })
        backoff.reset()
        assertEquals(250L, backoff.nextDelayMillis())
    }

    @Test fun preservesTransportCloseStatusAndDropsLateFrames() {
        val closeEvents = mutableListOf<WebSocketClosure>()
        val messages = mutableListOf<String>()
        val conn = TerminalConnection(
            onOutput = messages::add, onExit = { }, onError = { }, onClosed = { }, onCloseDetails = closeEvents::add,
        )
        val closure = WebSocketClosure("fixture", code = 1000)
        conn.handleClosed(closure)
        conn.handleMessage("""{"kind":"data","data":{"type":"output","data":"late"}}""")
        conn.handleClosed(WebSocketClosure("ignored", httpStatus = 401))
        assertEquals(listOf(closure), closeEvents)
        assertTrue(messages.isEmpty())
        assertTrue(closure.wasClean)
        assertFalse(WebSocketClosure("fixture", code = 1011).wasClean)
        assertTrue(WebSocketClosure("fixture", httpStatus = 403).requiresAuthentication)
    }
}
