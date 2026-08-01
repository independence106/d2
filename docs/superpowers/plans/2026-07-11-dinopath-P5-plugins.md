# DinoPath P5 — Example Plugins (ladders, neos, bridging)

> **Checklist-driven implementation plan.** Each task is a checkbox `- [ ]`. Tick as completed. Tasks follow failing-test -> impl -> pass -> commit flow. After each task's commit, check the box and note the commit hash.

- [ ] **TASK INDEX** — 14 tasks (5.1–5.14)
- [ ] **5.1** Ladder providers (4) — 4 classes + helpers
- [ ] **5.2** Ladder executors (5) + AroundCorner (provider + executor) — 7 classes
- [ ] **5.3** LadderSetup registration
- [ ] **5.4** NeoProvider — 1 class
- [ ] **5.5** NeoAlignUtils — 1 class of static methods
- [ ] **5.6** NeoJumpHelper + NeoRotateUtils — 2 classes
- [ ] **5.7** NeoExecutor + NeoSetup — 2 classes
- [ ] **5.8** BridgeConfig, BridgeUtils, PathSplicer — 3 classes
- [ ] **5.9** Bridge modes (Base, Normal, GodBridge, Breezily) — 4 classes
- [ ] **5.10** BridgeExecutor — 1 class
- [ ] **5.11** BridgeOptimizer + BridgeProvider — 2 classes
- [ ] **5.12** BridgeSetup — 1 class
- [ ] **5.13** In-game command harnesses (adapt ladder.ts/neo.ts/bridge.ts)
- [ ] **5.14** Plugin DoD course — purpose-built test course + verification log

---

**Goal:** Port all three example plugin groups from `C:\Users\JasonZ\mcpf-src\examples\{ladders,neos,bridging}\` into Java under `com.dino.plugins.{ladders,neos,bridging}`, binding exactly to the P0–P4 core contract. Each plugin registers via `ThePathfinder.setExecutor`/`addOptimizer`/`dropMovement`, uses `Move.metadata` for provider-to-executor data transfer, and executes tick-sensitive rotation/placement on the real 1.8.9 client. The three plugins are the acceptance test that the core exposes correct extension points.

**Order (easiest to hardest):** Ladders (medium) -> Neos (high) -> Bridging (highest). Tasks within each group are ordered source-dependency-first (utils first, then providers, then executors, then setup).

---

## Core Dependencies: What P4 Must Provide

These are the P4 extension points these plugins call. If any are missing or underspecified in the P4 contract, they must be added before P5 work begins.

| Dependency | Used by | Notes |
|---|---|---|
| `MovementExecutor.simForward(SimOpts)` | Ladder exec, Neo exec, Bridge exec | Returns simulation context for N-tick lookahead |
| `MovementExecutor.tooLowCheck(Move)` / `getTooLowCheckY()` | Ladder exec, Neo exec | Safety check against fall damage |
| `MovementExecutor.lookAt(Vec3, boolean)` | Ladder exec | Async look (tick-driven equivalent of bot.lookAt) |
| `MovementExecutor.postInitAlignToPath(Move, ...)` | Bridge exec | Face-alignment helper |
| `MovementExecutor.isComplete(Move, ...)` | All executors | Completion detection via AABB overlap |
| `MovementExecutor.getBlockInfoRaw(Vec3)` | All executors | Quick BlockInfo lookup without movement context |
| `MovementExecutor.toPlace()` | Bridge exec | Returns pending PlaceHandler list |
| `BotProxy.rightClick()` | Bridge exec | Right-click actuation for block placement |
| `BotProxy.getViewDir()` | Bridge exec | Returns look-direction Vec3 |
| `BotProxy.blockAtCursor(double)` | NormalMode | Raytrace to find targeted block |
| `BotProxy.world().raycast(...)` | NormalMode | Block raycast for placement prediction |
| `ThePathfinder.setExecutor(Class<MovementProvider>, BuildableMoveExecutor)` | LadderSetup, NeoSetup, BridgeSetup | Core registration |
| `ThePathfinder.addOptimizer(Class<MovementProvider>, MovementOptimizer, BuildableMoveExecutor, int priority)` | BridgeSetup | Optimizer registration |
| `ThePathfinder.dropMovement(Class<MovementProvider>)` | LadderSetup | Remove default provider |
| `ParkourJumpHelper` class | Ladder exec, NeoJumpHelper | Jump simulation with findGoalVertex, simForwardMove, simJumpFromEdge, simFallOffEdge, simBackupJump, findViableBackupVertex |
| `JumpSim` class | NeoJumpHelper | Low-level jump simulation |
| `BaseSimulator.simulateUntil(...)` | NeoJumpHelper | Tick-driven simulation loop |
| `SimulationContext.fromBot(...)` / `EPhysicsCtx` equivalent | Neo exec | Physics context construction |
| `Controls.botSmartMovement` / `botStrafeMovement` | Ladder exec, Neo exec | BotProxy-level movement control |
| `AABBUtils.getPlayerAABBRaw(Vec3, double)` | LadderLandingForwardExec, Neo exec | Player AABB construction |
| `AABB.intersect(AABB)` returning `AABB` | LadderForwardExecutor | Ladder face detection |
| `AABB.expandTowards(Vec3)` | NeoAlignUtils | Yaw probe AABB |
| `AABB.toVertices()` | NeoJumpHelper | Backup vertex calculation |
| `getUnderlyingBBs(World, Vec3, double)` | Ladder exec, NeoJumpHelper | Underlying-block AABBs |

**Core gap — MovementExecutor helper methods:** The P4 interface contract `MovementExecutor` lists `// look/isLookingAt/simForward/postInitAlignToPath helpers` as a comment but does not specify exact method signatures. These plugins expect specific signatures:
- `SimulationContext simForward(int ticks)` or `SimulationContext simForward(SimOpts opts)` where `SimOpts` has `ticks`, `controls` fields
- `void lookAt(Vec3 target, boolean force)` — tick-driven gradual look
- `void postInitAlignToPath(Move m)` and `void postInitAlignToPath(Move m, LookOptions opts)` where `LookOptions` has `sprint`, `lookAt` fields
- `BlockInfo getBlockInfoRaw(Vec3 pos)` — from Movement base class

If P4 does not finalize these, P5 must add them to the contract and implement minimal stubs.

---

## Source Tree Reference

