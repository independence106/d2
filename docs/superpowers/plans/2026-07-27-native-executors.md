# Native Executors Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace TS-ported movement executors with Java-native implementations designed for Forge 1.8.9's tick cycle, using the same BotcraftPhysics sim engine.

**Architecture:** New `NativeMovementExecutor` base class with 2-method interface (`init`/`tick`). PathExecutor gains a `SETUP→RUN` stage path and routes `Forward` moves to the native executor. Both old and new executor systems coexist during migration.

**Tech Stack:** Java 8, Forge 1.8.9, BotcraftPhysics (existing port), Gradle 4.5

## Global Constraints

- Java 8 source level (Gradle 4.5 + Forge 1.8.9 constraint)
- Build with `JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"`
- All new classes in package `com.dino.movements.native`
- Old executors remain functional during migration — both systems coexist
- Each task committed independently with descriptive message

---

### Task 1: NativeMovementExecutor Base Class

**Files:**
- Create: `src/main/java/com/dino/movements/native/NativeMovementExecutor.java`
- Reference: `src/main/java/com/dino/movements/executors/MovementExecutor.java` (sim setup pattern)
- Reference: `src/main/java/com/dino/movements/Movement.java` (parent class)

**Interfaces:**
- Consumes: `BotProxy`, `World`, `MovementOptions` (from Movement parent)
- Produces: `abstract void init(Move, int, List<Move>)`, `abstract TickResult tick(Move, int, int, List<Move>)`, `protected void setupSim()`

- [ ] **Step 1: Create directory and file**

```bash
mkdir -p src/main/java/com/dino/movements/native
```

- [ ] **Step 2: Write NativeMovementExecutor.java**

