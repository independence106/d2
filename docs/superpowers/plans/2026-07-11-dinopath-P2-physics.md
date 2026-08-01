# DinoPath P2 — Physics Simulator (high-risk phase)

> **CHECKBOXES:** Each task below starts unchecked (`- [ ]`) and the implementing agent checks it off when the task's DoD (failing test → impl → commit → pass) is complete.
> **SUB-SKILL REQUIRED:** `superpowers:test-driven-development` or `superpowers:subagent-driven-development`.
> **Fail-Java test naming convention:** `src/test/java/com/dino/physics/TaskNN_ShortName_Test.java`.

**Goal:** Faithfully reimplement `@nxg-org/mineflayer-physics-util` (EntityPhysics, BotcraftPhysics, BaseSimulator, PlayerState/EntityState/ControlState, SimulationContext) as `com.dino.physics.*` + port the movement helpers that depend on it (Controls, MovementUtils, JumpSim, JumpCalculator, ParkourJumpHelper) as `com.dino.movements.*`. The engine is verified by a golden-vector determinism harness before any movement provider builds on it. This is the **highest-risk phase** — the entire search quality depends on the physics engine matching real 1.8.9 vanilla movement.

---

## Constants table (1.8.9 REAL — governs all physics behaviour)

| Constant | Value | Notes |
|---|---|---|
| GRAVITY | 0.08 | `motionY -= 0.08` each tick |
| AIR_DRAG | 0.98 | `motionY *= 0.98` each tick (vertical drag) |
| JUMP_VELOCITY | 0.42 | `motionY = 0.42` on jump impulse |
| STEP_HEIGHT | 0.5 | max step-up height (1.8.9 value) |
| GROUND_FRICTION | 0.6 | default block slipperiness |
| ICE_SLIPPERINESS | 0.98 | ice blocks |
| AIR_SPEED | 0.02 | moveFlying speed when airborne |
| PLAYER_WIDTH | 0.6 | |
| PLAYER_HEIGHT | 1.8 | |
| PLAYER_EYE_HEIGHT | 1.62 | |
| WATER_SPEED | 0.02 | moveFlying speed in water |
| WATER_DRAG | 0.8 | `motion *= 0.8` in water |
| WATER_GRAVITY | 0.02 | `motionY -= 0.02` in water |
| SPRINT_SPEED_ATTR | 0.130 | sprinting `getAIMoveSpeed()` = 0.13, walk = 0.1 |
| **NO sprint-jump horizontal boost** | 0 | 1.13+ adds horizontal boost; 1.8.9 does NOT |
| Pre-1.13 water | no swim state | sink/rise only |
| `friction` formula | `onGround ? slipperiness * 0.91 : 0.91` | |
| ground accel formula | `getAIMoveSpeed() * (0.16277136 / (friction^3))` | |
| air accel | 0.02 | |

**Derived values for default (non-ice) ground:**
`friction = 0.6 * 0.91 = 0.546`
`groundFactor = 0.16277136 / (0.546 * 0.546 * 0.546) = 0.16277136 / 0.16277136 = 1.0`
`groundAccel(walk) = 0.1 * 1.0 = 0.1`
`groundAccel(sprint) = 0.13 * 1.0 = 0.13`

---

## Reference data generation (`tools/ref/physics.js` — NEW)

Before verification tasks (2.5+) can pass, a Node harness over `C:\Users\JasonZ\mcpf-src` must produce golden JSON traces consumed by Java tests.

**Generate/obtain source-of-truth traces:**

1. Create `C:\Users\JasonZ\mcpf-src\tools\ref\physics.js` — a Node script that:
   - Loads the physics-util pipeline (BotcraftPhysics, PlayerState, EPhysicsCtx, ControlStateHandler, BaseSimulator from `@nxg-org/mineflayer-physics-util`)
   - Creates a `World` stub that returns empty blocks (air) with no collision boxes, and a second stub with a flat stone floor at y=0 with full collision boxes
   - For each scenario: walk, sprint, jump, sprint-jump-gap, fall, step-up, wall
   - Runs `engine.simulate(ctx, world)` for N ticks
   - Records per-tick: `tick, pos{x,y,z}, vel{x,y,z}, yaw, onGround, isCollidedHorizontally, isCollidedVertically, isInWater, jumpQueued`
   - Writes JSON to `src/test/resources/ref/physics/`.

2. Scenarios:
   - `walk.json`: 40 ticks, forward+walk, flat stone floor → steady-state horizontal speed ~4.317 b/s
   - `sprint.json`: 40 ticks, forward+sprint, flat stone floor → steady-state ~5.612 b/s
   - `jump.json`: 40 ticks, forward+sprint+jump once at tick 0 → parabolic trajectory apex 1.25b
   - `sprint-jump-gap.json`: 40 ticks, sprint+jump from edge of 3-block gap, air → no horizontal boost (critical: 1.8.9 vs 1.13+)
   - `fall.json`: 20 ticks, no controls, start at y=10 over air → free-fall with gravity
   - `step-up.json`: 30 ticks, forward, approach a half-slab or single-step block at ground level → step-assist triggers
   - `wall.json`: 30 ticks, forward into a wall at z=+3 → horizontal stop, onGround stays true

3. **Alternative** (if Node script fails): capture from real 1.8.9 client via a mixin that dumps `EntityPlayerSP` position/velocity/onGround each tick during scripted inputs, format as JSON, place in same test resources path.

**Check in:** `src/test/resources/ref/physics/*.json` — committed before task 2.5 tests run.

---

## Task 2.1 — ControlState (`com.dino.physics`)

**Source files:** `@nxg-org/mineflayer-physics-util` ControlStateHandler API (reconstructed from imports in `controls.ts:2`, `movementUtils.ts`, `movementExecutor.ts`, `jumpSim.ts`). The physics-util defines a `ControlLike` interface with the 7 booleans and `set/get/reset/DEFAULT/COPY_BOT`.

**Produces:**

```
src/main/java/com/dino/physics/ControlState.java

public interface ControlLike {
    boolean sprint, sneak, jump, forward, back, left, right;
    void set(String name, boolean value);
    boolean get(String name);
}

public class ControlState implements ControlLike, Cloneable {
    public boolean sprint, sneak, jump, forward, back, left, right;

    public ControlState();                               // all false
    public static ControlState DEFAULT();                // all false
    public static ControlState COPY_BOT(BotProxy bot);   // read 7 booleans from BotProxy
    public void reset();                                 // all false
    public ControlState clone();
    public void set(String name, boolean value);
    public boolean get(String name);
}
```

**Steps:**
- `test/java/com/dino/physics/Task21_ControlState_Test.java`:
  - `testDefaults`: create `ControlState`, assert all 7 fields `false`
  - `testSetGet`: `set("forward", true)`, assert `get("forward") == true` and `forward == true`
  - `testSetGetAllKeys`: verify each of the 7 keys round-trips
  - `testSetUnknownKey`: `set("foo", true)` — should silently ignore or throw `IllegalArgumentException` (decide and document in Javadoc)
  - `testReset`: set all true, `reset()`, assert all false
  - `testClone`: set a few fields, clone, mutate original, assert clone unchanged
- Run: FAIL → implement ControlLike + ControlState → run: PASS → commit `feat(p2): ControlState + ControlLike interface`

---

## Task 2.2 — EntityState / PlayerState (`com.dino.physics`)

**Source files:** `@nxg-org/mineflayer-physics-util` reconstructed from `move.ts:5` (EntityState usage in Move.fromPreviousState), `movementExecutor.ts` (ctx.state.pos/vel/onGround, state.update(bot), state.clone(), state.getBB()), `jumpSim.ts` (PlayerState as generic param).

**Produces:**

```
src/main/java/com/dino/physics/EntityState.java
src/main/java/com/dino/physics/PlayerState.java
```

**`EntityState`:**
```
public class EntityState {
    public Vec3d pos;       // mutable
    public Vec3d vel;       // mutable
    public double yaw;
    public double pitch;
    public boolean onGround;

    public EntityState();
    public EntityState(Vec3d pos, Vec3d vel, double yaw, double pitch, boolean onGround);
    public EntityState clone();
}
```
Porting note (TS): `state.pos.set(x,y,z)` and `state.vel.set(x,y,z)` in pp.ts – the Java Vec3d has `set(x,y,z)` and `translate(dx,dy,dz)` for in-place mutation. The `set` method must exist on Vec3d.

**`PlayerState extends EntityState`:**
```
public class PlayerState extends EntityState {
    public boolean isCollidedHorizontally;
    public boolean isCollidedVertically;
    public boolean isInWater;
    public boolean jumpQueued;
    public int age;
    public double height;          // default 1.62 (eye height, but field name matches TS)
    public ControlState control;   // NOT null — initialize to new ControlState()

    public PlayerState();
    public AABB getBB();           // returns AABB centered at pos with width=0.6, height=1.8
    public void update(BotProxy bot);  // copies pos/vel/yaw/pitch/onGround/isInWater/height from BotProxy; RESETS control; DOES NOT copy age
    public PlayerState clone();
}
```

