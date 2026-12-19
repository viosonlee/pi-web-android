package org.viosonlee.piweb.api

import org.junit.Assert.assertEquals
import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test fun resizeAfterReadyCoalescesAndDeduplicatesBothAxesPerConnection() {
        val socket = RecordingSocket()
        val first = terminal(TerminalGeometry(80, 40)).also { it.bind(socket) }
        first.sendResize(80, 32)
        first.sendResize(80, 20)
        assertEquals(emptyList<TerminalGeometry>(), socket.resizes())

        first.handleMessage("""{"kind":"ready"}""")
        first.sendResize(80, 20)
        first.sendResize(80, 22)
        first.sendResize(90, 22)
        first.handleMessage("""{"kind":"ready"}""")
        assertEquals(listOf(TerminalGeometry(80, 20), TerminalGeometry(80, 22), TerminalGeometry(90, 22)), socket.resizes())
        first.close()
        first.sendResize(90, 9)
        assertEquals(3, socket.resizes().size)

        val secondSocket = RecordingSocket()
        val second = terminal(TerminalGeometry(80, 40)).also { it.bind(secondSocket) }
        second.sendResize(90, 22)
        second.handleMessage("""{"kind":"ready"}""")
        assertEquals(listOf(TerminalGeometry(90, 22)), secondSocket.resizes())
    }

    @Test fun returningToOpenSizeBeforeReadyNeedsNoResize() {
        val socket = RecordingSocket()
        val connection = terminal(TerminalGeometry(80, 30)).also { it.bind(socket) }
        connection.sendResize(70, 22)
        connection.sendResize(80, 30)
        connection.handleMessage("""{"kind":"ready"}""")
        assertEquals(emptyList<TerminalGeometry>(), socket.resizes())
    }

    @Test fun terminalGeometryAccountsForPixelPaddingAndIndependentHeight() {
        assertEquals(TerminalGeometry(80, 30), TerminalGeometry.measure(648, 488, 4, 8f, 16f))
        assertEquals(TerminalGeometry(80, 20), TerminalGeometry.measure(648, 328, 4, 8f, 16f))
        assertEquals(TerminalGeometry(80, 20), TerminalGeometry.measure(655, 343, 4, 8f, 16f))
        assertEquals(TerminalGeometry(39, 12), TerminalGeometry.measure(479, 298, 5, 12f, 24f))
        assertNull(TerminalGeometry.measure(648, 8, 4, 8f, 16f))
        assertNull(TerminalGeometry.measure(648, 488, 4, Float.NaN, 16f))
    }

    @Test fun typedOutputPreservesReplayMarkersAndRejectsMalformedFrames() {
        val frames = mutableListOf<TerminalOutputFrame>()
        val legacy = mutableListOf<String>()
        val connection = TerminalConnection(
            onOutput = { legacy += it }, onExit = {}, onError = {}, onClosed = {},
            onOutputFrame = { frames += it },
        )
        connection.handleMessage("""{"kind":"ready"}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"\u001b[","replay":true,"replayComplete":false}}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"2;4H","replay":true,"replayComplete":false}}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"","replay":true,"replayComplete":true}}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"live","replay":false}}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"legacy"}}""")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"invalid","replay":true}}""")
        connection.handleClosed("closed")
        connection.handleMessage("""{"kind":"data","data":{"type":"output","data":"late"}}""")
        assertEquals(listOf(
            TerminalOutputFrame.Replay("\u001b[", false),
            TerminalOutputFrame.Replay("2;4H", false),
            TerminalOutputFrame.Replay("", true),
            TerminalOutputFrame.Live("live"),
            TerminalOutputFrame.Live("legacy"),
        ), frames)
        assertEquals(emptyList<String>(), legacy)
    }

    private fun terminal(size: TerminalGeometry) = TerminalConnection(
        onOutput = {}, onExit = {}, onError = {}, onClosed = {}, initialGeometry = size,
    )

    private class RecordingSocket : WebSocket {
        private val texts = mutableListOf<String>()
        fun resizes() = texts.map { json ->
            val frame = JSONObject(json)
            assertEquals("data", frame.getString("kind"))
            assertEquals(1, frame.getInt("version"))
            val payload = frame.getJSONObject("data")
            assertEquals("resize", payload.getString("type"))
            TerminalGeometry(payload.getInt("cols"), payload.getInt("rows"))
        }
        override fun request() = Request.Builder().url("https://localhost/").build()
        override fun queueSize() = 0L
        override fun send(text: String): Boolean = texts.add(text)
        override fun send(bytes: ByteString) = false
        override fun close(code: Int, reason: String?) = true
        override fun cancel() = Unit
    }
}
