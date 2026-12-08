---
doc_type: postmortem
status: complete
date: 2026-12-08
version_anchor: v0.13.35 (281c010, last commit 2026-05-03)
method: 5 parallel read-only Codex investigators + Claude synthesis, live test run, runtime-log forensics, spot-verification of key claims
---

# Shadow Ascent — Post-Mortem (December 2026)

## TL;DR

**The game does not work as a campaign, and the docs say it nearly does.**
The first 15 minutes of the campaign cannot be completed as designed on the current code. The only human
playtest of that route ever recorded (v0.13.21, 2026-05-01) **failed**. Six blockers were then marked
"Fixed" in two days with no re-test. At least three of those "fixes" are still broken in code today.

Meanwhile **all 537 automated tests pass**. The tests check components in isolation. Nothing tests
the route a player actually walks.

Root cause in one sentence: **features were added and docs/versions advanced faster than anything was
verified by playing the game**. Over 6 weeks there were 546 commits, 171 version bumps and 29 plans,
with roughly 1 human playtest.

---

## 1. Where things actually stand

| Area | Docs claim | Reality (verified 2026-12-08) |
|---|---|---|
| Version | v0.13.35 | Source is v0.13.35. The root JARs the launcher runs are **v0.13.28 client / v0.13.27 server**. The public launcher.exe is **v1.1.1 (April)** and lacks the new Saves UI. |
| Build / tests | "All tests pass" | **True.** `gradlew test --rerun-tasks`: 98 suites, **537 tests, 0 failures** (core 4, shadowascent 76, server 265, client 135, procgen-lab 57). |
| G0 golden route (Act I opening) | "All 6 blockers fixed, ready for session 2" | **Never passed.** Session 1 FAILED; session 2 never run. Blockers P0-G0-04 and -06 are still broken in code. A new blocker exists (Sophia, below). |
| Roadmap M1–M5 | Complete | Component code exists. There is no end-to-end evidence any act is completable. |
| Solo ≡ co-op parity | "Campaign experience is identical" | **False.** Hosted portal travel drops XP/level/abilities/inventory. Mission return routing differs. |
| Portal travel | "Now stable" (v0.11.65) | Re-broken and re-fixed several times since. Mission return is still wrong on a fresh campaign. |
| Last activity | — | Master stopped 2026-05-03. Uncommitted START_TO_FINISH plan from 2026-05-06 re-expands scope. Worldgen branch has 1 commit (2026-06-08) of generated lab evidence only. |

**Note on folders:** `D:\indie-ninja-adventures-master (1)` is a **stale Python/Pygame v0.7.0 snapshot**
with no git and no Java. It is not the live game. The live repo is
`C:\Users\asher\OneDrive\Documents\GitHub\indie-ninja-adventures`.

---

## 2. What is broken for the player (verified, prioritised)

All items below were confirmed in code by at least one Codex investigator. Items marked ✔ were also re-checked
by hand.

### Critical — the campaign cannot progress

1. ✔ **The first mission cannot be completed by playing it.** `act1_social_grounding` requires "Say hello to Sophia".
   Sophia is spawned as a `mission_giver`. Interacting with her opens the mission board, and that branch never
   calls `onNpcTalkedTo`. The exit stays locked (`GameSimulator.java:327`, `GameScreen.java:907–920`,
   `data/missions.json:2373`). Your 2026-11-30 session log shows `act1_social_grounding exitLocked=true`.
2. ✔ **Linzi's first mission can never complete.** Its objective location `lantern_waypoint` exists only in
   `data/missions.json:2410`; no trigger is authored. The game logs this itself at startup:
   `missing authored location triggers for 5 objective(s)`. The Act I "first thinning" cutscene depends on it.
3. ✔ **Mission-return portal goes to the wrong hub on a fresh campaign.** `soloCurrentHubId` defaults to
   `"central_hub"` (`GameScreen.java:111`) and is only updated after a portal trip. The campaign starts in
   Lantern Heights. This is P0-G0-04, marked "Fixed v0.13.25".
