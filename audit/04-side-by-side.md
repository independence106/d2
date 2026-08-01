# 04 — Side-by-Side Master Comparison

Every subsystem, every move type, every architectural decision — compared.

---

## Brain (Pathfinding)

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Runtime** | mineflayer + prismarine-chunk + npm deps | Pure Node.js stdlib, zero deps |
| **A\* implementation** | Delegated to `@nxg-org/mineflayer-pathfinder` | Hand-written with MinHeap, cooperative yielding |
| **World model** | prismarine-chunk columns via loopback MC server | Custom Map-based WorldStore |
| **Block registry** | prismarine-block (full MC data) | Compile-time RLE table, 4096 states |
| **Collision checks** | Delegated to mineflayer physics | Hand-written AABB overlap + segment/arc clearance |
| **State space** | (x, y, z) only | (x, y, z, overlay, scaffold, mutationDepth, fallDamage) |
| **Mutation sim** | None (path executed separately) | Virtual overlays per-node during A\* |
| **Yielding** | `setInterval(physicsTick, 0)` | `setImmediate` every 256 nodes |
| **Move actions** | None in path output | BREAK/PLACE with BEFORE/DURING phase, state IDs |
| **Tests** | 3 integration tests (session, loopback, conversions) | None visible |

---

## Move Types

| Movement | DinoPath | DinoPath-Lite |
|---|---|---|
| Walk (cardinal) | Forward | WALK |
| Walk (diagonal) | Diagonal | DIAGONAL_WALK |
| Jump up 1 block | ForwardJump | ASCEND |
| Forward + drop | ForwardDropDown | DROP |
| Gap jump (cardinal) | ParkourForward | GAP_JUMP |
| Gap jump (diagonal) | ParkourDiagonal | PARKOUR_DIAGONAL |
| Straight down | StraightDown | STRAIGHT_DOWN |
| Straight up | StraightUp | TOWER (+ place) |
| **Neo (wall parkour)** | ❌ (in plugin, not active) | ✅ NEO — 5-phase FSM |
| **Swimming** | ❌ | ✅ SWIM — pitch control |
| **Climbing** | ❌ (LadderPlugin, not active) | ✅ CLIMB — ladder/vine |
| **Bridging** | ❌ (BridgePlugin) | ✅ BRIDGE — sneak-walk+place |
| **Towering** | ❌ | ✅ TOWER — jump+place |
| **Total working** | 8 | 12 |

---

## Execution

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Execution model** | 4-phase state machine (IDLE→ALIGN→INIT→PERFORM) | Single tick method, per-move-type dispatch |
| **Control representation** | Mutable `boolean[7]`, individual `setControl()` calls | Immutable `InputFrame` (9 keys + yaw + pitch) |
| **Control application** | Piecemeal, scattered through executor code | Atomic `input.apply(frame)` every tick |
| **Between-move gap** | `clearControls()` → one tick zero input | No explicit clear; next move produces fresh frame |
| **Rotation** | Radian↔degree conversion + float truncation | MC degrees directly, no conversion |
| **Physics role** | Validation gate ("should I jump?") | Synthesis engine ("what sequence works?") |
| **Jump timing** | Reactive: snapshot→sim→decide→apply (one tick late) | Pre-computed: search→plan→replay tick-by-tick |
| **Drop control** | Simple sneak+fall | PD controller with 224 param combinations |
| **Neo recovery** | Not implemented | 4-stage: baseline→PD→brute-force→best-effort |
| **Stuck detection** | 80-tick wall impact + 7s watchdog | Per-kind no-progress timeout (35-80 ticks) |
| **Per-move repath** | Every 40 ticks | None |
| **Post-optimizers** | ✅ (LandStraightAheadOpt, DropDownOpt, etc.) | ❌ |
| **Code organization** | Abstract MovementExecutor + plugins | Monolithic PathExecutor.tick() |
| **Status** | **Execution doesn't work — cause unknown** | **Working end-to-end** |

---

