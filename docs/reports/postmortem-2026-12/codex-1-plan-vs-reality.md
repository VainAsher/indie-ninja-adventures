## 1. Summary

- **VERIFIED.** Shadow Ascent is intended to be a seven-act, single-player-first ninja Metroidvania. Aen’s evolving home, Yin/Yang companions and combat stances, and Linzi’s gradual isolation of Aen connect the story to play. Optional co-op sits behind the solo campaign in the current roadmap. `docs/ROADMAP.md:16–20`, `docs/plans/implementing/PLAN_SHADOW_ASCENT.md:18–39,53–62`
- **VERIFIED.** Zero documented human passes of the full G0 route. The named tester failed on v0.13.21. A v0.13.1 report marked PASS covers a shorter smoke checklist. The five-record signoff remains open. `docs/reports/manual-runtime/g0-v0.13.21-session-1.md:4–17`, `docs/reports/manual-runtime/manual-20260428-190000/smoke.txt:4–16`, `docs/ROADMAP.md:62`
- **VERIFIED.** v0.13.35 still has a concrete campaign progression defect in the source: Linzi’s first mission requires `lantern_waypoint`, which has no authored trigger mapping. Completing that mission is the trigger for the first hub-thinning cutscene. `data/missions.json:2399–2411`, `GameScreen.java:1715–1728`, `data/cutscenes/act1_first_thinning.json:8–10`

## 2. Findings

| ID | Severity | VERIFIED/INFERRED | Finding | Evidence |
|---|---|---|---|---|
| F1 | Critical | VERIFIED | G0 lacks a full-route pass. The May 1 tester reached a Samson soft-lock and could not finish the Linzi sequence. The April 28 smoke PASS records NPC interaction and save/reload, with no Linzi mission completion or post-Linzi hub change. | `g0-v0.13.21-session-1.md:25–47`, `manual-20260428-190000/smoke.txt:8–16`, `g0-v0.13.5-signoff.md:161–171` |
| F2 | Critical | VERIFIED | Linzi’s sole mission objective has no contact volume through the normal waypoint path. A repository search for `lantern_waypoint` returned only the mission definition and changelog. The client logs and skips an unmapped objective. G0 step 10 permits merely beginning the mission, while step 12 expects a hub change and the authored thinning cutscene triggers on completion. | `data/missions.json:2406–2411`, `GameScreen.java:477–478,1715–1728`, `docs/PLAYABLE_TRUTH.md:39–43`, `data/cutscenes/act1_first_thinning.json:8–10` |
| F3 | High | VERIFIED | The four-quest prerequisite exists for mission-board availability. The separate NPC spawn filter runs after initial save restoration only. Mission rebuilds and portal arrivals create fresh simulations without reapplying it. | `data/missions.json:2419`, `GameScreen.java:269–278,550–555,1354–1361,2013–2066,2328–2331`, `GameSimulator.java:269–271` |
| F4 | High | VERIFIED | The mission-return branch uses `soloCurrentHubId`, initially `central_hub`. Fresh campaign initialization builds `lantern_heights` without setting that field. The return branch therefore starts from the wrong origin ID on a clean run before any prior portal travel. | `GameScreen.java:111,1997–1999,2013–2066,2289–2300,2363` |
| F5 | Med | VERIFIED | The product documents disagree on opening hub, act numbering, and ending. The GDD names Bamboo Courtyard and places the Fall in Act II. The narrative foundation opens in Lantern Heights in Act 0 and puts the Siren loss in Act 1. The GDD tagline promises reclamation, while its ending and the implementation plan describe living with loss. | `docs/GDD.md:39,258,316–328,1450–1459`, `docs/GDD_NARRATIVE_FOUNDATION.md:80–97`, `PLAN_SHADOW_ASCENT.md:35–39` |
| F6 | High | VERIFIED | Scope expanded while G0 remained open. Sandbox was retired from the selector, Arcade stayed player-facing despite the proposed Trials direction, and co-op accumulated server, reconnect, and persistence work. The engine plan pursued reusable tooling. After the G0 failure, releases added worldgen tooling and runtime integration, Echo puzzles, and launcher slot/Saves-tab work before recording another formal run. | `ModeSelectScreen.java:18–35`, `PLAN_SHADOW_ASCENT.md:31–33,72–79`, `PLAN_MULTIPLAYER_HOTJOIN_RECONNECT_PERSISTENCE.md:8–11`, `PLAN_ENGINE_PLATFORM.md:8–10,93–157`, `b5e3fbc`, `b3c13ed`, `571c885`, `bbd5a48`, `281c010` |

## 3. Claims vs reality

**Gates.** The tracked roadmap marks M1–M5 complete for foundation, offline solo, hub evolution, Yin/Yang and Lantern, and bosses. M0, M6 Echo, and M7 narrative remain in progress. M8 covers polish. The implementation plan checks P0-01–09, keeps G0/P0-10 open, and leaves P1 tuning and P2 release signoff open. The untracked `START_TO_FINISH_GAME_PLAN.md` reuses M0–M3 for first-session evidence, campaign spine, emotional mechanics, and release readiness. Its full-campaign goal fits the roadmap’s vision, while its proposal to continue campaign work creates a sequencing conflict with the tracked freeze. M0 has direct failure evidence. M1–M3 in the untracked plan have no demonstrated campaign-wide acceptance here. `docs/ROADMAP.md:45–154`, `PLAN_SHADOW_ASCENT.md:997–1068`, `docs/START_TO_FINISH_GAME_PLAN.md:96–124,140–147`, `git status --short`

