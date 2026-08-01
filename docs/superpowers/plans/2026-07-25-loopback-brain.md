# Loopback Brain Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the fake-world brain with a real mineflayer bot fed by the Java mod through a private loopback Minecraft server, so pathfinding uses mineflayer's own world/physics/executor.

**Architecture:** The Node brain runs a minimal `node-minecraft-protocol` 1.8.9 server (loopback) on an ephemeral port. A real mineflayer bot connects to it. Java's `WorldSnapshot` block data becomes real 1.8.9 `map_chunk` packets → mineflayer's own `bot.world`. Java's per-tick position is applied **authoritatively** onto `bot.entity` each `physicsTick` (no self-simulation). mineflayer's real pathfinder + executor drive `controlState`/`look()`, which the brain streams back to Java.

**Tech Stack:** node-minecraft-protocol 1.66.2, mineflayer 4.37.1, @nxg-org/mineflayer-pathfinder (`file:../../../mcpf-src`), prismarine-chunk 1.40.0, vec3, minecraft-data 3.111.0 (all resolved via `NODE_PATH=../../../mcpf-src/node_modules`).

## Global Constraints

- Minecraft version is `'1.8.9'` everywhere (protocol 47).
- Node deps (`mineflayer`, `minecraft-protocol`, `prismarine-chunk`, `vec3`) resolve via `NODE_PATH=../../../mcpf-src/node_modules`; the pathfinder resolves via the `@nxg-org/mineflayer-pathfinder` `file:` dependency. Run every Node command and test with that `NODE_PATH` set.
- **No Java changes in v1.** The existing `PathBridge` wire protocol is unchanged: Java→brain `state`/`block`/`blocks`/`goto`/`stop`; brain→Java `controls`/`path`/`status`. There is no `hello` handshake — the brain spawns its bot when the TCP socket connects.
- **Loopback uses an ephemeral port.** `mc.createServer({ port: 0 })` binds a free port; read it back after `'listening'` via `server.socketServer.address().port`. Never derive the loopback port arithmetically from the control port (ephemeral control ports overflow past 65535). `path-server.js` therefore needs no change.
- **Authoritative state, no self-sim:** Java's streamed position is the truth; apply it onto `bot.entity` before the executor reads it each tick. Do not add any physics loop, correction-snapping, or generation booster.
- **Proven spawn handshake (do not deviate):** on the loopback server's `login` event, write `login` (join_game) → `map_chunk` (current columns) → `position` → `update_health {health:20,food:20,foodSaturation:5}`. `update_health` with health>0 is what makes mineflayer emit `spawn` (verified in `mineflayer/lib/plugins/health.js`).
- Verified 1.8.9 clientbound packet shapes: `login {entityId:i32,gameMode:u8,dimension:i8,difficulty:u8,maxPlayers:u8,levelType:string,reducedDebugInfo:bool}`, `position {x:f64,y:f64,z:f64,yaw:f32,pitch:f32,flags:i8}`, `map_chunk {x:i32,z:i32,groundUp:bool,bitMap:u16,chunkData:buffer}`, `update_health {health:f32,food:varint,foodSaturation:f32}`.

## File Structure

- **Create** `tools/path-server/lib/loopback-server.js` — the nmp 1.8.9 loopback: holds world columns (prismarine-chunk), spawns the bot cleanly, feeds blocks as `map_chunk`. One responsibility: give mineflayer a real world.
- **Rewrite** `tools/path-server/lib/session.js` — owns one real mineflayer bot + one loopback; wires world/state in and `controls`/`path`/`status` out. One responsibility: the Java↔mineflayer bridge.
- **Keep unchanged** `tools/path-server/lib/conversions.js` (`toNotchianYaw`/`toNotchianPitch`) and `tools/path-server/path-server.js`.
- **Delete** `tools/path-server/lib/brain-world.js`, `tools/path-server/lib/brain-bot.js` — the fake world/bot.
- **Create** `tools/path-server/test/loopback-server.test.js`; **rewrite** `tools/path-server/test/session.test.js`; **delete** `tools/path-server/test/integration-closed-loop.js` (it simulated a physics body — obsolete under the authoritative-state model).

