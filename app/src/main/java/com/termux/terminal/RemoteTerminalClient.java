package com.termux.terminal;

/** Callbacks used by the VT core; deliberately has no subprocess or session dependency. */
public interface RemoteTerminalClient {
    default Integer getTerminalCursorStyle() { return null; }
    default void onTerminalCursorStateChange(boolean visible) {}
    default void logError(String tag, String message) {}
    default void logWarn(String tag, String message) {}
}
