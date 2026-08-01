# 01 — DinoPath Architecture (`mineflayer-test` branch)

**Type**: Forge 1.8.9 client mod + Node.js brain server  
**Philosophy**: "Port mineflayer-pathfinder to Java — let mineflayer do the heavy lifting"

---

## Architecture Diagram

```
┌──────────────────────────────────────────────────────────┐
│  Java Mod (body)                                         │
│  ┌─────────────┐  ┌──────────────┐  ┌────────────────┐  │
│  │ DinoPathMod  │  │ ThePathfinder│  │ PathExecutor   │  │
│  │ (entry point)│──│(orchestrator)│──│(state machine) │  │
│  └──────┬───────┘  └──────┬───────┘  └───────┬────────┘  │
│         │                 │                   │           │
│  ┌──────┴───────┐  ┌──────┴───────┐  ┌───────┴────────┐  │
│  │ BotProxy     │  │ A* Core      │  │ MovementExec.. │  │
│  │ (controls)   │  │ (Continuous) │  │ (onInit/Align/ │  │
│  └──────────────┘  └──────────────┘  │  onTick)       │  │
│                                       └────────────────┘  │
│  ┌──────────────┐  ┌──────────────┐  ┌────────────────┐  │
│  │ WorldSnapshot│  │ BotcraftPhys │  │ Post-Optimizers│  │
│  │ (chunk feed) │  │ (sim engine) │  │ (merge moves)  │  │
│  └──────┬───────┘  └──────────────┘  └────────────────┘  │
│         │                                                 │
│  ┌──────┴───────┐                                         │
│  │ PathBridge   │── TCP (JSON-lines) ──────────┐         │
│  └──────────────┘                              │         │
└─────────────────────────────────────────────────┼─────────┘
                                                  │
┌─────────────────────────────────────────────────┼─────────┐
│  Node.js Brain (mind)                           ▼         │
│  ┌──────────────┐  ┌──────────────┐  ┌────────────────┐  │
│  │ path-server  │  │ session.js   │  │ mineflayer bot │  │
│  │ (TCP server) │──│(message disp)│──│(loopback conn) │  │
│  └──────────────┘  └──────┬───────┘  └───────┬────────┘  │
│                           │                   │           │
│                    ┌──────┴───────┐  ┌────────┴────────┐  │
│                    │ loopback-svr │  │ @nxg-org/mine-  │  │
│                    │ (MC protocol)│  │ flayer-pathfind │  │
│                    └──────────────┘  └─────────────────┘  │
└───────────────────────────────────────────────────────────┘
```

---

## Subsystem 1: Entry Point — `DinoPathMod.java`

**What it does**: Initializes all subsystems, spawns the Node.js brain, wires client-tick handlers.

**Key flow**:
```
init() → BlockInfo static init → BotcraftPhysics slipperiness tables
       → BotProxy + ThePathfinder singletons
       → startBrainServer() spawns Node.js child process
       → PathBridge connects to brain on port 25570 + hash(username)%100
       → registers ClientTickEvent handler
```

**Tick dispatch** (every client tick):
```
START phase: PathBridge.pollInbound() → drains brain messages
             ThePathfinder.onClientTick() → A* compute + PathExecutor.tick()
END phase:   WorldSnapshot.streamNewChunks() → feeds brain world data
             PathBridge.sendState() → position, velocity, onGround, isInWater
             Per-move repath check → 40-tick re-plan timer
```

**Brain command mapping** (`BRAIN_MOVE_TYPES`):
```
m.moveType.constructor.name → Java MovementProvider class
"IdleMovement" → IdleMovement, "MovementAscend" → MovementAscend,
"MovementDescend" → MovementDescend, "MovementDiagonal" → MovementDiagonal,
"Forward" → Forward, "ForwardJump" → ForwardJump,
"ForwardDropDown" → ForwardDropDown, "Diagonal" → Diagonal,
"StraightDown" → StraightDown, "StraightUp" → StraightUp,
"ParkourForward" → ParkourForward, "ParkourDiagonal" → ParkourDiagonal
```

---

## Subsystem 2: Brain Bridge — `PathBridge.java`

**Protocol**: Newline-delimited JSON over TCP, `127.0.0.1:{port}`.

**Java → Brain**:
| Message | When | Fields |
|---|---|---|
| `state` | Every tick (END phase) | x, y, z, vx, vy, vz, yaw, pitch, onGround, isInWater |
| `blocks` | Every ~20 ticks | data: [[x,y,z,stateId], ...] |
| `goto` | On command | x, y, z |
| `stop` | On cancel | — |