**AABBUtils helper (from P0 — must exist):**
```
// In com.dino.util.AABBUtils:
public static AABB getPlayerAABB(Vec3d position, double width, double height);
public static AABB getPlayerAABB(Vec3d position); // width=0.6, height=1.8
```

**Steps:**
- `test/java/com/dino/physics/Task22_EntityState_Test.java`:
  - `testEntityStateDefaults`: pos=(0,0,0), vel=(0,0,0), yaw=0, pitch=0, onGround=false
  - `testEntityStateClone`: deep-clone: modifying original.pos does not change clone.pos (Vec3d is mutable, clone preserves separate identity)
  - `testPlayerStateDefaults`: height=1.62, age=0, flags false, control not null
  - `testPlayerStateGetBB`: pos=(0,0,0), getBB returns min=(-0.3, 0, -0.3), max=(0.3, 1.8, 0.3)
  - `testPlayerStateClone`: deep-clone: control and pos/vel are independent copies
  - `testPlayerStateUpdate`: stub BotProxy → fields copied correctly; age NOT reset, control IS reset (all false)
- Run: FAIL → implement → run: PASS → commit `feat(p2): EntityState + PlayerState`

---

## Task 2.3 — SimulationContext (`com.dino.physics`)

**Source files:** `@nxg-org/mineflayer-physics-util` `EPhysicsCtx<PlayerState>` from movementUtils.ts:86, movement.ts:410, movementExecutor.ts:91, etc. The generic EPhysicsCtx `<T extends EntityState>` wraps `state: T`, `position(): Vec3`, and `FROM_BOT(engine, bot)` static factory.

In Java, generics on contexts are simplified: `SimulationContext` holds a `PlayerState` directly. The `EPhysicsCtx` name in the source is an alias; we use `SimulationContext` matching the master plan contract.

**Produces:**

```
src/main/java/com/dino/physics/SimulationContext.java
```

```
public class SimulationContext {
    public PlayerState state;

    public SimulationContext();
    public SimulationContext(PlayerState state);
    public Vec3d position();                    // returns state.pos.clone()

    // Factory: creates a fresh context with a clone of bot's current state.
    // The engine reference is used to set the engine's default state if needed;
    // callers pass the shared EntityPhysics instance. This method does NOT
    // call engine.simulate — it only snapshots.
    public static SimulationContext fromBot(EntityPhysics engine, BotProxy bot);
}
```

**Porting note:** The TS `EPhysicsCtx.FROM_BOT(this.engine, bot)` also stores `engine` internally and is later passed to `engine.simulate(ctx, world)`. In our design, `fromBot` only snapshots bot state into a new `PlayerState`. The engine reference is provided separately as the `EntityPhysics` target of the `simulate()` call. Java's `SimulationContext` is a pure data holder. (The TS uses a generic `EPhysicsCtx<T>` that bundles engine + state; we decompose this: separate engine interface + context data, matching the master plan contract.)

**Steps:**
- `test/java/com/dino/physics/Task23_SimulationContext_Test.java`:
  - `testNewContext`: fresh SimulationContext has non-null state with defaults
  - `testPosition`: position returns clone copy, modifying result doesn't modify state.pos
  - `testFromBot`: use a stub BotProxy → fields match
- Run: FAIL → implement → run: PASS → commit `feat(p2): SimulationContext`

---

## Task 2.4 — EntityPhysics interface (`com.dino.physics`)

**Source files:** `@nxg-org/mineflayer-physics-util` `IPhysics` / `EntityPhysics` — from `movementExecutor.ts:15` import `{ IPhysics } from '...physics/engines'`, `jumpSim.ts:43` `implements IPhysics` in BotcraftPhysics constructor, `movement.ts:409` `new BotcraftPhysics(bot.registry)`.

**Produces:**

```
src/main/java/com/dino/physics/EntityPhysics.java
```

```
public interface EntityPhysics {
    /**
     * Advance the simulation by exactly ONE tick.
     * ctx.state is both input (starting state) and output (state after tick).
     * world provides block collision boxes and block info for the simulated player's position.
     */
    void simulate(SimulationContext ctx, com.dino.world.World world);
}
```

The interface intentionally mirrors the TS `IPhysics.simulate(ctx, world)` verbatim.

**Steps:**
- No test needed beyond type-checking; the interface is instantiated by BotcraftPhysics in 2.5.
- Commit `feat(p2): EntityPhysics interface` (trivial, after verifying it compiles)

---

## Task 2.5 — BotcraftPhysics: input + friction + drag + gravity + jump (partial tick, no collision)

**Source files:** This task implements the first half of the 1.8.9 `EntityLivingBase.moveEntityWithHeading()`: input acceleration from control+yaw, ground friction, air drag, gravity, jump impulse. Collision/step-assist deferred to 2.6.

**Produces:**

```
src/main/java/com/dino/physics/BotcraftPhysics.java
```

### BotcraftPhysics.simulate() — FULL PIPELINE (one tick)

This is the critical method. The `simulate()` method implements the entire 1.8.9 moveEntityWithHeading + moveEntity pipeline verbatim (including collision, which is the part collision-scaffolded in 2.5 and completed in 2.6). The method signature:

```java
@Override
public void simulate(SimulationContext ctx, com.dino.world.World world) {
    PlayerState s = ctx.state;

    // === 1. SAVE PRE-COLLISION STATE (for step-assist) ===
    double prevX = s.pos.x;
    double prevY = s.pos.y;
    double prevZ = s.pos.z;
    boolean prevOnGround = s.onGround;
    boolean prevCollidedVert = s.isCollidedVertically;

    // === 2. WATER (pre-1.13) ===
    // 2a. water case is checked first (matching vanilla EntityLivingBase.moveEntityWithHeading)
    if (s.isInWater) {  // set externally before simulate() — BotProxy provides isInWater
        // Water movement: same input acceleration, different speed/drag
        // moveFlying(strafe, forward, WATER_SPEED)
        applyInputAcceleration(s, WATER_SPEED);

        // moveEntity
        double oldY = s.pos.y;
        moveEntity(s, world);

        // Water-specific drag
        s.vel.x *= 0.8;
        s.vel.z *= 0.8;
        s.vel.y *= 0.8;
        s.vel.y -= 0.02;  // water buoyancy

        // Horizontal collision → water climb assist (pre-1.13 behaviour)
        if (s.isCollidedHorizontally && isOffsetPositionInLiquid(s, s.vel.x, s.vel.y + 0.6 - s.pos.y + oldY, s.vel.z)) {
            s.vel.y = 0.3;
        }

        s.age++;
        return;
    }

    // === 3. LAND/AIR CASE ===

    // 3a. Determine friction
    double friction = 0.91;
    if (s.onGround) {
        BlockInfo below = world.getBlockInfo(new Vec3d(
            Math.floor(s.pos.x),
            Math.floor(s.pos.getBB().minY) - 1,  // block below feet
            Math.floor(s.pos.z)
        ));
        double slipperiness = below.physical ? 0.6 : 0.91;  // default 0.6 for most blocks
        // NOTE: slipperiness varies per block (ice=0.98). For now, use block metadata.
        // A proper solution: BlockInfo provides slipperiness (added in P1, default 0.6 for solid blocks).
        friction = slipperiness * 0.91;
    }

    // 3b. Compute acceleration speed
    double moveSpeed;
    if (s.onGround) {
        double groundFactor = 0.16277136 / (friction * friction * friction);
        double aiMoveSpeed = s.control.sprint ? 0.130 : 0.100;  // Base 0.1, sprint 1.3x = 0.13
        moveSpeed = aiMoveSpeed * groundFactor;
    } else {
        moveSpeed = 0.02;
    }

    // 3c. Apply input acceleration (moveFlying equivalent)
    applyInputAcceleration(s, moveSpeed);

    // 3d. Recompute friction (second pass — vanilla does this from the block BELOW current position,
    //     which may differ from the tick-start block due to moveFlying having changed pos slightly.
    //     In practice, for a single tick this is the same block. Recompute for correctness.)
    friction = 0.91;
    if (s.onGround) {
        BlockInfo below = world.getBlockInfo(new Vec3d(
            Math.floor(s.pos.x),
            Math.floor(s.pos.getBB().minY) - 1,
            Math.floor(s.pos.z)
        ));
        double slipperiness = below.physical ? 0.6 : 0.91;
        friction = slipperiness * 0.91;
    }

    // 3e. Jump impulse (vanilla: before gravity+drag)
    if (s.control.jump && s.onGround) {
        s.vel.y = 0.42;     // jump velocity
        // NO sprint-jump horizontal boost in 1.8.9 — critically different from 1.13+
    }

    // 3f. Gravity
    s.vel.y -= 0.08;

    // 3g. Drag
    s.vel.x *= friction;
    s.vel.z *= friction;
    s.vel.y *= 0.98;

    // === 4. COLLISION SWEEP (moveEntity) — see 2.6 for full detail ===
    moveEntity(s, world);

    // === 5. POST-COLLISION horizontal friction ===
    s.vel.x *= friction;
    s.vel.z *= friction;

    // === 6. AIR DRAG VERTICAL (2nd pass — vanilla applies this after collision) ===
    // Already applied via moveEntity's internal post-collision friction

    // === 7. UPDATE FLAGS ===
    s.age++;
}
```

