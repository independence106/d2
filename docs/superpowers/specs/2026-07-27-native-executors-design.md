# Native Java Executors — Design Spec

**Date:** 2026-07-27
**Status:** Draft
**Branch:** mineflayer-test (pivot target: new branch)

## Motivation

The current executor system is a faithful line-by-line port of `@nxg-org/mineflayer-pathfinder` TypeScript executors. After ~11 bug fixes addressing timing, alignment, control coupling, and yaw issues, the pattern is clear: each fix unblocks one deadlock only to reveal another downstream. The root cause is that mineflayer's executor state machines are designed for a single-threaded `physicsTick` event loop — a runtime model that does not match Forge 1.8.9's tick cycle.

## Goal

Rewrite all movement executors as Java-native implementations that:

1. **Use the same BotcraftPhysics sim engine** (already ported, proven accurate)
2. **Use the same control mechanism** (KeyBinding.setKeyBindState — no alternative in Forge)
3. **Are designed for Forge's tick cycle** from the ground up — no TS assumptions
4. **Use simulation for both control decisions AND failure detection** — sim tells you what to do AND whether it's working

## Architecture

### Executor Interface: 2 methods

```
abstract class NativeMovementExecutor {
    void init(Move move, int index, List<Move> path);
    TickResult tick(Move move, int tick, int index, List<Move> path);
}
```

`init()` called once before first tick. `tick()` called every pre-physics tick. Rotation, movement controls, sim decisions, and completion checks all happen in `tick()`.

### PathExecutor: 2 stages

```
IDLE → SETUP → RUN → IDLE
```

`SETUP` calls `init()`, then immediately transitions to `RUN`. `RUN` calls `tick()` each tick. `COMPLETE` returns to `IDLE` for next move. `CancelError` triggers recovery.

This replaces the current 4-stage machine (IDLE→OPTIMIZE→IDLE→ALIGN→INIT→PERFORM).

### Rotation + Movement: Concurrent

Unlike the TS ported model where `onAlign` handles rotation then `onTick` handles movement, native executors rotate and move simultaneously in `tick()`. `tickGradualLook()` interpolates yaw over 1-4 ticks while movement controls are active. This matches real player behavior and avoids the ALIGN deadlock class entirely.

### Sim-Guided Control

Every executor follows the same pattern in `tick()`:

```
1. lookAt(target) — continuous rotation
2. Set movement controls based on current strategy
3. Run predictive sim from current state
4. If sim says "won't make it" → CancelError (fast fail)
   If sim says "at target" → COMPLETE
   Else → CONTINUE
```

The simulation runs on a BotcraftPhysics copy of bot state. It never modifies the live bot.

## Per-Executor Design

### Forward
- **init():** No-op (trivial walk)
- **tick():**
  - lookAt(exitPos)
  - forward=true, sprint=food>6
  - If exitY > botY (step-up): sim canJump() → set jump if viable
  - Failure detection: sim 2 ticks ahead → if collided horizontally and no progress → CancelError

### Diagonal
- Same as Forward but exit position has both X and Z offset

### ForwardJump
- **init():** JumpCalculator.findJumpPoint(exitPos) — brute-force timing search via sim
- **tick():**
  - lookAt(exitPos)
  - Apply pre-computed timing: back up for backTick → forward → sprint at sprintTick → jump at jumpTick
  - Failure detection: sim predicts miss → CancelError

### ParkourForward / ParkourDiagonal
- **init():** ParkourJumpHelper setup
- **tick():**
  - lookAt(exitPos)
  - simGetJumpState() EVERY TICK — re-evaluates 3 strategies (direct/edge/fall/backup)
  - Apply controls for chosen strategy
  - Failure detection: if current strategy won't work → try next; if all exhausted → CancelError

### StraightDown / StraightUp / ForwardDropDown
- Same pattern: init() for sim setup, tick() for sim-guided control + failure detection

## Stuck Detection

PathExecutor's `checkStuck` remains, tuned per move type:
- Forward/Diagonal/DropDown: 40 ticks
- ForwardJump/Parkour: 80 ticks
- StraightUp/StraightDown: 120 ticks

Executors also self-report via CancelError when sim predicts failure — this is faster than waiting for the stuck timer.

## Per-Move Repath

The external 2-second timer (test hack) is removed. Repath is driven by:
1. CancelError → scheduleRecovery → brain sends fresh path
2. checkStuck timeout → same flow

## Keep vs Replace

| Keep | Replace |
|---|---|
| BotcraftPhysics + BaseSimulator | MovementExecutor base class |
| JumpCalculator + ParkourJumpHelper | All executor tick() implementations |
| SimulationContext + ControlState | onAlign/onInit/onTick (collapsed to init/tick) |
| PathExecutor stage loop (structure) | Stage count (4→2) + stage processors |
| BotProxy.setControl() / KeyBinding | None |
| Brain A* + path generation | None |
| tickGradualLook() | None |

## Migration Strategy: Incremental

1. Create `NativeMovementExecutor` abstract class in new package `com.dino.movements.native`
2. Implement `NativeForwardExecutor` — simplest, test it end-to-end
3. Route `Forward`-type moves to native executor; everything else uses old path (both systems coexist)
4. Port executors one at a time: Diagonal → ForwardJump → ParkourForward → ParkourDiagonal → remaining
5. Delete old `MovementExecutor` and TS-ported executor classes
6. Collapse PathExecutor stages from 4 to 2

## Success Criteria

- Bot completes multi-move paths (Forward + ForwardJump + ParkourForward) without intervention
- No ALIGN deadlocks (rotation+movement concurrent, no separate align phase)
- No zero-velocity jumps (forward always active during jump execution)
- Sim-based failure detection triggers recovery faster than stuck timeout
- Codebase ~30% smaller in executor layer (removes ported glue, keeps sim engine)
