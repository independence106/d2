# World-Remove: Brain as Path-Generation Service — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Strip the loopback server + spawned mineflayer bot; the brain becomes a headless mcpf path-generation service and the Java mod executes the returned moves with its own executor layer.

**Architecture:** Node feeds streamed block data into a prismarine-world and a minimal generation-only bot object, runs vanilla mcpf `getPathFromToRaw`, and returns ONLY the move list. Java translates the moves to `com.dino.Move`s and runs its existing `executionRunner` against real client state — no sim, no replay, no controls over the wire.

**Tech Stack:** Node: `@nxg-org/mineflayer-pathfinder` (`mcpf-src`), `@nxg-org/mineflayer-util-plugin`, prismarine-world/chunk/block, vec3, minecraft-data — all via `NODE_PATH=../../../mcpf-src/node_modules`. Java: Forge 1.8.9, the existing `com.dino` executor layer.

## Global Constraints

- Version is `'1.8.9'` everywhere. Node deps resolve via `NODE_PATH=../../../mcpf-src/node_modules`; the pathfinder via the `@nxg-org/mineflayer-pathfinder` `file:` dependency.
- **Generation only.** The brain never simulates walking, never emits `controls`. Wire: Java→brain `state`/`block`/`blocks`/`goto`/`stop`; brain→Java `path {moves:[{type,entry,exit,cost}], status, calcTime}` and `status {msg}`.
- **Java is the executor.** Move list → `ThePathfinder.performExternal(List<Move>, Goal)` → existing `executionRunner`/`onClientTick` on real state.
- **Continuous chunk streaming stays untouched** (`WorldSnapshot.streamNewChunks` + the per-second stream in `DinoPathMod`). It fixed the world-truncation hang.
- **Move type names are 1:1** mcpf ↔ port: `Forward`, `Diagonal`, `ForwardJump`, `ForwardDropDown`, `StraightDown`, `StraightUp`, `ParkourForward`, `ParkourDiagonal`, `IdleMovement`. Unmapped type → log loudly + treat as no-path.
- **Failure policy:** brain "No path" → chat + stop; Java executor throw / settle-without-arrival → one auto re-goto from current pose; >5 rapid failures in 10 s → stop with a loud chat line.

## File Structure

Node (`tools/path-server/`):
- **Restore** `lib/brain-world.js` — prismarine-world + `Block.fromStateId` decode (verbatim from git `c18856c^`).
- **Restore** `lib/gen-bot.js` — generation-only bot object (from git `c18856c^:lib/brain-bot.js`, renamed).
- **Rewrite** `lib/session.js` — feed world/state, run `getPathFromToRaw` on goto, emit `path`/`status` only.
- **Delete** `lib/loopback-server.js`, `test/loopback-server.test.js`.
- **Rewrite** `test/session.test.js` — generation-service tests.
- `path-server.js`, `lib/conversions.js` — unchanged.

Java (`src/main/java/com/dino/`):
- **Create** `bridge/BrainMoves.java` — `path` JSON → `List<Move>`; type-name → provider-instance map built from the pathfinder's ExecutorMap keys.
- **Modify** `ThePathfinder.java` — add `performExternal(List<Move>, Goal)`.
- **Modify** `DinoPathMod.java` — brain mode: translate `path` → `performExternal`, drive execution via `onClientTick`; delete controls replay.
- **Modify** `bridge/PathBridge.java` — delete the FIFO `controlsQueue`; inbound is `path`/`status` only.
- **Modify** `render/PathRenderer.java`, `render/BrainPath.java` — drop the white sim-trajectory line; magenta real trail is the execution path; `moveIndex` from the local executor.

---

### Task 1: Node — restore world + generation bot

**Files:**
- Create: `tools/path-server/lib/brain-world.js`, `tools/path-server/lib/gen-bot.js`
- Test: `tools/path-server/test/gen-bot.test.js`

**Interfaces:**
- Produces: `createBrainWorld(version) → { world, setBlockStateId(x,y,z,stateId), applyBatch(data), getBlock(x,y,z) }`.
- Produces: `createGenBot({ version, world }) → bot` — EventEmitter with `entity{position,velocity,yaw,pitch,onGround,isInWater,...}`, `world`, `blockAt(vec3)`, `waitForTicks(n)` (resolves after n `physicsTick` emits), `loadPlugin`/`hasPlugin`, `inventory.slots`, `registry`.

