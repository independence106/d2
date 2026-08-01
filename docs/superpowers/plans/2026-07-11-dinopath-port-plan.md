# DinoPath Port — Master Implementation Plan (6 phases)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. This master file defines shared constraints + the cross-phase **interface contract**; each phase has its own detailed plan file `2026-07-11-dinopath-P{0..5}-*.md`.

**Goal:** Faithfully port the mineflayer `minecraft-pathfinding` library (2026-rewrite) to a standalone Minecraft 1.8.9 Forge client mod (`com.dino`), preserving architecture, algorithms, and cost math while re-targeting the mineflayer/prismarine surface onto real 1.8.9 classes.

**Architecture:** Bottom-up layered port. Pure algorithm/physics layers are JUnit-tested off-game; world/executor layers run on the client thread as a tick-driven state machine (no async). One physics engine serves both the headless A* search and the live executor lookahead.

**Tech Stack:** Java 8, ForgeGradle 2.1-SNAPSHOT, MC 1.8.9 (`1.8.9-11.15.1.2318-1.8.9`), mappings `stable_22`, SpongePowered Mixin 0.7.11, shadow plugin, JUnit 4. Source of truth: `C:\Users\JasonZ\mcpf-src` (TS). Spec: `docs/superpowers/specs/2026-07-11-dinopath-port-design.md`.

---

## Global Constraints

Every task's requirements implicitly include this section. Exact values:

- **Minecraft:** `1.8.9-11.15.1.2318-1.8.9`; mappings `stable_22`; `sourceCompatibility = targetCompatibility = 1.8`.
- **Build:** ForgeGradle `2.1-SNAPSHOT`, `mixingradle 0.6-SNAPSHOT`, mixin `0.7.11-SNAPSHOT`, shadow `2.0.4`. `group = "com.dino"`, `archivesBaseName = "dinopath-core"`, mod id `dinopath`, coremod plugin `com.dino.core.DinoPathLoadingPlugin`, `MixinConfigs = "mixins.dinopath.json"`.
- **BUILD ENVIRONMENT (critical):** requires **JDK 8** — Gradle 4.5 + ForgeGradle 2.1 do NOT run on the machine's default JDK 21. The gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.jar` + `.properties`, Gradle 4.5) is copied from `C:\Users\JasonZ\DinoWar\mod\`. **Canonical build/test command (use verbatim for every `./gradlew` call):**
  ```bash
  cd /c/Users/JasonZ/DinoPath && JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot" ./gradlew <args>
  ```
  `gradle.properties` also pins `org.gradle.java.home=C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot` as a belt. First run downloads MC/Forge (slow, minutes).
- **Full port:** every `src/**` and `examples/**/*-movement/**` file is ported, including upstream-disabled/unused code (`pp.ts`, `post/replacement*.ts`, `performer.ts`, `world/utils.ts`). Nothing dropped; only headless bot-boot shells are adapted to in-game commands.
- **Actuation:** `KeyBinding` toggling (`KeyBinding.setKeyBindState(keyCode, bool)`) for the 7 controls; `BotProxy` saves/restores prior key state and clears all 7 on cancel/abort/complete.
- **Determinism:** all pathfinding/physics math in `double`. Ported `com.dino.util.Vec3d`/`AABB` (not MC `Vec3`/`AxisAlignedBB`) for internal math; convert at MC boundary only.
- **No async:** everything is synchronous, advanced one step per `ClientTickEvent`. No threads for search/execution (time-slice on the client thread).
- **Physics fidelity:** engine matches real 1.8.9 vanilla movement (jump 0.42, gravity 0.08, drag 0.98, step 0.5, **no sprint-jump boost**, pre-1.13 water). Verified by golden-vector harness (P2 gate) before providers build on it.
- **Package/tree:** mirror `src/` (Java-legal): `abstract/`→`core`, `mineflayer-specific/` flattened. Layout table in spec §3 is authoritative.
- **TDD + frequent commits:** each task = failing test → run(fail) → minimal impl → run(pass) → commit. Commit messages `feat(pN): …` / `test(pN): …`.
- **Porting rule:** each port task cites the exact source file(s) under `mcpf-src`; the executor reads that file as the behavioral spec and translates it to the Java target signature given in the task. Tests are written fresh in Java (not ported from TS) and define observable behavior.

