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
| Tailscale (planned, phase 3) | The only network the phone may use | WireGuard supplies the encryption, so BSSH never trusts pre-alpha cryptography |
| Kotlin and the Termux terminal view (planned, phase 2) | The Android client | Apache-2.0 emulator view, built from source, so the session layer can talk to the daemon |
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
Phase 1 serves the PC side only, on loopback.

## Status

Phase 1, the Blood PTY backend, is complete: a daemon owns pseudoterminals,
a PC client drives it, and Fish and Bash both pass the compatibility check.
Every card below has its commit, done-check and evidence in `plans/bssh.md`.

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

The Fish and Bash evidence is in [docs/shell-compat.md](docs/shell-compat.md).

Later phases: the Android terminal and Gboard checks, Tailscale access with
pairing and a PIN, the Kitty sidebar with live titles, Mosh-style roaming,
then interface polish and an APK.

## Install And Build

Requirements: Linux x86-64, [Blood 0.0.22](https://github.com/anomalyco/blood)
at `~/.blood/bin`, Clang 19, Git, and Fish or Bash for a session.
Cross-compiled targets and other platforms are unverified.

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
`id`; the response repeats it.

```json
{"id":1,"type":"session.new","program":"/usr/bin/fish","args":[],"cwd":"","env":{},"rows":24,"cols":80}
{"id":1,"ok":true,"session":"s1","pid":4242}
{"id":2,"type":"session.input","session":"s1","client":"c1","seq":1,"data":"bHMK"}
{"id":2,"ok":true,"applied":1}
{"type":"output","session":"s1","seq":4,"data":"Li4u"}
{"type":"exited","session":"s1","code":0,"signal":null}
```

## Security

Phase 1 listens on loopback only: do not expose it to a network. Device
pairing, a PIN and the device credential arrive in phase 3, together with the
Tailscale-only bind. BSSH does not use Blood's TLS or cryptography. The
existing public SSH and Mosh access is untouched.

## Roadmap And Plan

`plans/bssh.md` is the decision record: architecture, settled choices,
worker cards, verification table and evidence per card. It is updated in the
same commit as each card it describes.

## License

Not chosen yet.
