package org.viosonlee.piweb.ui

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TerminalDirectInputViewTest {
    @Test fun delegatesImeCommitOnceAndDoesNotSendOnClosingReplacedInputConnection() {
        val view = TerminalDirectInputView(RuntimeEnvironment.getApplication())
        val sent = mutableListOf<String>()
        view.sendBytes = { sent.add(it) }
        val first = checkNotNull(view.onCreateInputConnection(EditorInfo()))
        assertTrue(first.setComposingText("nihon", 1))
        assertTrue(sent.isEmpty())
        assertTrue(first.commitText("日本", 1))
        assertTrue(first.finishComposingText())
        assertEquals(listOf("日本"), sent)
        assertTrue(first.setComposingText("stale", 1))
        val replacement = checkNotNull(view.onCreateInputConnection(EditorInfo()))
        first.closeConnection()
        assertFalse(first.commitText("late", 1))
        assertTrue(replacement.setComposingText("かな", 1))
        assertTrue(replacement.finishComposingText())
        assertTrue(replacement.finishComposingText())
        assertEquals(listOf("日本", "かな"), sent)
    }

    @Test fun oneKeyHandlerMapsVirtualAndPhysicalKeyDownWithoutSendingOnRelease() {
        val view = TerminalDirectInputView(RuntimeEnvironment.getApplication())
        val sent = mutableListOf<String>()
        view.sendBytes = { sent.add(it) }
        view.cursorApplication = { true }
        val input = checkNotNull(view.onCreateInputConnection(EditorInfo()))
        assertTrue(input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
        assertTrue(input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)))
        assertTrue(view.onKeyDown(KeyEvent.KEYCODE_DPAD_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP)))
        assertTrue(view.onKeyUp(KeyEvent.KEYCODE_DPAD_UP, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP)))
        assertEquals(listOf("\r", "\u001bOA"), sent)
    }
}