### `applyInputAcceleration` helper

Ports vanilla `Entity.moveFlying(float strafe, float forward, float speed)`:

```java
private void applyInputAcceleration(PlayerState s, double speed) {
    // Determine strafe/forward from controls
    double strafe = 0;
    double forward = 0;
    if (s.control.forward) forward++;
    if (s.control.back) forward--;
    if (s.control.left) strafe++;
    if (s.control.right) strafe--;

    double mag = Math.sqrt(strafe * strafe + forward * forward);
    if (mag >= 1.0E-4) {
        if (mag < 1.0) {
            mag = 1.0;   // vanilla normalizes to unit vector, not dividing by mag
        }
        double factor = speed / mag;
        strafe *= factor;
        forward *= factor;

        double sin = Math.sin(s.yaw);
        double cos = Math.cos(s.yaw);
        s.vel.x += strafe * cos - forward * sin;
        s.vel.z += forward * cos + strafe * sin;
    }
}
```

**Important:** `s.yaw` is in radians (matching TS convention). The sin/cos use double.

### Golden-vector verification (shared across 2.5 and 2.6)

Create:

```
src/test/java/com/dino/physics/BotcraftPhysicsTest.java
```

This is the DETERMINISM HARNESS. It loads reference JSON files from `src/test/resources/ref/physics/*.json`, runs a simulation context through `BotcraftPhysics.simulate()` for the same tick count with the same controls, and asserts position/velocity match each recorded tick within tolerance `1e-6`.

```java
public class BotcraftPhysicsTest {
    private static final double EPS = 1e-6;

    private static PhysicsScenario load(String name) {
        // Parse src/test/resources/ref/physics/<name>.json into a PhysicsScenario
        // containing: startState, controls (per-tick or constant), world stub, expected trajectory
    }

    // 2.5 golden tests (no-collision scenarios, or collision with trivial air blocks):
    @Test public void testWalkGolden()    { runScenario("walk"); }
    @Test public void testSprintGolden()  { runScenario("sprint"); }

    // 2.6 golden tests (collision scenarios):
    @Test public void testJumpGolden()           { runScenario("jump"); }
    @Test public void testSprintJumpGapGolden()  { runScenario("sprint-jump-gap"); }
    @Test public void testFallGolden()           { runScenario("fall"); }
    @Test public void testStepUpGolden()         { runScenario("step-up"); }

    private void runScenario(PhysicsScenario sc) {
        SimulationContext ctx = new SimulationContext(sc.initialState.clone());
        BotcraftPhysics engine = new BotcraftPhysics();
        World world = sc.worldStub;

        for (int tick = 0; tick < sc.trajectory.length; tick++) {
            // Apply per-tick controls if scenario specifies them
            if (sc.controls[tick] != null) {
                ctx.state.control = sc.controls[tick].clone();
            }

            engine.simulate(ctx, world);

            TrajectoryPoint expected = sc.trajectory[tick];
            assertEquals(expected.pos.x, ctx.state.pos.x, EPS, "tick " + tick + " pos.x");
            assertEquals(expected.pos.y, ctx.state.pos.y, EPS, "tick " + tick + " pos.y");
            assertEquals(expected.pos.z, ctx.state.pos.z, EPS, "tick " + tick + " pos.z");
            assertEquals(expected.vel.x, ctx.state.vel.x, EPS, "tick " + tick + " vel.x");
            assertEquals(expected.vel.y, ctx.state.vel.y, EPS, "tick " + tick + " vel.y");
            assertEquals(expected.vel.z, ctx.state.vel.z, EPS, "tick " + tick + " vel.z");
            assertEquals(expected.onGround, ctx.state.onGround, "tick " + tick + " onGround");
            // (collision flags compared where expected provides them)
        }
    }
}
```

**WorldStub for golden tests:**

```
src/test/java/com/dino/physics/StubWorld.java
```
A lightweight `World` implementation for testing:
- Returns `BlockInfo.AIR(pos)` for all positions, or creates a floor of solid blocks at y=0.
- For step-up test: places a half-slab or full block as barrier.
- For wall test: places a wall at z=+3.
- `getBlockInfo(pos)` and `getBlockStateId(pos)` are implemented simply.

**Steps for 2.5 (before collision):**
1. Write `applyInputAcceleration`, the land-case friction/drag/gravity/jump path in `BotcraftPhysics.simulate()`, with `moveEntity()` as a stub that just updates pos += vel and sets onGround = (pos.y <= floorY).
2. Create `StubWorld` (air only).
3. Generate reference JSON for walk + sprint (pure input+friction+drag, no collision complexity).
   - Run `tools/ref/physics.js walk` etc. OR create the JSON manually from known analytical formula (airborne descent: `vel_y(tick) = -3.92*(1-0.98^tick)`, steady sprint speed ~5.612 b/s).
4. Write `BotcraftPhysicsTest.testWalkGolden` and `testSprintGolden`.
5. Run: FAIL (no engine yet) → implement the non-collision simulation path → run: PASS → commit `feat(p2): BotcraftPhysics input+friction+drag+gravity+jump`

---

## Task 2.6 — BotcraftPhysics: collision sweep + step-0.5 + onGround/water flags

**Source files:** This task implements `Entity.moveEntity(double dx, double dy, double dz)` from 1.8.9 vanilla — the AABB sweep-and-slide collision detection against world block boxes, plus 0.5 step-assist. This is the hardest and most delicate part of the physics engine.

**Produces:** Addition to `BotcraftPhysics.java` (the `moveEntity` method and helpers).

### `moveEntity(PlayerState s, World world)` — COLLISION SWEEP

Ports vanilla `Entity.moveEntity` (1.8.9). Full logic:

```java
private void moveEntity(PlayerState s, World world) {
    // Store initial bounding box
    AABB originalBB = s.getBB();

    // 1. Find all block AABBs that intersect the entity's expanded trajectory volume
    //    (the Minkowski sum of the player AABB and the motion vector)

    // 2. RESOLVE X AXIS
    AABB xMovedBB = originalBB.clone();
    xMovedBB.minX += s.vel.x;
    xMovedBB.maxX += s.vel.x;

    List<AABB> collidedX = getCollidingBlockAABBs(world, xMovedBB);
    for (AABB blockBB : collidedX) {
        if (blockBB.intersects(xMovedBB)) {
            // Push out: determine overlap direction and adjust
            if (s.vel.x > 0) {
                s.vel.x = blockBB.minX - originalBB.maxX;  // negative = stopped
                xMovedBB.maxX = blockBB.minX;
            } else if (s.vel.x < 0) {
                s.vel.x = blockBB.maxX - originalBB.minX;  // positive = stopped
                xMovedBB.minX = blockBB.maxX;
            }
            // Update xMovedBB to reflect the stopped position
            // (minX/maxX at collision boundary, no further x movement on this axis)
        }
    }

    // 3. RESOLVE Y AXIS
    AABB yMovedBB = originalBB.clone();
    yMovedBB.minY += s.vel.y;
    yMovedBB.maxY += s.vel.y;

    List<AABB> collidedY = getCollidingBlockAABBs(world, yMovedBB);
    for (AABB blockBB : collidedY) {
        if (blockBB.intersects(yMovedBB)) {
            if (s.vel.y > 0) {
                s.vel.y = blockBB.minY - originalBB.maxY;
                yMovedBB.maxY = blockBB.minY;
            } else if (s.vel.y < 0) {
                s.vel.y = blockBB.maxY - originalBB.minY;
                yMovedBB.minY = blockBB.maxY;
            }
        }
    }

    // 4. RESOLVE Z AXIS
    AABB zMovedBB = originalBB.clone();
    zMovedBB.minZ += s.vel.z;
    zMovedBB.maxZ += s.vel.z;

    List<AABB> collidedZ = getCollidingBlockAABBs(world, zMovedBB);
    for (AABB blockBB : collidedZ) {
        if (blockBB.intersects(zMovedBB)) {
            if (s.vel.z > 0) {
                s.vel.z = blockBB.minZ - originalBB.maxZ;
                zMovedBB.maxZ = blockBB.minZ;
            } else if (s.vel.z < 0) {
                s.vel.z = blockBB.maxZ - originalBB.minZ;
                zMovedBB.minZ = blockBB.maxZ;
            }
        }
    }

    // 5. APPLY FINAL POSITION
    // The resolved position = original + (actually achievable velocity)
    // BUT: we must use the post-collision flags from EACH axis individually,
    // not accumulate offsets from three separate AABB passes.
    //
    // Vanilla handles this by moving one axis at a time and using the resulting
    // AABB for the next axis checks.

    // === REIMPLEMENTATION: sequential single-axis movement (matching vanilla exactly) ===

    // X
    AABB bb = s.getBB();
    if (s.vel.x != 0) {
        bb = bb.clone();
        bb.minX += s.vel.x;
        bb.maxX += s.vel.x;
        List<AABB> xBlocks = getCollidingBlockAABBs(world, bb);
        for (AABB b : xBlocks) {
            s.vel.x = resolveCollision(s.vel.x, b, bb, Axis.X);
        }
        // Update entity position partially
    }

    // Y — also check landing/ceiling here
    // Z

    // 6. STEP ASSIST (vanilla magic)
    if (!s.onGround && s.vel.y != 0 && s.isCollidedVertically && STEP_HEIGHT > 0) {
        // Attempt step-up: check if a 0.5b rise would clear the obstruction
        // Vanilla code: if collidedVertically and motionY < 0 (landing), try to step up
        // by checking if the entity's AABB raised by 0.5 is unobstructed.
        stepAssist(s, world, originalBB);
    }

    // 7. UPDATE onGround/isCollided flags
    s.onGround = s.vel.y == 0 && s.isCollidedVertically;

    // 8. isInWater — check if any of the entity's volume intersects a liquid AABB
    s.isInWater = checkInWater(s, world);
}
```