All source paths below are relative to `C:\Users\JasonZ\mcpf-src\examples\`. Line counts are approximate.

### Ladders (6 files, ~850 lines total)

| Source file | Classes | Target package |
|---|---|---|
| `ladders/ladder-movement/ladder-provider.ts` | `LadderForward`, `LadderDiagonal`, `LadderLandingForward`, `LadderLandingDiagonal` | `com.dino.plugins.ladders` |
| `ladders/ladder-movement/ladder-executor.ts` | `LadderForwardExecutor`, `LadderDiagonalExecutor`, `LadderLandingForwardExecutor`, `LadderLandingDiagonalExecutor` | `com.dino.plugins.ladders` |
| `ladders/ladder-movement/around-corner-provider.ts` | `AroundCornerDiagonal` | `com.dino.plugins.ladders` |
| `ladders/ladder-movement/around-corner-executor.ts` | `AroundCornerDiagonalExecutor` | `com.dino.plugins.ladders` |
| `ladders/ladder-movement/index.ts` | `applyLadderSetup` | `com.dino.plugins.ladders.LadderSetup` |
| `ladders/ladder.ts` | Chat command harness | adapted in task 5.13 |

### Neos (9 files, ~620 lines total)

| Source file | Classes | Target package |
|---|---|---|
| `neos/neo-movement/neo-provider.ts` | `NeoProvider` | `com.dino.plugins.neos` |
| `neos/neo-movement/neo-executor.ts` | `NeoExecutor` (+ `ParkourForwardExecutor` alias export) | `com.dino.plugins.neos` |
| `neos/neo-movement/neo-align-utils.ts` | `getNeoAlignmentTarget`, `findSafeYaw`, `collectNeoWallAABBs` etc. (static) | `com.dino.plugins.neos.NeoAlignUtils` |
| `neos/neo-movement/neo-jump-helper.ts` | `NeoJumpHelper` (+ `ParkourJumpHelper` alias export) | `com.dino.plugins.neos` |
| `neos/neo-movement/neo-rotate-utils.ts` | `stepYawTowards`, `applyNeoLook`, `desiredYawTo`, etc. | `com.dino.plugins.neos.NeoRotateUtils` |
| `neos/neo-movement/neo-optimizer.ts` | **Empty file (1 line)** — port as stub class | `com.dino.plugins.neos.NeoOptimizer` |
| `neos/neo-movement/index.ts` | Barrel exports | — |
| `neos/neo-movement/setup.ts` | `applyNeoSetup` | `com.dino.plugins.neos.NeoSetup` |
| `neos/neo.ts` | Chat command harness | adapted in task 5.13 |

### Bridging (14 files, ~1150 lines total)

| Source file | Classes | Target package |
|---|---|---|
| `bridging/bridge-movement/BridgeConfig.ts` | `BridgeConfig` interface, `DEFAULT_BRIDGE_CONFIG`, sub-configs | `com.dino.plugins.bridging` |
| `bridging/bridge-movement/BridgeUtils.ts` | `randFloat`, `shortestYawDelta`, `OptimalLineTracker`, `GodBridgeSideTracker`, `PlacementPredictor`, etc. | `com.dino.plugins.bridging` |
| `bridging/bridge-movement/PathSplicer.ts` | `PathSplicer` (static `computeSpliceEnd`) | `com.dino.plugins.bridging` |
| `bridging/bridge-movement/modes/BridgeModeBase.ts` | `BridgeModeBase` abstract, `TickContext`, `ModeTickResult` | `com.dino.plugins.bridging.modes` |
| `bridging/bridge-movement/modes/NormalMode.ts` | `NormalMode` | `com.dino.plugins.bridging.modes` |
| `bridging/bridge-movement/modes/GodBridgeMode.ts` | `GodBridgeMode` | `com.dino.plugins.bridging.modes` |
| `bridging/bridge-movement/modes/BreezilyMode.ts` | `BreezilyMode` | `com.dino.plugins.bridging.modes` |
| `bridging/bridge-movement/BridgeExecutor.ts` | `BridgeExecutor` (+ `BridgeExecutor.withConfig`) | `com.dino.plugins.bridging` |
| `bridging/bridge-movement/bridgeOptimizer.ts` | `BridgeOptimizer` | `com.dino.plugins.bridging` |
| `bridging/bridge-movement/bridgeProvider.ts` | `BridgeProvider` (no-op) | `com.dino.plugins.bridging` |
| `bridging/bridge-movement/index.ts` | `applyBridgeSetup` | `com.dino.plugins.bridging.BridgeSetup` |
| `bridging/bridge.ts` | Chat command harness | adapted in task 5.13 |

---

## Per-Task Breakdown

---

### Task 5.1 — Ladder providers (4 classes)

**Source:** `examples/ladders/ladder-movement/ladder-provider.ts` (692 lines, 4 export classes + 6 private helpers)

**Target classes under `com.dino.plugins.ladders`:**

| Java class | Source class | Description |
|---|---|---|
| `LadderForward` | `LadderForward extends MovementProvider` | Ladder-assisted parkour forward. Mirrors `ParkourForward` — checks `canForwardDropLanding`, `canForwardFlatLanding`, `canForwardTwoUpLanding`, `canForwardOneUpLanding`, each relaxed when `ladderAtX != null`. Iterates d=2..maxD (7 sprint, 4 walk), calls `pushMoveWithOptionalLadder`. |
| `LadderDiagonal` | `LadderDiagonal extends MovementProvider` | Diagonal variant. Iterates d=2..maxD + offset diagonals. `tryDiagonalLanding` with same 4 landing checks + `blockD.climbable` early return. |
| `LadderLandingForward` | `LadderLandingForward extends MovementProvider` | Variant that lands **on** the ladder block (exitPos targets ladder). `pushMoveLandingOnLadder` vs `pushMoveWithOptionalLadder`. |
| `LadderLandingDiagonal` | `LadderLandingDiagonal extends MovementProvider` | Diagonal variant of landing-on-ladder. |

**Helpers ported as package-private static methods in a `LadderUtils` class (or inlined):**
- `getLadderSupportCandidates(Vec3 landing, Vec3 dir) → Vec3[]` — generates candidate support positions around the landing
- `getLadderSupport(MovementProvider provider, Vec3 landing, Vec3 dir) → Vec3 | null` — finds the climbable block among candidates
- `pushMoveWithOptionalLadder(...)` — sets `Move.metadata.ladderSupport`
- `pushMoveLandingOnLadder(...)` — lands on ladder block itself
- `closedKey(Vec3 pos) → String` — `"x,y,z"` key

**Key porting notes:**
1. `Movement.cardinalDirs` — must be accessible (static field from `Movement` base, P3). Same for `Movement.diagonalDirs`.
2. `this.settings.jumpCost`, `this.settings.allowSprinting` — from `MovementOptions` (P3).
3. `this.getBlockInfo(node, dx, dy, dz)` — relative block info from `Movement` base: `node.x + dx, node.y + dy, node.z + dz`.
4. `move.metadata = { ...move.metadata, ladderSupport }` — must use `Move.metadata.put("ladderSupport", ladderSupport)` in Java. Map<String, Object>.
5. `Move.fromPrevious(cost, landing.offset(0.5, 0, 0.5), node, moveType)` — the standard factory call.
6. `closed.has(key)` — `Set<String>`, same pattern.
7. `flag0/flag1/flag2` tri-state closure check — `!flag0 && !flag1 && !flag2 → return`. If the target block at all 3 Y-levels is closed, no need to check further.

**Adaptation:**
- `allowOffsetDiagonals` — static boolean on `LadderDiagonal` and `LadderLandingDiagonal`. Port as `public static boolean allowOffsetDiagonals = true;`.
- `canDiagonalDropLanding` etc. accept `ladderAtX: Vec3 | null` but landing checks treat null as "no ladder support". In Java, `Vec3` parameter with null check.

**Verification:** JUnit for `getLadderSupportCandidates` — given landing Vec3 and dir Vec3, verify the 3 candidates are correct. JUnit for `closedKey` format. Provider logic (canForwardDropLanding etc.) requires mocked BlockInfo → in-game verification in task 5.14.

---

### Task 5.2 — Ladder executors (5) + AroundCorner (provider + executor)

**Sources:**
- `examples/ladders/ladder-movement/ladder-executor.ts` (485 lines, 4 classes)
- `examples/ladders/ladder-movement/around-corner-provider.ts` (189 lines, 1 class)
- `examples/ladders/ladder-movement/around-corner-executor.ts` (401 lines, 1 class)

**Target classes under `com.dino.plugins.ladders`:**

| Java class | Source class | Key aspects |
|---|---|---|
| `LadderForwardExecutor` | `LadderForwardExecutor extends MovementExecutor` | Uses `ParkourJumpHelper`. Fields: `executing`, `lockedYaw`, `backingUp`, `backupSettling`, `backupAttempted`, `backupTarget`. Methods: `_getTargetBlock`, `_getLadderSupport`, `_getTargetEyeVec`, `_getTouchingLadderFace`, `_desiredYawTo`, `_yawDeltaAbs`, `_isYawAlignedForApproach`, `_getJumpState`, `_applyExecutionControls`, `_startExecution`, `_startBackup`, `_advanceBackup`, `align`, `performInit`, `performPerTick`. |
| `LadderDiagonalExecutor` | `LadderDiagonalExecutor extends LadderForwardExecutor` | Override: `APPROACH_YAW_EPS = 0.12`, `_isYawAlignedForApproach`. |
| `LadderLandingForwardExecutor` | `LadderLandingForwardExecutor extends LadderForwardExecutor` | Override: `_getTargetBlock` returns `exitPos.offset(0,-1,0)` (same as parent but `isComplete` checks player touching ladder). `isComplete` override: checks player AABB collides with ladder block AABB and player.y >= exitPos.y - 0.2. |
| `LadderLandingDiagonalExecutor` | `LadderLandingDiagonalExecutor extends LadderLandingForwardExecutor` | Override: `APPROACH_YAW_EPS = 0.12`, `_isYawAlignedForApproach`. |
| `AroundCornerDiagonal` | `AroundCornerDiagonal extends MovementProvider` | Checks **physical** (not walkthrough) for corner walls. No ladder support metadata. Mirrors Diagonal shape but requires solid corner blocks. |
| `AroundCornerDiagonalExecutor` | `AroundCornerDiagonalExecutor extends MovementExecutor` | Parkour-like jump state machine. Simpler than LadderForwardExecutor: `canDirectJump || canJumpFromEdge || fallOffEdge || backupAttempted → startExecution`. No distinction between direct and edge jump. Uses `APPROACH_YAW_EPS = 0.12` directly. |

**Key porting notes (executor async → tick contract):**

The TS executors use `async align(...)` and `async performPerTick(...)` returning `boolean | Promise<boolean>`. In Java, these become:

```java
@Override
public TickResult onAlign(Move m, int tick, Goal<Move> goal) { ... }
@Override
public void onInit(Move m, int idx, List<Move> path) { ... }
@Override
public TickResult onTick(Move m, int tick, int idx, List<Move> path) { ... }
```

The `align` method in TS has a `while (true)` loop with `return false` (keep aligning) and `return true` (aligned). This becomes:
- `onAlign` returns `TickResult.CONTINUE` (not aligned) or `TickResult.COMPLETE` (aligned).
- The `while (true)` loop is unrolled: each tick calls `onAlign` once.

The `_queueLookAtSync` pattern (async look accumulation with `_lookAtInFlight` promise) becomes a tick-driven look state:
- `_pendingLookTarget` and `_lookAtInFlight` → a simple `Vec3 pendingLookTarget` field, consumed each tick in a `_tickLook()` helper that steps rotation toward target.

**`LookAtInFlight` adaptation:** The TS code uses `Promise<void>` chaining. In Java, this is a `boolean looking` flag + target Vec3. Each tick during alignment/performing, if `_pendingLookTarget != null`, call a helper that steps yaw/pitch toward it via `BotProxy.setYawPitch` or direct rotation mutation.

**`simForward` calls:** The executors call `this.simForward({ ticks: 1 })` and `this.simForward({ ticks: 2, controls })`. In Java, `MovementExecutor` needs a `SimulationContext simForward(SimOpts opts)` method where `SimOpts` has `ticks` (int) and optional `controls` (ControlState override).

**`_desiredYawTo`:** `Math.atan2(-dx, -dz)` — identical to `NeoRotateUtils.desiredYawTo`. Should be shared utility.

**`_yawDeltaAbs`:** Wraps delta to `[-PI, PI]`, returns `abs`. Identical to `shortestYawDelta` logic in BridgeUtils. Should be shared utility.

**AroundCorner key differences from LadderDiagonal:**
1. Checks `physical` not `walkthrough` for corner walls
2. No `ladderAtX` parameters — no ladder metadata
3. All landing checks require `ceilingClear` (no `|| ladderAtC != null` escape)
4. `canCornerDropLanding` requires `blockFrontD.physical` not `walkthrough`
5. No `blockD.climbable` guard
6. Simpler flow: no backup → startExecution; always starts execution even if cannot jump

**Verification:** In-game only (task 5.14). JUnit for `_yawDeltaAbs` and `_desiredYawTo` via shared utility class.

---

### Task 5.3 — LadderSetup

**Source:** `examples/ladders/ladder-movement/index.ts` (26 lines)

**Target:** `com.dino.plugins.ladders.LadderSetup`

**Register 5 providers → executors via `ThePathfinder.setExecutor`:**
1. `LadderForward` → `LadderForwardExecutor`
2. `LadderDiagonal` → `LadderDiagonalExecutor`
3. `LadderLandingForward` → `LadderLandingForwardExecutor`
4. `LadderLandingDiagonal` → `LadderLandingDiagonalExecutor`
5. `AroundCornerDiagonal` → `AroundCornerDiagonalExecutor`

Note: the source has commented-out `bot.pathfinder.dropMovement(ParkourDiagonal)` and `dropMovement(ParkourForward)`. In Java, keep them commented (or uncomment with a flag), as the user prefers carrying commented code.

**Signature:**
```java
public class LadderSetup {
  public static int apply(BotProxy bot, ThePathfinder pathfinder);
}
```
Returns 5 (count of registered executors).

---

### Task 5.4 — NeoProvider

**Source:** `examples/neos/neo-movement/neo-provider.ts` (112 lines)

**Target:** `com.dino.plugins.neos.NeoProvider`

**Algorithm:**
1. Check `takeoffFloor.solidFull` and not liquid
2. Check `takeoffHead.walkthrough` and `takeoffUpper.walkthrough`
3. For distance = 2..maxD (3 if sprint, 2 if not):
   - Check `landingFloor.solidFull` and not liquid, not closed
   - Check `landingFeet.walkthrough` and `landingHead.walkthrough`
   - For each step 1..distance-1: check wall blocks are solidFull at foot and head level
   - Check open sides (side blocks must be walkthrough) — `SIDE_DIRS_X = [(0,0,1), (0,0,-1)]`, `SIDE_DIRS_Z = [(1,0,0), (-1,0,0)]`
   - Determine `chosenSide` from alignment: once a side is chosen, all steps must have that side open
   - If valid, create move with `cost = 1 + jumpCost + distance*0.5`, metadata.neoSide = chosenSide
   - Landing: `landingFloor.position.offset(0.5, 1, 0.5)`

**Key types:**
- `NeoAlignmentSide` — modeled as `int` with values `-1` and `1`. Use constants: `int LEFT = -1, RIGHT = 1`.
- `SIDE_DIRS_X` and `SIDE_DIRS_Z` — static final Vec3d arrays.

**getNeoSideFromDir:** `cross = dir.x * sideDir.z - dir.z * sideDir.x; return cross >= 0 ? -1 : 1`.

**Verification:** In-game (task 5.14). The `getNeoSideFromDir` math can be JUnit tested.

---

### Task 5.5 — NeoAlignUtils

**Source:** `examples/neos/neo-movement/neo-align-utils.ts` (384 lines)

**Target:** `com.dino.plugins.neos.NeoAlignUtils` (static utility class)

**Methods to port (all public static):**

| Method | Signature | Notes |
|---|---|---|
| `getNeoOffset` | `NeoAlignmentOffsets getNeoOffset(int distance)` | `case 2 → {0.3, 0.2}`, `case 3 → {0.3, 0.2}`; throw on other. |
| `wrapRadians` | `double wrapRadians(double radians)` | `r % TWO_PI; if < 0 + TWO_PI`. **Duplicate** of `NeoRotateUtils.wrapRadians`. Unify: put in `com.dino.util.RotationUtils` and have both `NeoAlignUtils` and `NeoRotateUtils` delegate. |
| `signedRadians` | `double signedRadians(double radians)` | `wrap then if > PI subtract TWO_PI`. **Duplicate** of NeoRotateUtils. Same unification. |
| `getNeoAlignmentSide` | `int getNeoAlignmentSide(Move move)` | Returns `(int) move.metadata.get("neoSide")` or 0. |
| `getNeoAlignmentOffsets` | `NeoAlignmentOffsets getNeoAlignmentOffsets(Move move)` | Calls `getNeoOffset(dist)` where `dist = entryPos.floored().distanceTo(exitPos.floored())`. |
| `getNeoAlignmentTarget` | `Vec3d getNeoAlignmentTarget(Move move, int side)` | Computes alignment vertex. Complex logic: determines xMajor from delta, computes offset via `offsetAlignedVertex`. |
| `getNeoGoalBackVertex` | `Vec3d getNeoGoalBackVertex(Move move, Vec3d approachTarget)` | Computes back-vertex for look-at during jump. |
| `getNeoDirectYaw` | `double getNeoDirectYaw(Vec3d from, Vec3d target)` | `Math.atan2(-dx, -dz)` |
| `getNeoApproachDirection` | `{axis, sign} getNeoApproachDirection(Move move)` | Returns which axis and sign the approach is on. |
| `findSafeYaw` | `double findSafeYaw(double directYaw, YawProbe probe, NeoYawSearchOpts opts)` | Spiral search: first try direct, then step outward left/right by `probeStep` up to `maxDelta`. Uses `probe.isSafe(yaw)` callback. |
| `probeAlignYawPhysics` | `NeoYawProbeResult probeAlignYawPhysics(double yaw, YawStepFunction step, int maxTicks)` | Simulates N ticks with given yaw, returns safe if player leaves ground before horizontal collision. |
| `probeAlignYawAABB` | `NeoYawProbeResult probeAlignYawAABB(NeoAabbAlignProbeOpts opts)` | AABB-based yaw probe (no physics sim). Sweeps player AABB along look direction, checks wall collision. |
| `collectNeoWallAABBs` | `List<AABB> collectNeoWallAABBs(Move move, BlockInfoProvider getBlockInfo)` | Collects AABBs of all wall blocks between entry and exit. |
| `isNeoForwardYawSafe` | `boolean isNeoForwardYawSafe(NeoForwardYawCheck check)` | AABB-based forward yaw safety check. |
| `getNeoYawSearchDirection` | `int getNeoYawSearchDirection(Move move, int side)` | Cross-product to determine search direction hint. |

**Supporting types to port:**

```java
// Value class for NeoAlignmentOffsets
public static class NeoAlignmentOffsets {
  public final double major, minor;
}

