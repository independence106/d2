# Branch summary: `mineflayer-test`

_As of 2026-07-25 (66e5059). Base for the `world-remove` branch._

## What this branch is

Replaces the in-progress Java port of the mineflayer pathfinder with a **Node
"brain" running the REAL mineflayer** — real world, real physics, real
pathfinder (`@nxg-org/mineflayer-pathfinder` from `mcpf-src`), real executors.
The Java mod is reduced to a **pipe + hands**: it streams world data in and
replays control output.

## Architecture: pure-sim replay over a loopback

```
Java mod (real 1.8.9 client)                Brain (Node, spawned by the mod)
  chunks, streamed continuously ──► loopback nmp server ──► sim bot's real bot.world
  goto (start pose + target)    ──► teleport sim bot ──► pf.goto — sim bot WALKS
                                     the whole route ITSELF (own physics/executors)
  controls   ◄──────────────────── the recording: one controls msg per sim tick
  (keys+aim)                        Java replays FIFO, one per client tick
                                    → the real bot follows the simulated path
```

- **No per-tick feedback from Java into the sim.** Both feedback variants
  failed live (authoritative overwrite aborted jumps — "too many failures";
  drift corrections caused false "Goal reached"). Java's per-tick state is only
  (a) the start pose at goto time and (b) the divergence watchdog's input.
- **Divergence watchdog**: real-vs-sim gap (>1.25 horiz / >1.5 y for 4 states),
  or sim finishing while the real bot is elsewhere, triggers an automatic
  re-goto of the same goal from the real pose (fresh teleport + recording).
  Capped at 6 rapid replans → "Goto failed: replay keeps diverging".
- **Honest outcomes**: "Goal reached!" requires BOTH sim and real arrival;
  no-path resolves as "No path — sim stopped at …" (mcpf resolves goto()
  silently on no-path).

## Key files

Node (tools/path-server/):
- `lib/loopback-server.js` — minimal nmp 1.8.9 server: prismarine-chunk columns
  fed from Java (`feedBlocks`), spawn handshake (login → map_chunk → position →
  update_health), `teleport()` for goto start poses.
- `lib/session.js` — one Java socket = one session = one real mineflayer bot on
  the loopback; goto/teleport/recording/watchdog logic; wire protocol.
- `lib/conversions.js` — MC degrees ↔ mineflayer radians.
- `test/` — 8 tests incl.: real bot spawns on loopback & reads fed blocks; sim
  walks a step-up (jump) path end-to-end; unfaithful real bot triggers replans
  (never false success); unreachable goal reports "No path".
  Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test`

Java (src/main/java/com/dino/):
- `DinoPathMod.java` — spawns/connects the brain, streams state per tick,
  **streams new chunks every second** (one-shot snapshot truncated the world —
  root cause of the multi-minute hangs AND false goal-reached), replays one
  recorded controls tick per client tick, feeds the ESP.
- `bridge/PathBridge.java` — TCP bridge; **FIFO controls queue** (latest-wins
  could skip the jump tick); status clears the queue; sendGoto drops stale tail.
- `bridge/WorldSnapshot.java` — chunk-section walk (1.8.9 `id<<4|meta`);
  `streamNewChunks` incremental streaming with a sent-chunk set.
- `render/BrainPath.java` + `render/PathRenderer.java` — ESP: **white line =
  execution path** (sim trajectory streamed per tick), magenta = real bot's
  actual trail, dim green/boxes = A* plan + current-move highlight.

Wire protocol (newline JSON): Java→brain `state/block/blocks/goto/stop`;
brain→Java `controls {keys,yaw,pitch,hasLook,moveIndex,sx,sy,sz} / path / status`.

## Verified

- Headless: full suite green (8/8), incl. the step-up jump case that failed live.
- Live on test_server_ac: chunk streaming ~1.7M blocks/9s; elevated follow to
  (141,73,126) — paths in 30–120ms, real bot climbs and arrives; "Goal
  reached!" only on verified dual arrival; watchdog replans on falls.

## Known limitations / next

- Drift is inherent to open-loop replay (start-pose sampling gap, FIFO
  underrun insertions, sin-table vs Math.sin, no entities in sim world —
  notably the followed player pushes the real bot but not the sim). Watchdog
  bounds it; per-goto divergence stats logging is a proposed next diagnostic.
- Block break/place (obsidian) not yet streamed; N-bots-one-brain fanout
  designed-for but not built; rotation smoothing (AC-friendliness) later.
- The Java-side pathfinder port (com.dino core/movements/physics/…) is now
  DEAD CODE kept only as the no-brain fallback — removing it is the purpose of
  the `world-remove` branch.

Docs: spec `docs/superpowers/specs/2026-07-25-dinopath-loopback-brain-design.md`,
plan `docs/superpowers/plans/2026-07-25-loopback-brain.md`, `docs/BACKLOG.md`.
