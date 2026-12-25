# Gboard input check

The Android client must let Gboard compose text locally, commit each word to
the terminal once, and keep terminal shortcuts such as Ctrl-C. This page is the
repeatable on-device check for that requirement: build and install the app,
map the daemon port, launch it, swipe-type a word, accept a suggestion, correct
a committed word, fire Ctrl-C from Gboard, and confirm each committed text
reaches the shell exactly once.

No Pixel 9 was attached when this page was written (`adb devices` listed none),
so every device step below is marked **ask user**, and the observed column
records that the step is waiting for the phone.

## What it proves

| Check | Expected result |
| --- | --- |
| Swipe typing | The word commits once when Gboard commits it, not while it is still composing. |
| Suggested or autocorrected word | The replacement arrives once; the preview text never reaches the shell. |
| Correction after commit | Backspacing and retyping sends only the new bytes, and the shell line matches the screen. |
| Gboard Ctrl-C | The foreground command is interrupted, and no stray `c` or control text reaches the shell. |
| Whole run | No committed word appears twice in the terminal. |

## Before you start

- Pixel 9 with Gboard as the keyboard, attached over adb and authorised:
  `adb devices` lists exactly one device in state `device`.
- `adb` from the Android SDK on `PATH` (this PC: `~/Android/Sdk/platform-tools/adb`).
- The repository on the PC and a shell there, for the daemon and the helper.
- The terminal area is the only text field the check touches; avoid other apps
  so committed text cannot be confused.

## The helper

`scripts/check-android` runs one device or build step per call and exits 0 on
success, 1 when a command fails, and 2 on a usage error or when zero or more
than one device is attached.

```bash
scripts/check-android --help
```

| Flag | Runs |
| --- | --- |
| `--build` | `./gradlew -p android :app:assembleDebug` |
| `--install` | Installs the debug APK on the one attached device. |
| `--reverse` | `adb reverse tcp:2718 tcp:2718`, so the phone's `127.0.0.1:2718` reaches the PC. |
| `--launch` | Starts `com.kevinmok.bssh/.MainActivity`. |
| `--capture` | Writes `assets/bssh-android-terminal.png` with `adb exec-out screencap -p`. |
| `--plain` | ASCII output instead of emoji (also `CLI_PLAIN=1`). |

## Manual steps

Each `ask user` step needs the Pixel 9 in hand. Run them in order.

| # | Step | Expected | Observed |
| --- | --- | --- | --- |
| 1 | On the PC, start a daemon with a Fish session ready: `build/bssh daemon`, then `build/bssh new` (ask user to keep it running). | The daemon listens on `127.0.0.1:2718` and prints a session id such as `s1`. | ask user — no PC-side blocker; the daemon runs headless, the phone step is the gate. |
| 2 | `scripts/check-android --build`, then `--install`, `--reverse`, `--launch` (ask user). | APK builds and installs, the reverse maps 2718, and the app opens showing the header and the terminal. | ask user — awaiting the Pixel 9. |
| 3 | Tap the terminal area so Gboard opens (ask user). | Gboard appears and the terminal keeps the cursor on the shell line. | ask user — awaiting the Pixel 9. |
| 4 | Swipe-type the word `hello` (ask user). | `hello` appears once on the shell line; nothing arrives while the word is still composing. | ask user — awaiting the Pixel 9. |
| 5 | Type `termianl` and accept the suggestion `terminal` (ask user). | The committed line reads `terminal` once; the misspelled preview is never sent. | ask user — awaiting the Pixel 9. |
| 6 | Commit `helo`, then correct it with backspace and retype `lo` (ask user). | The shell line ends `hello`; only the final bytes reach the shell, with no duplicated or leftover preview text. | ask user — awaiting the Pixel 9. |
| 7 | Start `sleep 30`, then press Gboard's Ctrl key, then `c` (ask user). If your layout has no Ctrl key, record that in the observed column. | The shell returns at once with an interrupt prompt; no literal `c`, `^C` text or extra character is committed. | ask user — awaiting the Pixel 9; Ctrl availability in Gboard is unverified. |
| 8 | Read the terminal after all steps and compare with what you typed (ask user). | Every committed word appears exactly once; shortcuts still work after typing. | ask user — awaiting the Pixel 9. |

## Recording the result

Write what actually happened in the Observed column, keeping the step number.
A failed step names the exact committed text and what the shell received. Once
the Pixel 9 run passes, capture the screen with
`scripts/check-android --capture` and attach the image in the README card,
not in this checklist.

## Troubleshooting

- `error: no devices/emulators found` or `found 0`: attach and authorise the
  Pixel 9; the helper refuses to guess a device and exits 2.
- `found 2`: unplug the other device or emulator; the helper never picks one
  of several.
- The app shows `Disconnected`: start the daemon first, then re-run
  `scripts/check-android --reverse` and relaunch the app.
- Text lands twice: note the step and the duplicated text; that is a real bug,
  not a typing error.
