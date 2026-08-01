# 02 — DinoPath-Lite Architecture (Test1)

**Type**: Forge 1.8.9 client mod + zero-dependency Node.js planner  
**Version**: 0.2.17, protocol v2  
**Philosophy**: "Build everything from scratch, control every detail"

---

## Architecture Diagram

```
┌──────────────────────────────────────────────────────────┐
│  Java Mod (body)                                         │
│  ┌─────────────┐  ┌──────────────┐  ┌────────────────┐  │
│  │ DinoPathMod  │  │NavigationSvc │  │ PathExecutor   │  │
│  │ (entry point)│──│(IDLE/GOTO/   │──│(tick dispatch) │  │
│  └──────┬───────┘  │ FOLLOW FSM)  │  └───────┬────────┘  │
│         │          └──────┬───────┘          │           │
│  ┌──────┴───────┐  ┌──────┴───────┐  ┌───────┴────────┐  │
│  │ CameraSmooth │  │ WorldStreamer│  │ MovementSimul..│  │
│  │ PathRenderer │  │ (epoch/rev)  │  │ (plan→replay)  │  │
│  └──────────────┘  └──────┬───────┘  └────────────────┘  │
│                           │                              │
│  ┌──────────────┐  ┌──────┴───────┐  ┌────────────────┐  │
│  │ BlockInteract│  │ PlannerBridge│  │ ClientInput     │  │
│  │ Controller   │  │ (TCP client) │  │ (atomic apply)  │  │
│  └──────┬───────┘  └──────┬───────┘  └────────────────┘  │
│         │                 │                              │
│  ┌──────┴───────┐         │                              │
│  │ ServerBlock  │         │                              │
│  │ AckTracker   │         │                              │
│  └──────────────┘         │                              │
└───────────────────────────┼──────────────────────────────┘
                            │ TCP (JSON-lines, version 2)
┌───────────────────────────┼──────────────────────────────┐
│  Node.js Planner (mind)   ▼                              │
│  ┌──────────────┐  ┌──────────────┐  ┌────────────────┐  │
│  │ planner.js   │  │ session.js   │  │ path-planner   │  │
│  │ (TCP server) │──│(handshake,   │──│(A*, 12 move    │  │
│  └──────────────┘  │  validation) │  │  generators)   │  │
│                    └──────────────┘  └───────┬────────┘  │
│                                              │           │
│                    ┌──────────────┐  ┌───────┴────────┐  │
│                    │ world-store  │  │ block-registry │  │
│                    │ (Map chunks) │  │ (RLE state tbl)│  │
│                    └──────────────┘  └────────────────┘  │
│                                                          │
│  **Zero npm dependencies** — Node.js stdlib only         │
└──────────────────────────────────────────────────────────┘
```

---

## Subsystem 1: Entry Point — `DinoPathMod.java`

**Lifecycle**:
```
preInit → NavigationService(singleton), PathRenderer, CameraSmoother
init    → registers Forge events (ClientTick, WorldRender, CameraSetup, ChunkLoad/Unload)
        → registers /goto, /follow, /cancel, /pathmode commands
        → navigation.start() (launches PlannerProcess + PlannerBridge)
        → shutdown hook
```

**Tick dispatch**:
```
START phase: navigation.tickStart()
  → bridge event processing (drains inbound messages from planner)
  → executor.tick() if no GUI open, else executor.pause()
  → reconnect check (every 100 ticks)

END phase: navigation.tickEnd()
  → streamer.tick() (chunk sync, goal corridor priority)
  → plan request (if needed: sample state, send goto to planner)
  → follow tick (if FOLLOW mode)
```

**Authoritative hooks** (called from Mixin):
```
onAuthoritativeBlockChanged → ServerBlockAckTracker.record + navigation.onBlockChanged
onAuthoritativeChunkDataApplied → navigation.onChunkDataApplied
```

---

## Subsystem 2: Navigation Orchestrator — `NavigationService.java`

**The central nervous system** (1018 lines). Three-state machine:

```
IDLE ──/goto──▶ GOTO ──arrived/failed──▶ IDLE
  │                                         │
  └────────/follow──▶ FOLLOW ───────────────┘
```