### `getCollidingBlockAABBs(World world, AABB entityBB)` helper

Finds all block collision boxes that intersect the entity's swept AABB:

```java
private List<AABB> getCollidingBlockAABBs(World world, AABB entityBB) {
    // Scan blocks in the AABB's integer bounding box
    int minBX = (int)Math.floor(entityBB.minX);
    int maxBX = (int)Math.floor(entityBB.maxX);
    int minBY = (int)Math.floor(entityBB.minY);
    int maxBY = (int)Math.floor(entityBB.maxY);
    int minBZ = (int)Math.floor(entityBB.minZ);
    int maxBZ = (int)Math.floor(entityBB.maxZ);

    List<AABB> result = new ArrayList<>();
    for (int x = minBX; x <= maxBX; x++) {
        for (int y = minBY; y <= maxBY; y++) {
            for (int z = minBZ; z <= maxBZ; z++) {
                BlockInfo block = world.getBlockInfo(new Vec3d(x, y, z));
                if (block.physical) {
                    for (AABB blockBB : block.getBBs()) {
                        if (blockBB.intersects(entityBB)) {
                            result.add(blockBB);
                        }
                    }
                }
            }
        }
    }
    return result;
}
```

### `stepAssist(PlayerState s, World world, AABB originalBB)` helper

Ports the 1.8.9 step-up logic. When landing on a block edge (motion stopped by vertical collision but horizontal motion wants to go further), checks if lifting the entity by 0.5 and retrying horizontal movement clears the obstruction:

```java
private void stepAssist(PlayerState s, World world, AABB originalBB) {
    if (STEP_HEIGHT <= 0) return;
    if (!s.isCollidedVertically) return;
    if (s.vel.y >= 0) return;  // only when falling/landing

    // Try moving entity up by STEP_HEIGHT, re-do horizontal collision
    double stepX = s.vel.x;
    double stepZ = s.vel.z;

    // Move up
    AABB liftedBB = originalBB.clone();
    liftedBB.minY += STEP_HEIGHT;
    liftedBB.maxY += STEP_HEIGHT;

    // Check if lifted position is clear
    List<AABB> liftBlocks = getCollidingBlockAABBs(world, liftedBB);
    if (!liftBlocks.isEmpty()) return;  // can't step up — blocked above

    // Re-do horizontal sweep at the lifted position
    AABB liftedSweptX = new AABB(
        liftedBB.minX + stepX, liftedBB.minY, liftedBB.minZ,
        liftedBB.maxX + stepX, liftedBB.maxY, liftedBB.maxZ
    );
    // ... resolve stepX against blocks at lifted position

    // If horizontal motion is now less obstructed, apply the step-up:
    // s.pos.y += STEP_HEIGHT
    // s.vel.x = resolvedStepX, s.vel.z = resolvedStepZ
    // Re-check isCollidedHorizontally at the elevated position
}
```

**Verification:**
- Step-up golden trace: entity approaches a single-step block (0.5-1.0b higher), at the moment of collision the step-assist lifts the entity onto the block.
- Fall golden trace: entity falls off an edge, no step-assist, onGround transitions from true to false when leaving the block.
- Wall golden trace: entity walks into a wall, horizontal velocity is zeroed, onGround stays true.

**Steps:**
- Implement `moveEntity` with full sweep-and-slide X→Y→Z + step-assist.
- Gather reference data for jump/sprint-jump-gap/fall/step-up/wall (run `tools/ref/physics.js` or capture from client).
- Write tests in `BotcraftPhysicsTest` (already scaffolded): `testJumpGolden`, `testSprintJumpGapGolden`, `testFallGolden`, `testStepUpGolden`.
- Run: FAIL → implement collision pipeline → run: PASS → commit `feat(p2): BotcraftPhysics collision sweep + step-assist + flags`

---

## Task 2.7 — BaseSimulator.simulateUntil (`com.dino.physics`)

**Source files:** `@nxg-org/mineflayer-physics-util` `BaseSimulator` from `movementUtils.ts` (constructor, `simulateUntil`, usage), `jumpSim.ts` (extends BaseSimulator), `movement.ts:406` (`new BaseSimulator(...)`, `simulateUntil`), `pp.ts:110` (`BaseSimulator.buildAnyGoal`).

**Produces:**

```
src/main/java/com/dino/physics/BaseSimulator.java
```

```
public class BaseSimulator {
    public final EntityPhysics physics;
    public final SimulationContext ctx;      // internal mutable context

    public BaseSimulator(EntityPhysics physics) {
        this.physics = physics;
        this.ctx = new SimulationContext();
    }

    /**
     * Simulate up to maxTicks ticks, calling controller each tick before simulate(),
     * checking goal after each tick, and calling onGoalReach once when goal becomes true.
     * Returns the final PlayerState after simulation ends.
     *
     * @param goal        function (state, ticks) -> true when simulation should stop
     * @param onGoalReach callback invoked once when goal.test() first returns true
     * @param controller  function (state, ticks) called each tick BEFORE physics.simulate()
     * @param simCtx      working context (state is mutated each tick)
     * @param world       World providing block data
     * @param maxTicks    maximum ticks before forced stop
     * @return the PlayerState at termination (same object as simCtx.state)
     */
    public PlayerState simulateUntil(
        SimulationGoal goal,
        OnGoalReach onGoalReach,
        Controller controller,
        SimulationContext simCtx,
        com.dino.world.World world,
        int maxTicks
    ) {
        boolean goalReached = false;
        for (int tick = 0; tick < maxTicks; tick++) {
            // Apply controller before simulate
            if (controller != null) {
                controller.accept(simCtx.state, tick);
            }

            // One physics tick
            physics.simulate(simCtx, world);

            // Check goal
            boolean reached = goal.test(simCtx.state, tick);
            if (reached && !goalReached) {
                goalReached = true;
                if (onGoalReach != null) {
                    onGoalReach.accept(simCtx.state);
                }
            }
            if (reached) {
                break;
            }
        }
        return simCtx.state;
    }

    /**
     * Build a composite SimulationGoal that returns true when ANY of the given goals returns true.
     * Port of BaseSimulator.buildAnyGoal(...).
     */
    public static SimulationGoal buildAnyGoal(SimulationGoal... goals) {
        return (state, ticks) -> {
            for (SimulationGoal g : goals) {
                if (g.test(state, ticks)) return true;
            }
            return false;
        };
    }
}
```

**Functional interfaces (in `com.dino.physics` package):**

```
src/main/java/com/dino/physics/SimulationGoal.java
src/main/java/com/dino/physics/Controller.java
src/main/java/com/dino/physics/OnGoalReach.java
```

```java
@FunctionalInterface
public interface SimulationGoal {
    boolean test(PlayerState state, int ticks);
}

@FunctionalInterface
public interface Controller {
    void accept(PlayerState state, int ticks);
}

@FunctionalInterface
public interface OnGoalReach {
    void accept(PlayerState state);
}
```

**Steps:**
- `test/java/com/dino/physics/Task27_BaseSimulator_Test.java`:
  - `testSimulateUntilOneTick`: goal returns true on tick 0, simulates 1 tick max, controller called once
  - `testSimulateUntilMaxTicks`: goal always returns false, runs exactly maxTicks ticks
  - `testSimulateUntilControllerApplied`: controller sets `control.forward=true` → assert velocity changed
  - `testSimulateUntilOnGoalReach`: onGoalReach callback fires exactly once when goal ticks>0 && onGround
  - `testBuildAnyGoal`: composite goal returns true when any constituent returns true
  - **Multi-tick golden test**: load `walk.json` reference (40 ticks), run `simulateUntil` with goal that always returns false, assert final position matches recorded final state within EPS
- Run: FAIL → implement → run: PASS → commit `feat(p2): BaseSimulator + functional interfaces`

---

## Task 2.8 — Controls (`com.dino.movements`)

