# Speed & Smoothness — Sprint-Jump Walking + Turn Anticipation

**Status:** Approved 2026-07-31
**Intent:** recorded in `docs/BACKLOG.md` → "Execution-fidelity goals" §2.

## Problem (grounded in current code)

1. **No turn anticipation + low rotation cap.** `WalkExecutor.onTick` aims only
   at the *current* move's `exit` (`WalkExecutor.java:22`), never reads
   `path.moves.get(index+1)`. Yaw capped at `MAX_YAW_RATE = 14°/tick` (280°/s)
   via `smoothTurnToward`; `walkMayAdvance` (`WalkExecutor.java:37-43`) blocks
   forward motion until yaw error ≤ 60°. So the bot stops and pivots at every
   corner. The dead helper `straightWalkCorridor` (lines 45-58) proves lookahead
   was wanted but was never wired in.
2. **WalkExecutor never sprint-jumps.** It emits
   `movementFrame(turnedYaw, null, true, 0.0, false, sprint, false)` with
   `jump=false` (`WalkExecutor.java:33`). Sprint-jumping adds the +0.2 boost
   (`MovementSimulator.java:47, 418-422`) → ~5.6 b/s vs walking's ~4.3 b/s.
   JumpExecutor and NeoExecutor already sprint-jump; only flat walking doesn't.

## Hard constraint: don't poison the precise-launch executors

`findJump` requires `initial.onGround` (`MovementSimulator.java:172`); `findNeo`
requires `vx²+vz² ≤ 9e-4` (line 270); `DropExecutor.dropReadyForApproach`
requires `mx²+mz² ≤ 0.0025` (`DropExecutor.java:65`). A sprint-jump lands with
carryover velocity. **Any sprint-jump feature must guarantee the bot arrives at
a precise-launch move's entry near-settled.**

Mitigating fact: `LandStraightAheadOpt` already merges colinear same-Y
WALK/DIAGONAL_WALK runs into one logical move, so sprint-jumping is naturally
bounded inside a merged segment; only the terminal boundary into a
precise-launch move is dangerous.

## Decisions

- **Rotation:** anticipation + raised cap (22°/tick, gate ~80°).
- **Toggle:** `allowSprintJump` on `Protocol.Options`, threaded into
  `PathExecutor.start(path, options)`.

## Architecture

```
NavigationProfile.options() ──► allowSprintJump (TRAVERSE/BUILD=true, BASIC=false)
        │
        ▼
Protocol.Options.allowSprintJump  ──(serialized in goto JSON)──►  planner (round-trip)
        │
NavigationService.acceptPath: executor.start(path, expectedOptions)
        │
        ▼
PathExecutor.start(path, options) ──► walkExecutor.setOptions(options)  (once per path)
        │
        ▼
WalkExecutor.onTick:
   1. targetYaw = yawTo(exit), blended toward next.exit when distSq < 4.0
   2. turnedYaw = smoothTurnToward(yaw, targetYaw, 22°)         ← raised cap
   3. jump = allowSprintJump && sprint && onGround && distSq>4.0
            && hasHeadroom && sprintJumpLandsClean(...)          ← sim gate
   4. emit movementFrame(..., jump, sprint, false)
   5. if next move is precise-launch AND within decel distance → force jump=false
```

The **sim gate** (`sprintJumpLandsClean`) reuses `MovementSimulator.step` on a
copy of live state. Accept iff predicted landing stays in the current move's
corridor AND, when the next move is precise-launch, leaves the bot at
≤ 0.05² horizontal speed. Vetoed → walk that tick.

## Tasks

### Task 1 — Protocol plumbing
`Protocol.Options`: add `allowSprintJump` (default false) + ctor/DEFAULT/toJson.
`NavigationProfile.options()`: TRAVERSE/BUILD=true, BASIC=false.
Planner `OPTION_FIELDS` + `traversalOptions` + `DEFAULT_TRAVERSAL_OPTIONS`
round-trip (A* ignores it; runtime hint).

### Task 2 — Thread options to executor
`PathExecutor.start(path)` → `start(path, options)`, store `currentOptions`.
`MovementExecutor` base: `allowSprintJump` field + no-op `setOptions`.
`resetMoveState()` calls `walkExecutor.setOptions(currentOptions)`.
`NavigationService.acceptPath` (line 458) passes `expectedOptions`.

### Task 3 — Sim-gated sprint-jump (safety core)
- `MovementExecutor.hasHeadroom(player)`: block at feet+2 replaceable.
- `MovementSimulator.sprintJumpLandsClean(w, p, cur, next)`: reuse `step` (≤40
  ticks). Corridor + (if next precise-launch) speed ≤ 0.05².
- `WalkExecutor.onTick`: gate jump through the sim. Decel early-out within ~3
  blocks of a precise-launch next move.

### Task 4 — Anticipation + cap
`MAX_YAW_RATE` 14→22 (Walk only; Jump literal 16 / Neo literal 12 untouched).
`walkMayAdvance`: 42→80, 60→80. Anticipation blend 0.35 within 2 blocks of
exit when next is walk-kind. Delete dead `straightWalkCorridor`.

## Verify
1. `./gradlew.bat build -x clean` (0 errors) → `cp build/libs/dinopath-0.2.17.jar ../run/mods/`.
2. localhost: traverse+goto flat → sprint-jumps faster; basic → walks only;
   parkour gap → still completes (regression); diagonal → smooth corners;
   DROP end → sheds speed.
3. If precise-launch fails: tighten sim gate (0.05→0.03) or extend decel (3→4).

## Out of scope
Exit-block tolerance / corner-cutting (BACKLOG §1, later — will consume this sim
gate). Jump/Neo yaw caps. Per-profile cap tuning.
