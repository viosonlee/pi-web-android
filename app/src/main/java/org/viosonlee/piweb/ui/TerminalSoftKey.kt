package org.viosonlee.piweb.ui

/**
 * PI WEB v1.202612.4 の terminalKeys.ts と同じ表示順・送信値。
 * この一覧はタッチ操作専用。物理キーボードの修飾キーやテンキーとは別に扱う。
 */
internal enum class TerminalSoftKey(
    val id: String,
    val label: String,
    val description: String,
    private val normal: String,
    private val application: String = normal,
) {
    ESCAPE("escape", "Esc", "退出键", "\u001b"),
    TAB("tab", "Tab", "制表键", "\t"),
    CTRL_C("ctrl-c", "Ctrl+C", "Ctrl+C", "\u0003"),
    CTRL_D("ctrl-d", "Ctrl+D", "Ctrl+D", "\u0004"),
    CTRL_Z("ctrl-z", "Ctrl+Z", "Ctrl+Z", "\u001a"),
    CTRL_L("ctrl-l", "Ctrl+L", "Ctrl+L", "\u000c"),
    CTRL_R("ctrl-r", "Ctrl+R", "Ctrl+R", "\u0012"),
    CTRL_U("ctrl-u", "Ctrl+U", "Ctrl+U", "\u0015"),
    CTRL_W("ctrl-w", "Ctrl+W", "Ctrl+W", "\u0017"),
    ARROW_LEFT("arrow-left", "←", "左方向键", "\u001b[D", "\u001bOD"),
    ARROW_UP("arrow-up", "↑", "上方向键", "\u001b[A", "\u001bOA"),
    ARROW_DOWN("arrow-down", "↓", "下方向键", "\u001b[B", "\u001bOB"),
    ARROW_RIGHT("arrow-right", "→", "右方向键", "\u001b[C", "\u001bOC"),
    HOME("home", "Home", "行首键", "\u001b[H", "\u001bOH"),
    END("end", "End", "行尾键", "\u001b[F", "\u001bOF"),
    PAGE_UP("page-up", "PgUp", "上一页键", "\u001b[5~"),
    PAGE_DOWN("page-down", "PgDn", "下一页键", "\u001b[6~"),
    DELETE("delete", "Del", "向前删除键", "\u001b[3~"),
    BACKSPACE("backspace", "⌫", "退格键", "\u007f"),
    META_BACKWARD_WORD("meta-backward-word", "M-B", "Meta+B，向后一个词", "\u001bb"),
    META_FORWARD_WORD("meta-forward-word", "M-F", "Meta+F，向前一个词", "\u001bf"),
    ;

    fun sequence(applicationCursorKeysMode: Boolean = false): String =
        if (applicationCursorKeysMode) application else normal
}