---

## Cross-phase Interface Contract

These are the canonical signatures phases depend on. A phase's "Produces" must match these exactly; a later phase's "Consumes" reads from here. **This is the single source of type truth** — if a detailed phase plan needs a signature not listed here, it adds it here first.

### `com.dino.util` (P0)
```java
public final class Vec3d {                    // mutable, double; ports vec3 API
  public double x, y, z;
  public Vec3d(double x, double y, double z);
  public Vec3d clone();
  public Vec3d offset(double dx,double dy,double dz);   // new Vec3d
  public Vec3d translate(double dx,double dy,double dz); // in-place, returns this
  public Vec3d plus(Vec3d o); public Vec3d minus(Vec3d o); public Vec3d scaled(double s);
  public Vec3d floored(); public Vec3d normalize(); public double dot(Vec3d o);
  public double norm(); public double distanceTo(Vec3d o); public double xzDistanceTo(Vec3d o);
  public net.minecraft.util.Vec3 toMc(); public net.minecraft.util.BlockPos toBlockPos();
  public static Vec3d fromMc(net.minecraft.util.Vec3 v);
}
public final class AABB {                     // ports @nxg-org AABB
  public double minX,minY,minZ,maxX,maxY,maxZ;
  public AABB(double minX,double minY,double minZ,double maxX,double maxY,double maxZ);
  public boolean collides(AABB o); public boolean intersects(AABB o);
  public boolean containsVec(Vec3d v); public AABB expand(double x,double y,double z);
  public AABB extend(double x,double y,double z); public AABB clone();
  public java.util.List<Vec3d> toVertices();
  public static AABB fromBlock(Vec3d pos); public static AABB fromBlockPos(Vec3d pos);
  public static AABB fromMc(net.minecraft.util.AxisAlignedBB bb);
  public net.minecraft.util.AxisAlignedBB toMc();
}
public final class AABBUtils {
  public static AABB getPlayerAABB(Vec3d position, double width, double height);
  public static AABB[] getUnderlyingBBs(...); // see MovementUtils
}
public final class Costs { /* public static final double WALK_ONE_BLOCK_COST=4.633; ... COST_INF=1_000_000; COST_HEURISTIC; static double[] FALL_N_BLOCKS_COST; static double velocity(int t); static double distanceToTicks(double d); */ }
public final class Task<T> { /* CompletableFuture-backed: promise(); finish(T); error(Throwable); done(); */ }
```

### `com.dino.core` (P0) — pure algorithm
```java
public interface PathData { String hash(); double cost(); }
public class PathNode<D extends PathData> { public D data; public PathNode<D> parent; public double g,h; public int heapIdx=-1; public double f(); public PathNode<D> update(double g,double h,D data,PathNode<D> parent); }
public class CPathNode<D extends PathData> extends PathNode<D> { public CPathNode(double g,double h,D data,PathNode<D> parent); }
public class BinaryHeapOpenSet<D extends PathData, N extends PathNode<D>> { public void push(N n); public N pop(); public void update(N n); public int size(); public boolean isEmpty(); }
public interface Goal<D> { boolean isEnd(D node); double heuristic(D node); }
public interface MovementProvider<D extends PathData> { boolean sanitize(); java.util.List<D> getNeighbors(D org, java.util.Set<String> closed); }
public interface Algorithm<D extends PathData> { MovementProvider<D> movementProvider(); }
public enum PathStatus { NO_PATH, TIMEOUT, PARTIAL, SUCCESS, PARTIAL_SUCCESS, CANCELED }
public class Path<D extends PathData, M extends MovementProvider<D>, A extends Algorithm<D>> { public PathStatus status; public double cost; public double calcTime; public int visitedNodes, generatedNodes; public M movementProvider; public java.util.List<D> path; public A context; }
public class AStar<D extends PathData, M extends MovementProvider<D>> implements Algorithm<D> { public AStar(M mp, Goal<D> goal, D start, double timeout, double tickTimeout, double searchRadius, double differential); public Path<D,M,?> compute(); }
public class AStarBackOff<D extends PathData, M extends MovementProvider<D>> extends AStar<D,M> {}
// static <D extends PathData> List<D> reconstructPath(PathNode<D> node)
```