// Interface for yaw probe (FunctionalInterface)
@FunctionalInterface
public interface YawProbe {
  NeoYawProbeResult probe(double yaw);
}

// Result class
public static class NeoYawProbeResult {
  public boolean safe;
  public String reason;   // "direct", "left", "right", "no-escape", "horizontal-collision"
  public int age;
}

// Options class
public static class NeoYawSearchOpts {
  public int probeDistance = 1;
  public double probeStep = Math.PI / 180;
  public double maxDelta = Math.PI / 3;
  public int directionHint; // 0 = none, -1 = left, 1 = right
}

// AABB probe opts
public static class NeoAabbAlignProbeOpts {
  public Vec3d origin;
  public double yaw;
  public double playerHeight;
  public List<AABB> wallBlocks;
  public double probeDistance = 1.5;
  public double inflate = 0.02;
}
```

**`offsetAlignedVertex` helper:**
```java
private static Vec3d offsetAlignedVertex(Vec3d base, Vec3d delta, boolean xMajor, int sideSign, NeoAlignmentOffsets offsets) {
  int majorSign = (xMajor ? delta.x : delta.z) >= 0 ? 1 : -1;
  if (xMajor) return base.clone().translate(-majorSign * offsets.major, 0, sideSign * offsets.minor);
  else        return base.clone().translate(sideSign * offsets.minor, 0, -majorSign * offsets.major);
}
```

**Verification — JUnit (5-8 tests):**
1. `getNeoOffset(2)` returns `{major=0.3, minor=0.2}`, `getNeoOffset(3)` same, others throw.
2. `wrapRadians`: `0→0`, `PI→PI`, `3*PI/2→-PI/2`, `-PI/4→7*PI/4`.
3. `signedRadians`: `PI/2→PI/2`, `3*PI/2→-PI/2`, `PI→PI`, `-PI/2→-PI/2`.
4. `getNeoDirectYaw`: given `from=(0,0,0), target=(1,0,0)` — verify `atan2(-1, 0)` = `-PI/2`.
5. `getNeoAlignmentTarget`: given a Move with entry=(0,0,0), exit=(2,0,0), side=-1, verify returned X/Z offsets match expected (xMajor=delta.x >= delta.z, offset = entry.x + (dx>=0?0:1) → 0, then offset: -1*0.3, side*(-1)*0.2).
6. `findSafeYaw` with mock probe: if direct is safe, return direct. If direct fails but left at -step succeeds, return left.
7. `collectNeoWallAABBs`: given Move entry=(0,0,0), exit=(3,0,0), with physical blocks at (1,0,0),(1,1,0),(2,0,0),(2,1,0), verify 4 AABBs collected.
8. `getNeoYawSearchDirection`: deterministic cross product check.

---

### Task 5.6 — NeoJumpHelper + NeoRotateUtils

**Sources:**
- `examples/neos/neo-movement/neo-jump-helper.ts` (259 lines)
- `examples/neos/neo-movement/neo-rotate-utils.ts` (39 lines)

**Target classes:**

#### `com.dino.plugins.neos.NeoRotateUtils`

Pure math, all static:

```java
public static double wrapRadians(double radians);
public static double signedRadians(double radians);
public static double desiredYawTo(Vec3d from, Vec3d target);     // atan2(-dx, -dz)
public static double desiredPitchTo(Vec3d from, Vec3d target);   // atan2(dy, groundDist)
public static double stepYawTowards(double currentYaw, double targetYaw, double maxStepRad);
public static void applyNeoLook(/*EntityState-like*/ Object state, Vec3d target, double maxYawStepRad);
```

**`stepYawTowards` logic:**
```java
double delta = signedRadians(targetYaw - currentYaw);
double step = Math.max(-maxStepRad, Math.min(maxStepRad, delta));
return wrapRadians(currentYaw + step);
```

**`applyNeoLook` adaptation:** TS source operates on `IEntityState` (physics-util interface). In Java, operates on `PlayerState` from the physics engine:
```java
Vec3d eyePos = state.pos.offset(0, state.height - 0.18, 0);
double targetYaw = desiredYawTo(eyePos, target);
state.yaw = stepYawTowards(state.yaw, targetYaw, maxYawStepRad);
state.pitch = desiredPitchTo(eyePos, target);
```

**Unification note:** `wrapRadians` and `signedRadians` are identical in `NeoAlignUtils` and `NeoRotateUtils`. Create a shared `com.dino.util.RotationUtils` that both delegate to. The NeoRotateUtils class becomes a thin wrapper (or just inline the shared utility).

#### `com.dino.plugins.neos.NeoJumpHelper`

**Constructor:** `NeoJumpHelper(BotProxy bot, World world, NeoJumpHelperOptions opts)`
- Creates internal `JumpSim` (from P2) with `new BotcraftPhysics(engine, world)`
- `maxYawStepRadPerTick` = `PI/12` default

**Methods:**

| Method | Signature | Notes |
|---|---|---|
| `findGoalVertex` | `Vec3d findGoalVertex(AABB goal)` | Same as `ParkourJumpHelper.findGoalVertex` — find closest vertex of goal AABB. |
| `findBackupVertex` | `Vec3d findBackupVertex(List<AABB> bbs, Vec3d goalVert, Vec3d orgPos)` | Find vertex farthest from goal but close to origin. Offset by sign-dir*0.3, snap shared axes. |
| `simForwardMove` | `boolean simForwardMove(Vec3d goal, Vec3d eyeTarget, boolean jump, SimulationGoal... constraints)` | Calls `_simulateNeoMove` — wraps JumpSim with gradual yaw rotation via applyNeoLook. |
| `simJumpFromEdge` | `boolean simJumpFromEdge(List<AABB> srcBBs, Vec3d goal, Vec3d eyeTarget)` | Jump from edge with complex controller: forward+sprint, jump only when player AABB leaves source. |
| `simFallOffEdge` | `boolean simFallOffEdge(Vec3d goal, Vec3d target)` | Fall-off-edge simulation with gradual yaw rotation. |
| `simBackupJump` | `boolean simBackupJump(Vec3d goal, Vec3d eyeTarget, Vec3d backupTarget, Vec3d orgPos)` | Back up then jump. Calls `simulateBackUpBeforeJump + simulateUntil`. |

**Aim controller (replaces lambda):**
```java
private Controller makeAimController(Vec3d target) {
  return (state, ticks) -> {
    NeoRotateUtils.applyNeoLook(state, target, this.maxYawStepRadPerTick);
  };
}
```

**Movement controller (replaces lambda):**
```java
private Controller makeMovementController(Vec3d goal, boolean sprint, boolean jump, int jumpAfter) {
  return (state, ticks) -> {
    state.control.set("sneak", false);
    state.control.set("jump", state.onGround && jump && ticks >= jumpAfter);
    state.control.set("sprint", sprint);
    state.control.set("forward", true);
  };
}
```

**BuildFullController:** Port the `JumpSim.buildFullController` static method chain that composes multiple controllers in sequence.

**Verification — JUnit (4-6 tests):**
1. `stepYawTowards(current=0, target=PI, max=PI/4)` — verify step is PI/4 (clamped).
2. `stepYawTowards(current=0, target=0.1, max=PI/4)` — verify step is 0.1 (not clamped).
3. `desiredYawTo(from=(0,0,0), target=(1,0,0))` — verify `-PI/2`.
4. `desiredPitchTo(from=(0,1.62,0), target=(0,2.62,0))` — verify `PI/2`.
5. `wrapRadians(3*PI)` = PI (since 3*PI % 2*PI = PI).
6. `findGoalVertex` with a simple AABB — verify closest vertex to origin is returned.

---

### Task 5.7 — NeoExecutor + NeoSetup

**Sources:**
- `examples/neos/neo-movement/neo-executor.ts` (400 lines)
- `examples/neos/neo-movement/setup.ts` (22 lines)
- `examples/neos/neo-movement/neo-optimizer.ts` (1 line, empty)

**Target classes:**

#### `com.dino.plugins.neos.NeoExecutor extends MovementExecutor`

**State fields:**
```java
private static final double ALIGN_EPS = 0.08;
private static final double ALIGN_SNEAK_EPS = 0.15;
private static final double SNEAK_SETTLE_XZ_VEL = 1e-4;
private static final int SNEAK_SETTLE_MAX_TICKS = 5;
private static final double VELOCITY_SETTLE_XZ_VEL = 1e-4;
private String phase;  // "approach", "jump", "air", "look" → enum NeoPhase
private int airTicks;
private Vec3d approachTarget;
private Vec3d backVertex;
private Double jumpYaw;
private boolean neededSneak;
private int alignSneakWaitTicks;
private Double pendingIdealYaw;
private boolean strictStrafeActive;
private List<AABB> neoWallBlocks;
private boolean waitForVelocitySettle;
```

**`onInit` (was `performInit`):**
```java
public void onInit(Move m, int idx, List<Move> path) {
  this.neededSneak = shouldSneak();
  bot.setControl("sneak", this.neededSneak);
  this.phase = "approach";
  this.airTicks = 0;
  this.approachTarget = NeoAlignUtils.getNeoAlignmentTarget(m, NeoAlignUtils.getNeoAlignmentSide(m));
  this.backVertex = null;
  this.jumpYaw = null;
  this.alignSneakWaitTicks = 0;
  this.strictStrafeActive = false;
  this.neoWallBlocks = NeoAlignUtils.collectNeoWallAABBs(m, (pos) -> getBlockInfoRaw(pos));
  
  bot.player().rotationYaw = (float) findIdealAlignYaw(m).yaw;   // direct set
  bot.player().rotationPitch = 0;
  this.pendingIdealYaw = null;
  
  bot.setControl("forward", true);     // KeyBinding toggle
  bot.setControl("sprint", true);
  bot.setControl("back", false);
}
```

**`onAlign` (was `align`):** Returns `TickResult.COMPLETE` when aligned, `CONTINUE` otherwise. Steps:
1. Get `alignTarget` from `getNeoAlignmentTarget`
2. If not position-aligned (`xzDistanceTo > ALIGN_EPS`): smart strafe toward it, sneak if needed, return `CONTINUE`
3. If waiting for velocity settle: clear controls, sneak, check xz velocity, return `CONTINUE`
4. Re-check alignment after settle
5. Handle sneak settle wait (up to `SNEAK_SETTLE_MAX_TICKS` ticks)
6. Return `COMPLETE`

**`onTick` (was `performPerTick`):** Returns `COMPLETE` when done, `CONTINUE` otherwise. State machine:

```
APPROACH:
  - shouldJumpNow(1) → true? Set phase=JUMP, jumpYaw = current yaw, setControl('jump', true)
  - If jumpYaw set: lock yaw to jumpYaw each tick
  - Return CONTINUE