- [ ] **Step 1: Write the failing test**

```js
// tools/path-server/test/gen-bot.test.js
const test = require('node:test')
const assert = require('node:assert')
const { Vec3 } = require('vec3')
const createBrainWorld = require('../lib/brain-world')
const createGenBot = require('../lib/gen-bot')

test('gen-bot reads fed blocks and ticks waitForTicks', async () => {
  const world = createBrainWorld('1.8.9')
  world.applyBatch([[5, 63, 5, 1 << 4]]) // stone
  const bot = createGenBot({ version: '1.8.9', world: world.world })

  const b = bot.blockAt(new Vec3(5, 63, 5))
  assert.strictEqual(b && b.name, 'stone', 'gen-bot.blockAt should read fed stone')

  let ticked = false
  const p = bot.waitForTicks(2).then(() => { ticked = true })
  bot.emit('physicsTick'); bot.emit('physicsTick')
  await p
  assert.strictEqual(ticked, true, 'waitForTicks resolves after N physicsTick emits')
})
```

- [ ] **Step 2: Run test — expect fail (modules missing)**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/gen-bot.test.js`
Expected: FAIL — `Cannot find module '../lib/brain-world'`.

- [ ] **Step 3: Restore `brain-world.js` verbatim from git**

Run: `git show c18856c^:tools/path-server/lib/brain-world.js > tools/path-server/lib/brain-world.js`
Expected: file created. (This is the proven `Block.fromStateId(stateId,0)` decode — do not hand-retype it.)

- [ ] **Step 4: Restore `gen-bot.js` from the old brain-bot (rename only)**

Run: `git show c18856c^:tools/path-server/lib/brain-bot.js > tools/path-server/lib/gen-bot.js`

Then change only the export factory name and the header comment. Replace the top comment block with:

```js
// Generation-only mineflayer-compatible bot object for the brain. It exists so
// mcpf's A* has an entity/world to plan against — NO physics loop, NO loopback,
// NO spawn. Its entity mirrors the Java client's streamed pose (start pose for
// generation). Execution methods (controlState/look/...) are vestigial and never
// called on the generation path; kept only to satisfy any plugin that probes them.
```

Rename the export at the bottom:

```js
module.exports = function createGenBot (opts) {
  return new BrainBot(opts)
}
```

(The class may stay named `BrainBot` internally — only the factory name matters.)

- [ ] **Step 5: Run test — expect pass**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/gen-bot.test.js`
Expected: PASS (1 test).

- [ ] **Step 6: Commit**

```bash
git add tools/path-server/lib/brain-world.js tools/path-server/lib/gen-bot.js tools/path-server/test/gen-bot.test.js
git commit -m "feat(brain): restore direct-fed world + generation-only bot object"
```

---

### Task 2: Node — session as generation service

**Files:**
- Rewrite: `tools/path-server/lib/session.js`
- Delete: `tools/path-server/lib/loopback-server.js`, `tools/path-server/test/loopback-server.test.js`
- Rewrite: `tools/path-server/test/session.test.js`

**Interfaces:**
- Consumes: `createBrainWorld`, `createGenBot` (Task 1); `bot.pathfinder.getPathFromToRaw(startPos: Vec3, startVel: Vec3, goal) → Promise<PathInfo|null>` where `PathInfo = { path: Move[], status, calcTime, ... }`; `mcpf.goals.GoalBlock`.
- Produces: `createSession({ socket, version }) → { close() }`; emits `path {moves,status,calcTime}` / `status {msg}`; consumes `state/blocks/block/goto/stop`.

- [ ] **Step 1: Write the failing integration test**

