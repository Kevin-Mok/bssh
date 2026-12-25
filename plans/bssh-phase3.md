# BSSH phase 3: one eco orchestrator, one eco worker

Phase 3 lets the paired Pixel 9 reach the daemon over Tailscale and refuses
every other device. One 1214 eco process orchestrates, and it runs one fresh
1214 eco worker per card, in order. This file is self-contained so neither
process loads the 1,800-line `plans/bssh.md`, which stays the record for
phases 1 and 2.

## Purpose and observable outcome

- `scripts/verify-auth` prints five PASS lines against a real daemon.
- A request from another machine without a paired token gets `unauthorized`
  before any session work. Local commands need no token.
- The Android app sends its token and can be built for the Tailscale address.

## Launch

One command, from the repository root. It works in fish and Bash:

```bash
opencode run -m opendesign/deepseek-v4.1-flash-eco --title "Orchestrate BSSH phase 3" "Read plans/bssh-phase3.md. You are the orchestrator. Follow the Orchestrator loop from the first unticked card until every card is ticked or a STOP rule fires."
```

Rerunning the same command resumes at the first unticked card, because all
state lives in this file and in Git.

## Roles

| Role | Model | Does | Never does |
| --- | --- | --- | --- |
| Orchestrator (one) | `opendesign/deepseek-v4.1-flash-eco` | Launches workers, reruns gates, reads diffs, ticks cards, pushes | Edits any file except this one |
| Worker (one at a time) | `opendesign/deepseek-v4.1-flash-eco`, through `handoff-sa` | Implements one card, commits it | Pushes, edits `plans/`, starts agents |

## Orchestrator loop

Repeat for the first unticked card in Progress:

1. **Preflight.** `git status --short` must be empty and
   `pgrep -f 'handoff-sa plans/bssh-phase3.md'` must find nothing. Otherwise
   STOP. Record `git rev-parse HEAD` as BASE.
2. **Launch in the foreground** with the shell tool's `timeout` set to
   `2400000`. Do not use background mode: `opencode run` can exit when idle
   and orphan the worker. Replace `CARD` in both places:

   ```bash
   bash -c 'set -o pipefail; handoff-sa plans/bssh-phase3.md CARD 2>&1 | tail -n 60; echo "WORKER_RC=$?"'
   ```

   If the tool call times out, check `pgrep` for the worker. If it is still
   running, wait for it to exit. Never launch a second worker beside it.
3. **Verify it yourself.** Do not trust the worker's report.
   - `git log --oneline BASE..HEAD` shows exactly one commit with the card's subject.
   - `git diff --stat BASE..HEAD` lists only the card's Files.
   - `git status --short` is empty.
   - Read `git diff BASE..HEAD` against the card's Contract.
   - Run the card's Done-check. Its output must match.
4. **On failure, retry once:** the same launch with
   `--retry-note "<failing command and its last 20 lines>"` after `CARD`.
   For a retry, step 3 allows one extra commit. After a second failure, STOP.
5. **On a pass,** tick the card in Progress and add one Evidence line: card,
   commit, command, result. Then run:

   ```bash
   git add plans/bssh-phase3.md && git commit -m "docs(plan): record CARD" -- plans/bssh-phase3.md
   privacy-gate check --repo "$PWD"
   git fetch origin && git rebase origin/main && git push origin main
   ```

   If the rebase brought in new commits, rerun the Done-check before pushing.

**STOP means:** launch nothing, discard nothing, and print at most eight
lines: card, failing command, its output, commits since BASE, log path. STOP
also when the privacy gate fails, the rebase conflicts, a card needs `sudo`, a
device or a new dependency, or a worker changed a file outside its card.
Never run `git reset`, `git stash`, `git clean` or a force push.

## Worker rules

- Do one card. Touch only its Files. Do not edit `plans/`. Do not push.
- Run from the repository root. Blood commands need:

  ```bash
  export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"
  ```

- Read `~/.blood/toolchains/v0.0.22/share/skill/SKILL.md` before writing
  Blood. Find signatures with `rg` in `share/skill/std.sig`; never guess.
