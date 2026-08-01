# Sim-Ahead Wall Check — Toggle + Block-Type Filter

**Deliberate deviation from reference.** Tracked in
`docs/superpowers/dinopath-reference-deviations.md` (update to deviation #1).

## Goal

Make the 1-tick sim-ahead wall check toggleable and add a block-type filter so it
only fires against actual walls, not traversable blocks (steps, jumps, climbables).

## Changes

### 1. Toggle — `/simwall` command

- Register a standalone `/simwall` `DinoCmd` in `DinoPathMod.init()`.
- Toggles `MovementExecutor.simAheadEnabled` (volatile boolean, default `true`).
- Chat feedback: "Sim-ahead wall check: on/off."
- Add `"simwall"` to `PathCommand` tab-completion + dispatch switch (so `/dinopath simwall` also works).
- Update `PathCommandTest` assertion count (16→17).
- When toggled off, `checkWallImpact()` returns immediately (no sim, no check).
- The progress-based stuck-escape (deviation #3, 80-tick) remains active as safety net regardless of toggle.

### 2. Block-type filter

In `checkWallImpact()`, AFTER the sim detects `isCollidedHorizontally` but
BEFORE throwing `CancelError`:

1. Compute the block position the bot is facing into:
   `Vec3d facing = bot.position().offset(-sin(yaw)*0.5, 0, -cos(yaw)*0.5)` (0.5 blocks ahead in look direction).
2. Call `this.world.getBlockInfo(facing)` (uses the executor's world, cached warm).
3. If the block at that position is `walkthrough` OR `climbable` OR `liquid`:
   do NOT fire the wall-impact CancelError. The bot can step, jump, or climb over it.
4. Only fire when `physical == true` (a solid wall).

This prevents false positives on:
- One-block step-ups (ForwardJump/StraightUp should handle these)
- Ladders/vines (climbable)
- Water/lava (liquid movement)
- Any block the bot can pass through

## Files touched

- `MovementExecutor.java` — add `simAheadEnabled` flag, block-type check in `checkWallImpact()`
- `DinoPathMod.java` — register `/simwall` DinoCmd
- `PathCommand.java` — add `simwall` to tab-completion + dispatch
- `PathCommandTest.java` — update assertion count
- `dinopath-reference-deviations.md` — update deviation #1

## Verification

- `./gradlew test` → BUILD SUCCESSFUL, 750 tests, 0 failures
- In-game: build a 1-block wall, `/goto` past it → should use ForwardJump, NOT fire sim-ahead
- In-game: build a 2-block solid wall, `/goto` into it → sim-ahead should still fire on the actual wall
- In-game: `/simwall` toggle off → sim-ahead disabled, stuck-escape should fire after ~80 ticks

## Self-review

- No TBD/TODO placeholders.
- Single well-defined scope (toggle + filter).
- Block-type check uses existing `world.getBlockInfo()` — no new infrastructure.
- Fallback safety net (stuck-escape) remains active regardless of toggle.