JUMP:
  - Lock yaw to jumpYaw
  - Keep jump true
  - Track airTicks (onGround transitions)
  - hasClearedEntryWall(thisMove)? Set phase=LOOK, call lookAtBackVertex
  - Return CONTINUE

LOOK:
  - updateStrictStrafeState? Apply strafe toward exitPos
  - Else: lookAtBackVertex
  - Return COMPLETE when onGround
```

**Key helper methods:**

`shouldSneak(int ticks)`:
```java
ControlState ctrl = ControlState.copyBot(bot).set("sneak", false).set("jump", false);
SimulationContext ctx = simForward(ticks, ctrl);
return !ctx.state.onGround && bot.onGround() && ctx.state.pos.y < bot.position().y;
```

`shouldJumpNow(int ticks)`:
```java
ControlState ctrl = ControlState.copyBot(bot).set("forward",true).set("sprint",true)
  .set("back",false).set("left",false).set("right",false)
  .set("jump",false).set("sneak",false);
SimulationContext ctx = simForward(ticks, ctrl);
return !ctx.state.onGround;
```

`findIdealAlignYaw(Move thisMove)`:
```java
double directYaw = NeoAlignUtils.getNeoDirectYaw(bot.position(), thisMove.exitPos);
int side = NeoAlignUtils.getNeoAlignmentSide(thisMove);
int directionHint = NeoAlignUtils.getNeoYawSearchDirection(thisMove, side);
double dist = ...;  // floored distance
double maxDist = dist == 3 ? PI : 30 * DEG2RAD;
double probeStep = 0.5 * DEG2RAD;

