# Handoff: BSSH phase 2 closed, phase 3 next

## Launch this session
- Agent/harness: OpenCode CLI
- Session id: ses_d54ce8aa1ffeQzVFmTSzeSVJv6 (OpenCode session id; title "Orchestrate BSSH build")
- Working directory: /home/kevin/coding/bssh
- Resume: `opencode -s ses_d54ce8aa1ffeQzVFmTSzeSVJv6`

## Goal and Done Criteria
Goal: finish BSSH as a Pixel 9 terminal for this PC, one verified worker card at a time.
- DC1: phase 1 Blood backend complete with a green lint gate.
- DC2: Fish and Bash proven through one interface.
- DC3: README carries real screenshots of the product.
- DC4: Android app renders a live daemon session headlessly.
- DC5: Android unit tests green offline.
- DC6: Gboard input verified on the Pixel 9.
- DC7: phase 3 Tailscale bind, pairing, PIN and shutdown implemented.
- DC8: app license decided.

## Constraints
- Public repository: run `privacy-gate check --repo /home/kevin/coding/bssh` before every push; never commit host names, user names, tokens or private paths.
- Workers never push and never edit `plans/bssh.md`; the orchestrator verifies each commit, ticks the card, records evidence and pushes.
- Blood is pinned to toolchain 0.0.22. Android is pinned to AGP 8.11.0, Kotlin 2.1.20, Gradle 8.14.3, compileSdk 36, minSdk 26.
- Daemon stays loopback-only until phase 3 pairing lands. Tests must run offline.
- Do not kill the ranger-blood `banger` worker or other unrelated processes; the bring orchestrator is already stopped.

## Decisions
- Wire protocol is newline-delimited JSON with per-client input `seq`; frames live in `wire.blood` and `android/.../daemon/Wire.kt`.
- Sessions are linear values: the registry forwards calls by id and `remove` is the only exit; closing consumes a session.
- The daemon is single-threaded: `std.sys.Poll` plus up to eight zero-timeout reads per live session per tick.
- Termux `terminal-view` and `terminal-emulator` are vendored from `v0.118.3` (Apache-2.0), with `JNI` and the stock `TerminalSession` dropped and replaced by the socket shim; no local PTY ships.
- The app creates its own session on launch and attaches to it; phase 5 adds reconnect.

## Current State
- Branch `main` clean and even with `origin/main` (HEAD after this handoff: `4e43914` plus this doc). No workers running; daemon and emulator stopped.
- Phase 1: nine cards plus `lint-clean`, all ticked with evidence in `plans/bssh.md`.
- Phase 2: seven cards, all ticked. Only the on-device Gboard row of the build order stays open.

## Evidence and Failed Attempts
- DC1 — met — `PATH="$HOME/.blood/bin:$PATH" BLOOD_CC="$PWD/scripts/cc" blood lint` → `ok: 0 lint findings`, exit 0 — plan evidence, commits `c31bb57`, `4d72b7d`.
- DC2 — met — `scripts/verify-shells` → six PASS lines, exit 0 — `docs/shell-compat.md`, commit `8f022b5`.
- DC3 — met — both asset references resolve and the orchestrator inspected the PNGs — `README.md`, `assets/`.
- DC4 — met — headless AVD plus `adb reverse` showed `session s2 pid=911497` rendering the live Fish prompt — plan evidence, `/tmp/opencode/bssh-emulator.png`.
- DC5 — met — `cd android && ./gradlew --offline :app:testDebugUnitTest :app:assembleDebug` → `BUILD SUCCESSFUL`, 46 tests — commit `da7462f`.
- DC6 — open — `scripts/check-android --launch` with no device → exit 2, `ASK USER` — recovery: attach the Pixel 9 and run `docs/gboard-check.md`.
- DC7 — open — no phase 3 card written yet — recovery: plan phase 3 in `plans/bssh.md`.
- DC8 — open — README says "Not chosen yet" — recovery: user decision.
- Failure: duplicate bring orchestrator children on this plan — Attempts: 2 child runs — Last evidence: commit `b853334` — Changed since: bring orchestrator killed 23:25 — Retry when: never; this session owns bssh.

## Artifacts
- [plans/bssh.md](plans/bssh.md): authoritative ExecPlan, evidence per card, phase 3 to be written there.
- [README.md](README.md): public surface; update it in the commit that lands each phase.
- [docs/gboard-check.md](docs/gboard-check.md): the unrun on-device checklist.
- [scripts/verify-shells](scripts/verify-shells), [scripts/check-android](scripts/check-android): the two automated gates.
- [docs/shell-compat.md](docs/shell-compat.md): how the shell proof works.

## Blockers
- DC6 — Unknown — needs the Pixel 9 attached over adb; no device is attached now.
- DC8 — Unknown — needs the user's license decision.

## Ordered Next Actions
1. Owner: user — Action: attach the Pixel 9 and run `adb devices` — Expected: one device listed — Stop if: none is attached.
2. Owner: next agent — Action: `scripts/check-android --build`, then `--install`, `--reverse`, `--launch`, then the manual steps in `docs/gboard-check.md` — Expected: each Observed column filled and Gboard commits once — Stop if: the app fails to render on the phone.
3. Owner: planner — Action: write the phase 3 cards in `plans/bssh.md` (Tailscale-only bind, pairing token store, device approval list, authenticated remote shutdown) after the user answers the pairing-flow question — Expected: decision-complete cards with done-checks — Stop if: the pairing flow is still undecided.
4. Owner: user — Action: answer the app license question — Expected: a license named in `README.md` — Stop if: undecided; leave "Not chosen yet".