**Brain → Java** (polled via `pollInbound()`):
| Message | Contains |
|---|---|
| `controls` | Legacy: per-tick recording from sim (not used in generation mode) |
| `path` | status, calcTime, moves: [{type, entry, exit, cost}, ...] |
| `status` | msg |

**Thread safety**: Background reader thread → `BlockingQueue` → game thread polls.

---

## Subsystem 3: Bot Actuation — `BotProxy.java`

**How controls work** (the core problem):
```java
// 7 recognized keys in boolean[7] array
"forward", "back", "left", "right", "jump", "sneak", "sprint"

// Individual set
setControl("forward", true) → controls[0] = true
                            → KeyBinding.setKeyBindState(keyBindForward, true)

// Bulk clear — called between every move!
clearControls() → all 7 keys released
                → KeyBinding.setKeyBindState(each, false)
                → player.setSneaking(false), player.setSprinting(false)
```

**Yaw/Pitch conversion** (problematic):
```java
// Read: MC degrees → mineflayer radians
yaw()   = wrap(PI - toRadians(rotationYaw))
pitch() = -toRadians(rotationPitch)

// Write: mineflayer radians → MC degrees (with shortest-path normalization)
look(yaw, pitch):
  targetDeg = toDegrees(PI - yaw)
  delta = ((targetDeg - currentDeg) % 360 + 540) % 360 - 180  // shortest path
  rotationYaw = (float)(currentDeg + delta)    // float truncation!
  rotationPitch = (float)toDegrees(-pitch)
```

**Critical issue**: Every read/write goes through radian↔degree conversion with float truncation. Accumulated error over many moves causes directional drift.

---

## Subsystem 4: Pathfinding Orchestrator — `ThePathfinder.java`

**State machine**:
```
goto_(goal) → creates ContinuousPathProducer → sets computeNeeded
onClientTick() → producer.advance() (A* with 40ms budget)
               → PathStatus.SUCCESS → executionRunner.perform(path, goal)
               → PathStatus.PARTIAL → continue computing next tick
               → PathStatus.NO_PATH/TIMEOUT → stop
```

**Per-move repathing**: Every 40 ticks, if no meaningful progress, requests new path from brain. Recovery system with max depth 5.

**Default registrations**:
| Provider | Executor | Optimizer |
|---|---|---|
| Forward | NewForwardExecutor | LandStraightAheadOpt |
| Diagonal | NewForwardExecutor | LandStraightAheadOpt |
| ForwardDropDown | ForwardDropDownExecutor | DropDownOpt |
| ForwardJump | NewForwardJumpExecutor | ForwardJumpUpOpt |
| StraightDown | StraightDownExecutor | — |
| StraightUp | StraightUpExecutor | — |
| ParkourForward | ParkourForwardExecutor | — |
| ParkourDiagonal | ParkourDiagonalExecutor | — |

---

## Subsystem 5: Path Executor State Machine — `PathExecutor.java`

**Phases**: `IDLE → ALIGN → INIT → PERFORM → (next move) → IDLE`

**While-loop compression** (line 252):
```java
while (!settled && currentPath != null) {
    switch (runnerStage) {
        case IDLE:    processIdleStage();    break;
        case ALIGN:   processAlignStage();   break;  // onAlign → COMPLETE?
        case INIT:    processInitStage();    break;  // onInit → clearControls!
        case PERFORM: processPerformStage(); break;  // onTick → setControls
        case OPTIMIZE:processOptimizeStage(); break;
    }
}
```

Multiple stages can advance in a single tick — `clearControls()` in INIT then `setControl()` in PERFORM happen in the same tick pass, creating a race condition on what Minecraft actually processes.

**Stuck watchdog**: 7000ms with no positional progress → `CancelError` → recovery path.

---

## Subsystem 6: Movement Framework

### Providers (A* neighbor generation)
Each extends `MovementProvider` with a 19×19×7 block-info cache.

| Provider | Generates | Directions |
|---|---|---|
| Forward | Walk 1 block | 4 cardinal |
| ForwardJump | Jump up 1 block | 4 cardinal |
| ForwardDropDown | Walk + fall | 4 cardinal |
| Diagonal | Diagonal walk | 4 intercardinal |
| StraightDown | Drop 1 block | (0,-1,0) |
| StraightUp | Jump/climb up 1 | (0,1,0) |
| ParkourForward | Gap jump 1-3 | 4 cardinal |
| ParkourDiagonal | Diagonal gap | 4 intercardinal, 3×3 offsets |