### `com.dino` root (P0/P4)
```java
public class Move implements PathData {                 // ports move.ts
  public final int x,y,z; public String hash(); public double cost;
  public Vec3d targetPos, entryPos, exitPos, entryVel, exitVel;
  public java.util.List<PlaceHandler> toPlace; public java.util.List<BreakHandler> toBreak;
  public MovementProvider<Move> moveType; public MovementExecutor optimizedExecutor;
  public java.util.Map<String,Object> metadata; public Move parent;
  public static Move startMove(Vec3d pos, Vec3d vel, MovementProvider<Move> mt);
  public static Move fromPrevious(double cost, Vec3d pos, Move prev, MovementProvider<Move> mt, java.util.List<PlaceHandler> place, java.util.List<BreakHandler> brk);
  public static Move fromPreviousState(double cost, EntityState state, Move prev, MovementProvider<Move> mt, java.util.List<PlaceHandler> place, java.util.List<BreakHandler> brk);
  public Move clone(); public Vec3d vec(); public Vec3d toVecCenter(); public Vec3d exitRounded(int digits);
}
public class PathNode extends com.dino.core.PathNode<Move> {}   // ports mineflayer-specific/node.ts
```

### `com.dino.world` (P1)
```java
public interface World { int minY(); RayType raycast(Vec3d from, Vec3d dir, double range, java.util.function.Predicate<Object> matcher); Object getBlock(Vec3d pos); BlockInfo getBlockInfo(Vec3d pos); Integer getBlockStateId(Vec3d pos); void cleanup(); }
public class BlockInfo { public boolean replaceable,canFall,walkthrough,safe,physical,liquid,climbable,openable,solidFull,additionalLoaded; public double height,dY; public int type; public Vec3d position; public boolean isInvalid(); public boolean waterAround(); public boolean fallBlockOver(); public AABB[] getBBs(); public void loadAdditionalInfo(Movement m); public static void init(); public static BlockInfo fromBlock(Object b); public static BlockInfo SOLID(Vec3d p), AIR(Vec3d p), WATER(Vec3d p), REPLACEABLE(Vec3d p); /* static Set<Integer> climbables,liquids,waters,replaceables,carpets,fences,scaffoldingBlockItems,blocksToAvoid,blocksCantBreak,gravityBlocks,openable,interactableBlocks,mlgItems; */ }
public class CacheSyncWorld implements World { public CacheSyncWorld(BotProxy bot); }
```

### `com.dino.compat` (P1)
```java
public class BotProxy {                       // the mineflayer Bot adapter
  public Vec3d position(); public Vec3d velocity(); public double yaw(); public double pitch();
  public boolean onGround(); public double height(); public boolean isInWater();
  public void setControl(String k, boolean v); public boolean getControl(String k); public void clearControls();
  public void look(double yaw,double pitch); public void lookAt(Vec3d v,boolean force);
  public net.minecraft.util.MovingObjectPosition raycast(Vec3d from,Vec3d dir,double range);
  public World world(); public PathingUtil pathingUtil();
  public net.minecraft.client.entity.EntityPlayerSP player();
  // break/place (P4): void startDig(BlockPos,EnumFacing); void stopDig(); void placeBlock(BlockPos ref, Vec3d face, ...);
}
```

