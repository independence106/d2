# Sim-Based String-Pull Path Simplification

## Problem

The A\* planner produces block-by-block paths. A diagonal route from (0,0) to (15,15) produces ~30 alternating WALK/DIAGONAL_WALK nodes that zigzag left-right. The bot constantly turns, losing speed. Even step-up paths (0,0,0 → 15,3,15) get broken into many small nodes instead of one continuous walk.

## Solution

Two-phase string-pull simplification:

1. **Brain (Node.js)**: geometric string-pull using existing `segmentClear()` checks. Reduces 30 nodes to ~3-5 long segments before sending over TCP.
2. **Java**: physics-sim validation on the ~3-5 segments using `MovementSimulator`. Catches corner-clipping, momentum drift, and validates sprint-jump-up-steps. Splits segments that fail.

---

## Phase 1: Brain Geometric String-Pull

**File**: `planner/lib/path-planner.js`

**Location**: Inside `reconstruct()`, after the A\* path is built but before it's encoded for sending.

**Algorithm**:

```javascript
function stringPull(world, moves) {
  if (moves.length <= 1) return moves
  const result = []
  let i = 0
  while (i < moves.length) {
    // Find farthest reachable node from i
    let farthest = i
    for (let j = moves.length - 1; j > i; j--) {
      if (canSimplify(world, moves[i], moves[j])) {
        farthest = j
        break
      }
    }
    if (farthest > i) {
      // Merge moves[i] through moves[farthest] into one segment
      result.push(mergeSegment(moves, i, farthest))
      i = farthest + 1
    } else {
      result.push(moves[i])
      i++
    }
  }
  return result
}
```

**`canSimplify(world, fromMove, toMove)`** — geometric LOS check:

- Moves in range must be WALK, DIAGONAL_WALK, or DROP (no ASCEND, GAP_JUMP, etc.)
- No moves in the range `[from, to]` have block actions (break/place)
- Y is flat, monotonically rising (step-up — sim will sprint-jump), or monotonically falling (drop — sim will walk off edge and free-fall)
- `segmentClear(world, fromMove.exit, toMove.exit, samples)` with samples scaled to distance (`Math.max(8, Math.ceil(distance * 4))`)
- For DROP segments: clearance uses `dropClear()` instead of `segmentClear()` to check the falling trajectory

**`mergeSegment(moves, start, end)`**:

```javascript
{
  kind: "WALK",
  entry: moves[start].entry,
  exit: moves[end].exit,
  cost: sum of costs[start+1 .. end],
  actions: []  // no actions in walk-only segments
}
```

The merged move keeps the **first move's kind** — if the range starts with WALK, it's WALK. If it starts with DROP, it's DROP. The executor just walks toward the exit at whatever yaw the trig gives. For DROP, the DropExecutor already handles continuous falling.

---

## Phase 2: Java Physics-Sim Validation

**Files**:
- `src/main/java/com/dino/exec/MovementSimulator.java` — new method
- `src/main/java/com/dino/post/SimStringPullOpt.java` — new optimizer
- `src/main/java/com/dino/NavigationService.java` — wire it in

**New method on MovementSimulator**:

```java
/**
 * Simulates walking (with sprint-jump on upward steps) from start toward target.
 * Returns true if the bot can reach target without horizontal collision.
 *
 * Each tick:
 * - If on ground and below target Y → jump (sprint-jump up steps)
 * - Otherwise → hold forward + sprint
 * - If collidedHorizontally → return false
 * - If within arrival radius of target → return true
 */
public boolean simWalkSegment(WorldClient world, EntityPlayerSP player,
                               double targetX, double targetY, double targetZ)
```

**Sim loop** (per tick):

