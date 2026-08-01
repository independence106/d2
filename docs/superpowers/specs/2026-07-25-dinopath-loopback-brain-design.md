# DinoPath Loopback Brain — Design Spec

_Date: 2026-07-25 · Branch: `mineflayer-test` · Status: approved for planning_

## Problem

The current "brain" (`tools/path-server/lib/brain-world.js` + `brain-bot.js` +
`session.js`) reimplements mineflayer: it rebuilds the world from Java-streamed
block snapshots into a hand-rolled `brain-world`, feeds a hand-made `bot.entity`,
and runs a bolted-on physics loop with corrections. **Every bug we hit lives in
that fake layer** — the z=122 goto hangs ~7.5 min then false "Goal reached", the
"Too many failures, exiting performing" cancels, the deleted `physics-loop.js`,
and the generation "booster" I added for a throttle that never existed.

Meanwhile `tools/ref/compare-bot.js` — a **real** mineflayer bot connected to the
server — paths the same targets in ~30 ms. Real mineflayer already has correct
world, physics, pathfinder, and executors. We keep breaking it by not using it.

## Vision (user's words, restated)

> mineflayer runs the pathfinding fully — it's fast and correct. The bot lives in
> Java. So Java intercepts world data and feeds it to mineflayer, which caches the
> whole map. When Java initiates a path, mineflayer gets start + end + world and
> streams executor outputs (forward, jump, aim, break) as key/aim commands that
> Java replays exactly, so the real bot follows the simulated path.

This is Cut B (brain executes, Java actuates) with a **real** mineflayer brain
instead of a reconstruction.

## Goals

- The brain IS real mineflayer — its own world cache, physics, pathfinder, executors.
- Java is a thin **data pipe + hands**: world in, position in, goto in, controls out.
- Delete the entire fake-world layer.
- v1 proves **one bot, end to end** and matches compare-bot.js's ~30 ms.
- Sessions stay isolated so the "one brain, many bots, shared static world" fanout
  is a later drop-in, not a rewrite.

## Non-goals (v1)

- Block break / place output (obsidian) — phase 2.
- N-bots-one-brain fanout — phase 3 (designed-for, not built).
- Human-like / AC-friendly rotation smoothing — later.

## Architecture

One Node **brain** process contains:

- **A minimal local 1.8.9 server** (`node-minecraft-protocol`, offline mode). Just
  enough login/join/keep-alive for a real mineflayer bot to spawn, plus the ability
  to push chunk packets and goto-time teleports sourced from Java.
- **One real mineflayer bot per Java bot**, connected to that local server. Real
  `bot.world`, `bot.physics`, `bot.pathfinder`, real executors.
- **A per-bot session** owning that mineflayer bot and the Java control socket.

```
Java mod (real 1.8.9 client)                Brain (Node)
  world data (chunk blocks) ──► loopback server ──► mineflayer bot.world  (real prismarine-chunk)
  goto (start pose + end)   ──► teleport sim bot to start ──► pf.goto(GoalBlock)
                                 sim bot WALKS the route itself (own physics/executors)
  controls  ◄────────────────── recording: one controls message per sim tick
  (forward/jump/sprint/aim)      Java replays FIFO, one per client tick
                                 → real bot follows the simulated path
```

## Data flow

1. **Connect.** Java opens the control channel and sends `hello <username>`. The
   brain creates a session → ensures the loopback server is up → creates a
   mineflayer bot that connects to the loopback → mineflayer spawns and loads the
   pathfinder plugin (same as compare-bot.js).
2. **World.** Java streams non-air blocks (existing `WorldSnapshot` chunk-section
   walk). The loopback server serializes them into real 1.8.9 chunk packets
   (`prismarine-chunk`) and sends them to mineflayer, which builds `bot.world`
   through its normal packet handler. Static maps → feed once. Placed obsidian →
   a single block-change packet.
3. **State.** Java streams the real bot's pose every tick, but it is **only the
   start pose**: the session stores the latest and uses it once, at goto time, to
   teleport the sim bot to where the player really is. It is NEVER fed into the
   sim per-tick — a live feedback loop stomps the sim's own physics (lag-behind
   positions abort jumps and fake goal-reached; both observed live).
4. **Goto.** Java sends `goto {x,y,z}`. The brain calls
   `bot.pathfinder.goto(new GoalBlock(x,y,z))`. Start position is simply the
   current `bot.entity.position`, kept accurate by the position stream.
5. **Controls out (the recording).** The sim bot walks the route itself. After
   each sim physics tick, the brain ships that tick's `bot.controlState` +
   `bot.entity.yaw/pitch` as one controls message. Java queues them (FIFO) and
   applies exactly one per client tick, in order — replaying the recording so the
   real bot follows the simulated path. Same physics + same world + same controls
   → same trajectory. On goal-reached/failed/stopped the brain sends an all-clear
   and a `status`; Java drops any unplayed tail and releases all keys.

