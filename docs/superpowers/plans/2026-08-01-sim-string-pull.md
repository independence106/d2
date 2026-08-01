# Sim-Based String-Pull Path Simplification — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace zigzag A* paths with straight-line segments validated by physics simulation.

**Architecture:** Two-phase simplification — the brain does a cheap geometric string-pull using existing clearance functions, then Java validates the ~3-5 resulting segments with full physics simulation (sprint-jump up steps, free-fall for drops, collision detection). Segments that fail sim are split via binary search.

**Tech Stack:** Java 8 (Forge 1.8.9), Node.js (zero-dependency planner), MovementSimulator physics engine

## Global Constraints

- Build with: `./gradlew.bat build -x clean` from `C:/Users/JasonZ/litepathmerge/`
- Deploy with: `cp build/libs/dinopath-0.2.17.jar C:/Users/JasonZ/DinoPath/run/mods/`
- Only merge WALK, DIAGONAL_WALK, and DROP moves — never ASCEND, GAP_JUMP, PARKOUR_DIAGONAL, NEO, BRIDGE, TOWER, SWIM, CLIMB, STRAIGHT_DOWN
- Never merge moves that have block actions (break/place)
- Preserve atomic InputFrame invariant — every tick produces a complete frame
- No food/hunger checks anywhere

---

## File Structure

| File | Responsibility | Action |
|---|---|---|
| `planner/lib/path-planner.js` | Brain-side geometric string-pull in `reconstruct()` | Modify |
| `src/main/java/com/dino/exec/MovementSimulator.java` | `simWalkSegment()` physics validation | Modify |
| `src/main/java/com/dino/post/SimStringPullOpt.java` | Java-side binary-search simplifier | Create |
| `src/main/java/com/dino/NavigationService.java` | Wire SimStringPullOpt after existing optimizer | Modify |

---

### Task 1: Brain-side geometric string-pull in reconstruct()

**Files:**
- Modify: `planner/lib/path-planner.js` — add `stringPull()` function, call it from `reconstruct()`

**Interfaces:**
- Consumes: `segmentClear(world, entry, exit, samples)`, `dropClear(world, entry, exit)`, existing `makeMove()`
- Produces: simplified move list with fewer, longer segments

- [ ] **Step 1: Add `stringPull()` function in path-planner.js**

Add this function after the existing `reconstruct()` function (around line 1321):

```javascript
function stringPull (world, moves) {
  if (!Array.isArray(moves) || moves.length <= 1) return moves

  const SIMPLIFIABLE = new Set(["WALK", "DIAGONAL_WALK", "DROP"])

  function canSimplifyRange (startIdx, endIdx) {
    // All moves must be simplifiable kinds
    let hasDrop = false
    for (let i = startIdx; i <= endIdx; i++) {
      const m = moves[i]
      if (!SIMPLIFIABLE.has(m.kind)) return false
      if (m.actions && m.actions.length > 0) return false
      if (m.kind === "DROP") hasDrop = true
    }
    const from = moves[startIdx]
    const to = moves[endIdx]
    const entry = from.exit
    const exit = to.exit
    const distance = Math.hypot(exit[0] - entry[0], exit[2] - entry[2])
    const samples = Math.max(8, Math.ceil(distance * 4))
    if (hasDrop) {
      return dropClear(world, entry, exit)
    }
    // For step-up segments (exit Y > entry Y), use segmentClear which
    // handles the vertical+horizontal clearance
    return segmentClear(world, entry, exit, samples)
  }

  function mergeSegment (startIdx, endIdx) {
    const first = moves[startIdx]
    const last = moves[endIdx]
    let cost = 0
    for (let i = startIdx + 1; i <= endIdx; i++) cost += moves[i].cost
    return {
      kind: first.kind,
      entry: first.entry.slice(),
      exit: last.exit.slice(),
      cost: Math.round(cost * 1000) / 1000,
      actions: []
    }
  }

  const result = []
  let i = 0
  while (i < moves.length) {
    // Greedy: try farthest first, walk backward
    let farthest = i
    for (let j = moves.length - 1; j > i; j--) {
      if (canSimplifyRange(i, j)) {
        farthest = j
        break
      }
    }
    if (farthest > i) {
      result.push(mergeSegment(i, farthest))
      i = farthest + 1
    } else {
      result.push(moves[i])
      i++
    }
  }
  return result
}
```

- [ ] **Step 2: Call stringPull() from reconstruct()**

Find the `reconstruct()` function (line ~1296). After the `path.reverse()` line and before the `return path.map(...)` line, add:

```javascript
  path.reverse()

  // Geometric string-pull: merge consecutive WALK/DIAGONAL_WALK/DROP
  // into long straight segments
  const simplified = stringPull(world, path)

  return simplified.map((move, index) => {
```