NeoYawProbeResult directProbe = probeAlignYaw(directYaw, 12);
if (directProbe.safe && directProbe.age > 1) return directYaw;

double safeYaw = NeoAlignUtils.findSafeYaw(directYaw, (yaw) -> probeAlignYaw(yaw, 12), 
  new NeoYawSearchOpts().maxDelta(maxDist).probeStep(probeStep).directionHint(directionHint));
return safeYaw;
```

`probeAlignYaw(double yaw, int maxTicks)` — constructs ControlState with forward+sprint, copies SimulationContext from bot, sets yaw, ticks up to maxTicks:
```java
ControlState ctrl = ControlState.copyBot(bot).set("forward",true).set("sprint",true)...;
SimulationContext ctx = SimulationContext.fromBot(bot);
ctx.state.yaw = yaw;
for (int i = 0; i < maxTicks; i++) {
  simForward(1, ctrl, ctx);
  if (ctx.state.isCollidedHorizontally) return new NeoYawProbeResult(false, "horizontal-collision", i);
  if (!ctx.state.onGround) return new NeoYawProbeResult(true, "direct", i);
}
return new NeoYawProbeResult(false, "no-escape", maxTicks);
```

`lookAtBackVertex(Move thisMove)`:
```java
if (approachTarget == null) return;
this.backVertex = NeoAlignUtils.getNeoGoalBackVertex(thisMove, this.approachTarget);
Vec3d eye = bot.position().offset(0, 1.62, 0);
Vec3d delta = backVertex.minus(eye);
double yaw = Math.atan2(-delta.x, -delta.z);
double pitch = Math.atan2(delta.y, Math.sqrt(delta.x*delta.x + delta.z*delta.z));
bot.player().rotationYaw = (float) yaw;
bot.player().rotationPitch = (float) pitch;
```

`hasClearedEntryWall(Move)` / `hasClearedNeoWall(Move)` — AABB intersection checks via simForward.

**The `NeoPhase` enum:**
```java
enum NeoPhase { APPROACH, JUMP, AIR, LOOK }
```

#### `com.dino.plugins.neos.NeoOptimizer` (stub)

Empty class extending `MovementOptimizer`:
```java
public class NeoOptimizer extends MovementOptimizer {
  public NeoOptimizer(BotProxy bot, World world, MovementOptions settings) {
    super(bot, world);
  }
  // Empty — TS source is a 1-line empty file
}
```

#### `com.dino.plugins.neos.NeoSetup`

```java
public class NeoSetup {
  public static int apply(BotProxy bot, ThePathfinder pathfinder) {
    return apply(bot, pathfinder, new NeoExecutorSettings());
  }
  public static int apply(BotProxy bot, ThePathfinder pathfinder, NeoExecutorSettings settings) {
    BuildableMoveExecutor executor = (b, w, s) -> new NeoExecutor(bot, w, s, settings);
    pathfinder.setExecutor(NeoProvider.class, executor);
    return 1;
  }
}
```

Note: The TS `setup.ts` creates an anonymous class `extends NeoExecutor` that merges settings. In Java, use a lambda or an inner class:

```java
// Option A: lambda
pathfinder.setExecutor(NeoProvider.class, (b, w, s) -> {
  MovementOptions merged = new MovementOptions(s);
  merged.neoWaitForVelocitySettle = settings.neoWaitForVelocitySettle;
  return new NeoExecutor(b, w, merged);
});
```

**Verification:** In-game only (task 5.14). The individual NeoAlignUtils methods are JUnit-tested in task 5.5.

---

### Task 5.8 — BridgeConfig, BridgeUtils, PathSplicer

**Sources:**
- `examples/bridging/bridge-movement/BridgeConfig.ts` (93 lines)
- `examples/bridging/bridge-movement/BridgeUtils.ts` (337 lines)
- `examples/bridging/bridge-movement/PathSplicer.ts` (79 lines)

#### `com.dino.plugins.bridging.BridgeConfig`

All interfaces become classes or static inner classes. In Java 8, interfaces with fields are not supported, so these become top-level classes or inner classes of `BridgeConfig`.

```java
public class BridgeConfig {
  public String mode;                      // "normal", "godbridge", "breezily"
  public int elevatedBridgeThreshold;      // 20
  public int[] globalSneakMs;              // [50, 100]
  public int[] equipDelayMs;              // [0, 40]
  public int[] placementDelayMs;          // [0, 0]
  public int stallTimeoutMs;              // 400
  public RotationConfig rotation;
  public NormalModeOptions normal;
  public GodBridgeModeOptions godbridge;
  public BreezilyModeOptions breezily;
  
  public static class RotationConfig { ... }
  public static class NormalModeOptions { ... }
  public static class GodBridgeModeOptions { ... }
  public static class BreezilyModeOptions { ... }
  
  public static BridgeConfig createDefault() { ... }  // DEFAULT_BRIDGE_CONFIG
}
```

All `[number, number]` tuples become `double[2]` (or `int[2]` for ms values). `BridgeMode` is a String enum-like pattern: `public static final String MODE_NORMAL = "normal"`, etc.

**Constants for default config:**
```java
public static BridgeConfig createDefault() {
  BridgeConfig cfg = new BridgeConfig();
  cfg.mode = "normal";
  cfg.elevatedBridgeThreshold = 20;
  cfg.globalSneakMs = new int[]{50, 100};
  // ... all values from DEFAULT_BRIDGE_CONFIG
  return cfg;
}
```

#### `com.dino.plugins.bridging.BridgeUtils`

All static utility methods + inner classes:

```java
public class BridgeUtils {
  public static final double DEG2RAD = Math.PI / 180;
  public static final double RAD2DEG = 180 / Math.PI;
  
  public static double randFloat(double min, double max);     // Math.random
  public static int randInt(int min, int max);
  public static double randRangeMs(double[] range);
  public static <T> T randChoice(T[] arr);
  
  public static double wrapRadians(double r);
  public static double wrapDegrees(double d);
  public static double shortestYawDelta(double from, double to);
  public static double yawFromDir(double dx, double dz);
  public static double pitchFromDeg(double degrees);
  public static double snapTo8Dirs(double yaw);
  public static double snapTo45Deg(double deg);
  public static Vec3d dirFromYaw(double yaw);
  
  public static Double getMovementDegrees(BotProxy bot);   // returns null if no keys pressed
  public static Vec3d getHorizontalMoveDir(BotProxy bot);
  public static boolean isCloseToEdge(BotProxy bot, World world, double dirX, double dirZ, double distance);
  public static boolean isFractionallyNearEdge(BotProxy bot, double dirX, double dirZ, double margin);
}
```

**Inner class: `OptimalLineTracker`**

Stateful: tracks last N placed block positions, fits a line, provides drift correction. Key methods:
```java
public class OptimalLineTracker {
  public void trackPlacement(Vec3d blockPos);
  public Line3D getOptimalLine(BotProxy bot, World world);   // returns null if not enough data
  public Vec3d getCorrectionDir(BotProxy bot, Line3D line, double threshold);
  public void reset();
  public void seedPath(Vec3d entryPos, Vec3d exitPos);    // synthetic history before first placement
  
  public static class Line3D {
    public Vec3d origin;
    public Vec3d direction;
  }
}
```

**Inner class: `GodBridgeSideTracker`**

Tracks which side of the bridge the player is on:
```java
public class GodBridgeSideTracker {
  public void update(BotProxy bot, World world, double movingYaw);
  public double getYawOffset();           // ±PI/4 + jitter
  public void reset();
}
```

**Inner class: `PlacementPredictor`**

Records player position relative to edge for placement prediction:
```java
public class PlacementPredictor {
  public void record(Vec3d playerPos, Vec3d edgePos);
  public Vec3d average();
  public void reset();
}
```

#### `com.dino.plugins.bridging.PathSplicer`

All static utility:

```java
public class PathSplicer {
  // Walks forward from startIndex, returns last compatible index
  public static int computeSpliceEnd(World world, int startIndex, List<Move> path, int maxLook);
  