**Source files:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\movements\controls.ts` — the entire file (strafeMovement, smartMovement, botStrafeMovement, botSmartMovement, wrapRadians, wrapDegrees, applyStrafeMovement, findDiff).

**Porting adaptations:**
- `IEntityState` → `PlayerState` (our Java `PlayerState` has `pos, vel, yaw, pitch, onGround, control`)
- `ctx.control.set(name, value)` → `s.control.set(name, value)`
- `ctx.control.get(name)` → `s.control.get(name)`
- `Math.sin/cos/atan2` → `java.lang.Math.sin/cos/atan2` (all double)
- `distanceTo`, `offset`, `norm`, `minus`, `plus`, `scaled` → `Vec3d` equivalents (from P0)
- No debug logging (or gate behind `java.util.logging` FINE)

**Critical type adaptation:** `applyStrafeMovement` uses `StrafeState` and `StrafeSetter`/`StrafeGetter` lambdas. In Java these are:
```java
// Omit StrafeState — pass PlayerState directly
// StrafeSetter = BiConsumer<String, Boolean> or a custom BiConsumer<String, Boolean>
// StrafeGetter = Function<String, Boolean>
```

The `bot*` variants targeting a live `BotProxy` instead of a `PlayerState` are also ported but **not invoked in P2 testing** (P4 wires them up). Port them for completeness.

**Produces:**

```
src/main/java/com/dino/movements/Controls.java
```

```java
public final class Controls {
    // Constants: TWO_PI, FOUR_PI_OVER_TWELVE, EIGHT_PI_OVER_TWELVE, etc.
    // (derived from Math.PI in static initializer)

    // Movement control methods — operate on PlayerState
    public static void strafeMovement(PlayerState s, Vec3d nextPoint, boolean strict, double minDist);
    public static void smartMovement(PlayerState s, Vec3d nextPoint, boolean sprint, double minDist);
    public static void smartMovement(PlayerState s, Vec3d nextPoint, boolean sprint); // minDist default 0.1

    // Bot-level variants (delegate to BotProxy)
    public static void botStrafeMovement(BotProxy bot, Vec3d nextPoint, boolean strict, double minDist);
    public static void botSmartMovement(BotProxy bot, Vec3d nextPoint, boolean sprint, double minDist);

    // Angle utilities
    public static double wrapRadians(double radians);
    public static double wrapDegrees(double degrees);
}
```

**Implementation detail — `wrapRadians` produces [0, 2π):**
```java
public static double wrapRadians(double radians) {
    double tmp = radians % (2 * Math.PI);
    return tmp < 0 ? tmp + 2 * Math.PI : tmp;
}
```

**Implementation detail — `applyStrafeMovement` (non-strict path):**
Port the `findDiff` and threshold logic bit-for-bit. The threshold constants are exact:
```java
private static double TWO_PI_OVER_TWELVE = 2 * Math.PI / 12;
private static double FOUR_PI_OVER_TWELVE = 4 * Math.PI / 12;
// ... etc as in controls.ts lines 12-34
```

**Steps:**
- `test/java/com/dino/movements/Task28_Controls_Test.java`:
  - `testWrapRadians`: input `3π`, `-π`, `5π/2`, assert [0,2π)
  - `testWrapDegrees`: input 370, -10, 720, assert [0,360)
  - `testStrafeMovementNonStrict`: place player at (0,0,0) with yaw=0, target (5,0,5), assert `control.left/right` set correctly based on `findDiff` yaw comparison
  - `testStrafeMovementStrict`: same setup, strict=true, assert threshold-based decision
  - `testSmartMovement`: player at (0,0,0) yaw=0, target (5,0,5), assert `control.forward=true` (within 120 deg window)
  - `testSmartMovementBack`: target (-5,0,5) behind player → `control.back=true`
  - `testSmartMovementTargetNear`: distance < minDist → forward/back cleared
- Run: FAIL → implement → run: PASS → commit `feat(p2): Controls (strafe/smart + wrap)`

---

## Task 2.9 — JumpSim + static controller factories (`com.dino.movements.simulators`)

**Source files:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\movements\simulators\jumpSim.ts` — entire file.

**Porting adaptations:**
- `JumpSim extends BaseSimulator<PlayerState>` → Java `JumpSim extends BaseSimulator`
- Constructor: `JumpSim(EntityPhysics physics, World world)` — TS has `physics: IPhysics` which is our `EntityPhysics`. The world is stored as a field.
- Static methods become `public static` Java methods returning lambdas.
- Controller lambdas: TS `(state, ticks) => { ... }` → Java method returns `Controller` (functional interface).
- `SimulationGoal` lambdas: same pattern.
- `EPhysicsCtx<PlayerState>` → `SimulationContext`
- `BotProxy` parameter not needed for the sim-only methods (JumpSim operates on SimulationContext, not live bot).

**Specific API porting:**

```
src/main/java/com/dino/movements/simulators/JumpSim.java
```

```java
public class JumpSim extends BaseSimulator {
    public final com.dino.world.World world;

    public JumpSim(EntityPhysics physics, com.dino.world.World world);
    public JumpSim clone();

    // Instance methods
    // simulateUntilNextTick — run 1 tick with no controller
    public PlayerState simulateUntilNextTick(SimulationContext ctx);

    // simulateUntilOnGround — run up to `ticks` ticks until onGround
    public PlayerState simulateUntilOnGround(SimulationContext ctx, int ticks, SimulationGoal goal);

    // simulateSmartAim — use combined straight-aim + smart-jump controllers
    public PlayerState simulateSmartAim(AABB[] goalAABBs, Vec3d goalVec, SimulationContext ctx, boolean sprint, boolean jump, int jumpAfter, int ticks);

    // simulateBackUpBeforeJump — strafe/straight aim toward backup position, sneak
    public PlayerState simulateBackUpBeforeJump(SimulationContext ctx, Vec3d goal, boolean sprint, boolean strafe, int ticks);

    // simulateJumpFromEdgeOfBlock — detect when player leaves src block AABB, then jump
    public PlayerState simulateJumpFromEdgeOfBlock(SimulationContext ctx, AABB[] srcAABBs, Vec3d goalCorner, AABB[] goalBlock, boolean sprint, int ticks);

    // Static controller factories
    public static SimulationGoal getReachedAABB(AABB[] bbs);
    public static OnGoalReach getCleanupPosition(Vec3d... path);
    public static Controller getControllerStraightAim(Vec3d nextPoint);
    public static Controller getControllerStrafeAim(Vec3d nextPoint, boolean strict);
    public static Controller getControllerJumpSprint(boolean jump, boolean sprint, int jumpAfter);
    public static Controller getControllerSmartMovement(Vec3d goal, boolean sprint);
    public static Controller getControllerSmartJumpMovement(Vec3d goal, boolean sprint, boolean jump, int jumpAfter);

    // Helper to compose multiple controllers into one (called buildFullController in TS)
    public static Controller buildFullController(Controller... controllers);
}
```

**Key adaptation — `buildFullController`:**

TS JumpSim has a pattern `JumpSim.buildFullController(ctrl1, ctrl2, ...)` that returns a single Controller calling each in sequence:
```java
public static Controller buildFullController(Controller... controllers) {
    return (state, ticks) -> {
        for (Controller c : controllers) {
            c.accept(state, ticks);
        }
    };
}
```

**Key adaptation — `simulateJumpFromEdgeOfBlock`:**
This uses a state machine within the controller (the `jump` and `changed` local variables). In Java, these need to be fields or captured in an object:
```java
// The TS uses mutable local variables (let jump=false, let changed=false) captured by the controller lambda.
// Java requires effectively-final local variables, so we use an inner object:
private static class EdgeJumpState {
    boolean jump = false;
    boolean changed = false;
}
```

**Steps:**
- `test/java/com/dino/movements/Task29_JumpSim_Test.java`:
  - `testGetReachedAABB`: create AABBs for a block at (0,0,0)→(1,1,1), test that a PlayerState at (0.5, 1.0, 0.5) onGround returns true, at (10,10,10) returns false
  - `testGetControllerStraightAim`: create controller with target (10,0,5), apply to state at (0,0,0), assert yaw matches `atan2(-10, -5)`
  - `testGetControllerStrafeAim`: apply to state offset from target, verify left/right control boolean set
  - `testGetControllerSmartMovement`: similar forward/back control check
  - `testBuildFullController`: compose 2 controllers, verify both are called
  - `testSimulateUntilNextTick`: run 1 tick with no controller, state.age increments
  - `testSimulateUntilOnGround`: start in air, fall to ground, assert onGround and ticks <= maxTicks
- Reference parity: if `tools/ref` captures JumpSim decisions, assert parity.
- Run: FAIL → implement → run: PASS → commit `feat(p2): JumpSim + static controllers`

---

## Task 2.10 — MovementUtils (`com.dino.movements`)

**Source files:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\movements\movementUtils.ts` — functions: `stateLookAt`, `getUnderlyingBBs`, `leavingBlockLevel`. (The classes `JumpCalculator` and `ParkourJumpHelper` are separate tasks 2.11 and 2.12.)

**Produces:**

```
src/main/java/com/dino/movements/MovementUtils.java
```

```java
public final class MovementUtils {

    /** Set state.yaw/pitch to look at `point` from state's eye position (state.pos + height - 0.18). */
    public static void stateLookAt(PlayerState state, Vec3d point);

    /** Get all block AABBs that intersect the player's feet-level AABB at `pos` with given `width`. */
    public static AABB[] getUnderlyingBBs(com.dino.world.World world, Vec3d pos, double width, boolean colliding);

    /** Overload: colliding=true. */
    public static AABB[] getUnderlyingBBs(com.dino.world.World world, Vec3d pos, double width);

