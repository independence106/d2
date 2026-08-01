# DinoPath — Faithful 1:1 Java Port of `minecraft-pathfinding` (2026-rewrite)

**Date:** 2026-07-11
**Status:** Design — awaiting review
**Source:** https://github.com/Minecraft-Pathfinding/minecraft-pathfinding (branch `2026-rewrite`), cloned to `C:\Users\JasonZ\mcpf-src`
**Target:** New standalone **Minecraft 1.8.9 Forge** client mod, Java 8, gradle patterned on `DinoWar/mod`.

---

## 1. Goal & scope

Port the mineflayer pathfinding library (**~11.5k LOC `src/` + ~6.1k LOC example plugins**) to Java as faithfully as possible, targeting the **real 1.8.9 client**. Scope agreed with the user:

- **Core** (`src/`): A* + goals + world + physics sim + movements + executors + `ThePathfinder` + post-optimizers + path producers.
- **Example plugins** (`examples/`): `bridging` (godbridge/breezily/normal), `ladders`, `neos` — ported under `com.dino.plugins.*`.
- **Faithful 1.8.9 physics simulator** (deterministic, headless) rather than leaning on live physics.
- **Real-client actuation**: executors drive `EntityPlayerSP` via key/movement input + rotation + `PlayerControllerMP` interactions.

### What "1:1" means here

A *literal* port is impossible: the source calls APIs that do not exist in Java/Forge — `mineflayer.Bot`, `prismarine-block`/`prismarine-registry`, `vec3`, `@nxg-org/mineflayer-physics-util`, `@nxg-org/mineflayer-util-plugin`. mineflayer is a *reimplementation* of Minecraft; our target **is** Minecraft 1.8.9.

Therefore **1:1 = faithful reproduction of architecture, class/method structure, algorithms, and cost math — with the mineflayer/prismarine dependency surface re-targeted onto real 1.8.9 classes.** Same class names, same method decomposition, same search behaviour and constants; the *substrate* changes (`bot.setControlState('jump', true)` → a 1.8.9 key/movement-input call; `world.getBlock()` → `mc.theWorld`). The Java tree mirrors the source tree file-for-file so fidelity is auditable.

---

## 2. Target platform & build

Mirror `DinoWar/mod/build.gradle`:

- ForgeGradle `2.1-SNAPSHOT`, MC `1.8.9-11.15.1.2318-1.8.9`, mappings `stable_22`, Java 8.
- SpongePowered Mixin `0.7.11` (via `mixingradle 0.6`), shadow plugin, coremod/tweaker manifest (`FMLCorePlugin`, `MixinTweaker`, `MixinConfigs`).
- `group = "com.dino"`, `archivesBaseName = "dinopath-core"`, mod id `dinopath`.
- **Independent project** — no dependency on DinoWar. (DinoWar's gradle is a *reference only*.)

Project location: `C:\Users\JasonZ\DinoPath` (sibling of `DinoWar`; rename freely).

Mixins are needed only where we must observe engine events cheaply (block updates, chunk loads) — see §5.7. Most actuation uses public client APIs, not mixins.

---

## 3. Canonical package layout

Root package `com.dino`, subpackages mirroring `src/` (with `abstract/` → `core`, and the `mineflayer-specific/` wrapper flattened away since the whole mod is MC-specific):

| Java package | Source origin | Contents |
|---|---|---|
| `com.dino` | `src/*.ts` root | `ThePathfinder`, `PathExecutor`, `PathingUtil`, `Move`, `PathNode`, `Performer`, `DinoPathMod` (entry) |
| `com.dino.core` | `src/abstract/` | `PathData`, `PathNode`, `CPathNode`, `BinaryHeapOpenSet`, `Goal`, `Algorithm`, `MovementProvider` (iface), `Path`, `PathStatus`, `AStar`, `AStarBackOff`, `reconstructPath` |
| `com.dino.alg` | `src/mineflayer-specific/algs.ts` | `AStar` (specialized), `AStarNeighbor`, `PathProducer` iface, `Path<T>` |
| `com.dino.goals` | `src/mineflayer-specific/goals.ts` | `Goal` base + `GoalBlock/Near/NearXZ/LookAt/MineBlock/PlaceBlock/FollowEntity`, composites, invert, `GoalDynamic` |
| `com.dino.world` | `src/mineflayer-specific/world/` | `World` iface, `BlockInfo`, `CacheSyncWorld`, `InteractableBlocks`, `CustomBlockEvents`, `WorldUtils` (`fasterGetBlock`) |
| `com.dino.physics` | `@nxg-org/mineflayer-physics-util` (reimpl) | `EntityPhysics` iface, `BotcraftPhysics` (1.8.9), `EntityState`, `PlayerState`, `ControlState`, `SimulationContext`, `BaseSimulator`, `SimulationGoal`, `Controller`, `OnGoalReach` |
| `com.dino.movements` | `src/mineflayer-specific/movements/` | `Movement`, `SimMovement`, `MovementOptions`, `MovementProvider`, `MovementHandler`, `MovementSetup`, `Costs`, `Controls`, `MovementUtils`, `JumpCalculator`, `ParkourJumpHelper`, `ExclusionArea` |
| `com.dino.movements.providers` | `movementProviders.ts`, `pp.ts`, `baritone/` | `Forward`, `Diagonal`, `ForwardJump`, `ForwardDropDown`, `StraightDown`, `StraightUp`, `ParkourForward`, `ParkourDiagonal`, `DropDownProvider`, `IdleMovement`, `ForwardJumpSimMovement` (pp, unregistered); `baritone/MovementAscend/Descend/Diagonal` + `MovementHelper` |
| `com.dino.movements.executors` | `movementExecutor.ts`, `movementExecutors.ts` | `MovementExecutor` (base) + 8 concrete executors |
| `com.dino.movements.simulators` | `simulators/jumpSim.ts` | `JumpSim` |
| `com.dino.movements.interact` | `interactionUtils.ts` | `InteractHandler`, `PlaceHandler`, `BreakHandler` |
| `com.dino.producers` | `pathProducers/` | `PathProducer`, `ContinuousPathProducer`, `PartialPathProducer`, `AdvanceRes` |
| `com.dino.post` | `post/` | `MovementOptimizer`, `Optimizer`, `OptimizationRegistry`, `LandStraightAheadOpt`, `DropDownOpt`, `ForwardJumpUpOpt`, `Replacer`, `MovementReplacement`, `ReplacementHandler` |
| `com.dino.exceptions` | `exceptions.ts` | `CancelError`, `AbortError`, `ResetError`, `ManualResetError`, `TickAdvanceError` |
| `com.dino.util` | `src/utils.ts`, `vec3`, util-plugin | `Vec3d`, `AABB`, `AABBUtils`, `RotationUtils`, `Task`, `PathUtils` |
| `com.dino.compat` | (new) | `BotProxy` and the 1.8.9 client adapter (see §5.2) |
| `com.dino.plugins.bridging` | `examples/bridging/` | `BridgeExecutor`, `BridgeOptimizer`, `BridgeProvider`, `BridgeConfig`, `BridgeUtils`, `PathSplicer`, `modes/*` |
| `com.dino.plugins.ladders` | `examples/ladders/` | 4 providers + 5 executors + `AroundCorner*` + `LadderSetup` |
| `com.dino.plugins.neos` | `examples/neos/` | `NeoProvider`, `NeoExecutor`, `NeoAlignUtils`, `NeoJumpHelper`, `NeoRotateUtils`, `NeoSetup` |

---

## 4. Architecture overview

```
                 ThePathfinder  (public API: goto/cancel/interrupt/reset)
                        │  drives, one step per client tick
        ┌───────────────┼─────────────────────────────┐
        ▼               ▼                              ▼
  PathProducer     Optimizer (post)              PathExecutor
  (Continuous/      merge same-type moves        RunnerStage machine:
   Partial)                                        IDLE→ALIGN→INIT→PERFORM
        │                                              │ per tick
        ▼                                              ▼
     AStar / AStarNeighbor  ── getNeighbors ──►  MovementExecutor (×8, +plugins)
        │                                              │ set controls / rotation / interact
        ▼                                              ▼
   MovementHandler  ──►  MovementProvider (×12)   BotProxy → EntityPlayerSP + PlayerControllerMP
        │ neighbor gen        │ cost math               │
        ▼                     ▼                         ▼
   19×19×7 BlockInfo     Costs + physics sim      REAL 1.8.9 CLIENT
   local cache           (JumpSim/JumpCalculator/  (key input, rotation,
        │                 ParkourJumpHelper)        break/place packets)
        ▼                     │
      World  ◄────────────────┘  (headless queries against cached blocks)
   (CacheSyncWorld → mc.theWorld, BlockInfo)

           com.dino.physics : ONE engine (BotcraftPhysics) used by BOTH
           the headless search sim AND the executor's live one-tick lookahead.
```

**The search and the executor share one physics engine.** During A* the engine simulates against cached blocks from an arbitrary `PlayerState`; during execution the same engine simulates one tick from the live player's snapshot (`SimulationContext.fromBot`). Identical results for identical inputs is a hard requirement.

---

## 5. Cross-cutting design decisions

### 5.1 Vec3d & AABB primitives (`com.dino.util`)
The source leans on `vec3`'s rich, **double-precision** API (`minus/plus/scaled/offset/dot/norm/xzDistanceTo/floored/normalize/clone`) and util-plugin's `AABB`/`AABBUtils`. 1.8.9's `net.minecraft.util.Vec3`/`AxisAlignedBB` are immutable, differently named, and mix `float`. **Decision:** port a small `com.dino.util.Vec3d` (mutable, `double`) and `com.dino.util.AABB` matching the JS API 1:1; convert to `Vec3`/`BlockPos`/`AxisAlignedBB` only at the MC boundary. This preserves determinism and keeps the vector-heavy math a mechanical transcription.

### 5.2 `BotProxy` — the central adapter (`com.dino.compat`)
Every `bot.*` call in the source (position, velocity, rotation, control states, `lookAt`, `dig`, `equip`, `blockAtCursor`, `waitForTicks`, events) funnels through **one adapter** over `Minecraft.getMinecraft()`. This is the single most important new abstraction; it localizes the mineflayer→1.8.9 mapping.

| mineflayer | 1.8.9 via BotProxy |
|---|---|
| `bot.entity.position/velocity/yaw/pitch/onGround/height` | `thePlayer.pos*/motion*/rotationYaw/rotationPitch/onGround/height` |
| `bot.setControlState(k,b)` / `clearControlStates()` | movement-input flags (see §5.4) |
| `bot.look(yaw,pitch)/lookAt(vec)` | set `rotationYaw/Pitch` (instant) or gradual (executor state) |
| `bot.world.raycast(...)` | `world.rayTraceBlocks(start,end)` → `MovingObjectPosition` |
| `bot.dig/stopDigging` | `playerController.clickBlock/onPlayerDamageBlock/resetBlockRemoving` |
| `bot._placeBlockWithOptions` | `playerController.onPlayerRightClick(...)` (place packet) |
| `bot.inventory` / `equip` | `thePlayer.inventory` + `currentItem` |
| `bot.blockAtCursor(n)` | `mc.objectMouseOver` / manual raytrace |
| `bot.waitForTicks(n)` | tick-counter in executor state (§5.3) |

### 5.3 Async → tick-driven state machine (the biggest structural change)
The source is `async/await` + `EventEmitter` (`bot.on('physicsTick')`, `await bot.waitForTicks`, promise races, `async*` generators, a Node-only `Atomics.wait`/`_tickCallback` sync-drain in `pathExecutor`). **Java 8 has none of this, and a Forge client mod runs single-threaded on the client thread with one `ClientTickEvent` per tick.** Conversions:

| Source pattern | Java tick-model equivalent |
|---|---|
| `bot.on('physicsTick', cb)` loop | `@SubscribeEvent onClientTick`; one state step per tick |
| `async perform(){ while(!done) await tick }` | `RunnerStage` enum (`IDLE→ALIGN→INIT→PERFORM`), one `switch` step per tick, returns immediately |
| `await bot.waitForTicks(n)` | `int tickCount` field, compare each tick |
| `Promise.race([tickListener, setTimeout])` | `if (tickCount > maxTicks) throw CancelError` |
| `void performInteraction({noAwait:true})` | `pendingInteraction` state field, resolved on later tick / server ack |
| `async*` path generator + `waitForTicks` | producer holds A* state (open/closed/best) across `advance()` calls; time-sliced per tick |
| `waitForPromiseSync` (Atomics) | **deleted** — flow is already synchronous |
| exception flow-control (`Cancel/Abort/Reset`) | caught in central tick handler → state transition |

Executor contract (all synchronous):
```java
enum TickResult { CONTINUE, COMPLETE, ERROR_CANCEL, ERROR_ABORT, ERROR_RESET }
void      onInit(Move m, int idx, List<Move> path);
TickResult onAlign(Move m, int tick, Goal goal);
TickResult onTick (Move m, int tick, int idx, List<Move> path);
```

### 5.4 Movement input actuation
mineflayer's `setControlState('forward'|'back'|'left'|'right'|'jump'|'sneak'|'sprint', bool)` maps to 1.8.9 player input. **Decision (user):** toggle global `KeyBinding` states — `KeyBinding.setKeyBindState(gameSettings.keyBindForward.getKeyCode(), bool)` etc. — for the 7 controls, so the vanilla input pipeline processes them exactly as real key presses. `BotProxy` exposes the same 7 booleans and owns save/restore of prior key state on path start/stop so real player input isn't left stuck. (Trade-off vs. a custom `MovementInput`: this leaks into real input while pathing, which `BotProxy` must guard by clearing all 7 on cancel/abort/complete.)

### 5.5 Physics engine — faithful 1.8.9 (`com.dino.physics`)
Reimplement the physics-util surface the code actually uses (documented exhaustively in the port maps): `EntityPhysics`/`IPhysics`, `BotcraftPhysics`, `PlayerState`, `EntityState`, `ControlState`, `SimulationContext` (`EPhysicsCtx`), `BaseSimulator.simulateUntil`, and the `SimulationGoal`/`Controller`/`OnGoalReach` functional interfaces.

`BotcraftPhysics.simulate(ctx, world)` is one vanilla **1.8.9** tick: apply control-derived acceleration, friction/air-drag, gravity `-0.08`, jump `+0.42`, **0.5 step-assist**, AABB collision sweep/slide against block boxes from `World`/`BlockInfo`, update `onGround`/collision/water flags, `age++`.

**Fidelity anchor:** because our executor drives the *real* 1.8.9 client, the engine must match **real 1.8.9 vanilla** movement (`EntityLivingBase.moveEntityWithHeading` + `Entity.moveEntity`), which is the ground truth the port validates against — not just prismarine's approximation. Confirmed 1.8.9-specific constants:

| Constant | 1.8.9 | Note |
|---|---|---|
| gravity | 0.08 | |
| air drag | 0.98 | |
| jump velocity | 0.42 | vertical only |
| **sprint-jump boost** | **none** | 1.13+ adds horizontal boost; **1.8.9 does not** |
| **step height** | **0.5** | 1.12+ changed to 0.6 |
| ground friction | 0.6 (ice 0.98) | |
| player w/h/eye | 0.6 / 1.8 / 1.62 | |
| water | pre-1.13 sink/rise | no swim state |

`costs.ts` constants (`WALK_ONE_BLOCK_COST=4.633`, jump apex 1.25 / landing 0.25, `FALL_N_BLOCKS_COST[]`, etc.) are 1.8.9-consistent and ported verbatim; a **golden-vector determinism harness** (§7) cross-checks the Java engine against recorded traces.

### 5.6 World & BlockInfo rebuild (`com.dino.world`)
`BlockInfo` derives pathfinding semantics (`physical/walkthrough/safe/liquid/climbable/replaceable/canFall/height/openable/solidFull`) from prismarine block data (`boundingBox`, `shapes[]`, `stateId`, `_properties.waterlogged`, registry names). None of that exists 1:1 in 1.8.9. Rebuild from real block data:

- `boundingBox==='block'` → `block.isFullBlock()/isOpaqueCube()` or non-null collision box.
- `shapes[]` array → 1.8.9 single `getCollisionBoundingBox` (+ `addCollisionBoxesToList` for fences/stairs); fence test → `instanceof BlockFence`; carpet → `instanceof BlockCarpet`.
- `waterlogged` → **always false** (no waterlogging in 1.8.9).
- flat `stateId`/`minStateId` → `Block.getIdFromBlock(b)<<4 | meta`.
- registry-driven `init()` → static init referencing `Blocks.*` constants.
- `interactable.ts` list (~134 modern names) → **pruned** to 1.8.9 (remove shulker/campfire/barrel/etc., rename `trap_door→trapdoor`, `wood_button→wooden_button`, drop entity entries).
- LRU cache (100k, 10s TTL) → Guava `CacheBuilder` or `LinkedHashMap(accessOrder)`.
- `fasterGetBlock`/`utils.ts` and empty `index.ts` → **not ported** (native `getBlockState` is already fast).

### 5.7 Interactions & events
- **Break/place:** `PlaceHandler`/`BreakHandler` `perform*` → `PlayerControllerMP` packet calls with a tick-driven server-ack handshake (not client-only prediction). `performInfo` placement raycast simulation → replicated with `world.rayTraceBlocks` against block AABBs.
- **Block-update / chunk-load resets:** the source's `customBlockEvents` "settled" debounce and chunk-load listeners → Forge event subscriptions + a tick-counter debounce (single-threaded; no `ScheduledExecutorService`). Where a public event is missing, a **Mixin** into `World.setBlockState`/chunk load fills the gap.
- **Dynamic goals:** `GoalDynamic`'s mineflayer `BotEvents` typing → each dynamic goal polls its condition in `onTick(player)` and/or subscribes to a specific Forge event.

### 5.8 Full port — nothing omitted
**Decision (user): port every file faithfully, including upstream-disabled/unused code.** Prefer carrying "useless" code over risking the loss of something useful. Concretely:

- `pp.ts` `ForwardJumpMovement` → ported as `com.dino.movements.providers.ForwardJumpSimMovement`. It is `@ts-nocheck` upstream (compiles loosely); we port the logic as-written into type-correct Java, mark it `@Deprecated`/not-registered-by-default, but it is present and compilable.
- `post/replacement.ts` + `replacements.ts` → ported as `com.dino.post.Replacer`, `MovementReplacement`, `ReplacementHandler` (present, not wired into the default pipeline).
- `performer.ts` → ported as `com.dino.Performer` interface (present even though `PathExecutor` supersedes it).
- `world/utils.ts` `fasterGetBlock` (mineflayer chunk-column hack) → ported as `com.dino.world.WorldUtils.fasterGetBlock` for completeness, but the default `CacheSyncWorld` path uses native `getBlockState` (documented as equivalent). Empty `index.ts` barrels contribute nothing to port.
- Example harness entry files (`bridge.ts`, `ladder.ts`, `neo.ts`, `examples/*.js`, `scripts/*`) → the registration/setup logic (`applyBridgeSetup` etc.) is ported into `*Setup` classes; the demo `main()` that spins up a headless mineflayer bot has no literal 1.8.9-client analog, so it is reproduced as example in-game command handlers / a test harness that mirrors the same call sequence. **Nothing is dropped; only the headless bot-boot shell is adapted.**

Where a genuinely untranslatable construct appears (e.g. a headless bot socket), the spec/plan will call it out explicitly rather than silently omit it.

---

## 6. Phase decomposition (bottom-up)

Each phase is independently buildable and (where possible) testable before the next. **Phase gate = its "Definition of done" holds.**

### P0 — Skeleton + core algorithm  *(pure, JUnit-testable, zero MC)*
- Gradle/mixin project scaffold (from DinoWar), `DinoPathMod` entry, run config.
- `com.dino.util`: `Vec3d`, `AABB`, `AABBUtils`, `Costs` (+ `FALL_N_BLOCKS_COST` generator), `Task`.
- `com.dino.core`: `PathData`, `PathNode`, `CPathNode`, `BinaryHeapOpenSet`, `Goal`/`Algorithm`/`MovementProvider` ifaces, `Path`, `PathStatus`, `AStar`, `AStarBackOff`, `reconstructPath`.
- `com.dino.Move`, `com.dino.PathNode`, `com.dino.alg` (specialized `AStar`/`AStarNeighbor`, `PathProducer` iface).
- `com.dino.goals`: base + `GoalBlock/Near/NearXZ` (MC-free goals).
- **DoD:** JUnit — heap invariants; A* finds shortest path on a synthetic grid `MovementProvider`; `reconstructPath` correctness; fall-cost table matches source values.

### P1 — World layer  *(partial in-game)*
- `com.dino.compat.BotProxy` (read-only surface first).
- `com.dino.world`: `World` iface, `BlockInfo` (1.8.9 derivation), `CacheSyncWorld` (LRU over `mc.theWorld`), `InteractableBlocks`, `CustomBlockEvents` (Forge/Mixin).
- **DoD:** in-game, `BlockInfo` for a curated block set (air/stone/slab/stair/fence/ladder/water/carpet/soul sand) reports correct `physical/walkthrough/liquid/climbable/height/solidFull`; raycast matches `world.rayTraceBlocks`; block-update events fire once "settled".

### P2 — Physics simulator  *(pure + golden-vector JUnit)*
- `com.dino.physics`: `ControlState`, `EntityState`, `PlayerState`, `SimulationContext`, `EntityPhysics`, `BotcraftPhysics` (1.8.9 tick), `BaseSimulator.simulateUntil`, functional ifaces.
- `com.dino.movements`: `Costs` wiring, `Controls` (strafe/smart movement), `MovementUtils`, `JumpCalculator`, `ParkourJumpHelper`; `com.dino.movements.simulators.JumpSim`.
- **DoD:** golden-vector harness — Java engine reproduces recorded 1.8.9 trajectories (walk, sprint, jump, sprint-jump gap, fall, step-up) within tolerance; `JumpCalculator.findJumpPoint` and `ParkourJumpHelper` decisions match reference logs.

### P3 — Movement providers  *(mostly pure)*
- `com.dino.movements`: `Movement`, `SimMovement`, `MovementOptions`, `MovementProvider`, `MovementHandler` (19×19×7 sliding cache + `preloadInteractData`), `MovementSetup` registry, `ExclusionArea`.
- `com.dino.movements.providers`: 12 providers (`Forward/Diagonal/ForwardJump/ForwardDropDown/StraightDown/StraightUp/ParkourForward/ParkourDiagonal/DropDownProvider/IdleMovement`, baritone `Ascend/Descend/Diagonal`).
- `com.dino.movements.interact`: `InteractHandler/PlaceHandler/BreakHandler` (cost + `performInfo` sim; `perform` deferred to P4 actuation).
- **DoD:** given a fixed test world, `MovementHandler.getNeighbors` yields the same neighbor set + costs as the source (compare against a captured reference for representative positions); cache-shift equals rebuild.

### P4 — Executors, orchestration & actuation  *(in-game)*
- `com.dino.movements.executors`: base + 8 executors (`Idle/NewForward/ForwardJump/NewForwardJump/ForwardDropDown/StraightDown/StraightUp/ParkourForward/ParkourDiagonal`).
- `com.dino.PathExecutor` (RunnerStage machine), `com.dino.producers` (Continuous/Partial), `com.dino.post` (Optimizer + 3 optimizers + registry), `com.dino.exceptions`, `com.dino.PathingUtil`, `com.dino.ThePathfinder` (goto/cancel/interrupt/reset, time-sliced compute, event resets).
- `BotProxy` write surface (input/rotation/break/place) + `MovementInput` actuation.
- In-game command (`/dinopath goto x y z`) as the harness.
- **DoD:** in a test world the bot walks, jumps 1-blocks, drops, towers up, and completes a parkour gap to a `GoalBlock`; cancel/interrupt/reset behave; block-update mid-path triggers recompute.

### P5 — Example plugins  *(in-game)*
- `com.dino.plugins.ladders` (medium): 4 providers + 5 executors + around-corner; validates provider+executor extension points and `Move.metadata`.
- `com.dino.plugins.neos` (high): provider + executor + align/jump/rotate utils; validates physics-sim yaw search.
- `com.dino.plugins.bridging` (highest): 3 modes + optimizer + `PathSplicer`; validates optimizer registration + per-tick placement/rotation.
- **DoD:** each plugin registers via the core `setExecutor`/`addOptimizer` API and performs its movement in-game on a purpose-built test course.

**Dependency order:** P0 → P1 → P2 → P3 → P4 → P5. P1 and P2 both depend only on P0 and can overlap; P3 depends on P1+P2; P4 depends on P3; P5 depends on P4.

---

## 7. Testing & verification strategy

- **Pure layers (P0, P2, P3 logic):** JUnit. A* correctness, heap invariants, cost tables, neighbor-set/cost parity vs. captured source reference.
- **Determinism harness (P2):** record trajectories from (a) the real 1.8.9 client and (b) optionally the TS `physics-util` via a small Node script over the cloned source; assert the Java engine reproduces them within tolerance. This is the linchpin of "faithful."
- **Reference-parity captures:** small Node harness over `C:\Users\JasonZ\mcpf-src` emits neighbor sets / jump decisions for fixed worlds → Java tests assert equality.
- **In-game layers (P1, P4, P5):** scripted test worlds + `/dinopath` commands; visual confirmation via the `verify`/`run` skills.
- **Per-phase DoD gates** above are the hard checkpoints.

---

## 8. Risks & open questions

1. **Physics fidelity (highest risk).** Faithfully matching 1.8.9 collision/step/friction is the crux; the whole search quality depends on it. Mitigation: golden-vector harness before building providers on top (P2 gate).
2. **prismarine-physics ≠ real 1.8.9.** The source's constants were tuned to `physics-util`. We anchor to the **real client** (what the executor drives); if a source cost constant conflicts with 1.8.9 reality, real 1.8.9 wins and we note the divergence.
3. **Async→tick conversion correctness.** The Node sync-drain trick is deleted; we must ensure no stage method blocks and that partial-path execution (mutating the shared path list) stays consistent single-threaded.
4. **Break/place server handshake.** Real interactions need packet round-trips vs. mineflayer's prediction — timing tuned to 20 TPS; may need per-action tick budgets.
5. **Plugin tick-sensitivity (bridging/neos).** Rotation lerp and placement timing are PvP-grade; validated last, on dedicated courses.
6. **Mixin footprint.** Prefer public APIs; add mixins only for block-update/chunk events if no clean hook exists.

**Resolved (user):** actuation = **KeyBinding toggling** (§5.4); scope = **full port, nothing omitted** — carry dead/disabled code rather than drop anything (§5.8); verification may use a **Node reference harness** over the cloned source (§7); project at `C:\Users\JasonZ\DinoPath`, mod id `dinopath` (confirmed).

---

## 9. Out of scope

- Non-1.8.9 Minecraft versions; true server-side/headless operation (this is a **client** mod).
- **Not dropped, but adapted:** headless bot-boot shells (`examples/*.ts` `main()`, `webui.js`, `scripts/*`) have no literal client analog — their *logic* is reproduced as in-game commands / a test harness that mirrors the same calls (see §5.8). Nothing in `src/` or `examples/**/*-movement/**` is out of scope.
- Performance tuning beyond behavioural parity (optimize only if a phase misses interactive latency).