- Write the test first and see it fail (RED), then implement (GREEN).
- Never print, log or commit a token, a tailnet name or a tailnet address.
- No `sudo`, no new dependency, no subagents.
- Commit with `git add <files> && git commit -m "<subject>" -- <files>`.
  Never use `git add -A` or `git commit -a`.
- This run cannot ask questions. If the contract cannot be met, report FAIL.
- Report: status, files, commands with exit codes, RED and GREEN output, risks.

## Context and settled decisions

Settled by the owner on 2026-12-25 (`plans/bssh.md`, "Phase 3 decisions"):
pairing is a token file, tokens compare in constant time, local callers need
no token, and Tailscale's WireGuard is the only encryption.

Decided in this plan:

- **"Local" means the peer IP equals the socket's own IP**, not "the peer is
  loopback". When the daemon binds only to the Tailscale address, a client on
  the same PC arrives from that same `100.x` address, not `127.0.0.1` (tested
  on this PC, 2026-12-25). A literal loopback rule would lock out local control
  and shutdown. The equality rule covers both binds with one listener.
- **The daemon runs no `tailscale` process.** The owner passes
  `--listen "$(tailscale ip -4):2718"`. The daemon accepts only IPv4
  loopback and Tailscale's range (first octet 100, second 64 to 127), and
  refuses anything else.
- **`devices.toml` sits beside the config file**, one line per device:
  `pixel9 = "<64 lowercase hex characters>"`. The daemon reads it for every
  remote request, so deleting a line revokes the device's next request.
- **The PC client gets no token option.** It is always local.

Baseline on 2026-12-25 at `8ff46a4`: tests `wire` 12, `cli` 10, `daemon` 5;
the offline Android build passes.

### Proven Blood code

This compiled, linted and passed on toolchain 0.0.22. `Fd` is linear: close it
on every path. Name failures in `catch`; `_ => false` fails lint.

```blood
/// The two fields read before authorization.
@derive(std.Json)
pub struct Auth { pub id: Option<u64>, pub token: Option<str> }

/// Read the envelope of one request line.
pub fn auth_of(line: str) -> Auth {
    try { std.json.decode<Auth>(line)? } catch { std.json.Bad { .. } => Auth { id: .None, token: .None } }
}

/// Whether the peer of `fd` is this same machine.
priv fn same_host(fd: i32) -> bool needs { std.os.Libc } {
    try {
        let peer = std.os.SockAddrIn { len: 0u8, family: 0u8, port: 0u16, addr: 0u32, zero: [0u8; 120] }
        let peer_len = std.os.SockLen { len: 128u32 }
        let _ = std.os.Libc.getpeername(fd, mut peer, mut peer_len)?
        let local = std.os.SockAddrIn { len: 0u8, family: 0u8, port: 0u16, addr: 0u32, zero: [0u8; 120] }
        let local_len = std.os.SockLen { len: 128u32 }
        let _ = std.os.Libc.getsockname(fd, mut local, mut local_len)?
        let a = std.os.sockaddr_decode(peer, peer_len.len)?
        let b = std.os.sockaddr_decode(local, local_len.len)?
        a.with_port(0u16).text() == b.with_port(0u16).text()
    } catch {
        std.os.Errno { .. } => false,
    }
}

/// Write `text` to `path` opened with `flags`, creating it with mode 0600.
priv fn write_private(path: str, text: str, flags: i32) needs { std.os.Libc } fails { std.os.Errno } {
    let fd = std.os.open_bytes(std.bytes.of_str(path).view_of(), flags, 384u32)?
    let raw = std.os.into_raw(move fd)
    let failed: Option<std.os.Errno> = try {
        std.os.write_raw_all(raw, std.bytes.of_str(text).view_of())?
        .None
    } catch {
        err => .Some(err),
    }
    std.os.close_quiet(std.os.from_raw(raw))
    match failed {
        .Some(err) => fail err,
        .None => (),
    }
}

/// A new token: 32 random bytes as 64 lowercase hex characters.
priv fn new_token() -> str needs { std.sys.Random } fails { std.os.Errno } {
    let raw = std.sys.Random.bytes(32u64)?
    std.enc.hex_str(raw.view_of())
}

/// Constant-time text equality.
priv fn same(a: str, b: str) -> bool {
    std.crypto.ct_eq(std.bytes.of_str(a).view_of(), std.bytes.of_str(b).view_of())
}
```

