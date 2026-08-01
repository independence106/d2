# Entry Alignment — Native Executors

_Date: 2026-07-27 · Branch: `mineflayer-test` · Status: approved_

## Problem

Native executors are open-loop: they press keys on schedule from wherever the bot happens to be, without verifying the bot is at the move's entry position. When a previous move completes slightly off-target (e.g. Forward overshoots exit by 0.3 blocks), the next executor simulates and executes from the wrong starting position. JumpCalculator returns null, the fallback walks into a wall, and the bot freezes permanently.

## Root Cause Trace

```
Forward completes → bot at (140.70, 69.00, 114.30)
ForwardJump entry expected (140.50, 69.00, 114.50)   ← 0.28 blocks off
JumpCalculator sims from wrong position → returns null (no viable jump)
Fallback: walk forward → hits 1-block wall → vel=(0, -0.08, 0) forever
```

This is the dominant failure mode. Every observed freeze traces back to entry-position drift from the previous move.

## Design

### Two-Phase Tick Cycle

Every native executor gains an implicit alignment phase before its existing execution logic:

```
init(move):
  if bot not at move.entryPos:
    aligning = true
  else:
    aligning = false
    run existing init logic (JumpCalculator, etc.)

tick(move):
  if aligning:
    walk toward entryPos (look + forward + sprint)
    if arrived: aligning = false, run deferred init logic
    return CONTINUE

  // existing execution logic (unchanged)
```

### Shared Implementation

A single method in `NativeMovementExecutor`:

```java
/** Walk toward move.entryPos. Returns true when aligned. */
protected boolean alignToEntry(Move move) {
    Vec3d entry = move.entryPos;
    Vec3d botPos = bot.position();

    // Arrived?
    if (botPos.xzDistanceTo(entry) < 0.2
        && Math.abs(botPos.y - entry.y) < 0.01
        && bot.onGround()) {
        return true;
    }

    // Walk toward entry
    lookAt(new Vec3d(entry.x, botPos.y + bot.height(), entry.z));
    bot.setControl("forward", true);
    bot.setControl("sprint", bot.food() > 6);
    return false;
}
```

### ForwardJump Special Case

ForwardJump computes `JumpInfo` in `init()` via JumpCalculator. This must be deferred until after alignment:

```java
// NativeForwardJumpExecutor
private boolean jumpInfoReady = false;

public void init(Move move, int index, List<Move> path) {
    if (!alignToEntry(move)) {
        aligning = true;
        return;  // defer JumpCalculator
    }
    computeJumpInfo(move);  // existing logic
}

public TickResult tick(Move move, int tick, int index, List<Move> path) {
    if (aligning) {
        if (alignToEntry(move)) {
            aligning = false;
            computeJumpInfo(move);  // lazy init after alignment
        }
        return TickResult.CONTINUE;
    }
    // existing execution logic (unchanged)
}
```

### Alignment Criteria

Bot is "at entry" when all three hold:
- `xzDistanceTo(entryPos) < 0.2`
- `|botY - entryY| < 0.01`
- `bot.onGround() == true`

Matches Forward's `fallbackComplete()` threshold — consistent across executors.

### Affected Files

| File | Change |
|---|---|
| `NativeMovementExecutor.java` | Add `aligning` field, `alignToEntry()` method |
| `NativeForwardExecutor.java` | Add `aligning` guard at top of `tick()` |
| `NativeForwardJumpExecutor.java` | Defer JumpCalculator, add aligning guard |
| `NativeDiagonalExecutor.java` | Inherits Forward changes |
| `NativeForwardDropDownExecutor.java` | Add aligning guard |
| `NativeStraightDownExecutor.java` | Add aligning guard |
| `NativeStraightUpExecutor.java` | Add aligning guard |
| `NativeParkourForwardExecutor.java` | Add aligning guard |
| `NativeParkourDiagonalExecutor.java` | Inherits ParkourForward changes |

### What This Fixes

| Before | After |
|---|---|
| ForwardJump sims from wherever bot happens to be | Bot walks to entry → JumpCalculator sims from correct position |
| Forward overshoots exit → next move starts wrong | Next executor walks back to entry → corrects drift |
| Recovery places bot at suboptimal position → cascade | Align breaks cascade by repositioning |
| JumpCalculator returns null → freeze | Align may make jump viable; if not, fast CancelError |

### What This Doesn't Change

- Controls persist across moves (cleanupBot removal from `prepareNextMove()` stays)
- Each executor's existing execution logic is untouched after alignment
- PathExecutor stage machine (IDLE→SETUP→PERFORM) unchanged
- Alignment happens inside the PERFORM stage, not as a separate stage
- StraightDown/StraightUp still call `clearControls()` in `init()` for their specific needs

### Non-Goals

- Tick-consistent trajectory tracking (future)
- Target-distance monitoring during execution (future)
- Anti-thrashing / recovery backoff (future)
- Per-tick plan re-evaluation for ForwardJump (future — ParkourForward already does this)