**Java spot-checks.** VERIFIED describes what the source or test exercises. Runtime outcomes remain unverified by this review.

| Done claim | What the code or test establishes |
|---|---|
| G0-01 hub identity | HUD identity is wired. Lantern Heights’ label is always `At Dawn`, including for a route that expects twilight. `GameScreen.java:281–287,992` |
| G0-02 Tai auto-start | Solo startup dispatches the campaign-start event. The authored opening subscribes to it. `GameScreen.java:550–556`, `data/cutscenes/act1_aen_of_lantern_heights.json:8–10` |
| G0-03 social grounding | The opening cutscene completion callback starts the mission. `GameScreen.java:512–519` |
| G0-04 return portal | The return branch exists with the clean-start origin mismatch in F4. `GameScreen.java:2289–2300` |
| G0-05 Samson yield | One-third-HP logic and a solo callback lead to a completion cutscene. `GameSimulator.java:3191`, `GameScreen.java:513–518,1288–1293`, `data/cutscenes/samson_sparring_complete.json:8–12` |
| G0-06 Linzi gating | Four prerequisites are authored. Spawn enforcement is incomplete across world rebuilds, and the waypoint remains unmapped. F2–F3. |
| P0-02/03 objectives and exit | A synthetic mission test exercises progress, exit lock/unlock, and completion. The claimed 30/30 threshold lacks verification, and F2 provides a current counterexample for authored content. `CampaignCriticalFlowTest.java:16–81`, `PLAN_SHADOW_ASCENT.md:998–999` |
| P0-05 save/load parity | The round-trip test asserts active mission, objective counters, and act restoration. Full released-game save continuity remains unverified. `CampaignCriticalFlowTest.java:16–64`, `SaveData.java:182` |
| P0-06 scripted loss | Server broadcast, network receipt, and solo signal handling exist. Full co-op story parity remains unverified. `ZoneSimulationLoop.java:343–344`, `NetworkClientThread.java:183`, `GameScreen.java:603–606,745–746` |
| Cutscene G0 integration | The test injects Linzi interaction and mission completion directly. It exercises cutscene order and flags while bypassing navigation, mission acceptance, and the waypoint. `CutsceneG0RouteTest.java:31–59` |

**Plan inventory.** VERIFIED from `Get-ChildItem -Recurse -File docs/plans | Group-Object {$_.Directory.Name}`. There are **29 files** under `docs/plans/`, with **13 implementing, 8 developing, 8 completed**. The index links 20. One implementing entry explicitly retires itself, and the layered generator is reported complete while still filed under implementing. At least one current sequencing conflict is documented above. The true active and abandoned counts are indeterminate from these labels. The untracked campaign plan and three `docs/superpowers/plans/` files sit outside the 29. `docs/INDEX.md:27–51`, `PLAN_PYGAME_EXTRACTION.md:10–16`, `docs/CURRENT_STATE.md:145–151`, `rg --files docs`

- **Implementing:** Shadow Ascent, Cutscene Manager, Engine Platform, Pygame Extraction, Procgen Lab, Layered Hybrid World Generator, World Geometry Rules, Worldgen Vision Execution, Worldgen Runtime Adoption, Room Template Variants, Room Template Geometry Cleanup, Room Template Catalog Validation, Room Structure Rules.
- **Developing:** Animation Pipeline, Workflow-Aligned Improvement Checklist, Enemy Animation, Development Continuation, Code Review and Cleanup, Animation Integration, Render Gap, Performance Optimisation.
- **Completed:** Remote Player Animation Sync, Remote Ghost Smoothing v2, Visual World System, Phase 3 Authoritative Server, N4/L2, Multiplayer Hot-Join/Reconnect/Persistence, Launcher Enhancement, Java Systems Docs Rewrite brief.

## 4. Open questions

- Whether anyone completed G0 outside the repository, or retested the six fixes on a packaged build. `git log --all --oneline -- docs/reports/manual-runtime` shows `b5e3fbc` as the latest report-history commit.
- Whether a player can traverse and resume every act through the ending. The source maps hub states through Act VI, and full narrative remains in progress. This review used source and records only, with no build or live playtest. `StoryManager.java:195–205`, `docs/ROADMAP.md:142`

## 5. Top 3 recommendations

1. Fix the Linzi waypoint, reapply NPC gating on world rebuilds, and preserve the actual launch hub for mission returns. Align G0 step 10 with the completion event required for step 12.
2. Run the full route from clean slots on one packaged version. Capture five first-session records with first failure, Linzi completion, observed hub change, and relaunch persistence.
3. Adopt one milestone numbering scheme and one campaign execution plan. Give every side plan an explicit disposition and require a demonstrated campaign blocker before admitting side work ahead of G0.