4. **Samson's sparring arena has no exit portal.** The boss-exit override turns the exit room into a boss room,
   and portal generation only places portals in `exit` rooms (`LevelLayout.java:798–829, 1115–1136`). This is the
   original soft-lock (P0-G0-05).
5. **Samson isn't Samson.** The authored `samson_ghost` is never passed to the layout. A random boss is chosen,
   and any boss reaching ⅓ HP fires the "Samson yields" callback. Yarn node names appear as raw text in the cutscene.
6. **Mission rewards and flags are silently dropped.** Samson's completion flag and reward are not parsed. Linzi's spawn gate
   needs `samson_q1_complete`, which therefore can't be set by normal play (`MissionDefinition.java:119–137`).

### High — saves, progression, and world consistency

7. ✔ **Bosses are random across the whole game.** `BossType.fromSeed()` = `seed % 6` (`BossType.java:66`). Your
   2026-11-30 session spawned the **Act IV Time Leech Lord in the Act I home hub**. It drains the Lantern; the
   log shows Lantern → critical → **player death at ~72 seconds**.
8. **Starting any solo mission discards the player.** A fresh `GameSimulator`/`SimPlayer` is created without carrying
   health, XP, inventory, equipment or abilities (`GameScreen.java:1354–1363`).
9. **Reload rebuilds a different world.** Health, level and XP aren't saved. The mission layout isn't restored, and mission hooks
   (Samson yield) aren't re-attached. Your log shows the world built twice with NPCs moving position.
10. **Save system is fragile and silently wipes progress.** A checksum mismatch or schema change produces "starting fresh" with no
    prompt; backups exist but are never used on load (`SaveManager.java:155–226`). The launcher's Restore copies only
    `savegame.json`, not the `.sha256`, so a "successful" restore makes the next load fail. Your 2026-11-30 log:
    `Load failed: Field not found: signature — starting fresh`, and a v0.10.63 save was loaded into v0.13.
11. **Hosted (co-op) portal travel loses progress.** The server recreates the player with health/facing only
    (`ServerProtocolHandler.java:325–357`). There is also a possible thread race on the simulator's player map.

### Delivery chain

12. **What you play is not what's in the source.** The root JARs are 7 versions stale, the launcher shows the `version.json` number anyway,
    and the published launcher.exe is a different, older codebase from `launcher/launcher.py`.
13. **Host + Play / Join don't start a networked campaign.** Campaign always runs offline and ignores the server.
14. **No music.** `assets/audio/music` is absent ("all BGM silent").
15. `ninja_dash.exe` (the old Python game) is still in the repo root and was launched in your last session.

---

## 3. Why it happened (root causes)

1. **Velocity over verification.** There were 546 commits and 87 per week at peak, and 28% of them were fixes.
   `version.json` was bumped 171 times, with 235 tags. Every commit was treated as a release, so "released" carried no meaning.
2. **"Fixed" meant "code changed", not "player verified".** All six G0 blockers were closed in 48 hours by agents, with
   unit tests that bypass the real route (e.g. `CutsceneG0RouteTest` injects the Linzi completion directly).
   Session 2 was never run.
3. **Tests at the wrong level.** 537 green tests cover components. There is no automated test that starts
   a campaign and walks Tai → social grounding → Samson → return → save → reload. Green CI produced false confidence.
4. **Whack-a-mole at system seams.** Portals, multiplayer sync, collision and mission pickups were each "fixed" 4–7 times.
   The seams live in two god classes, `GameSimulator` (3,500 lines) and `GameScreen` (3,134 lines).
   Solo and server logic are duplicated, so every fix has to be made twice and usually wasn't.
5. **Scope kept expanding while the core loop was unproven.** The work included a Python→Java rewrite (Apr 4), multiplayer and
   reconnection, an engine-platform extraction, a worldgen lab, procgen integration, puzzles, and launcher tabs. After the G0
   FAIL, the next 14 releases included worldgen, puzzles and launcher UX. The final uncommitted plan
   (START_TO_FINISH) re-expands back to the full 7-act campaign.