**Plan request lifecycle** (5-point stale detection):
1. **Stable start**: Requires 2 consecutive grounded ticks (if dry-start). Defers up to 100 ticks for airborne.
2. **Snapshot**: Player position, velocity, food, health, air, ground/water/lava/climbable, hotbar scaffold, avoid edges.
3. **Send**: `state` + `goto` messages with epoch, revision, stateSequence.
4. **Validate response**:
   - requestId matches `activeRequestId`
   - epoch + worldRevision + stateSequence match expectations
   - player hasn't moved (`start.distanceSquared(expectedStart) ≤ 0.0625`)
   - support state hasn't changed (onGround, isInWater, isInLava, onClimbable)
   - path envelope valid (integral goal, legal positions, terminates at goal)
   - path capabilities valid (movement kinds allowed, mutation depth ≤ 16, scaffold budget)
5. **Execute**: `executor.start(path)`

**Navigation Profiles**:
| Profile | Walking | Parkour | Neo | Swim | Climb | Break | Place | Bridge | Tower |
|---|---|---|---|---|---|---|---|---|---|
| BASIC | ✓ | short only | — | — | — | — | — | — | — |
| TRAVERSE | ✓ | ✓ | ✓ | ✓ | ✓ | — | — | — | — |
| BUILD | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ |

In `/follow` mode, all mutations (break/place/bridge/tower) are disabled regardless of profile.

---

## Subsystem 3: Protocol — `Protocol.java`

**Version 2**, 946 lines. The complete contract between Java and the planner.

**12 Movement Kinds**: WALK, DIAGONAL_WALK, ASCEND, DROP, GAP_JUMP, PARKOUR_DIAGONAL, NEO, SWIM, CLIMB, STRAIGHT_DOWN, BRIDGE, TOWER

**Block Actions**: BREAK/PLACE with BEFORE/DURING phase. Max 16 actions per move, 256 per path.

**Validation**: Symmetric on both sides — both Java and Node.js independently validate all messages. Java adds additional path-capability and path-envelope validation on received paths.

---

## Subsystem 4: Path Execution — `PathExecutor.java`

**Single monolithic tick() method** (1356 lines). No phases, no abstract pipeline.

**Flow**:
```
tick():
  1. Guard: world/player exist, not mounted/flying/no-clip
  2. While-loop: auto-advance reached moves (WALK, SWIM, CLIMB, etc.)
  3. Hard-limit check (per-kind tick budget)
  4. BEFORE stage → BlockInteractionController tick
  5. DURING stage → BlockInteractionController tick  
  6. MOVEMENT stage → switch(move.kind):
       WALK/DIAGONAL_WALK         → tickWalk()
       ASCEND/GAP/PARKOUR_DIAG    → tickJump()
       DROP                       → tickDrop()
       NEO                        → tickNeo() (5 internal phases)
       SWIM                       → tickSwim()
       CLIMB                      → tickClimb()
       STRAIGHT_DOWN              → tickStraightDown()
       BRIDGE                     → tickBridge()
       TOWER                      → tickTower()
  7. monitorProgress() (no-progress timeout per kind)
  8. input.apply(frame) — ATOMIC
```

**Control output**: Every tick produces one `InputFrame` (9 keys + yaw + pitch). Applied atomically at line 202.

---

## Subsystem 5: Physics Simulator — `MovementSimulator.java`

**Full 1.8.9 physics** (1523 lines). Complete collision resolution with sweep-and-slide, auto-step 0.6, sneak edge clamping (up to 256 adjustments).

**Key role: SYNTHESIS, not validation.** Searches control space to produce plans:

| Method | Searches | Output |
|---|---|---|
| `findJump()` | Run-up ticks (0-9), release offsets [5,7,9,12,16,22], sprint options | `JumpPlan` (runUpTicks, releaseForwardTick, yaw, strafe) |
| `findDropAir()` | 7 P-gains × 8 D-gains × 4 deadbands = 224 param combos | `DropPlan` (forwardAt[t], strafeAt[t], yaw) |
| `findNeo()` | 17 approach angles × yaw offsets(-90..+90) × 9 control combos, budget 100K | `NeoPlan` (approachYaw, turnTick, strafeTick) |
| `findNeoAir()` | Baseline → PD search → brute-force → best-effort | `NeoAirPlan` (yaw, forward, strafe per tick) |
| `probeNeoRunUp()` | Single-step sprint-forward sim | edge detection for launch trigger |