### `com.dino.physics` (P2)
```java
public interface ControlLike { boolean sprint,sneak,jump,forward,back,left,right; void set(String k,boolean v); boolean get(String k); }
public class ControlState implements ControlLike, Cloneable { public static ControlState DEFAULT(); public static ControlState COPY_BOT(BotProxy b); public void reset(); public ControlState clone(); }
public class EntityState { public Vec3d pos, vel; public double yaw,pitch; public boolean onGround; }
public class PlayerState extends EntityState { public boolean isCollidedHorizontally,isCollidedVertically,isInWater,jumpQueued; public int age; public double height; public ControlState control; public AABB getBB(); public void update(BotProxy b); public PlayerState clone(); }
public interface EntityPhysics { void simulate(SimulationContext ctx, World world); }   // one tick
public class BotcraftPhysics implements EntityPhysics {}                                    // 1.8.9 tick
public class SimulationContext { public PlayerState state; public Vec3d position(); public static SimulationContext fromBot(EntityPhysics engine, BotProxy bot); }
@FunctionalInterface public interface SimulationGoal { boolean test(PlayerState s,int ticks); }
@FunctionalInterface public interface Controller { void accept(PlayerState s,int ticks); }
@FunctionalInterface public interface OnGoalReach { void accept(PlayerState s); }
public class BaseSimulator { public BaseSimulator(EntityPhysics physics); public EntityPhysics physics; public SimulationContext ctx; public PlayerState simulateUntil(SimulationGoal goal, OnGoalReach onGoal, Controller controller, SimulationContext ctx, World world, int maxTicks); }
```

### `com.dino.movements` (P2/P3)
```java
public class MovementOptions { /* 21 fields from spec §movement; buildMovementOptions(partial) */ }
public abstract class Movement { protected BotProxy bot; protected World world; protected MovementOptions settings; /* travelCost, safeOrBreak, safeOrPlace, breakCost, placeCost, safeToBreak, safe, getBlock, getBlockInfo(Raw) */ }
public abstract class SimMovement extends Movement { protected BaseSimulator sim; protected SimulationContext simCtx; }
public abstract class MovementProvider extends Movement implements com.dino.core.MovementProvider<Move> { public abstract Vec3d[] movementDirs(); public abstract void provideMovements(Move start, java.util.List<Move> storage, Goal<Move> goal, java.util.Set<String> closed); }
public class MovementHandler implements com.dino.core.MovementProvider<Move> { public static MovementHandler create(BotProxy bot, World world, ExecutorMap execMap, MovementOptions s); public java.util.List<Move> getNeighbors(Move cur, java.util.Set<String> closed); }
public final class Controls { public static void strafeMovement(PlayerState s, Vec3d next, boolean strict, double minDist); public static void smartMovement(PlayerState s, Vec3d next, boolean sprint, double minDist); public static void botStrafeMovement(BotProxy b, Vec3d next, boolean strict, double minDist); public static void botSmartMovement(BotProxy b, Vec3d next, boolean sprint, double minDist); public static double wrapRadians(double r); public static double wrapDegrees(double d); }
public class JumpCalculator { public JumpInfo findJumpPoint(Vec3d goal, int maxTicks); }
public class ParkourJumpHelper { public Vec3d findGoalVertex(AABB goal); public boolean simJumpFromEdge(AABB[] src, Vec3d goal, Vec3d eye); public boolean simFallOffEdge(Vec3d goal, Vec3d tgt); public boolean simForwardMove(Vec3d goal, Vec3d eye, boolean jump, SimulationGoal... c); public boolean simBackupJump(Vec3d goal, Vec3d eye, Vec3d backup, Vec3d org); }
@FunctionalInterface public interface ExclusionArea { double apply(BlockInfo b); }
// registry types:
// NOTE: every concrete MovementProvider MUST declare a public (BotProxy, World, MovementOptions)
// constructor — MovementHandler.create reflectively instantiates providers from ExecutorMap keys
// (faithful port of the TS `new M(bot, world, opts)`). Executors are built via BuildableMoveExecutor
// factories (supports config-bound executors like BridgeExecutor.withConfig).
public interface BuildableMoveProvider { MovementProvider build(BotProxy b, World w, MovementOptions s); }
public interface BuildableMoveExecutor { MovementExecutor build(BotProxy b, World w, MovementOptions s); }
public final class MovementSetup extends java.util.LinkedHashMap<Class<? extends MovementProvider>, BuildableMoveExecutor> {}
public final class ExecutorMap extends java.util.LinkedHashMap<Class<? extends MovementProvider>, MovementExecutor> {}
```