6. **Documentation as a substitute for state.** There are 291 markdown docs and 29 plans (13 "implementing"), plus conflicting GDDs on the
   opening hub, act numbering and ending. Docs/process work touched 265 commits versus 332 for runtime code.
   CURRENT_STATE.md reads as progress, but it does not show what a player can actually do.
7. **Fragmented artifacts.** There are four repos, a launcher exe built from a different codebase, binaries committed to git, and
   a OneDrive-synced repo that needs a build-dir workaround.

## 4. What went right (worth keeping)

- The Java/Gradle build is clean, and the tests run green in ~1 minute.
- The launcher → slot → mode → Tai cutscene wiring works end to end (Codex trace, §3 of report 2).
- The `[Playtest]` structured logging is excellent: it made this post-mortem's runtime evidence possible.
- The G0 smoke-report format is the most valuable artifact in the repo. It is honest, specific, and player-facing.
- The core feel systems exist and run: stance/Yin-Yang, Lantern, Flow, awareness AI, worldgen.

---

## 5. Recommendations

### Stop
- **Feature freeze** until G0 passes. No new systems, no worldgen, no launcher tabs, no co-op.
- **Stop bumping versions per commit.** Version and tag only builds that a human has played.
- **Stop marking bugs "Fixed"** without a recorded play of the route that showed them.

### Start (in this order)
1. **Fix the 6 campaign blockers** (§2 items 1–6) plus boss selection by act (item 7). These are small, targeted changes.
2. **Write one headless end-to-end campaign test.** Drive a `GameScreen`/`GameSimulator` session through the G0 route with
   simulated input: spawn → Tai → greet 5 NPCs → exit → Samson yield → return to Lantern Heights → Linzi → save →
   reload → assert state. Make CI fail when it fails. That single test would have caught items 1–6 and 8–9.
3. **Fix save integrity.** Save health/level/XP/hub/mission layout, fall back to backups instead of starting fresh,
   prompt before wiping, and make the launcher restore copy the `.sha256` too.
4. **One build, one truth.** Stop committing JARs; the launcher runs the JARs from the latest Gradle build. Rebuild the
   launcher.exe from `launcher/launcher.py`. Delete `ninja_dash.exe` from the root.
5. **Human G0 session 2** from a clean slot via the launcher, recorded in `docs/reports/manual-runtime/`.
6. **Consolidate docs.** Keep one plan (PLAN_SHADOW_ASCENT) and archive the other 28 and the untracked START_TO_FINISH draft.
   Make CURRENT_STATE lead with "what a player can complete today".

### Later (only after G0 passes)
- Collapse the solo and server portal/mission logic into one shared transition path.
- Split `GameScreen` (mission orchestration, save, travel) and `GameSimulator`.
- Then expand to Act I completion, then Act II, gating each act on a recorded playthrough.

---

## Appendix — method and evidence

- Investigators (Codex CLI 0.174, read-only sandbox, run in parallel): reports in this folder
  - `codex-1-plan-vs-reality.md` — design consistency, milestone claims vs code, plan inventory
  - `codex-2-gameplay-path.md` — launcher → campaign → save/reload code trace
  - `codex-3-process-history.md` — git forensics, churn, versioning, branches
  - `codex-4-architecture-tests.md` — god classes, duplication, stale binaries, test quality
  - `codex-5-launcher-delivery.md` — launcher, JAR, Java discovery, save contract, CI
- Live validation (Claude): `java/gradlew.bat test --continue --rerun-tasks`, 537/537 passed.
- Runtime evidence: `user_data/logs/client.log` and the `VainAsherGamings_*_2026-11-30` log (your last session).
- Hand-verified claims: §2 items 1, 2, 3, 7, 10 (log), 12 (JAR dates).
- Not done: no live interactive play session was driven. All gameplay conclusions are from code plus your logs.
