# DinoPath P4 — Executors, Orchestration & Actuation

> **Checklist header:** Tasks use `- [ ]` checkbox syntax. Mark `- [x]` when impl + test pass. Verification column = `J` (JUnit) or `IG` (in-game). Each task: failing test -> run(fail) -> minimal impl -> run(pass) -> commit. Test cmd: `cd /c/Users/JasonZ/DinoPath && ./gradlew test --tests "com.dino.PathExecutorTest"` (JUnit); in-game verification by launching MC with `/dinopath goto x y z`.
>
> **Branch:** `phase/p4-exec` from previous phase.

**Goal:** Convert every async/EventEmitter pattern in the executor chain to a synchronous tick-driven state machine on `ClientTickEvent`. Build 8 concrete executors, BotProxy actuation (KeyBinding toggling + PlayerControllerMP interactions), two path producers, post-optimizer pipeline, PathExecutor (RunnerStage machine), ThePathfinder (time-sliced compute + event-reset wiring), exceptions, and the `/dinopath` in-game harness. All wired end-to-end: the bot walks, jumps, drops, towers, and parkours to a GoalBlock; cancel/interrupt/reset work; mid-path block change triggers recompute.

## Files created

All under `C:\Users\JasonZ\DinoPath\src\main\java\com\dino\` unless noted.

| # | File | Package | Source (TS) |
|---|---|---|---|
| 4.1 | `exceptions/CancelError.java`, `AbortError.java`, `ResetError.java`, `ManualResetError.java`, `TickAdvanceError.java` | `com.dino.exceptions` | `src/mineflayer-specific/exceptions.ts` |
| 4.2 | `movements/executors/MovementExecutor.java` | `com.dino.movements.executors` | `src/mineflayer-specific/movements/movementExecutor.ts` |
| 4.3 | `compat/BotProxy.java` (write-surface additions) | `com.dino.compat` | (new — write half) |
| 4.4 | `movements/interact/InteractHandler.java`, `PlaceHandler.java`, `BreakHandler.java` (perform/abort tick handshake) | `com.dino.movements.interact` | `src/mineflayer-specific/movements/interactionUtils.ts` |
| 4.5 | `movements/executors/IdleMovementExecutor.java` | `com.dino.movements.executors` | `src/mineflayer-specific/movements/movementExecutors.ts` |
| 4.6 | `movements/executors/NewForwardExecutor.java` | same | same |
| 4.7 | `movements/executors/ForwardJumpExecutor.java`, `NewForwardJumpExecutor.java` | same | same |
| 4.8 | `movements/executors/ForwardDropDownExecutor.java` | same | same |
| 4.9 | `movements/executors/StraightDownExecutor.java` | same | same |
| 4.10 | `movements/executors/StraightUpExecutor.java` | same | same |
| 4.11 | `movements/executors/ParkourForwardExecutor.java`, `ParkourDiagonalExecutor.java` | same | same |
| 4.12 | `PathingUtil.java` | `com.dino` | `src/PathingUtil.ts` |
| 4.13 | `producers/ContinuousPathProducer.java` | `com.dino.producers` | `src/mineflayer-specific/pathProducers/continuousPathProducer.ts` |
| 4.14 | `producers/PartialPathProducer.java`, `AdvanceRes.java`, `PathProducer.java` | `com.dino.producers` | `src/mineflayer-specific/pathProducers/index.ts`, `partialPathProducer.ts` |
| 4.15 | `post/MovementOptimizer.java`, `post/Optimizer.java` | `com.dino.post` | `src/mineflayer-specific/post/optimizer.ts` |
| 4.16 | `post/LandStraightAheadOpt.java`, `DropDownOpt.java`, `ForwardJumpUpOpt.java`, `post/OptimizationRegistry.java` | `com.dino.post` | `src/mineflayer-specific/post/optimizers.ts`, `registry.ts` |
| 4.17 | `post/Replacer.java`, `MovementReplacement.java`, `ReplacementHandler.java`, `Performer.java` | `com.dino.post`, `com.dino` | `src/mineflayer-specific/post/replacement.ts`, `replacements.ts`, `performer.ts` |
| 4.18 | `PathExecutor.java` | `com.dino` | `src/pathExecutor.ts` |
| 4.19 | `ThePathfinder.java` | `com.dino` | `src/ThePathfinder.ts` |
| 4.20 | `command/PathCommand.java`, `DinoPathMod.java` (enhanced) | `com.dino.command`, `com.dino` | (new — in-game harness) |

## Verification types

- **J (JUnit):** `isLookingAt` angle math, `RunnerStage` transitions given a scripted executor stub, exception--transition mapping, `PartialPathProducer` slicing/accumulation, `Optimizer` merge over a fixed `Move` list, `PathingUtil` dig-cost memoisation, `MovementExecutor.isComplete` with scripted bot state.
- **IG (In-game):** actual walking/jumping/dropping/towering/parkour in a flat test world with `GoalBlock`. Cancel/interrupt/reset via chat commands. Mid-path block placement triggers recompute (verified by watching bot reroute).

---

## Task 4.1 — Exceptions (5 classes)

**Source:** `src/mineflayer-specific/exceptions.ts`  
**Files:** `exceptions/CancelError.java`, `AbortError.java`, `ResetError.java`, `ManualResetError.java`, `TickAdvanceError.java`

**Port notes:**
- JS `Error` → Java `RuntimeException` (these are flow-control exceptions thrown in tick handlers and caught by `PathExecutor`).
- `ResetError` has a `String reason` field and static `fromReason(String)` factory.
- `ManualResetError extends ResetError` with hardcoded reason `"goalReassignment"`.
- `TickAdvanceError` takes `(String label, int beforeTick, int afterTick)` — purely diagnostic, carried verbatim.

**Steps:**
1. Create `com.dino.exceptions` package.
2. `CancelError` — `extends RuntimeException`. Single no-arg or String-message constructor.
3. `AbortError` — `extends RuntimeException`. Same.
4. `ResetError` — `extends RuntimeException`. Field `public final String reason`. Constructor `(String reason)` and `(String reason, String message)`. Static `fromReason(String reason)` returns `ManualResetError` if `"goalReassignment"` else `new ResetError(reason)`.
5. `ManualResetError extends ResetError` — constructor chains `super("goalReassignment", "manual reset.")`.
6. `TickAdvanceError` — `extends RuntimeException`. Constructor `(String label, int beforeTick, int afterTick)` builds message.
7. **Test (J):** instantiate each; verify `ManualResetError` is instanceof `ResetError`; verify `ResetError.fromReason("goalReassignment")` returns `ManualResetError`.

---

## Task 4.2 — `MovementExecutor` base tick contract + look/sim helpers

**Source:** `src/mineflayer-specific/movements/movementExecutor.ts`  
**File:** `movements/executors/MovementExecutor.java`

**Interface contract per master plan:**
```java
public abstract class MovementExecutor extends Movement {
  public boolean aborted;
  public InteractHandler cI();
  public void onInit(Move m, int idx, List<Move> path);          // = _performInit (was async → now sync)
  public TickResult onAlign(Move m, int tick, Goal<Move> goal);   // = _align → TickResult not boolean
  public TickResult onTick(Move m, int tick, int idx, List<Move> path); // = _performPerTick → TickResult
  public boolean isComplete(Move start, Move end, CompleteOpts o);
  public void reset();
  public void abort(Move m);
  /* look/isLookingAt/simForward/postInitAlignToPath helpers */
}
```

**Adaptation notes (async → sync):**
- Source `perform()` held a physicsTick listener loop + `await this._performPerTick()`. **Deleted entirely.** The caller (`PathExecutor`) drives the executor via `onInit`/`onAlign`/`onTick` one step per client tick.
- Source `_performInit` called `holdUntilAborted` then `performInit`. In Java: `onInit` = `performInit` (no holdUntilAborted — exceptions thrown directly to caller).
- Source `_performPerTick` called `holdUntilAborted` then `performPerTick`, returning `boolean|number`. In Java: `onTick` returns `TickResult` (CONTINUE / COMPLETE / ERROR_CANCEL / ERROR_ABORT / ERROR_RESET). The `boolean|number` return (false=continue, true=move-complete, number=index delta) maps: `false`→CONTINUE, `true`→COMPLETE, `number>0`→COMPLETE with index advance encoded in `PathExecutor` state (executor just returns COMPLETE and PathExecutor advances index).
- Source `_align` → `onAlign` returning `TickResult` (CONTINUE while aligned==false, COMPLETE when aligned==true, error on exception).
- Source `holdUntilAborted` (abort breaks/places, wait for safe-to-cancel). In Java: `abort()` is called once by PathExecutor on Cancel/Reset; it clears controls, aborts any pending interaction, sets `aborted=true`.
- Source `isComplete` — synchronous already, port verbatim with adaptation: `EntityPlayerSP` fields replace `bot.entity.*`. Uses `BotProxy` for velocity/position.
- Source `isInitAligned` — synchronous BB collision check, port verbatim.
- Source `look/pathLook/lookAt/isLookingAt/isLookingAtYaw/isLookingAtRotation` — **pure math** (atan2, dot products). Port verbatim. The async `await bot.look(yaw, pitch)` becomes instant rotation set (`BotProxy.look(double yaw, double pitch)` which sets `rotationYaw`/`rotationPitch`). Gradual look is an option: a `LookState` inner class with `targetYaw/targetPitch/tickCount/maxTicks` that `onTick` checks and interpolates.
- Source `performInteraction` — interacts with `noAwait:true` → `pendingInteraction` field, resolved on a later tick.
- Source `postInitAlignToPath` — sets controls + look + calls `botStrafeMovement`/`botSmartMovement`. Port verbatim (sync — just sets controls).

**Fields:**
```java
protected BaseSimulator sim;
protected EPhysicsCtx simCtx; // → SimulationContext in Java port
protected IPhysics engine;    // → EntityPhysics
public InteractHandler cI;    // current interaction
public boolean aborted;
public String resetReason;
// look state (for gradual rotation)
public static class LookState {
  public double targetYaw, targetPitch;
  public int tickCount, maxTicks;
  public boolean done;
}
protected LookState pendingLook;
// interaction state (for noAwait interactions)
protected InteractHandler pendingInteraction;
protected int pendingInteractionTicks;
```

**Methods ported:**
- `getRemainingBreaks()` / `getRemainingPlaces()` — filter `currentMove.toBreak/toPlace` by `needToPerform()`.
- `isTooLow(Move)` — throws `CancelError` if bot Y < entry/exit.
- `abort(Move, AbortOpts)` — sync: set `aborted=true`, clear `pendingInteraction`, clear controls via BotProxy.
- `reset()` — reset executor state, clear aborted/resetReason.
- `isComplete(Move, Move, CompleteOpts)` — the big BB/velocity/simulation check. Port verbatim: replaces `bot.entity.*` with `BotProxy.*`, `bot.physicsUtil.engine.simulate` with `this.engine.simulate(this.simCtx, this.world)`.
- `isInitAligned(Move, Vec3, InitAlignOpts)` — BB checks + direction dot.
- `safeToCancel(Move)` — checks `onGround || isInWater`.
- `tooLowCheck(Move)` / `getTooLowCheckY(Vec3)`.
- `interactNeeded(int ticks)` — synchronous iteration over breaks then places, returns first viable.
- `performInteraction(InteractHandler, InteractOpts)` — sets `cI`, calls `performPlace` or `performBreak`.
- `performPlace` / `performBreak` — trigger via BotProxy, set `pendingInteraction` if `noAwait`.
- `lookAtPathPos(Vec3, boolean)` — compute yaw from dx/dz, call `BotProxy.look`.
- `look(yaw,pitch,force)` / `lookAt(vec3,force)` — instant rotation or gradual.
- `isLookingAt(Vec3, double)` — raycast dot check.
- `isLookingAtYaw(Vec3, double)` / `isLookingAtRotation(yaw,pitch,double)` / `isLookingAtYawRotation(yaw,double)` — pure vector math.
- `boundingBoxCheck(AABB, AlignmentBBInfo...)` — iterates block BBs.
- `interpolatedBBCheck(AABB, Vec3, Vec3, double)` — step-point collision.
- `resetState()` → `simCtx.state.update(bot)`.
- `simUntil(...)` / `simUntilGrounded(Controller)` / `simJump(...)` — simulator helpers.
- `postInitAlignToPath(Move, PostInitAlignOpts)` — look + `Controls.strafeMovement`/`smartMovement`.
- `simForward(SimOpts)` — tick simulator forward.
- `doWaterLogic()` — checks water/submerged.
- New helper `tickGradualLook()` — if `pendingLook != null` and not done, interpolate yaw/pitch one step per call then clear when reached (used inside `onAlign`/`onTick`).

**Steps:**
1. Create `TickResult` enum in `movements/executors` package.
2. Create `MovementExecutor` abstract class extending `Movement` (from P3).
3. Port all fields, constructor (creates `BotcraftPhysics`, `BaseSimulator`, `SimulationContext` via BotProxy).
4. Port all methods listed above. Each `async` method that returned `Promise<boolean>` becomes synchronous returning `TickResult` / `boolean`.
5. For `isComplete`: adapt `bot.pathfinder.world.getBlockInfo(...)` → `this.world.getBlockInfo(...)`. Adapt `bot.entity.position/velocity/yaw/pitch/onGround` → `botProxy.position()/velocity()/yaw()/pitch()/onGround()`. Adapt `bot.physicsUtil.engine.simulate(ectx, world)` → `engine.simulate(simCtx, world)`.
6. **Test (J):** verify `isLookingAt` angle math with known yaw/pitch pairs; verify `safeToCancel` returns false when `!onGround && !inWater` given a mock BotProxy; verify `TickResult.CONTINUE`/`COMPLETE` enum identity; verify `tooLowCheck` logic with scripted positions.

**Note:** The interaction methods (`performPlace`, `performBreak`, `interactNeeded`) are **ported structurally** here but the actual `PlayerControllerMP` calls go through BotProxy (4.3) and the InteractHandler handshake (4.4). They compile but the interaction pathway is fully live only after 4.3+4.4.

---

## Task 4.3 — BotProxy write surface + KeyBinding actuation

**Source:** (new — write half of `com.dino.compat.BotProxy`)  
**File:** `compat/BotProxy.java` (additions to P1 read-only surface)

**Interface contract:**
```java
// additions to existing BotProxy:
public void setControl(String k, boolean v);   // 'forward','back','left','right','jump','sneak','sprint'
public boolean getControl(String k);
public void clearControls();                   // reset all 7 controls to false
public void saveControlState();                // snapshot current KeyBinding states
public void restoreControlState();             // restore saved snapshot
public void look(double yaw, double pitch);    // instant: set rotationYaw/rotationPitch
public void lookAt(Vec3d target, boolean force); // instant or gradual look
// break/place:
public void startDig(BlockPos pos, EnumFacing face);
public void stopDig();
public void placeBlock(BlockPos ref, EnumFacing face, Vec3d hitVec, EnumHand hand);
public boolean isDigging();
```

**KeyBinding actuation (per spec §5.4 and master plan):**
```java
// VERBATIM toggle helper — the canonical actuation:
private static final String[] CONTROL_KEYS = {"forward","back","left","right","jump","sneak","sprint"};
private static final KeyBinding[] GAME_SETTING_BINDINGS = {
  gameSettings.keyBindForward, gameSettings.keyBindBack,
  gameSettings.keyBindLeft, gameSettings.keyBindRight,
  gameSettings.keyBindJump, gameSettings.keyBindSneak,
  gameSettings.keyBindSprint
};