- [ ] **Step 3: Verify the planner still runs**

Start the planner standalone:
```bash
cd "C:/Users/JasonZ/litepathmerge" && node planner/planner.js 25570
```
Expected output: `[planner] ready on 127.0.0.1:25570`

Kill it after confirming.

- [ ] **Step 4: Commit**

```bash
cd "C:/Users/JasonZ/litepathmerge"
git add planner/lib/path-planner.js
git commit -m "feat: brain-side geometric string-pull in reconstruct()"
```

---

### Task 2: Add `simWalkSegment()` to MovementSimulator

**Files:**
- Modify: `src/main/java/com/dino/exec/MovementSimulator.java` — add `simWalkSegment()` method

**Interfaces:**
- Consumes: `step(CollisionAccess, SimState, SimulationInput)`, `WorldCollisionAccess`, `unsupportedPhysicsReason(player)`, `yawTo()`, `MAX_SIMULATION_TICKS`
- Produces: `public boolean simWalkSegment(WorldClient world, EntityPlayerSP player, double targetX, double targetY, double targetZ)` — returns true if the bot can walk from its current position to the target without horizontal collision

- [ ] **Step 1: Add the method to MovementSimulator.java**

Add this method after the existing `sprintJumpLandsClean()` method (around line 264):

```java
/**
 * Simulates walking (with sprint-jump on upward steps, free-fall on drops)
 * from the player's current position toward the target.
 * Returns true if the bot reaches the target without horizontal collision.
 *
 * Each tick:
 * - If on ground and below target Y → press jump (sprint-jump up steps)
 * - Otherwise → hold forward + sprint (gravity handles falls)
 * - If collidedHorizontally → return false
 * - If within arrival radius of target and on ground → return true
 */
public boolean simWalkSegment(WorldClient world, EntityPlayerSP player,
                               double targetX, double targetY, double targetZ) {
    if (world == null || player == null || this.unsupportedPhysicsReason(player) != null) {
        return false;
    }
    WorldCollisionAccess collisions = new WorldCollisionAccess(world, player);
    SimState state = new SimState(player.getEntityBoundingBox(),
        player.motionX, player.motionY, player.motionZ, player.onGround);
    if (!MovementSimulator.validState(state)) return false;

    float yaw = MovementSimulator.yawTo(player.posX, player.posZ, targetX, targetZ);
    double arrivalRadiusSq = 0.35 * 0.35;

    for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
        boolean aboveTarget = state.y() < targetY - 0.1;
        boolean jump = state.onGround && aboveTarget;
        StepResult result = this.step(collisions, state,
            new SimulationInput(yaw, 1.0, 0.0, true, jump, false));
        if (!result.valid || result.state.collidedHorizontally) return false;
        state = result.state;

        double dx = state.x() - targetX;
        double dz = state.z() - targetZ;
        double dy = Math.abs(state.y() - targetY);
        if (dx * dx + dz * dz <= arrivalRadiusSq && dy < 0.5 && state.onGround)
            return true;
    }
    return false;
}
```

- [ ] **Step 2: Build and verify compilation**

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
cd "C:/Users/JasonZ/litepathmerge"
./gradlew.bat build -x clean
```
Expected: BUILD SUCCESSFUL, 0 errors.

- [ ] **Step 3: Commit**

```bash
git add src/main/java/com/dino/exec/MovementSimulator.java
git commit -m "feat: add simWalkSegment() to MovementSimulator for string-pull validation"
```

---

### Task 3: Create `SimStringPullOpt` Java optimizer

**Files:**
- Create: `src/main/java/com/dino/post/SimStringPullOpt.java`

**Interfaces:**
- Consumes: `MovementSimulator.simWalkSegment(world, player, targetX, targetY, targetZ)` from Task 2
- Consumes: `Protocol.Move`, `Protocol.MovementKind`, `Protocol.Vec`
- Produces: `public List<Protocol.Move> simplify(List<Protocol.Move> moves, WorldClient world, EntityPlayerSP player)`

- [ ] **Step 1: Create SimStringPullOpt.java**

Create `src/main/java/com/dino/post/SimStringPullOpt.java`:

```java
package com.dino.post;

import com.dino.exec.MovementSimulator;
import com.dino.protocol.Protocol;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import java.util.ArrayList;
import java.util.List;

/**
 * Physics-sim-based string-pull optimizer. Runs AFTER LandStraightAheadOpt.
 * For each WALK/DIAGONAL_WALK/DROP move, binary-searches for the farthest
 * reachable node using MovementSimulator.simWalkSegment(). Merges the
 * range into one long straight segment.
 *
 * Only merges WALK, DIAGONAL_WALK, and DROP moves. Never touches moves
 * with block actions or special movement kinds (ASCEND, NEO, etc.).
 */
