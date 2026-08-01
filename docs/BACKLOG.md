# DinoPath Backlog

_Last updated: 2026-07-24 (mineflayer-test branch — Node brain architecture)_

## Verified (2026-07-24) — brain bring-up, automated

Executed `docs/superpowers/plans/2026-07-24-brain-bringup.md` Tasks 0–7. Node
brain suite: 23 unit tests pass (`cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test`).
Java compiles clean (`gradlew compileJava`, JDK 8).

- **Block decode (fatal fix):** `Block.fromStateId` decodes 1.8.9 stateIds — brain
  world is populated (was permanently empty via the undefined `registry.blockStates`).
- **Full think-act cycle proven headless:** the closed-loop harness
  (`tools/path-server/test/integration-closed-loop.js`) runs a synthetic body on
  its OWN prismarine-physics, coupled to the real brain only by per-tick
  corrections, and the body walks to the goal (`Goal reached!`). Confirms the Cut B
  two-engine correction architecture converges — no oscillation, no runaway drift.
- **Bug caught by the harness:** executors call `bot.waitForTicks()`, which the
  brain bot lacked — every goto rejected mid-path. Fixed + unit-tested.
- Also done: real physics loop emits `physicsTickBegin`/`physicsTick` (fixes
  executor hang), `blockAt`/`blockAtCursor`, hasLook protocol, blocks batch
  handler, self-healing reconnect/fallback, WorldSnapshot chunk walk, cleanups.

**Awaiting live test (needs the Minecraft GUI client — Task 8):** initial world
snapshot on the real Paper server (`test_server_ac`), coordinate `/goto`, obsidian
delta re-path, entity `/goto <player>`, and kill-and-recover fallback. Run via
`tools/path-server/launch.bat`. Watch for one open question below.

**Open question for live test — brain/body position gap:** in the headless
harness the brain's predicted position led the body by ~0.9 blocks at goal (body
5.58 vs goal block 6). Expected, since the harness couples two loosely-timed
loops; real Java streams state every tick so it should be tighter. But confirm the
gap stays small live — if goals feel "reached early" or the bot stops short,
tighten by lowering the `SNAP_DIST` correction threshold in
`tools/path-server/lib/physics-loop.js` (currently 0.2).

## P0 — Scaling requirement

**No single-threaded brain bottleneck; compute must scale per bot.**
Deployment target is a fleet of bots in the *same lobby*. Budget (measured
assumptions, revisit with profiling): per bot per tick = state parse + one
prismarine-physics step + executor tick (occasional 10–20-tick simulateUntil
rollouts) + controls serialize ≈ low hundreds of µs worst case. 20 bots × 20 TPS
≈ ~12% of one core, plus ms-scale A* bursts on demand — one thread carries a
lobby-scale fleet. Scale-out path when exceeded: worker_threads per session
(sessions share nothing mutable except the world → replicate world per worker
with delta fanout, or shard sessions across brain processes). Design must keep
sessions isolated so this stays a drop-in change.

## P0 — Architecture decision: Cut B — brain executes, Java actuates (DECIDED)

- **Chosen (Cut B):** Node brain runs the full pathfinder including executors,
  and streams per-tick controls; the Java mod is a thin, stable protocol shim
  (world stream, control replay, goto commands).
- **Key design (settled 2026-07-25): PURE-SIM REPLAY.** A REAL mineflayer bot
  lives in a loopback world built from Java's block data. On goto it is
  teleported to the player's pose and walks the whole route itself — its own
  physics, its own executors, entirely in-sim. The per-tick controls are a
  recording; Java replays them FIFO, one per client tick. Determinism (static
  map + vanilla-exact physics + same controls) makes the real bot follow the
  simulated path. **No per-tick feedback from Java into the sim** — both
  feedback variants failed live (authoritative overwrite → lag-behind onGround
  aborted jumps, "too many failures"; drift corrections → false "Goal
  reached"). Divergence is handled coarsely: re-issued gotos (/follow) restart
  the sim from the real pose. See
  docs/superpowers/specs/2026-07-25-dinopath-loopback-brain-design.md.
- **Why not Cut A (path-level hand-off, Java executes):** keeps a permanent
  cross-language parity treadmill — every upstream move-set change needs a
  matching Java executor forever. Cut B ends the treadmill; upstream executor
  improvements land free. Fleet bonus: execution bugs fixed once centrally;
  coordination can reach into execution (stagger jumps, centralized human-like
  rotation smoothing — also the AC-friendliness hook).
- Rotation: never snap rotationYaw instantly on the Java side; the brain owns
  look() and should interpolate human-like aim centrally.

## Brain bring-up checklist (Cut B)

1. **Fix block ingestion (fatal, verified):** `registry.blockStates` is
   undefined for 1.8.9 → every `setBlock` is a silent no-op → brain world is
   permanently empty. Use `prismarine-block` `Block.fromStateId(stateId)`
   (verified working against mcpf-src node_modules).
2. **Initial world snapshot:** stream the client's 1.8.9 view (chunk-section
   walk of non-air blocks) on connect + per chunk-load. Implement the `blocks`
   batch message end-to-end (Java `sendBlocks` currently has no callers and the
   server has no handler). WorldMixin deltas (incl. placed obsidian) already
   forward — keep as-is.
3. **Real physics in the brain:** replace the physicsUtil/physics stubs with a
   real prismarine-physics loop stepping the brain's own player state each tick;
   apply Java state as corrections. Emit both `physicsTickBegin` and
   `physicsTick` from that loop (mineflayer emits both; movementExecutor waits
   on `physicsTick` — currently would hang forever).
