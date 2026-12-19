package org.viosonlee.piweb.ui

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import com.termux.terminal.KeyHandler

/** Small focus target for platform IMEs; does not mirror remote terminal text into the editor. */
internal class TerminalDirectInputView(context: Context) : TextView(context) {
    var sendBytes: (String) -> Boolean = { false }
    var cursorApplication: () -> Boolean = { false }
    var keypadApplication: () -> Boolean = { false }
    private var input: DirectConnection? = null
    private var dead = 0
    private val consumedDown = mutableSetOf<Int>()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        typeface = Typeface.MONOSPACE
        textSize = 14f
        val padding = (10 * resources.displayMetrics.density).toInt()
        setPadding(padding, padding, padding, padding)
        text = IDLE
        setOnClickListener {
            requestFocus()
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onCheckIsTextEditor(): Boolean = isEnabled

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!isEnabled) return null
        abandonInput()
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        return DirectConnection(this).also { input = it }
    }

    fun abandonInput() {
        input?.discard()
        input = null
        dead = 0
        consumedDown.clear()
        text = IDLE
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!focused) abandonInput()
    }

    override fun onDetachedFromWindow() {
        abandonInput()
        super.onDetachedFromWindow()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = forwardKey(event) || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = forwardKey(event) || super.onKeyUp(keyCode, event)
    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean =
        forwardKey(event) || super.onKeyMultiple(keyCode, repeatCount, event)

    private fun forwardKey(event: KeyEvent): Boolean {
        if (!isEnabled || event.isSystem) return false
        if (event.action == KeyEvent.ACTION_UP) return consumedDown.remove(event.keyCode)
        if (event.action == KeyEvent.ACTION_MULTIPLE) {
            val text = event.characters ?: return false
            sendBytes(normalizeTerminalInput(text))
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false

        if (input?.hasComposition == true) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
                    input?.deleteLocally(event.keyCode == KeyEvent.KEYCODE_DEL)
                    consumedDown.add(event.keyCode)
                    return true
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    input?.performEditorAction(EditorInfo.IME_ACTION_DONE)
                    consumedDown.add(event.keyCode)
                    return true
                }
            }
        }
        val alt = event.isAltPressed && event.metaState and KeyEvent.META_ALT_RIGHT_ON == 0
        val control = event.isCtrlPressed
        var mods = 0
        if (alt) mods = mods or KeyHandler.KEYMOD_ALT
        if (control) mods = mods or KeyHandler.KEYMOD_CTRL
        if (event.isShiftPressed) mods = mods or KeyHandler.KEYMOD_SHIFT
        if (event.isNumLockOn) mods = mods or KeyHandler.KEYMOD_NUM_LOCK
        val mapped = KeyHandler.getCode(event.keyCode, mods, cursorApplication(), keypadApplication())
        if (mapped != null) {
            consumedDown.add(event.keyCode)
            sendBytes(mapped)
            return true
        }
        val removed = KeyEvent.META_CTRL_MASK or if (alt) KeyEvent.META_ALT_MASK else 0
        var cp = event.getUnicodeChar(event.metaState and removed.inv())
        if (cp == 0) return false
        consumedDown.add(event.keyCode)
        if (cp and KeyCharacterMap.COMBINING_ACCENT != 0) {
            dead = cp and KeyCharacterMap.COMBINING_ACCENT_MASK
            return true
        }
        val accent = dead
        dead = 0
        if (accent != 0) {
            val combined = KeyCharacterMap.getDeadChar(accent, cp)
            if (combined != 0) cp = combined
        }
        val printable = terminalPrintableKey(cp, control, alt)
        if (printable != null) sendBytes(printable)
        return true
    }

    private inner class DirectConnection(view: TerminalDirectInputView) : BaseInputConnection(view, true) {
        private val buffer = TerminalImeBuffer { packet -> input === this && isEnabled && sendBytes(packet) }
        private val contents = SpannableStringBuilder()
        private var valid = true
        val hasComposition: Boolean get() = valid && buffer.pending.isNotEmpty()
        override fun getEditable(): Editable = contents

        fun discard() {
            valid = false
            buffer.cancel()
            contents.clear()
        }

        private inline fun update(apply: () -> Boolean): Boolean {
            if (!valid || input !== this || !isEnabled) return false
            val result = apply()
            contents.replace(0, contents.length, buffer.pending)
            Selection.setSelection(contents, buffer.cursor)
            text = buffer.pending.ifEmpty { IDLE }
            return result
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean =
            update { buffer.compose(text, newCursorPosition) }

        override fun setSelection(start: Int, end: Int): Boolean =
            update { buffer.move(end) }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean =
            update { buffer.commit(text) }

        override fun finishComposingText(): Boolean = update { buffer.finish() }
        override fun performEditorAction(actionCode: Int): Boolean =
            if (actionCode == EditorInfo.IME_ACTION_NONE || actionCode == EditorInfo.IME_ACTION_DONE) update { buffer.finish(enter = true) }
            else false

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
            update { buffer.delete(beforeLength, afterLength, inCodePoints = false) }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
            update { buffer.delete(beforeLength, afterLength, inCodePoints = true) }

        fun deleteLocally(backwards: Boolean) {
            update { buffer.delete(if (backwards) 1 else 0, if (backwards) 0 else 1, inCodePoints = true) }
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean =
            valid && input === this && forwardKey(event)

        override fun closeConnection() {
            // BaseInputConnection calls finishComposingText() during close; invalidate first.
            discard()
            if (input === this) {
                input = null
                text = IDLE
            }
            super.closeConnection()
        }
    }

    private companion object { const val IDLE = "轻触直接输入" }
}

internal fun terminalPrintableKey(codePoint: Int, control: Boolean, alt: Boolean): String? {
    if (!Character.isValidCodePoint(codePoint) || codePoint == 0 || codePoint in 0xd800..0xdfff) return null
    val adjusted = when {
        !control -> codePoint
        codePoint in 'a'.code..'z'.code -> codePoint - 'a'.code + 1
        codePoint in '@'.code..'_'.code -> codePoint and 31
        codePoint == ' '.code -> 0
        codePoint == '?'.code -> 127
        else -> return null
    }
    return (if (alt) "\u001b" else "") + String(Character.toChars(adjusted))
}