### `com.dino.movements.interact` (P3/P4)
```java
public abstract class InteractHandler { public static final int reach=4; public abstract boolean needToPerform(); public abstract InteractType getType(); public PerformInfo performInfo(BotProxy b, int ticks); public java.util.concurrent.CompletableFuture<Void> perform(BotProxy b, MovementExecutor exec, InteractOpts opts); public void abort(BotProxy b); }
public class PlaceHandler extends InteractHandler { public static PlaceHandler fromVec(Vec3d v, InteractType t); }
public class BreakHandler extends InteractHandler { public static BreakHandler fromVec(Vec3d v, InteractType t); }
public enum InteractType { WATER, SOLID, REPLACEABLE }
```

### `com.dino.movements.executors` (P4)
```java
public abstract class MovementExecutor extends Movement {
  public boolean aborted; public InteractHandler cI();
  public void onInit(Move m, int idx, java.util.List<Move> path);          // = performInit
  public TickResult onAlign(Move m, int tick, Goal<Move> goal);            // = _align/align
  public TickResult onTick(Move m, int tick, int idx, java.util.List<Move> path); // = _performPerTick
  public boolean isComplete(Move start, Move end, CompleteOpts o); public void reset(); public void abort(Move m);
  /* look/isLookingAt/simForward/postInitAlignToPath helpers */
}
public enum TickResult { CONTINUE, COMPLETE, ERROR_CANCEL, ERROR_ABORT, ERROR_RESET }
```

### `com.dino.producers`, `com.dino.post`, `com.dino` orchestration (P4)
```java
public interface PathProducer { java.util.List<Move> getCurrentPath(); AStarSpec getAstarContext(); AdvanceRes advance(); }
public class AdvanceRes { public Path<Move,MovementHandler,?> result; public AStarSpec astarContext; }
public class ContinuousPathProducer implements PathProducer {}
public class PartialPathProducer implements PathProducer {}
public abstract class MovementOptimizer { public int identEndOpt(int index, java.util.List<Move> path); }
public class Optimizer { public java.util.List<Move> compute(); }
public class OptimizationRegistry {}
public class PathExecutor { public void onClientTick(); public void perform(java.util.List<Move> path, Goal<Move> goal); }
public class PathingUtil { public void refresh(); public net.minecraft.item.ItemStack bestHarvestingTool(Object block); public double digCost(Object block); }
public class ThePathfinder {
  public ThePathfinder(BotProxy bot, PathfinderOptions opts);
  public void setExecutor(Class<? extends MovementProvider> p, BuildableMoveExecutor e);
  public void addOptimizer(Class<? extends MovementProvider> p, MovementOptimizer o, BuildableMoveExecutor e, int prio);
  public void dropMovement(Class<? extends MovementProvider> p);
  public void goto_(Goal<Move> goal);   // 'goto' is a Java keyword → goto_
  public void cancel(); public void interrupt(int timeout, boolean cancelCalc, String reason); public void reset(String reason);
  public void onClientTick();           // drives compute + PathExecutor
  public boolean isPathing();
}
```