New file: `std.os.O_WRONLY | std.os.O_CREAT | std.os.O_EXCL`. Append:
`std.os.O_WRONLY | std.os.O_CREAT | std.os.O_APPEND`. Tests use
`provide { std.sys.Host, std.os.Libc } { ... }`.

## Cards

### Card `wire-auth`

- **Goal**: the daemon can read `id` and `token` from a line before decoding it.
- **Files**: `wire.blood`, `wire_tests.blood`.
- **Contract**: add `Auth` and `auth_of` exactly as in Proven Blood code.
  `Request`, `decode_request` and every encoder stay unchanged; an extra
  `token` field is already ignored by `decode_request`.
- **RED then GREEN**: two tests. (1) A `session.list` line with `"id":7` and
  `"token":"ab"` gives both values, and `decode_request` still accepts it.
  (2) `auth_of("junk")` gives `.None` for both. RED: `auth_of` is unknown.
- **Done-check**: `scripts/check wire.blood 14` prints `PASS wire.blood 14 tests`.
- **Commit**: `feat(wire): read the device token before decoding a request`

### Card `device-store`

- **Goal**: create a paired device on disk and check a token against the list.
- **Files**: create `devices.blood`, `devices_tests.blood`.
- **Contract** (namespace `bssh.devices`):

  ```blood
  pub enum Error { Invalid { message: str }, Io { message: str } }
  pub fn dir_of(config_path: str) -> str
  pub fn valid_name(name: str) -> bool
  pub fn pair(dir: str, name: str) -> str needs { std.sys.Fs, std.sys.Random, std.os.Libc } fails { Error }
  pub fn authorized(dir: str, token: str) -> bool needs { std.sys.Fs }
  ```

  - `dir_of`: the text before the last `/`, or `"."` when there is no `/`.
  - `valid_name`: 1 to 32 characters, each `a-z`, `0-9` or `-`.
  - `pair` runs in this order: reject a bad name with `Invalid`; reject a name
    already in `devices.toml` with `Invalid`; `make_dir_all(dir)`; if
    `dir/devices` does not exist, `create_dir_mode(dir/devices, 448u32)`
    (0700); write `dir/devices/NAME.token` with `O_EXCL`, content the token
    plus `\n`; append `NAME = "TOKEN"\n` to `dir/devices.toml`. Return the
    token file's path. An existing token file or any other I/O failure is
    `Io`. No error message contains a token.
  - `authorized` returns false when the token is not 64 characters or the file
    is missing or unreadable. Otherwise it compares every entry with `same`,
    without stopping at the first match. A line counts only if it is exactly
    `NAME = "TOKEN"` with a valid name and a 64-character value; ignore the rest.
- **RED then GREEN**: six tests, each in its own `/tmp/bssh-devices-<random>`
  directory, removed afterwards. (1) `dir_of` for `/a/b/config.toml` and for
  `config.toml`. (2) `valid_name` accepts `pixel9` and rejects `""`, `../x`,
  `A` and 33 characters. (3) After `pair`, the file's token is authorized.
  (4) Both files have mode 0600. (5) Pairing a name twice is `Invalid` and the
  first token still works. (6) A missing file, an empty token and a wrong
  64-character token are all refused. RED: `no such file`.
- **Done-check**: `scripts/check devices.blood 6` prints `PASS devices.blood 6 tests`.
- **Commit**: `feat(devices): store paired devices and check their tokens`

### Card `pair-cli`

- **Goal**: `bssh pair --name pixel9` creates the token file without a daemon.
- **Files**: `cli.blood`, `cli_tests.blood`.
- **Contract**: add `Pair { name: str, config_path: str }` to `Command`. Syntax:
  `pair --name NAME [--config PATH]`. A missing or invalid name (use
  `bssh.devices.valid_name`) is a usage error, exit 2. Add `pair` to the
  command list in `USAGE`. `run` uses `default_config_path()` when
  `config_path` is empty, calls
  `bssh.devices.pair(bssh.devices.dir_of(path), name)`, prints only the
  returned path plus a newline on stdout and exits 0. On `Error` it prints
  `bssh: <message>` on stderr and exits 1. It never prints the token.
