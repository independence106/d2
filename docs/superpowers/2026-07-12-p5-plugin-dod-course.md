# DinoPath P5 — Plugin Definition-of-Done Course & Verification Log

> **Task 5.14.** Purpose-built in-game course for verifying the three example
> plugin groups (ladders, neos, bridging), plus the verification criteria and a
> fillable log.
>
> **Environment note.** This deliverable has two halves. The **code-side DoD**
> (compilation, unit tests, and registration wiring) is fully verifiable in the
> build environment and is recorded below. The **live in-game DoD** (a real
> Minecraft 1.8.9 client running the mod on the course) cannot be executed in a
> headless build environment — it is the user's step. The course design and a
> fillable log are provided so a human can run and record it.

---

## 1. Code-side DoD (verified in-build)

These are the parts of "done" that do not require a running client:

- [x] **Compiles.** `./gradlew compileJava compileTestJava` is green (JDK 8 —
      `JAVA_HOME=<Adoptium jdk-8.0.482.8-hotspot>`; the default PATH `java` is
      JDK 21 and will fail Gradle 4.5's launcher).
- [x] **Unit tests pass.** `./gradlew clean test` is green. Pure-logic coverage
      exists for every plugin's testable surface: ladder support geometry &
      `AABB.intersect`; neo yaw-alignment math, rotate utils, and provider
      side-selection; bridge utils/trackers, `PathSplicer`, `BridgeOptimizer`,
      `mergeWithDefaults` partial-merge, and the executor rotation/movement math.
      (Tick-driven executor behaviour is intentionally deferred to the live run.)
- [x] **Registration wiring.** Each group exposes a `*Setup.apply(...)` that
      registers through the core extension points:
    - `LadderSetup.apply(bot, pf)` → `setExecutor` × 5 (LadderForward/Diagonal/
      LandingForward/LandingDiagonal + AroundCornerDiagonal). Returns 5.
    - `NeoSetup.apply(bot, pf[, settings])` → `setExecutor(NeoProvider →
      NeoExecutor)`. Returns 1.
    - `BridgeSetup.apply(bot, pf[, config])` → `addOptimizer(Forward/Diagonal →
      BridgeOptimizer, BridgeExecutor.withConfig(cfg), priority 150)`. Returns 2.
- [x] **Command harness.** `/dinopath mode <ladder|neo|bridge>` activates a
      group; `/dinopath bridge <x> <y> <z> [mode]` / `bridgemode <mode>` drive
      bridging; `inventory`/`scaffold`/`jump`/`lookat`/`pos`/`come` are wired.

**Full-suite result (2026-07-12):** `749 tests, 0 failures, 0 errors` across 73
test classes (`./gradlew clean test`, JDK 8).

---

## 2. Course design (build in Creative)

Build the following on a flat Creative platform. Coordinates are relative to a
start block `S`; pick any origin.

### 2A. Ladder course
1. **Ladder-assisted jump** — a 3-block gap over air with a ladder on the far
   landing edge. Repeat with landing variants: +1 down, flat, +1 up, +2 up.
2. **Ladder climb** — a 4-block-high ladder column with a landing platform on
   top.
3. **Ladder diagonal** — a diagonal ladder-assisted jump; build both a direct
   and an offset-diagonal variant.
4. **Around-corner** — an L-shaped solid wall forcing the bot to round a corner
   (solid corner blocks, no ladder).
5. **Landing-on-ladder** — sections where the target is the ladder block itself
   (+1 down / flat / +1 up).

### 2B. Neo course
1. **Neo 2-block** — a 2-tall wall 1 block deep with solid sides; landing 2
   blocks ahead.
2. **Neo 3-block** — a 2-tall wall 2 blocks deep with solid sides; landing 3
   blocks ahead (requires sprint).
3. **Open-side variants** — walls open on only the left, then only the right, to
   exercise side detection.
4. **Chained neos** — neo → neo → neo down a corridor.

### 2C. Bridge course (carry a stack of dirt/cobblestone)
1. **Normal** — 5-block gap, `normal` mode.
2. **GodBridge** — 7-block gap, `godbridge` mode.
3. **Breezily** — 5-block gap, `breezily` mode.
4. **Diagonal** — 5-block gap at 45°.
5. **Elevated** — start 3 blocks up, 5-block gap (exercises the elevated
   threshold).

---

## 3. Run procedure

1. Launch the 1.8.9 client with the mod, enter a Creative world, build the
   course, and stand on the start block with scaffold blocks in the hotbar (for
   the bridge course).
2. Activate a group: `/dinopath mode ladder` (or `neo`). For bridging use
   `/dinopath bridgemode normal` (or `godbridge`/`breezily`), or the one-shot
   `/dinopath bridge <x> <y> <z> <mode>`.
3. Start a path: `/dinopath goto <x> <y> <z>` to the section's end block.
4. Observe and record (§5). `/dinopath cancel` to stop; `/dinopath status` to
   inspect; `/dinopath debug` to toggle logging.

---

## 4. Verification criteria (per section)

- **Loads clean** — no `ClassNotFoundException`/`NoSuchMethodError`/NPE during
  `*Setup.apply`.
- **Providers registered** — the plugin's providers appear in the A* search near
  the relevant terrain (ladder moves near ladders, neo moves near neo walls,
  bridge optimizer merges Forward/Diagonal runs that place blocks).
- **Executor performs** — the bot physically completes the movement (ladder
  parkour / neo wall traversal / bridging across the gap).
- **No spurious cancels** — no unexpected `CancelError`/reset during normal
  operation (a fall or genuine dead-end may legitimately cancel).

---

## 5. Verification log (fill in during the live run)

| Section | Loads clean | Provider used in path | Executor completes | Notes / anomalies |
|---|---|---|---|---|
| Ladder — assisted jump | ☐ | ☐ | ☐ | |
| Ladder — climb | ☐ | ☐ | ☐ | |
| Ladder — diagonal | ☐ | ☐ | ☐ | |
| Ladder — around-corner | ☐ | ☐ | ☐ | |
| Ladder — landing-on-ladder | ☐ | ☐ | ☐ | |
| Neo — 2-block | ☐ | ☐ | ☐ | |
| Neo — 3-block (sprint) | ☐ | ☐ | ☐ | |
| Neo — open-side L/R | ☐ | ☐ | ☐ | |
| Neo — chained | ☐ | ☐ | ☐ | |
| Bridge — normal | ☐ | ☐ | ☐ | |
| Bridge — godbridge | ☐ | ☐ | ☐ | |
| Bridge — breezily | ☐ | ☐ | ☐ | |
| Bridge — diagonal | ☐ | ☐ | ☐ | |
| Bridge — elevated | ☐ | ☐ | ☐ | |

---

## 6. Known deferrals / watch-items for the live run

These are recorded in the SDD ledger (`.superpowers/sdd/progress.md`) and are the
most likely places live behaviour diverges from the port's static correctness:

- **Stick-click trigger** (ladder.ts/neo.ts/bridge.ts) is a stub — needs a
  `NetHandlerPlayClient.handleAnimation` mixin; use `/dinopath` commands instead.
- **Bridge block-equip** — `BridgeExecutor` mouse-places whatever block is held;
  auto-equipping the scaffold block from inventory is a documented simplification
  (keep a placeable block selected in the hotbar).
- **`rightClick` timing** — mouse placement raycasts fresh from the current look;
  verify placements land where intended, especially in `godbridge`/`breezily`.
- **Ladder `_advanceBackup` FAILED → CancelError** (vs the TS fall-through to
  `_startExecution`) mirrors the core `ParkourForwardExecutor`; watch for
  over-eager cancels on failed ladder backups.
- **Executor look/aim** is instant via `bot.look` (radians→degrees) — confirm no
  visual snapping issues that break placement or wall-clearing.

When the live run is complete, record the filled table (and any fixes it
triggers) back into the SDD ledger.