## Physics

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Engine** | BotcraftPhysics (~812 lines) | MovementSimulator (~1523 lines) |
| **Source** | Port of mineflayer-physics-util | Custom from-scratch |
| **Collision** | Y→X→Z sequential, step-assist 0.6 | Sweep-and-slide, step-assist 0.6, sneak clamp (256 adj) |
| **Block effects** | Slime bounce, soul sand, cobweb | None (guards reject slime/soul sand) |
| **Potion guards** | None | Rejects speed/slowness/jump boost |
| **Golden tests** | ✅ (walk, sprint, jump, fall JSON traces) | ❌ |

---

## World & Protocol

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Protocol** | Simple: `{type, x, y, z}` | Version 2: epoch/revision/sequence, 10 status types |
| **Handshake** | None | `hello` → `ready` with version check |
| **Stale detection** | MatchChecker (block change → reset if matches path) | 5-point: epoch, revision, sequence, position, support state |
| **Chunk streaming** | WorldSnapshot: every ~1s, ring expansion | WorldStreamer: 1 chunk/tick budget, goal corridor priority |
| **Block ack tracking** | None | ServerBlockAckTracker: 256-entry LRU, sequence watermark |
| **Avoid edges** | None (uses stuck detection + recovery) | 64-entry LRU blacklist fed to planner |
| **Navigation profiles** | None (all moves always enabled) | BASIC / TRAVERSE / BUILD |
| **Goal Y resolution** | None (raw XYZ) | GoalResolver: slab handling, forbidden block detection |
| **Camera smoothing** | None (direct rotation set) | Rate-limited: 420°/s yaw, 300°/s pitch, 250ms settle |
| **Follow mode** | None | POI tracking, 5-tick updates |

---

## Block Interaction

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Break** | BreakHandler: clickBlock + per-tick onPlayerDamageBlock | BlockInteractionController: tool selection + ray-trace + break-time prediction |
| **Place** | PlaceHandler: physics-sim reachability + onPlayerRightClick | BlockInteractionController: face finding + entity collision check |
| **Server ack** | CustomBlockEvents settle watcher (2-tick debounce) | ServerBlockAckTracker: 256-entry LRU, sequence watermark |
| **Scaffold** | Not wired (BridgeExecutor TODO) | ScaffoldInventory: hotbar scan for dirt/cobblestone |
| **Action phases** | None | BEFORE / MOVEMENT / DURING / COMPLETE via MoveActionStateMachine |

---

## Infrastructure

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Code lines (Java)** | ~8000+ | ~6000+ |
| **Code lines (brain)** | ~200 JS + mineflayer deps | ~1600 JS (zero deps) |
| **Source files** | ~40+ (cross-cutting by concern) | ~20 (fewer files, larger) |
| **Abstraction** | High (abstract base classes, interfaces) | Low (monolithic) |
| **Extensibility** | Plugin system (Bridge, Ladder, Neo) | All inline |
| **Testability** | Good (standalone executor classes + golden physics) | Medium (MovementSimulator isolatable; PathExecutor not) |

---

## What DinoPath Has That Lite Doesn't

- Abstract MovementExecutor pipeline with TickResult hierarchy
- Post-optimizer system (merge consecutive moves)
- Plugin architecture for third-party movement types
- Per-move repathing (40-tick adaptive replan)
- Physics golden vectors for regression testing
- Gradual look interpolation (3-tick)
- In-tree Java A\* fallback (ContinuousPathProducer)

## What DinoPath-Lite Has That DinoPath Doesn't

- 12 working movement types (vs 8)
- Atomic InputFrame per tick — no control gaps
- Physics-as-synthesis (findJump/findDrop/findNeo with greedy search)
- PD feedback controllers for drop/neo air
- ServerBlockAckTracker for placement reliability
- Avoid-edge blacklist
- Navigation profiles (BASIC/TRAVERSE/BUILD)
- Goal Y-resolution with slab handling
- Camera smoothing
- Follow mode (POI tracking)
- Zero-dependency brain
- Working end-to-end execution
