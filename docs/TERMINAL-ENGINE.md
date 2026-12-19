# Native terminal engine: parity investigation

The Android terminal uses a native VT engine and draws the active buffer on an Android Canvas.
This is not full terminal parity: styled copy snapshots, direct keyboard/IME parity, and broader device checks remain.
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

The JVM prototype validated the engine candidate. The Android test branch now vendors only selected Java VT/buffer files and the native Canvas renderer from that pin. It does not include Termux libraries outside those modules, JNI, the Termux app, or any local shell.
The [Termux maintainer's licensing note](https://github.com/termux/termux-app/discussions/4642) distinguishes the Apache-2.0 terminal libraries from the GPLv3-only app. The APK contains the Apache license and source attribution in its assets. TerminalEmulator has one documented callback adaptation for a remote-only client.

## Remaining work

- The frozen text snapshot supports native selection and explicit Copy All/Refresh/Done, and the mobile toolbar exposes the original key set. Continue matching styled copies and full keyboard/IME inputs; verify selection handles/accessibility on a disposable Android environment.
- Keep clipboard and navigation explicit. Android already ignores remote OSC clipboard requests and suppresses renderer replies during replay; retain these boundaries.
- Exercise real Android IME, rotation, font scale, and long sessions on a disposable emulator before assigning any phone-only acceptance checks. See [terminal parity gates](../TESTING.md#terminal-parity-gates).