### Executors (movement execution)
Each extends `MovementExecutor` with the three-phase pipeline:

| Executor | Key behavior |
|---|---|
| NewForwardExecutor | canJump simulation (snapshot→sim→decide), landAlign, diagonal settle |
| NewForwardJumpExecutor | JumpCalculator timing triple, water-aware variant |
| ForwardDropDownExecutor | Sequential breaks, rapid concurrent placements |
| StraightDownExecutor | Break below, free-fall |
| StraightUpExecutor | Velocity-aware centering, place-while-jumping |
| ParkourForwardExecutor | 3 jump strategies, backup FSM, yaw locking |
| ParkourDiagonalExecutor | Tighter yaw epsilon (0.12 vs 0.16 rad) |

---

## Subsystem 7: Physics Engine — `BotcraftPhysics.java`

Faithful 1.8.9 physics port from `@nxg-org/mineflayer-physics-util`.

**Key constants**:
```
GRAVITY = 0.08, JUMP_VELOCITY = 0.42, AIR_DRAG_Y = 0.98
DEFAULT_SLIPPERINESS = 0.6, AIR_FRICTION = 0.91
PLAYER_SPEED = 0.1, SPRINT_MODIFIER = 1.3
STEP_HEIGHT = 0.6
```

**Simulate pipeline** (per tick):
1. Liquid detection (water/lava from full-BB scan)
2. Web slowdown (velocity zero)
3. Compute strafe/forward from controls (input scale 0.98, sneak ×0.3)
4. Water branch: jump impulse +0.04, applyHeading, drag ×0.8, gravity
5. Land/air branch: jump impulse, slipperiness friction, acceleration
6. `moveEntity()`: Y→X→Z sequential collision, step-assist 0.6, slime bounce
7. Gravity -0.08, vertical drag ×0.98, horizontal drag

**Role**: Validation only — "will I reach the target if I jump now?" Not used for planning.

---

## Subsystem 8: Node.js Brain

**Entry**: `tools/path-server/path-server.js` — TCP server on port 25570.

**Session** (`lib/session.js`):
- Creates loopback MC 1.8.9 server (`minecraft-protocol`)
- Boots mineflayer bot connecting to loopback
- Drives A* via `setInterval(() => bot.emit('physicsTick'), 0)`
- Gap-detection rewrite: scans Forward moves at 25/50/75%, rewrites to ParkourDiagonal/ForwardJump

**Loopback server** (`lib/loopback-server.js`):
- Holds prismarine-chunk columns
- `feedBlocks([[x,y,z,stateId],...])` → updates chunks → sends `map_chunk` packets to bot

**Dependencies**: `@nxg-org/mineflayer-pathfinder`, `minecraft-protocol`, `mineflayer`, `prismarine-chunk`

---

## Subsystem 9: Post-Optimizer System

Merges consecutive same-type moves into single longer moves for smoother execution.

| Optimizer | What it merges |
|---|---|
| LandStraightAheadOpt | Forward/Diagonal at same Y level |
| DropDownOpt | ForwardDropDown sequence |
| ForwardJumpUpOpt | ForwardJump sequence |
| BridgeOptimizer | Bridge moves (plugin) |

**How it works**: Runs during OPTIMIZE stage, one path index per tick. Creates merged Move with summed costs and concatenated interactions.

---

## Subsystem 10: Plugin System

| Plugin | Provides |
|---|---|
| BridgePlugin | BridgeConfig (normal/godbridge/breezily), BridgeProvider, BridgeExecutor (938 lines — most complex class), BridgeOptimizer |
| LadderPlugin | LadderForward, LadderDiagonal, LadderLandingForward, LadderLandingDiagonal, AroundCornerDiagonal + executors |
| NeoPlugin | NeoProvider, NeoExecutor, NeoAlignUtils (700 lines of yaw math) |

Registration via `Setup.apply(pathfinder)` → registers providers, executors, and optimizers.

---

## Known Issues

1. **Execution doesn't work in Java.** The mineflayer brain computes correct paths, but the Java-side executors don't execute them reliably. The root cause is unknown. See [03-execution-comparison.md](./03-execution-comparison.md).
2. **DinoPath-Lite, a separate project, works end-to-end** — so we build from there (see `litepathmerge/`).