**Unsupported states**: Rejects simulation if player has speed/slowness/jump boost potions, non-default walk speed, or is using an item.

---

## Subsystem 6: Block Interaction

**Break flow**: Tool selection → ray-trace face → break-time prediction → `playerController.clickBlock` → per-tick `onPlayerDamageBlock` → `ServerBlockAckTracker` confirmation.

**Place flow**: Scaffold validation (dirt/cobblestone only) → face finding (6 EnumFacing) → `onPlayerRightClick` → sneak required → server ack.

**ServerBlockAckTracker**: 256-entry LRU with sequence watermark. Tracks in-flight mutations and server-confirmed states. Provides overrides for chunk encoding during active mutations.

---

## Subsystem 7: World Streaming — `WorldStreamer.java`

**Epoch/Revision tracking**: Epoch increments on world change. Revision increments on every mutation message. Overflow triggers new epoch.

**Chunk queues**: pending (to-send), authoritative (must-resend), mirrored (already sent). Per-tick budget: 1 chunk or 64 deltas.

**Goal corridor prioritization**: Ray-casts player→goal, adds 3×3 cross-section (9 chunks) at each sample point.

---

## Subsystem 8: Node.js Planner

**Zero npm dependencies** — pure Node.js stdlib.

**Path Planner** (`path-planner.js`, 1584 lines):
- **12 movement generators** in dedicated functions: normalCardinalNeighbors, diagonalNeighbors, cardinalGapNeighbors, diagonalParkourNeighbors, neoNeighbors, swimNeighbors, climbNeighbors, breakCardinal/Diagonal, straightDown, bridge, tower
- **Virtual world overlays**: Immutable per-node Map of position→stateId. Enables A* to simulate block mutations (break/place) as part of the search without mutating the WorldStore.
- **Node key**: `"x,quantizedY,z|scaffoldRemaining|mutationDepth|fallDamage|overlaySignature"` — tracks multiple state dimensions for correct deduplication.
- **A***: Custom MinHeap, cooperative yielding (setImmediate every 256 nodes), time/node/radius limits, world-revision staleness detection.
- **Clearance functions**: segmentClear, jumpClear, dropClear, linearSegmentClear, verticalClear, swimmableSegmentClear, traversableSegmentClear — all operating against block shape registry with AABB overlap tests.
- **Cost model**: WALK=3.564, SWIM=9.091, CLIMB_UP=8.511, CLIMB_DOWN=6.667, BREAK=20, BRIDGE=14, TOWER=16, GAP_JUMP/ASCEND=5.2+dist*WALK.

**WorldStore** (`world-store.js`):
- Map-based chunk storage: `Map<"cx,cz", Map<localIndex, stateId>>`
- Full collision checking: `isAreaTraversable`, `isAreaClear`, `isSwimmableAt`, `isClimbableAt`, `isArcClear` (parabolic arc with 16 samples)
- Surface finding: `surfacesAt`, `findStandableSurface`, `playerSupportCellsAt`

**Block Registry**: Run-length-encoded state table (`state-data.js`) covering all 4096 vanilla 1.8.9 states with collision shapes, liquid/climbable/hazard flags. Slime blocks forced to hazard=true.

---

## Key Design Decisions

1. **Atomic InputFrame** — the foundation of reliability. Never a tick without complete controls.
2. **Physics as synthesis** — `findJump/findDrop/findNeo` search control space BEFORE execution, then replay tick-by-tick. No reactive "should I jump now?" decisions.
3. **Dependency-free brain** — no mineflayer, no prismarine-chunk, no npm install. Just `node planner.js`.
4. **Virtual world overlays** — A* can plan through block mutations (break/place) without mutating the world model. Enables correct deduplication across different mutation paths.
5. **ServerBlockAckTracker** — distinguishes client-predicted from server-authoritative block states. Critical for placement reliability.
6. **Multi-layer stale detection** — epoch (world lifetime), revision (world version), stateSequence (player version). All three checked on both Java and Node sides.
