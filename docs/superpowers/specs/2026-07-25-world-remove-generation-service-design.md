# World-Remove: Brain as Pure Path-Generation Service — Design Spec

_Date: 2026-07-25 · Branch: `world-remove` (off `mineflayer-test`) · Status: draft for review_

## Problem

Pure-sim replay (mineflayer-test) works but adds inherent delay and drift: the
sim bot walks the route in real time, and open-loop replay integrates phase/
model/environment error (missed jumps → watchdog replans). The loopback server
and spawned mineflayer bot exist ONLY to give the sim bot a walkable world —
dead weight once the sim walk goes away.

## Decision (user-set)

Strip the mineflayer bot spawn and loopback entirely. Feed world data directly
into the pathfinder's world. The "bot" the pathfinder sees IS the Java bot (its
streamed state). The brain generates the path and sends ONLY the moves; the
Java bot is the executing body, using its existing executor layer on real,
zero-latency client state.

```
Java mod (real 1.8.9 client)             Brain (Node, generation service)
  chunks, streamed continuously ──► prismarine-world (direct feed, Block.fromStateId)
  state, every tick             ──► gen-bot.entity (start pose mirror; no physics)
  goto (target)                 ──► mcpf A* generate → path { moves[] }
  moves[]  ◄──────────────────────  (no controls, no sim walk, no watchdog)
  Java: type map → Move[] → executionRunner.perform() → executors run
        closed-loop on real state; failure/deviation → re-goto (fresh path)
```

## Why this is sound (evidence)

- Generation on a direct-fed world is PROVEN: the pre-loopback brain produced
  correct live paths in 3–100 ms (its failures were execution-side; the z=122
  "hang" was the Java one-shot snapshot truncating the world — fixed by
  continuous chunk streaming, which stays).
- The Java execution pipeline is intact and source-agnostic:
  `executionRunner.perform(List<Move>, Goal)` + `executionRunner.tick()`
  (ThePathfinder.java:471). Executors/optimizers/cleanup come for free.
- The port's move vocabulary mirrors mcpf's (ForwardJump, ParkourDiagonal,
  ForwardDropDown, …) — the type map is ~1:1 strings → provider classes.

## Node side (tools/path-server/)

- **Delete** `lib/loopback-server.js` (+ its test) and all session machinery for
  controls/FIFO/recording/watchdog/teleport/sim-walk.
- **Restore (from git history, trimmed)** `lib/brain-world.js`: prismarine-world
  + `Block.fromStateId(stateId, 0)` decode, `setBlockStateId`/`applyBatch`.
- **New minimal** `lib/gen-bot.js`: EventEmitter with `entity`
  {position, velocity, onGround, yaw, pitch}, version/registry, world, and the
  small generation-time surface mcpf needs (discovered holes are one-line
  stubs — this was true in the fake-bot era; execution-time surface is gone).
- **`lib/session.js`**: state → mirror onto gen-bot entity; blocks/block →
  world feed; goto → run mcpf generation (drive the A* generator to completion
  as fast as the event loop allows — there is no executor timing to disturb) →
  send `path` msg (same shape as today) or `status` "No path". stop → cancel.
- Protocol: Java→brain `state/block/blocks/goto/stop` (unchanged);
  brain→Java `path/status` only. **`controls` messages removed.**

## Java side (src/main/java/com/dino/)

- **New translator** (e.g. `bridge/BrainMoves.java`): `path` msg →
  `List<Move>` — type string → MovementProvider class (one static map),
  entry/exit → Vec3d, vels default 0, toPlace/toBreak empty, parent chained.
  Unmapped type → log + treat as no-path (re-goto).
- **Execution entry** in `ThePathfinder`: `performExternal(List<Move>, Goal)` —
  sets currentGoal/isPathing, `executionRunner.perform(...)`, ticks via the
  existing `onClientTick` Phase-2 path (computeNeeded=false). Local A*
  producer and local recovery A* are NOT used in brain mode; executor failure
  or settle-without-arrival → send fresh goto to the brain.
- **DinoPathMod**: brain mode = stream state/chunks + handle `path` (translate
  → performExternal) + let `pathfinder.onClientTick()` run for execution.
  Controls replay code path removed. FIFO/queue in PathBridge removed (only
  path/status remain inbound).
- **ESP**: dim plan + magenta real trail (the real bot IS the executor now);
  white sim line removed. `moveIndex` highlight now comes from the local
  executionRunner's current index instead of the wire.

## Failure & replan policy

- Brain "No path" → chat status, stop.
- Java executor throws / settles without reaching goal → one automatic
  re-goto from current pose; repeated rapid failures (>5 in 10 s) → stop with
  loud chat message (no silent loops).
- Deviation handling is inherent: executors read real state every tick.

## Testing

- Node headless: feed floor + step-up, state, goto → `path` msg arrives fast
  (<500 ms) with a Jump-type move; unreachable island → `status` "No path";
  no `controls` messages ever emitted.
- Java: compileJava green; live smoke = the (141,73,126) elevated follow —
  path in <200 ms, real bot climbs under its own executors, no replay drift
  class (divergence concept no longer applies).

## Risks (named honestly)

- **Java executors unproven solo** — the old "too many failures" era was
  tangled with brain bugs. If one executor (likely jumps) is broken, that is a
  bounded single-executor fix, not a parity treadmill.
- **Type-name drift** mcpf ↔ port (e.g. optimizer-merged "New*" types): logged
  loudly, fallback = re-goto; extend the map as encountered.
- **Generation-time bot-surface holes** in gen-bot: historically one-line
  stubs; execution surface (the hard 90%) is out of scope by design.

## Deferred

- Break/place moves (obsidian) over the wire; N-bot fanout (one gen service,
  many Java bots — now much easier: no per-bot sim); rotation smoothing.