public void setControl(String k, boolean v) {
  for (int i = 0; i < CONTROL_KEYS.length; i++) {
    if (CONTROL_KEYS[i].equals(k)) {
      KeyBinding.setKeyBindState(GAME_SETTING_BINDINGS[i].getKeyCode(), v);
      // Special side-effects per vanilla:
      if ("sneak".equals(k)) player().setSneaking(v);
      if ("sprint".equals(k)) player().setSprinting(v);
      break;
    }
  }
}
public void clearControls() {
  for (KeyBinding kb : GAME_SETTING_BINDINGS) {
    KeyBinding.setKeyBindState(kb.getKeyCode(), false);
  }
  player().setSneaking(false);
  player().setSprinting(false);
}
```

**Dig/place actuation:**
- `startDig(BlockPos, EnumFacing)` → `Minecraft.getMinecraft().playerController.clickBlock(pos, face)` + store `isDigging=true`. Subsequent ticks call `onPlayerDamageBlock(pos, face)` until server ack via block change event. On cancel: `resetBlockRemoving()`.
- `placeBlock(BlockPos ref, EnumFacing face, Vec3d hitVec, EnumHand hand)` → `playerController.onPlayerRightClick(player, world, stack, pos, face, hitVec)` and/or send `C08PacketPlayerBlockPlacement` directly for predict-block placement.

**Steps:**
1. Add private fields: `boolean[] controls` (size 7), `boolean[] savedControls` (size 7), `boolean isDigging`, `BlockPos digPos`, `EnumFacing digFace`.
2. Implement `setControl/getControl/clearControls`.
3. Implement `saveControlState`/`restoreControlState` (copy boolean array).
4. Implement `look(double yaw, double pitch)` — instant: `player().rotationYaw = (float)yaw; player().rotationPitch = (float)pitch`.
5. Implement `lookAt(Vec3d target, boolean force)` — compute yaw/pitch from target delta, call `look`.
6. Implement `startDig`/`stopDig`/`placeBlock` delegating to `PlayerControllerMP`.
7. **Test (IG):** manually issue `/dinopath forward` (debug command); verify forward key activates and bot moves forward. Verify `clearControls()` stops movement.

---

## Task 4.4 — Interact perform/abort (packet handshake)

**Source:** `src/mineflayer-specific/movements/interactionUtils.ts` (the `perform`/`abort` side)  
**Files:** `movements/interact/InteractHandler.java`, `PlaceHandler.java`, `BreakHandler.java` (perform/abort additions to P3 cost-only skeleton)

**P3 already provided:** `performInfo(BotProxy, int ticks)` (raycast-based visibility check returning `PerformInfo` with ticks-until-visible and raycast data).

**P4 additions:**
```java
// In InteractHandler:
public void perform(BotProxy bot, MovementExecutor exec, InteractOpts opts);
public void abort(BotProxy bot);

