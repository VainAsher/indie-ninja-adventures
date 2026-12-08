# Shadow Ascent post-mortem — Architecture and code health

## 1. Summary

- **VERIFIED** — At `281c010` (v0.13.35, 2026-05-03), solo and hosted play share `GameSimulator.step`, but their portal migration and mission setup differ. Hosted portal travel recreates the simulation player without transferring XP, level, abilities, or simulation inventory. `GameScreen.java:744,2284–2351`; `ServerProtocolHandler.java:325–357`; `ZoneSimulationLoop.java:308–341`.
- **VERIFIED** — The launcher can display v0.13.35 while launching tracked client and server JARs last changed at v0.13.28 and v0.13.27. `launcher/launcher.py:234–237,329–334,3542–3575`; `c2b424f`, `954b5dd`.
- **VERIFIED** — There are 98 Java test classes. All five requested gameplay areas have behavioral tests at component level. **INFERRED** — The largest coverage gap is the shipped campaign flow across those components. See the test sample below.

## 2. Findings

Java filenames below refer to their respective module source trees.

| ID | Severity | Status | Finding | Evidence |
|---|---|---|---|---|
| A1 | High | VERIFIED | Hosted portal travel removes the old `SimPlayer`. The destination tick creates a fresh one and copies only health, facing, and animation state. Solo explicitly carries progress and items. Mission-return routing also differs. Solo substitutes the origin hub, while the server uses the destination in the message and clears pickup contracts. | `ServerProtocolHandler.java:293–357`; `ZoneSimulationLoop.java:308–330`; `SimPlayer.java:191–194`; `GameScreen.java:2284–2351` |
| A2 | High | VERIFIED | Four classes concentrate unrelated responsibilities. `GameScreen` owns rendering, input, solo ticks, story, missions, saves, and travel. `GameSimulator` owns input/physics, snapshot encoding inputs, combat, loot, puzzles, and bosses. `ServerProtocolHandler` mixes connection handling, travel, trading, and mission contracts. `ZoneSimulationLoop` mixes ticks, pickup policy, hub evolution, and replication. | `GameScreen.java:593–857,1274–1460,2284`; `GameSimulator.java:715,992,2343,2745,2964,3056`; `ServerProtocolHandler.java:111,286,392,690`; `ZoneSimulationLoop.java:298,438,558,703` |
| A3 | High | VERIFIED | Mission pickup placement has separate solo and hosted implementations. Solo also rebuilds the mission world and installs Samson’s boss-yield callback. The hosted branch requests objective pickups. | `GameScreen.java:1284–1296,1354–1460`; `ZoneSimulationLoop.java:408–499` |
| A4 | High | VERIFIED | All four tracked root JARs predate HEAD. `ninja-client-all.jar` and `ninja-server-all.jar` last changed May 2 (`c2b424f`, `954b5dd`). The plain client/server JARs last changed April 12 (`9cdb396`, `113c101`). The extra `java/` fat JARs last changed April 11 (`c15e5e0`, `72b8f3c`). Root `ninja_dash.exe` exists locally with an April 11 mtime and is ignored and untracked. | `git log -1 --format='%h %as %s' -- <artifact>`; `git ls-files '*.jar' '*.exe'`; `Get-Item *.jar,*.exe`; `.gitignore:53`; HEAD `281c010` |
| A5 | Med | VERIFIED | The module graph is directional. Client and server depend on `:shadowascent`, which exposes `:core` and uses `:procgen-lab` in production. The published engine boundary still includes game-specific wire fields for Yin/Yang, stance, Flow, and Lantern. | `java/settings.gradle.kts:3`; `java/{client,server,shadowascent}/build.gradle.kts:11,9,8–9` respectively; `PlayerState.java:42–46,82–86` |
| A6 | Med | VERIFIED | Game metadata and Gradle agree on `0.13.35`. Launcher `1.8.0` is its own version and exceeds the declared minimum `1.1.0`. The launcher reads the game version from JSON and checks JAR presence independently. `min_launcher_version` has no Java or Python reader in the tracked source search. | `version.json:2–6`; `java/build.gradle.kts:78`; `launcher/launcher.py:52–57,234–237,2948–2975`; `git grep -n -w min_launcher_version -- '*.py' '*.java' '*.json'` |
| A7 | Med | VERIFIED | Save writes JSON and checksum separately. A checksum mismatch returns failure and logs “Starting fresh.” The loader does not consult the backups that the writer rotates. | `SaveManager.java:155–203,210–226,271–286` |
| A8 | Low | INFERRED | Likely unused Java types include `WorldGraphRepository`, `InventoryDatabaseLoader`, `EnemyAiProfile`, `ShadowAscentEntityTypeBootstrap`, `WorldMapRenderer`, and `RegionMapRenderer`. The bootstrap is the most consequential candidate because its Javadoc calls for startup registration. | `git grep -nE` for the six class names under `java` found only their own Java files. `ShadowAscentEntityTypeBootstrap.java:9–18`. |
| A9 | Low | VERIFIED | Zero standalone TODO, FIXME, or HACK markers in Java sources. Of 25 tracked Python files, the Tk launcher is on the play path, and Python tools run in CI and release workflows. The launcher still contains legacy EXE download and launch code. | `rg -n -i '\b(todo\|fixme\|hack)\b' java -g '*.java'` (zero matches); `git ls-files '*.py'`; `launcher/launcher.py:2982–3014,3150,3325–3348,3487–3575`; `.github/workflows/ci.yml:26,62,91–92`; `.github/workflows/release.yml:49,74` |

