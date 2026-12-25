# Vendored Termux terminal emulator

This module is the `terminal-emulator` library from
[termux/termux-app](https://github.com/termux/termux-app), vendored so BSSH can
render PTY output on Android without the Termux app or a local PTY.

- Upstream pin: `v0.118.3`
  (`5b657c6adf4304e5198951ce815fe0205dcac29c`).
- Source: `terminal-emulator/src/main/java/com/termux/terminal/` at that tag.
- Files are copied verbatim, with no local edits.
- `JNI.java` and `TerminalSession.java` are deliberately excluded. BSSH
  replaces the local PTY with the socket-backed shim in card
  `termux-view-vendor`, so this module needs no `System.loadLibrary`, no
  `createSubprocess` and no NDK build.

License: `terminal-emulator` is Apache-2.0 under termux-app's GPLv3 exception;
the upstream LICENSE and NOTICE files remain authoritative. Keep this notice
with any further vendoring.