### `com.dino.exceptions` (P4)
```java
public class CancelError extends RuntimeException {}
public class AbortError extends RuntimeException {}
public class ResetError extends RuntimeException {}
public class ManualResetError extends ResetError {}
public class TickAdvanceError extends RuntimeException {}
```

---

## Phase overview & task index

Each phase is a separate detailed plan file. Definition-of-Done (DoD) gates from spec §6. Task counts are the units expanded (each = failing test → impl → commit) in the phase file.

| Phase | Detailed plan file | Tasks | DoD gate |
|---|---|---|---|
| **P0** Skeleton + core algorithm | `2026-07-11-dinopath-P0-core.md` | ~14 | JUnit: heap invariants, A* shortest-path on synthetic grid, reconstructPath, fall-cost table parity |
| **P1** World layer | `2026-07-11-dinopath-P1-world.md` | ~10 | In-game: BlockInfo correctness on curated blocks; raycast parity; settled block-update events |
| **P2** Physics simulator | `2026-07-11-dinopath-P2-physics.md` | ~12 | Golden-vector: engine reproduces recorded 1.8.9 trajectories; JumpCalculator/ParkourJumpHelper parity |
| **P3** Movement providers | `2026-07-11-dinopath-P3-providers.md` | ~16 | Neighbor-set + cost parity vs. captured reference for fixed worlds; cache-shift == rebuild |
| **P4** Executors + orchestration | `2026-07-11-dinopath-P4-exec.md` | ~20 | In-game: walk/jump/drop/tower/parkour to GoalBlock; cancel/interrupt/reset; mid-path recompute |
| **P5** Example plugins | `2026-07-11-dinopath-P5-plugins.md` | ~14 | In-game: ladders, neos, bridging each register + perform on a test course |

### P0 task index (fully detailed in P0 file)
0.1 Gradle/mixin scaffold + `DinoPathMod` + run config + JUnit wiring · 0.2 `Vec3d` · 0.3 `AABB`+`AABBUtils` · 0.4 `Costs`+fall table · 0.5 `Task` · 0.6 `PathData`/`PathNode`/`CPathNode` · 0.7 `BinaryHeapOpenSet` · 0.8 `Goal`/`Algorithm`/`MovementProvider`/`Path`/`PathStatus` · 0.9 `reconstructPath` · 0.10 `AStar` · 0.11 `AStarBackOff` · 0.12 `Move`+`PathNode`(mc) · 0.13 `alg` `AStarSpec`/`AStarNeighbor`/`PathProducer` iface · 0.14 `goals` base+`GoalBlock`/`GoalNear`/`GoalNearXZ`.

### P1 task index
1.1 `BotProxy` (read surface) · 1.2 `World` iface + `RayType` · 1.3 `BlockInfo` static sets/init (1.8.9 IDs) · 1.4 `BlockInfo.fromBlock` derivation · 1.5 `BlockInfo.getBBs`/`loadAdditionalInfo` · 1.6 `CacheSyncWorld` (LRU + getBlock/getBlockInfo/getBlockStateId) · 1.7 `raycast` → `world.rayTraceBlocks` · 1.8 `InteractableBlocks` (pruned) · 1.9 `CustomBlockEvents` (Forge/Mixin + settled debounce) · 1.10 `WorldUtils.fasterGetBlock` (full-port completeness).

### P2 task index
2.1 `ControlState` · 2.2 `EntityState`/`PlayerState` (+`getBB`/`update`) · 2.3 `SimulationContext`+`fromBot` · 2.4 `EntityPhysics` iface · 2.5 `BotcraftPhysics` movement-input+friction+drag+gravity · 2.6 collision sweep + step-0.5 + onGround/water flags · 2.7 `BaseSimulator.simulateUntil` · 2.8 `Controls` (strafe/smart + wrap) · 2.9 `JumpSim` + static controllers · 2.10 `MovementUtils` (`stateLookAt`/`getUnderlyingBBs`/`leavingBlockLevel`) · 2.11 `JumpCalculator` · 2.12 `ParkourJumpHelper`. Golden-vector harness across 2.5–2.12.