```java
package com.dino.movements.native;

import com.dino.Move;
import com.dino.compat.BotProxy;
import com.dino.movements.Movement;
import com.dino.movements.MovementOptions;
import com.dino.movements.executors.TickResult;
import com.dino.physics.BaseSimulator;
import com.dino.physics.BotcraftPhysics;
import com.dino.physics.EntityPhysics;
import com.dino.physics.SimulationContext;
import com.dino.util.AABBUtils;
import com.dino.util.Vec3d;
import com.dino.world.World;

import java.util.List;

/**
 * Base class for Java-native movement executors.
 *
 * <p>Unlike the TS-ported {@code MovementExecutor}, native executors use a
 * two-method interface ({@link #init} + {@link #tick}) designed for Forge's
 * tick cycle.  Rotation and movement happen concurrently in {@code tick()}.
 * Simulation is used for both control decisions AND failure detection.
 *
 * <p>Subclasses must implement:
 * <ul>
 *   <li>{@link #init(Move, int, List)} — called once before first tick</li>
 *   <li>{@link #tick(Move, int, int, List)} — called every pre-physics tick,
 *       returns {@link TickResult#COMPLETE} or {@link TickResult#CONTINUE}</li>
 * </ul>
 */
public abstract class NativeMovementExecutor extends Movement {

    /** Physics engine (BotcraftPhysics, shared across all executors). */
    protected EntityPhysics engine;

    /** Multi-tick simulation runner. */
    protected BaseSimulator sim;

    /** Simulation context — snapshotted from bot when needed. */
    protected SimulationContext simCtx;

    /**
     * @param bot      the bot proxy (controls + state)
     * @param world    the block world
     * @param settings movement options (allowJumpSprint, etc.)
     */
    public NativeMovementExecutor(BotProxy bot, World world, MovementOptions settings) {
        super(bot, world, settings);
        setupSim();
    }

    /** Initialise the simulation engine and context. */
    protected void setupSim() {
        this.engine = new BotcraftPhysics(this.world);
        this.sim = new BaseSimulator(this.engine);
        this.simCtx = new SimulationContext(null);
    }

    /**
     * Called once before the first {@link #tick} call for a move.
     * Use this to run JumpCalculator, set up ParkourJumpHelper, etc.
     *
     * @param move  the current move being executed
     * @param index move index in the path
     * @param path  the full remaining path
     */
    public abstract void init(Move move, int index, List<Move> path);

    /**
     * Called every pre-physics tick during execution.
     * Handles rotation, movement controls, sim-based decisions,
     * and completion / failure detection.
     *
     * @param move  the current move
     * @param tick  tick counter (0-based, increments each call)
     * @param index move index in the path
     * @param path  the full remaining path
     * @return {@link TickResult#COMPLETE} when the move is done,
     *         {@link TickResult#CONTINUE} to keep running
     */
    public abstract TickResult tick(Move move, int tick, int index, List<Move> path);

    // ── Shared sim helpers (to be populated as executors need them) ────

    /**
     * Predict the bot's position after {@code ticks} simulation steps
     * from the current live state.  Controls default to what the bot
     * currently has set.
     *
     * @param ticks number of physics ticks to simulate
     * @return the predicted position
     */
    protected Vec3d predictPosition(int ticks) {
        SimulationContext ctx = SimulationContext.fromBot(this.engine, this.bot);
        for (int i = 0; i < ticks; i++) {
            ctx.state.control.set("jump", false);
            ctx.state.jumpQueued = false;
            this.engine.simulate(ctx, this.world);
        }
        return ctx.state.pos.clone();
    }

    /**
     * Check whether the simulated bot would collide horizontally within
     * {@code ticks} and make no XZ progress — indicating a wall block.
     *
     * @param ticks simulation lookahead
     * @return true if the bot is predicted to be stuck against a wall
     */
    protected boolean simWouldCollide(int ticks) {
        SimulationContext ctx = SimulationContext.fromBot(this.engine, this.bot);
        Vec3d start = ctx.state.pos.clone();
        for (int i = 0; i < ticks; i++) {
            ctx.state.control.set("jump", false);
            ctx.state.jumpQueued = false;
            this.engine.simulate(ctx, this.world);
        }
        if (!ctx.state.isCollidedHorizontally) return false;
        double dx = ctx.state.pos.x - start.x;
        double dz = ctx.state.pos.z - start.z;
        return (dx * dx + dz * dz) < 0.001; // no XZ progress
    }

    /**
     * Snapshots the live bot state into {@link #simCtx} and returns it.
     * Call before running simUntil / simJump / etc.
     */
    protected SimulationContext refreshSimCtx() {
        this.simCtx = SimulationContext.fromBot(this.engine, this.bot);
        return this.simCtx;
    }
}
```

- [ ] **Step 3: Compile**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
```

Expected: BUILD SUCCESSFUL

- [ ] **Step 4: Commit**

```bash
git add src/main/java/com/dino/movements/native/NativeMovementExecutor.java
git commit -m "feat(native): add NativeMovementExecutor base class with 2-method interface"
```

### Task 2: NativeForwardExecutor

**Files:**
- Create: `src/main/java/com/dino/movements/native/NativeForwardExecutor.java`

**Interfaces:**
- Consumes: `NativeMovementExecutor` base class, `TickResult`, `SimulationContext`, `AABBUtils`, `Vec3d`
- Produces: `NativeForwardExecutor` — handles walk + step-up, no phase machine

- [ ] **Step 1: Write NativeForwardExecutor.java**

```java
package com.dino.movements.native;

import com.dino.Move;
import com.dino.compat.BotProxy;
import com.dino.movements.Controls;
import com.dino.movements.MovementOptions;
import com.dino.movements.executors.TickResult;
import com.dino.physics.SimulationContext;
import com.dino.util.AABBUtils;
import com.dino.util.Vec3d;
import com.dino.world.BlockInfo;
import com.dino.world.World;

import java.util.List;