public class SimStringPullOpt {

    private final MovementSimulator simulator;

    public SimStringPullOpt(MovementSimulator simulator) {
        this.simulator = simulator;
    }

    public List<Protocol.Move> simplify(List<Protocol.Move> moves,
                                         WorldClient world,
                                         EntityPlayerSP player) {
        if (moves == null || moves.size() <= 1 || world == null || player == null) {
            return moves;
        }
        List<Protocol.Move> result = new ArrayList<>();
        int i = 0;
        while (i < moves.size()) {
            Protocol.Move current = moves.get(i);
            if (!isSimplifiableKind(current.kind)) {
                result.add(current);
                i++;
                continue;
            }
            int farthest = binarySearchFarthest(moves, i, world, player);
            if (farthest > i) {
                result.add(mergeSegment(moves, i, farthest));
                i = farthest + 1;
            } else {
                result.add(current);
                i++;
            }
        }
        return result;
    }

    private int binarySearchFarthest(List<Protocol.Move> moves, int startIdx,
                                      WorldClient world, EntityPlayerSP player) {
        int lo = startIdx + 1;
        int hi = findMaxMergeable(moves, startIdx);
        int best = startIdx;

        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (!isMergeableRange(moves, startIdx, mid)) {
                hi = mid - 1;
                continue;
            }
            Protocol.Move target = moves.get(mid);
            if (simulator.simWalkSegment(world, player,
                    target.exit.x, target.exit.y, target.exit.z)) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best;
    }

    /**
     * Finds the farthest index from startIdx where all moves are
     * simplifiable kinds and have no actions. Stops at the first
     * non-mergeable move.
     */
    private int findMaxMergeable(List<Protocol.Move> moves, int startIdx) {
        int end = startIdx;
        for (int i = startIdx + 1; i < moves.size(); i++) {
            Protocol.Move m = moves.get(i);
            if (!isSimplifiableKind(m.kind)) break;
            if (m.actions != null && !m.actions.isEmpty()) break;
            end = i;
        }
        return end;
    }

    private boolean isMergeableRange(List<Protocol.Move> moves, int startIdx, int endIdx) {
        for (int i = startIdx; i <= endIdx; i++) {
            Protocol.Move m = moves.get(i);
            if (!isSimplifiableKind(m.kind)) return false;
            if (m.actions != null && !m.actions.isEmpty()) return false;
        }
        return true;
    }

    private boolean isSimplifiableKind(Protocol.MovementKind kind) {
        return kind == Protocol.MovementKind.WALK
            || kind == Protocol.MovementKind.DIAGONAL_WALK
            || kind == Protocol.MovementKind.DROP;
    }

