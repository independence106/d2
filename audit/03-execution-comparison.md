# 03 — Execution Comparison: DinoPath vs DinoPath-Lite

## The Honest Answer

**We don't know why DinoPath's Java execution doesn't work.** The mineflayer brain computes correct paths. The Java code faithfully ports the TypeScript reference's logic — same checks, same conditions, same completion criteria. But when it runs against the real Minecraft client, it fails. The bot stutters, drifts, misses jumps, triggers CancelError, and never completes paths reliably.

DinoPath-Lite, built as a separate project, works end-to-end. So we build from there.

---

## Observable Differences (Not Necessarily Causes)

These are things we can see are different between the two codebases. Some subset of them is responsible for Lite working while DinoPath doesn't. We don't claim to know which ones.

| Observable Difference | DinoPath | DinoPath-Lite |
|---|---|---|
| Control application | Individual `setControl()` calls scattered through executor code | One `InputFrame` (9 keys + yaw + pitch) applied atomically every tick |
| Between moves | `clearControls()` called in `onInit()` — releases all keys | No explicit clear; next move's first tick produces fresh frame |
| Phase transitions | 4-stage state machine (IDLE→ALIGN→INIT→PERFORM) with while-loop compression | Single tick method, no cross-move phases |
| Rotation | mineflayer radians → MC degrees → shortest-path normalization → float truncation | MC degrees directly, no conversion |
| Physics role | Validation ("will this work?") — snapshot→sim→decide→apply | Synthesis ("what sequence works?") — search→plan→replay |
| Jump timing | Reactive — simulation runs during onTick, applies result same tick | Pre-computed — `findJump()` searches control space before execution |
| Stuck detection | 7000ms watchdog + 80-tick wall-impact (disabled by default via `simAheadEnabled=false`) | Per-kind no-progress timeout (35-80 ticks) |
| World model | prismarine-chunk via loopback mineflayer server | Custom Map-based WorldStore with RLE block registry |
| Block interaction | BreakHandler/PlaceHandler with CustomBlockEvents settle watcher | BlockInteractionController with ServerBlockAckTracker |
| Server ack tracking | None | 256-entry LRU with sequence watermark |
| Physics constants | Ported from @nxg-org/mineflayer-physics-util | Independent implementation from scratch |
| Tick dispatch | START phase: brain drain + PathExecutor tick | START phase: bridge events + executor tick |
| State streaming | Every tick (END phase) | Every tick (END phase) with epoch/revision/sequence |
| Path replanning | Every 40 ticks (per-move repath) | None (full replan on failure via avoid edges) |
| Code organization | Abstract MovementExecutor + plugins | Monolithic PathExecutor.tick() |
| Brain dependencies | mineflayer, minecraft-protocol, prismarine-chunk, npm ecosystem | Zero npm deps — Node.js stdlib only |

---

## What We Do Know

1. **DinoPath-Lite works.** It navigates the player through all 12 movement types reliably.
2. **DinoPath does not work.** Despite faithfully porting the mineflayer-pathfinder logic.
3. **Both use the same Minecraft API.** `KeyBinding.setKeyBindState()`, `player.rotationYaw/Pitch`, `player.setSprinting()/setSneaking()`.
4. **The brains are completely different.** DinoPath runs a full mineflayer bot on a loopback server. DinoPath-Lite runs a zero-dependency custom A* on a custom world model.
5. **The execution models are completely different.** DinoPath has an abstract state machine pipeline. DinoPath-Lite has a single tick method with per-move-type dispatch.

---

## What We're Doing About It

We're building from DinoPath-Lite (the working codebase) and adding DinoPath's better infrastructure:

- **Abstract MovementExecutor pipeline** — extracted from the monolithic `PathExecutor.tick()` into separate executor classes
- **TickResult hierarchy** — CONTINUE / COMPLETE / ERROR_CANCEL / ERROR_ABORT
- **Post-optimizer system** — merge consecutive WALK/DIAGONAL_WALK at same Y, merge consecutive DROP
- **All while preserving Lite's atomic InputFrame invariant** — every tick produces a complete frame

This is in `litepathmerge/`.