/**
 * Java-native Forward executor.
 *
 * <p>Walks from entry to exit, handling 1-block step-ups naturally.
 * Rotation and movement happen concurrently in {@link #tick}.
 * No ALIGN/INIT/PERFORM phase machine — just walk.
 *
 * <p>Sim is used for:
 * <ul>
 *   <li>Step-up jump decision (is a jump viable from here?)</li>
 *   <li>Wall-collision detection (are we stuck?)</li>
 *   <li>Completion check (inherited via isComplete sim)</li>
 * </ul>
 */
public class NativeForwardExecutor extends NativeMovementExecutor {

    public NativeForwardExecutor(BotProxy bot, World world, MovementOptions settings) {
        super(bot, world, settings);
    }

    @Override
    public void init(Move move, int index, List<Move> path) {
        bot.clearControls();
    }

    @Override
    public TickResult tick(Move move, int tick, int index, List<Move> path) {
        Vec3d exitPos = move.exitPos;
        Vec3d botPos = bot.position();

        // 1. Look toward exit (rotation + movement concurrent)
        lookAt(exitPos);

        // 2. Always walk forward
        bot.setControl("forward", true);
        bot.setControl("sprint", bot.food() > 6);

        // 3. Step-up: jump if exit is higher and sim says jump is viable
        boolean isStepUp = exitPos.y > botPos.y;
        if (isStepUp) {
            boolean shouldJump = simCanJump(move);
            bot.setControl("jump", shouldJump);
        } else {
            bot.setControl("jump", false);
        }

        // 4. Failure detection: sim ahead to check for wall collision
        if (tick > 2 && simWouldCollide(3)) {
            throw new com.dino.exceptions.CancelError(
                "NativeForward: stuck against wall at " + botPos);
        }

        // 5. Completion check using standard isComplete sim
        if (isComplete(move, 2)) {
            return TickResult.COMPLETE;
        }

        return TickResult.CONTINUE;
    }

    // ── Step-up jump sim ────────────────────────────────────────────

    /**
     * Simulate a jump from the current position and check whether it
     * lands safely without overshooting or hitting a wall.
     *
     * <p>Matches the TS {@code canJump} logic: hold jump for up to 20
     * ticks, then check overshoot/collision/landing.
     */
    private boolean simCanJump(Move move) {
        if (!settings.allowJumpSprint) return false;
        if (!bot.onGround()) return false;

        refreshSimCtx();
        Vec3d entryPos = move.entryPos;
        Vec3d exitPos = move.exitPos;

        this.sim.simulateUntil(
            (state, ticks) -> (ticks > 0 && state.onGround)
                || state.isCollidedHorizontally,
            null,
            (state, ticks) -> state.control.set("jump", true),
            this.simCtx,
            this.world,
            20
        );

        // Overshot above entry?
        if (simCtx.state.pos.y > entryPos.y) return false;

        // Travelled past exit?
        double simDist = entryPos.xzDistanceTo(simCtx.state.pos);
        double exitDist = entryPos.xzDistanceTo(exitPos);
        if (simDist > exitDist + 0.4) return false;

        // Hit a wall?
        if (simCtx.state.isCollidedHorizontally) return false;

        // Landed safely?
        return simCtx.state.onGround;
    }

    // ── Completion ──────────────────────────────────────────────────

    /**
     * Standard isComplete: simulate {@code ticks} forward with no jump,
     * then check AABB overlap with exit block floor.
     */
    private boolean isComplete(Move move, int ticks) {
        Vec3d target = move.exitPos;
        refreshSimCtx();
        for (int i = 0; i < ticks; i++) {
            simCtx.state.control.set("jump", false);
            simCtx.state.jumpQueued = false;
            this.engine.simulate(simCtx, this.world);
        }

        Vec3d predPos = simCtx.state.pos;
        Vec3d floorPos = new Vec3d(
            Math.floor(target.x),
            Math.floor(target.y - 1),
            Math.floor(target.z)
        );

        BlockInfo below = this.world.getBlockInfo(floorPos);
        if (!below.physical) return fallbackComplete(move);

        var playerBB = AABBUtils.getPlayerAABB(predPos, 0.599, 1.8);
        var blockBBs = below.getBBs();
        if (blockBBs == null) return fallbackComplete(move);

        boolean collides = false;
        for (var bb : blockBBs) {
            if (bb.collides(playerBB)) {
                collides = true;
                break;
            }
        }

        if (collides && predPos.y >= below.height) return true;
        return fallbackComplete(move);
    }

