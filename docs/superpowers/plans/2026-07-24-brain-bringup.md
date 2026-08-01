# Brain Bring-Up (Cut B, single bot) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make one bot navigate end-to-end through the Node brain: brain sees the real world, computes a path with the real mcpf pathfinder, executes it against its own prismarine-physics prediction, and the Java client walks to the goal.

**Architecture:** The Java Forge mod (1.8.9 client) is a thin body: it streams world blocks + player state over TCP and applies received controls. The Node brain runs the real `@nxg-org/mineflayer-pathfinder` around a hand-built mineflayer-compatible bot object with a **real prismarine-physics loop**: the brain predicts its own player state each tick (like genuine mineflayer) and Java's streamed state acts as a correction signal (the role server position packets play for mineflayer). Multi-session fleet support and per-map pre-seed dumps are explicitly **out of scope** — they are follow-up plans layered on this.

**Tech Stack:** Java 8 / Forge 1.8.9 / Mixin (existing), Node.js ≥18 (node:test), prismarine-{physics,world,chunk,block}, minecraft-data, vec3, `@nxg-org/mineflayer-pathfinder` (symlinked local checkout `../mcpf-src`, branch `2026-rewrite`).

## Global Constraints

- Minecraft version everywhere: `1.8.9`. Block state encoding on the wire and in the brain: `id << 4 | meta` (1.8.9 global palette). The Java client's Via-translated 1.8.9 view is ground truth.
- Protocol carries **Minecraft degrees** for yaw/pitch; the brain uses **mineflayer radians** internally. Conversion happens only in `conversions.js` at the message boundary.
- All `node` commands (server + tests) run from `tools/path-server/` with `NODE_PATH=../../../mcpf-src/node_modules` (deps resolve from the mcpf checkout; do not `npm install` new packages).
- All `gradlew` commands need JDK 8: prefix with `JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot"`.
- Do not modify anything under `../mcpf-src` in this plan.
- Brain TCP port default `25570` (arg override unchanged). One client connection at a time (fleet = follow-up plan).
- Work on branch `mineflayer-test`. Commit after every task.
- Shell for all commands: Git Bash (POSIX).

---

### Task 0: Repo hygiene

**Files:**
- Delete: `160`, `=` (tracked empty files in repo root)
- Modify: `tools/path-server/launch.bat:18-19`
- Add: `docs/BACKLOG.md` (already written, untracked)

**Interfaces:** none.

- [ ] **Step 1: Delete stray files and fix launch.bat**

`launch.bat` lines 18–19 currently read (bash syntax inside a .bat — dead code):

```bat
export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot" 
set PATH=%JAVA_HOME%\bin;%PATH%
```

Replace with:

```bat
set "JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-8.0.482.8-hotspot"
set "PATH=%JAVA_HOME%\bin;%PATH%"
```

```bash
git rm 160 =
```

- [ ] **Step 2: Verify**

Run: `git status --short`
Expected: `D 160`, `D =`, `M tools/path-server/launch.bat`, `?? docs/BACKLOG.md`, `?? docs/superpowers/plans/2026-07-24-brain-bringup.md`

- [ ] **Step 3: Commit**

```bash
git add -A
git commit -m "chore: remove stray files, fix launch.bat JAVA_HOME, add backlog + brain bring-up plan"
```

---

### Task 1: Yaw/pitch conversions module

**Files:**
- Create: `tools/path-server/lib/conversions.js`
- Test: `tools/path-server/test/conversions.test.js`

**Interfaces:**
- Produces: `fromNotchianYaw(deg) -> radians`, `fromNotchianPitch(deg) -> radians`, `toNotchianYaw(rad) -> degrees in [-180,180)`, `toNotchianPitch(rad) -> degrees`, `euclideanMod(n, m) -> number`. These are mineflayer's own conventions: MC yaw 0° (south, +z) maps to mineflayer yaw π; mineflayer yaw 0 faces −z. Tasks 3–5 consume these exact names.

- [ ] **Step 1: Write the failing test**

`tools/path-server/test/conversions.test.js`:

```js
const test = require('node:test')
const assert = require('node:assert')
const c = require('../lib/conversions')

test('fromNotchianYaw matches mineflayer formula', () => {
  assert.ok(Math.abs(c.fromNotchianYaw(0) - Math.PI) < 1e-9)          // MC south -> mf PI
  assert.ok(Math.abs(c.fromNotchianYaw(90) - Math.PI / 2) < 1e-9)
  assert.ok(Math.abs(c.fromNotchianYaw(-90) - (3 * Math.PI / 2)) < 1e-9)
})

test('yaw round-trips through both directions', () => {
  for (const deg of [-170, -90, -1, 0, 45, 90, 179]) {
    const back = c.toNotchianYaw(c.fromNotchianYaw(deg))
    assert.ok(Math.abs(back - deg) < 1e-6, `yaw ${deg} came back as ${back}`)
  }
})

test('pitch converts and round-trips (MC positive-down, mf positive-up)', () => {
  assert.ok(Math.abs(c.fromNotchianPitch(90) - (-Math.PI / 2)) < 1e-9)
  for (const deg of [-90, -30, 0, 30, 90]) {
    assert.ok(Math.abs(c.toNotchianPitch(c.fromNotchianPitch(deg)) - deg) < 1e-6)
  }
})

test('euclideanMod is always non-negative', () => {
  assert.strictEqual(c.euclideanMod(-1, 4), 3)
  assert.strictEqual(c.euclideanMod(5, 4), 1)
})
```

- [ ] **Step 2: Run test to verify it fails**

Run (from `tools/path-server/`): `NODE_PATH=../../../mcpf-src/node_modules node --test test/conversions.test.js`
Expected: FAIL — `Cannot find module '../lib/conversions'`

- [ ] **Step 3: Write the implementation**

`tools/path-server/lib/conversions.js`:

```js
// Yaw/pitch conversion between Minecraft ("notchian") degrees and mineflayer
// radians. Formulas match mineflayer/lib/conversions.js exactly — the brain's
// pathfinder internals assume mineflayer conventions.
const PI = Math.PI
const TAU = 2 * PI

function euclideanMod (numerator, denominator) {
  const result = numerator % denominator
  return result < 0 ? result + denominator : result
}

const toRadians = (deg) => (deg * PI) / 180
const toDegrees = (rad) => (rad * 180) / PI

// MC yaw 0 = south (+z). mineflayer yaw 0 = north (-z), counter-clockwise.
const fromNotchianYaw = (deg) => euclideanMod(PI - toRadians(deg), TAU)
const toNotchianYaw = (rad) => euclideanMod(toDegrees(PI - rad) + 180, 360) - 180

// MC pitch positive = down. mineflayer pitch positive = up.
const fromNotchianPitch = (deg) => -toRadians(deg)
const toNotchianPitch = (rad) => -toDegrees(rad)

module.exports = { euclideanMod, fromNotchianYaw, toNotchianYaw, fromNotchianPitch, toNotchianPitch }
```

- [ ] **Step 4: Run test to verify it passes**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/conversions.test.js`
Expected: PASS (4 tests)

- [ ] **Step 5: Commit**

```bash
git add tools/path-server/lib/conversions.js tools/path-server/test/conversions.test.js
git commit -m "feat(brain): yaw/pitch conversions between MC degrees and mineflayer radians"
```

---

### Task 2: Brain world with working block decode (the fatal fix)

**Files:**
- Create: `tools/path-server/lib/brain-world.js`
- Test: `tools/path-server/test/brain-world.test.js`

**Interfaces:**
- Produces: `createBrainWorld(version) -> { world, setBlockStateId(x,y,z,stateId), applyBatch(dataArray), getBlock(x,y,z) }`. `world` is a prismarine `WorldSync` — the exact object handed to the pathfinder and to prismarine-physics. `applyBatch` takes the wire format of the `blocks` message: an array of `[x, y, z, stateId]` arrays. Tasks 3–5 consume this.
- Context: the current `path-server.js` uses `registry.blockStates[stateId]`, which is **undefined for 1.8.9** — every setBlock has been a silent no-op and the brain's world has always been empty. The fix is `prismarine-block`'s `Block.fromStateId(stateId, biomeId)` (verified working against `mcpf-src/node_modules`).

- [ ] **Step 1: Write the failing test**

`tools/path-server/test/brain-world.test.js`:

```js
const test = require('node:test')
const assert = require('node:assert')
const createBrainWorld = require('../lib/brain-world')

test('decodes 1.8.9 stateIds into real blocks (stone = 1<<4)', () => {
  const bw = createBrainWorld('1.8.9')
  bw.setBlockStateId(5, 64, 5, 1 << 4)
  const block = bw.getBlock(5, 64, 5)
  assert.ok(block, 'block should not be null')
  assert.strictEqual(block.name, 'stone')
  assert.strictEqual(block.boundingBox, 'block')
})

test('unset positions in a touched column read back as air', () => {
  const bw = createBrainWorld('1.8.9')
  bw.setBlockStateId(0, 64, 0, 1 << 4) // ensures the column exists
  const air = bw.getBlock(3, 64, 3)
  assert.ok(air)
  assert.strictEqual(air.name, 'air')
})

test('applyBatch applies the blocks wire format', () => {
  const bw = createBrainWorld('1.8.9')
  bw.applyBatch([[0, 63, 0, 1 << 4], [1, 63, 0, 2 << 4], [0, 63, 1, 3 << 4]])
  assert.strictEqual(bw.getBlock(0, 63, 0).name, 'stone')
  assert.strictEqual(bw.getBlock(1, 63, 0).name, 'grass')
  assert.strictEqual(bw.getBlock(0, 63, 1).name, 'dirt')
})