  private static Vec3d xzDir(Vec3d from, Vec3d to);
  private static boolean hasSupportAt(World world, List<Move> path, int startIndex, int idx);
}
```

**`computeSpliceEnd` algorithm:**
1. Get anchor move at `startIndex`
2. Walk forward: same y-level (exit.y and entry.y within 0.01), same `moveType.constructor`, direction dot > 0.85, no toBreak, support exists at each step
3. Return the last valid index (inclusive)

**Verification — JUnit (6-8 tests):**
1. `shortestYawDelta(0, PI)` = PI or -PI (deterministic wrap)
2. `shortestYawDelta(PI/4, 7*PI/4)` = -PI/2
3. `wrapRadians(3*PI)` = PI
4. `pitchFromDeg(78)` = `-78 * DEG2RAD`
5. `snapTo8Dirs(PI/3)` = PI/4 (snaps to nearest 45-degree)
6. **OptimalLineTracker.seedPath:** call `seedPath(entry=(10,64,10), exit=(15,64,10))`. Then `getOptimalLine` returns a line with direction ~(1,0,0) (east). Verify `getCorrectionDir` for a point at (12.5,64,10.3) returns a negative-z correction.
7. **OptimalLineTracker.trackPlacement:** Place blocks at (11,63,10), (12,63,10), (13,63,10). Verify `getOptimalLine` direction is eastward. Then drift to z=10.4 → `getCorrectionDir` should return negative-z value.
8. **PathSplicer.computeSpliceEnd:** Construct a synthetic `List<Move>` of 6 Forward moves at same Y, all with placements, no breaks. Compute splice end should return index 5. Remove placements from move 3 → splice end should return index 2.

---

### Task 5.9 — Bridge modes (Base, Normal, GodBridge, Breezily)

**Sources:** All 4 files under `examples/bridging/bridge-movement/modes/`

#### `com.dino.plugins.bridging.modes.BridgeModeBase`

```java
public abstract class BridgeModeBase {
  protected final BotProxy bot;
  protected final World world;
  protected final BridgeConfig config;
  protected final BridgeExecutor executor;
  
  public BridgeModeBase(BotProxy bot, World world, BridgeConfig config, BridgeExecutor executor);
  
  public abstract void onMoveStart(TickContext ctx);
  public abstract ModeTickResult onTick(TickContext ctx, List<Vec3d> placements);
  public abstract void onBlockPlaced(TickContext ctx);
  public abstract void onMoveEnd();
}
```

**Supporting types:**
```java
public class TickContext {
  public Move move;
  public long nowMs;
  public List<Move> path;
  public int pathIndex;
  public OptimalLineTracker lineTracker;
  public int placedThisMove;
  public int totalBlockCount;
}

public class ModeTickResult {
  public Double targetYaw;            // null = default
  public Double targetPitch;          // null = default
  public boolean useStrafe = true;
  public boolean allowPlace = false;
  public boolean wantSneak = false;
  public boolean wantJump = false;
  public boolean wantSprint = true;
  public Vec3d movementOverride;      // null = use default controls
}
```

#### `com.dino.plugins.bridging.modes.NormalMode extends BridgeModeBase`

State machine: `approach → bridge` phase. Inside bridge: sneak state machine `walking → hold → release`.

**Key methods:**
- `_getPathKind(dx, dz)` → `"straight"` or `"diagonal"`. If both |dx| and |dz| >= 0.001 and min/max ratio >= 0.7 → diagonal.
- `_getBridgeYaw(...)` → straight: `snapToNearestPrincipalDir(movingYaw - 3*PI/4)`, diagonal: `snapToNearestPrincipalDir(movingYaw - PI)` with yaw resolution.
- `_resolveDiagonalYawForTarget(baseYaw, targetBPos)` — tries small yaw nudges (±step*1..5) to find yaw where `blockAtCursor` hits targetBPos. **Uses `bot.blockAtCursor()`** — must be available via BotProxy. This temporarily sets entity yaw, checks cursor, restores yaw.
- `_wouldFallWithMovement(moveX, moveZ)` — simulates 5 ticks with movement controls, sneak=false. Returns true if would fall.
- `_atPlatformEdgeInTicks(backX, backZ, ticks)` — simulates N ticks, checks if leading edge (0.3 blocks ahead) is over air.
- `_sneakState` machine: `'walking' → 'hold' → 'release' → 'hold' ...`
- `_blockPlacedThisHold` flag prevents release without placement.

#### `com.dino.plugins.bridging.modes.GodBridgeMode extends BridgeModeBase`

- Uses `GodBridgeSideTracker` for side detection
- `_triggerLedge(ctx)`: if block count < forceSneakBelowCount → sneak. Else pick random ledge action from config: jump, sneak, stopInput, backwards.
- Non-input rotation: `atan2(-dx, -dz) + yawJitter`
- Input rotation: snap to 45°, straight → snappedRad + sideOffset + yawJitter; diagonal → movDeg + yawJitter
- Pitch: config pitchStraight / pitchDiagonal + jitter

#### `com.dino.plugins.bridging.modes.BreezilyMode extends BridgeModeBase`

- Tracks `lastAirTimeMs` — within 500ms of being airborne, applies sideways correction
- `currentEdgeDist` — random [0.45, 0.5]
- Per-tick: if not forward-pressed or sneaking, skip
- If recently airborne: check fractional position, determine sideways direction, apply `movementOverride = forward + perp * 0.6`
- Pitch: config pitchStraight / pitchDiagonal + jitter
- Yaw: movDeg * DEG2RAD + yawBias

**Verification:** In-game (task 5.14). The `_getPathKind` logic can be JUnit tested. The `DEFAULT_TICK_RESULT` is a constant — verify fields match expected defaults.

---

### Task 5.10 — BridgeExecutor

**Source:** `examples/bridging/bridge-movement/BridgeExecutor.ts` (551 lines)

**Target:** `com.dino.plugins.bridging.BridgeExecutor extends MovementExecutor`

This is the most complex class in P5. It manages the entire bridge tick: rotation, placement, movement, mode delegation, parkour handoff.

**Constructor:**
```java
public BridgeExecutor(BotProxy bot, World world, MovementOptions settings, BridgeConfig config) {
  super(bot, world, settings);
  this.bridgeConfig = mergeWithDefaults(config);
  this.mode = createMode(bridgeConfig.mode);
}

public static BuildableMoveExecutor withConfig(BridgeConfig config) {
  return (bot, world, settings) -> new BridgeExecutor(bot, world, settings, config);
}
```

**`onInit` (was `performInit`):**
```java
public void onInit(Move m, int idx, List<Move> path) {
  bot.clearControls();
  this.placedThisMove = 0;
  this.placementCooldownUntilMs = 0;
  this.stallStartMs = 0;
  this.nextPlacementDelayMs = randRangeMs(bridgeConfig.placementDelayMs);
  this.nextMouseClickMs = 0;
  refreshLerp();
  lineTracker.reset();
  this.forceStopMovementThisTick = false;
  // Suppress path reset if bridge config wants it
  
  this.elevated = shouldElevate();
  this.elevatedJumpCooldownUntilMs = 0;
  lineTracker.seedPath(m.entryPos, m.exitPos);
  
  TickContext ctx = makeCtx(m, idx, path);
  mode.onMoveStart(ctx);
}
```

**`onAlign`:**
```java
public TickResult onAlign(Move m, int tick, Goal<Move> goal) {
  if (isInWater()) {
    super.onAlign(m, tick, goal);
    bot.setControl("jump", bot.position().y < m.entryPos.y);
    return isInitAligned(m) ? COMPLETE : CONTINUE;
  }
  postInitAlignToPath(m);
  if (!bot.onGround() && bot.position().y > m.entryPos.y + 0.1) return CONTINUE;
  return isInitAligned(m) ? COMPLETE : CONTINUE;
}
```

**`onTick` (was `performPerTick`):** The core bridge tick (~180 lines of TS). Translates as:

1. Check water → handle
2. Check fall-off → CancelError if y < entryY - 3
3. Check horizontal stall → CancelError if stalled > stallTimeoutMs
4. Get pending placements from path
5. **Parkour handoff** — if remaining moves are all non-parkour, no placements pending, XZ distance to final exit <= 3:
   - Face final exit, apply forward+sprint, return COMPLETE when `isComplete(thisMove)`
6. Call `mode.onTick(ctx, wantedBlockPlacements)` → `ModeTickResult`
7. `_applyRotation(thisMove, modeResult.targetYaw, modeResult.targetPitch)`:
   - `shortestYawDelta(current, target)`, clamp to `maxTurnRadPerTick`, multiply by `_lerpYaw`
   - `bot.player().rotationYaw = current + step`
   - `bot.player().rotationPitch = current + (target - current) * _lerpPitch`
8. If `allowPlace` and cooldowns clear: `_attemptMousePlacement()`:
   - Get next `PlaceHandler`, check item, call `bot.rightClick()`, mark done, update cooldown
9. `_applyMovement(thisMove, modeResult)`:
   - If `forceStopMovementThisTick`: clear all movement, sneak=true
   - Apply jump/sneak/sprint from modeResult
   - If `movementOverride != null`: `_applyDirectionalVector(ov, useStrafe)` — decompose vector into forward/back/left/right relative to yaw
   - Else: `postInitAlignToPath(move)` for look-at behavior
10. Check `isComplete(thisMove)` → return COMPLETE

**`attemptMousePlacement` adaptation:**
```java
private PlaceHandler attemptMousePlacement(List<Move> path, int startIndex) {
  PlaceHandler place = getNextPlaceCandidate(path, startIndex);
  if (place == null) return null;
  
  // Check inventory for item — simplified: assume equipped
  // Call BotProxy.rightClick() — this triggers PlayerControllerMP.onPlayerRightClick
  bot.rightClick();
  place.setDone(true);
  return place;
}
```

**`applyRotation` adaptation:**
```java
private void applyRotation(Move move, Double targetYaw, Double targetPitch) {
  double yaw = targetYaw != null ? targetYaw : defaultYaw(move);
  double pitch = targetPitch != null ? targetPitch : defaultPitch();
  
  double dyaw = BridgeUtils.shortestYawDelta(bot.player().rotationYaw, yaw);
  double maxTurn = bridgeConfig.rotation.maxTurnRadPerTick;
  if (Math.abs(dyaw) > maxTurn) dyaw = Math.signum(dyaw) * maxTurn;
  
  double step = dyaw * this.lerpYaw;
  bot.player().rotationYaw = (float)(bot.player().rotationYaw + step);
  bot.player().rotationPitch = (float)(bot.player().rotationPitch + (pitch - bot.player().rotationPitch) * this.lerpPitch);
}
```

**`applyDirectionalVector` adaptation:**
```java
private void applyDirectionalVector(Vec3d vec, boolean useStrafe) {
  double yaw = bot.player().rotationYaw;
  double cosYaw = Math.cos(yaw);
  double sinYaw = Math.sin(yaw);
  
  double fwdDot = -sinYaw * vec.x - cosYaw * vec.z;
  double rightDot = -cosYaw * vec.x + sinYaw * vec.z;
  
  double EPS = 1e-2;
  bot.setControl("forward", fwdDot > EPS);
  bot.setControl("back", fwdDot < -EPS);
  if (useStrafe) {
    bot.setControl("left", rightDot > EPS);
    bot.setControl("right", rightDot < -EPS);
  } else {
    bot.setControl("left", false);
    bot.setControl("right", false);
  }
}
```

**Verification:** In-game (task 5.14). The `applyRotation` and `applyDirectionalVector` logical math can be JUnit tested with known inputs.

---

### Task 5.11 — BridgeOptimizer + BridgeProvider

**Sources:**
- `examples/bridging/bridge-movement/bridgeOptimizer.ts` (66 lines)
- `examples/bridging/bridge-movement/bridgeProvider.ts` (10 lines)

#### `com.dino.plugins.bridging.BridgeOptimizer extends MovementOptimizer`

```java
public class BridgeOptimizer extends MovementOptimizer {
  public BridgeOptimizer(BotProxy bot, World world, MovementOptions settings);
  