    private boolean fallbackComplete(Move move) {
        Vec3d exitPos = move.exitPos;
        return bot.position().xzDistanceTo(exitPos) < 0.2
            && Math.abs(bot.position().y - exitPos.y) < 0.01
            && bot.onGround();
    }

    // ── Rotation ────────────────────────────────────────────────────

    private void lookAt(Vec3d target) {
        bot.lookAt(target.x, target.y + bot.height(), target.z);
    }

    private void lookAt(double x, double y, double z) {
        double dx = x - bot.position().x;
        double dy = y - (bot.position().y + bot.height());
        double dz = z - bot.position().z;
        double yaw = Math.atan2(-dx, dz); // MC yaw convention
        double pitch = -Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
        bot.look(yaw, pitch);
    }
}
```

- [ ] **Step 2: Compile**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
```

Expected: BUILD SUCCESSFUL

- [ ] **Step 3: Commit**

```bash
git add src/main/java/com/dino/movements/native/NativeForwardExecutor.java
git commit -m "feat(native): add NativeForwardExecutor — walk + step-up, no phase machine"
```

### Task 3: PathExecutor — Native Routing + SETUP/RUN Stages

**Files:**
- Modify: `src/main/java/com/dino/PathExecutor.java`

**Interfaces:**
- Consumes: `NativeMovementExecutor`, `TickResult`, `Move`, existing `PathExecutor` fields
- Produces: `SETUP` + `RUN` stage support, native executor routing in `prepareNextMove`

- [ ] **Step 1: Add import for NativeMovementExecutor**

In `PathExecutor.java`, add import near line 12 (after existing executor imports):

```java
import com.dino.movements.native.NativeMovementExecutor;
```

- [ ] **Step 2: Add SETUP stage to RunnerStage enum**

Read lines 47-62 to find the `RunnerStage` enum. Add `SETUP` between `IDLE` and `ALIGN`:

```java
    private enum RunnerStage {
        /** No active move; call prepareNextMove next tick. */
        IDLE,
        /** Calling currentExecutor.init() then transitioning to RUN. */
        SETUP,
        /** Calling currentExecutor.onAlign() each tick. (legacy TS-ported path) */
        ALIGN,
        /** Calling currentExecutor.onInit() (synchronous, single-tick). (legacy) */
        INIT,
        /** Calling currentExecutor.onTick() each tick. (legacy TS-ported path) */
        PERFORM,
        /** Optimizing the path before execution. */
        OPTIMIZE,
    }
```

- [ ] **Step 3: Add native executor fields**

Add after `private MovementExecutor currentExecutor;` (near line 74):

```java
    /** Native executor (2-method interface), or null if using legacy TS-ported path. */
    private NativeMovementExecutor nativeExecutor;
```

- [ ] **Step 4: Clear native executor on perform()**

In the `perform()` method (near line 170), add with other cleanup:

```java
        nativeExecutor = null;
```

- [ ] **Step 5: Add SETUP stage to the tick() switch**

Read the stage loop (near line 255). Add SETUP case after IDLE:

```java
                    case SETUP:
                        stageAdvanced = processSetupStage();
                        break;
```

- [ ] **Step 6: Add SETUP/RUN stage handling to processIdleStage**

In `processIdleStage()` (near line 405), when a move is found and the executor is native, go to SETUP instead of ALIGN:

Read `prepareNextMove()` to find where `setStage(RunnerStage.ALIGN)` is called. Add native routing logic.

Actually — read the `prepareNextMove()` method (lines 549+) to find where it sets the stage. We need to intercept and route to SETUP for native executors.