// In PlaceHandler:
@Override public void perform(BotProxy bot, MovementExecutor exec, InteractOpts opts) {
  // 1. If noAwait: set pendingInteraction on executor, schedule placeBlock call to BotProxy, return immediately
  // 2. If blocking: call BotProxy.placeBlock(...), then tick-settle until server ack
  // 3. Handle predictBlock: if predictBlock, bypass raycast and place at predicted face
}

// In BreakHandler:
@Override public void perform(BotProxy bot, MovementExecutor exec, InteractOpts opts) {
  // 1. BotProxy.startDig(pos, face)
  // 2. Loop each tick (via executor's tickGradualInteraction) calling BotProxy.onPlayerDamageBlock
  // 3. On block change event (server ack), mark done
  // 4. On abort(), call BotProxy.stopDig() → resetBlockRemoving()
}
```

**InteractOpts:**
```java
public class InteractOpts {
  public PerformInfo info;          // pre-computed performInfo (avoids double raycast)
  public boolean predictBlock;      // skip raycast, use predicted face
  public boolean noAwait;           // fire-and-forget (sets pendingInteraction)
}
```

**Pending interaction state machine (inside MovementExecutor):**
- `pendingInteraction` field holds the active `InteractHandler` and a `ticksRemaining` counter.
- Each `onTick`: if `pendingInteraction != null`, decrement counter. If expired or server ack received, call `pendingInteraction.markDone()`, clear `cI`, clear `pendingInteraction`.
- Used by executors that call `performInteraction(handler, {noAwait:true})` (ForwardDropDown, ForwardJump, Parkour).

**Steps:**
1. Add `perform` and `abort` abstract methods to `InteractHandler` (P3 skeleton).
2. Add `InteractOpts` class.
3. Implement `PlaceHandler.perform`: handle noAwait vs blocking, predictBlock shortcut.
4. Implement `BreakHandler.perform`: dig start → tick damage → server ack.
5. Implement `BreakHandler.abort`: `bot.stopDig()`.
6. Wire `PerformInfo` to carry raycast face data for placement.
7. **Test (IG):** place a block in front and issue `/dinopath goto ~ ~ ~` so the bot must break it. Confirm dig particles appear and block breaks. Place a block in a gap so the bot places. Verify server-ack handshake doesn't soft-lock.

---

## Tasks 4.5–4.11 — The 8 executors

**Source:** `src/mineflayer-specific/movements/movementExecutors.ts` (one file per class, all 8 in the same file)

**General adaptation rule for each:**
- `async performInit(...)` → `void onInit(Move, int, List<Move>)` — synchronous. Any `await` inside the TS `performInit` (like `await this.performInteraction(breakH)`) becomes: if the interaction is `noAwait`, set `pendingInteraction` and return; PathExecutor will call `onTick` repeatedly until the interaction settles. If blocking, the PathExecutor calls `onTick` each tick while `pendingInteraction != null`.
- `async performPerTick(...)` → `TickResult onTick(Move, int tick, int idx, List<Move> path)` — return `CONTINUE`, `COMPLETE`, or `ERROR_*`. The boolean return in TS (`false`=continue, `true`=done) maps to `CONTINUE`/`COMPLETE`.
- `_align(...)` → `TickResult onAlign(Move, int tick, Goal goal)` — return `CONTINUE` while not aligned, `COMPLETE` when aligned.
- `isComplete(Move, Move, CompleteOpts)` — port verbatim.
- `lookAt(...)` calls → `BotProxy.look(yaw, pitch)` for instant, or `executor.pendingLook` for gradual.
- `canJump(...)` — synchronous sim via `BaseSimulator`. Port verbatim: the TS code already runs the sim synchronously; the only async part was `await bot.waitForTicks(1)` which is deleted — each sim step is one `onTick` call.
- `void performInteraction({noAwait:true})` → `pendingInteraction` field resolved on later tick.

### 4.5 — `IdleMovementExecutor`

- `onInit`: no-op.
- `onAlign`: return `COMPLETE` immediately.
- `onTick`: return `COMPLETE` immediately.
- `provideMovements`: no-op.

### 4.6 — `NewForwardExecutor`

**Source class:** `NewForwardExecutor extends MovementExecutor`
- `isComplete`: calls super with `ticks=2`.
- `onInit`: `bot.clearControlStates()`, calls `postInitAlignToPath`.
- `onAlign`: 
  - If `doWaterLogic()` → clear controls, return super.align result.
  - `faceForward()` checks if near place target (`distanceTo < reach+2`).
  - If faceForward → set forward=true, sprint=true (if food>6), call `landAlign`.
  - Else → look at offset + back=true.
- `onTick`:
  - If `cI != null` and interaction doesn't allow external influence → return CONTINUE.
  - Else if `cI == null` → check `interactNeeded(5)`, if found, `performInteraction(handler)` (may set pendingInteraction), return CONTINUE.
  - Check: if not onGround AND not jumping AND not water AND `canJump()` → throw CancelError.
  - Check: if position Y too low → CancelError.
  - `faceForward()` → set jump/canJump, call `postInitAlignToPath`, return `isComplete ? COMPLETE : CONTINUE`.
- `canJump(Move, int, List<Move>)` — port the sync sim verbatim:
  ```java
  // uses sim.simulateUntil with jump=true, checks result position against entry/exit, checks next path move
  ```
- `faceForward()` — returns boolean: true if no place targets near eye.

**Port note on `landAlign`:** The Ts sets control states directly (`bot.setControlState('forward', true)`) then calls `isInitAligned`. In Java this is identical — `botProxy.setControl("forward", true)`, then return `isInitAligned(move, target, opts) ? TickResult.COMPLETE : TickResult.CONTINUE`.

### 4.7 — `ForwardJumpExecutor` + `NewForwardJumpExecutor`

**Source class:** `ForwardJumpExecutor extends MovementExecutor`
- `isComplete`: calls super with `ticks=0`.
- `onAlign`: if water → set jump if y < entry Y. Otherwise call super.align (aligns to entry center).
  - `align1` (called from pathExecutor as part of align phase): two-phase: if `!flag`, wait on ground (if no places, compute `jumpInfo` via `JumpCalculator`); if flag, look at entry, forward+back+sprint, check block under entry.
- `onInit`: clear controls, break all `toBreak`, compute `jumpInfo` (or set forward+jump+sprint if null).
- `onTick`:
  - If `cI != null` and interaction blocks external influence → return CONTINUE (preserve controls during jump).
  - If `ci == null` → check `getRemainingPlaces()`. For each place: if `ticks==0` → rapid-place with `{noAwait:true}`, if `ticks<Infinity` → trigger background interaction.
  - Call `postInitAlignToPath`.
  - Apply jumpInfo phase: backTick→set back, sprintTick→set forward+sprint, jumpTick→set jump if y-enty.y<0.8.
  - Check too-low (y-exit.y < -1.25 → CancelError).
  - If tick > jumpTick and onGround → clear jump, check too-low 2.
  - Return `isComplete ? COMPLETE : CONTINUE`.

**`NewForwardJumpExecutor extends ForwardJumpExecutor`:**
- `onTick`: if `doWaterLogic()` → set jump(height-based), `postInitAlignToPath`, return `isComplete ? COMPLETE : CONTINUE`. Else → super.onTick.

### 4.8 — `ForwardDropDownExecutor`

**Source class:** `ForwardDropDownExecutor extends MovementExecutor`
- `onAlign`: calls `handleSneak(move)` (if water → sneak when y>exitY && !onGround), then super.align.
- `onInit`: `postInitAlignToPath`.
- `onTick`:
  - If `cI != null` and interaction locks → `clearControls()`, return CONTINUE.
  - If `cI == null`:
    - Process sequential breaks (first remaining break, `clearControls()`, `performInteraction`, return CONTINUE).
    - Process concurrent rapid-places: for each place, if ticks==0 → fire-and-forget `noAwait=true`, return CONTINUE; if ticks<Infinity → trigger background, break.
  - Call `postInitAlignToPath`.
  - `handleSneak(move)`.
  - Return `isComplete ? COMPLETE : CONTINUE`.

### 4.9 — `StraightDownExecutor`

**Source class:** `StraightDownExecutor extends MovementExecutor`
- `onAlign`: clear controls. Check xz-distance < 0.2 AND xz-vel < 0.1 → COMPLETE. Look at exitPos. If heading towards goal (velocity dot view dir > 0) → forward+sprint (no sneak), else forward+sneak (slow). Return CONTINUE.
- `onInit`: no-op (breaks handled dynamically in onTick).
- `onTick`:
  - If `cI != null` and interaction locks → clearControls, return CONTINUE.
  - If `cI == null` → process first remaining break (clearControls, performInteraction, return CONTINUE).
  - If inWater → return `tick>0 && y <= exitY ? COMPLETE : CONTINUE`.
  - If y < exitY → CancelError.
  - Return `tick>0 && onGround && y == exitY ? COMPLETE : CONTINUE`.

### 4.10 — `StraightUpExecutor`

**Source class:** `StraightUpExecutor extends MovementExecutor`
- Private helpers: `_getEntryCenter`, `_getExitCenter`, `_getHorizontalOffsetTo`, `_getHorizontalVelocity`, `_isHorizontallyCentered`, `_isHorizontalMotionSmall`, `_facePoint` — port verbatim.
- `_getAirborneCorrectionTarget(Move)` — velocity-aware intercept target. Port verbatim.
- `_applyGroundCentering(Move)` — clearControls, face entry center, smartMovement+strafe, sprint if far. Return true if centered and slow.
- `_applyVerticalAscentControls(Move)` — clearControls, set jump=true, compute correction target, face it, smartMovement+strafe.
- `isAlreadyCompleted`: return `bot.entity.position.y >= exitPos.y`.
- `onAlign`: if !onGround or inWater → `_applyVerticalAscentControls` return CONTINUE. Else → `_applyGroundCentering` return COMPLETE if aligned.
- `onInit`: clearControls, break all blocks (look at center, performInteraction synchronously), verify toPlace.length <= 1, if place exists: look at center, set jump=true, performInteraction(place).
- `onTick`:
  - If y < entryY → CancelError.
  - If !onGround or inWater → `_applyVerticalAscentControls`. Else → `_applyGroundCentering`.
  - Set jump = (y < exitY).
  - If inWater → return `tick>0 && y >= exitY ? COMPLETE : CONTINUE`.
  - Return `tick>0 && onGround && y >= exitY ? COMPLETE : CONTINUE`.

### 4.11 — `ParkourForwardExecutor` + `ParkourDiagonalExecutor`

**Source class:** `ParkourForwardExecutor extends MovementExecutor` (largest executor)

**Private state fields:**
```java
private ParkourJumpHelper jumpHelper;   // from P3
private boolean executing;              // in-flight jump execution
private float lockedYaw;                // yaw lock during jump
private boolean backingUp;
private boolean backupSettling;
private boolean backupAttempted;
private Vec3d backupTarget;
private Vec3d pendingLookTarget;        // for _queueLookAtSync
// Look state converted: _queueLookAtSync async loop becomes:
//   set pendingLookTarget, return; onAlign/onTick calls tickLookQueue()
//   which does one instant look per tick towards pendingLookTarget
```

**Port notes:**
- `_queueLookAtSync` was an async `while(pendingTarget != null){ await lookAt(target); }` loop. In Java: each tick, if `pendingLookTarget != null`, set `botProxy.look(computed yaw/pitch)` and clear. One look per tick — the "while" loop is the tick loop.
- `_applySmartControls` — port verbatim.
- `_getJumpState` — port verbatim (calls `ParkourJumpHelper` methods from P3).
- `align` (was a `while(true)` loop) → `onAlign` returns `TickResult.CONTINUE` until aligned, `COMPLETE` when done.
  - The while(true) in the TS is one iteration per tick. Each case returns `true` (aligned → COMPLETE) or `false` (CONTINUE) or throws (CancelError).
  - The `backingUp` state machine: `_advanceBackup` returns a String → Java enum `BackupState { BACKING, RECHECK, JUMP, FAILED }`. RECHECK → loop again same tick.
  - `canDirectJump` + yaw aligned → `_startJumpExecution`, return COMPLETE.
  - `canJumpFromEdge` → approach (keep yaw lock), return CONTINUE.
  - `fallOffEdge` → execute, return COMPLETE.
  - Backup logic → return CONTINUE.
- `performPerTick` → `onTick`:
  - If `executing` → lock yaw, smartControls, return `isComplete ? COMPLETE : CONTINUE`.
  - If `canDirectJump` or `fallOffEdge` → if yaw aligned, start jump execution, return CONTINUE.
  - If `canJumpFromEdge` → approach, return CONTINUE.
  - If !onGround → CancelError.
  - If backupAttempted → CancelError.
  - Start backup logic → return CONTINUE.
  - If no option → CancelError.

**`ParkourDiagonalExecutor extends ParkourForwardExecutor`:**
- Only override: `APPROACH_YAW_EPS = 0.12` (tighter ~6.9 deg).
- Override `_isYawAlignedForApproach` to use `ParkourDiagonalExecutor.APPROACH_YAW_EPS`.

**Test (J) for 4.5–4.11:**
- For each executor: construct with mock BotProxy + World; call `onInit` with a test Move; verify no NPE.
- `IdleMovementExecutor.onTick` returns `COMPLETE` immediately.
- `StraightDownExecutor.onAlign` COMPLETE condition with mocked position/velocity.
- `StraightUpExecutor` centering computation with known positions.
- **Test (IG):** `/dinopath goto 0 4 0` in flat world — verify forward movement. Place a 1-block wall at `0 4 1` — bot jumps it. Drop from 2 high — bot descends. Tower up 3 blocks. 2-block gap parkour.

---

## Task 4.12 — `PathingUtil`

**Source:** `src/PathingUtil.ts`  
**File:** `PathingUtil.java` (root `com.dino`)

**Port notes:**
- TS `Item[] inventory.items()` → iterate `EntityPlayerSP.inventory.mainInventory[]` + `offHandInventory[0]`.
- TS `block.digTime(type, creative, false, false, enchants, effects)` → 1.8.9: `block.getPlayerRelativeBlockHardness(player, world, pos)` or custom dig-time calculation using tool efficiency.
- The source's `bestHarvestingTool` filters items by name containing pickaxe/axe/shovel/hoe/shears. In Java: check `Item.getItemById(...)` instanceof `ItemPickaxe`/`ItemAxe`/`ItemSpade`/`ItemHoe`/`ItemShears`.
- Memoization via `Map<Integer, Item>` (by block type ID).
- `digCost` → use cached dig time (ms), or compute.

**Steps:**
1. Port class with `refresh()`, `bestHarvestingTool(Block block)`, `digCost(Block block)`.
2. `refresh()` scans player inventory for tool items.
3. Use Minecraft 1.8.9 `Block.getPlayerRelativeBlockHardness` for dig-time (if entity-player context available), else approximate with tool efficiency.
4. Memoization maps: `Map<Integer, ItemStack> bestToolCache`, `Map<Integer, Double> digSpeedCache`.
5. **Test (J):** create `PathingUtil` with a mock inventory containing a diamond pickaxe; `bestHarvestingTool(Blocks.stone)` returns pickaxe; `digCost(Blocks.stone) > 0`.

---

## Task 4.13 — `ContinuousPathProducer`

**Source:** `src/mineflayer-specific/pathProducers/continuousPathProducer.ts`  
**File:** `producers/ContinuousPathProducer.java`

**Port notes:**
- TS class fields: `start, goal, settings, bot, world, movements, astarContext, _currentPath`.
- `advance()`: lazily creates `AStar` (with `MovementHandler.create(...)`), calls `astarContext.compute()`, stores `_currentPath = result.path`, returns `AdvanceRes`.
- No intervals/gc — the TS `global.gc` is a Node-ism, **deleted**.
- The `compute()` is called each time the producer is polled (each tick). It runs one full A* iteration (the internal loop is already time-sliced in AStar's own tick-driven compute in the Java port). Actually, the TS `astarContext.compute()` runs the complete A* to completion or timeout. In Java P0, `AStar.compute()` is synchronous. For the producer pattern, the tick interaction is: `ThePathfinder.onClientTick()` calls `producer.advance()` each tick. The `AStar` needs to be ported to support `advance()` (time-sliced: one `while(openSet not empty && time < budget)` loop per call). But for ContinuousPathProducer the TS calls `compute()` once and it runs to completion — it's the *caller* (ThePathfinder `getPathFromTo` generator) that yields and checks status. So in Java: `advance()` runs one iteration (which may internally consume multiple A* steps), returns result; caller checks status.

Actually, looking closer at the TS `ContinuousPathProducer.advance()`:
```typescript
advance(): AdvanceRes {
  if (this.astarContext == null) {
    // create AStar
  }
  const result = this.astarContext.compute()
  this._currentPath = result.path
  return { result, astarContext: this.astarContext }
}
```
This runs A* to completion in one call. In the generator `getPathFromTo` it's called in a loop, yielding results. Since it returns immediately (synchronous aside from `global.gc`), in Java it's also a synchronous call.

So the adaptation: `AStar.compute()` runs to completion/computation-budget-exhaustion. The `AdvanceRes` carries the resulting `Path`. ThePathfinder's tick handler calls `advance()` and checks `result.status` — if `success` or `noPath`, done; if `partial`, continue next tick.

**Steps:**
1. Implement `ContinuousPathProducer implements PathProducer`.
2. Fields: `start`, `goal`, `settings`, `BotProxy`, `World`, `ExecutorMap`, `AStar astarContext`, `List<Move> currentPath`.
3. `advance()`: if `astarContext == null`, create `MovementHandler` with `loadGoal(goal)`, create `AStar(start, handler, goal, -1, 40, -1, 0)`. Call `astarContext.compute()`. Store `currentPath`. Return `AdvanceRes`.
4. No GC/expose-gc code (deleted).
5. **Test (J):** Create with synthetic MovementHandler that returns a fixed path; call `advance()` and verify `AdvanceRes` contains expected path. Verify A* context creation.

---

## Task 4.14 — `PartialPathProducer`

**Source:** `src/mineflayer-specific/pathProducers/partialPathProducer.ts`  
**File:** `producers/PartialPathProducer.java`

**Port notes:**
- TS logic: maintains `latestMove`, `latestMoves[]`, `lastPath[]`, `lastAstarContext`.
- `advance()`: each call runs A*. If `path.length > maxPathLength` or `status === 'success'`, slice path, accumulate into `lastPath`, set `latestMove` to slice point, create a new A* context seeded from `latestMove`.
- `maxPathLength = min(settings.partialPathLength, goal.distHeuristic(start))`.
- The TS creates a fresh A* each segment (via `generateAstarContext` or reuses if context still valid).
- `handleAstarContext`: if `foundPathLen <= maxPathLen`, reuse context (means A* still exploring within budget), else create new one with new start.
- Metrics logging (time, node count, etc.) — port as `log()` calls (Forge `FMLLog` or `LogManager.getLogger()`).

**Key method `getSliceLen(orgLen)`:**
```java
private int getSliceLen(int orgLen) {
  return Math.min(orgLen - 1, (int)(orgLen * 0.9));
}
```

**Merge function `mergePathspath`:** concatenates `path2` onto `path1` at the point where they diverge (exitPos distance > 0.5). Used when newest A* result is appended to accumulated path.

**Steps:**
1. Implement `PartialPathProducer implements PathProducer`.
2. Fields: all from TS + `lastAstarContext`.
3. `maxPathLength()` derived method.
4. `generateAstarContext()` creates new `MovementHandler` + `AStar`.
5. `handleAstarContext(int foundPathLen)` returns existing context if path still fits, else `generateAstarContext`.
6. `advance()`:
   - If `lastAstarContext == null`, generate.
   - Run `lastAstarContext.compute()`.
   - Apply slicing/accumulation logic per TS.
   - Store accumulated path in `lastPath`.
   - Return `AdvanceRes` with sliced `Path` and `astarContext`.
7. **Test (J):** Create with a mock A* that returns successive partial results. Verify `advance()` accumulates path segments. Verify `maxPathLength` computation. Verify `getSliceLen(10) == 9`.

---

## Task 4.15 — `MovementOptimizer` + `Optimizer`

**Source:** `src/mineflayer-specific/post/optimizer.ts`  
**Files:** `post/MovementOptimizer.java`, `post/Optimizer.java`

**`MovementOptimizer` (abstract):**
```java
public abstract class MovementOptimizer {
  public BotProxy bot;
  public World world;
  public BaseSimulator sim;
  public boolean mergeInteracts = true;

