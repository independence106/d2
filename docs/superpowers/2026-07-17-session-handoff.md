# DinoPath — Session Handoff

> Generated 2026-07-17. Covers the full arc of the live debugging + fidelity hardening session.
> Feed this document into a new Claude Code session to restore full context.

## 1. Project Overview

**DinoPath** = a faithful 1:1 Java port of the TypeScript `minecraft-pathfinding` library (2026-rewrite branch) into a standalone **Minecraft 1.8.9 Forge client mod**.

- **Root:** `C:\Users\JasonZ\DinoPath`
- **TS Reference:** `C:\Users\JasonZ\mcpf-src`
- **Package:** `com.dino`, mod id `dinopath`
- **Build:** `JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot" && ./gradlew test`
- **Run:** `./gradlew runClient` (same JAVA_HOME)
- **Tests:** 750 tests, 0 failures
- **Key docs:**
  - `docs/superpowers/dinopath-reference-deviations.md` — tracks every intentional departure from the reference
  - `docs/superpowers/dinopath-backlog.md` — living task queue (may need recreation; see below)
  - `docs/superpowers/specs/` — feature specs (/follow, sim-ahead toggle)
  - `docs/superpowers/plans/` — implementation plans
  - `.superpowers/sdd/progress.md` — durable progress ledger (git-ignored, survives compaction)
  - `audit/` — mental model + re-audit reports
  - **Memory files** at `C:\Users\JasonZ\.claude\projects\C--Users-JasonZ\memory\`:
    - `dinopath-port.md` — project overview + build gotcha
    - `dinopath-faithful-debugging.md` — root-cause discipline
    - `dinopath-dev-conventions.md` — deviations + backlog conventions
    - `always-use-superpowers.md` — invoke superpowers skills for every task

## 2. Architecture (Mental Model)

The pathfinder has these layers, from a `/goto` command to execution:

1. **Command layer:** `DinoCmd` + `PathCommand.dispatch()` → standalone commands (`/goto`, `/esp`, `/pos`, `/cancel`, `/come`, `/mode`, `/bridge`, `/simwall`, etc.)
2. **Orchestration:** `ThePathfinder.onClientTick()` → Phase 1: A* computation (time-sliced via `ContinuousPathProducer.advance()`) → Phase 2: Path execution via `PathExecutor.tick()` (RunnerStage machine)
3. **A*:** `AStar.compute()` → `MovementHandler.getNeighbors()` → each `MovementProvider.provideMovements()` generates possible next moves with costs
4. **Providers:** `Forward`, `Diagonal`, `ForwardJump`, `ForwardDropDown`, `StraightUp`, `StraightDown`, `ParkourForward`, `ParkourDiagonal` — each checks block walkthrough, costs, corner clearance
5. **Executors:** `NewForwardExecutor` (handles Forward + Diagonal), `ForwardJumpExecutor`, `ForwardDropDownExecutor`, `StraightUpExecutor`, `StraightDownExecutor`, `ParkourForwardExecutor`, `ParkourDiagonalExecutor`, `IdleMovementExecutor`. Each has `onInit/onAlign/onTick` (sync conversion of async TS)
6. **RunnerStage machine:** IDLE → ALIGN → INIT → PERFORM → OPTIMIZE
7. **Physics:** `BotcraftPhysics.simulate()` → `moveEntityWithHeading` → collision sweep via `AABB.computeOffset*`. `BaseSimulator.simulateUntil()` drives per-tick simulation with goal/controller
8. **World:** `CacheSyncWorld` wraps live `mc.theWorld` with Guava LRU cache. `BlockInfo` classifies blocks from live MC state
9. **Controls:** `botSmartMovement` (forward/back), `botStrafeMovement` (lateral centering)
10. **Post-optimizers:** `LandStraightAheadOpt` (merge consecutive Forward/Diagonal on same Y), `DropDownOpt`, `ForwardJumpUpOpt`
11. **BotProxy:** Bridge between mineflayer physics convention and MC `EntityPlayerSP`. **Critical: yaw/pitch convention** — mineflayer yaw = π − MC rotationYaw in radians; mineflayer pitch = −MC rotationPitch.

Full mental model doc: `audit/2026-07-14-pathfinder-mental-model.md` (~5,500 words)

## 3. What This Session Did

### Phase A — P5 Plugin Completion + First Live Run
- Completed ladders, neos, bridging plugins (P5 tasks 5.1–5.14). All three plugin groups ported + registered via `ThePathfinder.setExecutor`/`addOptimizer`.
- First `runClient` → immediate crashes. Every bug was root-caused against the TS reference and fixed faithfully.

### Phase B — Live Crash Fixes (in order of discovery)
1. **World-null NPE** (`656de6d`): `BotProxy.world()` returned null at mod-init → executors captured null world. Fix: always return lazy `CacheSyncWorld` wrapper.
2. **doWaterLogic NPE** (`3b56368`): `bot.position()` null during menu ticks. Fix: player live-entity tick-gate in `ThePathfinder.onClientTick`.
3. **StubBotProxy test regression** (`0f2f74d`): stub returned shared Vec3d → sim mutated it. Fix: return fresh copies.
4. **ALIGN infinite loop** (`82dc1b3`): `AABB.collides()` used strict `<`/`>` vs TS non-strict `<=`/`>=`. Fix: changed to non-strict.
5. **Yaw convention flip** (`e932c17`): `BotProxy.yaw()`/`look()` only converted units, not convention. mineflayer_yaw = π − MC_yaw. Fix: added convention conversion.
6. **simCtx stale-null** (`b58ab37`): `ForwardJumpExecutor` passed raw `simCtx` (null pos at init). Fix: `simCtx.state.update(bot)` before use.
7. **ForwardJump inverted condition** (`f22a224`): `tick < jumpInfo.backTick` vs TS `>=`. Fix: `<` → `>=`.

### Phase C — P6 Fidelity Hardening (comprehensive audit + fixes)
- Comprehensive audit (`6f0ea22`): 46 CRITICAL divergences found via 8-agent workflow
- Fixed across 7 subsystems: executors (`4c9ac1c`), controls (`e72690f`), physics (`dd8c9c3`), orchestration (`e528d50`), world (`57822b1`), post-opt (`3c1cb5d`), core-astar (`295a5c4`)
- ~36 confirmed fixes; false positives correctly rejected

### Phase D — Wedge Protection (deviations)
Three deliberate deviations to handle single-shot compute+execute limitations:
1. **Sim-ahead wall check** (`574724e`, `a3b76c7`, `51a1528`): 1-tick `simForward` oracle. Threshold 0.06 with velocity backup. Block-type filter (skip walkthrough/climbable/liquid). Toggleable via `/simwall`.
2. **Diagonal centering-settle** (`cf1dd87`): 1–10 tick strafe-to-center after diagonal completes.
3. **Stuck-escape** (`e19f471`): progress-based, fires after 80 ticks zero-progress.

### Phase E — Collision Debug Visualization (`605d2a8`)
- `HitTracker.java`: deduplicated block-hit tracking, chat message on first hit
- `PathRenderer.java`: player boundary box (cyan), path block boxes (green/blue/red), hit highlight (red, 5-second persist)
- Wired into `checkWallImpact()`, `checkStuck()`, `isComplete()` — all gated behind `DinoDebug.enabled`

### Phase F — Deep Audit Round 1 (25 CRITICAL + fixes)
18 confirmed fixes: optimizer physics registry, start-position normalize, Goal.onFinish, ParkourForward COPY_BOT, ForwardJump cleanup guard + sprint, isInitAligned no-renormalize, water jump clear, isComplete AABB height, lookAtYaw, JumpSim AABB, BlockInfo AIR/REPLACEABLE height, DropDownOpt AABB, optimization registry settings, cI clear, graceful abort, allowExternalInfluence, StraightUp pos.y fix, closestPointOnLineSegment guard

### Phase G — Deep Audit Round 2 (12 CRITICAL remaining after fixes)
5 more fixed: CR-1/2/8/9/11. 7 remaining (see §5).

## 4. Key Files and Their State

| File | State | Notes |
|---|---|---|
| `ThePathfinder.java` | Heavily modified | onClientTick flow, goto_ normalization, cancel clears followTarget, player-gate, snapshotMappings, profiling |
| `PathExecutor.java` | Heavily modified | stuck-escape, centering-settle, sim-ahead, break suppression, scheduleRecovery deadlock fix, cI tick/settle |
| `MovementExecutor.java` | Heavily modified | checkWallImpact, checkStuck, isComplete fixes, cI lifecycle, allowExternalInfluence, deferred abort, postInitAlignToPath lookAtYaw |
| `NewForwardExecutor.java` | Heavily modified | landAlign rotation reverted (faithful), diagonal settle, cI + allowExternalInf, tickCurrentInteraction, checkDeferredAbort, checkWallImpact, checkStuck |
| `ForwardJumpExecutor.java` | Heavily modified | simCtx refresh, post-landing cleanup guard, sprint re-enable, water height, onAlign simplification, break via performInteraction |
| `BotcraftPhysics.java` | Heavily modified | real block AABBs, slipperiness map, water detection timing, velocity-damping, water gravity (still wrong), lava missing |
| `BlockInfo.java` | Modified | AIR height fix, REPLACEABLE height fix, fromBlock collision detection from addCollisionBoxesToList, loadAdditionalInfo implemented |
| `CacheSyncWorld.java` | Modified | UNLOADED CHUNK diagnostic (proven innocent), block-update invalidation |
| `BotProxy.java` | Modified | world() never null, yaw/pitch convention, getViewDir, blockAtCursor, rightClick |
| `AABB.java` | Modified | collides non-strict, intersect, expandTowards, getCenter |
| `controls-utils` files | Mostly clean | strafe minDist, leavingBlockLevel fallback, epsilon sort — all verified 1:1 in deep audit #2 |
| `LandStraightAheadOpt.java` | Modified | body-level vertices (deviation #10), wall/hole raycasts re-enabled |
| `MovementOptimizer.java` | Modified | BotcraftPhysics(World) constructor (C-01) |
| All `movements/providers/*.java` | **Clean** | Verified 1:1 faithful in both deep audits — zero divergences |
| `core/AStar.java`, `alg/*.java` | **Clean** | Verified faithful |

## 5. Remaining Work

### 5A. CRITICAL — In-Game Testing Needed
- **Sponge wall test:** The original wedge bug is NOT fully explained. Providers are clean (both deep audits confirm 1:1 faithful). World returns correct block data (unloaded-chunk theory disproven). The collision debug viz was built specifically to investigate this — launch the client with `/dinopath debug`, run `/goto` through the sponge zone, and observe: (a) which block gets the red highlight, (b) the chat message `[DinoPath] Hit block at (x,y,z)`, (c) whether the ESP's green block boxes show a path through the sponge.
- **Collision viz itself:** verify the cyan player BB, green path boxes, and red hit highlight render correctly.

### 5B. Remaining CRITICAL Divergences (deep audit #2)
These are **physics feature gaps** — the reference has behavior the port never implemented. They are low-impact for basic flat-terrain pathing but matter for water/lava/special blocks:
- **CR-3:** Water-exit jump dead stub (`BotcraftPhysics.java`)
- **CR-4:** Water gravity 4× too large (0.02 vs 0.005)
- **CR-5:** Lava detection entirely missing (no `isInLava`, no lava physics)
- **CR-6:** Ground detection architecturally different (Java re-queries world, TS uses collision outcome)
- **CR-7:** Block-effects absent (cobweb slowdown, soul sand, bubble columns)
- **CR-10:** ParkourForward sim call signatures differ from TS (needs investigation)
- **CR-12:** No `cleanupAll()` method (goal lifecycle incomplete)

### 5C. Backlog Items (recreate file if missing)
The backlog file at `docs/superpowers/dinopath-backlog.md` may have been lost during the follow-feature revert. Recreate with:
1. **Come/follow need proper state machine** (follow state leaked between commands — partially fixed but fundamentally fragile)
2. **Neo jump fix** — bot lines up but doesn't clear the wall (reverted because the fixes broke core pathfinder)
3. **Bridge — vertical-only placement** (backlog from /follow design)
4. **Path smoothing / pure-pursuit lookahead** (""static"" stair-step path appearance)

### 5D. Deviations Doc Maintenance
`docs/superpowers/dinopath-reference-deviations.md` has 10 entries. When adding new deviations, append to this file. When fixing reference gaps, they go in the progress ledger NOT in deviations.

## 6. Deleted/Re-Reverted Features
- **`/follow` + `GoalFollow`:** Implemented (`b32ee82`→`bc1cd5c`) then reverted (`574724e` reset) because the onClientTick replan check destabilized core goto. All follow code is gone from HEAD.
- **Neo jump fix:** Implemented (`fee489e`) then reverted (`4610de6`) because it broke the core pathfinder.
- **Align rotation:** Enabled (`b682cae`) then reverted (`5ffbe54`) because it caused centerline drift — the reference deliberately comments this out.

## 7. Commands Reference

**Pathfinding:**
- `/goto <x> <y> <z>` — path to a block (auto-enables debug + ESP)
- `/cancel` — stop current path
- `/pos` — print coordinates
- `/come` — one-shot path to nearest player
- `/status` — pathfinder state
- `/dinopath debug` — toggle rich logging (also enables collision viz)

**Debug/Tooling:**
- `/esp` — toggle path renderer (default on)
- `/simwall` — toggle sim-ahead wall check (default on)
- `/dinopath debug` — toggle DinoDebug logging + collision viz

**Plugins:**
- `/mode ladder` / `/mode neo` / `/mode bridge` — register plugin providers/executors
- `/bridgemode normal|godbridge|breezily` — switch bridge mode
- `/jump` / `/lookat <x> <y> <z>` / `/scaffold`

## 8. Conventions (from memory files)

- **Debug faithfully:** every fix must be verified against `mcpf-src` reference. Root-cause, never invent or bug-mask (see `dinopath-faithful-debugging.md`)
- **Log deviations:** deliberate departures from reference → `dinopath-reference-deviations.md`
- **Backlog requests:** "add this to backlog" → append to `dinopath-backlog.md`
- **Use superpowers:** invoke superpowers skills for every task — brainstorming for features, systematic-debugging for bugs, SDD for implementation (see `always-use-superpowers.md`)
- **Don't kill Java processes broadly** — the user has DinoWar bots running (see `never-kill-all-java.md`)
- **Commit fixes immediately** — uncommitted fixes can be wiped by subagent git operations
- **Full suite after every change:** never commit on compile-only; run `./gradlew test` and confirm 750/0

## 9. Quick-Start for a New Session

```bash
cd /c/Users/JasonZ/DinoPath
export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot"
./gradlew test          # confirm 750/0
./gradlew runClient     # launch the game
```

In-game:
```
/dinopath debug         # enable logging + collision viz
/goto <x> <y> <z>       # test pathfinding
/esp                     # toggle path renderer
/simwall                 # toggle sim-ahead wall check
```

Key log file (from a background `runClient` launch): the `tail` output in `C:\Users\JasonZ\AppData\Local\Temp\claude\C--Users-JasonZ\...\tasks\...output`. Grep for `[DinoPath]`, `UNLOADED CHUNK`, `Hit block`, `CancelError`, `wall impact`, `COMPUTE done`.

TS reference: `C:\Users\JasonZ\mcpf-src\src\`
Port root: `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\`
Audit reports: `C:\Users\JasonZ\DinoPath\audit\`
SDD reports: `C:\Users\JasonZ\DinoPath\.superpowers\sdd\`