- [ ] **Step 7: Add processSetupStage method**

Add after `processIdleStage()`:

```java
    /**
     * Process the SETUP stage: call native executor init(), then
     * transition directly to RUN.
     * @return always true (stage→PERFORM for legacy, native uses
     *         PERFORM stage with native tick callback)
     */
    private boolean processSetupStage() {
        if (currentMove == null || nativeExecutor == null) return false;

        if (DinoDebug.on()) {
            DinoDebug.log("SETUP[{}] exec={} {}",
                    currentIndex, nativeExecutor.getClass().getSimpleName(), botState());
        }

        nativeExecutor.init(currentMove, currentIndex, currentPath);
        // Native executors use the PERFORM stage but call nativeExecutor.tick()
        // instead of currentExecutor.onTick().  The processPerformStage method
        // already has the routing switch — see below.
        setStage(RunnerStage.PERFORM);
        tickCount = 0;
        return true;
    }
```

- [ ] **Step 8: Modify processPerformStage to route native tick**

In `processPerformStage()` (near line 474), before the `currentExecutor.onTick` call, add native routing:

Inside `processPerformStage()`, change:

```java
        TickResult result = currentExecutor.onTick(currentMove, tickCount, currentIndex, currentPath);
```

To:

```java
        TickResult result;
        if (nativeExecutor != null) {
            result = nativeExecutor.tick(currentMove, tickCount, currentIndex, currentPath);
        } else if (currentExecutor != null) {
            result = currentExecutor.onTick(currentMove, tickCount, currentIndex, currentPath);
        } else {
            return false;
        }
```

- [ ] **Step 9: Modify prepareNextMove to detect native executors**

In `prepareNextMove()`, after `currentExecutor` is assigned (via `lookupExecutor`), check if it's a `NativeMovementExecutor`:

After the line where `currentExecutor` is set, add:

```java
        if (currentExecutor instanceof com.dino.movements.native.NativeMovementExecutor) {
            nativeExecutor = (com.dino.movements.native.NativeMovementExecutor) currentExecutor;
            currentExecutor = null; // use native path only
            setStage(RunnerStage.SETUP); // skip ALIGN/INIT
        } else {
            nativeExecutor = null;
            // existing ALIGN path unchanged
        }
```

- [ ] **Step 10: Null-guard nativeExecutor in null checks**

Search for `if (currentExecutor != null)` in tick() and process stages. In places where operations are performed on currentExecutor (like `currentExecutor.tickGradualLook()`), add nativeExecutor guard:

```java
        if (nativeExecutor != null) {
            // Native executors handle their own look interpolation via tick()
        } else if (currentExecutor != null) {
            currentExecutor.tickGradualLook();
        }
```

- [ ] **Step 11: Update checkStuck to show native executor name**

In `checkStuck()` (near line 342), update the name lookup:

```java
            String moveName;
            if (nativeExecutor != null) {
                moveName = nativeExecutor.getClass().getSimpleName();
            } else if (currentExecutor != null) {
                moveName = currentExecutor.getClass().getSimpleName();
            } else {
                moveName = "?";
            }
```

- [ ] **Step 12: Compile**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
```

Expected: BUILD SUCCESSFUL (may need iteration on the exact edit locations)

- [ ] **Step 13: Commit**

```bash
git add src/main/java/com/dino/PathExecutor.java
git commit -m "feat(native): add SETUP/RUN routing for NativeMovementExecutor in PathExecutor"
```

### Task 4: Route Forward Moves to NativeForwardExecutor

**Files:**
- Modify: `src/main/java/com/dino/ThePathfinder.java`
- Modify: `src/main/java/com/dino/DinoPathMod.java`

**Interfaces:**
- Consumes: `NativeForwardExecutor`, existing executor registration in ThePathfinder
- Produces: Forward moves route to native executor; other moves unchanged

- [ ] **Step 1: Read the existing Forward executor registration**

Read ThePathfinder.java around line 971 (the `addExecutor` or `registerMovement` method) to find where Forward executor is registered. Also check DinoPathMod.java lines 45-70 for the movement provider map.

- [ ] **Step 2: Register NativeForwardExecutor for Forward provider**

In `ThePathfinder.java`, in the executor setup section, replace or add alongside the Forward registration:

```java
        // Native Forward executor (replaces TS-ported NewForwardExecutor)
        this.movements.put(
            com.dino.movements.providers.Forward.class,
            new com.dino.movements.native.NativeForwardExecutor(bot, w, defaultMoveSettings)
        );