  public abstract int identEndOpt(int currentIndex, List<Move> path);

  protected MovementProvider getMergedMoveType(int startIndex, int endIndex, List<Move> path) {
    return path.get(startIndex).moveType;
  }

  protected Move createMergedMove(int startIndex, int endIndex, List<Move> path) {
    // accumulate toBreak/toPlace from start..end
    // create new Move with startMove.x/y/z, accumulated breaks/places,
    // cost sum, mergedMoveType, startMove.entryPos/entryVel, endMove.exitPos/exitVel
  }

  public Move mergeMoves(int startIndex, int endIndex, List<Move> path) {
    return createMergedMove(startIndex, endIndex, path);
  }
}
```

**`Optimizer`:**
```java
public class Optimizer {
  private OptimizationMap optMap;
  private List<Move> pathCopy;
  private int currentIndex;

  public void loadPath(List<Move> path);
  public boolean sanitize();
  public List<Move> compute();  // iterates path, delegates to optMap optimizers
  public List<Move> makeResult();
}
```

Steps mirror the TS: iterate `pathCopy`, for each move look up `optMap.get(move.moveType.getClass())`, call `identEndOpt`, if `newEnd > currentIndex`, create merged move via `opt.optimizer.mergeMoves(...)`, set `optimizedExecutor`, splice path array, continue.

**Test (J):** Create a `List<Move>` of 5 Forward moves on same Y. Create a `LandStraightAheadOpt` that merges all 5. Run Optimizer.compute; verify result has 1 Move with summed cost. Verify splice behavior.

---

## Task 4.16 — `LandStraightAheadOpt` / `DropDownOpt` / `ForwardJumpUpOpt` + `OptimizationRegistry`

**Source:** `src/mineflayer-specific/post/optimizers.ts`, `registry.ts`  
**Files:** `post/LandStraightAheadOpt.java`, `DropDownOpt.java`, `ForwardJumpUpOpt.java`, `post/OptimizationRegistry.java`

**`LandStraightAheadOpt`:**
- Port `identEndOpt`: walk forward while Y stays level, check AABB collision between entry/exit, raycast checks (block check + air check with 4 corner probes), `lineCrossesHardExclusion` check.
- Port `lineCrossesHardExclusion` utility: Amanatides & Woo voxel traversal, sum exclusion areas.
- Port raycasts: `BotProxy.world().raycast()` → use the World interface's `raycast` method (or `BotProxy.raycast`).
- The TS `verts` and `verts1` arrays are literal — port with hardcoded offset vectors.
- **Test (J):** create path of 3 level Forward moves; verify `identEndOpt` returns index 2 (last). Create path with a Y-change at index 2; verify returns index 1.

**`DropDownOpt`:**
- Port `identEndOpt`: walk forward while `exitPos.y <= lastMove.exitPos.y`, no places/breaks, AABB collision check, xz-distance increasing (no loop), physics simulation (check player BB collision with ground blocks, `stateLookAt`, forward+sprint controls). Port simulation: use `this.sim.simulateUntil(...)`.
- `mergeInteracts = false`.
- **Test (J):** create path of 3 ForwardDropDown moves descending; verify merger works.

**`ForwardJumpUpOpt`:**
- Port `identEndOpt`: walk while entry.y != exit.y, no places/breaks, Y flat after jump, furtherest within 2 blocks distance, exit Y not higher than first.
- **Test (J):** path with ForwardJump moves peaking at same Y; verify merge.

**`OptimizationRegistry`:**
- Port verbatim from `registry.ts`:
  - `OptimizationMap = Map<Class<? extends MovementProvider>, List<RegisteredOptimizer>>`
  - `RegisteredOptimizer` record: `MovementOptimizer optimizer, MovementExecutor optimizedExecutor, int priority, int order`
  - `setOptimizer(provider, optimizer, executor?, priority)` — replace entry list.
  - `addOptimizer(...)` — append to list.
  - `snapshot()` — sort by priority desc then order asc, return copy.
  - `BuildableMoveOptimizer` — `interface` with constructor `BotProxy, World, MovementOptions`.

**Test (J):** Register 2 optimizers for same provider with different priorities; snapshot returns higher priority first.

---

## Task 4.17 — `Replacer` / `ReplacementHandler` / `Performer` (unwired full-port)

**Source:** `src/mineflayer-specific/post/replacement.ts`, `replacements.ts`, `performer.ts`  
**Files:** `post/Replacer.java`, `post/MovementReplacement.java` (was `MovementReplacement` interface), `post/ReplacementHandler.java`, `Replacer.java` at root level (was `interface Performer`)

**These are ported for full-port completeness but NOT wired into the default pipeline.** They compile and are present. Mark as `@Deprecated` or leave unregistered.

**`MovementReplacement` interface:**
```java
public interface MovementReplacement extends Algorithm<Move> {
  boolean canReplace(Move move);
  void initialize(Move move);
  Path<Move, MovementHandler, MovementReplacement> compute();
}
```

**`Replacer`:**
- Mirrors `Optimizer` structure: `ReplacementMap repMap`, `loadPath`, `sanitize`, `compute()`.
- `compute()`: for each move, check `repMap.get(move.moveType.getClass())`, if `canReplace(move)`, `initialize(move)`, `opt.compute()`, store result.
- Returns `Result` with `referencePath`, `replacements Map<Integer, Path>`, `context`.

**`ReplacementHandler implements MovementProvider<Move>`:**
- Holds `orgMove`, `replacement` provider.
- `getNeighbors` — throws `UnsupportedOperationException` (unimplemented in TS).

**`Performer` interface (root `com.dino`):**
```java
public interface Performer {
  String status();           // "idle" | "performing"
  void cancel();
  void performAll(Goal goal, Path<Move, MovementHandler, Algorithm<Move>> path);
  void performMove(Goal goal, Move move);
}
```

**Steps:**
1. Copy `Replacer` from TS — adapt to Java generics on `ReplacementMap`.
2. Copy `MovementReplacement` interface.
3. Copy `ReplacementHandler` — stub `getNeighbors`.
4. Copy `Performer` interface.
5. **Test (J):** verify interfaces compile. Verify `Replacer` can be constructed and `sanitize()` returns false before `loadPath()`.

---

## Task 4.18 — `PathExecutor` RunnerStage machine

**Source:** `src/pathExecutor.ts`  
**File:** `PathExecutor.java`

**THE central conversion.** The TS `PathExecutor.perform()` was an async method with a `physicsTickBegin` listener, `waitForPromiseSync` (Atomics.wait + _tickCallback), `RunnerStage` state machine, recovery, and `findNextCurrentIdx`. In Java: all async/EventEmitter patterns become synchronous tick-driven methods called from `ThePathfinder.onClientTick()`.

**RunnerStage enum:**
```java
public enum RunnerStage {
  IDLE,       // completed a move; try prepareNextMove
  ALIGN,      // calling executor.onAlign()
  INIT,       // calling executor.onInit()
  PERFORM,    // calling executor.onTick()
  OPTIMIZE    // optimizer.compute() running (takes multiple ticks)
}
```

**State fields:**
```java
private int currentExecutionId;
private int currentIndex;
private List<Move> currentPath;
private Move currentMove;
private MovementExecutor currentExecutor;
private String resetReason;
private Goal currentGoal;