## State & timing model — PURE-SIM REPLAY (no feedback loop)

The sim leads; the real bot follows. On goto, the sim bot is teleported to the
player's current pose and walks the entire route **inside the sim** on
mineflayer's own physics — executors get instant, same-tick feedback (a jump
leaves the ground the tick it's pressed). The per-tick controls are the output:
a recording Java replays key-for-key. Determinism does the rest: static map,
vanilla-exact physics, same controls → same trajectory ("1-tick jump timing is
fine, because the bot follows the simulated path").

What is deliberately absent: **any per-tick feedback from Java into the sim.**
Two variants were tried live and both failed — authoritative overwrite (the
lag-behind real position made the executor's `onGround` check abort jumps:
"too low"/"too many failures") and drift corrections (yanked the sim around,
false "Goal reached"). Divergence handling is instead coarse and external:
re-issuing goto (e.g. /follow) restarts the sim from the real pose.

## Control-channel protocol (Java ↔ brain)

Newline-delimited JSON, reusing the existing framing. The messages barely change —
what changes is what's *behind* them (real mineflayer, not a fake bot).

- **Java → brain:** `hello {username}` · `blocks {data:[[x,y,z,stateId],...]}` ·
  `block {x,y,z,stateId}` · `state {x,y,z,vx,vy,vz,yaw,pitch,onGround,isInWater}` ·
  `goto {x,y,z}` · `stop`
- **brain → Java:** `controls {forward,back,left,right,jump,sprint,sneak,yaw,pitch,hasLook,moveIndex}` ·
  `path {moves,status,calcTime}` (drives the ESP) · `status {msg}`

Internally the brain translates `blocks`/`block`/`state` into loopback packets
rather than into a hand-rolled world — that translation is the whole redesign.

## Deleted / added / kept

**Delete:** `brain-world.js`, `brain-bot.js`, `physics-loop.js` (already gone), the
generation booster and the custom state/tick machinery in `session.js`.

**Add:** `lib/loopback-server.js` (nmp 1.8.9 server: spawn sequence + chunk/position
injection from Java data) and a rewritten `lib/session.js` (owns one real mineflayer
bot, wires world/position in and controls out).

**Keep on Java (mostly as-is):** `WorldSnapshot` chunk walk, per-tick position
streaming, control application, the goto command, the ESP `path` render. Java
becomes the pipe + hands it should always have been.

## Scaling (designed-for, built-later)

One loopback server holds the shared **static** world (fed once). N mineflayer bots
— one per Java bot — connect and read the shared world; each has its own isolated
pathfinder/executor. If a single thread saturates, shard sessions across
`worker_threads` (world replicated per worker with delta fanout). v1 builds exactly
one session, but the session boundary is kept clean so fanout is a drop-in.

## Testing

- **Unit:** the loopback server serves a synthesized chunk; a real mineflayer bot
  connecting to it reports the expected `bot.blockAt(...)`. Confirms the world feed
  round-trips through real prismarine-chunk.
- **Integration (headless):** feed a small floor + a position, `goto` a reachable
  coordinate, assert a path generates in single-digit ms and that `controls` with
  `forward` stream out. Real mineflayer via loopback — no synthetic physics body.
- **Live smoke:** the exact z=122 follow that currently hangs must path in ~30 ms
  and the real bot must walk it.

## Risks / open questions

- **Spawn boilerplate.** The nmp 1.8.9 server must send enough of
  login → join_game → position → keep-alive for mineflayer to reach `spawn`
  cleanly. Standard but fiddly; prismarine has references (flying-squid).
- **Chunk fidelity.** Block *states* are sufficient for collision/pathfinding;
  lighting and biomes are not needed. 1.8.9 uses the `id<<4|meta` global palette,
  which `WorldSnapshot` already emits.
- **Circular position echo.** mineflayer sends its own position packets to the
  loopback as it walks; the loopback simply ignores them (the sim bot's motion
  lives client-side in mineflayer — the loopback never re-teleports except at goto).
- **Tick ordering.** Record `controlState`/yaw/pitch on mineflayer's `physicsTick`
  (AFTER the physics step), so each recorded message is exactly the controls that
  sim tick actually used. The executor runs on its own live physics untouched.
- **Replay fidelity.** Java consumes the recording FIFO, one tick per client tick.
  If Node jitters and the queue is empty for a tick, Java holds the previous keys
  one extra tick (~0.28 blocks worst case at sprint); /follow re-issues absorb
  residual drift. Do not "fix" this with live feedback into the sim.
```