- **RED then GREEN**: two tests. (1) `pair --name pixel9 --config /x/c.toml`
  parses to both values. (2) `pair` and `pair --name ../x` are usage errors.
- **Done-check**: `scripts/check cli.blood 12` prints `PASS cli.blood 12 tests`.
- **Commit**: `feat(cli): add bssh pair`

### Card `daemon-auth`

- **Goal**: the daemon binds only to loopback or Tailscale and refuses
  unpaired remote callers.
- **Files**: `daemon.blood`, `daemon_tests.blood`; create `scripts/verify-auth`
  (executable).
- **Contract**:
  - Add `priv trusted: bool` to `Conn`. `accept_all` sets it from
    `same_host(fd)`; a lookup failure means untrusted.
  - In `drain_lines`, before `decode_request`, an untrusted connection calls
    `bssh.wire.auth_of(line)`. If
    `bssh.devices.authorized(bssh.devices.dir_of(d.config_path), token)` is
    false, answer
    `push_error(mut c, id or 0, "unauthorized", "device not paired")` and move
    to the next line. Check every line, not once per connection.
  - After draining, a connection whose unfinished line exceeds 1,048,576 bytes
    is closed, so a remote caller cannot grow the daemon's memory.
  - Replace `is_wildcard` with `bind_allowed(addr) -> bool`: true only for IPv4
    whose first octet is 127, or whose first octet is 100 and second is 64 to
    127 (use `ip.octets()`). Otherwise print
    `bsshd: refusing to bind outside loopback or Tailscale` and return 1.
  - Create `scripts/verify-auth` with exactly this content:

    ```bash
    #!/usr/bin/env bash
    # Prove device authorization against a real daemon on loopback.
    # A client bound to 127.0.0.2 is not the daemon's own address, so it counts as remote.
    set -euo pipefail
    case "${1:-}" in
      -h|--help) echo "usage: scripts/verify-auth   (builds bssh; prints five PASS lines)"; exit 0 ;;
      "") ;;
      *) echo "usage: scripts/verify-auth" >&2; exit 2 ;;
    esac
    cd "$(dirname "$0")/.."
    export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="${BLOOD_CC:-$PWD/scripts/cc}"
    blood build bssh.main -o build/bssh
    tmp=$(mktemp -d)
    daemon=
    cleanup() {
      if [ -n "$daemon" ]; then kill "$daemon" 2>/dev/null || true; fi
      rm -rf "$tmp"
    }
    trap cleanup EXIT
    fail() { echo "FAIL $1" >&2; exit 1; }

    port=$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')
    config="$tmp/config.toml"
    token_file=$(build/bssh pair --name pixel9 --config "$config")
    [ "$(stat -c %a "$token_file")" = 600 ] || fail "token file mode"
    echo "PASS pair writes a private token file"

    build/bssh daemon --config "$config" --listen "127.0.0.1:$port" 2>"$tmp/daemon.log" &
    daemon=$!
    for _ in $(seq 50); do
      build/bssh --server "127.0.0.1:$port" list >/dev/null 2>&1 && break
      sleep 0.1
    done
    build/bssh --server "127.0.0.1:$port" list >/dev/null || fail "local caller without a token"
    echo "PASS a local caller needs no token"

    ask() { # source address, token file or ""
      python3 - "$1" "$port" "$2" <<'PY'
    import json, socket, sys
    source, port, path = sys.argv[1], int(sys.argv[2]), sys.argv[3]
    request = {"id": 5, "type": "session.list"}
    if path:
        request["token"] = open(path).read().strip()
    s = socket.create_connection(("127.0.0.1", port), 5, (source, 0))
    s.sendall((json.dumps(request) + "\n").encode())
    print(s.makefile().readline().strip())
    PY
    }
    refused='{"id":5,"ok":false,"error":"unauthorized","message":"device not paired"}'
    [ "$(ask 127.0.0.2 "")" = "$refused" ] || fail "remote caller without a token"
    echo "PASS a remote caller without a token is refused"
    [[ "$(ask 127.0.0.2 "$token_file")" == '{"id":5,"ok":true'* ]] || fail "paired remote caller"
    echo "PASS a paired remote caller is accepted"
    : > "$tmp/devices.toml"
    [ "$(ask 127.0.0.2 "$token_file")" = "$refused" ] || fail "revoked device"
    echo "PASS a revoked device is refused"
    ```

    The block is indented for this list. Remove that four-space indent so the
    `PY` terminator starts at column one.