// Internal runner state
private RunnerStage runnerStage = RunnerStage.IDLE;
private boolean settled;
private int tickCount;
private OptSequenceState optState; // holds intermediate optimizer state
```

**Key method `tick()` (called from ThePathfinder.onClientTick()):**
```java
public void tick() {
  if (settled || currentPath == null) return;

  try {
    switch (runnerStage) {
      case IDLE:
        AdvanceResult advance = prepareNextMove();
        if (advance.done) { settled = true; return; }
        if (!advance.hasWork) return; // waiting for optimizer
        break;

      case OPTIMIZE:
        optState.tick(); // run one chunk of optimizer.compute()
        if (optState.done) runnerStage = RunnerStage.IDLE;
        return;

      case ALIGN:
        TickResult alignResult = currentExecutor.onAlign(currentMove, tickCount, currentGoal);
        tickCount++;
        if (alignResult == TickResult.CONTINUE) return;
        if (alignResult.isError()) { handleError(alignResult); return; }
        // aligned: transition to INIT
        runnerStage = RunnerStage.INIT;
        tickCount = 0;
        currentExecutor.onInit(currentMove, currentIndex, currentPath);
        runnerStage = RunnerStage.PERFORM;
        tickCount = 0;
        break;

      case INIT:
        return; // waiting for pendingInteraction to settle (if any)
        // Actually INIT is just onInit() which we call synchronously above,
        // then immediately transition to PERFORM.
        // The TS had pendingInit as an async gap; in Java it's sync.
        // So we never actually enter INIT as a multi-tick stage.

      case PERFORM:
        TickResult perfResult = currentExecutor.onTick(currentMove, tickCount, currentIndex, currentPath);
        tickCount++;
        if (perfResult == TickResult.CONTINUE) return;
        if (perfResult.isError()) { handleError(perfResult); return; }
        // move complete
        currentIndex = findNextCurrentIdx(currentMove, currentPath, currentIndex);
        runnerStage = RunnerStage.IDLE;
        currentMove = null;
        currentExecutor = null;
        tickCount = 0;
        break;
    }
  } catch (CancelError e) { handleCancel(e); }
    catch (AbortError e) { handleAbort(e); }
    catch (ResetError e) { handleReset(e); }
    catch (Exception e) { handleFatalError(e); }
}
```

**`prepareNextMove()`:**
```java
private AdvanceResult prepareNextMove() {
  while (currentIndex < currentPath.size()) {
    // Check optimizer: if optState has a pending result, use it.
    // Look up executor for move type from ExecutorMap.
    // If executor.isAlreadyCompleted(), advance index, continue.
    // Else set currentMove, currentExecutor, tickCount=0, runnerStage=ALIGN.
  }
  // If we reach here, all moves done — or — optimizer hasn't finished
  return AdvanceResult.done() or AdvanceResult.waiting();
}
```

**Recovery (ported from TS):**
```java
public void recovery(Move move, Path path, Goal goal, int entry) {
  // Wait until onGround or inWater (each tick check)
  // Cleanup bot
  // Find move in path
  // Compute new path to nearest viable move or goal
  // Recurse into tick-driven perform
}
```

**Exception handling:**
```java
// CancelError → executorReset, reschedule recovery pathfinding
// AbortError → executorReset, finish
// ResetError → executorReset, finish (handled at ThePathfinder level)
```

No `waitForPromiseSync` — deleted entirely (the `Atomics.wait` + `_tickCallback` pattern). The flow is already synchronous; each `tick()` call advances one step.

**Steps:**
1. Create `RunnerStage` enum, `TickResult` enum.
2. Create `PathExecutor` class with state fields.
3. Implement `tick()` with the switch.
4. Implement `prepareNextMove()`, `findNextCurrentIdx()`, recovery.
5. Exception handlers map to TickResult error codes.
6. **Test (J):** Create a `PathExecutor` with a scripted executor that returns `COMPLETE` on first `onTick`. Feed a 3-move path. Call `tick()` 10 times; verify all 3 moves completed and `settled=true`.
7. **Test (J):** Scripted executor throws `CancelError` on second move. Verify `tick()` transitions to recovery state.
8. **Test (IG):** bot walks a 10-block path to GoalBlock; verify path completion fires.

---

## Task 4.19 — `ThePathfinder` API + tick compute + event resets

**Source:** `src/ThePathfinder.ts`  
**File:** `ThePathfinder.java`

**Port strategy:**
The TS `ThePathfinder` is event-driven: it has an `async*` generator `getPathFromTo` that yields path segments, and `goto` manages the lifecycle with `for await`. In Java:
- `goto_(Goal goal)` — stores goal, triggers compute, starts execution.
- `onClientTick()` — single entry point called from Forge event: handles producer advance + executor tick.
- Time-sliced compute: each tick, if no current executor running, call `producer.advance()`. When producer returns `success`, feed path to `PathExecutor`.
- Event resets: block-update/chunk-load listeners are registered as Forge `@SubscribeEvent` handlers that call `reset(String)`.

**Core fields:**
```java
public class ThePathfinder {
  private BotProxy bot;
  private World world;
  private ExecutorMap movements;
  private MovementOptions defaultMoveSettings;
  private PathfinderOptions pathfinderSettings;
  private OptimizationRegistry optimizerRegistry;