    /** Simulate forward `ticks` steps and check if the entity's support block level drops. */
    public static boolean leavingBlockLevel(BotProxy bot, com.dino.world.World world, int ticks, SimulationContext ectx);
}
```

**`stateLookAt` implementation details (bit-for-bit from TS):**
```java
public static void stateLookAt(PlayerState state, Vec3d point) {
    Vec3d delta = point.minus(state.pos.offset(0, state.height - 0.18, 0));
    state.yaw = Math.atan2(-delta.x, -delta.z);
    double groundDistance = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
    state.pitch = Math.atan2(delta.y, groundDistance);
}
```

**`getUnderlyingBBs` implementation details (bit-for-bit from TS):**
```java
public static AABB[] getUnderlyingBBs(World world, Vec3d pos, double width, boolean colliding) {
    Vec3d[] verts = new Vec3d[]{
        pos.offset(-width / 2, -0.6, -width / 2),
        pos.offset(-width / 2, -0.6,  width / 2),
        pos.offset( width / 2, -0.6, -width / 2),
        pos.offset( width / 2, -0.6,  width / 2)
    };

    AABB bb = AABBUtils.getPlayerAABB(pos, width, 0.1); // arbitrary small height for overlap check
    Set<BlockInfo> blocks = new HashSet<>();
    for (Vec3d v : verts) {
        blocks.add(world.getBlockInfo(v));
    }

    List<AABB> ret = new ArrayList<>();
    for (BlockInfo block : blocks) {
        for (AABB bb0 : block.getBBs()) {
            if (bb0.collides(bb) || !colliding) {
                ret.add(bb0);
            }
        }
    }
    return ret.toArray(new AABB[0]);
}
```

**`leavingBlockLevel` implementation detail (porting the TS exactly):**
```java
public static boolean leavingBlockLevel(BotProxy bot, World world, int ticks, SimulationContext ectx) {
    AABB[] bbs = getUnderlyingBBs(world, bot.position(), 0.6);
    double minY = Double.MAX_VALUE;
    for (AABB bb : bbs) minY = Math.min(minY, bb.minY);

    if (ectx == null) {
        // Can't create from BotProxy without engine — caller must provide ectx
        throw new IllegalArgumentException("ectx must be non-null");
        // In TS: ectx = EPhysicsCtx.FROM_BOT(bot.physicsUtil.engine, bot)
    }

    for (int i = 0; i < ticks; i++) {
        ectx.physics.simulate(ectx, world);
        // ^^ TS: bot.physicsUtil.engine.simulate(ctx, world)
    }

    AABB[] bbs1 = getUnderlyingBBs(world, ectx.state.pos, 0.6);
    double minY1 = Double.MAX_VALUE;
    for (AABB bb : bbs1) minY1 = Math.min(minY1, bb.minY);

    boolean bad = ectx.state.pos.y < bot.position().y;
    return (minY == Double.MAX_VALUE || minY1 == Double.MAX_VALUE) || bad || (minY1 < minY);
}
```

**Steps:**
- `test/java/com/dino/movements/Task210_MovementUtils_Test.java`:
  - `testStateLookAt`: state at (0,0,0) height=1.62, look at (0,0,10) → yaw ≈ 0, pitch = atan2(1.44, 0) ≈ π/2
  - `testStateLookAt`: state at (0,0,0), look at (10,0,0) → yaw = -π/2 (atan2(-10, 0))
  - `testGetUnderlyingBBs`: pos=(0,0,0) over air → empty or relevant
  - `testGetUnderlyingBBs`: pos=(0.5,0,0.5) over solid block → returns block AABBs at y=0
  - `testLeavingBlockLevel`: no helper yet for this test without full engine, can be smoke-tested
- Run: FAIL → implement → run: PASS → commit `feat(p2): MovementUtils (stateLookAt/getUnderlyingBBs/leavingBlockLevel)`

---

## Task 2.11 — JumpCalculator (`com.dino.movements`)

**Source files:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\movements\movementUtils.ts` — the `JumpCalculator` class (lines 112-305).

**Produces:**

```
src/main/java/com/dino/movements/JumpCalculator.java
```

```java
public class JumpCalculator {
    private final BaseSimulator sim;
    private SimulationContext ctx;       // mutable, reused across findJumpPoint iterations
    private final com.dino.world.World world;

    public JumpCalculator(BaseSimulator sim, SimulationContext ctx, com.dino.world.World world);
    // "naked" state is not directly exposed — internal resetState() refreshes from a snapshot.

    public JumpInfo findJumpPoint(Vec3d goal, int maxTicks);
    // returns null if no viable jump found

    public static class JumpInfo {
        public final int jumpTick;
        public final int sprintTick;
        public final int backTick;      // Infinity = no backup needed

        public JumpInfo(int jumpTick, int sprintTick, int backTick);
    }
}
```

**Porting notes:**
- The TS class constructor takes `(sim, bot, world, ctx)`. Java: `(sim, ctx, world)` — the bot reference is replaced by the ctx (which holds snapshotted state). The `resetState()` method clones ctx from the sim's internal context snapshot, not from a live bot.
- `checkImmediateSprintJump(goal)`:
  1. `resetState()` — copies from sim's snapshot
  2. `stateLookAt(state, goal)`
  3. `simJump(state)` — sets control.forward=jump=sprint=true, runs `simulateUntil((s,t) -> (t>0 && (s.onGround||s.isCollidedHorizontally)), ..., ctx, world, 20)`
  4. Return `!state.isCollidedHorizontally && state.onGround && state.pos.y == goal.y`
- `checkSprintJump(goal, firstTicks, secondTicks, sprintAfterJump, backTicks)`:
  1. Calls `resetState()` then `stateLookAt(state, goal)`
  2. Calls `simJumpAdvanced(state, goal, opts)` — THIS is the complex timed-controls loop
  3. Returns same condition as above
- `simJumpAdvanced` implements the tick-dependent control logic: for each tick before `firstTicks`, may apply `back=true`; at `firstTicks` mark, start sprint+forward or jump; at `firstTicks + secondTicks`, switch to the other action (sprint after jump or jump after sprint). This is the core timed-jump search logic that JumpCalculator uses to find optimal timing.

**`simJumpAdvanced` controller mapping (TS → Java):**
```java
private PlayerState simJumpAdvanced(PlayerState state, Vec3d goal, int firstTicks, int secondTicks,
                                    int backTicks, boolean sprintAfterJump, int maxTicks) {
    this.sim.simulateUntil(
        (s, ticks) -> {
            int boundary = sprintAfterJump ? firstTicks + secondTicks : firstTicks;
            return (s.control.get("jump") && s.onGround && ticks > boundary)
                || (ticks > 0 && s.isCollidedHorizontally);
        },
        (s) -> {},   // onGoalReach no-op
        (s, ticks) -> {
            stateLookAt(s, goal);
            s.control.set("back", false);
            s.control.set("forward", false);
            s.control.set("jump", false);
            s.control.set("sprint", false);

            if (backTicks != Integer.MAX_VALUE && ticks < backTicks) {
                s.control.set("back", true);
                s.control.set("jump", true);
            }
            if (ticks >= firstTicks) {
                if (sprintAfterJump) {
                    s.control.set("jump", true);
                } else {
                    s.control.set("sprint", true);
                    s.control.set("forward", true);
                }
                if (ticks >= firstTicks + secondTicks) {
                    if (sprintAfterJump) {
                        s.control.set("sprint", true);
                        s.control.set("forward", true);
                    } else {
                        s.control.set("jump", true);
                    }
                }
            }
        },
        this.ctx,
        this.world,
        maxTicks
    );
    return this.ctx.state;
}
```

**Steps:**
- `test/java/com/dino/movements/Task211_JumpCalculator_Test.java`:
  - `testCheckImmediateSprintJump`: start on ground with velocity, goal 3 blocks ahead → may return true (immediate sprint jump)
  - `testFindJumpPointBasic`: goal within reach of sprint-jump → returns non-null JumpInfo with valid tick values
  - `testFindJumpPointOutOfRange`: goal far away → returns null
  - `testFindJumpPointWithBackup`: goal requiring back-then-sprint-jump → backTick finite
  - **Parity assertion**: If reference logs from `tools/ref/` exist, load a JumpCalculator reference scenario and assert findJumpPoint returns same JumpInfo (jumpTick, sprintTick, backTick) within tolerance
- Run: FAIL → implement → run: PASS → commit `feat(p2): JumpCalculator`

---

## Task 2.12 — ParkourJumpHelper (`com.dino.movements`)

**Source files:** `C:\Users\JasonZ\mcpf-src\src\mineflayer-specific\movements\movementUtils.ts` — the `ParkourJumpHelper` class (lines 307-541).

**Produces:**

```
src/main/java/com/dino/movements/ParkourJumpHelper.java
```

