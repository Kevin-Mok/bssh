# BSSH

![Two terminal windows side by side: bssh list reports session s1 with its pid, and an attached Fish session runs in the same pseudoterminal](assets/bssh-list-attach.png)

A Pixel 9 becomes a real terminal for a Linux desktop over mobile data.
Anyone who works in a terminal on a desktop but types from a phone should
care: BSSH keeps Fish or Bash sessions alive on the PC when the phone loses
its connection, reattaches the phone to the same running process, and will
list existing Kitty windows beside new shells in one minimal black
interface. What makes it worth reviewing is the boundary: a small Blood
daemon owns the pseudoterminals, so a future shell written in Blood can
replace Fish without rebuilding the Android client.

## Tech Stack And Why Chosen

| Layer | What it is here | Why chosen |
| --- | --- | --- |
| [Blood](https://github.com/anomalyco/blood) 0.0.22 | The PC daemon and its tests (`.blood` files) | Native code with structured concurrency and a first-party PTY package; pinned by toolchain because Blood is pre-alpha |
| Blood `pty` package | PTY spawn, resize, signals and exit status | One interface for every shell, so Fish, Bash and a future Blood shell share the same transport |
| JSON lines | The wire format in `wire.blood` | Readable over `nc`, trivial to test line by line, and the same frames serve the PC client and the Android app |
| Clang 19 through `scripts/cc` | The C compiler Blood drives for its C sources | Finds a working Clang without changing the machine's environment |
| `scripts/check` | Type-check, lint, then run one file's tests | One deterministic RED-then-GREEN gate per build card |
| Tailscale | The only network the phone may use: the daemon binds only to loopback or a Tailscale address | WireGuard supplies the encryption, so BSSH never trusts pre-alpha cryptography |
| Kotlin and the Termux terminal view | The Android client in `android/` | Apache-2.0 emulator view, built from source, so the session layer can talk to the daemon |
| i3 and Kitty (planned, phase 4) | Existing desktop windows in the sidebar | Kitty remote control exposes window titles and input; its output is polled, not streamed |

## How It Works

```text
Pixel 9 (Kotlin) ── Tailscale ──▶ bsshd (Blood) ──▶ PTY ──▶ fish or bash
                                    ├─ registry: sessions outlive every client
                                    └─ wire.blood: JSON lines, per-client input seq
```

The daemon owns every session. A client connection only borrows one, so a
dropped connection never ends a shell. Input frames carry a client id and a
sequence number, which lets a reconnect skip input the daemon already ran.
The PC client and the Android app both reach the daemon on loopback; the app
can instead target the PC's Tailscale address, and every remote request then
has to carry a paired device token.

## Status

Phase 1, the Blood PTY backend, is complete: a daemon owns pseudoterminals,
a PC client drives it, and Fish and Bash both pass the compatibility check.
Phase 2 adds the Android client, which builds on this machine and renders a
live daemon session on the cached emulator.
Phase 3 lets the paired Pixel 9 reach the daemon over Tailscale: the daemon
binds only to loopback or a Tailscale address, and every remote request has to
carry a paired device token. The PIN is stored on the PC but not enforced yet.
Phase 1 and 2 cards record their commit, done-check and evidence in
`plans/bssh.md`; phase 3 cards do the same in `plans/bssh-phase3.md`.

| Card | State |
| --- | --- |
| `project-scaffold` | done |
| `shell-config` | done |
| `pty-session` | done |
| `session-registry` | done |
| `wire-protocol` | done |
| `daemon` | done |
| `cli-client` | done |
| `shell-compat-verify` | done |
| `readme` | done |
| `android-scaffold` | done |
| `daemon-client` | done |
| `termux-emulator-vendor` | done |
| `termux-view-vendor` | done |
| `terminal-activity` | done |
| `gboard-check` | checklist written; Pixel 9 run pending |
| `readme-android` | done |
| `pin-setup` | done; stores the PIN, nothing checks it yet |
| `wire-auth` | done |
| `device-store` | done |
| `pair-cli` | done |
| `daemon-auth` | done |
| `android-token` | done |
| `android-connect` | done |
| `readme-auth` | done |

The Fish and Bash evidence is in [docs/shell-compat.md](docs/shell-compat.md).

Later work: the Gboard checks on the real Pixel 9, a PIN prompt on the PC and
in the app, the Kitty sidebar with live titles, Mosh-style roaming, then
interface polish and an APK.

## Install And Build

Requirements: Linux x86-64, [Blood 0.0.22](https://github.com/anomalyco/blood)
at `~/.blood/bin`, Clang 19, Git, and Fish or Bash for a session. The
Android client also needs JDK 17 and the Android SDK with platform 36 and
build-tools 35 or later. Cross-compiled targets and other platforms are
unverified.

```bash
git clone https://github.com/Kevin-Mok/bssh.git && cd bssh
export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"
blood build bssh.main -o build/bssh
cp build/bssh build/bsshd
./build/bssh --version
./build/bsshd --version
```

Both versions print `0.1.0`, and the same binary serves both roles: invoked
as `bsshd` (or with a leading `daemon` argument) it runs the server, otherwise
it is the PC client.

## The PC Client

`build/bssh` controls the daemon. Global flags come before the subcommand:

| Global flag | Meaning |
| --- | --- |
| `--server ADDR:PORT` | Daemon address. Defaults to `$BSSH_SERVER`, else `127.0.0.1:2718`. |
| `--version` | Prints `bssh 0.1.0` and exits 0. |

Then exactly one command:

| Command | What it does | Prints on success |
| --- | --- | --- |
| `daemon [--config PATH] [--listen ADDR:PORT]` | Runs the server in the foreground. `--config` defaults to `$BSSH_CONFIG`, else `~/.config/bssh/config.toml`; `--listen` overrides the config value. | log lines on stderr |
| `pair --name NAME [--config PATH]` | Pairs a device without a running daemon: writes `NAME.token` under `devices/` beside the config and appends its line to `devices.toml`. `--config` defaults the same way as `daemon`. | the token file path |
| `new [--shell PROGRAM] [--arg ARG]... [--cwd DIR] [--rows R] [--cols C] [--env K=V]...` | Starts a session. A repeated `--arg` builds the argv; omitted flags fall back to the config shell and defaults. | the session id |
| `list` | Lists every session, live or exited. | one tab-separated row: id, `pid=`, `alive` or `exited`, program, cwd, `ROWSxCOLS` |
| `pid ID` | Prints the pid of session `ID`. | the pid |
| `attach ID [--since N]` | Puts the terminal in raw mode and attaches. Ctrl-\ detaches and leaves the session running; `--since` skips output chunks up to `N`. A lost connection retries every second from the last received chunk. | the session's output |
| `expect ID TEXT [--since N] [--timeout SECS]` | Attaches without raw mode and succeeds when `TEXT` appears after `--since` (default 0). The timeout defaults to 10 seconds. | `seq=<last output seq>` |
| `send ID TEXT [--newline]` | Writes `TEXT` to the session; `--newline` appends `\r`. | `applied=<seq>` |
| `resize ID ROWS COLS` | Resizes the pseudoterminal. | nothing |
| `signal ID INT\|TERM\|HUP\|QUIT\|KILL` | Sends that signal to the session. | nothing |
| `close ID [--kill]` | Closes the session: hang up by default, kill with `--kill`. | nothing |
| `shutdown` | Hangs up every session and stops the daemon. | nothing |

Exit codes are 0 for success, 1 for a failure (with the daemon's error on
stderr) and 2 for a usage error. `bssh --help`, like any unrecognised command
line, prints the one-line usage and exits 2; there is no per-subcommand help.
On an `expect` timeout the client exits 1 and prints the last 500 decoded
characters to stderr.

Sessions belong to the daemon, not to the connection that created them. The
image below is one session listed and driven from a fresh connection on the
left while it stays attached on the right; after a Ctrl-\ detach and a new
attach, the same process and directory remain.

![The same session after a detach and a fresh attach: bssh list and bssh pid report pid 459559, and the reattached Fish prompt reports the same pid and /tmp/bssh-demo](assets/bssh-reattach-same-pid.png)

## The Android Client

`android/` holds the Kotlin app. It draws the daemon's output in a vendored
Termux terminal view and sends keystrokes back over the same JSON line
protocol, so the phone drives the same sessions as the PC client.

![The BSSH app on an Android emulator: the header reads BSSH, session s4 pid=974325, with a DISCONNECT button; the terminal shows the bssh-demo$ prompt, the command printf "BSSH: real daemon, real PTY\n"; ls /tmp/bssh-demo, its output, and the files notes.md and welcome.txt](assets/bssh-android-terminal.png)

Phase 2 reaches the daemon over loopback: `adb reverse tcp:2718 tcp:2718`
maps the phone's `127.0.0.1:2718` to the PC. For the Tailscale route, build
with `-Pbssh.host` set to the PC's address and copy the paired token to
`files/device.token`; [Pair A Phone](#pair-a-phone) lists the commands. Build
it with JDK 17 and the Android SDK (`compileSdk 36`); the app targets
`minSdk 26`. The screenshot
was captured headless on the cached `Medium_Phone_API_36.1` emulator with a
Bash session whose prompt is `bssh-demo$ `, so no user or host name appears.

```bash
scripts/check-android --build      # android/gradlew -p android :app:assembleDebug
build/bssh daemon &                # the daemon the phone will reach
scripts/check-android --install    # install the debug APK
scripts/check-android --reverse    # adb reverse tcp:2718 tcp:2718
scripts/check-android --launch     # start com.kevinmok.bssh/.MainActivity
scripts/check-android --capture    # screencap to assets/bssh-android-terminal.png
```

`scripts/check-android` takes one action per run and needs exactly one
attached device; `--plain` switches to ASCII output. Gboard behaviour is
checked by hand on the Pixel 9 with
[docs/gboard-check.md](docs/gboard-check.md): swipe a word, accept a
suggestion, correct a committed word and use Ctrl-C. Those device steps are
still pending.

## Pair A Phone

Pairing writes a token file on the PC and one line in `devices.toml`, both
beside the config. The phone sends that token with every request, and the
daemon binds only to a loopback or Tailscale address.

> These steps have not been run on a real Pixel 9 yet. `tailscale ip -4`
> keeps the address out of this repository, so nothing here needs editing.

```bash
build/bssh pair --name pixel9
build/bssh daemon --listen "$(tailscale ip -4):2718"
(cd android && ./gradlew -Pbssh.host="$(tailscale ip -4)" :app:assembleDebug)
scripts/check-android --install
adb shell "run-as com.kevinmok.bssh sh -c 'mkdir -p files && cat > files/device.token'" < ~/.config/bssh/devices/pixel9.token
build/bssh --server "$(tailscale ip -4):2718" list
```

To revoke the phone, delete its line from `~/.config/bssh/devices.toml`; its
next request is refused. A session it already has attached stays attached
until that connection closes.

## Day-To-Day Use

A daemon, a new Fish session and an attach:

```bash
build/bssh daemon &
build/bssh new            # prints the session id, for example s1
build/bssh attach s1      # Ctrl-\ detaches; the shell keeps running
build/bssh list           # the same id, pid and directory appear again
build/bssh shutdown
```

Build work happens one card at a time, each gated by its own tests:

```bash
scripts/check wire.blood 8
scripts/check registry.blood 6
```

`scripts/check FILE MIN_TESTS` type-checks the package, lints that file and
runs its sibling `_tests.blood`, and exits 0 only when at least `MIN_TESTS`
pass. It documents its own usage with `scripts/check --help`.

The whole protocol is exercised end to end by `scripts/verify-shells`, which
starts its own daemon and temporary config, drives real Fish and Bash sessions
and prints six PASS lines. How it works, the expected output and the manual
check are in [docs/shell-compat.md](docs/shell-compat.md).
`scripts/verify-auth` builds the binary, pairs a device into a temporary
config, and prints five PASS lines covering local access, a refused remote
caller, a paired remote caller and a revoked device.

## Configuration

New sessions read `~/.config/bssh/config.toml` on every launch, so a changed
default shell affects only new sessions:

```toml
default_shell = ["/usr/bin/fish"]   # argv: program, then its arguments
listen = "127.0.0.1:2718"           # read once at daemon startup
startup_cwd = ""                    # empty means $HOME
term = "xterm-256color"             # TERM for new sessions

[env]                               # overlay applied to every new session
```

Arrays must stay on one line. Any other TOML feature is rejected with the
line number that failed.

## Protocol

One JSON object per line. Bytes travel as base64. A request always carries
`id`; the response repeats it. A request from another machine also carries
`token`, the 64 lowercase hex characters in that device's `.token` file. The
PC client always omits it, because a caller whose peer address equals the
daemon's own address needs no token.

```json
{"id":1,"type":"session.new","program":"/usr/bin/fish","args":[],"cwd":"","env":{},"rows":24,"cols":80}
{"id":1,"ok":true,"session":"s1","pid":4242}
{"id":2,"type":"session.input","session":"s1","client":"c1","seq":1,"data":"bHMK"}
{"id":2,"ok":true,"applied":1}
{"type":"output","session":"s1","seq":4,"data":"Li4u"}
{"type":"exited","session":"s1","code":0,"signal":null}
```

## Security

The daemon binds only to an IPv4 loopback address or a Tailscale address
(first octet 100, second 64 to 127) and refuses anything else, so it cannot be
opened to the wider network by accident. Every request from another machine
must carry a paired device token, compared in constant time; a caller on this
same PC needs none, because local control and shutdown would otherwise lock
out. Pairing writes `devices.toml` and one 0600 token file per device beside
the config, and Tailscale's WireGuard is the only encryption: BSSH uses no
cryptography of its own.

The limits are worth stating. Nothing checks the stored PIN yet; it is setup
only. Any process on this PC can drive BSSH without a token. Deleting a device
from `devices.toml` refuses that device's next request but does not cut a
stream it already has attached. The existing public SSH and Mosh access is
untouched.

## Roadmap And Plan

`plans/bssh.md` is the decision record: architecture, settled choices,
worker cards, verification table and evidence per card. It is updated in the
same commit as each card it describes.

## License

MIT. See [LICENSE](LICENSE). The vendored Termux terminal libraries keep their
own Apache-2.0 notice in `android/terminal-emulator/README.md`.
