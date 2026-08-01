# DinoPath Architecture Audit

Comprehensive comparison of two Minecraft Forge 1.8.9 pathfinding mods.

## Documents

| # | File | Content |
|---|---|---|
| 1 | [01-dinopath-architecture.md](./01-dinopath-architecture.md) | DinoPath (`mineflayer-test` branch) — full subsystem audit |
| 2 | [02-dinopath-lite-architecture.md](./02-dinopath-lite-architecture.md) | DinoPath-Lite (Test1) — full subsystem audit |
| 3 | [03-execution-comparison.md](./03-execution-comparison.md) | **Critical**: Why DinoPath's Java execution never worked and why Lite's does |
| 4 | [04-side-by-side.md](./04-side-by-side.md) | Master comparison table — every subsystem, every move type |

## Quick Summary

| | DinoPath | DinoPath-Lite |
|---|---|---|
| **Brain** | mineflayer + prismarine-chunk + npm deps | Zero-dependency Node.js, custom A\*, custom world model |
| **Move types** | 8 (Forward, Jump, Drop, Diagonal, Straight, Parkour) | 12 (adds Neo, Swim, Climb, Bridge, Tower) |
| **Actuation** | Piecemeal `setControl()` calls — **gaps between moves** | Atomic `InputFrame` every tick — **no gaps** |
| **Physics** | Validation ("will this work?") | Synthesis ("what sequence works?") |
| **Execution model** | 4-phase state machine (IDLE→ALIGN→INIT→PERFORM) | Single tick method, per-move-type dispatch |
| **Optimization** | Post-optimizers merge consecutive moves | None (follows A\* path 1:1) |
| **Plugins** | Bridge, Ladder, Neo via plugin system | All inline in PathExecutor |
| **Protocol** | Simple: `{type, x, y, z}` | Version 2: epoch/revision/sequence, 10 status types, block actions |
| **Status** | **Execution doesn't work in Java — cause unknown** | **Working end-to-end** |

## Key Insight

We don't know exactly why DinoPath's Java execution fails. DinoPath-Lite works, so we build from there. The `litepathmerge/` directory refactors Lite with DinoPath's better infrastructure (abstract executors, post-optimizers) while preserving what makes Lite work.

Read [03-execution-comparison.md](./03-execution-comparison.md) for the full analysis of observable differences.