---

### Task 1: Loopback server

**Files:**
- Create: `tools/path-server/lib/loopback-server.js`
- Test: `tools/path-server/test/loopback-server.test.js`

**Interfaces:**
- Produces: `createLoopbackServer({ version }) → { server, port, feedBlocks(blocks), close() }`. `server` is the nmp server; `port` is a getter valid after `server` emits `'listening'`; `blocks` is an array of `[x, y, z, stateId]`; `feedBlocks` updates world columns and pushes affected columns to the connected bot as `map_chunk`.

- [ ] **Step 1: Write the failing test**

```js
// tools/path-server/test/loopback-server.test.js
const test = require('node:test')
const assert = require('node:assert')
const { once } = require('events')
const mineflayer = require('mineflayer')
const Vec3 = require('vec3')
const createLoopbackServer = require('../lib/loopback-server')

test('a real mineflayer bot spawns against the loopback and reads fed blocks', async () => {
  const loopback = createLoopbackServer({ version: '1.8.9' })
  await once(loopback.server, 'listening')

  // Feed a stone floor before the bot connects — columns are held server-side.
  const floor = []
  for (let x = 0; x < 16; x++) for (let z = 0; z < 16; z++) floor.push([x, 63, z, 1 << 4])
  loopback.feedBlocks(floor)

  const bot = mineflayer.createBot({ host: '127.0.0.1', port: loopback.port, username: 'DinoTest', version: '1.8.9', auth: 'offline' })
  await once(bot, 'spawn')
  await new Promise((r) => setTimeout(r, 300)) // let map_chunk settle into bot.world

  const below = bot.blockAt(new Vec3(8, 63, 8))
  const above = bot.blockAt(new Vec3(8, 64, 8))
  assert.strictEqual(below && below.name, 'stone', 'fed floor block should be stone')
  assert.strictEqual(above && above.name, 'air', 'space above floor should be air')

  bot.quit()
  loopback.close()
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/loopback-server.test.js`
Expected: FAIL — `Cannot find module '../lib/loopback-server'`.

- [ ] **Step 3: Write the implementation**

```js
// tools/path-server/lib/loopback-server.js
// A minimal loopback Minecraft 1.8.9 server. It holds the world as prismarine-chunk
// columns (fed from the Java mod's block data) and streams them to the single
// mineflayer bot that connects, giving that bot a REAL bot.world. Nothing here
// simulates the bot — position/controls are handled in session.js.
const mc = require('minecraft-protocol')
const Chunk = require('prismarine-chunk')('1.8.9')
const Vec3 = require('vec3')

module.exports = function createLoopbackServer ({ version = '1.8.9' }) {
  const server = mc.createServer({
    'online-mode': false, host: '127.0.0.1', port: 0, version, keepAlive: true
  })

  const columns = new Map() // "cx,cz" -> Chunk
  let client = null

  const key = (cx, cz) => cx + ',' + cz
  function getColumn (cx, cz) {
    const k = key(cx, cz)
    let col = columns.get(k)
    if (!col) { col = new Chunk(); columns.set(k, col) }
    return col
  }
  function sendColumn (cx, cz, col) {
    if (!client) return
    client.write('map_chunk', { x: cx, z: cz, groundUp: true, bitMap: col.getMask(), chunkData: col.dump() })
  }

  // Update columns from a batch of [x,y,z,stateId]; push affected columns to the bot.
  function feedBlocks (blocks) {
    const touched = new Set()
    for (const b of blocks) {
      const x = b[0]; const y = b[1]; const z = b[2]; const stateId = b[3]
      if (y < 0 || y > 255) continue
      const cx = x >> 4; const cz = z >> 4
      getColumn(cx, cz).setBlockStateId(new Vec3(x & 15, y, z & 15), stateId)
      touched.add(key(cx, cz))
    }
    for (const k of touched) {
      const parts = k.split(',')
      sendColumn(Number(parts[0]), Number(parts[1]), columns.get(k))
    }
  }

  server.on('login', (c) => {
    client = c
    c.write('login', { entityId: c.id, gameMode: 0, dimension: 0, difficulty: 0, maxPlayers: 1, levelType: 'default', reducedDebugInfo: false })
    getColumn(0, 0) // ensure a spawn column exists so the bot spawns cleanly
    columns.forEach((col, k) => { const p = k.split(','); sendColumn(Number(p[0]), Number(p[1]), col) })
    c.write('position', { x: 8, y: 200, z: 8, yaw: 0, pitch: 0, flags: 0 })
    c.write('update_health', { health: 20, food: 20, foodSaturation: 5 })
    c.on('end', () => { if (client === c) client = null })
  })

  return {
    server,
    get port () { try { return server.socketServer.address().port } catch (_) { return null } },
    feedBlocks,
    close () { try { server.close() } catch (_) {} }
  }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/loopback-server.test.js`