```js
// tools/path-server/test/session.test.js
const test = require('node:test')
const assert = require('node:assert')
const net = require('net')
const { once } = require('events')
const { startServer } = require('../path-server')

function client (port) {
  const socket = net.connect(port, '127.0.0.1')
  const messages = []
  const waiters = []
  let buf = ''
  socket.on('data', (d) => {
    buf += d.toString()
    const lines = buf.split('\n'); buf = lines.pop()
    for (const line of lines) {
      if (!line.trim()) continue
      const msg = JSON.parse(line)
      messages.push(msg)
      for (let i = waiters.length - 1; i >= 0; i--) {
        if (waiters[i].pred(msg)) { waiters[i].resolve(msg); waiters.splice(i, 1) }
      }
    }
  })
  return {
    socket, messages,
    send: (o) => socket.write(JSON.stringify(o) + '\n'),
    waitFor: (pred, ms) => new Promise((resolve, reject) => {
      const found = messages.find(pred)
      if (found) return resolve(found)
      const t = setTimeout(() => reject(new Error('timeout')), ms)
      waiters.push({ pred, resolve: (m) => { clearTimeout(t); resolve(m) } })
    })
  }
}

test('goto returns a path with a jump move, fast, and never emits controls', async () => {
  const server = startServer(0)
  await once(server, 'listening')
  const c = client(server.address().port)
  await once(c.socket, 'connect')

  // Step-up: lower floor y63 (x -2..5), upper floor y64 (x 6..12). Full-width step.
  const blocks = []
  for (let x = -2; x <= 5; x++) for (let z = -3; z <= 3; z++) blocks.push([x, 63, z, 1 << 4])
  for (let x = 6; x <= 12; x++) for (let z = -3; z <= 3; z++) blocks.push([x, 64, z, 1 << 4])
  c.send({ type: 'blocks', data: blocks })
  c.send({ type: 'state', x: 0.5, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, yaw: 0, pitch: 0, onGround: true })
  c.send({ type: 'goto', x: 10, y: 65, z: 0 })

  const t0 = Date.now()
  const path = await c.waitFor((m) => m.type === 'path', 5000)
  assert.ok(Date.now() - t0 < 3000, 'generation should be well under 3s')
  assert.ok(Array.isArray(path.moves) && path.moves.length >= 2, 'path has moves')
  assert.ok(path.moves.some((m) => /Jump/.test(m.type)), 'path includes a jump for the step-up')
  assert.ok(!c.messages.some((m) => m.type === 'controls'), 'brain must never emit controls')

  c.socket.destroy()
  await new Promise((r) => server.close(r))
})

test('unreachable goal returns status No path', async () => {
  const server = startServer(0)
  await once(server, 'listening')
  const c = client(server.address().port)
  await once(c.socket, 'connect')

  const blocks = []
  for (let x = -2; x <= 5; x++) for (let z = -3; z <= 3; z++) blocks.push([x, 63, z, 1 << 4])
  for (let x = 12; x <= 16; x++) for (let z = -3; z <= 3; z++) blocks.push([x, 63, z, 1 << 4]) // island across a void moat
  c.send({ type: 'blocks', data: blocks })
  c.send({ type: 'state', x: 0.5, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, yaw: 0, pitch: 0, onGround: true })
  c.send({ type: 'goto', x: 14, y: 64, z: 0 })

  const status = await c.waitFor((m) => m.type === 'status', 10000)
  assert.ok(/No path/i.test(status.msg), 'got: ' + status.msg)

  c.socket.destroy()
  await new Promise((r) => server.close(r))
})
```

- [ ] **Step 2: Run — expect fail** (current `session.js` uses the loopback/sim path and requires `./loopback-server`).

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/session.test.js`
Expected: FAIL (timeout / wrong messages).

- [ ] **Step 3: Rewrite `session.js`**

```js
// tools/path-server/lib/session.js
// One TCP client (the Java mod) = one Session. GENERATION SERVICE: feed streamed
// blocks into a prismarine-world and the client's pose into a generation-only bot,
// run vanilla mcpf getPathFromToRaw on goto, and return ONLY the move list. No
// loopback, no spawned bot, no sim walk, no controls. Java executes the moves.
const { Vec3 } = require('vec3')
const createBrainWorld = require('./brain-world')
const createGenBot = require('./gen-bot')