  @Override
  public int identEndOpt(int currentIndex, List<Move> path) {
    Move startMove = path.get(currentIndex);
    Class<? extends MovementProvider> startCtor = startMove.moveType.getClass();
    
    if (startCtor != Forward.class && startCtor != Diagonal.class) return currentIndex;
    if (startMove.toPlace.isEmpty()) return currentIndex;
    
    double orgY = startMove.exitPos.y;
    int lastValidIdx = currentIndex;
    
    for (int i = currentIndex + 1; i < path.size(); i++) {
      Move next = path.get(i);
      Class<?> ctor = next.moveType.getClass();
      if (ctor != Forward.class && ctor != Diagonal.class) break;
      if (next.toPlace.isEmpty()) break;
      if (Math.abs(next.exitPos.y - orgY) > 0.01 || Math.abs(next.entryPos.y - orgY) > 0.01) break;
      if (!next.toBreak.isEmpty()) break;
      lastValidIdx = i;
    }
    return lastValidIdx;
  }
}
```

#### `com.dino.plugins.bridging.BridgeProvider extends MovementProvider`

No-op provider:
```java
public class BridgeProvider extends MovementProvider {
  public BridgeProvider(BotProxy bot, World world, MovementOptions settings) {
    super(bot, world, settings);
  }
  
  @Override
  public Vec3d[] movementDirs() { return new Vec3d[0]; }
  
  @Override
  public void provideMovements(Move start, List<Move> storage, Goal<Move> goal, Set<String> closed) {
    // Intentionally empty — no neighbor generation
  }
}
```

**Verification:** JUnit for `identEndOpt`: construct a synthetic path with 5 Forward moves at same Y, first 3 with placements → `identEndOpt(0, path)` returns 2 (last valid). Add a Diagonal move → it stops at the correct boundary.

---

### Task 5.12 — BridgeSetup

**Source:** `examples/bridging/bridge-movement/index.ts` (`applyBridgeSetup`, 54 lines)

**Target:** `com.dino.plugins.bridging.BridgeSetup`

```java
public class BridgeSetup {
  public static int apply(BotProxy bot, ThePathfinder pathfinder, BridgeConfig config) {
    int count = 0;
    BuildableMoveExecutor executor = BridgeExecutor.withConfig(config);
    
    pathfinder.addOptimizer(Forward.class, BridgeOptimizer.class, executor, 150);
    count++;
    pathfinder.addOptimizer(Diagonal.class, BridgeOptimizer.class, executor, 150);
    count++;
    
    return count;
  }
}
```

Note: The TS applies `addOptimizer`, not `setExecutor`. The optimizer wraps around the Forward/Diagonal providers. BridgeProvider is registered separately if at all (it's a no-op and may not need registration).

The `BridgeExecutor.withConfig` returns a `BuildableMoveExecutor` — in Java, this is a functional interface:

```java
@FunctionalInterface
public interface BuildableMoveExecutor {
  MovementExecutor build(BotProxy bot, World world, MovementOptions settings);
}
```

Implementation returns an anonymous `BridgeExecutor` subclass or configured instance:
```java
return (bot, world, settings) -> new BridgeExecutor(bot, world, settings, config);
```

---

### Task 5.13 — In-game command harnesses

**Sources:**
- `examples/ladders/ladder.ts` (157 lines) — chat commands: tickrate, goto, control, come, cancel/stop, stick-click
- `examples/neos/neo.ts` (157 lines) — chat commands: same pattern as ladder.ts
- `examples/bridging/bridge.ts` (369 lines) — chat commands: cancel, lookat, pos, goto, come, bridge, bridgemode, inventory, scaffold, path, pathtome, therepos, placeblock, jump, stick-click

**Target:** These are adapted from mineflayer chat commands (`bot.on('chat', ...)` + `bot.chat(...)` responses) to **Forge client chat commands** executed via `/dinopath` prefix.

**Design:**
```java
// In DinoPathMod or a dedicated command handler:
@SubscribeEvent
public void onClientChat(ClientChatReceivedEvent event) {
  // Or register a ClientCommandHandler
}

