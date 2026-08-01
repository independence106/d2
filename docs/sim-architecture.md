# Simulation Architecture

## The One Pattern

Every physics simulation in the executor system follows this pattern:

1. Snapshot bot state (position, velocity, onGround, controls)
2. Apply candidate controls (jump, sprint, forward, yaw)
3. Tick BotcraftPhysics forward N times
4. Check result (position, onGround, collision, AABB overlap)
5. Decide based on result

The simulation runs on a **copy** of bot state. Never modifies the live bot. Purely predictive.

## simJump() — Point and Shoot

Snapshot → set forward+jump+sprint → tick until onGround → check landing position.

**Controller:** None. Controls set once at tick 0. No mid-air correction.
**Used by:** JumpCalculator.checkImmediateSprintJump
**Answers:** "If I jump from here facing this direction, where do I land?"

## simJumpAdvanced() — Continuous Mid-Air Aim

Snapshot → per-tick controller:
  - stateLookAt(state, goal) — re-aim toward target EVERY tick
  - Apply phase timing (backup → forward → sprint → jump)
→ tick until onGround or collision

**Controller:** Yes, re-aims every tick + phase-based control application.
**Used by:** JumpCalculator.findJumpPoint() brute-force search
**Answers:** "If I back up for N ticks, sprint at tick S, jump at tick J — turning toward the goal continuously — do I land on target?"

## ParkourJumpHelper — Strategy Simulators

All use JumpSim controller factories with per-tick re-aiming:

### simForwardMove()
smartJumpMovement every tick → simulate until onGround or collision → check AABB overlap
**Answers:** "Running forward with smart movement, do I reach target?"

### simJumpFromEdge()
Phase 1: sprint until edge detected. Phase 2: jump + smart movement.
**Answers:** "If I sprint to the edge then jump, do I land on target?"

### simFallOffEdge()
Sprint forward without jump → fall off edge → land → check AABB overlap.
**Answers:** "If I sprint off without jumping, do I land on target below?"

### simBackupJump()
Back up to candidate → jump forward with smart movement.
**Answers:** "From what backup position can I make this jump?"

## isComplete() — Arrival Detection

Snapshot → jump=false → tick 1-2 times → check:
  - Predicted AABB overlaps target block?
  - Velocity consistent with arrival direction?
  - Fallback: xzDistance < 0.2 && same Y && onGround

**Controller:** None (passive drift).
**Answers:** "Am I at the target block now or in the next 1-2 ticks?"

## canJump() — Jump Viability

Snapshot → jump=true → tick until onGround or collision (max 20) → check:
  - Overshot above entryY? → NO
  - Travelled past exit? → NO
  - Hit wall? → NO
  - Landed safely? → YES

**Controller:** Jump held every tick, no aim change.
**Answers:** "If I press jump right now, do I land safely?"

## Mid-Air Correction Support

| Sim | Re-aims mid-air? |
|---|---|
| simJump() | No — set and forget |
| simJumpAdvanced() | Yes, every tick via stateLookAt() |
| ParkourJumpHelper methods | Yes, every tick via smartMovement |
| isComplete() | No — passive drift |
| canJump() | No — jump held, no yaw change |

Mid-air correction: stateLookAt() rotates simulated yaw toward goal, which affects applyHeading() (the Entity.moveFlying port), changing the direction of forward/strafe force in the air.

## What The Sim Does NOT Model

- Block placing/breaking during movement
- Other entities (block collision only)
- Server anti-cheat
- Network latency