### P3 task index
3.1 `MovementOptions`+`buildMovementOptions` · 3.2 `Movement` base (cost helpers) · 3.3 `SimMovement` · 3.4 `MovementProvider` base + local-cache accessors · 3.5 `MovementHandler` 19×19×7 cache + shift · 3.6 `preloadInteractData` · 3.7 `MovementSetup`/`ExecutorMap` registry · 3.8 `ExclusionArea`+`sumExclusionAreas` · 3.9 `InteractHandler`/`PlaceHandler`/`BreakHandler` (cost+performInfo) · 3.10 `Forward` · 3.11 `Diagonal` · 3.12 `ForwardJump` · 3.13 `ForwardDropDown`+`DropDownProvider`+`StraightDown` · 3.14 `StraightUp` · 3.15 `ParkourForward`+`ParkourDiagonal` · 3.16 baritone `MovementAscend`/`Descend`/`Diagonal`+`MovementHelper` + `pp` `ForwardJumpSimMovement`.

### P4 task index
4.1 `com.dino.exceptions` (5) · 4.2 `MovementExecutor` base tick contract + look/sim helpers · 4.3 `BotProxy` write surface + `MovementInput`/KeyBinding actuation · 4.4 interact `perform`/`abort` (packet handshake) · 4.5 `IdleMovementExecutor` · 4.6 `NewForwardExecutor` · 4.7 `ForwardJumpExecutor`+`NewForwardJumpExecutor` · 4.8 `ForwardDropDownExecutor` · 4.9 `StraightDownExecutor` · 4.10 `StraightUpExecutor` · 4.11 `ParkourForwardExecutor`+`ParkourDiagonalExecutor` · 4.12 `PathingUtil` · 4.13 `ContinuousPathProducer` · 4.14 `PartialPathProducer` · 4.15 `MovementOptimizer`+`Optimizer` · 4.16 `LandStraightAheadOpt`/`DropDownOpt`/`ForwardJumpUpOpt`+`OptimizationRegistry` · 4.17 `Replacer`/`ReplacementHandler`/`Performer` (full-port, unwired) · 4.18 `PathExecutor` RunnerStage machine · 4.19 `ThePathfinder` API + tick compute + event resets · 4.20 `/dinopath` command harness + in-game DoD.

### P5 task index
5.1 ladders providers (4) · 5.2 ladders executors (5)+around-corner · 5.3 `LadderSetup` · 5.4 neos `NeoProvider` · 5.5 `NeoAlignUtils` · 5.6 `NeoJumpHelper`+`NeoRotateUtils` · 5.7 `NeoExecutor`+`NeoSetup` · 5.8 bridging `BridgeConfig`/`BridgeUtils`/`PathSplicer` · 5.9 bridging `modes/*` (Base/Normal/GodBridge/Breezily) · 5.10 `BridgeExecutor` · 5.11 `BridgeOptimizer`+`BridgeProvider` · 5.12 `BridgeSetup` · 5.13 example command harnesses (adapted from `bridge.ts`/`ladder.ts`/`neo.ts`) · 5.14 plugin in-game DoD course.

---

## Reference-parity tooling (allowed per spec §7)

A small Node harness over `C:\Users\JasonZ\mcpf-src` emits reference data consumed by Java tests:
- `tools/ref/neighbors.js` — load a fixed fake world, print `getNeighbors` sets + costs (P3 parity).
- `tools/ref/physics.js` — print per-tick trajectories for scripted controls (P2 golden vectors).
Outputs are checked into `src/test/resources/ref/` as JSON; Java tests assert equality within tolerance.