module.exports = function createSession ({ socket, version = '1.8.9' }) {
  const brainWorld = createBrainWorld(version)
  const bot = createGenBot({ version, world: brainWorld.world })

  const utilPlugin = require('@nxg-org/mineflayer-util-plugin')
  bot.loadPlugin(utilPlugin.default || utilPlugin) // provides bot.pathingUtil used by generation
  const mcpf = require('@nxg-org/mineflayer-pathfinder')
  bot.loadPlugin(mcpf.createPlugin())
  const { GoalBlock } = mcpf.goals
  const pf = bot.pathfinder

  let latestState = null
  let gotoGen = 0
  let driver = null
  let closed = false

  function send (msg) {
    if (socket.destroyed) return
    try { socket.write(JSON.stringify(msg) + '\n') } catch (_) {}
  }

  function applyState () {
    if (!latestState) return
    const s = latestState
    bot.entity.position.set(s.x, s.y, s.z)
    bot.entity.velocity.set(s.vx || 0, s.vy || 0, s.vz || 0)
    bot.entity.onGround = s.onGround !== false
    bot.entity.isInWater = !!s.isInWater
  }

  async function runGoto (x, y, z) {
    const gen = ++gotoGen
    if (driver) { clearInterval(driver); driver = null }
    applyState()
    const start = bot.entity.position.clone()
    console.log(`[brain] GOTO (${x},${y},${z}) from ${start.floored()} — world ${brainWorld.getBlock(x, y - 1, z) ? 'has target floor' : 'MISSING target floor'}`)

    // The generator awaits bot.waitForTicks(1) per A* advance. There is no
    // executor timing to respect, so drive physicsTick flat-out until it settles.
    driver = setInterval(() => bot.emit('physicsTick'), 0)
    const t0 = Date.now()
    let info
    try {
      info = await pf.getPathFromToRaw(start, bot.entity.velocity.clone(), new GoalBlock(x, y, z))
    } catch (err) {
      if (driver) { clearInterval(driver); driver = null }
      if (gen === gotoGen && !closed) { console.log('[brain] gen error: ' + err.message); send({ type: 'status', msg: 'Goto failed: ' + err.message }) }
      return
    }
    if (driver) { clearInterval(driver); driver = null }
    if (gen !== gotoGen || closed) return

    if (!info || !info.path || info.path.length === 0) {
      console.log(`[brain] No path (${Date.now() - t0}ms)`) 
      send({ type: 'status', msg: 'No path' })
      return
    }
    const moves = info.path.map((m) => ({
      type: m.moveType && m.moveType.constructor ? m.moveType.constructor.name : '?',
      entry: [m.entryPos && m.entryPos.x, m.entryPos && m.entryPos.y, m.entryPos && m.entryPos.z],
      exit: [m.exitPos && m.exitPos.x, m.exitPos && m.exitPos.y, m.exitPos && m.exitPos.z],
      cost: m.cost
    }))
    console.log(`[brain] PATH: ${moves.length} moves (${(info.calcTime || 0).toFixed(1)}ms gen, ${Date.now() - t0}ms wall)`) 
    send({ type: 'path', status: info.status, calcTime: info.calcTime, moves })
  }

  function handleMessage (msg) {
    switch (msg.type) {
      case 'state': latestState = msg; break
      case 'blocks': brainWorld.applyBatch(msg.data || []); break
      case 'block': brainWorld.setBlockStateId(msg.x, msg.y, msg.z, msg.stateId); break
      case 'goto': runGoto(msg.x, msg.y, msg.z); break
      case 'stop':
        gotoGen++ // ignore the in-flight generation's result
        try { pf.cancel() } catch (_) {}
        if (driver) { clearInterval(driver); driver = null }
        break
    }
  }

  let buf = ''
  socket.on('data', (data) => {
    buf += data.toString()
    const lines = buf.split('\n'); buf = lines.pop()
    for (const line of lines) {
      if (!line.trim()) continue
      try { handleMessage(JSON.parse(line)) } catch (e) { console.error('[brain] bad message:', line) }
    }
  })

  function close () {
    if (closed) return
    closed = true
    gotoGen++
    if (driver) { clearInterval(driver); driver = null }
    try { pf.cancel() } catch (_) {}
  }
  socket.on('close', close)
  socket.on('error', close)

  return { close }
}
```

- [ ] **Step 4: Delete the loopback module + test**

```bash
git rm tools/path-server/lib/loopback-server.js tools/path-server/test/loopback-server.test.js
```

- [ ] **Step 5: Run the session test — expect pass**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/session.test.js`
Expected: PASS (2 tests) — a `path` with a Jump move within ~seconds and no `controls`; unreachable → `No path`.

