# BSSH — Pixel 9 remote terminal

BSSH turns a Pixel 9 into a terminal for a Linux PC over mobile data. This
plan is the implementation record: it holds the scope, the settled decisions,
the worker cards for each build phase, and the evidence collected as each card
passes. Workers run one card at a time in order; the orchestrator verifies
every card, updates this file, and pushes.

## Purpose and observable outcome

Use a Pixel 9 over mobile data to start persistent Fish sessions on the PC,
control existing Kitty windows and reconnect after network changes. Build
the terminal around a Unix pseudoterminal (PTY) so a future shell written
in Blood can replace Fish without rebuilding the Android app.

## Architecture and decisions

| Component | Plan |
| --- | --- |
| Android client | Kotlin with a modified [Termux terminal view](https://github.com/termux/termux-app) |
| PC server | [Blood](https://github.com/anomalyco/blood) manages PTYs and persistent sessions |
| Connection | Tailscale with [Mosh](https://github.com/mobile-shell/mosh)-style roaming and reconnection implemented in Blood |
| Shell | Fish by default, Bash for compatibility tests, a future Blood shell when available |
| Desktop | Kitty remote control for existing windows, identified by their i3 titles |

### Shell compatibility

Configure the executable and arguments on the PC. Launch each new shell
on its own PTY with the session's working directory, environment and terminal
dimensions. Keep the running process when the phone disconnects or the
default shell changes. Different shells can run side by side.

Pass terminal input, output and resize events through the same interface for
every shell. Support ANSI/VT escape sequences, signals and job control.
Leave prompt rendering, command completion and history to the shell.

The Blood shell is a separate project and has not started. Once it supports
an interactive Unix PTY, install it on the PC and change the configured
executable for new sessions. Keep the Android client and transport unchanged.

## Interface and access

- Use a minimal black theme inspired by ChatGPT desktop and GitHub. Group
  new shells and existing Kitty windows in a collapsible sidebar with live titles.
- Support Gboard suggestions, autocorrect and swipe typing. Keep composing
  text local until committed and preserve terminal shortcuts.
- Show six PIN slots and allow submission after four digits. Require the
  device credential as well as the PIN.
- Bind BSSH only to Tailscale. Approve the Pixel 9 from the PC and reject
  other devices, including other members of the same tailnet.
- Allow local and authenticated remote shutdown of BSSH. Keep the existing
  public SSH and Mosh access unchanged. The Pixel restriction applies only to BSSH.

## Assumptions and settled decisions

Facts checked on this PC on 2026-12-24:

- Blood 0.0.22 is installed at `~/.blood/bin/blood`. It is not on PATH in
  non-interactive shells, so every Blood command sets `PATH` and `BLOOD_CC`
  (see Worker rules). `clang-19` is at `/usr/bin/clang-19`.
- `blood test` ends with a summary line such as
  `ok listed=0 picked=1 executed=1 passed=1 failed=0 skipped=0 refused=0`.
  An unchanged test shows `executed=0 cached=1` and still counts as passed.
  Zero matching tests exit with status 2.
- Each file starts with `namespace bssh`. The entry is `entry: "bssh.main"`
  and builds with `blood build bssh.main -o build/bsshd` (confirmed by card
  `project-scaffold`).
- A constant needs an explicit type: `pub const VERSION: str = "0.1.0"`.
  Without the type Blood rejects it with `expected ':', found '='`.
- `pub fn main` that prints is declared
  `needs { std.sys.Stdio } fails { std.sys.IoError }`.
- A package that uses a C-backed service (`pty.PtySys`) needs its own FFI
  grant in `package.blood`: `ffi: .Some { value: Ffi {} }` after the `deps:`
  line (added in `1e99817`).
- Parameter mutability comes before the name: `mut s: Session`, never
  `s: mut Session`.
- `Session` is linear. `spawn` takes `move spec`, and `close_hup` and
  `close_kill` take `move s`, so closing consumes the session. A registry
  cannot hand a session out by value; it forwards calls by id and `remove`
  is the only way to take one out (then close it).
- The client needs no extra package for a raw terminal:
  `std.sys.Tty.raw_mode(fd: std.os.Fd) -> std.sys.TtyMode` restores the
  previous mode, and `std.sys.Tty.winsize(fd)` reads the size.
  `std.sys.Stdio.is_tty(fd)` and `std.os.term_winsize(fd)` also exist.
- The first-party Blood package `pty` compiles one C source file, so Blood
  requires an explicit approval: `blood pkg add pty --allow-ffi`. The plan
  depends on PTYs, so this dependency is accepted. It is the only FFI
  dependency this project allows without a new entry here.
- Verified `pty` signatures (`~/.blood/toolchains/v0.0.22/share/skill/pkg.sig`):
  `pty.Pty.spawn(program: str, args: [str], options: SpawnOptions) -> Pty`,
  `pty.SpawnOptions { cwd: str, env: EnvPolicy, size: WinSize }`,
  `pty.EnvPolicy { Inherit, Overlay(Vec<(str, str)>), Clear(Vec<(str, str)>) }`,
  `pty.WinSize.new(rows: u16, cols: u16)`, and on `Pty`: `read_some`,
  `read_within`, `write_all`, `resize`, `signal`, `try_wait`, `is_eof`,
  `wait_handle`, `process_id`, `close`, `kill_and_close`.
  `pty.Signal { Hangup, Interrupt, Quit, Terminate, Kill }`.
  `pty.ExitStatus { Exited(u32), Signaled(u32), Unknown }`.
- Android SDK is at `/home/kevin/Android/Sdk` (platform android-36,
  build-tools 35.0.0 to 36.1.0, NDK 27.1), JDK 17, Gradle wrapper 8.14.3
  cached. kitty 0.49.2, tailscale 1.106.6, i3, mosh, fish 3.7.0, bash, vim
  and nano are installed. No adb device was attached.

Decisions:

- Blood version is pinned to toolchain 0.0.22. Blood is pre-alpha with no
  compatibility promise, so upgrading the toolchain is a separate decision.
- All Blood code is one package at the repository root (`package.blood`,
  name `bssh`). The Android app will live in `android/`.
- The wire protocol is newline-delimited UTF-8 JSON. Every request carries
  `id`; every response repeats it. The contract is in card `wire-protocol`.
- Phase 1 listens on loopback TCP only (`127.0.0.1:2718`). Until phase 3
  adds pairing, any local process can open shells as the user who runs the
  daemon. Those processes can already run as that user, so this adds no
  privilege, but it does mean phase 1 must not be exposed beyond loopback.
- Transport security (phase 3): BSSH binds only to the Tailscale address and
  relies on Tailscale's WireGuard encryption. BSSH does not use Blood's TLS
  or cryptography, which Blood documents as unaudited and not for production.
- The daemon re-reads the config file on every `session.new`, so a changed
  default shell affects only new sessions. The listen address is read once at
  startup.
- Each build phase's cards are written when that phase starts, after the
  previous phase's evidence exists. Phase 1 cards below are complete.
- Public repository: never commit secrets, tailnet names or addresses,
  device identifiers, or captured terminal output.
- License: MIT, chosen by the owner on 2026-12-25 (`LICENSE`). The vendored
  Termux libraries keep their own Apache-2.0 notice.

### Phase 3 decisions settled on 2026-12-25

- Pairing is a token file, not an in-app pairing screen. `bssh pair --name
  pixel9` writes `~/.config/bssh/devices/pixel9.token` (mode 0600) and a
  `devices.toml` entry; the owner copies that file to the phone's
  app-private storage (`adb push` plus `run-as` on a debug build, documented
  in the README).
- Every wire request carries the device token. The daemon compares it in
  constant time and answers `unauthorized` before any session work.
- A loopback peer counts as authorized, so local control and shutdown keep
  working without a token, while remote callers must present one.
- The daemon binds to the Tailscale IPv4 (`tailscale ip -4`). Tailscale's
  WireGuard carries the encryption; BSSH still uses no Blood TLS.
- The phase 3 cards, the orchestrator loop and the evidence live in
  [`plans/bssh-phase3.md`](bssh-phase3.md). It refines the loopback rule: a
  caller is local when its IP equals the socket's own IP.

## Worker rules (read before any card)

- You are one card. Do only your card. Do not edit `plans/bssh.md` or any
  file outside your card's Files list.
- Run from the repository root. Every Blood command needs this environment:

  ```bash
  export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"
  ```

- Read `~/.blood/toolchains/v0.0.22/share/skill/SKILL.md` before writing
  Blood code. `blood guide`, `blood guide std` and `blood guide list` explain
  syntax. Search `share/skill/std.sig` and `share/skill/pkg.sig` with `rg`
  for exact signatures instead of guessing.
- Write the test first and see it fail (RED). Then implement until it passes
  (GREEN). Put both outputs in your report.
- Run your card's done-check. It must pass before you commit.
- Commit only your owned paths:

  ```bash
  git add <your files> && git commit -m "<your card's commit subject>" -- <your files>
  ```

  Never use `git add -A` or `git commit -a`. Never push. The orchestrator
  pushes.
- No sudo, no system package installs, no publishing. If your card needs
  one, stop and report it.
- This run cannot ask questions. When the card leaves a choice open, take
  the smallest safe option and list it under Deviations in your report.
- If the done-check cannot pass because of a harness file (`scripts/*`),
  you may change that file only in a separate commit, and only when nothing
  else makes the check pass. Report it under Deviations. Never change
  `package.blood` or `plans/bssh.md` that way.
- Your final message is the report: status (PASS or FAIL), files changed,
  commands with exit codes, RED and GREEN output, risks.

## Phase 1 cards: Blood PTY backend

One worker per card, in this order:

- [x] `project-scaffold`
- [x] `shell-config`
- [x] `pty-session`
- [x] `session-registry`
- [x] `wire-protocol`
- [x] `daemon`
- [x] `cli-client`
- [x] `shell-compat-verify`
- [x] `readme`
- [x] `lint-clean`

### Card `project-scaffold`

- **Goal**: `scripts/check main.blood 1` passes, `build/bsshd` builds with the
  `pty` dependency, and `./build/bsshd --version` prints `bsshd 0.1.0`.
- **Files**: create `package.blood`, `main.blood`, `scripts/cc`,
  `scripts/check`. Forbidden: everything else, including `plans/bssh.md` and
  `.gitignore`.
- **Contract**:
  - Package name `bssh`, version `0.1.0`, toolchain `0.0.22`, entry
    `bssh.main`, dependency `pty` with `allow_ffi: true` (run
    `blood pkg add pty --allow-ffi`, then read `package.blood` and the lock
    file it writes; commit both).
  - `scripts/cc` (executable):

    ```sh
    #!/bin/sh
    # C compiler for Blood: Clang 19 or later. Override with BSSH_CLANG=/path/to/clang.
    for c in "${BSSH_CLANG:-}" clang-19 clang-20 clang-21 clang; do
      [ -n "$c" ] && command -v "$c" >/dev/null 2>&1 && { exec "$c" "$@"; }
    done
    echo "scripts/cc: no Clang found. Run: sudo apt install clang-19 lld-19" >&2
    exit 127
    ```

  - `scripts/check` (executable) is the done-check runner for every later
    card. It type-checks the package, lints one file, runs that file's tests,
    and exits 0 only when at least MIN_TESTS passed:

    ```bash
    #!/usr/bin/env bash
    # Done-check for one source file: type-check, lint, then run its tests.
    set -uo pipefail
    usage() { echo "usage: scripts/check FILE.blood MIN_TESTS   (runs FILE_tests.blood; exit 0 only on PASS)"; }
    case "${1:-}" in -h|--help) usage; exit 0 ;; esac
    [ $# -eq 2 ] && [[ $2 =~ ^[0-9]+$ ]] || { usage >&2; exit 2; }
    cd "$(dirname "$0")/.." || exit 2
    export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="${BLOOD_CC:-$PWD/scripts/cc}"
    file=$1 min=$2 tests="${1%.blood}_tests.blood"
    fail() { echo "FAIL $file: $1"; exit 1; }
    [ -f "$file" ] || fail "no such file"
    [ -f "$tests" ] || fail "no test file $tests"
    blood check || fail "blood check"
    lint=$(blood lint "$file" 2>&1) || { printf '%s\n' "$lint"; fail "blood lint"; }
    out=$(timeout 300 blood test "$tests" 2>&1); rc=$?
    printf '%s\n' "$out" | tail -40
    [ $rc -eq 0 ] || fail "blood test exit $rc"
    passed=$(printf '%s\n' "$out" | grep -oE 'passed=[0-9]+' | tail -1 | cut -d= -f2)
    [ "${passed:-0}" -ge "$min" ] || fail "${passed:-0} tests passed, need $min"
    echo "PASS $file $passed tests"
    ```

  - `main.blood` declares `pub const VERSION = "0.1.0"` and `pub fn main`.
    With no arguments `main` prints `bsshd 0.1.0` and exits 0. This is a
    placeholder that card `daemon` replaces.
  - Test files follow the sibling-project convention: `NAME.blood` holds the
    code, `NAME_tests.blood` holds its tests.
- **RED then GREEN**: write `main_tests.blood` asserting the version string
  equals `"0.1.0"`. RED: `scripts/check main.blood 1` fails because
  `main.blood` has no `VERSION`. GREEN: it prints `PASS main.blood 1 tests`.
- **Done-check** (commands after the first are unverified until first run):

  ```bash
  scripts/check main.blood 1
  export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"; blood build bssh.main -o build/bsshd; ./build/bsshd --version
  ```

  Expected: `PASS main.blood 1 tests`, exit 0, then `bsshd 0.1.0`.
- **Commit**: `chore(scaffold): add Blood package, pty dependency and check scripts`
- **Report**: status, files, commands with exit codes, the exact `blood pkg
  add` output, and the real entry syntax Blood required for `bssh.main`.

### Card `shell-config`

- **Goal**: the daemon can load `~/.config/bssh/config.toml` and turn a
  session request into an exact launch specification, with request values
  overriding config values.
- **Files**: create `config.blood`, `config_tests.blood`. Forbidden: all
  other files.
- **Contract**:

  ```blood
  pub struct ShellConfig { pub program: str, pub args: Vec<str> }
  pub struct Config { pub shell: ShellConfig, pub env: Vec<(str, str)>, pub listen: str, pub startup_cwd: str }
  pub struct SessionRequest { pub program: str, pub args: Vec<str>, pub cwd: str, pub env: Vec<(str, str)>, pub rows: u16, pub cols: u16 }
  pub struct LaunchSpec { pub program: str, pub args: Vec<str>, pub cwd: str, pub env: Vec<(str, str)>, pub rows: u16, pub cols: u16 }
  pub enum Error { Parse { line: u64, message: str }, Invalid { field: str, message: str } }
  pub fn defaults() -> Config
  pub fn load(path: str) -> Config          // a missing file returns defaults()
  pub fn resolve(c: Config, r: SessionRequest) -> LaunchSpec
  ```

  Namespace is `bssh.config`; adjust syntax to the skill, keep the names.
  Config file format (TOML, parsed with the `toml` package):

  ```toml
  # ~/.config/bssh/config.toml
  default_shell = ["/usr/bin/fish"]   # argv: program, then its arguments
  listen = "127.0.0.1:2718"           # read once at daemon startup
  startup_cwd = ""                    # "" means $HOME
  term = "xterm-256color"             # TERM for new sessions

  [env]                               # overlay applied to every new session
  ```

  `defaults()` returns that exact content with an empty `env`.
  `resolve` rules, in order:
  1. `program` and `args` come from the request when `program` is not empty,
     otherwise from `config.shell`.
  2. `program` must start with `/`. Otherwise fail with
     `Invalid { field: "program", message: "program must be an absolute path" }`.
  3. `cwd` is the request value, else `config.startup_cwd` when not empty,
     else `$HOME` (`std.os.env("HOME")`).
  4. `env` is `config.env` followed by `TERM=<config term>` followed by the
     request env. Later entries win.
  5. `rows` and `cols` come from the request and must be at least 1. Otherwise
     fail with `Invalid { field: "rows" }` or `Invalid { field: "cols" }`.
- **RED then GREEN**: write these tests first. RED: `scripts/check
  config.blood 7` fails because `config.blood` does not exist. GREEN:
  `PASS config.blood 7 tests`.
  1. `load` of a path that does not exist returns the defaults.
  2. `load` parses every field of the file above, with `[env] BSSH_T = "x"`.
  3. A file with `default_shell = [` fails with `Parse` and the line number.
  4. `resolve` fails with `Invalid` for `program = "fish"`.
  5. A request with `program = "/usr/bin/bash"` wins over the config shell.
  6. A request env entry with the same name as a config entry wins.
  7. `rows = 0` fails with `Invalid { field: "rows" }`.
- **Done-check**: `scripts/check config.blood 7`. Expected
  `PASS config.blood 7 tests`, exit 0.
- **Commit**: `feat(config): load shell launch config and resolve session requests`

### Card `pty-session`

- **Goal**: one type owns a PTY shell and its recent output, and supports
  input, output, resize, signals and clean close for any shell.
- **Files**: create `session.blood`, `session_tests.blood`. Forbidden: all
  other files.
- **Contract** (namespace `bssh.session`):

  ```blood
  pub struct Session { /* owns pty.Pty, LaunchSpec, output history */ }
  pub struct Chunk { pub seq: u64, pub data: std.bytes.Bytes }
  pub enum Error { Spawn { program: str, message: str }, Io { message: str } }
  pub fn spawn(spec: config.LaunchSpec) -> Session
  pub fn pid(s: Session) -> u64
  pub fn spec(s: Session) -> config.LaunchSpec
  pub fn size(s: Session) -> (u16, u16)                 // rows, cols
  pub fn write(s: mut Session, bytes: [u8]) -> u64       // bytes written
  pub fn read(s: mut Session, timeout_ms: u32) -> u64     // bytes read into history; 0 when nothing arrived
  pub fn resize(s: Session, rows: u16, cols: u16)
  pub fn signal(s: mut Session, sig: pty.Signal)
  pub fn status(s: mut Session) -> Option<pty.ExitStatus>
  pub fn close_hup(s: mut Session) -> pty.ExitStatus     // Hangup, then close
  pub fn close_kill(s: mut Session) -> pty.ExitStatus    // kill_and_close
  pub fn last_seq(s: Session) -> u64                     // 0 when history is empty
  pub fn first_seq(s: Session) -> u64                    // seq of the oldest kept chunk
  pub fn replay(s: Session, since: u64) -> Vec<Chunk>    // chunks with seq > since, oldest first
  ```

  Functions that touch the PTY fail with `session.Error`.
  `spawn` uses `pty.SpawnOptions` with `cwd`, `env:
  pty.EnvPolicy.Overlay(spec.env)` and `size: pty.WinSize.new(rows, cols)`.
  Every `read` appends one chunk to the history with `seq = last_seq + 1`.
  History keeps at most 4 MiB per session and drops the oldest chunks first.
  `resize` also updates the size that `size` returns.
- **RED then GREEN**: RED: `scripts/check session.blood 6` fails because
  `session.blood` does not exist. GREEN: `PASS session.blood 6 tests`. All
  tests use real PTYs with `/bin/sh`.
  1. `sh -c "printf hello"`: `read` collects output containing `hello`.
  2. `cwd = "/tmp"` and `sh -c "pwd"`: output contains `/tmp`.
  3. Env overlay `BSSH_T = "ok"` and `sh -c "echo $BSSH_T"`: output contains
     `ok`.
  4. Start `sh -i`, `write "echo $((1+1))\r"`: output contains `2`.
  5. Spawn `sh -i` at 24x80, `resize 7 33`, then `write "stty size\r"`:
     output contains `7 33` (rows, then cols).
  6. `sh -c "exit 3"`: `status` returns `Exited(3)`.
  7. After test 1, `replay 0` returns chunks whose joined bytes contain
     `hello`, and the last chunk's `seq` equals `last_seq`.
- **Done-check**: `scripts/check session.blood 6`. Expected
  `PASS session.blood 6 tests`, exit 0.
- **Commit**: `feat(session): wrap the Blood pty with resize, signals and output history`

### Card `session-registry`

- **Goal**: sessions outlive the connection that created them and can be
  found, listed and removed by id.
- **Files**: create `registry.blood`, `registry_tests.blood`. Forbidden: all
  other files.
- **Contract** (namespace `bssh.registry`):

  ```blood
  pub struct Registry { /* sessions keyed by id */ }
  pub struct Info { pub id: str, pub pid: u64, pub program: str, pub cwd: str, pub rows: u16, pub cols: u16, pub alive: bool }
  pub enum Error { UnknownSession { id: str } }
  pub fn new() -> Registry
  pub fn insert(r: mut Registry, move s: session.Session) -> str   // "s1", "s2", ... never reused in one daemon run
  pub fn has(r: mut Registry, id: str) -> bool
  pub fn len(r: Registry) -> u64
  pub fn list(r: mut Registry) -> Vec<Info>
  pub fn remove(r: mut Registry, id: str) -> Option<session.Session>   // the only way out
  pub fn write(r: mut Registry, id: str, bytes: [u8]) -> u64 fails { Error }
  pub fn read(r: mut Registry, id: str, timeout_ms: u32) -> u64 fails { Error }
  pub fn resize(r: mut Registry, id: str, rows: u16, cols: u16) fails { Error }
  pub fn signal(r: mut Registry, id: str, sig: pty.Signal) fails { Error }
  pub fn alive(r: mut Registry, id: str) -> Option<bool>
  pub fn exit_status(r: mut Registry, id: str) -> Option<pty.ExitStatus>
  pub fn last_seq(r: mut Registry, id: str) -> Option<u64>
  pub fn replay(r: mut Registry, id: str, since: u64) -> Option<Vec<session.Chunk>>
  ```

  A linear `session.Session` cannot leave the map by value, so every call on
  a live session takes the id and forwards through the map's borrow or view
  access. If Blood's map API cannot give the needed access, restructure
  `Registry` as a `Map<str, session.Session>` plus a `Vec<str>` of ids and
  use `mut` views; keep these names and signatures. `remove` is the only
  exit, and the caller closes the session afterwards. `list` reports
  `alive = false` once the PTY has exited; an exited session stays listed
  until `remove`.
- **RED then GREEN**: RED: `scripts/check registry.blood 6` fails because
  `registry.blood` does not exist. GREEN: `PASS registry.blood 6 tests`.
  1. Two inserts return `s1` then `s2`.
  2. `has "s9"` is false.
  3. A live `sh -i` session is listed with `alive = true`; only after its
     child exits does `list` report `alive = false`.
  4. `/bin/sh` and `/bin/bash` run side by side; `list` shows both programs.
  5. `remove "s1"` returns that session, `has "s1"` is false, and `list`
     no longer shows it.
  6. `write "s1" "echo REG\r"` then `read "s1" 2000` reaches the shell and
     the history contains `REG`.
  7. `write` to an unknown id fails with `UnknownSession`.
  8. `alive "s1"` returns `.Some(true)` while the shell runs and
     `.Some(false)` after it exits.
- **Done-check**: `scripts/check registry.blood 6`. Expected
  `PASS registry.blood 6 tests`, exit 0.
- **Commit**: `feat(registry): keep sessions alive across client connections`

### Card `wire-protocol`

- **Goal**: every message between client and daemon has one exact JSON form
  that both sides encode and decode.
- **Files**: create `wire.blood`, `wire_tests.blood`. Forbidden: all other
  files.
- **Contract** (namespace `bssh.wire`). One JSON object per line, UTF-8.
  Bytes travel as base64 in `data`. Requests:

  ```json
  {"id":1,"type":"session.new","program":"/usr/bin/fish","args":[],"cwd":"","env":{},"rows":24,"cols":80}
  {"id":2,"type":"session.input","session":"s1","client":"c1","seq":1,"data":"aGVsbG8="}
  {"id":3,"type":"session.resize","session":"s1","rows":33,"cols":100}
  {"id":4,"type":"session.signal","session":"s1","signal":"INT"}
  {"id":5,"type":"session.list"}
  {"id":6,"type":"session.attach","session":"s1","client":"c1","since":0}
  {"id":7,"type":"session.detach","session":"s1"}
  {"id":8,"type":"session.close","session":"s1","kill":false}
  {"id":9,"type":"server.shutdown"}
  ```

  Responses:

  ```json
  {"id":1,"ok":true,"session":"s1","pid":4242}
  {"id":2,"ok":true,"applied":1}
  {"id":3,"ok":true}
  {"id":5,"ok":true,"sessions":[{"id":"s1","pid":4242,"program":"/usr/bin/fish","cwd":"/home/kevin","rows":24,"cols":80,"alive":true}]}
  {"id":9,"ok":true}
  {"id":7,"ok":false,"error":"unknown_session","message":"no session s9"}
  ```

  Events (daemon to client, no `id`):

  ```json
  {"type":"replay","session":"s1","from_seq":12,"dropped":3}
  {"type":"output","session":"s1","seq":13,"data":"aGVsbG8="}
  {"type":"exited","session":"s1","code":0,"signal":null}
  ```

  ```blood
  pub enum Request { SessionNew { id: u64, program: str, args: Vec<str>, cwd: str, env: Vec<(str, str)>, rows: u16, cols: u16 }, SessionInput { id: u64, session: str, client: str, seq: u64, data: [u8] }, SessionResize { id: u64, session: str, rows: u16, cols: u16 }, SessionSignal { id: u64, session: str, signal: Signal }, SessionList { id: u64 }, SessionAttach { id: u64, session: str, client: str, since: u64 }, SessionDetach { id: u64, session: str }, SessionClose { id: u64, session: str, kill: bool }, ServerShutdown { id: u64 } }
  pub enum Signal { Int, Term, Hup, Quit, Kill }     // wire names INT, TERM, HUP, QUIT, KILL
  pub enum Event { Replay { session: str, from_seq: u64, dropped: u64 }, Output { session: str, seq: u64, data: [u8] }, Exited { session: str, code: Option<u32>, signal: Option<u32> } }
  pub const ERROR_CODES: [str] = ["bad_request", "unknown_session", "spawn_failed", "unauthorized", "unsupported"]
  pub fn decode_request(line: str) -> Result<Request, str>     // Err holds the error code
  pub fn encode_ok(id: u64, session: Option<str>, pid: Option<u64>, applied: Option<u64>, sessions: Option<Vec<registry.Info>>) -> str
  pub fn encode_event(e: Event) -> str
  pub fn encode_error(id: u64, code: str, message: str) -> str
  pub fn encode_data(bytes: [u8]) -> str
  pub fn decode_data(text: str) -> Option<[u8]>
  ```

  Defaults when a field is absent: `args` `[]`, `cwd` `""`, `env` `{}`,
  `rows` 24, `cols` 80, `since` 0, `kill` false. `id` and `type` are
  required. `client` is required and must be 1 to 32 characters long.
  An unknown `type`, a wrong signal name, or a bad field type fails with
  `bad_request`. Encoders produce one line with no newline.
- **RED then GREEN**: RED: `scripts/check wire.blood 8` fails because
  `wire.blood` does not exist. GREEN: `PASS wire.blood 8 tests`.
  1. Each of the nine requests decodes with the expected values.
  2. `encode_data` then `decode_data` round-trips the bytes `0x00`, `0x0a`,
     `0x1b`, `0xff`.
  3. An unknown `type` fails with `bad_request`.
  4. A request without `id` fails with `bad_request`.
  5. `signal: "STOP"` fails with `bad_request`.
  6. `encode_error 7 "unknown_session" "no session s9"` equals the example
     line byte for byte.
  7. `encode_event` of `Output` with `hello` equals
     `{"type":"output","session":"s1","seq":13,"data":"aGVsbG8="}`.
  8. `session.attach` with an empty `client` fails with `bad_request`.
- **Done-check**: `scripts/check wire.blood 8`. Expected
  `PASS wire.blood 8 tests`, exit 0.
- **Commit**: `feat(wire): define the JSON line protocol`

### Card `daemon`

- **Goal**: `build/bsshd` serves sessions over loopback, sessions survive a
  client disconnect, and `server.shutdown` stops it cleanly.
- **Files**: edit `main.blood`; create `daemon.blood`, `daemon_tests.blood`.
  Forbidden: all other files.
- **Contract** (namespace `bssh.daemon`):

  ```blood
  pub struct Options { pub config_path: str, pub listen: str }
  pub fn run(opts: Options) -> u8            // blocks; returns the exit code
  pub fn serve_on(listener_fd: i32, config_path: str) -> u8   // test entry on an existing loopback listener
  ```

  Command line: `bsshd [--config PATH] [--listen ADDR:PORT] [--version]`.
  `--config` defaults to `$BSSH_CONFIG`, else
  `$HOME/.config/bssh/config.toml`. `--listen` overrides the config value.
  Exit codes: 0 after `server.shutdown`, SIGTERM or SIGINT; 1 for a runtime
  error, printed to stderr; 2 for a usage error. `--version` prints
  `bsshd 0.1.0`.
  Behaviour:
  1. Listen on TCP `listen`. Never bind `0.0.0.0`.
  2. Per connection: read one line at a time, apply each request, write one
     response line. A closed connection never closes a session.
  3. `session.new` re-reads the config file with `config.load`, resolves the
     request, spawns, inserts into the registry, and answers with the id and
     pid. A spawn failure answers `spawn_failed`.
  4. One reader per live session pumps PTY output into the session history
     and sends `Output` events to every connection attached to it.
  5. `session.attach` sends `Replay` (when `since` is below the oldest kept
     chunk, with `dropped` = chunks lost), then live `Output`, then `Exited`.
     It ends on `session.detach` or when the connection closes.
  6. `session.input` is applied once per `client` and `seq`: keep the last
     applied `seq` for each `(session, client)` pair. A `seq` at or below it
     is answered with the stored `applied` value and not written.
  7. `session.close` removes the session from the registry first, then calls
     `close_hup` when `kill = false` or `close_kill` when `kill = true`.
     Closing consumes the session, so nothing may hold it afterwards.
  8. An unknown session answers `unknown_session`.
  9. `server.shutdown` answers ok, then calls `registry.close_all(move r)`,
     which hangs up every session. It stops the listener and returns 0.
  10. Log one line per event to stderr: `bsshd listening on ADDR:PORT`,
      `bsshd session sN started pid=P`, `bsshd session sN exited`,
      `bsshd shutdown`.
- **RED then GREEN**: RED: `scripts/check daemon.blood 5` fails because
  `daemon.blood` does not exist. GREEN: `PASS daemon.blood 5 tests`. Tests
  use a loopback listener on an ephemeral port, never a fixed port.
  1. `session.new` for `/bin/sh` answers `ok` with `session` `s1` and a pid
     above 0.
  2. `session.list` shows that session with `alive = true`.
  3. `session.input` of `echo hi\r`, then `session.attach` from 0, receives
     `Output` data containing `hi`.
  4. The same `session.input` `seq` sent twice answers the same `applied`
     value, and `echo x\r` appears once in the output.
  5. `session.close` with `kill = true` produces an `Exited` event.
- **Done-check**:

  ```bash
  scripts/check daemon.blood 5
  export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"; blood build bssh.main -o build/bsshd; ./build/bsshd --version
  ```

  Expected `PASS daemon.blood 5 tests`, then `bsshd 0.1.0`.
- **Commit**: `feat(daemon): serve persistent sessions over a loopback JSON line socket`

### Card `cli-client`

- **Goal**: `build/bssh` gives a person or a script full control of the
  daemon from the PC, and `bssh attach` feels like a local terminal.
- **Files**: create `cli.blood`, `cli_tests.blood`, `attach.blood`,
  `attach_tests.blood`; edit `main.blood`. Forbidden: all other files.
- **Contract** (namespaces `bssh.cli` and `bssh.attach`). One binary serves
  both names, because only the package entry may use FFI. Build with
  `blood build bssh.main -o build/bssh && cp build/bssh build/bsshd`.
  `main.blood` dispatches before anything else. When the first argument is
  `daemon`, or when the program name (`std.os.args()[0]`) ends in `bsshd`,
  it runs the daemon command line from card `daemon`. Otherwise it calls
  `cli.run(server, args)` and exits with the returned code. Add
  `pub fn run(server: str, args: Vec<str>) -> u8` to `cli.blood`.
  Global flags come before the subcommand: `--server ADDR:PORT` (default
  `$BSSH_SERVER`, else `127.0.0.1:2718`), `--version` prints `bssh 0.1.0`.
  Exit codes: 0 success, 1 failure with the daemon's error line on stderr,
  2 usage.

  | Command | Behaviour | stdout on success |
  | --- | --- | --- |
  | `daemon [--config PATH] [--listen ADDR:PORT]` | Runs `daemon.run` in the foreground. | daemon logs on stderr |
  | `new [--shell PROGRAM] [--arg ARG]... [--cwd DIR] [--rows R] [--cols C] [--env K=V]...` | `session.new`; omitted values go to the daemon empty. | the session id |
  | `list` | `session.list`. | one line per session: id, tab, `pid=N`, tab, `alive` or `exited`, tab, program, tab, cwd, tab, `ROWSxCOLS` |
  | `pid ID` | Prints the pid of session ID. | the pid |
  | `attach ID [--since N]` | Raw-mode terminal, see below. | PTY output |
  | `expect ID TEXT [--since N] [--timeout SECS]` | Attaches without raw mode, decodes output, succeeds when TEXT appears. | `seq=<last output seq>` |
  | `send ID TEXT [--newline]` | `session.input` with TEXT as UTF-8 bytes; `--newline` appends `\r`. | `applied=<seq>` |
  | `resize ID ROWS COLS` | `session.resize`. | nothing |
  | `signal ID INT\|TERM\|HUP\|QUIT\|KILL` | `session.signal`. | nothing |
  | `close ID [--kill]` | `session.close`. | nothing |
  | `shutdown` | `server.shutdown`. | nothing |

  `expect` starts from `since` (default 0) and matches text that arrives
  after it attaches. `--timeout` defaults to 10 seconds. On timeout it exits
  1 and prints the last 500 decoded characters to stderr.
  `attach` behaviour:
  1. Save the terminal mode, switch to raw mode, and always restore it on
     exit. Use the `terminal` package for the mode.
  2. Generate `client` once per invocation: `a` plus 16 lowercase hex
     characters from a random source.
  3. Forward stdin bytes as `session.input` with `seq` starting at 1. Byte
     `0x1c` (Ctrl-\\) is the detach key: it is never forwarded. On detach,
     send `session.detach` and exit 0 without touching the session.
  4. Write every `Output` event's bytes to stdout.
  5. On `Exited`, exit 0.
  6. On a lost connection, retry every second with `since` = last received
     seq + 1, until detach or end of stdin.
  ```blood
  pub enum Command { Daemon { config_path: str, listen: str }, New { program: str, args: Vec<str>, cwd: str, rows: u16, cols: u16, env: Vec<(str, str)> }, List, Pid { session: str }, Attach { session: str, since: u64 }, Expect { session: str, text: str, since: u64, timeout_s: u32 }, Send { session: str, text: str, newline: bool }, Resize { session: str, rows: u16, cols: u16 }, Signal { session: str, signal: wire.Signal }, Close { session: str, kill: bool }, Shutdown }
  pub fn parse(server: str, args: Vec<str>) -> Result<Command, str>        // Err is the usage text
  pub fn client_id() -> str
  pub fn split_detach(bytes: [u8]) -> (u64, bool)    // bytes before 0x1c, and whether 0x1c was present
  ```
- **RED then GREEN**: RED: `scripts/check cli.blood 8` and
  `scripts/check attach.blood 3` fail because the files do not exist. GREEN:
  `PASS cli.blood 8 tests` and `PASS attach.blood 3 tests`.
  cli tests: `new` with every flag parses; `new` without flags gives empty
  program and args; `list` parses; `attach s1 --since 5` parses; `send s1 hi
  --newline` parses; `expect` gets timeout 10 by default; `signal s9 STOP`
  is a usage error; an unknown command is a usage error;
  `--server localhost:2000 list` parses with that server.
  attach tests: `client_id` is 17 characters and starts with `a`;
  `split_detach` on `[0x61, 0x1c, 0x62]` returns `(1, true)`; `split_detach`
  on `[0x61, 0x62]` returns `(2, false)`.
- **Done-check**:

  ```bash
  scripts/check cli.blood 8 && scripts/check attach.blood 3
  export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"; blood build bssh.main -o build/bssh && cp build/bssh build/bsshd; ./build/bssh --version; ./build/bsshd --version
  ```

  Expected two PASS lines, then `bssh 0.1.0` and `bsshd 0.1.0`.
- **Commit**: `feat(cli): add the bssh client with attach, expect and session controls`

### Card `shell-compat-verify`

- **Goal**: one script proves the first three rows of the Verification table
  for both Fish and Bash, and exits 0 only when all of them pass.
- **Files**: create `scripts/verify-shells` (executable), `docs/shell-compat.md`.
  Forbidden: all other files.
- **Contract**: `scripts/verify-shells` runs from the repository root, uses
  `build/bssh`, and needs no sudo. It never touches the user's real config:
  it writes its own config in a temporary directory and removes it on exit.
  Shell order: `/usr/bin/fish`, then `/usr/bin/bash`.
  1. Build the client and daemon. Pick a free loopback port. Start
     `build/bssh daemon --config TMP/config.toml --listen 127.0.0.1:PORT`
     in the background and wait until `build/bssh list` exits 0.
  2. Row 1. Write the config with `default_shell = ["/usr/bin/fish"]`.
     `new` gives A. `send A 'echo SHELL=$0' --newline`, then
     `expect A SHELL=fish`. Record the pid with `pid A`. Rewrite the same
     config file with `default_shell = ["/usr/bin/bash"]`. `new` gives B.
     `send B 'echo SHELL=$0' --newline`, then `expect B SHELL=bash`.
     Assert `pid A` is unchanged and `send A 'echo STILL-ALIVE' --newline`
     then `expect A STILL-ALIVE` succeeds. Print
     `PASS row1 fish survives default change to bash`.
  3. Row 2, for A then B. Use nano.
     - Editor: `send X nano --newline`, `expect X "Get Help"`.
     - Resize: `resize X 33 100`, `send X $'\x18'` (Ctrl-X quits nano),
       `send X 'stty size' --newline`, `expect X "33 100"`.
     - Suspend and resume: `send X nano --newline`, `expect X "Get Help"`,
       `send X $'\x1a'`, `send X 'fg' --newline`, `expect X "Get Help"`,
       `send X $'\x18'`, `send X 'echo RESUMED' --newline`,
       `expect X RESUMED`.
     - Interrupt: `send X 'sleep 30' --newline`, sleep 0.3 seconds,
       `send X $'\x03'`, `send X 'echo INTERRUPTED' --newline`,
       `expect X INTERRUPTED --timeout 5`.
     Print `PASS row2 <shell>`.
  4. Row 3, for A then B. `send X 'cd /tmp' --newline`,
     `send X 'echo CWD=$(pwd)' --newline`, `expect X CWD=/tmp`.
     `send` passes its argument verbatim, so every command that needs Enter
     uses `--newline`; control bytes use bash `$'\xNN'`. Every `send` and `expect` opens a new connection,
     so each one is a disconnect and reattach. Then `expect X CWD=/tmp --since
     0` proves history replay, `pid X` is unchanged, and `list` shows the
     same pid. Print `PASS row3 <shell>`.
  5. `shutdown`. The daemon exits 0. Print `PASS shutdown`.
  Pass each `expect` the last seen `seq=` unchanged: chunks at or below
  that seq are skipped, so the next fresh chunk still matches. nano 7.2
  draws `^G Help` with reverse-video escapes, so the step matches the bare
  word `Help`, and suspending needs Ctrl-T then Ctrl-Z. Any failed step
  prints `FAIL <step>` and the stderr of the failed command, stops the
  daemon, and exits 1.
  `docs/shell-compat.md` starts with a plain-language overview, then shows
  how to run the script, its expected six PASS lines, and the manual check:
  `build/bssh daemon`, `build/bssh new`, `build/bssh attach s1`, type
  Ctrl-\\ to detach.
- **RED then GREEN**: RED: `scripts/verify-shells` exits 127 because it does
  not exist. GREEN: it prints six PASS lines and exits 0.
- **Done-check**: `scripts/verify-shells`. Expected output is exactly:

  ```text
  PASS row1 fish survives default change to bash
  PASS row2 fish
  PASS row2 bash
  PASS row3 fish
  PASS row3 bash
  PASS shutdown
  ```

- **Commit**: `test(shells): verify fish and bash through one interface`
- **Report**: include the full script output.

### Card `readme`

- **Goal**: the public README shows the finished phase 1 accurately and with
  real proof.
- **Files**: edit `README.md`; create `assets/*.png`. Forbidden: all other
  files.
- **Contract**: `README.md` already exists, written on 2026-12-24 at the
  user's request. Re-audit it with the `readme` skill and update it:
  - tick the status table through `readme`;
  - add the real PC client commands (`bssh daemon`, `new`, `list`, `pid`,
    `attach`, `expect`, `send`, `resize`, `signal`, `close`, `shutdown`)
    and their flags, each verified with `--help` and a live run;
  - capture two real screenshots into `assets/`:
    `assets/bssh-list-attach.png` (hero: `bssh list` output beside an attached
    Fish session mid-command) and `assets/bssh-reattach-same-pid.png` (proof:
    the same session after detach and reattach, same pid and directory);
  - keep the opening hook, Tech Stack And Why Chosen and Security sections;
    change only what the new evidence requires.
  Capture the real terminal window (`maim`, `scrot` or `scripts/i3-screenshot`
  when installed) with synthetic-but-real shell content, no tokens and no
  private paths. A capture that cannot be truthful is reported as
  `capture: unavailable (<reason>)` and left out.
- **RED then GREEN**: RED: `grep -c 'assets/' README.md` prints `0` while
  the client binary exists. GREEN: both images are tracked, referenced
  relatively, resolve on disk, and the README cites the real client flags.
- **Done-check**: `grep -c '^## ' README.md` prints at least `6`,
  `scripts/verify-shells` exits 0, every asset reference resolves
  (`for p in $(grep -o 'assets/[^)]*' README.md); do test -f "$p" || echo MISSING "$p"; done`
  prints nothing), and a plain
  `PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc" blood lint`
  exits 0 with no findings. That lint run is the phase 1 gate: every module
  is wired by then, so `unwired_export` must be gone.
- **Commit**: `docs(readme): update the phase 1 client, proof and status`

### Card `lint-clean`

- **Goal**: the phase 1 gate is green. Plain `blood lint` exits 0 with no
  findings, so no public symbol is dead and no test passes vacuously.
- **Files**: edit `cli_tests.blood`, `registry.blood`, `session.blood`,
  `daemon_tests.blood`. Forbidden: all other files.
- **Contract**: these seven findings exist at commit `f4a1f08`:
  1. `bssh.cli.list parses` (`lint[conditional_assert]`): every check sits in
     a branch some run skips. Add at least one assertion that always runs.
  2. `bssh.registry.alive`, `bssh.registry.last_seq` and `bssh.registry.len`
     (`lint[unwired_export]`): no production code reaches them. Make them
     `priv`; the sibling test file shares `namespace bssh.registry`, so its
     tests still reach them. If a test needs one across namespaces, wire it
     into production code instead.
  3. `bssh.session.first_seq` and `bssh.session.last_seq`
     (`lint[unwired_export]`): the same treatment in `session.blood`.
  4. `bssh.daemon.collect` at `daemon_tests.blood:63:37`
     (`lint[empty_catch_swallow]`): the `catch` arm silently returns `""`.
     Handle the failure explicitly: propagate with `?` when the helper can
     fail, or return a sentinel the caller asserts on.
  Change no behaviour. Every existing module check must stay green.
- **RED then GREEN**: RED: `PATH="$HOME/.blood/bin:$PATH"
  BLOOD_CC="$PWD/scripts/cc" blood lint` exits 1 with those seven findings.
  GREEN: the same command exits 0 with no findings.
- **Done-check**:

  ```bash
  export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"
  blood lint; echo "lint=$?"
  scripts/check cli.blood 8
  scripts/check registry.blood 6
  scripts/check session.blood 6
  scripts/check daemon.blood 5
  ```

  Expected: `lint=0` with no findings, then four PASS lines, exit 0.
- **Commit**: `refactor(lint): make the phase 1 lint gate green`

## Phase 2 cards: Android terminal

Phase 2 builds the Kotlin client that renders the daemon's output and sends
keystrokes. The Termux view cards were written after reading the pinned
`v0.118.3` source. One worker per card, in this order:

- [x] `android-scaffold`
- [x] `daemon-client`
- [x] `termux-emulator-vendor`
- [x] `termux-view-vendor`
- [x] `terminal-activity`
- [x] `gboard-check`
- [x] `readme-android`

Phase 2 decisions:

- Package `com.kevinmok.bssh`; Gradle wrapper 8.14.3, AGP 8.11.0, Kotlin
  2.1.20, JDK 17, `compileSdk 36`, `minSdk 26`, `targetSdk 36`. All four are
  already cached on this PC, so builds resolve offline after the first run.
- No Compose and no UI AndroidX: the activity uses the framework `Activity`
  and a framework Material theme. `android.useAndroidX=true` is required for
  the vendored view's `androidx.annotation` dependency, which carries
  annotations only. The unit-test runner is the other dependency.
- The app talks to the daemon over loopback during development:
  `adb reverse tcp:2718 tcp:2718` maps the phone's `127.0.0.1:2718` to the
  PC. Tailscale replaces it in phase 3.
- Headless UI proof and screenshots can run on the cached AVD
  `Medium_Phone_API_36.1` with `emulator -no-window` plus
  `adb exec-out screencap`. Gboard checks still need the real Pixel 9, so
  those steps are marked "ask user".
- The vendored Termux modules stay Apache-2.0 with their upstream pin and
  notice recorded. The app's own license stays undecided.

### Card `android-scaffold`

- **Goal**: `./gradlew :app:testDebugUnitTest :app:assembleDebug` builds the
  app and runs one green JVM test with no device attached.
- **Files**: create `android/settings.gradle.kts`, `android/build.gradle.kts`,
  `android/gradle.properties`, `android/app/build.gradle.kts`,
  `android/app/src/main/AndroidManifest.xml`,
  `android/app/src/main/java/com/kevinmok/bssh/MainActivity.kt`,
  `android/app/src/main/res/values/strings.xml`,
  `android/app/src/main/res/values/themes.xml`,
  `android/app/src/test/java/com/kevinmok/bssh/ExampleTest.kt`,
  `android/.gitignore`, plus the generated `android/gradlew`,
  `android/gradlew.bat` and `android/gradle/wrapper/*`. Forbidden: every
  other file.
- **Contract**:
  - `minSdk 26`, `targetSdk 36`, `compileSdk 36`, Java 17, Kotlin 2.1.20,
    AGP 8.11.0.
  - `settings.gradle.kts` names the project `BSSH` and includes `:app`;
    `build.gradle.kts` declares the two plugins with `apply false`.
  - `gradle.properties`: `org.gradle.jvmargs=-Xmx2g`,
    `android.useAndroidX=false`, `kotlin.code.style=official`.
    `android/local.properties` holds `sdk.dir=/home/kevin/Android/Sdk`; it is
    git-ignored and never committed. Write it when absent.
  - `android/.gitignore` excludes `local.properties`, `.gradle/`, `build/`
    and `*.iml`.
  - Generate the wrapper once inside `android/` with the cached
    distribution:
    `/home/kevin/.gradle/wrapper/dists/gradle-8.14.3-bin/*/gradle-8.14.3/bin/gradle wrapper --gradle-version 8.14.3 --distribution-type bin`
    Commit `gradlew` (executable), `gradlew.bat` and `gradle/wrapper/`.
  - `app/build.gradle.kts`: namespace/applicationId `com.kevinmok.bssh`,
    `versionCode 1`, `versionName "0.2.0"`, one `junit:junit:4.13.2`
    test dependency, no other dependency.
  - `MainActivity` is a framework `android.app.Activity` with a black
    `FrameLayout` (`#0d1117`) and no terminal yet. The manifest declares the
    activity as exported and the launcher, and `android.permission.INTERNET`.
  - `themes.xml` defines `Theme.Bss` on `android:Theme.Material.NoActionBar`
    with `windowBackground #0d1117`, `textColorPrimary #f0f6fc` and
    `colorAccent #58a6ff`. `strings.xml` sets `app_name` = `BSSH`.
- **RED then GREEN**: RED: `./gradlew :app:assembleDebug` fails because the
  project does not exist. GREEN: `BUILD SUCCESSFUL` with the APK at
  `app/build/outputs/apk/debug/app-debug.apk`.
- **Done-check**:

  ```bash
  cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug
  ```

  Expected: `BUILD SUCCESSFUL`, exit 0 and the APK exists. If a dependency
  needs a first online resolve, rerun once without `--offline` and report it.
- **Commit**: `chore(android): scaffold the Kotlin app and pin the toolchain`

  Result: commit `c0823d8`. RED: `cd android` exits 1 and `./gradlew` exits
  127 before the project exists. GREEN:
  `./gradlew --offline :app:testDebugUnitTest :app:assembleDebug` prints
  `BUILD SUCCESSFUL`, exit 0, after a `clean`; the APK is 830 KB and one JVM
  test passes. The wrapper came from the cached 8.14.3 distribution. The
  commit holds fourteen files under `android/`; `local.properties` is
  ignored and uncommitted, and `gradlew` is mode 755. The orchestrator
  re-ran the offline build: `BUILD SUCCESSFUL in 846 ms`, exit 0.
  Notes: `junit:junit:4.13.2` resolved online on the first run, so later
  builds are offline-clean; `gradlew.bat` is committed as CRLF and git warns
  it will normalize, which is harmless on Linux and fixable with
  `.gitattributes` when `android/` next changes; the scaffold test asserts a
  theme constant, not a UI. The pins are proven only for the scaffold;
  research suggested AGP 8.13.2 with Kotlin 2.5.0 for API 36.1 support, and
  the cached pair stays until a module needs the newer one.
- 2026-12-25, `daemon-client`, commit `3e929d2`. RED: `./gradlew --offline
  :app:testDebugUnitTest` failed to compile with
  `Unresolved reference 'ServerEvent'`. The first GREEN attempt then caught
  a real encoder bug: `session.resize` lacked a comma before the next field,
  which 14 tests reported as `ComparisonFailure`; the fix gave
  `BUILD SUCCESSFUL` with 38 tests. The orchestrator re-ran the offline test
  task (exit 0) and the count formula (38); the debug APK is 854 KB. The
  commit holds `Wire.kt`, `DaemonClient.kt`, `WireTest.kt` and
  `DaemonClientTest.kt`, with no dependency or build-file change.

  Ratified deviations:

  - `requestSignal` and `DaemonClient.signal` were added: `session.signal`
    is one of the nine requests and the goal asks for every frame.
  - Request encoders take `id: Long = 1`, which is safe while each request
    uses its own connection.
  - `attach` calls `onEnd(null)` after delivering `Exited`, because the
    daemon keeps the socket open after an exit.
  - A malformed success frame throws `IllegalStateException`; a malformed
    ack or line reaches `onEnd` as an exception.

  Risks:

  - The client is not yet proven against the live daemon; card
    `terminal-activity` does that through `adb reverse`.
  - `close()` during an attach ends it with `IOException`, so the UI must
    treat either end as detached.
  - Attach closes its socket after `Exited` and never sends
    `session.detach`; the daemon clears the attachment when the connection
    closes.
- 2026-12-25, `termux-emulator-vendor`, commit `eb517d4`. RED:
  `./gradlew --offline :terminal-emulator:assembleDebug` reported
  `project 'terminal-emulator' not found`. After the vendoring the module
  still failed with seven errors, all from `TerminalSessionClient` naming
  `TerminalSession`; GREEN came with an eight-line compile-only stub:
  `BUILD SUCCESSFUL in 685 ms`, and `:app:assembleDebug` stayed green. A
  byte comparison against the pinned `v0.118.3` raw files matched all
  twelve; the orchestrator re-checked `TerminalEmulator.java` (identical),
  the absent `System.loadLibrary`/`createSubprocess`/`native`, and the
  offline build (exit 0). The commit holds sixteen files: twelve upstream
  Java files, the stub, `build.gradle.kts`, `README.md` and the
  `settings.gradle.kts` include.

  Ratified deviation: upstream `TerminalSessionClient` names
  `TerminalSession` in seven signatures, so excluding that file left the
  module uncompilable. The eight-line `class TerminalSession {}` stub
  unblocks it, and card `termux-view-vendor` replaces the stub with the
  socket shim. The stub must not survive that card.

  Risks:

  - The module proves compilation only. Its 145 upstream JVM tests are not
    vendored, so the emulator has no test coverage in this repo yet.
  - The first build resolved `com.android.tools.lint:lint-gradle:31.11.0`
    online; later builds are offline-clean.
- 2026-12-25, `termux-view-vendor`, commits `2678ae3` (prerequisite) and
  `333cb14`. RED: `:terminal-view:assembleDebug` reported the project
  missing; a mid-state RED showed 26 `package org.junit does not exist`
  errors before the test runner was added. GREEN:
  `./gradlew --offline :terminal-emulator:testDebugUnitTest
  :terminal-view:assembleDebug` exited 0 with six emulator tests, and
  `:app:testDebugUnitTest :app:assembleDebug` stayed green (38 tests, APK
  1.67 MB). The view and res files are byte-identical to the pinned
  `v0.118.3` sources; the orchestrator re-diffed `TerminalView.java` and
  re-ran all four tasks offline (44 tests, exit 0). The stub is gone: no
  `TEMPORARY`, `JNI`, `System.loadLibrary` or `createSubprocess` remains,
  and the shim itself uses no base64.

  Ratified deviations:

  - `android.useAndroidX` is now `true`, because AGP 8.11 refuses the
    mandated `androidx.annotation:1.3.0` while it is false. Phase 2 still
    means no Compose and no UI AndroidX; the annotation jar carries
    annotations only.
  - `:terminal-emulator` gained `testImplementation("junit:junit:4.13.2")`
    so `SocketSessionTest` runs inside the module that holds the shim.
  - The shim hands raw UTF-8 bytes to `Sink.sendInput`; the app base64s in
    `Wire.kt`, so the shim names no base64 class.
  - Six shim tests instead of four, covering both write paths and the
    no-sink drop.

  Risks:

  - The view is compiled but never instantiated on the JVM; card
    `terminal-activity` is its first real run.
  - `feed` appends on the caller's thread and `TerminalEmulator` is not
    synchronized, so the app feeds only from the attach callback thread.
  - `updateSize` before `setSink` silently drops its resize frame.
  - Vendored `TerminalEmulator` keeps upstream `android.util.Base64` for
    OSC 52; that path returns null under JVM tests.
  - The APK grew from 854 KB to 1.67 MB with the view and emulator dexed in.
- 2026-12-25, `terminal-activity`, commit `da7462f`. RED: `./gradlew
  --offline :app:testDebugUnitTest` failed with
  `Unresolved reference 'write'` and the controller, session, connect,
  updateSize and disconnect symbols missing. GREEN: `BUILD SUCCESSFUL` after
  a `clean`, 46 JVM tests (38 before, 8 new), APK 1.67 MB. The orchestrator
  re-ran the offline test and assemble tasks (exit 0, 46 tests) and
  confirmed `buildConfigField` for `BSSH_HOST` and `BSSH_PORT` (2718). The
  commit holds `app/build.gradle.kts` (+6), `MainActivity.kt` (+196/-4),
  `TerminalController.kt` (191) and `TerminalControllerTest.kt` (178).

  Ratified deviations:

  - The controller's primary constructor takes seams (`TerminalOps`,
    `Screen`, a session factory, an input executor and `onEnd`); a secondary
    `(DaemonClient, Screen)` keeps the card's call shape, and
    `DaemonClientOps` adapts the real client.
  - `connect(rows = 24, cols = 80)` uses the wire defaults; the view resizes
    afterwards.
  - `session` and `connected` are read-only extras, and `onEnd` lets the
    activity attach the view and show `Disconnected`.
  - `disconnect()` closes the client because it has no `detach` method; the
    remote shell stays alive.
  - Input and resize run on one daemon thread, so the UI thread never opens
    a socket.
  - Eight controller tests instantiate the vendored `TerminalSession` on the
    JVM; no Android UI class is touched.

  Risks:

  - The app has not yet run against a device or the live daemon; the
    orchestrator's emulator run is recorded separately below.
  - The attach thread feeds the emulator while the UI thread may call
    `attachSession` or `updateSize`; upstream `TerminalEmulator` is
    unsynchronized, so the window is small but real.
  - One input executor with a 10 s read timeout means a stalled socket
    delays later keystrokes.
  - `Disconnect` closes the client permanently; phase 5 adds reconnect.
  - Edge-to-edge and IME behaviour on API 36 is unverified.

  Orchestrator emulator proof, 2026-12-25 (headless, `Xvfb` not needed):

  - Started `build/bsshd` on `127.0.0.1:2718` with a demo config, booted
    AVD `Medium_Phone_API_36.1` with `-no-window -no-audio -no-boot-anim
    -no-snapshot -gpu swiftshader_indirect`, installed the debug APK,
    `adb reverse tcp:2718 tcp:2718`, launched `MainActivity`, waited six
    seconds, and captured the screen with `adb exec-out screencap -p`.
  - The screenshot shows the header `BSSH` with `session s2 pid=911497`,
    the DISCONNECT button, and the real Fish prompt `[I]
    kevin@ubuntu-h7 /tmp>` inside the vendored terminal view, with the
    AOSP keyboard open below. The daemon log records
    `bsshd session s2 started pid=911497`, so the app created and attached
    its own session over `adb reverse`.
  - The image is kept in `/tmp/opencode/bssh-emulator.png` and is not
    committed: it contains the host name, and the keyboard is AOSP, not
    Gboard. Card `readme-android` captures a clean image with a neutral
    prompt and the IME dismissed.
- 2026-12-25, `gboard-check`, commit `f3e1c19`. RED:
  `scripts/check-android --help` exited 127 before the file existed. GREEN:
  `bash -n` and `--help` exit 0; `shellcheck -s bash` exits 0 after one
  directive; with no device attached `--launch` exits 2 with
  `ASK USER attach exactly one device`. The orchestrator re-ran the
  done-check (exit 0), read the help text and confirmed the no-device
  path (exit 2). The commit holds `docs/gboard-check.md` (84) and
  `scripts/check-android` (133, mode 755). The first `--build` attempt
  failed with `./gradlew: No such file or directory` and was fixed to
  `android/gradlew -p android`, which built in 784 ms.

  Ratified deviations: one action per invocation; plain payload plus emoji
  status lines with `--plain`; `--capture` writes
  `assets/bssh-android-terminal.png`, which belongs to card
  `readme-android`.

  Risks: no device step ran, so swipe commit, suggestion acceptance,
  correction and Ctrl-C from Gboard remain unverified, and Gboard's Ctrl
  key availability is unproven. `--launch` on a real phone is untested.
  The build-order item "test Gboard input on the Pixel 9" stays unticked
  until the owner runs the checklist with the phone attached.
- 2026-12-25, `readme-android`, commit `a22b83e`. RED:
  `grep -c 'bssh-android-terminal' README.md` printed 0. GREEN:
  `grep -c 'assets/bssh-android-terminal.png' README.md` prints 2, the file
  exists, and `scripts/verify-shells` exits 0; the orchestrator re-ran all
  three and read the PNG. The commit holds `README.md` (+48/-6) and
  `assets/bssh-android-terminal.png` (1080x2400, 65,691 B).

  The worker rejected three captures before the accepted one: the first
  leaked `kevin@ubuntu-h7` and kept the IME open, the later two still looked
  noisy. The accepted image shows `BSSH`, `session s4 pid=974325`,
  DISCONNECT, the prompt `bssh-demo$ `, the typed command, the output
  `BSSH: real daemon, real PTY` and `notes.md welcome.txt`; no user, host,
  token or private path appears.

  Ratified deviations: setting `PS1` through the daemon env was overwritten
  by `/etc/bash.bashrc` and `~/.bashrc`, and `~/.inputrc` turned bash into
  vi mode (`(ins)`), so the demo used
  `default_shell = ["/usr/bin/bash", "--rcfile", "/tmp/opencode/bssh-demo.bashrc"]`
  with `[env] INPUTRC = "/dev/null"` and a demo rc outside the repo; and
  `adb shell input keyevent 111` did not hide the IME, so it was disabled
  with `adb shell ime disable`.

  Risks: the proof is emulator-only, so Gboard and touch typing stay
  unverified on the Pixel 9 and card `gboard-check` remains pending there.
  The demo session and emulator were shut down; the status-bar clock icon is
  an emulator artifact.

  Phase 2 is complete for every card. Only the on-device Gboard row of the
  build order stays open, and it needs the phone attached.
- 2026-12-25: a tracked handoff for the context boundary is at
  `docs/handoffs/2026-12-25-bssh-phase2-close.md`. It carries the launch
  block, done criteria DC1 to DC8, the two open blockers (the Pixel 9
  attachment and the licence decision), the resume prompt, and the ordered
  next actions for phase 3. Keep it current when a phase closes.

### Card `daemon-client`

- **Goal**: Kotlin code encodes and decodes every frame of the wire protocol
  and drives the real daemon from unit tests, all on the JVM.
- **Files**: create
  `android/app/src/main/java/com/kevinmok/bssh/daemon/Wire.kt`,
  `android/app/src/main/java/com/kevinmok/bssh/daemon/DaemonClient.kt`,
  `android/app/src/test/java/com/kevinmok/bssh/daemon/WireTest.kt`,
  `android/app/src/test/java/com/kevinmok/bssh/daemon/DaemonClientTest.kt`.
  Forbidden: every other file.
- **Contract**:
  - `Wire.kt` implements the exact frames from card `wire-protocol` with a
    hand-written JSON writer and reader for this fixed schema, and base64
    through `java.util.Base64`. No JSON library and no new dependency.
    ```kotlin
    data class SessionInfo(val id: String, val pid: Long, val program: String, val cwd: String, val rows: Int, val cols: Int, val alive: Boolean)
    sealed interface ServerEvent {
        data class Output(val session: String, val seq: Long, val data: ByteArray) : ServerEvent
        data class Replay(val session: String, val fromSeq: Long, val dropped: Long) : ServerEvent
        data class Exited(val session: String, val code: Int?, val signal: Int?) : ServerEvent
    }
    fun requestNew(...): String      // one JSON line
    fun requestList(): String
    fun requestInput(session: String, client: String, seq: Long, data: ByteArray): String
    fun requestResize(session: String, rows: Int, cols: Int): String
    fun requestAttach(session: String, client: String, since: Long): String
    fun requestDetach(session: String): String
    fun requestClose(session: String, kill: Boolean): String
    fun requestShutdown(): String
    fun parseResponse(line: String): Response
    fun parseEvent(line: String): ServerEvent?
    ```
    `data` is `ByteArray`; base64 must round-trip `0x00`, `0x1b`, `0xff` and
    newlines, and `session.list` must parse `alive`, `pid` and dimensions.
  - `DaemonClient(host: String, port: Int) : Closeable` opens one connection
    per request, sends one line, reads one line, checks `ok`, and maps a
    daemon error line to `DaemonException(code, message)`. Methods:
    `newSession(program: String? = null, args: List<String> = emptyList(),
    cwd: String? = null, rows: Int = 24, cols: Int = 80,
    env: Map<String, String> = emptyMap()): String`, `list()`,
    `attach(session: String, client: String, since: Long,
    onEvent: (ServerEvent) -> Unit, onEnd: (Throwable?) -> Unit)`,
    `sendInput(session: String, client: String, seq: Long, bytes: ByteArray): Long`,
    `resize(session: String, rows: Int, cols: Int)`,
    `closeSession(session: String, kill: Boolean)`, `shutdown()`, `close()`.
    `attach` runs one background thread, calls `onEvent` per line, and ends
    with `onEnd(null)` on a clean EOF or `onEnd(error)` on a failure. It
    never reconnects by itself; phase 5 adds that.
  - Tests start a local `ServerSocket` stub inside the test process and speak
    real JSON lines through `DaemonClient`, so no device and no daemon are
    needed. No sleeps longer than 50 ms.
- **RED then GREEN**: RED: `./gradlew :app:testDebugUnitTest` fails because
  the classes do not exist. GREEN: `BUILD SUCCESSFUL` with at least 12 JVM
  tests.
- **Done-check**:

  ```bash
  cd android && ./gradlew :app:testDebugUnitTest
  ```

  Expected `BUILD SUCCESSFUL`, exit 0, and this prints 12 or more:
  `grep -ho 'tests="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END {print s}'`
- **Commit**: `feat(android): add the JSON line daemon client`

### Termux facts for the view cards

Checked on 2026-12-25 against termux-app `v0.118.3`
(`5b657c6adf4304e5198951ce815fe0205dcac29c`). `terminal-view` and
`terminal-emulator` are Apache-2.0 under the repo's GPLv3 exception. `JNI.c`
and `JNI.java` exist only to open a local PTY; `TerminalSession.java` is the
only caller, so both are dropped. `TerminalView` is hard-wired to the
concrete class `com.termux.terminal.TerminalSession`, so the shim keeps that
class name and lives in the vendored emulator module. `TerminalEmulator` is
fed with `append(byte[], length)` and redrawn with `TerminalView.onScreenUpdated()`.
A probe on this PC with Gradle 8.14.3, JDK 17 and `compileSdk 36` built the
emulator module and ran its 145 JVM tests green with no device.

### Card `termux-emulator-vendor`

- **Goal**: the vendored Termux emulator module builds with no JNI and no
  local PTY.
- **Files**: create `android/terminal-emulator/build.gradle.kts` and
  `android/terminal-emulator/src/main/java/com/termux/terminal/<file>.java`
  for these twelve upstream files, fetched verbatim from
  `https://raw.githubusercontent.com/termux/termux-app/v0.118.3/terminal-emulator/src/main/java/com/termux/terminal/<file>`:
  `ByteQueue`, `KeyHandler`, `Logger`, `TerminalBuffer`, `TerminalColorScheme`,
  `TerminalColors`, `TerminalEmulator`, `TerminalOutput`, `TerminalRow`,
  `TerminalSessionClient`, `TextStyle`, `WcWidth`. Edit
  `android/settings.gradle.kts` to include `:terminal-emulator`.
  Excluded: `JNI.java` and `TerminalSession.java`. Forbidden: every other
  file. Record the upstream pin and the Apache-2.0 note in
  `android/terminal-emulator/README.md`.
- **Contract**: module build file:

  ```kotlin
  plugins { id("com.android.library") }
  android {
      namespace = "com.termux.terminal"
      compileSdk = 36
      defaultConfig { minSdk = 26 }
      compileOptions {
          sourceCompatibility = JavaVersion.VERSION_17
          targetCompatibility = JavaVersion.VERSION_17
      }
      testOptions { unitTests.isReturnDefaultValues = true }
  }
  ```

  No `externalNativeBuild`, no `ndkVersion`, no publishing block, no JNI,
  and no `<manifest package=...>`. The emulator module must compile without
  `TerminalSession`, which arrives in the next card.
- **RED then GREEN**: RED: `./gradlew :terminal-emulator:assembleDebug`
  fails because the module does not exist. GREEN: `BUILD SUCCESSFUL`.
- **Done-check**:
  ```bash
  cd android && ./gradlew :terminal-emulator:assembleDebug
  ```
  Expected `BUILD SUCCESSFUL`, exit 0.
- **Commit**: `chore(android): vendor the Termux emulator without JNI`

### Card `termux-view-vendor`

- **Goal**: the vendored view compiles against the emulator and the
  socket-backed `TerminalSession` passes its JVM tests.
- **Files**: create `android/terminal-view/build.gradle.kts`,
  `android/terminal-view/src/main/java/com/termux/view/**` (seven upstream
  files: `TerminalView`, `TerminalRenderer`, `TerminalViewClient`,
  `GestureAndScaleRecognizer`, `textselection/CursorController`,
  `textselection/TextSelectionCursorController`,
  `textselection/TextSelectionHandleView`,
  each fetched from
  `https://raw.githubusercontent.com/termux/termux-app/v0.118.3/terminal-view/src/main/java/com/termux/view/<path>`),
  `android/terminal-view/src/main/res/drawable/text_select_handle_left_material.xml`,
  `android/terminal-view/src/main/res/drawable/text_select_handle_right_material.xml`,
  `android/terminal-view/src/main/res/values/strings.xml` (upstream paths
  under `terminal-view/src/main/res/`),
  `android/terminal-emulator/src/main/java/com/termux/terminal/TerminalSession.java`
  (the shim), `android/terminal-emulator/src/test/java/com/termux/terminal/SocketSessionTest.java`.
  Edit `android/settings.gradle.kts` to include `:terminal-view` and
  `android/app/build.gradle.kts` to depend on it. Forbidden: every other
  file.
- **Contract**:
  - `terminal-view` build file: same shape as `terminal-emulator`, with
    `namespace = "com.termux.view"` and
    `api(project(":terminal-emulator"))` plus
    `implementation("androidx.annotation:annotation:1.3.0")`.
  - The shim keeps the upstream class name and package and extends
    `TerminalOutput`:

    ```java
    public class TerminalSession extends TerminalOutput {
        public interface Sink {
            void sendInput(byte[] bytes);   // must base64 this into session.input
            void sendResize(int columns, int rows);
        }
        public TerminalSession(int columns, int rows, int cellWidthPixels, int cellHeightPixels, TerminalSessionClient client);
        public void setSink(Sink sink);      // called on the UI thread after attach
        public void feed(byte[] bytes, int length);   // daemon output; appends to the emulator
        public TerminalEmulator getEmulator();
        public void reset();
        public void notifyScreenUpdate();    // terminalView.onScreenUpdated() happens in the screen callback
        // write(byte[], int, int), writeCodePoint(boolean, int), updateSize(...), titleChanged(...) as TerminalOutput requires
    }
    ```

    Rules: `write` and `writeCodePoint` forward UTF-8 bytes to
    `Sink.sendInput` (drop input when no sink is set); `updateSize` resizes
    the emulator and calls `Sink.sendResize`; `feed` appends to the emulator
    and calls `notifyScreenUpdate`; base64 uses `java.util.Base64`
    (API 26), never `android.util.Base64`, so JVM tests run. The class
    contains no `JNI`, no `System.loadLibrary`, no `createSubprocess`.
  - `SocketSessionTest` (JUnit 4, JVM) covers: a `write` reaches the sink
    byte for byte; `writeCodePoint` with `prependEscape` emits the
    escape-prefixed UTF-8; `updateSize` forwards columns and rows and the
    emulator reports the new size; `feed("hi")` then
    `getEmulator().getScreen().getTranscriptText()` contains `hi`; input
    before `setSink` is dropped without crashing. Four or more tests.
- **RED then GREEN**: RED: `./gradlew :terminal-view:assembleDebug` fails
  because the module and shim do not exist. GREEN: `BUILD SUCCESSFUL` and the
  four JVM tests pass.
- **Done-check**:
  ```bash
  cd android && ./gradlew :terminal-emulator:testDebugUnitTest :terminal-view:assembleDebug
  ```
  Expected `BUILD SUCCESSFUL`, exit 0, and this prints 4 or more:
  `grep -ho 'tests="[0-9]*"' terminal-emulator/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END {print s}'`
- **Commit**: `feat(android): vendor the Termux view with a socket-backed session`

### Card `terminal-activity`

- **Goal**: the app shows one live daemon session in the terminal view and
  sends keystrokes back.
- **Files**: edit `android/app/src/main/java/com/kevinmok/bssh/MainActivity.kt`;
  create `android/app/src/main/java/com/kevinmok/bssh/terminal/TerminalController.kt`,
  `android/app/src/test/java/com/kevinmok/bssh/terminal/TerminalControllerTest.kt`.
  Forbidden: every other file.
- **Contract**:
  - `TerminalController(client: DaemonClient, screen: Screen)` where
    `interface Screen { fun redraw(session: TerminalSession) }`. It creates
    the session (`client.newSession(rows = rows, cols = cols)`), builds
    `TerminalSession`, wires its `Sink` to `DaemonClient.sendInput` with a
    monotonically increasing `seq` and `sendResize`, attaches with
    `client.attach(session, clientId, 0L, onEvent, onEnd)`, and on
    `Output`/`Replay` feeds the bytes then calls `screen.redraw`. Methods:
    `connect(): String` (session id), `disconnect()`, `resize(cols, rows)`.
    `clientId` is 17 characters starting with `a`, random.
  - `MainActivity`: framework `Activity`, black `LinearLayout` with a header
    `TextView` (`BSSH` on the left, `session s1 pid=... ` in the middle, a
    `Disconnect` button on the right) and the `TerminalView` below. On
    `onCreate` it connects to `com.kevinmok.bssh.BuildConfig.BSSH_HOST`
    (`127.0.0.1` by default) and `BSSH_PORT` (`2718`), builds the view,
    attaches, and shows `Disconnected` in the header on `onEnd`. On
    `onDestroy` it calls `disconnect()`.
    A `TerminalViewClient` implementation returns false from `onKeyDown`,
    handles `onCodePoint` through the view default, and returns defaults for
    the rest.
  - `app/build.gradle.kts` adds `implementation(project(":terminal-view"))`
    and `buildConfigField("String", "BSSH_HOST", "\"127.0.0.1\"")` plus
    `BSSH_PORT` `"2718"`. Enable `buildFeatures { buildConfig = true }`.
  - Unit tests drive `TerminalController` with a fake `DaemonClient`
    (subclass or interface) and a fake `Screen`: connect returns `s1`,
    output bytes reached the session, a resize forwards, disconnect ends the
    attach. Four or more tests. No Android class is touched in tests.
- **RED then GREEN**: RED: `./gradlew :app:testDebugUnitTest
  :app:assembleDebug` fails. GREEN: `BUILD SUCCESSFUL` with its tests.
- **Done-check**:
  ```bash
  cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug
  ```
  Expected `BUILD SUCCESSFUL`, exit 0, and this prints 16 or more:
  `grep -ho 'tests="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | awk -F'"' '{s+=$2} END {print s}'`
- **Commit**: `feat(android): show a live daemon session in the terminal view`

### Card `gboard-check`

- **Goal**: a repeatable on-device check that Gboard input commits once and
  shortcuts survive.
- **Files**: create `docs/gboard-check.md`, `scripts/check-android`
  (executable). Forbidden: every other file.
- **Contract**: `scripts/check-android` takes
  `[--help|--build|--install|--reverse|--launch|--capture]`, needs
  `adb`, finds the one attached device, and exits 2 when zero or more than
  one device is attached. `--build` runs `./gradlew -p android
  :app:assembleDebug`; `--install` installs the APK; `--reverse` runs
  `adb reverse tcp:2718 tcp:2718`; `--launch` starts the activity;
  `--capture` writes `assets/bssh-android-terminal.png` via
  `adb exec-out screencap -p`. Every device step is marked "ask user".
  `docs/gboard-check.md` starts with an overview, then the manual steps:
  swipe-type a word, accept a suggestion, correct a committed word, run a
  terminal shortcut (Ctrl-C) from Gboard, and confirm each committed text
  appears once. It also records the observed result next to each step.
- **RED then GREEN**: RED: `scripts/check-android --help` fails because the
  script does not exist. GREEN: `--help` exits 0, `bash -n` exits 0, and the
  phone steps are listed for the user.
- **Done-check**:
  ```bash
  bash -n scripts/check-android && scripts/check-android --help >/dev/null
  ```
  Expected: no output, exit 0.
- **Commit**: `docs(android): add the Gboard checklist and the phone helper`

### Card `readme-android`

- **Goal**: the README shows the Android client and its real proof.
- **Files**: edit `README.md`; create `assets/bssh-android-terminal.png`.
  Forbidden: every other file.
- **Contract**: capture with the cached emulator, headless, so the desktop
  stays untouched. Use this recipe, proven by the orchestrator on
  2026-12-25:
  1. Write a daemon config with `default_shell = ["/usr/bin/bash"]`,
     `startup_cwd = "/tmp/bssh-demo"`, `term = "xterm-256color"` and
     `[env] PS1 = "bssh-demo$ "`, so no user or host name appears in the
     prompt. Run `build/bsshd --listen 127.0.0.1:2718` with it.
  2. `emulator -avd Medium_Phone_API_36.1 -no-window -no-audio
     -no-boot-anim -no-snapshot -gpu swiftshader_indirect`;
     `adb wait-for-device`; poll `sys.boot_completed` until `1`.
  3. `adb install -r android/app/build/outputs/apk/debug/app-debug.apk`;
     `adb reverse tcp:2718 tcp:2718`; `adb shell am start -n
     com.kevinmok.bssh/.MainActivity`; sleep about six seconds.
  4. `build/bssh list` to find the session the app created, then
     `build/bssh send <id> 'printf "BSSH: real daemon, real PTY\n";
     ls /tmp/bssh-demo' --newline`, and wait for the output to arrive.
  5. `adb shell input keyevent 111` to dismiss the IME, then
     `adb exec-out screencap -p > assets/bssh-android-terminal.png`.
  6. View the PNG before committing it. Reject it if any host name, user
     name, token or private path shows.
  Add a `## The Android Client` section after `## The PC Client`, tick
  Android in the status table, document the `adb reverse` test loop and link
  `docs/gboard-check.md`. Keep every reference relative.
- **RED then GREEN**: RED: `grep -c 'bssh-android-terminal' README.md`
  prints `0`. GREEN: it prints at least `1` and the file resolves.
- **Done-check**:
  ```bash
  grep -c 'assets/bssh-android-terminal.png' README.md && test -f assets/bssh-android-terminal.png && scripts/verify-shells >/dev/null
  ```
  Expected: `1` or more, then exit 0.
- **Commit**: `docs(readme): add the Android client and its proof`

## Build order

Phase numbers mark where each item's cards live. Phase 1 is above.

- [x] Record the project scope and shell compatibility requirement.
- [x] Build the Blood PTY backend with persistent sessions and configurable
      shell launch. Phase 1: cards `project-scaffold` to `lint-clean`.
- [x] Verify Fish and Bash through the same interface before adding Android
      code. Phase 1: card `shell-compat-verify`.
- [ ] Build the Android terminal and test Gboard input on the Pixel 9. Phase 2.
- [ ] Add Tailscale access, device pairing, PIN verification and shutdown
      controls. Phase 3.
- [ ] Add the sidebar, live titles and Kitty integration. Phase 4.
- [ ] Implement Mosh-style roaming and reconnection. Test transitions between
      networks. Phase 5.
- [ ] Polish the interface and package the APK. Phase 6.

## Verification

Write each behavior test first, observe the expected failure, then implement
the behavior and rerun the test. Record commands and results as the build
and test harnesses become available.

| Check | Expected result |
| --- | --- |
| Start Fish, change the default to Bash, then open another session. | The original Fish process survives. Bash starts in the new session without client changes. |
| In both shells, run an interactive editor, resize it, suspend it, resume it and interrupt a foreground command. | Rendering, dimensions, signals and job control work in both shells. |
| Disconnect and reattach to a running session. | The same shell process and working directory remain. |
| Try an unpaired device, a wrong PIN and a connection outside Tailscale. | Each attempt fails before terminal access. |
| On the Pixel, swipe a word, accept a suggestion, correct it and use a terminal shortcut. | Committed text appears once and shortcuts still work. |
| Switch between a new shell and an existing Kitty window. | Titles match the selected terminal and input reaches only that terminal. |
| Switch from Wi-Fi to mobile data, lock the phone and restart the app. | Reconnecting restores the running sessions without replaying input. |
| Stop BSSH remotely, restart it locally, then stop it locally. | Each stop disconnects clients and blocks new BSSH connections. Existing SSH and Mosh access still works. |

### Evidence log

The orchestrator records one entry per passed card: card, commit, done-check
command, result.

- 2026-12-24: `blood --version` printed
  `blood 0.0.22 (#22a8a91f, store vintage #97d9c993)`. A throwaway package
  in `/tmp/opencode/bssh-smoke` ran `blood test` with exit 0 and
  `passed=1 failed=0`. `blood pkg add pty` without a flag refused with
  `direct dependency 'pty' requires allow_ffi: true`.
- 2026-12-24, `project-scaffold`, commit `239c6ff`. The worker saw RED:
  `unbound_name: VERSION (main_tests.blood)`. The orchestrator re-ran the
  done-check: `scripts/check main.blood 1` printed `PASS main.blood 1 tests`,
  exit 0; `blood build bssh.main -o build/bsshd` exit 0;
  `./build/bsshd --version` printed `bsshd 0.1.0`, exit 0. The commit holds
  six files, all inside the card's scope. `package.lock` pins `pty` 0.1.0
  at `refs/tags/v0.0.22`, commit `0d07ddcf`.
- 2026-12-24, `shell-config`, commit `5904dbf`, plus harness commit
  `a29f080`. The worker saw RED: `FAIL config.blood: no such file`. The
  orchestrator re-ran the done-check: `scripts/check config.blood 7` printed
  `PASS config.blood 7 tests`, exit 0. `scripts/check main.blood 1` printed
  `PASS main.blood 1 tests`, exit 0. Seven tests cover the seven contract
  rules.

  Ratified deviations, recorded here because the worker could not ask:

  - `scripts/check` now fails lint only when a finding other than
    `lint[unwired_export]` exists. Blood reports `unwired_export` for every
    public function of a module that no production code reaches yet, so the
    original check could not pass before card `daemon` wires the modules.
    The `scripts/check` in the repository is the source of truth; its lint
    block differs from the text in card `project-scaffold`. Card `readme`
    closes the gap with a plain `blood lint` gate.
  - `Config` gained `pub term: str`, read from the `term` key. `load` fails
    with `Error`.
  - The config file is read by a hand-written TOML subset in `config.blood`:
    comments outside quotes, `[env]`, quoted strings with escapes, and
    string arrays on one line. Adding the `toml` package would have edited
    `package.blood`, which the card forbids. Any other TOML feature fails
    with `Parse`.
- 2026-12-24, `session-registry`, commit `11120a7`. The worker saw RED:
  `FAIL registry.blood: no such file`. The orchestrator re-ran the
  done-check: `scripts/check registry.blood 6` printed
  `PASS registry.blood 7 tests`, exit 0. `session.blood` (8 tests),
  `config.blood` (7) and `main.blood` (1) still print PASS, exit 0. The
  commit holds only `registry.blood` and `registry_tests.blood`.

  Ratified deviations:

  - `Error` gained `Io { message: str }`, because session I/O failures must
    map into the registry's single error type.
  - `close_all(move r: Registry)` was added. A registry that holds linear
    sessions cannot be dropped, so shutdown and tests must consume it. Card
    `daemon` calls it for the shutdown hangup.
  - The forwarding calls, `list`, `alive` and `exit_status` declare
    `needs { pty.PtySys, std.os.Libc }`: each call moves the session out of
    its slot and puts it back, and a replaced slot is closed with
    `close_hup`.
  - `exit_status` returns none for an unknown id and for a running session,
    so callers ask `alive` first.
  - Internally the registry is `Vec<Option<session.Session>>`. Slots only
    grow, so an id is never reused, and a removed slot stays empty.
- 2026-12-24, `wire-protocol`, commit `89c519e`. The worker saw RED:
  `FAIL wire.blood: no such file`. The orchestrator re-ran the done-check:
  `scripts/check wire.blood 8` printed `PASS wire.blood 12 tests`, exit 0.
  `registry.blood` (7), `session.blood` (8), `config.blood` (7) and
  `main.blood` (1) still print PASS. The commit holds only `wire.blood` and
  `wire_tests.blood`. Four of the twelve tests compare whole lines byte for
  byte.

  Ratified deviations:

  - `ERROR_CODES` is `[str; 5]`. A `[str]` constant cannot hold string
    views.
  - `Request` and `Event` `data` fields and `decode_data` use `Vec<u8>`;
    a bare `[u8]` return cannot own its bytes.
  - Decoding derives JSON on a private mirror type tagged by `type`. An
    unknown extra key is skipped; a missing or wrongly typed field fails
    with `bad_request`.
  - `client` is limited to 1 to 32 bytes.
  - `session.list` output depends on `registry.Info` field order, so card
    `daemon` must not reorder or add `Info` fields.
- 2026-12-25, `daemon`, commit `2209307`. The worker saw RED:
  `FAIL daemon.blood: no such file`. The orchestrator re-ran
  `scripts/check daemon.blood 5`: `PASS daemon.blood 5 tests`, exit 0, three
  consecutive runs green. Registry (7), session (8), config (7), wire (12)
  and main (1) still print PASS. The commit holds `main.blood` (+48/-2),
  `daemon.blood` (new 709) and `daemon_tests.blood` (new 441).

  Orchestrator live smoke against `build/bsshd` (real binary, real loopback
  listener, real `/bin/sh`, no mocks) passed all ten steps: `--help` exits 2,
  `--version` prints `bsshd 0.1.0`, `session.new` returns `s1` and a pid,
  `session.list` reports `alive: true`, `session.input` applies seq 1, a
  dropped connection leaves the shell running, a new client attaches with
  `since: 0` and replays output containing `hi`, `session.list` on a third
  connection still reports `alive: true`, `session.close {kill: true}`
  produces `exited` and `ok`, and `server.shutdown` answers ok with daemon
  exit 0.

  Ratified deviations:

  - The card asked for one reader per session. `session.Session` is linear
    and fiber closures cannot hold `std.os.Libc`, so the daemon is
    single-threaded: `std.sys.Poll` covers the listener and the clients, and
    each tick pumps every live session with up to eight zero-timeout reads.
    The observable contract is unchanged.
  - Daemon tests drive a private `step()` loop on an ephemeral loopback
    listener instead of calling `serve_on`; the wire and the PTYs are real.
  - Registry I/O errors map to `unknown_session` (missing id),
    `unsupported` (PTY failure) and `spawn_failed` (config load, resolve or
    spawn).
  - Replay drop count is derived from the first replayed chunk because the
    registry exposes no `first_seq`. An undecodable line answers
    `bad_request` with `id: 0`.
  - A request sent on an attached connection interleaves with that
    connection's events; the client uses one connection per command.

  A defect in card `session-registry` surfaced here and is fixed next:
  `registry.list` and `registry.alive` both wrote
  `alive = status(...).is_some()`, so a running shell reported `false`. The
  first registry test passed vacuously, and the daemon works around the bug
  inside `session.list`. The fix relaunch adds the missing live-session
  assertion before changing the code.

  Risks:

  - A SIGINT or SIGTERM that lands during Blood runtime startup is not
    caught and leaves the shell running: five of five samples at 0.8 s were
    caught, and the one sample at 0.4 s was not.
  - A hard-killed daemon leaves interactive shells that ignore SIGHUP.
  - Pump cost is up to eight `read_within(0)` calls per session per 20 ms
    tick; measure it with many sessions before phase 5.
  - The attach tests use 2 ms sleeps and 500 to 3000 tries, so heavy load
    could flake them.
- 2026-12-25, registry alive fix, commit `0db3ae4` (card `session-registry`
  relaunch). The worker wrote the two new assertions first and saw RED with
  the buggy code: `picked=8 executed=8 passed=6 failed=2`. GREEN:
  `PASS registry.blood 8 tests`, exit 0. The orchestrator re-ran
  `scripts/check registry.blood 6` (PASS, exit 0),
  `scripts/check daemon.blood 5` (PASS, exit 0) and the ten-step live smoke
  (PASS). The diff changes exactly the two inverted checks to `.is_none()`
  and adds the live-session assertion.
- The daemon's `session.list` workaround (`exit_status(...).is_none()`) is
  redundant since `0db3ae4`; simplify it the next time `daemon.blood` is
  edited.
- 2026-12-25, `cli-client`, commit `12f94ff`. RED: `FAIL cli.blood: no such
  file` and `FAIL attach.blood: no such file`. GREEN: `PASS cli.blood 10
  tests` and `PASS attach.blood 3 tests`; daemon, registry, session,
  config, wire and main still PASS, all exit 0. `blood build bssh.main -o
  build/bssh` exit 0; `./build/bssh --version` prints `bssh 0.1.0`,
  `./build/bsshd --version` prints `bsshd 0.1.0`, `--help` exits 2. The
  commit holds `cli.blood`, `cli_tests.blood`, `attach.blood`,
  `attach_tests.blood` and `main.blood` (+54/-27).

  Orchestrator live smoke on the real binaries passed all sixteen steps:
  the daemon accepts `list`, `new` prints `s1`, `list` shows that id, a pid,
  `alive`, fish, `/tmp` and 24x80, `pid` prints a number, `send "echo
  CLI-SMOKE" --newline` answers `applied=1`, `expect` finds `CLI-SMOKE`,
  `attach` under a pty prints the shell output and exits 0 on Ctrl-\\, the
  pid is unchanged after detach, `resize 33 100` makes `stty size` report
  `33 100`, `close --kill` empties the list, and `shutdown` exits 0 with
  daemon exit 0.

  Ratified deviations:

  - No `terminal` package: raw mode and size come from `std.sys.Tty`, as
    the facts above say.
  - The program name comes from `argv0_bytes()`, because
    `std.os.args()[0]` is the first argument in this toolchain.
  - `client_id` is 8 random bytes as 16 hex characters, prefixed with `a`.
  - Attach sends an initial resize from the terminal size, so a shell
    starts at the client's dimensions.
  - Ten cli tests instead of eight; attach has the specified three.
  - A reconnect reuses the client id with `since = last + 1`; input typed
    while disconnected is not resent.

  Risks:

  - `attach` is single-threaded (zero-timeout poll plus a 5 ms idle sleep);
    unmeasured with many clients.
  - Detaching in the same input chunk as printed output can exit before
    that output prints.
  - `expect` reads 100 ms slices, so a timeout resolves at about 100 ms.
  - `signal` shares the tested simple path but was not live-fired.
  - Networking has no automated tests; the live smoke is the evidence.
  - The attach surface now exists, so card `readme` can capture real
    screenshots.
- 2026-12-25, `shell-compat-verify`, commit `8f022b5`. RED:
  `bash scripts/verify-shells` exits 127 before the file exists. GREEN:
  `scripts/verify-shells` prints exactly the six PASS lines and exits 0;
  the worker ran it five consecutive times (about 3.6 s each) and the
  orchestrator once more. `bash -n` and `shellcheck -s bash` exit 0. The
  commit holds `scripts/verify-shells` (272) and `docs/shell-compat.md`
  (82). A fake `nano` on PATH makes the failure path exit 1 with a
  `FAIL row2-fish-editor` line and a stopped daemon.

  Ratified deviations:

  - `$0` cannot identify a shell here: Fish 3.7.0 has no `$0`, and this PC
    aliases `ps` in both shells. The script asks
    `/usr/bin/ps -o comm= -p <pid>` about the pid that `bssh pid` reports.
  - nano 7.2 draws `^G Help` and splits it with reverse-video escapes, so
    the step matches the bare word `Help`; suspending needs Ctrl-T then
    Ctrl-Z.
  - `--since` skips the chunk at that seq, so the script passes the last
    seen seq unchanged, not `seq + 1` as the card first said. The card text
    is corrected.

  Risks:

  - Both shells load the user's real rc files and keep `$HOME`, so an rc
    that shadows `fg`, `stty` or `nano` could break a step.
  - The port is probed and then bound, so another process could take it in
    between.
  - Expects cap at 10 s, 5 s for the interrupt, so a loaded machine could
    time out.
  - `scripts/verify-shells` is the only automated guard for signals and the
    list pid assertion; later cards must keep it green.
- 2026-12-25, `readme`, commit `f4a1f08`: deliverable PASS, gate FAIL. The
  worker re-audited with the readme skill and changed only the phase 1
  parts: `README.md` (+72/-14) and two real PNGs (1600x444, about 50 KB),
  captured in an isolated `Xvfb :97` with real xterm, a real daemon and a
  real Fish session. The orchestrator inspected both images: the hero shows
  `bssh list` and `bssh pid` beside an attached Fish session running `ls`
  and `cat welcome.txt`; the proof shows `pid=459559` in `bssh list` and
  `before detach: pid=459559 cwd=/tmp/bssh-demo` followed by
  `after reattach: pid=459559 cwd=/tmp/bssh-demo`. No host name, token or
  private path appears. Both asset references resolve (2), `grep -c '^## '`
  is 11, and `scripts/verify-shells` still prints its six PASS lines. Audit
  state `update_in_same_change`, now applied. The card's own gate,
  `blood lint`, exits 1 on seven findings outside its Files list (five
  `unwired_export`, one `conditional_assert`, one `empty_catch_swallow`),
  so card `readme` stays unticked and card `lint-clean` fixes them. The
  README already states the size quirk seen live: an exited Bash session
  listed `0x0`.
- 2026-12-25, `lint-clean`, commit `c31bb57`. RED: `blood lint` exits 1
  with the seven recorded findings. GREEN: `ok: 0 lint findings`,
  `lint=0`. The orchestrator re-ran it (exit 0) plus all eight module
  checks, all PASS, exit 0, and `scripts/verify-shells` (six PASS lines,
  exit 0). The commit holds `cli_tests.blood` (+4/-1),
  `daemon_tests.blood` (+5/-1), `registry.blood` (+10/-5) and
  `session.blood` (+4/-2).

  Changes and one residual deviation:

  - `cli.list parses` asserts `parsed.is_ok()` before any branch.
  - `registry.len`, `registry.alive` and `registry.last_seq` are `priv`;
    `session.last_seq` and `session.first_seq` are `priv`; sibling tests
    share the namespace and still reach them.
  - `daemon_tests.collect` returns a
    `MALFORMED_LINE = "<malformed line>"` sentinel instead of `""`.
  - `registry.last_seq` can no longer call private `session.last_seq` across
    namespaces, so it reads the newest replayed chunk and returns `0` when
    history is trimmed empty. Only tests call it.
  - `registry.len` is now private with no caller; lint accepts it, and card
    `daemon` may wire or delete it later.

  Phase 1 is complete: every card ticked, the plain `blood lint` gate green,
  the live smoke and shell checks green, and the README updated with proof.
- 2026-12-24, `pty-session`, card commit `b0f2873`, perf follow-up
  `7dce426`, plus the package grant `1e99817`. The worker saw RED:
  `FAIL session.blood: no such file`. The orchestrator re-ran the done-check:
  `scripts/check session.blood 6` printed `PASS session.blood 8 tests`, exit
  0 (`picked=8 executed=8 passed=8 failed=0`); `scripts/check config.blood 7`
  and `scripts/check main.blood 1` printed PASS, exit 0. The card commit
  holds only `session.blood` and `session_tests.blood`.

  Ratified deviations:

  - `package.blood` gained `ffi: .Some { value: Ffi {} }` in `1e99817`.
    Card `project-scaffold` omits it, but a test cannot wire `pty.PtySys`
    without the package-level FFI grant, and every later card needs it too.
  - Blood rejects `s: mut Session`; parameters are written `mut s: Session`.
  - `spawn` takes `move spec` and `close_hup`/`close_kill` take `move s`:
    `pty.Pty` is linear, so closing consumes the session. Card
    `session-registry` must `remove` before it closes, and a session that
    exited on its own stays listed with `alive = false` until `remove`.
  - `first_seq` returns 0 on empty history, and `read` adds no chunk for a
    zero-byte read (timeout or end of file), so kept `seq` values have no
    gaps.
  - An eighth test, `history drops its oldest chunks past the cap`, streams
    real 4 MiB through `yes` and caught a stale-`total` bug in `trim`. The
    orchestrator then rejected the first `trim`, which cloned the whole kept
    history with `Vec.slice` on every read once the cap was reached; the
    perf commit reverses, pops and reverses again so no kept bytes are
    copied. Measured in a throwaway package: about 0.3 ms instead of
    45 to 85 ms for 200 front drops of 600 chunks.

  This card has two commits, not one, because the second fixes a review
  finding the tests could not catch. `git revert 7dce426 b0f2873 1e99817`
  undoes the card.

## Risks, edge cases and rollback

- Blood is pre-alpha. The toolchain is pinned. To roll back a Blood change,
  revert the commit that made it.
- Every card is one commit of its own files. `git revert <sha>` undoes it.
  Card `pty-session` adds a second perf commit for a review finding; revert
  all three hashes named in its evidence entry to undo that card.
- A `session.Session` is affine: dropping it without `close_hup` or
  `close_kill` leaks the child and its PTY descriptor. Every caller must
  close, so `session.close` in the daemon removes the session rather than
  leaving it listed as alive.
- Stopping the daemon hangs up every session it owns, exactly like closing a
  terminal window. Phase 5 decides whether sessions can survive a daemon
  restart.
- A shell started without a controlling terminal cannot run job control.
  Card `pty-session` proves the PTY has one, and card `shell-compat-verify`
  proves suspend and resume in both shells.
- On-device checks in phases 2, 3 and 5 need the Pixel 9 attached over adb
  or present on the tailnet. Those steps are marked "ask user" in their
  cards.
- Kitty 0.49.2 cannot stream an existing window's output. Phase 4 mirrors
  windows by polling `get-text --ansi`, so a mirrored window lags by one
  poll interval. The phase 4 cards pick that interval and must measure its
  CPU cost.

## Prior art

A research worker collected this on 2026-12-24. Items marked (v) were
re-checked by the orchestrator against the source or the installed Kitty.

| Area | Project | License | Borrow | Avoid or risk |
| --- | --- | --- | --- | --- |
| Persistent PTY daemon | [tmux](https://github.com/tmux/tmux) | ISC | One server owns the PTYs; clients attach and detach over a socket. | Control mode is a large stateful protocol; do not couple to it. |
| Persistent PTY daemon | [abduco](https://github.com/martanne/abduco) | ISC | Small daemon that owns a PTY and a socket; create, attach, list. | No terminal emulation of its own. |
| Persistent PTY daemon | [dtach](https://github.com/crigler/dtach) | GPL-2.0-or-later | A detach key that leaves the session running. | Ideas only, unless BSSH becomes GPL compatible. |
| Persistent PTY daemon | [Eternal Terminal](https://github.com/MisterTea/EternalTerminal) | Apache-2.0 | Reconnect by client id; sequence headers with catch-up buffers. | Large protocol surface; not an attach-by-name daemon. |
| Persistent PTY daemon | [ttyd](https://github.com/tsl0922/ttyd) | MIT | Input, output and resize messages with pause and resume backpressure. | Kills the child when the socket closes, so it is not persistent. |
| Android terminal view | [Termux `terminal-view` and `terminal-emulator`](https://github.com/termux/termux-app/blob/master/LICENSE.md) | Apache-2.0 (v) | Mature Android terminal `View` and emulator. | The rest of the app is GPLv3 only (v). `TerminalSession` opens a local PTY, so the session layer must be replaced to consume daemon bytes. Not on Maven Central (v, HTTP 404), so build it from source. |
| Android terminal view | [ConnectBot `termlib`](https://github.com/connectbot/termlib) | Apache-2.0 | Pure display component: bytes in, keys out, no transport. | Pulls in Compose and a native libvterm. Fallback if the Termux session layer resists adaptation. |
| Android terminal view | Termius, JuiceSSH | unverified | User experience reference only. | Closed source. |
| Mosh-style roaming | [Mosh SSP](https://mosh.org/) | GPL-3.0-or-later | Sequence numbers, input history diffs, screen resync from a known state, roaming by highest sequence seen. | Copyleft and a large protocol; BSSH takes the design, not the code. |
| Kitty control | [Kitty 0.49 remote control](https://github.com/kovidgoyal/kitty/blob/v0.49.2/docs/remote-control.rst) | GPL-3.0-only | `kitty @ ls` for ids and titles, `send-text` and `send-key` for input, `get-text --ansi` for a colored snapshot (v). | No live output stream for an existing window (v). Needs `allow_remote_control` and a listening socket. |

Findings that shape later phases:

- Kitty 0.49.2 has no stream, mirror or watch command (v: `kitty @ --help`).
  Mirroring an existing window means polling
  `kitty @ get-text --ansi --extent screen` (v: both flags exist). Phase 4
  picks the poll rate and may diff snapshots on the PC to reduce flicker.
- Mosh keeps one server process per connection and is not a detach daemon.
  BSSH already separates the daemon from the connection, so roaming needs
  only input sequence numbers and screen resync (phase 5).
- The Android terminal view will be Apache-2.0 code from Termux, built from
  source. The license of the app itself stays an open decision for the user.
- Unverified: the Eternal Terminal release that first shipped `--attach`, and
  whether Kitty 0.49.0 matches 0.49.2 in remote control.

## Progress and review notes

The initial directory listing showed an empty workspace with no Git repository
or existing files to preserve. Only this plan has been written. Implementation
and runtime checks remain pending.

Kotlin with the Termux view is the proposed Android approach. Verify Gboard
composition early. Bash tests the shell boundary until the Blood shell exists.
Repeat the same tests with that shell before making it the default.

If a shell upgrade fails, restore Fish for new sessions. If roaming or device
access fails, stop BSSH and use the existing SSH or Mosh connection.

2026-12-24 review, before the first card:

- The plan began as a scope document. It now follows the ExecPlan contract
  and carries decision-complete cards for phase 1, because `handoff-sa`
  only runs cards of a Git-tracked plan.
- Phase 1 uses a loopback TCP socket because Blood's standard library
  exposes IPv4 socket types and no Unix-domain socket type in `std.sig`.
  A Unix socket can replace it later without changing the protocol.
- Input frames carry `client` and `seq` from the start so phase 5 can skip
  retransmitted input without a protocol change.
- The repository is public by the user's choice. `.gitignore` excludes
  `.blood/`, `build/`, logs, `.worktrees/` and `.lavish/`.

2026-12-24, ownership after a duplicate run:

- A separate `bring-continuation` orchestrator (running from
  `/home/kevin/coding/bring`, started 22:05) launched its own eco workers on
  this plan and committed `1e99817`, `b0f2873`, `7dce426` and `b853334`.
  This session verified those commits and keeps them. The user then gave
  ownership of bssh to this session, so a duplicate bssh child run is
  interrupted before a card starts, and its untracked files are kept as
  stale drafts. The bring orchestrator itself is not touched: it has other
  work.
- Card `session-registry` was rewritten before its first run: a linear
  `session.Session` cannot leave the registry by value, so the registry
  forwards every call by id and `remove` is the only exit.

2026-12-24, README:

- The user asked for the README immediately and for an update each time a
  major feature lands. `README.md` was written in this change in the
  recruiter-first order with the truthful phase 1 status and no screenshots,
  because no client binary exists yet (capture unavailable). Card `readme`
  is now the update card: real client commands plus two real screenshots.
  Every later phase repeats that README update in the commit that lands its
  feature.