  private PathProducer currentProducer;
  private PathExecutor executionRunner;
  private Goal currentGoal;
  private boolean abortCalculation;
  private String resetReason;
  private boolean isPathing;
  private boolean computeNeeded;        // true when a new goto_ sets a goal and compute should start
}
```

**`goto_(Goal goal)`:**
```java
public void goto_(Goal goal) {
  if (goal == null) { cancel(); return; }
  // Cancel any current goal
  cancel();
  // Set new goal
  this.currentGoal = goal;
  this.resetReason = null;
  this.abortCalculation = false;
  // Create path producer
  Move startMove = Move.startMove(/* IdleMovement, current position/velocity */);
  if (pathfinderSettings.partialPathProducer) {
    currentProducer = new PartialPathProducer(startMove, goal, ...);
  } else {
    currentProducer = new ContinuousPathProducer(startMove, goal, ...);
  }
  this.computeNeeded = true;
  this.isPathing = true;
}
```

**`onClientTick()`:**
```java
public void onClientTick() {
  if (!isPathing || settled) return;

  // Phase 1: Path computation
  if (computeNeeded && currentProducer != null) {
    AdvanceRes res = currentProducer.advance();
    if (res.result.status == PathStatus.SUCCESS ||
        res.result.status == PathStatus.PARTIAL_SUCCESS) {
      // Got a path, start execution
      executionRunner.perform(res.result.path, currentGoal);
      computeNeeded = false;
    } else if (res.result.status == PathStatus.NO_PATH ||
               res.result.status == PathStatus.TIMEOUT) {
      // No path found
      isPathing = false;
      // Emit event
    }
    // PARTIAL status: continue next tick
  }

  // Phase 2: Execution
  if (!computeNeeded) {
    executionRunner.tick();
    // After tick, if executionRunner is settled, check resetReason
    if (executionRunner.isSettled()) {
      if (resetReason != null) {
        // Trigger recompute via goto_(currentGoal) or handle reset
        handleReset();
      } else {
        // Path completed
        cleanupBot();
        isPathing = false;
      }
    }
  }
}
```

**Block-update / chunk-load resets:**
- Register `@SubscribeEvent` on `WorldEvent.Load` (chunk load) and mixin on `World.setBlockState` (block update).
- In the handler: check `isPositionNearPath(pos)` and `updateMatchesWanted(settledBlock)` (ports from TS).
- If criteria met: `reset("blockUpdate")` or `reset("chunkLoad")`.

**`cancel()` / `interrupt(...)` / `reset(String)`:**
```java
public void cancel() {
  if (currentExecutor != null) {
    currentExecutor.abort(currentMove);
  }
  abortCalculation = true;
  isPathing = false;
  computeNeeded = false;
  cleanupBot();
}