// Better: register a command with Minecraft's command system
// For 1.8.9, we can use ClientCommandHandler or listen for chat messages
// that start with "/dinopath"
```

**Command tree:**
```
/dinopath goto <x> <y> <z>           → pathfinder.goto_(GoalBlock(x,y,z))
/dinopath cancel                      → pathfinder.cancel()
/dinopath come                        → pathfinder.goto_(GoalBlock(nearbyPlayer))
/dinopath pos                         → print current position
/dinopath speed <factor>              → adjust physics tick rate equivalent
/dinopath mode <ladder|neo|bridge>    → activate plugin setup
/dinopath bridge <x> <y> <z> [mode]   → applyBridgeSetup + goto
/dinopath bridgemode <mode>           → applyBridgeSetup only
/dinopath inventory                   → show inventory scaffold blocks
/dinopath scaffold                    → show scaffold block count
/dinopath jump                        → one-tick jump
/dinopath lookat <x> <y> <z>         → set rotation
```

**Implementation approach:** Register a `ClientCommandHandler` using Forge's built-in command system, or (simpler) intercept chat in `ClientChatReceivedEvent` and check for `/dinopath` prefix. The former is preferred for proper tab-completion and help text.

**Extracting position data:** The ladder.ts/neo.ts have `tickrate` and `control` commands that don't translate well. `tickrate` → ignore (Java tick rate is fixed at 20 TPS). `control` → could become `/dinopath control forward true` for debugging.

**Stick-click handler:** The TS uses `bot._client.on('animation', ...)` with entity heldItem checking for 'stick'. In Forge, this is an `AttackEntityEvent`-like hook or a Mixin into `NetHandlerPlayClient.handleAnimation`. Port as a Forge event handler if a suitable event exists, or as a mixin stub noting this is lower priority than main commands.

**Bridge-specific commands:**
- `/dinopath bridge <x> <y> <z> normal|godbridge|breezily` — activates bridge mode, applies BridgeSetup, calls goto
- `/dinopath bridgemode normal|godbridge|breezily` — switches mode without starting path

**Inventory/scaffold detection:**
```java
// BridgeUtils-style inventory scan
private int countBlocks() {
  int count = 0;
  for (int i = 0; i < 9; i++) {
    ItemStack stack = mc.thePlayer.inventory.mainInventory[i];
    if (stack != null && stack.stackSize > 0) {
      Block block = Block.getBlockFromItem(stack.getItem());
      if (BlockInfo.scaffoldingBlockItems.contains(Block.getIdFromBlock(block))) {
        count += stack.stackSize;
      }
    }
  }
  return count;
}
```

**Example chat output:**
```
mc.thePlayer.addChatMessage(new ChatComponentText("Going to 100 64 200"));
```

**Verification:** In-game execution — type each `/dinopath` subcommand and confirm behavior.

---

### Task 5.14 — Plugin DoD course

**Goal:** Build a purpose-built test course where each plugin's movement can be verified in-game, then execute each plugin's registration and movement sequence.

**Course design (creative-mode platform):**

#### Ladder course:
1. **Ladder-assisted jump:** A 3-block gap over air with a ladder at the landing edge (+1 block down, flat, +1 up, +2 up variants)
2. **Ladder climb:** A 4-block-high ladder with landing platform at top
3. **Ladder diagonal:** Diagonal ladder-assisted jump, both direct and offset
4. **Around-corner:** A 2-block corner where the bot must navigate around a solid wall
5. **Landing variants:** Ladder landing (grab ladder itself) at +1 down, flat, +1 up positions

*Expected: The bot traverses each section using ladder-assisted parkour moves, then climbs and proceeds.*

#### Neo course:
1. **Neo 2-block:** 2-wide wall block with solid sides, landing 2 blocks ahead
2. **Neo 3-block:** 3-wide wall with solid sides, landing 3 blocks ahead (sprinting required)
3. **Open side variants:** Walls with open sides on left/right only, verifying side detection
4. **Multiple segments:** Chain multiple neo moves: neo → neo → neo across a corridor

*Expected: The bot jumps over walls using the neo technique — approaches wall, aligns to open side, jumps while looking at back vertex, rotates mid-air, lands.*

#### Bridge course:
1. **Normal bridge:** 5-block gap, normal mode, scaffold blocks (dirt/cobblestone)
2. **GodBridge:** 7-block gap, godbridge mode
3. **Breezily:** 5-block gap, breezily mode
4. **Diagonal bridge:** 5-block gap at 45-degree angle
5. **Elevated bridge:** 3-block high start, 5-block gap, elevated bridge threshold

*Expected: The bot runs to the edge, places blocks beneath itself, walks across the bridge. Each mode exhibits its distinctive behavior (normal: sneak at edge, godbridge: ledge actions, breezily: sideways correction).*

**Execution steps:**
1. Build the test course using WorldEdit or a schematic
2. Stand at start position
3. `/dinopath mode ladder` → `/dinopath goto <end-of-ladder-section>`
4. Observe and record behavior
5. Repeat for neo and bridge sections

**Verification criteria:**
- Each plugin loads without errors (no ClassNotFoundException, no NPE during registration)
- Each provider/executor pair is registered via `setExecutor`/`addOptimizer`
- The pathfinder uses the plugin's providers during A* search (ladder providers appear in generated path for ladder-adjacent positions, neo providers appear near neo walls, bridge executor takes over Forward/Diagonal moves with placements)
- The executor performs the movement in-game (bot reaches the target via ladder-assisted parkour, neo wall traversal, or bridging)
- No unexpected cancellations or error states during normal operation

**Logging:** The bot should log each phase transition, alignment state, and executor decision to console for debugging.

---

## Verification Summary

| Task | JUnit | In-game | Notes |
|---|---|---|---|
| 5.1 | 2 tests (getLadderSupportCandidates, closedKey) | Yes (5.14) | Provider logic needs BlockInfo mock → harder to unit test |
| 5.2 | 1 test (yawDeltaAbs via shared util) | Yes (5.14) | Executor flow is tick-driven, needs real client |
| 5.3 | — | Yes (5.14) | Registration only |
| 5.4 | — | Yes (5.14) | Provider logic, BlockInfo-dependent |
| 5.5 | 8 tests (offset, wrap, signed, directYaw, alignTarget, findSafeYaw, collectWallAABBs, searchDirection) | Yes (5.14) | Pure math, strong JUnit coverage possible |
| 5.6 | 6 tests (stepYawTowards, desiredYawTo, desiredPitchTo, wrapRadians, signedRadians, findGoalVertex) | Yes (5.14) | Pure math + simple sim |
| 5.7 | — | Yes (5.14) | Complex executor, tick-driven |
| 5.8 | 8 tests (shortestYawDelta, wrapRadians, pitchFromDeg, snapTo8Dirs, OptimalLineTracker seedPath + trackPlacement + getCorrectionDir, PathSplicer.computeSpliceEnd) | Yes (5.14) | Pure math + stateful utils |
| 5.9 | 1 test (getPathKind) | Yes (5.14) | Mode logic deeply tied to live state |
| 5.10 | 2 tests (applyRotation math, applyDirectionalVector math) | Yes (5.14) | Core bridge tick in-game |
| 5.11 | 1 test (identEndOpt synthetic path) | Yes (5.14) | Simple path analysis |
| 5.12 | — | Yes (5.14) | Registration only |
| 5.13 | — | Yes | Command handler responds to input |
| 5.14 | — | **Primary DoD** | Full course walk-through |

**Total JUnit tests: ~29** across the utility-heavy tasks (5.5, 5.6, 5.8, 5.11). Run via:
```
cd /c/Users/JasonZ/DinoPath && ./gradlew test --tests "com.dino.plugins.*"
```

---

## Key Architectural Decisions

### 1. Unified rotation utilities

`wrapRadians`, `signedRadians`, `shortestYawDelta`, `desiredYawTo`, `stepYawTowards` are defined in 3 different source files (NeoAlignUtils, NeoRotateUtils, BridgeUtils). Create a single `com.dino.util.RotationUtils` class with all 5 methods, have each plugin's utility class delegate to it or be replaced entirely by it.

**Affected files:** `NeoAlignUtils.java`, `NeoRotateUtils.java`, `BridgeUtils.java` all import from `com.dino.util.RotationUtils` for the shared methods.

### 2. Move.metadata map access

TS `move.metadata?.ladderSupport` / `move.metadata.neoSide` → Java `(Vec3) move.metadata.get("ladderSupport")` / `(int) move.metadata.get("neoSide")`. The Move class must expose `public Map<String, Object> metadata` (already in contract §3).

Type-safety: define string constants:
```java
public static final String KEY_LADDER_SUPPORT = "ladderSupport";
public static final String KEY_NEO_SIDE = "neoSide";
```

### 3. Anonymous BuildableMoveExecutor for BridgeExecutor.withConfig

The TS creates anonymous classes at setup time. In Java, `withConfig` returns a lambda:
```java
public static BuildableMoveExecutor withConfig(BridgeConfig cfg) {
  return (bot, world, settings) -> new BridgeExecutor(bot, world, settings, cfg);
}
```

### 4. Tick-driven look vs async Promise look

All three plugins use `async align()` with `while(true)` loops and Promise-based `lookAt`. The Java translation:
- `onAlign`/`onTick` returns `CONTINUE` instead of `false`, `COMPLETE` instead of `true`
- The loop is unrolled: one iteration per tick
- Look requests become a `pendingLookTarget` Vec3d field consumed each tick via gradual rotation
- No promises, no async

### 5. `rightClick()` placement

Bridge executor's `_attemptMousePlacement` calls `(this.bot as any).rightClick()`. In Java, `BotProxy` needs:
```java
public void rightClick() {
  Minecraft mc = Minecraft.getMinecraft();
  mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld,
    mc.thePlayer.getHeldItem(), /*blockPos*/..., /*face*/..., /*hitVec*/...);
}
```

The exact position/face/hitVec for placement come from `PlaceHandler` data on the Move. The BridgeExecutor should call `place.perform(bot, this)` rather than raw rightClick — this delegates to P4's interact system.

If P4's `PlaceHandler.perform()` exists, use it. If not, BridgeExecutor needs a minimal placement implementation.

### 6. `blockAtCursor` for NormalMode diagonal yaw resolution

NormalMode._resolveDiagonalYawForTarget temporarily sets `bot.entity.yaw`, checks `bot.blockAtCursor()`, and restores yaw. Port as:
```java
double originalYaw = bot.player().rotationYaw;
try {
  for (double offset : attempts) {
    bot.player().rotationYaw = (float)(baseYaw + offset);
    // Use Minecraft's objectMouseOver for the cursor check
    MovingObjectPosition hit = mc.objectMouseOver;
    if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
      BlockPos predicted = hit.getBlockPos().offset(hit.sideHit);
      if (predicted.equals(targetBPos.toBlockPos())) return baseYaw + offset;
    }
  }
} finally {
  bot.player().rotationYaw = (float) originalYaw;
}
```

## Risk Areas

1. **Right-click timing:** Bridge placement timing is tick-sensitive. The `_attemptMousePlacement` runs in `performPerTick` and sends a right-click packet. If the timing is off, blocks may not place predictably. **Mitigation:** Use `placementCooldownUntilMs` and `nextMouseClickMs` timing guards exactly as in TS.

2. **Physics sim parity for edge detection:** `_atPlatformEdgeInTicks`, `_wouldFallWithMovement`, and `shouldSneak`/`shouldJumpNow` all depend on exact 1.8.9 physics simulation. If the P2 physics engine has any deviation from real 1.8.9, these checks will give wrong results. **Mitigation:** The golden-vector harness must cover forward movement + sneak + edge-of-block scenarios.

3. **Ladder executor backup state machine:** The backup logic (_startBackup → _advanceBackup → backup attempt → recheck) is complex and uses `_lookAtInFlight` Promise chain. Getting the tick-driven equivalent wrong will cause infinite loops. **Mitigation:** Carefully trace the state transitions and map `_lookAtInFlight` to a simple boolean + target Vec3.

4. **Diagonal yaw resolution in NormalMode:** Temporarily setting entity yaw and reading `objectMouseOver` to find the correct yaw angle is fragile — the raytrace result depends on exact player position and block geometry. **Mitigation:** Test on a course with known geometry; if it fails, fall back to the back-trace approach from the TS (checking `hit.position.distanceTo(targetBPos) === 1`).

5. **Bridge parkour handoff:** The handoff condition (within 3 blocks, no parkour moves, no placements) must be precise. Getting it wrong means the bot either places blocks when it shouldn't, or fails to hand off and places a block right at the goal. **Mitigation:** Log when handoff activates; verify `isComplete` fires correctly after handoff.

---

**End of P5 plan. Total classes to create: ~30 across 3 packages. Total JUnit tests: ~29. Primary DoD verification: in-game course walkthrough (task 5.14).**