Expected: PASS (1 test).

- [ ] **Step 5: Commit**

```bash
git add tools/path-server/lib/loopback-server.js tools/path-server/test/loopback-server.test.js
git commit -m "feat(brain): loopback nmp 1.8.9 server feeding real mineflayer world"
```

---

### Task 2: Session rewrite (real mineflayer bot)

**Files:**
- Rewrite: `tools/path-server/lib/session.js`
- Delete: `tools/path-server/lib/brain-world.js`, `tools/path-server/lib/brain-bot.js`
- Rewrite: `tools/path-server/test/session.test.js`

**Interfaces:**
- Consumes: `createLoopbackServer({ version }) → { server, port, feedBlocks, close }` (Task 1); `require('./conversions') → { toNotchianYaw, toNotchianPitch }`.
- Produces: `createSession({ socket, version }) → { close() }`. Reads Java messages `state`/`blocks`/`block`/`goto`/`stop`; emits `controls {forward,back,left,right,jump,sprint,sneak,yaw,pitch,hasLook,moveIndex}`, `path {moves,status,calcTime}`, `status {msg}`.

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
    socket,
    send: (obj) => socket.write(JSON.stringify(obj) + '\n'),
    waitFor: (pred, ms) => new Promise((resolve, reject) => {
      const found = messages.find(pred)
      if (found) return resolve(found)
      const t = setTimeout(() => reject(new Error('timeout waiting for message')), ms)
      waiters.push({ pred, resolve: (m) => { clearTimeout(t); resolve(m) } })
    })
  }
}