4. **Fill the exec-time bot surface:** `bot.blockAt` (world.getBlock wrapper),
   `bot.blockAtCursor` (raycast vs brain world), `look()` with yaw-unit
   reconciliation (mineflayer radians vs Java degrees — pick one convention at
   the protocol boundary and convert there). Expect further small
   runtime-discoverable holes; each is a one-line stub, not a parity bug.
5. **Session model:** one standalone brain service, N clients,
   `hello <username>` handshake. Shared base world + per-session pathfinder
   (`CacheSyncWorld` gives per-instance caching natively; fan block deltas out
   as the block-update events its cache invalidation listens for). Replace
   "new connection kills previous client". Mod stops spawning Node per client →
   connect with retry (also fixes the dead-socket wedge: `connected` never
   clears when the reader thread exits).
6. **Control protocol fixes:** drop `brainTick`'s `yaw != 0 || pitch != 0`
   sentinel (drops a legitimate 0/0 look) — send an explicit `hasLook` flag or
   always-apply; smooth rotation Java-side or brain-side per the decision above.
7. **Pre-seed snapshots (optional, per map):** one-time Java-side dump command
   capturing the client's Via-translated 1.8.9 view of each Pit map
   (Castle/Corals/Elements/Genesis/Seasons, ~15 MB each on disk) so the brain
   knows the full map beyond render distance. Do NOT anvil-load the 1.20.2
   region files directly — that would require a hand-rolled 1.20→1.8.9 mapping
   and can silently disagree with ViaRewind.
8. **Cleanups:** `launch.bat` has a bash `export JAVA_HOME=` line inside a .bat
   (dead); tracked empty files `160` and `=` in repo root.

## Execution-fidelity goals (2026-07-31)

Two known gaps between "a path is found" and "the bot reaches the goal fast
and robustly." Recorded here so future work has explicit intent.

### 1. Strict path adherence (NOW) → exit-block tolerance (LATER)

Today the executor follows the A\* path **strictly**: each move must reach its
exact `exit` point (see `PathExecutor.moveReachedForPath` / `arrived` checks and
the per-kind tolerances in `MovementExecutor.arrivalTolerance`, currently a few
tenths of a block). The bot cannot take a shorter line, cut a corner, or
settle for "good enough" placement if the planner's endpoint is slightly off.

- **Later:** add an **exit-block tolerance** layer. A move should be considered
  satisfied when the bot occupies the *target block* (the move's exit cell)
  within a looser envelope, and — when several moves are colinear — the bot
  should be able to chain them without stopping at each node. This must be
  driven by **our own simulator** (it already knows vanilla physics precisely),
  not by ad-hoc distance thresholds, so the tolerance is provably "I will still
  land cleanly on the next support." Park for now; design after speed work.

### 2. The bot is slow — rotations + no sprint-jump on flat ground

Two compounding causes, both grounded in the current code:

- **Rotation rate is capped per-tick** and turning blocks forward progress.
  `ClientInput.apply()` snaps `player.rotationYaw` to whatever yaw the
  executor emits (`ClientInput.java:38-40`), but each executor limits how far
  that target advances toward the desired heading via `smoothTurnToward()`.
  Rates today: Walk `14°/tick` (280°/s), Jump `16°/tick`, Neo align `12°/tick`.
  Worse, `WalkExecutor.walkMayAdvance()` (lines 37-43) refuses to move forward
  until the yaw error drops to ≤60°, so the bot *stops and rotates in place*
  at corners. On multi-turn paths this is most of the wall-clock time.
  (Note: `CameraSmoother` at 420°/s is purely the *visual* camera; it does
  not touch `player.rotationYaw` and does not affect movement speed.)
- **WalkExecutor never sprint-jumps.** It holds `forward + sprint` with
  `jump=false` (`WalkExecutor.java:33`). Sprint-jumping adds the +0.2 boost
  (`MovementSimulator.java:47, 418-422`) and runs at ~5.6 b/s vs walking's
  ~4.3 b/s — ~25% faster. JumpExecutor and NeoExecutor already sprint-jump;
  only flat-ground walking gives that speed up.

**Intent:** make the bot sprint-jump **as much as possible** on walkable
segments, and raise/anticipate rotation so it doesn't stop to turn — **without
breaking the parkour / Neo / drop sims**, which depend on a known, stable
launch state. See the plan in `docs/superpowers/plans/`.

## Parked

- **Cut A (path-level hand-off):** brain returns move lists, Java executes via
  its existing ExecutorMap. Revisit only if Cut B's exec-over-IPC proves
  unreliable in practice. Would need: external-path entry point into the Java
  executor layer, move-type name mapping, deviation → replan protocol.
- If adapter-hole grinding on the fake bot ever gets tedious: a loopback
  node-minecraft-protocol server in the brain process would let a *real*
  mineflayer bot connect locally (adapter becomes a protocol shim instead of a
  Proxy object). Heavier build, only worth it if the Proxy approach fights back.

## Modifying the Node pathfinder (dev loop)

- `mcpf-src` is a symlinked `file:` dependency (edits are live after rebuild)
  and its own git repo on branch `2026-rewrite` — effectively our fork already.
- Loop: edit `mcpf-src/src/*.ts` → `npm run build` (tsc) → restart brain.
- Prefer the public API over core edits where possible: `createPlugin(opts)`,
  `pathfinder.setExecutor(provider, Executor)`, `setOptimizer(...)`,
  `dropMovment(provider)`; `movementProviders` and goals are exported. Custom
  moves/costs can be registered from path-server.js without touching upstream.
- Core edits are fine when needed — keep them small and rebase-able on upstream
  pulls, since staying close to upstream is the whole point of the brain.