**Largest 25 production Java files by physical lines — VERIFIED.** Counted tracked `java/**/src/main/**/*.java` with `[IO.File]::ReadAllLines(...).Length`, including comments and blank lines.

| Rank | Class and lines | Rank | Class and lines |
|---|---|---|---|
| 1 | GameSimulator 3500 | 14 | EntityPlanner 465 |
| 2 | GameScreen 3134 | 15 | SaveManager 440 |
| 3 | LevelLayout 1364 | 16 | ChunkRenderer 432 |
| 4 | HudRenderer 942 | 17 | RoomGenerator 424 |
| 5 | AnimationRegistry 926 | 18 | InventoryRepository 411 |
| 6 | EntityRenderer 924 | 19 | WorldgenLabAnalyzer 393 |
| 7 | ZoneSimulationLoop 915 | 20 | WorldSnapshot 385 |
| 8 | ServerProtocolHandler 880 | 21 | MissionManager 360 |
| 9 | MinimapRenderer 868 | 22 | DevConsole 353 |
| 10 | BossPatternLibrary 569 | 23 | PuzzleLayer 338 |
| 11 | ZonePlanner 523 | 24 | SimBoss 337 |
| 12 | WorldGraph 480 | 25 | WorldGenerator 331 |
| 13 | CutsceneManager 480 | | |

## 3. Claims vs reality

- **VERIFIED** — “Campaign experience is identical” conflicts with portal migration and mission setup in A1/A3. “Portal travel is now stable” exceeds what the component tests exercise. `docs/CURRENT_STATE.md:51–52`.
- **VERIFIED** — The snapshot marks all six G0 blockers fixed while keeping G0 open after session 1 failed. Its “All server tests pass” statement appears under an April 19 milestone. Neither establishes HEAD’s runtime behavior. `docs/CURRENT_STATE.md:25–34,63`.

**Test inventory — VERIFIED.** Client 32, server 34, Shadow Ascent 19, procgen-lab 11, core 2. Counted `class …Test` declarations in Java sources. Ten sampled classes:

| Area | What the tests actually exercise |
|---|---|
| Portal travel | `SoloPortalTravelTest.java:44–47,65–123` invokes private travel and checks gating and retained state. `ServerProtocolHandlerMissionPickupSeedTest.java:490–508,578–599` invokes server travel and checks contract cleanup and arrival messaging. |
| Save/load | `SaveManagerRoundtripTest.java:15–85` checks in-memory data transfer. `GameScreenSaveRestoreTest.java:35–113,135–155` exercises actual restore logic through reflection with populated fixtures. |
| Cutscenes | `CutsceneManagerTest.java:130–172` exercises timers and dialogue completion. `CutsceneG0RouteTest.java:18–59,79–87,110–114` checks manifest entries and Linzi trigger order using direct router calls and a stub camera. |
| Mission state | `CampaignCriticalFlowTest.java:16–81` drives managers through fixture objectives, in-memory restore, completion, and timeout. |
| Combat | `EnemyBalanceTuningTest.java:54–76` steps an archer until its projectile damages the player. `GameSimulatorTest.java:55–79` gives limited determinism evidence by comparing enemy count and player health. |
| Shallow control | `ParallaxLayerScrollTest.java:9–24` tests a formula copied into the test itself. |

**INFERRED coverage gaps** — No meaningful end-to-end test located for portal input through zone/camera handoff and hosted progression retention, actual slot save/restart and checksum recovery, automatic Tai playback from campaign startup, live mission progression through return, or Samson combat yield through the cutscene and mission completion. The sampled tests above bypass those seams.

## 4. Open questions / what could not be determined

- Which binaries and data the owner actually launched, whether the separate release artifacts match HEAD, and whether the reported bugs reproduce there.
- Whether all tests pass at HEAD or G0 passes on a clean install. This audit ran no builds, tests, or gameplay. Dead-code candidates still need runtime reachability confirmation.

## 5. Top 3 recommendations

1. Reproduce G0 with client, server, assets, and metadata from one commit. Record artifact hashes and retire stale tracked launch binaries.
2. Add one automated first-session route through real inputs, including Tai, mission activation, Samson yield, return travel, and disk save/restart. Run the portal progression check in solo and hosted modes.
3. Extract and share portal destination resolution and player-state transfer first. Then move mission orchestration out of `GameScreen` and `ServerProtocolHandler` behind the tested flow.