- [ ] **Step 6: Run the full node suite**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test`
Expected: PASS — conversions, gen-bot, session; no reference to loopback.

- [ ] **Step 7: Commit**

```bash
git add tools/path-server
git commit -m "feat(brain): generation service — getPathFromToRaw over a fed world; drop loopback/sim"
```

---

### Task 3: Java — move translator + external-path entry

**Files:**
- Create: `src/main/java/com/dino/bridge/BrainMoves.java`
- Modify: `src/main/java/com/dino/ThePathfinder.java` (add `performExternal`; expose the ExecutorMap for the translator)

**Interfaces:**
- Consumes: `ThePathfinder.getSnapshotMovements() → ExecutorMap` (keys = provider classes); `Move` factory `Move.startMove` / `Move.fromPrevious`; `com.dino.util.Vec3d`; `com.dino.goals.GoalBlock`.
- Produces: `BrainMoves.translate(JsonObject pathMsg, ThePathfinder pf) → List<Move>` (empty list = unmapped/no moves); `ThePathfinder.performExternal(List<Move> path, Goal goal)`.

- [ ] **Step 1: Add `performExternal` to `ThePathfinder`**

After `goto_` (around line 350), add:

```java
    /**
     * Execute an externally-supplied path (from the Node generation service)
     * with the existing executor layer — bypasses local A* computation entirely.
     * The tick loop (onClientTick Phase 2) runs it because computeNeeded=false.
     */
    public void performExternal(java.util.List<Move> path, Goal goal) {
        cancel();
        if (path == null || path.isEmpty()) return;
        this.currentGoal = goal;
        this.abortCalculation = false;
        this.resetReason = null;
        this.doForever = false;
        this.currentProducer = null;
        this.computeNeeded = false; // no local A* — go straight to execution
        this.isPathing = true;
        this.gotoMappings = snapshotMappings();
        executionRunner.perform(path, goal);
    }
```

- [ ] **Step 2: (Verified) `getSnapshotMovements()` is already `public`**

`ThePathfinder.java:810` declares `public ExecutorMap getSnapshotMovements()` — no change needed; `BrainMoves` (a different package) can call it.

- [ ] **Step 3: Write `BrainMoves.java`**

```java
// src/main/java/com/dino/bridge/BrainMoves.java
package com.dino.bridge;

import com.dino.Move;
import com.dino.ThePathfinder;
import com.dino.core.MovementProvider;
import com.dino.movements.ExecutorMap;
import com.dino.util.Vec3d;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Translates a brain `path` message into a {@code List<Move>} the existing
 * executor layer can run. The move-type string (mcpf's provider class simple
 * name) maps 1:1 to a com.dino provider class; we reuse the provider INSTANCES
 * the pathfinder already built (ExecutorMap keys), since executor lookup only
 * uses {@code move.moveType.getClass()}.
 */
public final class BrainMoves {

    private BrainMoves() {}

    /** provider simple-name -> a provider instance of that class (built once per pf). */
    private static Map<String, MovementProvider> providerBySimpleName(ThePathfinder pf) {
        Map<String, MovementProvider> byName = new HashMap<String, MovementProvider>();
        ExecutorMap movements = pf.getSnapshotMovements();
        if (movements == null) return byName;
        for (Class<? extends MovementProvider> cls : movements.keySet()) {
            try {
                // Providers share the (BotProxy, World, MovementOptions) constructor;
                // but for executor lookup only the CLASS matters, and we have the class
                // here — instantiate a throwaway instance via that constructor.
                MovementProvider inst = pf.newProviderInstance(cls);
                if (inst != null) byName.put(cls.getSimpleName(), inst);
            } catch (Exception ignored) {}
        }
        return byName;
    }