public void interrupt(int timeout, boolean cancelCalc, String reason) {
  abortCalculation = cancelCalc;
  if (currentExecutor != null) {
    executionRunner.setResetReason(reason);
    currentExecutor.abort(currentMove);
  }
}

public void reset(String reason) {
  interrupt(defaultMoveSettings.movementTimeoutMs, true, reason);
}
```

**`setExecutor/addOptimizer/dropMovement`** — port verbatim from TS.

**`cleanupBot()`:** clear controls, reset all executors, emit events.

**`isPositionNearPath(Vec3d, List<Move>)`:** port from TS — closest-point-on-line-segment check.

**`updateMatchesWanted(Block, List<Move>)`:** check if a block update at a position matches what the path expects (a break target turning empty, or a place target turning solid).

**Steps:**
1. Create `ThePathfinder` class with all fields.
2. Implement `goto_`, `cancel`, `interrupt`, `reset`.
3. Implement `onClientTick()` with the two-phase (compute → execute) loop.
4. Implement `cleanupBot()`, `cleanupClient()`, `cleanupAll()`.
5. Register Forge `ClientTickEvent` handler that delegates to `onClientTick()`.
6. Register chunk-load/block-update event handlers (Mixin if needed) that call `reset`.
7. Port `setExecutor`, `addOptimizer`, `setOptions`, `dropMovement`.
8. Port `isPositionNearPath`, `updateMatchesWanted`.
9. Port `registerAll` for `GoalDynamic` (the `_eventKeys`/`_validKeys` listener management) — adapted: instead of `bot.on(key, listener)`, register Forge event listeners per goal.
10. **Test (IG):** set `GoalBlock(0, 4, 10)` via `/dinopath goto 0 4 10`; verify bot walks to target. Place a block mid-path; verify recompute triggers and bot routes around it.

---

## Task 4.20 — `/dinopath` command harness + in-game DoD

**Source:** (new — adapted from example `main()` logic in bridge.ts/ladder.ts/neo.ts)  
**Files:** `command/PathCommand.java`, `DinoPathMod.java` (enhanced with command registration)

**`/dinopath` command:**
- `client` side (or `server` side that executes on client via `IChatListener`):
  - `/dinopath goto <x> <y> <z>` — call `ThePathfinder.goto_(new GoalBlock(x, y, z))`.
  - `/dinopath cancel` — call `ThePathfinder.cancel()`.
  - `/dinopath status` — print current path position/index/status to chat.
  - `/dinopath reset` — call `ThePathfinder.reset("command")`.
  - `/dinopath debug` — toggle debug logging for executor ticks.

**Command registration (Forge):**
- `@SubscribeEvent public void onCommandRegister(RegisterCommandsEvent e)`
- Or simpler: implement `ClientCommandHandler` and register in `FMLInitializationEvent`.

**DoD verification steps (in-game):**
1. **Walk:** flat world, `/dinopath goto 10 4 10`. Observe bot walks in straight line, arrives at goal. Verify chat shows completion.
2. **Jump 1-block:** `/dinopath goto 0 4 5` with a 1-block slab at `0 4 3`. Bot jumps over it.
3. **Drop:** `/dinopath goto 0 3 10` from height 4. Bot drops down.
4. **Tower up (StraightUp):** `/dinopath goto 0 7 0` from height 4. Bot places blocks under itself and jumps up.
5. **Parkour gap:** 2-block gap at same Y. `/dinopath goto ...` on far side. Bot sprint-jumps across.
6. **Cancel:** During path, `/dinopath cancel`. Bot stops moving.
7. **Interrupt/Reset:** During path, `/dinopath goto 20 4 20`. Bot recalculates to new goal.
8. **Mid-path recompute:** Place a block directly in the bot's path while it's walking. Bot detects block-change event, recomputes path, routes around.

**Gradle test command:**
```shell
cd /c/Users/JasonZ/DinoPath && ./gradlew test --tests "com.dino.PathExecutorTest"
```
(JUnit only; in-game verification is manual via MC launch.)

---

## Exception -- Transition Mapping Summary

| Exception thrown | Source executor method | RunnerStage transition | PathExecutor behavior |
|---|---|---|---|
| `CancelError` | `onAlign`, `onTick` | Stage stays; error caught in `tick()` | Reset executor; `findNextCurrentIdx`; if `"superseded"` → finish; else schedule recovery pathfinding on next tick |
| `AbortError` | `onAlign`, `onTick`, `onInit` | Stage stays; error caught in `tick()` | Reset executor; clear resetReason; set `settled=true`; await next `goto_` |
| `ResetError` | `onAlign`, `onTick`, `onInit` | Stage stays; error caught | Reset executor; set `settled=true`; allow `ThePathfinder.reset()` to drive recompute |
| `ManualResetError` | `onAlign`, `onTick`, `onInit` | Same as ResetError | Same as ResetError |
| `TickAdvanceError` | (diagnostic only; thrown if tick counter desync detected in interaction handshake) | Fatal | Log error, abort path, return to IDLE |

---

## Async -- Tick conversion reference (per spec §5.3)

| Source pattern | Location | Java equivalent |
|---|---|---|
| `bot.on('physicsTick', cb)` loop | movementExecutor.perform() | **Deleted.** `PathExecutor.tick()` replaces the listener |
| `async perform() { while(!done) tick }` | movementExecutor.perform() | `onTick()` returns `TickResult`; `PathExecutor.tick()` loops over the stage switch |
| `await bot.waitForTicks(n)` | movementExecutors.ts, pathExecutor.ts | `int tickCount` field; `if (tickCount >= n) { ... }` |
| `Promise.race([tickListener, setTimeout])` | movementExecutor.holdUntilAborted | **Deleted.** `abort()` is called once; tick handshake is `pendingInteraction` state |
| `void performInteraction({noAwait:true})` | ForwardDropDown, ForwardJump, Parkour | `pendingInteraction` field; resolved each tick in `tickGradualInteraction()` |
| `async* getPathFromTo` generator | ThePathfinder.ts | `producer.advance()` called from `onClientTick()`; result status drives state |
| `waitForPromiseSync` (Atomics.wait) | pathExecutor.ts | **Deleted entirely** |
| `while(true) { if(condition) return; ... }` align loops | ParkourForwardExecutor.align | `onAlign` returns `CONTINUE` each tick until condition met |

---

## KeyBinding toggle helper (verification for spec §5.4)

```java
// VERBATIM — copy into BotProxy.java write-surface section:
private static final KeyBinding[] CONTROLS = {
  Minecraft.getMinecraft().gameSettings.keyBindForward,
  Minecraft.getMinecraft().gameSettings.keyBindBack,
  Minecraft.getMinecraft().gameSettings.keyBindLeft,
  Minecraft.getMinecraft().gameSettings.keyBindRight,
  Minecraft.getMinecraft().gameSettings.keyBindJump,
  Minecraft.getMinecraft().gameSettings.keyBindSneak,
  Minecraft.getMinecraft().gameSettings.keyBindSprint
};