```

The exact location depends on where existing Forward executor is registered. Read the file to find the exact spot.

- [ ] **Step 3: Add import in ThePathfinder.java**

```java
import com.dino.movements.native.NativeForwardExecutor;
```

(if needed — may work with fully-qualified names)

- [ ] **Step 4: Remove timer-based repath from DinoPathMod**

Read `DinoPathMod.java` lines 368-400 (the per-move repath section). Remove or comment out the PER_MOVE_REPATH block since native executors handle their own failure detection.

- [ ] **Step 5: Compile**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
```

Expected: BUILD SUCCESSFUL

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/dino/ThePathfinder.java src/main/java/com/dino/DinoPathMod.java
git commit -m "feat(native): route Forward moves to NativeForwardExecutor, remove timer repath"
```

### Task 5: Test NativeForwardExecutor End-to-End

**Files:**
- No code changes — verification only

- [ ] **Step 1: Launch brain server + test server + client**

Ensure brain server is running:
```bash
cd tools/path-server && start start.bat
```

Ensure Minecraft 1.8.9 test server is running (port 25565).

Launch client:
```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew runClient --rerun-tasks
```

- [ ] **Step 2: Test simple Forward path**

In game chat: `./goto <x> <y> <z>` where the bot is on flat ground and the target is a few blocks away with no obstacles.

Expected:
- Bot faces target and walks forward
- No ALIGN freeze
- Bot arrives at target
- Console shows SETUP→PERFORM transitions, not ALIGN→INIT→PERFORM

- [ ] **Step 3: Test Forward step-up path**

Target a location with a 1-block step between bot and goal.

Expected:
- Bot walks toward step, jumps up at the block face
- Bot climbs the step and continues to goal
- No "zero velocity" deadlock

- [ ] **Step 4: Test mixed path (Forward + ForwardJump + ParkourForward)**

Target a location requiring all three move types.

Expected:
- Forward moves use native executor (SETUP→PERFORM)
- ForwardJump and ParkourForward still use old TS-ported executors (ALIGN→INIT→PERFORM)
- Both systems coexist without errors
- Bot reaches goal or fails with meaningful CancelError

- [ ] **Step 5: Check console for native executor logs**

Look for `SETUP` in console output. Verify it shows for Forward moves only.

- [ ] **Step 6: If tests pass, commit any log/tuning fixes**

```bash
git add -u
git commit -m "test: verify NativeForwardExecutor handles walk + step-up end-to-end"
```

### Task 6: NativeDiagonalExecutor

**Files:**
- Create: `src/main/java/com/dino/movements/native/NativeDiagonalExecutor.java`

**Interfaces:**
- Consumes: `NativeMovementExecutor`
- Produces: `NativeDiagonalExecutor` — same as Forward but exit has both X and Z offset

- [ ] **Step 1: Write NativeDiagonalExecutor.java**

Same structure as NativeForwardExecutor. The only difference: Diagonal's exit position has both X and Z offset from entry, so the bot naturally walks diagonally when facing the exit. No code change needed from Forward — the exitPos is different, that's all.

```java
package com.dino.movements.native;

import com.dino.Move;
import com.dino.compat.BotProxy;
import com.dino.movements.MovementOptions;
import com.dino.movements.executors.TickResult;
import com.dino.world.World;