    private static Vec3d vec(JsonArray a) {
        return new Vec3d(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    /** Translate; returns an empty list if any move type is unmapped (caller re-gotos). */
    public static List<Move> translate(JsonObject pathMsg, ThePathfinder pf) {
        List<Move> out = new ArrayList<Move>();
        if (pathMsg == null || !pathMsg.has("moves")) return out;
        JsonArray moves = pathMsg.getAsJsonArray("moves");
        Map<String, MovementProvider> providers = providerBySimpleName(pf);

        Move prev = null;
        for (int i = 0; i < moves.size(); i++) {
            JsonObject m = moves.get(i).getAsJsonObject();
            String type = m.get("type").getAsString();
            MovementProvider mt = providers.get(type);
            if (mt == null) {
                System.err.println("[dinopath] Unmapped move type '" + type + "' — treating path as no-path");
                return new ArrayList<Move>();
            }
            Vec3d entry = vec(m.getAsJsonArray("entry"));
            Vec3d exit = vec(m.getAsJsonArray("exit"));
            double cost = m.has("cost") && !m.get("cost").isJsonNull() ? m.get("cost").getAsDouble() : 1.0;

            Move move;
            if (prev == null) {
                move = Move.startMove(entry, new Vec3d(0, 0, 0), mt);
                move.exitPos = exit;
                move.targetPos = exit;
            } else {
                move = Move.fromPrevious(cost, exit, prev, mt,
                        new ArrayList<com.dino.movements.interact.PlaceHandler>(),
                        new ArrayList<com.dino.movements.interact.BreakHandler>());
                move.entryPos = entry;
            }
            out.add(move);
            prev = move;
        }
        return out;
    }
}
```

- [ ] **Step 4: Add `newProviderInstance` helper to `ThePathfinder`**

Add near `populateDefaultExecutors`:

```java
    /** Reflectively build one provider instance of the given class (executor lookup uses only its class). */
    public MovementProvider newProviderInstance(Class<? extends MovementProvider> cls) {
        try {
            World w = this.world != null ? this.world : bot.world();
            return cls.getConstructor(BotProxy.class, World.class, MovementOptions.class)
                      .newInstance(bot, w, defaultMoveSettings);
        } catch (Exception e) {
            return null;
        }
    }
```

- [ ] **Step 5: Compile**

Run: `JAVA_HOME='/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot' sh ./gradlew compileJava`
Expected: `BUILD SUCCESSFUL`. If `getSnapshotMovements`/`Move.startMove` signatures differ, fix imports/args to match the actuals in those files (Task 3 Step 2 / `Move.java`).

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/dino/bridge/BrainMoves.java src/main/java/com/dino/ThePathfinder.java
git commit -m "feat(java): translate brain moves to Move[] and execute via performExternal"
```

---

### Task 4: Java — wire brain mode to execution; drop controls replay

**Files:**
- Modify: `src/main/java/com/dino/DinoPathMod.java`
- Modify: `src/main/java/com/dino/bridge/PathBridge.java`

**Interfaces:**
- Consumes: `BrainMoves.translate(JsonObject, ThePathfinder)`, `ThePathfinder.performExternal(List<Move>, Goal)`, `com.dino.goals.GoalBlock`.

- [ ] **Step 1: `PathBridge` — remove the FIFO controls queue; keep path/status**

In `pollInbound()` (the FIFO version), replace the body so inbound only routes `path`/`status` to the handler; delete `controlsQueue`, `latestControls`, and the `getControl*/getTargetYaw/getTargetPitch/getHasLook/getMoveIndex` methods (execution no longer comes over the wire). Minimal `pollInbound`:

```java
    /** Drain inbound messages: route path/status to the handler. Call each tick. */
    public void pollInbound() {
        JsonObject msg;
        while ((msg = inboundQueue.poll()) != null) {
            String type = msg.has("type") ? msg.get("type").getAsString() : "";
            if ("path".equals(type) && messageHandler != null) {
                messageHandler.onPath(msg);
            } else if ("status".equals(type) && messageHandler != null) {
                messageHandler.onStatus(msg.has("msg") ? msg.get("msg").getAsString() : "");
            }
        }
    }
```

Delete the now-unused `controlsQueue` field and the `sendGoto` line `controlsQueue.clear();`.

- [ ] **Step 2: `DinoPathMod.onPath` — translate + execute**

In the `PathBridge.MessageHandler` `onPath` (inside `startBrainServer`), after capturing the ESP geometry, translate and execute:

```java
                @Override
                public void onPath(JsonObject path) {
                    // ESP geometry capture (unchanged) ...
                    // Execute the brain's path with the local executor layer.
                    java.util.List<com.dino.Move> moves = com.dino.bridge.BrainMoves.translate(path, pathfinder);
                    if (moves.isEmpty()) {
                        // Unmapped move type (see stderr) or empty path. Do NOT execute.
                        // Follow mode re-issues a goto every second, so it self-heals;
                        // a one-shot /goto simply stops here. (Explicit failure-retry
                        // policy is deferred — see plan's Deferred section.)
                        if (bot != null) bot.chat("§c[Brain] unusable path — see log");
                        return;
                    }
                    lastBrainGoal = new com.dino.goals.GoalBlock(lastGotoX, lastGotoY, lastGotoZ);
                    pathfinder.performExternal(moves, lastBrainGoal);
                }
```

Add fields `private static int lastGotoX, lastGotoY, lastGotoZ; private static com.dino.goals.Goal lastBrainGoal;` and set `lastGotoX/Y/Z` in `brainGoto(int,int,int)`.

- [ ] **Step 3: `DinoPathMod.brainTick` — stream state/chunks, poll, drive execution**

Replace the controls-application block in `brainTick()` with: send state (unchanged), stream chunks (unchanged), `activeBridge.pollInbound();` (now void), and let execution run:

```java
        // Stream state + chunks (unchanged) ...
        activeBridge.pollInbound(); // routes path/status; performExternal happens in onPath
        if (pathfinder != null && pathfinder.isPathing()) {
            pathfinder.onClientTick(); // Phase-2 execution against real client state
        }
```

Delete the old `bot.setControl(...)`, `getHasLook`, `getMoveIndex`, and rotation-apply lines.

- [ ] **Step 4: Compile**

Run: `JAVA_HOME='/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot' sh ./gradlew compileJava`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/dino/DinoPathMod.java src/main/java/com/dino/bridge/PathBridge.java
git commit -m "feat(java): brain mode executes translated moves via onClientTick; drop controls replay"
```

---

### Task 5: ESP — plan + real execution trail only

**Files:**
- Modify: `src/main/java/com/dino/render/PathRenderer.java`, `src/main/java/com/dino/render/BrainPath.java`

**Interfaces:** none (rendering only).

- [ ] **Step 1: Remove the white sim line + sim buffer**

In `PathRenderer.renderBrainPath`, delete the `(c) EXECUTION PATH (... white ...)` block (the `simTrail` line strip). In `BrainPath.java`, delete `simTrail`/`simHead`/`simCount`/`pushSim` and their reset lines. The magenta `trail` (the real bot's walked positions) IS the execution path now — keep it; keep the dim A* plan + boxes.

- [ ] **Step 2: `moveIndex` highlight from the local executor**

In `DinoPathMod.brainTick`, after `onClientTick`, set the highlight from the local runner:

```java
        try {
            int mi = pathfinder.getCurrentIndex();
            if (mi >= 0) com.dino.render.BrainPath.currentIndex = mi;
        } catch (Exception ignored) {}
```

(Verified: `ThePathfinder.getCurrentIndex()` is public at `ThePathfinder.java:883`, delegating to `executionRunner.getCurrentIndex()`.)

- [ ] **Step 3: Compile**

Run: `JAVA_HOME='/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot' sh ./gradlew compileJava`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 4: Commit**

```bash
git add src/main/java/com/dino/render
git commit -m "feat(esp): magenta real trail is the execution path; drop sim line"
```

---

### Task 6: Live smoke test

**Files:** none.

- [ ] **Step 1: Full node suite green**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test`
Expected: all PASS.

- [ ] **Step 2: Launch the client**

Run: `JAVA_HOME='/c/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot' sh ./gradlew runClient --rerun-tasks`
Join `test_server_ac`, wait ~10 s for chunk streaming, then follow `owoAndesite` to ~141,73,126.

Expected:
- Brain logs `PATH: N moves (…ms gen)` in well under a second; no `controls` anywhere.
- The Java bot climbs to the target under its OWN executors (real-state, closed-loop) — no replay/divergence concept.
- On a genuinely unreachable target: chat `[Brain] No path`, no silent hang.

- [ ] **Step 3: If a specific executor misbehaves** (e.g. a jump), that is a bounded single-executor fix in `com.dino.movements.executors` — debug that executor against the real state; it is no longer entangled with any brain/sim timing.

---

## Deferred (not in v1)

- Break/place moves over the wire (obsidian) — moves carry empty toPlace/toBreak for now.
- Auto re-goto policy tuning (the >5-in-10s loud-stop) — wire into the follow re-issue path once execution is proven.
- N-bots-one-brain fanout (now trivial: one stateless generation service, many Java executors).