```java
SimState state = new SimState(player.getEntityBoundingBox(), ...);
float yaw = yawTo(player.posX, player.posZ, targetX, targetZ);
double arrivalRadiusSq = 0.35 * 0.35;  // XZ arrival envelope

for (int tick = 0; tick < MAX_SIMULATION_TICKS; tick++) {
    boolean aboveTarget = state.y() < targetY - 0.1;
    boolean belowTarget = state.y() > targetY + 0.1;
    // Sprint-jump up steps when target is above
    // For drops (target below), just hold forward — gravity does the work
    boolean jump = state.onGround && aboveTarget;
    StepResult result = step(collisions, state,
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
```

For DROP segments: the sim holds forward+sprint the entire time. When the bot walks off a ledge, gravity takes over. The collision engine handles the fall naturally. If the bot hits a wall mid-fall or lands somewhere unexpected, `collidedHorizontally` or the arrival check fails and the segment splits.

**New optimizer: `SimStringPullOpt`**:

Runs after `LandStraightAheadOpt` in the optimizer chain. For each WALK move, tries to extend it by simulating forward to farther nodes:

```java
public List<Protocol.Move> simplify(List<Protocol.Move> moves,
                                     WorldClient world, EntityPlayerSP player) {
    List<Protocol.Move> result = new ArrayList<>();
    int i = 0;
    while (i < moves.size()) {
        Protocol.Move current = moves.get(i);
        if (!isWalkKind(current.kind) || world == null || player == null) {
            result.add(current);
            i++;
            continue;
        }
        // Binary search for farthest reachable node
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
```

**`binarySearchFarthest`**:

```java
private int binarySearchFarthest(List<Protocol.Move> moves, int startIdx,
                                  WorldClient world, EntityPlayerSP player) {
    int lo = startIdx + 1;
    int hi = moves.size() - 1;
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
```

**`isMergeableRange`** — quick geometric pre-filter before spending a sim call:
- All moves in `[start, mid]` are WALK, DIAGONAL_WALK, or DROP
- No block actions in range
- Y is flat, non-decreasing (step-up), or non-increasing (drop)

**Integration in NavigationService.acceptPath()**:

```java
// After existing optimizer:
optimizer.loadPath(path.moves);
List<Protocol.Move> geoOptimized = optimizer.optimize();

// NEW: sim-based string-pull
List<Protocol.Move> simSimplified = simStringPullOpt.simplify(
    geoOptimized, minecraft.theWorld, minecraft.thePlayer);

Protocol.Path finalPath = Protocol.Path.create(
    path.requestId, path.epoch, path.worldRevision,
    path.stateSequence, path.start, path.goal, simSimplified);
executor.start(finalPath);
```

---

## Expected Results

### Flat diagonal (0,0,0 → 15,0,15)

**Before**: 30 zigzag WALK/DIAGONAL_WALK moves
**After**: 1 WALK move, bot walks diagonally at full sprint the entire way

### Step-up diagonal (0,0,0 → 15,3,15, steps at 5,1,5 and 10,2,10)

**Before**: ~30 nodes with ASCEND moves mixed in
**After**: 1 WALK move — bot sprint-jumps up each step maintaining momentum. Sim confirms the jumps land safely.

### Obstacle in the way

**Before**: 20 zigzag nodes routing around the obstacle
**After**: 2-3 WALK segments — straight to the obstacle edge, straight around it, straight to goal

---

## Constraints

- Only merges WALK, DIAGONAL_WALK, and DROP moves
- Never merges across ASCEND/GAP_JUMP/NEO/BRIDGE/TOWER/SWIM/CLIMB/STRAIGHT_DOWN
- DROP merges only when Y is monotonically decreasing — the bot walks off the edge and falls naturally
- Never merges moves with block actions
- Binary search limited to O(log n) sim calls per merge point
- Each sim call limited to MAX_SIMULATION_TICKS (120)
- Sim rejects if player has active potion effects (existing `unsupportedPhysicsReason` guard)

---

## Out of Scope

- Changing the A\* heuristic or cost model (the zigzag is still produced, just simplified after)
- Merging ASCEND/GAP_JUMP/parkour moves into long arcs (those need precise per-tick timing)
- Brain-side physics simulation (the brain only does geometric LOS; Java does the real sim)
