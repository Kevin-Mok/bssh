# Shell compatibility check

BSSH runs any shell on a pseudoterminal, so Fish and Bash must behave the same
through its one interface. `scripts/verify-shells` proves the first three rows
of the plan's Verification table for both shells and exits 0 only when every
step passes.

It builds the client, starts a daemon on a free loopback port with a
temporary config of its own, drives real Fish and Bash sessions through the
client, and shuts the daemon down. It never reads or writes
`~/.config/bssh/config.toml` or the user's real sessions, and it removes its
temporary directory when it exits.

## Run it

From the repository root:

```bash
scripts/verify-shells
```

Requirements: the Blood toolchain in `~/.blood`, `scripts/cc` (Clang 19 or
`BSSH_CLANG`), `/usr/bin/fish`, `/usr/bin/bash`, `nano`, `shuf` and a bash
with `/dev/tcp`. It needs no sudo and no arguments (`--help` explains that).

On failure it prints `FAIL <step>` with the failing command and its stderr,
stops the daemon and exits 1.

## Expected output

```text
PASS row1 fish survives default change to bash
PASS row2 fish
PASS row2 bash
PASS row3 fish
PASS row3 bash
PASS shutdown
```

Exit 0 means all six passed.

## What each row proves

| Row | Checks |
| --- | --- |
| 1 | Session A starts as Fish. The config file is rewritten to Bash, session B starts as Bash, and A keeps its pid and still accepts input. |
| 2 | In both A and B: nano opens, the help bar draws, a resize to 33x100 reaches the shell (`stty size` reports `33 100`), nano suspends and resumes with `fg`, and Ctrl-C interrupts `sleep 30`. |
| 3 | In both A and B: `cd /tmp` and `echo CWD=$(pwd)` reach the same process after every command reconnects, history replay (`--since 0`) finds `CWD=/tmp`, and the pid and `list` row are unchanged. |

Each `send` and `expect` is a separate connection, so every step also exercises
disconnect and reattach.

## Manual check

```bash
# Terminal 1: a daemon with your real config
build/bssh daemon

# Terminal 2
build/bssh new          # prints the session id, for example s1
build/bssh attach s1    # Ctrl-\ detaches and leaves the session running
```

`build/bssh list` shows the session and its pid after a detach. The daemon
reads `~/.config/bssh/config.toml`; without one it starts
`/usr/bin/fish` in `$HOME` on `127.0.0.1:2718`.

## Evidence details

- The script identifies the shell of a session with
  `/usr/bin/ps -o comm= -p PID`, using the pid from `bssh pid`. An in-shell
  `echo $0` does not work: Fish 3.7.0 has no `$0`, and interactive Bash sets
  it to the full binary path. The absolute path also avoids the user's `ps`
  alias, which this PC maps to `pass show` in both shells.
- Nano 7.2 labels its help bar `^G Help`, not `Get Help`, and its escape
  sequences split the key token from the label, so the step matches the bare
  word `Help`.
- Nano 7.2 suspends on Ctrl-T followed by Ctrl-Z; a lone Ctrl-Z only shows
  `[ To suspend, type ^T^Z ]`.
- `bssh expect --since N` returns chunks after `N`, so the next step passes
  the last matched `seq` unchanged. Passing `seq + 1` would skip the first
  new chunk, which is exactly where a fast shell reply can land.