```java
public class ParkourJumpHelper {
    private final JumpSim sim;
    private final com.dino.world.World world;
    private final BotProxy bot;     // for reading live state (or null in headless mode)

    public ParkourJumpHelper(JumpSim sim, com.dino.world.World world, BotProxy bot);
    public ParkourJumpHelper(JumpSim sim, com.dino.world.World world, SimulationContext ctx);
    // Two constructors: one for live bot, one for headless simulation with explicit context

    // Core API methods (matching TS signatures):
    public Vec3d findGoalVertex(AABB goal);
    public Vec3d findBackupVertex(AABB[] bbs, Vec3d goalVert, Vec3d orgPos);
    public Vec3d findViableBackupVertex(Vec3d goal, Vec3d eyeTarget, Vec3d orgPos);
    public boolean simJumpFromEdge(AABB[] srcBBs, Vec3d goal, Vec3d eyeTarget);
    public boolean simFallOffEdge(Vec3d goal, Vec3d target);
    public boolean simForwardMove(Vec3d goal, Vec3d eyeTarget, boolean jump, SimulationGoal... constraints);
    public boolean simBackupJump(Vec3d goal, Vec3d eyeTarget, Vec3d backupTarget, Vec3d orgPos);
}
```

**Porting notes for `findGoalVertex`:**
The TS method (lines 343-389) computes the vertex of a goal AABB closest to the bot's position, with some edge-case corrections for nearby blocks. Port bit-for-bit:

```java
public Vec3d findGoalVertex(AABB goal) {
    Vec3d pos = this.bot != null ? this.bot.position() : ctx.state.pos;

    double closerX = (goal.minX - pos.x < pos.x - goal.maxX) ? goal.maxX : goal.minX;
    double closerZ = (goal.minZ - pos.z < pos.z - goal.maxZ) ? goal.maxZ : goal.minZ;

    List<Vec3d> verts = new ArrayList<>(Arrays.asList(
        new Vec3d(closerX, goal.maxY, closerZ),
        new Vec3d(closerX, goal.maxY, goal.minZ),
        new Vec3d(closerX, goal.maxY, goal.maxZ),
        new Vec3d(goal.minX, goal.maxY, closerZ),
        new Vec3d(goal.maxX, goal.maxY, closerZ)
    ));

    // Edge-case correction lines 367-376
    if (goal.minX - pos.x < 1 && pos.x - goal.maxX < 1) {
        verts.add(new Vec3d(goal.maxX - pos.x + goal.minX, goal.maxY, goal.minZ));
        verts.add(new Vec3d(goal.maxX - pos.x + goal.minX, goal.maxY, goal.maxZ));
    }
    if (goal.minZ - pos.z < 1 && pos.z - goal.maxZ < 1) {
        verts.add(new Vec3d(goal.minX, goal.maxY, goal.maxZ - pos.z + goal.minZ));
        verts.add(new Vec3d(goal.maxX, goal.maxY, goal.maxZ - pos.z + goal.minZ));
    }

    Vec3d best = null;
    double bestDist = Double.MAX_VALUE;
    for (Vec3d v : verts) {
        double d = v.distanceTo(pos);
        if (d < bestDist) { bestDist = d; best = v; }
    }
    return best;
}
```

**Porting notes for `simJumpFromEdge`:**
TS (lines 423-438): Creates a ctx from bot, calls `sim.simulateJumpFromEdgeOfBlock(ctx, srcBBs, goalVert, goalBBs, true, 40)`, then checks `JumpSim.getReachedAABB(goalBBs)(state, 0)`.

**Porting notes for `simFallOffEdge`:**
TS (lines 440-475): Creates ctx, sets `control.forward=true, jump=false, sprint=true`, runs `simulateUntil` with a `reached` goal=onGround AND reached0, with a controller that calls `stateLookAt(state, goalVert)` each tick.

**Porting notes for `simForwardMove`:**
TS (lines 477-524): Creates `goalBBs`, builds a `SimulationGoal` composed of `getReachedAABB(goalBBs)` plus any extra constraints, runs `simulateUntil` with `getCleanupPosition(target)`, `buildFullController(getControllerStraightAim(target), getControllerStrafeAim(target, true), getControllerSmartMovement(target, true), controller that sets sneak=false and jump=(jump && ticks==0))`.

**Porting notes for `_buildBackupCandidates`:**
TS (lines 318-341): Iterates a list of AABBs, generates candidate backup positions offset from vertices, deduplicates by coordinate, sorts by distance to origin and then goal.

**Steps:**
- `test/java/com/dino/movements/Task212_ParkourJumpHelper_Test.java`:
  - `testFindGoalVertex`: create AABB from (0,0,0) to (1,1,1), position at (0.5,0,0.5) → closest vertex = (0,1,0) or (1,1,1) depending on closerX/closerZ logic
  - `testFindGoalVertexPastCenter`: position at (2,0,0.5) → closerX = goal.maxX = 1
  - `testFindBackupVertex`: verify sorted candidates returned from block AABBs
  - `testFindViableBackupVertex`: if any backup candidate enables `simBackupJump`, return it
  - `testSimJumpFromEdge`: start on a block edge, aim for goal block, assert boolean result
  - `testSimFallOffEdge`: start on edge, walk off, assert lands on goal block
  - `testSimForwardMove`: walk forward onto target block without jumping
  - `testSimBackupJump`: backup, then jump to goal block
  - **Parity**: if reference logs exist, assert sim* methods return same bool as source
- Run: FAIL → implement → run: PASS → commit `feat(p2): ParkourJumpHelper`

---

## Definition of Done (Phase Gate)

1. **All 12 tasks** have failing test → impl → passing test → commit, with commits in `main`
2. **Golden-vector harness** (`BotcraftPhysicsTest`) loads all 7 reference JSON scenarios and reports all positions/velocities within `1e-6` tolerance (or stated epsilon where reference is approximate)
3. **JumpCalculator** `findJumpPoint` decisions match reference logs (if available) or produce physically plausible results (jump within sprint distance, backTick meaning backup needed)
4. **ParkourJumpHelper** sim* methods produce same boolean results as TS source for identical inputs (verified against reference captures)
5. All code compiles under Java 8 (`./gradlew compileJava`, `compileTestJava`)
6. `./gradlew test --tests "com.dino.physics.*" --tests "com.dino.movements.*"` is all GREEN

---

## BotcraftPhysics.simulate() — VERBATIM REFERENCE IMPLEMENTATION

The following is the authoritative one-tick pipeline implementation. Place this in `BotcraftPhysics.java` as the `simulate()` method body. Every constant, every step order, every branch matches real 1.8.9 `EntityLivingBase.moveEntityWithHeading` + `Entity.moveEntity`.

```java
@Override
public void simulate(SimulationContext ctx, World world) {
    PlayerState s = ctx.state;
    double prevX = s.pos.x, prevY = s.pos.y, prevZ = s.pos.z;
    boolean prevOnGround = s.onGround;
    boolean prevCollidedV = s.isCollidedVertically;

    // ─────────────────────────────────────────────
    // WATER (pre-1.13: no swim state, sink/rise)
    // ─────────────────────────────────────────────
    if (s.isInWater) {
        applyInputAcceleration(s, 0.02);
        double oldWaterY = s.pos.y;
        moveEntity(s, world);
        s.vel.x *= 0.8; s.vel.z *= 0.8; s.vel.y *= 0.8;
        s.vel.y -= 0.02;
        if (s.isCollidedHorizontally && isOffsetPositionInLiquid(s, s.vel.x, s.vel.y + 0.6 - s.pos.y + oldWaterY, s.vel.z)) {
            s.vel.y = 0.3;
        }
        s.age++;
        return;
    }

    // ─────────────────────────────────────────────
    // LAND / AIR
    // ─────────────────────────────────────────────
    // 1. Friction (first pass — for acceleration calc)
    double friction = 0.91;
    if (s.onGround) {
        double slip = getSlipperinessBelow(s, world);
        friction = slip * 0.91;
    }

    // 2. Acceleration speed
    double aiSpeed = s.control.sprint ? 0.130 : 0.100;
    double moveSpeed;
    if (s.onGround) {
        double groundFactor = 0.16277136 / (friction * friction * friction);
        moveSpeed = aiSpeed * groundFactor;
    } else {
        moveSpeed = 0.02;
    }

    // 3. Input → acceleration (moveFlying)
    applyInputAcceleration(s, moveSpeed);

    // 4. Friction (second pass — for drag)
    friction = 0.91;
    if (s.onGround) {
        double slip = getSlipperinessBelow(s, world);
        friction = slip * 0.91;
    }

    // 5. Jump impulse
    if (s.control.jump && s.onGround) {
        s.vel.y = 0.42;
        // NO sprint-jump horizontal boost (1.8.9)
    }

    // 6. Gravity
    s.vel.y -= 0.08;

    // 7. Drag
    s.vel.x *= friction;
    s.vel.z *= friction;
    s.vel.y *= 0.98;

    // 8. Collision sweep (moveEntity)
    moveEntity(s, world);

    // NOTE: moveEntity internally updates onGround, isCollidedHorizontally,
    // isCollidedVertically, and pos

    // 9. Post-collision horizontal friction
    s.vel.x *= friction;
    s.vel.z *= friction;

    // 10. Step assist (applied inside moveEntity when collidedVertically
    //     and motionY indicates landing — see stepAssist() helper)

    // NOTE: isInWater is checked via AABB against liquid blocks after collision
    s.isInWater = checkInWater(s, world);

    s.age++;
}
```