import java.util.List;

/**
 * Java-native Diagonal executor.  Identical logic to Forward — the
 * diagonal trajectory is determined by the exitPos coordinates, not
 * by special executor behavior.
 */
public class NativeDiagonalExecutor extends NativeForwardExecutor {

    public NativeDiagonalExecutor(BotProxy bot, World world, MovementOptions settings) {
        super(bot, world, settings);
    }

    // Inherits all Forward behavior — the exitPos having both X and Z
    // offset from entry is what makes it diagonal.
}
```

- [ ] **Step 2: Register in ThePathfinder for Diagonal provider**

```java
this.movements.put(
    com.dino.movements.providers.Diagonal.class,
    new com.dino.movements.native.NativeDiagonalExecutor(bot, w, defaultMoveSettings)
);
```

- [ ] **Step 3: Compile and commit**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
git add src/main/java/com/dino/movements/native/NativeDiagonalExecutor.java src/main/java/com/dino/ThePathfinder.java
git commit -m "feat(native): add NativeDiagonalExecutor (extends Forward — same logic)"
```

### Task 7: NativeForwardJumpExecutor

**Files:**
- Create: `src/main/java/com/dino/movements/native/NativeForwardJumpExecutor.java`

**Interfaces:**
- Consumes: `NativeMovementExecutor`, `JumpCalculator`, `JumpInfo`
- Produces: `NativeForwardJumpExecutor` — sprint-jump with pre-computed timing

- [ ] **Step 1: Write NativeForwardJumpExecutor.java**

```java
package com.dino.movements.native;

import com.dino.Move;
import com.dino.compat.BotProxy;
import com.dino.movements.JumpCalculator;
import com.dino.movements.MovementOptions;
import com.dino.movements.MovementUtils;
import com.dino.movements.executors.TickResult;
import com.dino.util.Vec3d;
import com.dino.world.World;

import java.util.List;

/**
 * Java-native ForwardJump executor.
 *
 * <p>Uses JumpCalculator in init() to find optimal sprint/jump timing,
 * then applies the timing plan in tick().  Forward is always active
 * (even before sprintTick) so the bot builds momentum before jumping.
 */
public class NativeForwardJumpExecutor extends NativeMovementExecutor {

    private JumpCalculator.JumpInfo jumpInfo;

    public NativeForwardJumpExecutor(BotProxy bot, World world, MovementOptions settings) {
        super(bot, world, settings);
    }

    @Override
    public void init(Move move, int index, List<Move> path) {
        bot.clearControls();
        refreshSimCtx();
        JumpCalculator calc = new JumpCalculator(sim, simCtx, world);
        this.jumpInfo = calc.findJumpPoint(move.exitPos, 30);
        if (this.jumpInfo == null) {
            // Fallback: immediate sprint-jump
            this.jumpInfo = new JumpCalculator.JumpInfo(0, 0, Integer.MAX_VALUE);
        }
    }

    @Override
    public TickResult tick(Move move, int tick, int index, List<Move> path) {
        Vec3d exitPos = move.exitPos;

        // Rotation
        lookAt(exitPos);

        if (jumpInfo != null) {
            boolean backingUp = jumpInfo.backTick != Integer.MAX_VALUE
                    && tick < jumpInfo.backTick;

            if (backingUp) {
                bot.setControl("forward", false);
                bot.setControl("back", true);
                bot.setControl("sprint", false);
            } else {
                bot.setControl("back", false);
                bot.setControl("forward", true);
            }

            bot.setControl("sprint", !backingUp && tick >= jumpInfo.sprintTick);

            if (tick >= jumpInfo.jumpTick) {
                bot.setControl("jump", bot.position().y - move.entryPos.y < 0.8);
            } else {
                bot.setControl("jump", false);
            }
        }

        // Failure detection
        if (tick > 5 && tick > jumpInfo.jumpTick + 10 && bot.onGround()) {
            Vec3d botPos = bot.position();
            if (botPos.xzDistanceTo(exitPos) < 0.3 && Math.abs(botPos.y - exitPos.y) < 1.0) {
                return TickResult.COMPLETE; // arrived
            }
            // Jump phase should be done — if not at target, fail
            throw new com.dino.exceptions.CancelError(
                "NativeForwardJump: did not reach target after jump. pos=" + botPos);
        }

        return isComplete(move) ? TickResult.COMPLETE : TickResult.CONTINUE;
    }

    private boolean isComplete(Move move) {
        Vec3d exitPos = move.exitPos;
        return bot.position().xzDistanceTo(exitPos) < 0.3
            && Math.abs(bot.position().y - exitPos.y) < 0.3
            && bot.onGround();
    }

    private void lookAt(Vec3d target) {
        double dx = target.x - bot.position().x;
        double dy = (target.y + bot.height()) - (bot.position().y + bot.height());
        double dz = target.z - bot.position().z;
        double yaw = Math.atan2(-dx, dz);
        double pitch = -Math.atan2(dy, Math.sqrt(dx * dx + dz * dz));
        bot.look(yaw, pitch);
    }
}
```