- **RED then GREEN**: three tests. (1) `bind_allowed` accepts loopback and
  the first two octets 100, 64 and 100, 127. (2) It rejects the wildcard,
  octets 192, 0, 2, 1, first octets 100, 63 and 100, 128, and `[::1]:1`. Build
  these with `std.sys.Ipv4Addr.from_octets([100u8, 64u8, 0u8, 1u8])` and
  `std.sys.SocketAddr.v4(ip, 1u16)`: the privacy gate blocks a dotted
  `100.x` literal in this public repository. (3) After a
  client connects, set its `Conn.trusted` to false in the test, send
  `session.new` without a token, expect `unauthorized`, and check
  `bssh.registry.list(mut d.registry)` is empty.
- **Done-check**:

  ```bash
  scripts/check daemon.blood 8 && scripts/verify-auth && scripts/verify-shells
  ```

  Expected: `PASS daemon.blood 8 tests`, then five and six PASS lines, exit 0.
- **Commit**: `feat(daemon): require a paired token from remote callers`

### Card `android-token`

- **Goal**: the Android client adds its token to every request.
- **Files**: `DaemonClient.kt` in
  `android/app/src/main/java/com/kevinmok/bssh/daemon/` and
  `DaemonClientTest.kt` in `android/app/src/test/java/com/kevinmok/bssh/daemon/`.
- **Contract**: the constructor becomes
  `DaemonClient(host: String, port: Int, token: String? = null)`, all private
  `val`s. Add this and use it for the line written in both `exchange` and
  `attach`:

  ```kotlin
  /** The request line with this device's token as its first field. */
  private fun authorized(request: String): String =
      if (token == null) request else "{\"token\":\"$token\"," + request.drop(1)
  ```

  The caller passes only a 64-character hex token, so it needs no escaping.
- **RED then GREEN**: two tests on `StubServer`. (1) With token `ab`, `list()`
  sends `{"token":"ab","id":1,"type":"session.list"}`. (2) With token `ab`,
  the line `attach` sends starts with `{"token":"ab","id":1,`. Existing tests
  stay unchanged and prove the no-token form.
- **Done-check**:

  ```bash
  (cd android && ./gradlew --offline :app:testDebugUnitTest)
  ```

  Expected: `BUILD SUCCESSFUL`.
- **Commit**: `feat(android): send the device token with every request`

### Card `android-connect`

- **Goal**: the app reads its token file and can target the Tailscale address.
- **Files**: `android/app/build.gradle.kts`,
  `android/app/src/main/AndroidManifest.xml`,
  `android/app/src/main/java/com/kevinmok/bssh/MainActivity.kt`.
- **Contract**:
  - Gradle: `val bsshHost = providers.gradleProperty("bssh.host").getOrElse("127.0.0.1")`
    above `android {`, used for `BSSH_HOST`. Commit no real address.
  - Manifest: `android:allowBackup="false"` on `<application>`, so the token
    is not copied to a cloud backup.
  - `MainActivity.onCreate` reads `File(filesDir, "device.token")`. Pass its
    trimmed text as the token only when it matches `[0-9a-f]{64}`; otherwise
    pass `null`. Never log it.
  - `showDisconnected` shows `Not paired` when the error is a
    `DaemonException` with code `unauthorized`, else `Disconnected` as now.
- **RED then GREEN**: build configuration and Activity wiring have no unit
  test here. RED: the Done-check's `grep` finds nothing before the change.
