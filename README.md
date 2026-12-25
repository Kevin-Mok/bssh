# BSSH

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

Phase 1 is the Blood PTY backend. Verified cards are in the tracked plan.

| Card | State |
| --- | --- |
| `project-scaffold` | done |
| `shell-config` | done |
| `pty-session` | done |
| `session-registry` | done |
| `wire-protocol` | done |
| `daemon` | in progress |
| `cli-client` | next |
| `shell-compat-verify` | pending |
| `readme` | pending |

Later phases: the Android terminal and Gboard checks, Tailscale access with
pairing and a PIN, the Kitty sidebar with live titles, Mosh-style roaming,
then interface polish and an APK.

## Install And Build

Requirements: Linux x86-64, [Blood 0.0.22](https://github.com/anomalyco/blood)
at `~/.blood/bin`, Clang 19, and Git. Cross-compiled targets and other
platforms are unverified.

```bash
git clone https://github.com/Kevin-Mok/bssh.git && cd bssh
export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"
blood build bssh.main -o build/bsshd
./build/bsshd --version
```

`--version` prints `bsshd 0.1.0`. The daemon's `--config` and `--listen`
flags arrive with the `daemon` card; there are no other flags today.

## Day-To-Day Use

Work happens one card at a time, each gated by its own tests:

```bash
scripts/check wire.blood 8
scripts/check registry.blood 6
```

`scripts/check FILE MIN_TESTS` type-checks the package, lints that file and
runs its sibling `_tests.blood`, and exits 0 only when at least `MIN_TESTS`
pass. It documents its own usage with `scripts/check --help`.

The PC client, `bssh new / list / attach / expect / send / resize / signal /
close / shutdown`, lands with the `cli-client` card; this section is updated
when it does.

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