- [ ] **Step 2: Register in ThePathfinder and compile**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
git add src/main/java/com/dino/movements/native/NativeForwardJumpExecutor.java src/main/java/com/dino/ThePathfinder.java
git commit -m "feat(native): add NativeForwardJumpExecutor with JumpCalculator timing"
```

### Task 8: NativeParkourForwardExecutor

**Files:**
- Create: `src/main/java/com/dino/movements/native/NativeParkourForwardExecutor.java`

**Interfaces:**
- Consumes: `NativeMovementExecutor`, `ParkourJumpHelper`
- Produces: `NativeParkourForwardExecutor` — 3-strategy re-eval every tick

- [ ] **Step 1: Write NativeParkourForwardExecutor.java**

Create the file with the skeleton from the design spec. Wire `ParkourJumpHelper.simForwardMove()`, `simJumpFromEdge()`, `simFallOffEdge()`, and `simBackupJump()` in the `evaluateStrategy()` method. Re-evaluate strategy every tick.

- [ ] **Step 2: Register, compile, test, commit**

```bash
export JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
./gradlew compileJava
git add src/main/java/com/dino/movements/native/NativeParkourForwardExecutor.java src/main/java/com/dino/ThePathfinder.java
git commit -m "feat(native): add NativeParkourForwardExecutor with per-tick strategy re-eval"
```

### Task 9: Remaining Executors + Cleanup

**Files:**
- Create: `NativeParkourDiagonalExecutor.java`, `NativeStraightDownExecutor.java`, `NativeStraightUpExecutor.java`, `NativeForwardDropDownExecutor.java`
- Delete: Old TS-ported executor files (after all migration verified)
- Modify: `PathExecutor.java` — collapse to 2 stages (remove ALIGN/INIT)

- [ ] **Step 1: Port remaining executors** following the same pattern as Forward/ForwardJump/ParkourForward
- [ ] **Step 2: Remove old executor registrations** from ThePathfinder once all native executors registered
- [ ] **Step 3: Delete old executor source files** after verifying full path completion
- [ ] **Step 4: Collapse PathExecutor stages** — remove ALIGN, INIT, OPTIMIZE cases; keep only SETUP and RUN
- [ ] **Step 5: Full integration test** — Forward, Diagonal, ForwardJump, ParkourForward, ParkourDiagonal, mixed paths
- [ ] **Step 6: Final commit**

```bash
git add -A src/main/java/com/dino/
git commit -m "feat(native): complete migration — all executors native, 2-stage PathExecutor"
```
./gradlew compileJava
git add src/main/java/com/dino/movements/native/NativeForwardJumpExecutor.java src/main/java/com/dino/ThePathfinder.java
git commit -m "feat(native): add NativeForwardJumpExecutor with JumpCal