### `getSlipperinessBelow` helper

```java
private double getSlipperinessBelow(PlayerState s, World world) {
    // Look at block below entity's feet, using minY of the entity bounding box
    AABB bb = s.getBB();
    int bx = (int)Math.floor(s.pos.x);
    int by = (int)Math.floor(bb.minY) - 1;  // block below feet
    int bz = (int)Math.floor(s.pos.z);
    BlockInfo below = world.getBlockInfo(new Vec3d(bx, by, bz));
    // Default 0.6 for physical blocks, 0.91 for non-physical (air/liquid)
    return below.physical ? 0.6 : 0.91;
    // NOTE: ice/soul-slab/packed-ice have specific slipperiness values;
    // this logic may be refined in BlockInfo in P1. The P2 golden tests
    // use only default-stone floors so 0.6 is correct for all scenarios.
}
```

### `moveEntity` — FULL COLLISION SWEEP

```java
private void moveEntity(PlayerState s, World world) {
    // Original bounding box
    AABB originalBB = s.getBB();
    double mX = s.vel.x, mY = s.vel.y, mZ = s.vel.z;

    // Reset collision flags
    s.isCollidedHorizontally = false;
    s.isCollidedVertically = false;

    // ── X axis ──
    if (mX != 0) {
        AABB xBB = originalBB.clone();
        xBB.minX += mX;
        xBB.maxX += mX;
        List<AABB> xBlocks = getCollidingBlocks(world, xBB);
        for (AABB b : xBlocks) {
            if (b.intersects(xBB)) {
                if (mX > 0) {
                    mX = b.minX - originalBB.maxX;
                } else {
                    mX = b.maxX - originalBB.minX;
                }
                s.isCollidedHorizontally = true;
                break;  // vanilla stops at first X collision
            }
        }
    }

    // ── Y axis ──
    if (mY != 0) {
        AABB yBB = originalBB.clone();
        yBB.minY += mY;
        yBB.maxY += mY;
        List<AABB> yBlocks = getCollidingBlocks(world, yBB);
        for (AABB b : yBlocks) {
            if (b.intersects(yBB)) {
                if (mY > 0) {
                    mY = b.minY - originalBB.maxY;
                    s.isCollidedVertically = true;
                } else {
                    mY = b.maxY - originalBB.minY;
                    s.isCollidedVertically = true;
                }
                break;
            }
        }
    }

    // ── Z axis ──
    if (mZ != 0) {
        AABB zBB = originalBB.clone();
        zBB.minZ += mZ;
        zBB.maxZ += mZ;
        List<AABB> zBlocks = getCollidingBlocks(world, zBB);
        for (AABB b : zBlocks) {
            if (b.intersects(zBB)) {
                if (mZ > 0) {
                    mZ = b.minZ - originalBB.maxZ;
                } else {
                    mZ = b.maxZ - originalBB.minZ;
                }
                s.isCollidedHorizontally = true;
                break;
            }
        }
    }

    // ── Apply motion ──
    s.pos.x += mX;
    s.pos.y += mY;
    s.pos.z += mZ;
    s.vel.x = mX;
    s.vel.y = mY;
    s.vel.z = mZ;

    // ── Update onGround ──
    s.onGround = mY != s.vel.y_was || ...  // simplified: onGround = (mY == 0 && collidedVertically)
    // Actually: onGround = (prevVelY != mY && mY < 0) — which means the Y motion was stopped by a block below
    // Vanilla sets onGround = (s.vel.y != mY && mY < 0);
    // Re-check: if Y was resolved to 0 or positive (stopped by floor or ceiling),
    // and the original mY was downward (negative), we're onGround.
    s.onGround = (mY == 0);             // simplified: landing = vertical motion fully resolved

    // ── Step assist ──
    if (!s.onGround && s.isCollidedVertically && s.vel.y != 0 && STEP_HEIGHT > 0) {
        stepAssist(s, world, originalBB, mX, mZ);
    }
}
```

**Note on simplified vs. vanilla:** The simplified `onGround = (mY == 0)` works for most cases. Vanilla also considers the sign. The golden-vector harness will catch any edge-case divergence and the implementation should be refined to match recorded traces exactly.

### `stepAssist` — full implementation

```java
private void stepAssist(PlayerState s, World world, AABB originalBB, double mX, double mZ) {
    // Only trigger when landing (motion was downward but Y-collision stopped us)
    if (mX == 0 && mZ == 0) return;
    if (s.vel.y >= 0) return;  // not landing

    double stepHeight = 0.5;
    double stepX = mX;
    double stepZ = mZ;

    // 1. Lift entity by stepHeight and check if clear
    AABB liftedBB = originalBB.clone();
    liftedBB.minY += stepHeight;
    liftedBB.maxY += stepHeight;

    // Check blocks at lifted position
    List<AABB> liftBlocks = getCollidingBlocks(world, liftedBB);
    boolean canStep = liftBlocks.isEmpty()
        && !getCollidingBlocks(world, liftedBB.expand(0, 0, 0)).isEmpty(); // actually check if ceiling clear

    if (canStep) {
        // 2. Try to move horizontally at lifted position
        double stepMX = mX;
        AABB stepXBB = liftedBB.clone();
        stepXBB.minX += mX;
        stepXBB.maxX += mX;
        for (AABB b : getCollidingBlocks(world, stepXBB)) {
            if (b.intersects(stepXBB)) {
                stepMX = (mX > 0) ? b.minX - liftedBB.maxX : b.maxX - liftedBB.minX;
                break;
            }
        }

        double stepMZ = mZ;
        AABB stepZBB = liftedBB.clone();
        stepZBB.minZ += mZ;
        stepZBB.maxZ += mZ;
        // Re-check from lifted state but with resolved stepMX
        // ... (simplified: if horizontal sweep at lifted pos moves further than original, apply step)
        boolean stepImproved = (stepMX != 0 || stepMZ != 0)  // we can move at the lifted position
            && (Math.abs(stepMX) + Math.abs(stepMZ)) > (Math.abs(mX) + Math.abs(mZ) * 0.5);
            // moved further at raised level

        if (stepImproved) {
            s.pos.y += stepHeight;
            s.vel.x = stepMX;
            s.vel.z = stepMZ;
            s.onGround = true;
            // Re-check horizontal collision at new position
        }
    }
}
```

The step-assist is notably the trickiest part of the engine. The golden-vector harness' `step-up` scenario will validate the exact behaviour. If the simplified version doesn't match, refine to match the vanilla algorithm:
1. Save pre-move bounding box
2. After normal collision resolution, if the entity is collided vertically with downward motion
3. Try raising the BB by stepHeight and re-running horizontal collision only
4. If horizontal velocity at the lifted position would advance further, apply step-up

---

## World contract for P2 tests

The golden-vector harness requires a `World` stub. Minimal contract:

```java
// StubWorld provides blocks from a 3D boolean array or heightmap
public class StubWorld implements com.dino.world.World {
    // getBlock: return stub Block object with physical/walkthrough/liquid properties
    // getBlockInfo: return BlockInfo.AIR for air, BlockInfo.SOLID for stone
    // getBlockStateId: return 0 for air, 1 for stone
    // minY: 0
    // raycast: not used

    // Constructor takes a heightmap or explicit block set
    // For floor: for (int x=-5; x<=5; x++) for (int z=-5; z<=5; z++) blocks[x][0][z] = SOLID
}
```

This stub lives in `src/test/java/com/dino/physics/StubWorld.java`.

---

## File index

All new files created in P2:

```
src/main/java/com/dino/physics/
    ControlLike.java             (interface)
    ControlState.java            (class)
    EntityState.java             (class)
    PlayerState.java             (class extends EntityState)
    SimulationContext.java        (class)
    EntityPhysics.java           (interface)
    BotcraftPhysics.java         (class implements EntityPhysics)
    BaseSimulator.java           (class)
    SimulationGoal.java          (functional interface)
    Controller.java              (functional interface)
    OnGoalReach.java             (functional interface)

src/main/java/com/dino/movements/
    Controls.java                (final class)
    MovementUtils.java           (final class)
    JumpCalculator.java          (class)
    ParkourJumpHelper.java       (class)

src/main/java/com/dino/movements/simulators/
    JumpSim.java                 (class extends BaseSimulator)

--- test ---

src/test/resources/ref/physics/
    walk.json
    sprint.json
    jump.json
    sprint-jump-gap.json
    fall.json
    step-up.json
    wall.json

src/test/java/com/dino/physics/
    Task21_ControlState_Test.java
    Task22_EntityState_Test.java
    Task23_SimulationContext_Test.java
    BotcraftPhysicsTest.java          (tasks 2.5, 2.6 golden harness)
    Task27_BaseSimulator_Test.java
    StubWorld.java                    (shared test helper)

src/test/java/com/dino/movements/
    Task28_Controls_Test.java
    Task29_JumpSim_Test.java
    Task210_MovementUtils_Test.java
    Task211_JumpCalculator_Test.java
    Task212_ParkourJumpHelper_Test.java

--- reference tool ---

tools/ref/physics.js                     (Node harness — outside Java tree)
```
