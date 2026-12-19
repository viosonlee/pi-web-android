package org.viosonlee.piweb.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TerminalConnectionTest {
    @Test fun closedConnectionDoesNotPublishQueuedFramesOrDuplicateClose() {
        val events = mutableListOf<String>()
        val connection = TerminalConnection(
            onOutput = { events += "output:$it" },
            onExit = { events += "exit:$it" },
            onError = { events += "error:$it" },
            onClosed = { events += "close:$it" },
            onReady = { events += "ready" },
        )
        connection.handleMessage("""{"kind":"ready"}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"first"}}""")
        connection.handleClosed("gone")
        connection.handleMessage("""{"kind":"ready"}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"late"}}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"exit","exitCode":1}}""")
        connection.handleClosed("again")
        assertFalse(connection.isReady)
        assertFalse(connection.sendInput("late"))
        assertEquals(listOf("ready", "output:first", "close:gone"), events)
    }
}