- **Done-check** (the host is a placeholder):

  ```bash
  (cd android && ./gradlew --offline -Pbssh.host=pc.invalid :app:assembleDebug) && grep -rh 'BSSH_HOST = "pc.invalid"' android/app/build/generated && (cd android && ./gradlew --offline :app:testDebugUnitTest :app:assembleDebug) && grep -rh 'BSSH_HOST = "127.0.0.1"' android/app/build/generated && grep -c 'allowBackup="false"' android/app/src/main/AndroidManifest.xml
  ```

  Expected: two `BUILD SUCCESSFUL`, one matching line per host, then `1`.
- **Commit**: `feat(android): read the paired token and take the host at build time`

### Card `readme-auth`

- **Goal**: a reader can pair, connect and revoke a phone from the README.
- **Files**: `README.md`.
- **Contract**: rewrite `## Security` to state what the daemon now enforces: the
  bind limits, a token for every remote request, local callers exempt, and
  WireGuard for encryption. State the limits too: there is no PIN yet, any
  process on the PC can control BSSH, and deleting a device's line refuses its
  next request but does not cut a stream that is already attached. Add
  `## Pair A Phone` after `## The Android Client` with these commands, marked
  as not yet run on a real Pixel 9:

  ```bash
  build/bssh pair --name pixel9
  build/bssh daemon --listen "$(tailscale ip -4):2718"
  (cd android && ./gradlew -Pbssh.host="$(tailscale ip -4)" :app:assembleDebug)
  scripts/check-android --install
  adb shell "run-as com.kevinmok.bssh sh -c 'mkdir -p files && cat > files/device.token'" < ~/.config/bssh/devices/pixel9.token
  build/bssh --server "$(tailscale ip -4):2718" list
  ```

  Add `pair` to the command table, `token` to the Protocol section,
  `scripts/verify-auth` beside `scripts/verify-shells`, and the phase 3 cards
  to the Status table. Update every sentence that still says pairing or the
  Tailscale bind is planned. Include no real tailnet address.
- **RED then GREEN**: RED: the first `grep` prints `0`.
- **Done-check**:

  ```bash
  grep -c '^## Pair A Phone' README.md && grep -c 'verify-auth' README.md && ! grep -n 'Phase 1 listens on loopback only' README.md
  ```

  Expected: `1`, then `1` or more, exit 0.
- **Commit**: `docs(readme): document pairing and the Tailscale bind`

## Progress

- [ ] `wire-auth`
- [ ] `device-store`
- [ ] `pair-cli`
- [ ] `daemon-auth`
- [ ] `android-token`
- [ ] `android-connect`
- [ ] `readme-auth`

## Evidence

- Planning, 2026-12-25: the code above passed as a throwaway module
  (`PASS probe.blood 2 tests`). A client connecting to this PC's own Tailscale
  address showed peer equal to local and not loopback. The offline Android
  build passed. `scripts/verify-auth` and the phone commands have not run.

## Final verification

The orchestrator runs this after the last card, then reports to the owner:

```bash
export PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc"
blood lint && scripts/verify-auth && scripts/verify-shells && (cd android && ./gradlew --offline :app:testDebugUnitTest :app:assembleDebug) && git status -sb
```

Ask user, needs the Pixel 9: run the README's Pair A Phone steps, turn Wi-Fi
off, and open a session over mobile data. Then delete the `pixel9` line from
`devices.toml` and confirm that a new launch shows `Not paired`.

## Risks, scope and rollback

- **PIN is not in this plan.** `plans/bssh.md` asks for a PIN plus the device
  credential, but the settled phase 3 card list has no PIN card. Keep the
  phase 3 box in `plans/bssh.md` unticked until the owner adds or drops it.
- Remote shutdown works over the protocol with a paired token. The app has no
  shutdown button.
- Orchestrator and worker are the same model, so they can share a blind spot.
  The scripted gates decide a pass. The owner should review the `daemon-auth`
  diff before using a non-loopback `--listen`.
- Anyone who can read `devices.toml` can act as the phone. It has mode 0600.
- Each card is one commit; `git revert <sha>` undoes it. Revert dependents
  first, in reverse card order.