test('ignores out-of-range Y instead of throwing', () => {
  const bw = createBrainWorld('1.8.9')
  assert.doesNotThrow(() => bw.setBlockStateId(0, -5, 0, 16))
  assert.doesNotThrow(() => bw.setBlockStateId(0, 300, 0, 16))
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/brain-world.test.js`
Expected: FAIL — `Cannot find module '../lib/brain-world'`

- [ ] **Step 3: Write the implementation**

`tools/path-server/lib/brain-world.js`:

```js
// Brain-side world model. Blocks arrive as 1.8.9 global-palette state ids
// (id << 4 | meta) from the Java client and are decoded with
// Block.fromStateId — NOT registry.blockStates, which doesn't exist for 1.8.9.
const { Vec3 } = require('vec3')

module.exports = function createBrainWorld (version) {
  const Chunk = require('prismarine-chunk')(version)
  const World = require('prismarine-world')(version)
  const Block = require('prismarine-block')(version)

  const asyncWorld = new World((chunkX, chunkZ) => new Chunk())
  const world = asyncWorld.sync
  const columns = new Set()

  function ensureColumn (x, z) {
    const cx = x >> 4
    const cz = z >> 4
    const key = cx + ',' + cz
    if (columns.has(key)) return
    if (typeof world.setColumn === 'function') {
      world.setColumn(cx, cz, new Chunk())
    } else {
      asyncWorld.setColumn(cx, cz, new Chunk())
    }
    columns.add(key)
  }

  function setBlockStateId (x, y, z, stateId) {
    if (y < 0 || y > 255) return
    ensureColumn(x, z)
    world.setBlock(new Vec3(x, y, z), Block.fromStateId(stateId, 0))
  }

  function applyBatch (data) {
    for (const entry of data) setBlockStateId(entry[0], entry[1], entry[2], entry[3])
  }

  function getBlock (x, y, z) {
    return world.getBlock(new Vec3(x, y, z))
  }

  return { world, setBlockStateId, applyBatch, getBlock }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/brain-world.test.js`
Expected: PASS (4 tests). If the `unset positions` test returns null instead of air, the sync wrapper isn't auto-serving generated chunks — fix by always creating columns through the branch actually taken in `ensureColumn` (check which API exists), not by changing the test.

- [ ] **Step 5: Commit**

```bash
git add tools/path-server/lib/brain-world.js tools/path-server/test/brain-world.test.js
git commit -m "fix(brain): decode 1.8.9 stateIds via Block.fromStateId — world was permanently empty"
```

---

### Task 3: Real bot object (replaces the Proxy fake)

**Files:**
- Create: `tools/path-server/lib/brain-bot.js`
- Test: `tools/path-server/test/brain-bot.test.js`

**Interfaces:**
- Consumes: `createBrainWorld` (Task 2), `conversions` (Task 1).
- Produces: `createBrainBot({ version, world }) -> bot` where `bot` is an EventEmitter-derived object the mcpf pathfinder accepts. Guaranteed surface used by later tasks: `bot.entity` (position/velocity/yaw/pitch/onGround/isInWater/isInLava/isInWeb/isCollidedHorizontally/isCollidedVertically/effects/height/width), `bot.controlState` (plain `{forward,back,left,right,jump,sprint,sneak}` booleans), `bot.setControlState(name, v)`, `bot.clearControlStates()`, `bot.look(yawRad, pitchRad)`, `bot.lookAt(vec3)`, `bot.consumeLookDirty() -> boolean`, `bot.blockAt(pos)`, `bot.blockAtCursor(maxDist)`, `bot.jumpTicks`, `bot.jumpQueued`, `bot.loadPlugin(fn)`, `bot.registry`, `bot.world`, `bot.version`. After construction the caller loads plugins; `bot.pathfinder` then exists.
- Design note: a real class replaces the old `Proxy` trick so property *assignment* (e.g. `bot.pathfinder = ...` in `createPlugin`, `playerState.apply(bot)` writing `bot.entity.position`) behaves normally. The old Proxy also **shadowed** the util plugin's real `physicsUtil` with stubs — this class must NOT define `physicsUtil`/`physicsUtil` getters, so the plugin's real simulator lands on the object.

- [ ] **Step 1: Write the failing test**

`tools/path-server/test/brain-bot.test.js`:

```js
const test = require('node:test')
const assert = require('node:assert')
const { Vec3 } = require('vec3')
const createBrainWorld = require('../lib/brain-world')
const createBrainBot = require('../lib/brain-bot')

function makeBot () {
  const bw = createBrainWorld('1.8.9')
  const bot = createBrainBot({ version: '1.8.9', world: bw.world })
  return { bw, bot }
}

test('loads util plugin and pathfinder without throwing; real physicsUtil survives', () => {
  const { bot } = makeBot()
  const utilPlugin = require('@nxg-org/mineflayer-util-plugin')
  bot.loadPlugin(utilPlugin.default || utilPlugin)
  const mcpf = require('@nxg-org/mineflayer-pathfinder')
  bot.loadPlugin(mcpf.createPlugin())
  assert.ok(bot.pathfinder, 'pathfinder should be attached')
  assert.ok(bot.physicsUtil, 'util plugin physicsUtil should be attached (not shadowed)')
})

test('look() stores mf-radians and marks dirty exactly once', () => {
  const { bot } = makeBot()
  assert.strictEqual(bot.consumeLookDirty(), false)
  bot.look(Math.PI, 0.1)
  assert.ok(Math.abs(bot.entity.yaw - Math.PI) < 1e-9)
  assert.ok(Math.abs(bot.entity.pitch - 0.1) < 1e-9)
  assert.strictEqual(bot.consumeLookDirty(), true)
  assert.strictEqual(bot.consumeLookDirty(), false)
})

test('lookAt() a block toward -z yields yaw ~0 (mineflayer north)', () => {
  const { bot } = makeBot()
  bot.entity.position.set(0.5, 64, 0.5)
  bot.lookAt(new Vec3(0.5, 64 + 1.62, -10))
  assert.ok(Math.abs(bot.entity.yaw) < 1e-6, `yaw was ${bot.entity.yaw}`)
})

test('blockAt reads the shared world', () => {
  const { bw, bot } = makeBot()
  bw.setBlockStateId(2, 60, 2, 1 << 4)
  const b = bot.blockAt(new Vec3(2, 60, 2))
  assert.strictEqual(b.name, 'stone')
})

test('blockAtCursor sees a wall in front, null when facing away', () => {
  const { bw, bot } = makeBot()
  for (let y = 63; y <= 66; y++) for (let x = -2; x <= 2; x++) bw.setBlockStateId(x, y, -3, 1 << 4)
  bot.entity.position.set(0.5, 64, 0.5)
  bot.look(0, 0) // mf yaw 0 faces -z, straight at the wall
  const hit = bot.blockAtCursor(10)
  assert.ok(hit, 'should hit the wall')
  assert.strictEqual(hit.name, 'stone')
  bot.look(Math.PI, 0) // face +z, away from the wall
  assert.strictEqual(bot.blockAtCursor(10), null)
})

test('setControlState/clearControlStates mutate controlState', () => {
  const { bot } = makeBot()
  bot.setControlState('forward', true)
  assert.strictEqual(bot.controlState.forward, true)
  bot.clearControlStates()
  assert.strictEqual(bot.controlState.forward, false)
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/brain-bot.test.js`
Expected: FAIL — `Cannot find module '../lib/brain-bot'`

- [ ] **Step 3: Write the implementation**

`tools/path-server/lib/brain-bot.js`:

```js
// A real (non-Proxy) mineflayer-compatible bot object for the brain.
// Data flowing through it is real: entity state mirrors the Java client,
// the world is the streamed client world, controls flow back to Java.
const { EventEmitter } = require('events')
const { Vec3 } = require('vec3')

class BrainBot extends EventEmitter {
  constructor ({ version, world }) {
    super()
    this.setMaxListeners(0)
    this.version = version
    this.registry = require('minecraft-data')(version)
    this.world = world

    this.entity = {
      position: new Vec3(0, 0, 0),
      velocity: new Vec3(0, 0, 0),
      yaw: 0,
      pitch: 0,
      onGround: true,
      isInWater: false,
      isInLava: false,
      isInWeb: false,
      isCollidedHorizontally: false,
      isCollidedVertically: false,
      effects: {},
      height: 1.8,
      width: 0.6,
      equipment: [],
      metadata: []
    }

    this.controlState = { forward: false, back: false, left: false, right: false, jump: false, sprint: false, sneak: false }
    this.jumpTicks = 0
    this.jumpQueued = false
    this._lookDirty = false
    this._loadedPlugins = new Set()

    this.game = { minY: 0, height: 256, dimension: 'overworld', gameMode: 'survival', difficulty: 1 }
    this.player = { username: 'DinoBrain', displayName: 'DinoBrain' }
    this.abilities = { mayfly: false, flying: false, mayBuild: true, instabuild: false }
    this.food = 20
    this.health = 20
    this.inventory = { slots: [], items: () => [] }
    this._client = { write: () => {} }
  }

  hasPlugin (fn) { return this._loadedPlugins.has(fn) }
  loadPlugin (fn) {
    if (this._loadedPlugins.has(fn)) return
    this._loadedPlugins.add(fn)
    fn(this)
  }

  getEquipmentDestSlot () { return -1 }

  setControlState (name, value) { this.controlState[name] = !!value }
  getControlState (name) { return this.controlState[name] || false }
  clearControlStates () { for (const k of Object.keys(this.controlState)) this.controlState[k] = false }

  look (yaw, pitch) {
    this.entity.yaw = yaw
    this.entity.pitch = pitch
    this._lookDirty = true
    return Promise.resolve()
  }

  lookAt (point) {
    const eyes = this.entity.position.offset(0, 1.62, 0)
    const delta = point.minus(eyes)
    const yaw = Math.atan2(-delta.x, -delta.z)
    const ground = Math.sqrt(delta.x * delta.x + delta.z * delta.z)
    const pitch = Math.atan2(delta.y, ground)
    return this.look(yaw, pitch)
  }

  /** Returns true once per look() call — used to set hasLook on the wire. */
  consumeLookDirty () {
    const dirty = this._lookDirty
    this._lookDirty = false
    return dirty
  }

  blockAt (pos) {
    return this.world.getBlock(pos.floored ? pos.floored() : new Vec3(Math.floor(pos.x), Math.floor(pos.y), Math.floor(pos.z)))
  }

  blockAtCursor (maxDistance = 256) {
    if (typeof this.world.raycast !== 'function') return null
    const eyes = this.entity.position.offset(0, 1.62, 0)
    const yaw = this.entity.yaw
    const pitch = this.entity.pitch
    const dir = new Vec3(-Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch), -Math.cos(yaw) * Math.cos(pitch))
    return this.world.raycast(eyes, dir, maxDistance)
  }
}

module.exports = function createBrainBot (opts) {
  return new BrainBot(opts)
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/brain-bot.test.js`
Expected: PASS (6 tests). Known risk: the pathfinder-load test may surface a missing bot property used by `createPlugin` at import time. If so, add the property to the class with a sensible inert value (pattern above) — each hole is a one-line stub, and the test defines done.

- [ ] **Step 5: Commit**

```bash
git add tools/path-server/lib/brain-bot.js tools/path-server/test/brain-bot.test.js
git commit -m "feat(brain): real bot object with blockAt/blockAtCursor/look — replaces Proxy, un-shadows physicsUtil"
```

---

### Task 4: Real physics loop with corrections

**Files:**
- Create: `tools/path-server/lib/physics-loop.js`
- Test: `tools/path-server/test/physics-loop.test.js`

**Interfaces:**
- Consumes: `bot` (Task 3), `world` (Task 2 `WorldSync`).
- Produces: `createPhysicsLoop(bot, world) -> { tick(), correct(state), forceSnap() }`.
  - `tick()`: emits `physicsTickBegin` (executors update controls in their listeners), steps prismarine-physics once with the current `bot.controlState`, writes the result back to `bot.entity`, then emits `physicsTick` (movementExecutor waits resolve on this — the old server never emitted it, which would hang execution forever).
  - `correct(state)`: `state = {x,y,z,vx,vy,vz,onGround,isInWater}` from Java. Snaps the brain's predicted position/velocity **only** when prediction has diverged beyond `SNAP_DIST = 0.2` blocks (or when a snap was forced), mirroring how mineflayer treats authoritative server positions. Small deviations are left to the exact physics model.
  - `forceSnap()`: next `correct()` snaps unconditionally — called on `goto` so each navigation starts from an authoritative anchor.

- [ ] **Step 1: Write the failing test**

`tools/path-server/test/physics-loop.test.js`:

```js
const test = require('node:test')
const assert = require('node:assert')
const createBrainWorld = require('../lib/brain-world')
const createBrainBot = require('../lib/brain-bot')
const createPhysicsLoop = require('../lib/physics-loop')

function rig () {
  const bw = createBrainWorld('1.8.9')
  // 7x7 stone floor at y=63 around origin
  for (let x = -3; x <= 3; x++) for (let z = -3; z <= 3; z++) bw.setBlockStateId(x, 63, z, 1 << 4)
  const bot = createBrainBot({ version: '1.8.9', world: bw.world })
  const loop = createPhysicsLoop(bot, bw.world)
  return { bw, bot, loop }
}

test('falls under gravity and lands on the floor', () => {
  const { bot, loop } = rig()
  bot.entity.position.set(0.5, 70, 0.5)
  bot.entity.onGround = false
  for (let i = 0; i < 60; i++) loop.tick()
  assert.strictEqual(bot.entity.onGround, true)
  assert.ok(Math.abs(bot.entity.position.y - 64) < 1e-6, `y was ${bot.entity.position.y}`)
})

test('jump control produces vanilla 0.42 jump velocity', () => {
  const { bot, loop } = rig()
  bot.entity.position.set(0.5, 64, 0.5)
  bot.entity.onGround = true
  bot.setControlState('jump', true)
  loop.tick()
  assert.ok(bot.entity.velocity.y > 0.41 && bot.entity.velocity.y < 0.43, `vy was ${bot.entity.velocity.y}`)
})

test('forward at mf yaw 0 walks toward -z', () => {
  const { bot, loop } = rig()
  bot.entity.position.set(0.5, 64, 0.5)
  bot.entity.onGround = true
  bot.look(0, 0)
  bot.setControlState('forward', true)
  for (let i = 0; i < 20; i++) loop.tick()
  assert.ok(bot.entity.position.z < 0.4, `z was ${bot.entity.position.z}`)
})

test('emits physicsTickBegin before physicsTick every tick', () => {
  const { bot, loop } = rig()
  const order = []
  bot.on('physicsTickBegin', () => order.push('begin'))
  bot.on('physicsTick', () => order.push('tick'))
  loop.tick(); loop.tick()
  assert.deepStrictEqual(order, ['begin', 'tick', 'begin', 'tick'])
})

test('correct() ignores small drift, snaps on divergence or force', () => {
  const { bot, loop } = rig()
  bot.entity.position.set(0.5, 64, 0.5)
  loop.correct({ x: 0.55, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, onGround: true, isInWater: false })
  assert.ok(Math.abs(bot.entity.position.x - 0.5) < 1e-9, 'small drift must not snap')
  loop.correct({ x: 3.5, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, onGround: true, isInWater: false })
  assert.ok(Math.abs(bot.entity.position.x - 3.5) < 1e-9, 'large divergence must snap')
  loop.forceSnap()
  loop.correct({ x: 3.6, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, onGround: true, isInWater: false })
  assert.ok(Math.abs(bot.entity.position.x - 3.6) < 1e-9, 'forced snap must apply')
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/physics-loop.test.js`
Expected: FAIL — `Cannot find module '../lib/physics-loop'`

- [ ] **Step 3: Write the implementation**

`tools/path-server/lib/physics-loop.js`:

```js
// Self-simulating physics: the brain predicts its own player state each tick
// with real prismarine-physics (vanilla-exact for 1.8.9), exactly like genuine
// mineflayer. Java's streamed state is a correction signal — the role server
// position packets play for mineflayer — so model error cannot accumulate.
const { Physics, PlayerState } = require('prismarine-physics')

const SNAP_DIST_SQ = 0.2 * 0.2

module.exports = function createPhysicsLoop (bot, world) {
  const physics = Physics(bot.registry, world)
  let snapForced = false

  function tick () {
    bot.emit('physicsTickBegin')
    const state = new PlayerState(bot, bot.controlState)
    physics.simulatePlayer(state, world)
    state.apply(bot)
    bot.emit('physicsTick')
  }

  function correct (s) {
    const p = bot.entity.position
    const dx = s.x - p.x
    const dy = s.y - p.y
    const dz = s.z - p.z
    if (snapForced || dx * dx + dy * dy + dz * dz > SNAP_DIST_SQ) {
      snapForced = false
      p.set(s.x, s.y, s.z)
      bot.entity.velocity.set(s.vx || 0, s.vy || 0, s.vz || 0)
      bot.entity.onGround = s.onGround !== false
      bot.entity.isInWater = !!s.isInWater
    }
  }

  function forceSnap () { snapForced = true }

  return { tick, correct, forceSnap }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/physics-loop.test.js`
Expected: PASS (5 tests). If `PlayerState` construction throws on a missing bot field, add that field to `BrainBot` in `lib/brain-bot.js` with mineflayer's spawn-time default (empty/zero/false) and re-run — do not stub physics.

- [ ] **Step 5: Commit**

```bash
git add tools/path-server/lib/physics-loop.js tools/path-server/test/physics-loop.test.js
git commit -m "feat(brain): real prismarine-physics loop with correction snapping + physicsTick emission"
```

---

### Task 5: Session + server rewrite (protocol with blocks batch, hasLook, controls from real state)

**Files:**
- Create: `tools/path-server/lib/session.js`
- Rewrite: `tools/path-server/path-server.js`
- Test: `tools/path-server/test/session.test.js`

**Interfaces:**
- Consumes: Tasks 1–4 modules.
- Produces:
  - `createSession({ socket, version }) -> { close() }` — owns one bot+world+pathfinder+50ms tick loop for one TCP client.
  - Wire protocol Java→Node: `{"type":"state",x,y,z,vx,vy,vz,yaw,pitch,onGround,isInWater}` (yaw/pitch in MC degrees), `{"type":"block",x,y,z,stateId}`, `{"type":"blocks","data":[[x,y,z,stateId],...]}` (**new — previously unhandled**), `{"type":"goto",x,y,z}`, `{"type":"stop"}`.
  - Node→Java: `{"type":"controls",forward,back,left,right,jump,sprint,sneak,yaw,pitch,hasLook}` — yaw/pitch in MC degrees, `hasLook` true only on ticks where the brain called look() (**replaces the yaw!=0 sentinel**); `{"type":"path",...}` and `{"type":"status",msg}` unchanged from the old server. Task 7/8's Java code consumes exactly these fields.

- [ ] **Step 1: Write the failing test**

`tools/path-server/test/session.test.js`:

```js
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
    const lines = buf.split('\n')
    buf = lines.pop()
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
    messages,
    waitFor: (pred, ms) => new Promise((resolve, reject) => {
      const found = messages.find(pred)
      if (found) return resolve(found)
      const t = setTimeout(() => reject(new Error('timeout waiting for message')), ms)
      waiters.push({ pred, resolve: (m) => { clearTimeout(t); resolve(m) } })
    })
  }
}

test('session handles blocks batch, state, and streams controls with hasLook', async () => {
  const server = startServer(0) // ephemeral port
  await once(server, 'listening')
  const port = server.address().port
  const c = client(port)
  await once(c.socket, 'connect')

  const floor = []
  for (let x = -5; x <= 8; x++) for (let z = -5; z <= 5; z++) floor.push([x, 63, z, 1 << 4])
  c.send({ type: 'blocks', data: floor })
  c.send({ type: 'state', x: 0.5, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, yaw: 0, pitch: 0, onGround: true, isInWater: false })

  const controls = await c.waitFor((m) => m.type === 'controls', 2000)
  assert.strictEqual(typeof controls.forward, 'boolean')
  assert.strictEqual(typeof controls.hasLook, 'boolean')

  c.socket.destroy()
  await new Promise((resolve) => server.close(resolve))
})

test('goto on a flat floor produces a path and eventually forward controls', async () => {
  const server = startServer(0)
  await once(server, 'listening')
  const port = server.address().port
  const c = client(port)
  await once(c.socket, 'connect')

  const floor = []
  for (let x = -5; x <= 10; x++) for (let z = -5; z <= 5; z++) floor.push([x, 63, z, 1 << 4])
  c.send({ type: 'blocks', data: floor })
  c.send({ type: 'state', x: 0.5, y: 64, z: 0.5, vx: 0, vy: 0, vz: 0, yaw: 0, pitch: 0, onGround: true, isInWater: false })
  c.send({ type: 'goto', x: 6, y: 64, z: 0 })

  const path = await c.waitFor((m) => m.type === 'path', 15000)
  assert.ok(Array.isArray(path.moves) && path.moves.length >= 1, 'path should contain moves')
  const fwd = await c.waitFor((m) => m.type === 'controls' && m.forward === true, 10000)
  assert.ok(fwd, 'brain should press forward to walk the path')

  c.socket.destroy()
  await new Promise((resolve) => server.close(resolve))
})
```

- [ ] **Step 2: Run test to verify it fails**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/session.test.js`
Expected: FAIL — `startServer is not a function` (old path-server.js starts listening at import and exports nothing)

- [ ] **Step 3: Write the implementation**

`tools/path-server/lib/session.js`:

```js
// One TCP client = one Session: its own bot, world, pathfinder, physics loop,
// and 50ms tick. (Fleet mode with a shared world is a follow-up plan.)
const createBrainWorld = require('./brain-world')
const createBrainBot = require('./brain-bot')
const createPhysicsLoop = require('./physics-loop')
const { fromNotchianYaw, fromNotchianPitch, toNotchianYaw, toNotchianPitch } = require('./conversions')

const TICK_MS = 50

module.exports = function createSession ({ socket, version }) {
  const brainWorld = createBrainWorld(version)
  const bot = createBrainBot({ version, world: brainWorld.world })

  const utilPlugin = require('@nxg-org/mineflayer-util-plugin')
  bot.loadPlugin(utilPlugin.default || utilPlugin)
  const mcpf = require('@nxg-org/mineflayer-pathfinder')
  bot.loadPlugin(mcpf.createPlugin())
  const { GoalBlock } = mcpf.goals
  const pf = bot.pathfinder

  const physicsLoop = createPhysicsLoop(bot, brainWorld.world)

  function send (msg) {
    if (socket.destroyed) return
    try { socket.write(JSON.stringify(msg) + '\n') } catch (_) {}
  }

  bot.on('pathGenerated', (result) => {
    const moves = result.path.map((m) => ({
      type: m.moveType?.constructor?.name || '?',
      entry: [m.entryPos?.x, m.entryPos?.y, m.entryPos?.z],
      exit: [m.exitPos?.x, m.exitPos?.y, m.exitPos?.z],
      cost: m.cost
    }))
    console.log(`[brain] PATH: ${moves.length} moves (${result.calcTime?.toFixed(1)}ms, ${result.status})`)
    send({ type: 'path', status: result.status, calcTime: result.calcTime, visitedNodes: result.visitedNodes, generatedNodes: result.generatedNodes, moves })
  })

  function handleMessage (msg) {
    switch (msg.type) {
      case 'state':
        physicsLoop.correct(msg)
        break
      case 'block':
        brainWorld.setBlockStateId(msg.x, msg.y, msg.z, msg.stateId)
        break
      case 'blocks':
        brainWorld.applyBatch(msg.data || [])
        break
      case 'goto':
        console.log(`[brain] GOTO (${msg.x}, ${msg.y}, ${msg.z})`)
        physicsLoop.forceSnap()
        bot.clearControlStates()
        pf.goto(new GoalBlock(msg.x, msg.y, msg.z))
          .then(() => send({ type: 'status', msg: 'Goal reached!' }))
          .catch((err) => send({ type: 'status', msg: 'Goto failed: ' + err.message }))
        break
      case 'stop':
        try { pf.cancel() } catch (_) {}
        bot.clearControlStates()
        break
    }
  }

  let buf = ''
  socket.on('data', (data) => {
    buf += data.toString()
    const lines = buf.split('\n')
    buf = lines.pop()
    for (const line of lines) {
      if (!line.trim()) continue
      try { handleMessage(JSON.parse(line)) } catch (e) { console.error('[brain] bad message:', line) }
    }
  })

  const tickInterval = setInterval(() => {
    physicsLoop.tick()
    const c = bot.controlState
    send({
      type: 'controls',
      forward: c.forward, back: c.back, left: c.left, right: c.right,
      jump: c.jump, sprint: c.sprint, sneak: c.sneak,
      yaw: toNotchianYaw(bot.entity.yaw),
      pitch: toNotchianPitch(bot.entity.pitch),
      hasLook: bot.consumeLookDirty()
    })
  }, TICK_MS)

  function close () {
    clearInterval(tickInterval)
    try { pf.cancel() } catch (_) {}
    bot.clearControlStates()
  }
  socket.on('close', close)
  socket.on('error', close)

  return { close }
}
```

New `tools/path-server/path-server.js` (full replacement):

```js
/**
 * DinoPath Brain Server — headless mineflayer pathfinder (Cut B).
 * Java mod = body (world + state in, controls out). This process = brain.
 * See docs/BACKLOG.md and lib/ modules for the architecture.
 */
const net = require('net')
const createSession = require('./lib/session')

const VERSION = '1.8.9'

function startServer (port) {
  let active = null
  const server = net.createServer((socket) => {
    if (active) active.close()
    console.log('[brain] Java mod connected')
    active = createSession({ socket, version: VERSION })
    socket.on('close', () => { console.log('[brain] Java mod disconnected') })
  })
  server.listen(port, '127.0.0.1')
  return server
}

module.exports = { startServer }

if (require.main === module) {
  const port = parseInt(process.argv[2]) || 25570
  const server = startServer(port)
  server.on('listening', () => console.log(`[brain] Listening on 127.0.0.1:${port}`))
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/session.test.js`
Expected: PASS (2 tests). The second test is the brain's first-ever complete think-act cycle: if the `path` message times out, debug the pathfinder setup (Tasks 2–4 must all be green first); if `path` arrives but `forward` never goes true, debug executor event wiring (`physicsTickBegin`/`physicsTick` order, Task 4).

- [ ] **Step 5: Run the full brain test suite**

Run: `NODE_PATH=../../../mcpf-src/node_modules node --test test/`
Expected: all tests from Tasks 1–5 PASS.

- [ ] **Step 6: Commit**

```bash
git add tools/path-server/lib/session.js tools/path-server/path-server.js tools/path-server/test/session.test.js
git commit -m "feat(brain): session rewrite — blocks batch, hasLook protocol, controls from real predicted state"
```

---

### Task 6: Java world snapshot (chunk-section walk)

**Files:**
- Create: `src/main/java/com/dino/bridge/WorldSnapshot.java`

**Interfaces:**
- Consumes: `PathBridge.sendBlocks(int[][])` (exists at `PathBridge.java:153`, previously had no callers; wire format `{"type":"blocks","data":[[x,y,z,stateId],...]}` now handled by Task 5).
- Produces: `WorldSnapshot.snapshotLoadedChunks(PathBridge bridge, int radiusChunks) -> int` (blocks sent) and `WorldSnapshot.snapshotChunk(PathBridge bridge, Chunk chunk) -> int`. Task 7 wires the triggers.
- Context: 1.8.9 chunk sections store the **global-palette state id** (`id << 4 | meta`) directly in `ExtendedBlockStorage.getData()` (`char[4096]`, index `y<<8 | z<<4 | x`) — the exact encoding `WorldMixin` already sends and the brain now decodes. Batches are sent per section (≤4096 entries) to keep JSON lines small.

- [ ] **Step 1: Write the implementation**

(Client-coupled Minecraft code — no unit test; verified by compile here and live smoke in Task 8.)

`src/main/java/com/dino/bridge/WorldSnapshot.java`:

```java
package com.dino.bridge;

import net.minecraft.client.Minecraft;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.ArrayList;
import java.util.List;

/**
 * Streams the client's 1.8.9 view of the world to the brain.
 *
 * <p>1.8.9 sections hold global-palette state ids (id<<4|meta) directly in
 * {@code getData()} — the same encoding WorldMixin sends for deltas, so the
 * brain decodes both with one code path.</p>
 */
public final class WorldSnapshot {

    private WorldSnapshot() {}

    /** Walk loaded chunks in a radius around the player and send all non-air blocks. */
    public static int snapshotLoadedChunks(PathBridge bridge, int radiusChunks) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null || bridge == null || !bridge.isConnected()) return 0;
        int pcx = ((int) Math.floor(mc.thePlayer.posX)) >> 4;
        int pcz = ((int) Math.floor(mc.thePlayer.posZ)) >> 4;
        int sent = 0;
        for (int cx = pcx - radiusChunks; cx <= pcx + radiusChunks; cx++) {
            for (int cz = pcz - radiusChunks; cz <= pcz + radiusChunks; cz++) {
                Chunk chunk = mc.theWorld.getChunkFromChunkCoords(cx, cz);
                if (chunk == null || chunk.isEmpty()) continue;
                sent += snapshotChunk(bridge, chunk);
            }
        }
        return sent;
    }

    /** Send every non-air block of one chunk, batched per 16x16x16 section. */
    public static int snapshotChunk(PathBridge bridge, Chunk chunk) {
        if (bridge == null || !bridge.isConnected()) return 0;
        int baseX = chunk.xPosition << 4;
        int baseZ = chunk.zPosition << 4;
        int total = 0;
        for (ExtendedBlockStorage section : chunk.getBlockStorageArray()) {
            if (section == null) continue;
            char[] data = section.getData();
            int baseY = section.getYLocation();
            List<int[]> batch = new ArrayList<int[]>();
            for (int i = 0; i < data.length; i++) {
                int stateId = data[i];
                if (stateId == 0) continue;
                int x = i & 15;
                int z = (i >> 4) & 15;
                int y = (i >> 8) & 15;
                batch.add(new int[]{ baseX + x, baseY + y, baseZ + z, stateId });
            }
            if (!batch.isEmpty()) {
                bridge.sendBlocks(batch.toArray(new int[0][]));
                total += batch.size();
            }
        }
        return total;
    }
}
```

- [ ] **Step 2: Compile**

Run: `JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot" ./gradlew compileJava`
Expected: `BUILD SUCCESSFUL`. If an MCP name differs (`getBlockStorageArray`/`getData`/`getYLocation`), check the vendored MC source under the ForgeGradle cache for the 1.8.9 name and use it — the data layout (char[4096] of state ids) is fixed.

- [ ] **Step 3: Commit**

```bash
git add src/main/java/com/dino/bridge/WorldSnapshot.java
git commit -m "feat(bridge): world snapshot — per-section batch stream of the client's 1.8.9 view"
```

---

### Task 7: Java lifecycle — reconnect, fallback, hasLook, snapshot triggers

**Files:**
- Modify: `src/main/java/com/dino/bridge/PathBridge.java` (reader-exit handling, `onDisconnect`, `getHasLook()`)
- Modify: `src/main/java/com/dino/DinoPathMod.java` (drop `brainMode` latch, retry connect, snapshot trigger, hasLook apply)

**Interfaces:**
- Consumes: `WorldSnapshot` (Task 6); `controls` message with `hasLook` (Task 5).
- Produces (used by smoke test + future fleet plan): `PathBridge.setOnDisconnect(Runnable)`; `PathBridge.getHasLook() -> boolean`; connection state that **self-heals** — `connected` goes false when the reader thread exits, and `DinoPathMod` retries `connect()` every 100 ticks (~5s), falling back to the Java `ThePathfinder` whenever the brain is unreachable and returning to brain control when it comes back.

- [ ] **Step 1: PathBridge — clear connected on reader exit + disconnect callback + hasLook**

In `PathBridge.java`, add a field and setter next to `messageHandler` (around line 52):

```java
    /** Called on the reader thread when the connection drops. */
    private volatile Runnable onDisconnect;

    public void setOnDisconnect(Runnable r) { this.onDisconnect = r; }
```

Replace the reader thread body (currently `PathBridge.java:88-104`) so the connection state clears when the stream ends:

```java
            readerThread = new Thread(() -> {
                try (BufferedReader in = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), "UTF-8"))) {
                    String line;
                    while (connected && (line = in.readLine()) != null) {
                        if (line.trim().isEmpty()) continue;
                        try {
                            JsonObject msg = GSON.fromJson(line, JsonObject.class);
                            inboundQueue.offer(msg);
                        } catch (Exception e) {
                            System.err.println("[bridge] Bad message from brain: " + line);
                        }
                    }
                } catch (IOException e) {
                    if (connected) System.err.println("[bridge] Reader thread error: " + e.getMessage());
                } finally {
                    boolean wasConnected = connected;
                    connected = false;
                    if (wasConnected) {
                        System.err.println("[bridge] Brain connection lost");
                        Runnable cb = onDisconnect;
                        if (cb != null) cb.run();
                    }
                }
            }, "PathBridge-Reader");
```

Add next to `getTargetPitch()` (around line 228):

```java
    /** True only on ticks where the brain issued a look (replaces the yaw!=0 sentinel). */
    public boolean getHasLook() {
        JsonObject c = latestControls;
        return c != null && c.has("hasLook") && c.get("hasLook").getAsBoolean();
    }
```

- [ ] **Step 2: DinoPathMod — self-healing brain mode**

In `DinoPathMod.java`:

Replace the two static fields `brainMode`/`activeBridge` declarations with:

```java
    /** Active bridge instance; brain drives movement whenever it is connected. */
    private static PathBridge activeBridge = null;

    /** Whether the initial world snapshot has been sent for this connection. */
    private static boolean snapshotSent = false;

    /** Tick counter for reconnect back-off. */
    private static int reconnectTicker = 0;
```

In `startBrainServer()`, replace the block after `bridge.connect();` (the `activeBridge = bridge; ... else { ... falling back ... }` section) with:

```java
            bridge.setOnDisconnect(() -> {
                snapshotSent = false;
                if (bot != null) bot.clearControls();
            });
            bridge.connect();
            activeBridge = bridge;
            PathBridge.setInstance(bridge);
            if (bridge.isConnected()) {
                System.out.println("[dinopath] Brain mode ACTIVE — Node pathfinder controlling movement");
            } else {
                System.err.println("[dinopath] Brain not reachable yet — will retry every ~5s; Java pathfinder active meanwhile");
            }
```

Replace `onClientTick` body:

```java
    @SubscribeEvent
    public void onClientTick(ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (activeBridge != null && !activeBridge.isConnected()) {
            if (++reconnectTicker >= 100) {   // ~5s
                reconnectTicker = 0;
                activeBridge.connect();
            }
        }
        if (activeBridge != null && activeBridge.isConnected()) {
            brainTick();
        } else if (pathfinder != null) {
            pathfinder.onClientTick();
        }
    }
```

In `brainTick()`, insert the snapshot trigger right after the `player == null` guard:

```java
        if (!snapshotSent) {
            int sent = com.dino.bridge.WorldSnapshot.snapshotLoadedChunks(activeBridge, 8);
            if (sent > 0) {
                snapshotSent = true;
                System.out.println("[dinopath] World snapshot sent: " + sent + " blocks");
            }
        }
```

And replace the look-apply block at the end of `brainTick()` (the `if (targetYaw != 0 || targetPitch != 0)` sentinel) with:

```java
        if (activeBridge.getHasLook()) {
            player.rotationYaw = activeBridge.getTargetYaw();
            player.rotationPitch = activeBridge.getTargetPitch();
        }
```

Also update `brainGoto`/`brainStop` to the latch-free condition:

```java
    public static void brainGoto(int x, int y, int z) {
        if (activeBridge != null && activeBridge.isConnected()) activeBridge.sendGoto(x, y, z);
    }

    public static void brainStop() {
        if (activeBridge != null && activeBridge.isConnected()) activeBridge.sendStop();
    }
```

Note: `bot.clearControls()` — check `BotProxy` for the existing control-clearing method name (it exposes `setControl(name, value)`; if no bulk clear exists, add one that sets all seven controls false):

```java
    /** Release all movement keys (called when the brain connection drops). */
    public void clearControls() {
        for (String name : new String[]{"forward", "back", "left", "right", "jump", "sprint", "sneak"}) {
            setControl(name, false);
        }
    }
```

- [ ] **Step 3: Compile**

Run: `JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-8.0.482.8-hotspot" ./gradlew compileJava`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 4: Commit**

```bash
git add src/main/java/com/dino/bridge/PathBridge.java src/main/java/com/dino/DinoPathMod.java src/main/java/com/dino/compat/BotProxy.java
git commit -m "feat(bridge): self-healing brain connection — reconnect, fallback, hasLook, snapshot trigger"
```

---

### Task 8: Live smoke test on the test server

**Files:** none (verification only; fix-forward commits if issues found).

**Interfaces:** Consumes everything above.

- [ ] **Step 1: Start the brain + client**

From `tools/path-server/`: run `launch.bat` (starts the brain on 25570, then `gradlew runClient`). Watch the brain console for `[brain] Listening on 127.0.0.1:25570`.
Note: the mod also spawns its own brain on a username-hashed port and connects there — both paths work; the log line `[brain:<port>] Java mod connected` tells you which port won.

- [ ] **Step 2: Start the test server and join**

Start the Paper server in `~/javabots/test_server_ac` (its usual start script; ViaRewind lets the 1.8.9 client in). In the client: Multiplayer → `localhost:25565`.
Expected in the game log within ~5s of joining: `[dinopath] World snapshot sent: <N> blocks` with N in the tens/hundreds of thousands.

- [ ] **Step 3: Coordinate goto**

Stand somewhere open, note coords (F3), pick a target ~10 blocks away on walkable ground: `/goto <x> <y> <z>`.
Expected: chat shows `[Brain] PATH: <n> moves, <t>ms (success)` (n ≥ 1), the bot walks there, then `[Brain] Goal reached!`.

- [ ] **Step 4: Delta + entity goto**

Place obsidian in the bot's path (creative), repeat a `/goto` across it — the brain must path over/around the new block (WorldMixin delta stream). Then `/goto <YourOtherPlayerName>` for the entity-targeting path.
Expected: both navigations succeed.

- [ ] **Step 5: Kill-and-recover**

Kill the Node brain process mid-navigation.
Expected: movement keys release (no stuck walking), log shows `[bridge] Brain connection lost`, and the Java `ThePathfinder` handles a new `/goto`. Restart the brain: within ~5s the log shows a reconnect, a fresh `World snapshot sent`, and the next `/goto` is brain-driven again.

- [ ] **Step 6: Record results**

Append a `## Verified` section with date + observations to `docs/BACKLOG.md` (checklist items 1–4, 6, 8 done), commit:

```bash
git add docs/BACKLOG.md
git commit -m "docs: brain bring-up verified live — record smoke results"
```

---

## Out of scope (follow-up plans)

- **Fleet/session sharing** (BACKLOG item 5): standalone brain service, `hello` handshake, N sessions over one shared world, per-session `CacheSyncWorld` fanout, worker sharding.
- **Pre-seed map dumps** (BACKLOG item 7): per-map one-time client dump + brain preload.
- **Rotation smoothing** (AC-friendliness): brain-side interpolated look instead of direct apply.
