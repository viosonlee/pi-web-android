# Native terminal engine: parity investigation

The Android terminal still displays a styled output transcript. It is not yet a VT screen emulator.
The pinned Web client uses [xterm.js 6.0.0 and Fit 0.11.0](https://github.com/jmfederico/pi-web/blob/v1.202612.4/package-lock.json).

## What was verified

A disposable Java 17 prototype used the official Termux terminal-emulator Java sources at
[`v0.118.0` (`6e2689f55295fa444be8ac8592c527c2c5ef3253`)](https://github.com/termux/termux-app/tree/v0.118.0/terminal-emulator).
It compiled the Java VT core with SDK 35 stubs, used a compile-only session placeholder, and then ran without the Android jar, JNI, or a shell.
The same three fixtures were run against the official xterm headless 6.0.0 package:

| Fixture | Termux JVM prototype | xterm Headless |
|---|---|---|
| Cursor-addressed overwrite and erase; escape split across writes | Pass | Pass |
| DEC 1049 alternate screen does not share normal scrollback; normal content and cursor restored on exit | Pass | Pass |
| UTF-8 fed one byte at a time; CJK double-width cells | Pass | Pass |

This validates an engine candidate, not Android rendering or full equivalence. The existing Android test branch does not vendor these sources.
The [Termux maintainer's licensing note](https://github.com/termux/termux-app/discussions/4642) distinguishes the Apache-2.0 terminal libraries from the GPLv3-only app. Before vendoring, check the exact files and attribution at the pin; do not inherit the app, shared code, native subprocess session, or a third-party prebuilt artifact.

## Remaining work

- Feed the isolated emulator from the existing authenticated remote channel, without a local PTY. Preserve replay flags; reset before replay and never write renderer-generated responses back during replay.
- Render rows, cursor, colors and scrollback as Android UI. Validate width, combining symbols, accessibility, selection, wrapping and copy against upstream fixtures.
- Keep clipboard and external navigation explicit user actions. Do not honor remote OSC clipboard read/write requests automatically.
- Exercise real Android IME, rotation, font scale, and long sessions on a disposable emulator before assigning any phone-only acceptance checks. See [terminal parity gates](../TESTING.md#terminal-parity-gates).
