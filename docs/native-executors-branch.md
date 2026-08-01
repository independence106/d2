# Native Executors — Branch Architecture

## What This Branch Does

Replaces TS-ported movement executors with Java-native implementations designed for Forge 1.8.9's tick cycle.

## The Problem

The current executors are line-by-line ports of `@nxg-org/mineflayer-pathfinder` TypeScript code. After ~11 bug fixes, the pattern is clear: each fix unblocks one deadlock only to reveal another. The TS executor state machines assume mineflayer's `physicsTick` event loop — a runtime model fundamentally different from Forge's `ClientTickEvent` → `onLivingUpdate()` pipeline.

## The Solution

Rewrite all executors from scratch targeting Java's tick cycle, while keeping:

| Keep | Replace |
|---|---|
| BotcraftPhysics sim engine (812 lines, proven accurate) | Executor state machines (landAlign, canJump, etc.) |
| KeyBinding.setKeyBindState() control path | Stage machine (4 stages → 2) |
| JumpCalculator + ParkourJumpHelper | Per-executor tick() implementations |
| Brain TCP bridge + A* path generation | Nothing (brain unchanged) |

## Key Architectural Changes

### 1. Two Stages Instead of Four

```
Before:  IDLE → OPTIMIZE → IDLE → ALIGN → INIT → PERFORM → IDLE
After:   IDLE → SETUP → RUN → IDLE
```

ALIGN, INIT, and PERFORM were separate because mineflayer's PathExecutor tested `align()` as a boolean. In Java, `tick()` returns CONTINUE for both "still rotating" and "still walking" — nobody outside the executor cares why.

### 2. Rotation + Movement Concurrent

Before: `onAlign` handles rotation, then `onTick` handles movement. This caused ALIGN deadlocks when the bot couldn't reach the exact entry block center.

After: `tick()` does both simultaneously. `lookAt(target)` drives gradual yaw interpolation while movement controls are active — same as a real player.

### 3. Sim-Driven Control + Failure Detection

Every executor's `tick()`:
1. Set controls based on current strategy
2. Run predictive BotcraftPhysics sim
3. Sim confirms plan is working → CONTINUE
4. Sim predicts failure → CancelError (fast recovery, better than timeout)

Previously, sims only drove control decisions. They never detected failure — stuck detection was purely timer-based (80-tick watchdog).

### 4. Two-Method Interface

```
abstract class NativeMovementExecutor {
    void init(Move move, int index, List<Move> path);  // once
    TickResult tick(Move move, int tick, int index, List<Move> path);  // per tick
}
```

Replaces the 3-method `onAlign`/`onInit`/`onTick` from the TS port.

## File Map

```
src/main/java/com/dino/movements/native/
├── NativeMovementExecutor.java     — abstract base (replaces MovementExecutor for natives)
├── NativeForwardExecutor.java      — walk/step-up
├── NativeDiagonalExecutor.java     — diagonal walk
├── NativeForwardJumpExecutor.java  — sprint-jump
├── NativeParkourForwardExecutor.java — parkour with strategy re-eval
├── NativeParkourDiagonalExecutor.java
├── NativeStraightDownExecutor.java
├── NativeStraightUpExecutor.java
└── NativeForwardDropDownExecutor.java

src/main/java/com/dino/
├── PathExecutor.java               — modified: 2 stages, routes native executors
├── ThePathfinder.java              — modified: registers native executor classes
└── DinoPathMod.java                — modified: removes timer-based repath

docs/
├── sim-architecture.md             — reference: how each sim method works
└── superpowers/specs/2026-07-27-native-executors-design.md — full design spec
```

## Migration: Incremental, Reversible

1. NativeForwardExecutor built and tested first (simplest move type)
2. PathExecutor routes Forward moves to native, everything else uses old path
3. Both systems coexist — old executors still work for non-Forward moves
4. Remaining executors ported one at a time
5. Old MovementExecutor deleted when all executors migrated
6. PathExecutor stages collapsed to 2

Each step is independently testable and reversible.