test('goto on a fed floor streams a path and forward controls', async () => {
  const server = startServer(0) // ephemeral control port
  await once(server, 'listening')
  const port = server.address().port
  const c = client(port)
  await once(c.socket, 'connect')

  const floor = []
  for (let x = -2; x <= 12; x++) for (let z = -2; z <= 2; z++) floor.push([x, 63, z, 1 << 4])
  c.send({ type: 'blocks', data: floor })

  // Keep real state flowing at ~20 TPS while the bot spawns and paths (spawn ~1-2s).
  const pump = setInterval(() => {
    c.send({ type: 'state', x: 0.5, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, yaw: 0, pitch: 0, onGround: true, isInWater: false })
  }, 50)
  setTimeout(() => c.send({ type: 'goto', x: 8, y: 64, z: 0 }), 2500)

  const path = await c.waitFor((m) => m.type === 'path', 15000)
  assert.ok(Array.isArray(path.moves) && path.moves.length >= 1, 'path should contain moves')
  const fwd = await c.waitFor((m) => m.type === 'controls' && m.forward === true, 10000)
  assert.ok(fwd, 'brain should press forward to walk the path')

  clearInterval(pump)
  c.socket.destroy()
  await new Promise((resolve) => server.close(resolve))
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/session.test.js`
Expected: FAIL — the current `session.js` uses the fake-world path (and requires `./brain-world`), so it never produces this path (times out), confirming the rewrite is needed.

- [ ] **Step 3: Rewrite `session.js`**

```js
// tools/path-server/lib/session.js
// One TCP client (the Java mod) = one Session. The brain runs a REAL mineflayer bot
// connected to a private loopback server. Java feeds world blocks and per-tick state;
// world goes in as real chunk packets (bot.world), state is applied authoritatively
// onto bot.entity each tick (no self-simulation), and mineflayer's real pathfinder +
// executor drive controlState/look(), which we stream back to Java.
const createLoopbackServer = require('./loopback-server')
const mineflayer = require('mineflayer')
const { toNotchianYaw, toNotchianPitch } = require('./conversions')

module.exports = function createSession ({ socket, version = '1.8.9' }) {
  const loopback = createLoopbackServer({ version })
  const mcpf = require('@nxg-org/mineflayer-pathfinder')
  const { GoalBlock } = mcpf.goals

  let bot = null
  let pf = null
  let latestState = null
  let pendingGoto = null
  let closed = false

  function send (msg) {
    if (socket.destroyed) return
    try { socket.write(JSON.stringify(msg) + '\n') } catch (_) {}
  }

  // Apply Java's authoritative state onto the real bot's entity.
  function applyState () {
    if (!latestState || !bot || !bot.entity) return
    const s = latestState
    bot.entity.position.set(s.x, s.y, s.z)
    bot.entity.velocity.set(s.vx || 0, s.vy || 0, s.vz || 0)
    bot.entity.onGround = s.onGround !== false
    bot.entity.isInWater = !!s.isInWater
  }

  function sendControls () {
    if (!bot || !bot.entity) return
    const c = bot.controlState || {}
    let pathing = false; let moveIndex = -1
    try {
      pathing = !!(pf && pf.isPathing)
      if (pathing && typeof pf.currentIndex === 'number') moveIndex = pf.currentIndex
    } catch (_) {}
    send({
      type: 'controls',
      forward: !!c.forward, back: !!c.back, left: !!c.left, right: !!c.right,
      jump: !!c.jump, sprint: !!c.sprint, sneak: !!c.sneak,
      yaw: toNotchianYaw(bot.entity.yaw), pitch: toNotchianPitch(bot.entity.pitch),
      hasLook: pathing, moveIndex
    })
  }

  // Runs FIRST each physics tick (prepended before the executor's own physicsTick
  // listener, which the pathfinder registers at goto time), so the executor decides
  // off Java's real state. Controls are last tick's decision (1-tick latency, fine).
  function onPhysicsTick () { applyState(); sendControls() }

  function startGoto (x, y, z) {
    if (!pf) { pendingGoto = { x, y, z }; return }
    try { bot.clearControlStates() } catch (_) {}
    pf.goto(new GoalBlock(x, y, z))
      .then(() => send({ type: 'status', msg: 'Goal reached!' }))
      .catch((err) => send({ type: 'status', msg: 'Goto failed: ' + err.message }))
  }

  // The loopback binds an ephemeral port; create the bot once it is listening.
  loopback.server.once('listening', () => {
    if (closed) return
    bot = mineflayer.createBot({
      host: '127.0.0.1', port: loopback.port, username: 'DinoBrain', version, auth: 'offline'
    })
    bot.on('error', (e) => console.error('[brain] bot error:', e.message))
    bot.once('spawn', () => {
      bot.loadPlugin(mcpf.createPlugin())
      pf = bot.pathfinder
      bot.on('pathGenerated', (result) => {
        const moves = (result.path || []).map((m) => ({
          type: m.moveType && m.moveType.constructor ? m.moveType.constructor.name : '?',
          entry: [m.entryPos && m.entryPos.x, m.entryPos && m.entryPos.y, m.entryPos && m.entryPos.z],
          exit: [m.exitPos && m.exitPos.x, m.exitPos && m.exitPos.y, m.exitPos && m.exitPos.z],
          cost: m.cost
        }))
        send({ type: 'path', status: result.status, calcTime: result.calcTime, moves })
      })
      bot.prependListener('physicsTick', onPhysicsTick)
      applyState() // correct start position before any queued goto reads it
      if (pendingGoto) { const g = pendingGoto; pendingGoto = null; startGoto(g.x, g.y, g.z) }
    })
  })

  function handleMessage (msg) {
    switch (msg.type) {
      case 'state': latestState = msg; break
      case 'blocks': loopback.feedBlocks(msg.data || []); break
      case 'block': loopback.feedBlocks([[msg.x, msg.y, msg.z, msg.stateId]]); break
      case 'goto': startGoto(msg.x, msg.y, msg.z); break
      case 'stop':
        try { if (pf) pf.cancel() } catch (_) {}
        try { if (bot) bot.clearControlStates() } catch (_) {}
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
    try { if (pf) pf.cancel() } catch (_) {}
    try { if (bot) bot.quit() } catch (_) {}
    loopback.close()
  }
  socket.on('close', close)
  socket.on('error', close)

  return { close }
}
```

- [ ] **Step 4: Delete the fake-world modules**

```bash
git rm tools/path-server/lib/brain-world.js tools/path-server/lib/brain-bot.js
```

- [ ] **Step 5: Run the session test to verify it passes**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test test/session.test.js`
Expected: PASS (1 test) — a `path` message with ≥1 move and a `controls` message with `forward:true`.

- [ ] **Step 6: Commit**

```bash
git add tools/path-server/lib/session.js tools/path-server/test/session.test.js
git commit -m "feat(brain): real mineflayer bot session over loopback; drop fake world"
```

---

### Task 3: Retire the obsolete harness and green the suite

**Files:**
- Delete: `tools/path-server/test/integration-closed-loop.js`

**Interfaces:** none (cleanup + verification).

- [ ] **Step 1: Delete the obsolete closed-loop harness**

It ran a synthetic prismarine-physics "body" coupled to the old self-simulating brain. Under the authoritative-state model there is no body to simulate — the loopback + session tests cover the loop.

```bash
git rm tools/path-server/test/integration-closed-loop.js
```

- [ ] **Step 2: Run the full headless suite**

Run: `cd tools/path-server && NODE_PATH=../../../mcpf-src/node_modules node --test`
Expected: PASS — `conversions` tests, `loopback-server.test.js`, and `session.test.js` all green; no reference to `brain-world`/`brain-bot`/`integration-closed-loop`.

- [ ] **Step 3: Commit**

```bash
git add -A tools/path-server/test
git commit -m "test(brain): retire self-sim closed-loop harness"
```

- [ ] **Step 4: Live smoke test (manual — needs the Minecraft GUI client)**

Launch `tools/path-server/launch.bat` (starts the brain + the modded client), join `test_server_ac`, and follow `owoAndesite` to the previously-hanging target (~141, 73, 122).

Expected:
- Brain log shows `PATH: N moves (…ms, success)` within tens of ms of the goto (matching `compare-bot.js`), **not** a multi-minute hang.
- The real bot walks the path; the ESP shows the path geometry.
- No "Too many failures" and no false instant "Goal reached!".

If the path is correct but execution stalls, that is an executor-tuning follow-up (deferred), not a world/generation problem — the world is now real.

---

## Deferred (not in v1)

- Block break / place output (obsidian) — mineflayer's executor calls `bot.dig`/`bot.placeBlock`; stream those as `break`/`place` messages and apply Java-side.
- N-bots-one-brain fanout — one shared loopback world, one mineflayer bot per Java session; the session boundary here is already isolated for that.
- Human-like / AC-friendly rotation smoothing.
- Skylight in fed columns (pathfinding is light-independent; add only if a live issue appears).