public void setControl(String k, boolean v) {
  int idx;
  switch (k) {
    case "forward": idx = 0; break;
    case "back":    idx = 1; break;
    case "left":    idx = 2; break;
    case "right":   idx = 3; break;
    case "jump":    idx = 4; break;
    case "sneak":   idx = 5; break;
    case "sprint":  idx = 6; break;
    default: return;
  }
  KeyBinding.setKeyBindState(CONTROLS[idx].getKeyCode(), v);

  // Vanilla side-effects:
  EntityPlayerSP p = Minecraft.getMinecraft().thePlayer;
  if ("sneak".equals(k))  p.setSneaking(v);
  if ("sprint".equals(k)) p.setSprinting(v);
}

public void clearControls() {
  for (KeyBinding kb : CONTROLS) {
    KeyBinding.setKeyBindState(kb.getKeyCode(), false);
  }
  EntityPlayerSP p = Minecraft.getMinecraft().thePlayer;
  if (p != null) { p.setSneaking(false); p.setSprinting(false); }
}
```

---

## DoD checklist

- [ ] All 20 tasks compile and pass JUnit tests.
- [ ] In-game: bot walks forward 10 blocks to `GoalBlock` — observed in MC window.
- [ ] In-game: bot jumps a 1-block wall and lands on the other side.
- [ ] In-game: bot drops down from height 4 to height 3.
- [ ] In-game: bot towers up (StraightUp) 3 blocks.
- [ ] In-game: bot parkours a 2-block gap.
- [ ] In-game: `/dinopath cancel` stops bot mid-path.
- [ ] In-game: `/dinopath goto <new>` during current path interrupts and recalculates.
- [ ] In-game: placing a block on the bot's current path triggers recompute (bot stops, new path computed).
- [ ] No `async`/`EventEmitter`/`Atomics.wait`/`_tickCallback` anywhere in the P4 Java code.
- [ ] All 5 exception classes present and match source hierarchy.
- [ ] `PathExecutor` uses only `RunnerStage` switch in `tick()`, no async gaps.
- [ ] `ThePathfinder.onClientTick()` is the single tick entry point, called from `@SubscribeEvent onClientTick(ClientTickEvent)`.
