# Handoff: BSSH phase 2 closed, phase 3 next

## Launch this session
- Agent/harness: OpenCode CLI
- Session id: ses_d54ce8aa1ffeQzVFmTSzeSVJv6 (OpenCode; title "Orchestrate BSSH build")
- Working directory: /home/kevin/coding/bssh
- Resume: `opencode -s ses_d54ce8aa1ffeQzVFmTSzeSVJv6`

## Goal and Done Criteria
Goal: finish BSSH as a Pixel 9 terminal for this PC through verified worker cards.
- DC1: phase 1 Blood backend done, lint gate green.
- DC2: Fish and Bash proven through one interface.
- DC3: README carries real screenshots.
- DC4: Android app renders a live daemon session headlessly.
- DC5: Android unit tests green offline.
- DC6: Gboard verified on the Pixel 9.
- DC7: phase 3 Tailscale bind, pairing, PIN and shutdown implemented.
- DC8: app license decided.

## Constraints
- Public repo: `privacy-gate check --repo /home/kevin/coding/bssh` before every push; no host names, user names, tokens or private paths in commits.
- Workers never push and never edit `plans/bssh.md`; the orchestrator verifies, ticks, records evidence and pushes.
- Pins: Blood 0.0.22; AGP 8.11.0, Kotlin 2.1.20, Gradle 8.14.3, compileSdk 36, minSdk 26.
- Loopback-only daemon until phase 3 pairing. Tests run offline.
- Do not kill the unrelated ranger-blood `banger` worker; the bring orchestrator is already stopped.

## Decisions
- Newline-delimited JSON with per-client input `seq`; frames in `wire.blood` and `android/.../daemon/Wire.kt`.
- Sessions are linear: the registry forwards by id, `remove` is the only exit, closing consumes.
- The daemon is single-threaded: `std.sys.Poll` plus up to eight zero-timeout reads per session per tick.
- Termux view and emulator are vendored from `v0.118.3` (Apache-2.0) with `JNI` and the stock `TerminalSession` dropped for the socket shim; no local PTY ships.
- The app creates and attaches its own session; phase 5 adds reconnect.
- Pairing is a token file copied to the phone's app storage, and the repo is MIT licensed (chosen 2026-12-25).

## Current State
- `main` clean, even with `origin/main` at `c59ad5f`. No workers running; daemon and emulator stopped.
- Phase 1: ten cards ticked with evidence. Phase 2: seven cards ticked. Only the on-device Gboard row is open.

## Evidence and Failed Attempts
- DC1 met — `blood lint` → `ok: 0 lint findings` — plan evidence; commits `c31bb57`, `4d72b7d`.
- DC2 met — `scripts/verify-shells` → six PASS lines — commit `8f022b5`.
- DC3 met — asset refs resolve; both PNGs inspected — `README.md`, `assets/`.
- DC4 met — AVD plus `adb reverse` rendered `session s2 pid=911497` — plan evidence, `/tmp/opencode/bssh-emulator.png`.
- DC5 met — offline `:app:testDebugUnitTest :app:assembleDebug` → 46 tests — commit `da7462f`.
- DC6 open — `scripts/check-android --launch` with no device → exit 2 — run `docs/gboard-check.md` with the phone.
- DC7 open — no phase 3 card yet — plan phase 3.
- DC8 met — `LICENSE` is MIT and README links it — this commit.
- Failure: duplicate bring children — Attempts 2 — Last `b853334` — Changed: bring killed 23:25 — Retry: never.

## Artifacts
- [plans/bssh.md](plans/bssh.md): authoritative plan and evidence.
- [README.md](README.md): public surface; update per phase.
- [docs/gboard-check.md](docs/gboard-check.md): the unrun device checklist.
- [scripts/verify-shells](scripts/verify-shells), [scripts/check-android](scripts/check-android): the automated gates.
- [docs/shell-compat.md](docs/shell-compat.md): how the shell proof works.

## Blockers
- DC6 Unknown — the Pixel 9 must be attached over adb; none is now.
- DC8 Unknown — the user must choose a license.

## Ordered Next Actions
1. Owner: user — Action: attach the Pixel 9, run `adb devices` — Expected: one device — Stop if: none attached.
2. Owner: next agent — Action: `scripts/check-android --build`, then `--install`, `--reverse`, `--launch`, then `docs/gboard-check.md` steps — Expected: Observed columns filled, commits once — Stop if: the phone shows no terminal.
3. Owner: planner — Action: write phase 3 cards in `plans/bssh.md` (`wire-auth`, `device-store`, `pair-cli`, `daemon-auth`, `android-token`, `readme-auth`) per the settled token-file decisions — Expected: decision-complete cards — Stop if: the auth rules are unclear.
4. Owner: user — Action: attach the Pixel 9 for DC6 when convenient — Expected: one `adb devices` entry — Stop if: none attached.