    private Protocol.Move mergeSegment(List<Protocol.Move> moves, int startIdx, int endIdx) {
        Protocol.Move first = moves.get(startIdx);
        Protocol.Move last = moves.get(endIdx);
        double summedCost = 0;
        List<Protocol.BlockAction> allActions = new ArrayList<>();
        for (int i = startIdx + 1; i <= endIdx; i++) {
            Protocol.Move m = moves.get(i);
            summedCost += m.cost;
            if (m.actions != null) allActions.addAll(m.actions);
        }
        if (first.actions != null) allActions.addAll(first.actions);
        if (allActions.isEmpty()) allActions = null;
        return Protocol.Move.create(first.kind,
            new Protocol.Vec(first.entry.x, first.entry.y, first.entry.z),
            new Protocol.Vec(last.exit.x, last.exit.y, last.exit.z),
            summedCost, allActions, first.side);
    }
}
```

- [ ] **Step 2: Build and verify compilation**

```bash
./gradlew.bat build -x clean
```
Expected: BUILD SUCCESSFUL, 0 errors.

- [ ] **Step 3: Commit**

```bash
git add src/main/java/com/dino/post/SimStringPullOpt.java
git commit -m "feat: SimStringPullOpt — physics-sim binary-search string-pull optimizer"
```

---

### Task 4: Wire SimStringPullOpt into NavigationService

**Files:**
- Modify: `src/main/java/com/dino/NavigationService.java` — add field, construct it, call it after existing optimizer

**Interfaces:**
- Consumes: `SimStringPullOpt.simplify(moves, world, player)` from Task 3
- Consumes: `MovementSimulator` instance from `PathExecutor`

- [ ] **Step 1: Add import and field**

At the top of `NavigationService.java`, add to the imports:

```java
import com.dino.post.SimStringPullOpt;
```

In the fields section (near `optimizerRegistry` and `optimizer`), add:

```java
private final SimStringPullOpt simStringPullOpt;
```

- [ ] **Step 2: Construct it in the constructor**

In the constructor, after the existing optimizer setup, add:

```java
this.simStringPullOpt = new SimStringPullOpt(executor.getSimulator());
```

Note: `PathExecutor` needs a `getSimulator()` accessor. If it doesn't have one, add this to `PathExecutor.java`:

```java
public MovementSimulator getSimulator() { return simulator; }
```

- [ ] **Step 3: Call it in acceptPath() after existing optimizer**

Find the `acceptPath()` method. After the existing optimizer block (around line 452), add the sim string-pull:

Current code:
```java
        optimizer.loadPath(path.moves);
        java.util.List<Protocol.Move> optimizedMoves = optimizer.optimize();
        Protocol.Path optimized = optimizedMoves != null
            ? Protocol.Path.create(path.requestId, path.epoch, path.worldRevision,
                path.stateSequence, path.start, path.goal, optimizedMoves)
            : null;

        if (!this.executor.start(optimized != null ? optimized : path, this.expectedOptions)) {
```

Replace with:
```java
        optimizer.loadPath(path.moves);
        java.util.List<Protocol.Move> optimizedMoves = optimizer.optimize();

        // Sim-based string-pull: validate/extend segments with real physics
        if (optimizedMoves != null && !optimizedMoves.isEmpty()) {
            optimizedMoves = simStringPullOpt.simplify(optimizedMoves,
                this.minecraft.theWorld, this.minecraft.thePlayer);
        }

        Protocol.Path optimized = optimizedMoves != null
            ? Protocol.Path.create(path.requestId, path.epoch, path.worldRevision,
                path.stateSequence, path.start, path.goal, optimizedMoves)
            : null;

        if (!this.executor.start(optimized != null ? optimized : path, this.expectedOptions)) {
```

- [ ] **Step 4: Build, deploy, and test**

```bash
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot"
export PATH="$JAVA_HOME/bin:$PATH"
cd "C:/Users/JasonZ/litepathmerge"
./gradlew.bat build -x clean && cp build/libs/dinopath-0.2.17.jar "C:/Users/JasonZ/DinoPath/run/mods/"
```

Launch client, connect to localhost, `/pathmode traverse`, then test:
- `/goto ~15 ~ ~15` — diagonal path, should be 1-2 straight segments
- `/goto ~15 ~ ~` — straight, should sprint-jump continuously
- `/goto ~15 ~3 ~15` — step-up diagonal, bot should sprint-jump up steps

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/dino/NavigationService.java
git add src/main/java/com/dino/exec/PathExecutor.java
git commit -m "feat: wire SimStringPullOpt into NavigationService after geometric optimizer"
```

---

### Task 5: Tune and handle edge cases

**Files:**
- Modify: `src/main/java/com/dino/exec/MovementSimulator.java` — tune `simWalkSegment` constants
- Modify: `planner/lib/path-planner.js` — tune `stringPull` if needed

**This task is iterative — adjust based on test results.**

- [ ] **Step 1: Test on flat terrain**

`/goto ~30 ~ ~30` — expect 1 straight diagonal segment. Bot should walk diagonally at full sprint.

If the bot zigzags: the brain string-pull isn't merging. Check `segmentClear` samples — increase from `distance * 4` to `distance * 8`.

- [ ] **Step 2: Test on step-up terrain**

Build a staircase (each block 1 higher). `/goto` to the top at a diagonal.

If the bot fails mid-segment: the sim's sprint-jump isn't reaching the step. Adjust the arrival check — increase `dy < 0.5` to `dy < 1.0` to be more forgiving on step landings.

If the bot overjumps: reduce the jump condition threshold from `targetY - 0.1` to `targetY - 0.01`.

- [ ] **Step 3: Test on drop terrain**

Build a platform with a 3-block drop. `/goto` to a position past the edge.

If the bot stops at the edge: the sim rejects the drop because the arrival check requires `onGround`. Adjust — allow arrival when `dy < 1.0` without requiring onGround for DROP segments.

- [ ] **Step 4: Test near obstacles**

Place a wall between start and goal. The path should break into 2-3 segments around the wall.

If segments are too short (bot turns too often): the binary search is too conservative. The sim arrival radius (`0.35`) may be too tight. Try `0.5`.

If segments are too long (bot clips corners): the sim is too permissive. Reduce `MAX_SIMULATION_TICKS` for the string-pull method, or add a mid-segment collision check.

- [ ] **Step 5: Commit tuning changes**

```bash
git add -A
git commit -m "tune: string-pull sim constants based on in-game testing"
```
