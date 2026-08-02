"use strict"

const { performance } = require("node:perf_hooks")
const { setImmediate: yieldImmediate } = require("node:timers/promises")
const { MinHeap } = require("./min-heap")
const { DinoPathError } = require("./faults")
const {
  descriptorForState,
  UNKNOWN
} = require("./block-registry")

const WALK_COST = 3.564
const SWIM_COST = 9.091
const CLIMB_UP_COST = 8.511
const CLIMB_DOWN_COST = 6.667
const BREAK_BLOCK_COST = 20
const BRIDGE_COST = 14
const TOWER_COST = 16
const MAX_MUTATION_DEPTH = 16
const MAX_DIAGONAL_PARKOUR_TRAVEL = Math.sqrt(18) + 1e-7
const FALLING_BLOCK_IDS = new Set([12, 13, 145])
const UNSAFE_SUPPORT_BLOCK_IDS = new Set([
  8, 9, 10, 11, 12, 13, 46, 51, 52, 79, 81, 97, 122, 145, 165
])
const EXCLUDED_BREAK_BLOCK_IDS = new Set([

  7, 34, 36, 90, 119, 120, 137, 166,


  23, 25, 26, 29, 33, 54, 58, 61, 62, 64, 68, 69, 71, 77,
  84, 92, 93, 94, 96, 107, 116, 117, 118, 130, 138, 140, 143,
  145, 146, 149, 150, 154, 158, 176, 177,

  12, 13, 46, 51, 52, 79, 81, 97, 122, 165
])
const OVERLAY_MUTATORS = new Set(["set", "delete", "clear"])

function immutableOverlay (entries = []) {
  const map = new Map(entries)
  return new Proxy(map, {
    get (target, property) {
      if (OVERLAY_MUTATORS.has(property)) {
        return () => {
          throw new TypeError("virtual world overlays are immutable")
        }
      }
      const value = Reflect.get(target, property, target)
      return typeof value === "function" ? value.bind(target) : value
    }
  })
}

const EMPTY_OVERLAY = immutableOverlay()

function blockPositionKey (x, y, z) {
  return `${x},${y},${z}`
}

function overlaySignature (overlay) {
  if (!(overlay instanceof Map) || overlay.size === 0) return "-"
  return [...overlay.entries()]
    .sort(([left], [right]) => left.localeCompare(right))
    .map(([key, stateId]) => `${key}=${stateId}`)
    .join(";")
}

function virtualWorldView (world, overlay) {
  if (!(overlay instanceof Map) || overlay.size === 0) return world
  const view = Object.create(world)
  Object.defineProperty(view, "getStateId", {
    enumerable: false,
    value: (x, y, z) => {
      const liveState = world.getStateId(x, y, z)
      if (liveState === null) return null
      const key = blockPositionKey(x, y, z)
      return overlay.has(key) ? overlay.get(key) : liveState
    }
  })
  return Object.freeze(view)
}
const DEFAULT_TRAVERSAL_OPTIONS = Object.freeze({
  allowParkour: false,
  allowNeo: false,
  allowSwim: false,
  allowClimb: false,
  allowBreak: false,
  allowPlace: false,
  allowBridge: false,
  allowTower: false,
  allowSprintJump: false,
  scaffoldCount: 0,
  scaffoldStateId: 0
})
const BOOLEAN_OPTION_NAMES = Object.freeze(
  Object.keys(DEFAULT_TRAVERSAL_OPTIONS).filter((name) => name.startsWith("allow"))
)
const CARDINAL_DIRS = Object.freeze([
  Object.freeze([-1, 0]),
  Object.freeze([1, 0]),
  Object.freeze([0, -1]),
  Object.freeze([0, 1])
])
const DIAGONAL_DIRS = Object.freeze([
  Object.freeze([-1, -1]),
  Object.freeze([-1, 1]),
  Object.freeze([1, -1]),
  Object.freeze([1, 1])
])

const DEFAULT_LIMITS = Object.freeze({
  timeoutMs: 3000,
  maxNodes: 100000,
  maxRadius: -1,
  maxDrop: 24,
  maxCardinalGap: 5,
  yieldEvery: 256
})

const MIN_HEALTH_AFTER_FALL = 4

function quantizeY (value) {
  return Math.round(value * 16) / 16
}

function nodeKey (
  x,
  y,
  z,
  signature = "-",
  scaffoldRemaining = 0,
  mutationDepth = 0,
  fallDamage = 0
) {
  return `${x},${Math.round(y * 16)},${z}|${scaffoldRemaining}|${mutationDepth}|${fallDamage}|${signature}`
}

function vector (node) {
  return node.exactEntry
    ? node.exactEntry.slice()
    : [node.x + 0.5, node.y, node.z + 0.5]
}

function normalizeTraversalOptions (supplied = {}) {
  const options = Object.assign({}, DEFAULT_TRAVERSAL_OPTIONS)
  for (const name of BOOLEAN_OPTION_NAMES) options[name] = supplied[name] === true
  if (Number.isSafeInteger(supplied.scaffoldCount) && supplied.scaffoldCount >= 0) {
    options.scaffoldCount = supplied.scaffoldCount
  }
  if (Number.isSafeInteger(supplied.scaffoldStateId) &&
      supplied.scaffoldStateId >= 0) {
    options.scaffoldStateId = supplied.scaffoldStateId
  }
  return options
}

function endpointKey (position) {
  return [
    Math.floor(position[0]) * 16 + 8,
    Math.round(position[1] * 16),
    Math.floor(position[2]) * 16 + 8
  ].join(",")
}

function edgeKey (kind, entry, exit, side = null) {
  return `${kind}|${endpointKey(entry)}|${endpointKey(exit)}|${side ?? "null"}`
}

function avoidedEdgeSet (avoid = []) {
  const set = new Set()
  if (!Array.isArray(avoid)) return set
  for (const edge of avoid) {
    if (!edge || !Array.isArray(edge.entry) || !Array.isArray(edge.exit)) continue
    set.add(edgeKey(edge.kind, edge.entry, edge.exit, edge.side))
  }
  return set
}

function traversalContext (state = {}, options = {}, avoid = []) {
  const normalizedOptions = normalizeTraversalOptions(options)
  const health = Number.isFinite(state.health)
    ? Math.max(0, state.health)
    : 20
  return {
    options: normalizedOptions,
    canSprint: state.foodLevel === undefined || state.foodLevel > 6,
    fallDamageBudget: Math.max(0, Math.floor(health - MIN_HEALTH_AFTER_FALL)),
    avoided: avoidedEdgeSet(avoid),
    safeScaffold: isSafeScaffoldState(normalizedOptions.scaffoldStateId)
  }
}

function fullCubeDescriptor (descriptor) {
  return descriptor !== null &&
    descriptor !== UNKNOWN &&
    !descriptor.hazard &&
    !descriptor.liquid &&
    !descriptor.climbable &&
    descriptor.shapes.some((shape) =>
      shape[0] === 0 &&
      shape[1] === 0 &&
      shape[2] === 0 &&
      shape[3] === 1 &&
      shape[4] === 1 &&
      shape[5] === 1
    )
}

function isSafeScaffoldState (stateId) {
  return Number.isSafeInteger(stateId) &&
    stateId > 0 &&
    fullCubeDescriptor(descriptorForState(stateId))
}

function virtualStateForNode (current, traversal) {
  const overlay = current.overlay instanceof Map
    ? current.overlay
    : EMPTY_OVERLAY
  return {
    overlay,
    signature: typeof current.overlaySignature === "string"
      ? current.overlaySignature
      : overlaySignature(overlay),
    scaffoldRemaining: Number.isSafeInteger(current.scaffoldRemaining)
      ? current.scaffoldRemaining
      : traversal.options.scaffoldCount,
    mutationDepth: Number.isSafeInteger(current.mutationDepth)
      ? current.mutationDepth
      : 0
  }
}

function applyVirtualChanges (
  liveWorld,
  currentVirtual,
  changes,
  scaffoldUsed = 0
) {
  const nextDepth = currentVirtual.mutationDepth + changes.length
  const nextRemaining = currentVirtual.scaffoldRemaining - scaffoldUsed
  if (changes.length === 0 ||
      nextDepth > MAX_MUTATION_DEPTH ||
      nextRemaining < 0) {
    return null
  }

  const mutableOverlay = new Map(currentVirtual.overlay)
  for (const change of changes) {
    const [x, y, z] = change.pos
    const liveState = liveWorld.getStateId(x, y, z)
    if (liveState === null) return null
    const key = blockPositionKey(x, y, z)
    if (change.stateId === liveState) mutableOverlay.delete(key)
    else mutableOverlay.set(key, change.stateId)
  }
  const overlay = immutableOverlay(mutableOverlay)
  return {
    overlay,
    signature: overlaySignature(overlay),
    scaffoldRemaining: nextRemaining,
    mutationDepth: nextDepth
  }
}

function attachVirtualState (move, virtual) {
  move.nextOverlay = virtual.overlay
  move.nextOverlaySignature = virtual.signature
  move.nextScaffoldRemaining = virtual.scaffoldRemaining
  move.nextMutationDepth = virtual.mutationDepth
  return move
}

function inheritVirtualState (move, currentVirtual) {
  if (!(move.nextOverlay instanceof Map)) {
    attachVirtualState(move, currentVirtual)
  }
  return move
}

function action (kind, phase, pos, expectedStateId, resultStateId) {
  return {
    kind,
    phase,
    pos: pos.slice(),
    expectedStateId,
    resultStateId
  }
}

function isAvoided (move, traversal) {
  return traversal.avoided.has(
    edgeKey(move.kind, move.entry, move.exit, move.side ?? null)
  )
}

function distanceXZ (a, b) {
  const dx = a[0] - b[0]
  const dz = a[2] - b[2]
  return Math.sqrt(dx * dx + dz * dz)
}

function heuristic (x, y, z, goal) {
  const dx = goal[0] - x
  const dz = goal[2] - z
  const horizontal = Math.sqrt(dx * dx + dz * dz) * WALK_COST
  // Vertical weighted at full WALK_COST (was 0.5) so the A* actively prefers
  // moves that gain altitude instead of meandering diagonally around a slope.
  // Still admissible since a real climb costs >= WALK_COST per block of height.
  const vertical = Math.max(0, goal[1] - Math.floor(y)) * WALK_COST
  return horizontal + vertical
}

function atGoal (node, goal) {
  return node.x === goal[0] &&
    Math.floor(node.y + 1e-7) === goal[1] &&
    node.z === goal[2]
}

function linearSegmentClear (world, entry, exit, samples = 8) {
  for (let i = 1; i <= samples; i++) {
    const t = i / samples
    const x = entry[0] + (exit[0] - entry[0]) * t
    const y = entry[1] + (exit[1] - entry[1]) * t
    const z = entry[2] + (exit[2] - entry[2]) * t
    if (!world.isAreaClear(x, y, z)) return false
  }
  return true
}

function verticalClear (world, position, targetY) {
  const samples = Math.max(2, Math.ceil(Math.abs(targetY - position[1]) * 8))
  return linearSegmentClear(world, position, [position[0], targetY, position[2]], samples)
}

function segmentClear (world, entry, exit, samples = 8) {
  const deltaY = exit[1] - entry[1]
  if (deltaY > 1e-7) {
    const raised = [entry[0], exit[1], entry[2]]
    return verticalClear(world, entry, exit[1]) &&
      linearSegmentClear(world, raised, exit, samples)
  }
  if (deltaY < -1e-7) {
    const across = [exit[0], entry[1], exit[2]]
    return linearSegmentClear(world, entry, across, samples) &&
      verticalClear(world, across, exit[1])
  }
  return linearSegmentClear(world, entry, exit, samples)

}
function jumpClear (world, entry, exit, samples) {


  return exit[1] > entry[1] + 1e-7
    ? segmentClear(world, entry, exit, samples)
    : world.isArcClear(entry, exit, samples)
}

function dropClear (world, entry, exit) {
  const samples = 12
  const dx = exit[0] - entry[0]
  const dz = exit[2] - entry[2]
  let edgeFraction
  if (Math.abs(dx) > Math.abs(dz)) {
    const launchX = Math.floor(entry[0])
    const clearX = dx > 0 ? launchX + 1.3 : launchX - 0.3
    edgeFraction = (clearX - entry[0]) / dx
  } else {
    const launchZ = Math.floor(entry[2])
    const clearZ = dz > 0 ? launchZ + 1.3 : launchZ - 0.3
    edgeFraction = (clearZ - entry[2]) / dz
  }
  edgeFraction = Math.max(0, Math.min(0.95, edgeFraction))
  for (let i = 1; i <= samples; i++) {
    const t = i / samples


    const fallT = Math.max(0, (t - edgeFraction) / (1 - edgeFraction))
    const x = entry[0] + (exit[0] - entry[0]) * t
    const y = entry[1] + (exit[1] - entry[1]) * fallT
    const z = entry[2] + (exit[2] - entry[2]) * t
    if (!world.isAreaClear(x, y, z)) return false
  }
  return true
}

function fallCost (blocks) {
  let velocity = 0
  let distance = 0
  let ticks = 0
  while (distance < blocks && ticks < 100) {
    velocity = (velocity - 0.08) * 0.98
    distance -= velocity
    ticks++
  }
  return ticks
}

function predictedFallDamage (blocks) {
  return Math.max(0, Math.ceil(blocks - 3))
}

function makeMove (kind, from, x, y, z, cost, side = null) {
  const move = {
    kind,
    entry: vector(from),
    exit: [x + 0.5, quantizeY(y), z + 0.5],
    cost,
    actions: []
  }
  if (kind === "NEO") move.side = side
  return move
}

function normalCardinalNeighbors (world, current, limits, storage, traversal) {
  const entry = vector(current)
  for (const [dx, dz] of CARDINAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    const feetY = world.findStandableSurface(
      x,
      z,
      current.y - limits.maxDrop,
      current.y + 1.25
    )
    if (feetY === null || feetY === undefined) continue

    const y = quantizeY(feetY)
    const deltaY = y - current.y
    const exit = [x + 0.5, y, z + 0.5]

    if (deltaY > 0.600001) {
      if (deltaY > 1.250001 || !jumpClear(world, entry, exit, 12)) continue
      // Lower overhead than the old 5.2 so a straight step-up is cheaper than
      // two diagonal moves (2 * WALK_COST * sqrt(2) ~ 10.08). This makes the A*
      // prefer a direct cardinal climb over diagonal-zigzagging up a slope.
      // Still slightly pricier than a flat WALK since it is a jump.
      storage.push(makeMove("ASCEND", current, x, y, z, 1.5 + WALK_COST))
    } else if (deltaY < -0.600001) {
      const drop = -deltaY
      const accumulatedDamage = Number.isSafeInteger(current.fallDamage)
        ? current.fallDamage
        : 0
      const nextDamage = accumulatedDamage + predictedFallDamage(drop)
      // Drops are intentionally cheap: flat cost regardless of fall distance,
      // and no fall-damage budget gate (no fall damage constraint). This makes
      // the planner prefer dropping over walking around a lip. nextFallDamage is
      // still tracked for consistency but no longer prunes moves.
      if (drop > limits.maxDrop + 1e-7 ||
          !dropClear(world, entry, exit)) continue
      const move = makeMove("DROP", current, x, y, z, 1.0)
      move.nextFallDamage = nextDamage
      storage.push(move)
    } else {
      if (!segmentClear(world, entry, exit)) continue
      storage.push(makeMove("WALK", current, x, y, z, WALK_COST))
    }
  }
}

function supportRecoveryNeighbors (world, current, storage) {
  const entry = vector(current)
  for (const support of current.supportRecovery) {
    const [x, y, z] = support
    const exit = [x + 0.5, quantizeY(y), z + 0.5]
    const kind = x !== current.x && z !== current.z
      ? "DIAGONAL_WALK"
      : "WALK"
    if (!world.isStandableAt(exit[0], exit[1], exit[2])) continue
    if (!segmentClear(world, entry, exit, 12)) continue
    storage.push(makeMove(
      kind,
      current,
      x, y, z,
      Math.max(0.25, distanceXZ(entry, exit)) * WALK_COST
    ))
  }
}

function diagonalNeighbors (world, current, storage) {
  const entry = vector(current)
  for (const [dx, dz] of DIAGONAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    const feetY = world.findStandableSurface(x, z, current.y - 0.6, current.y + 0.6)
    if (feetY === null || feetY === undefined) continue
    const y = quantizeY(feetY)
    const exit = [x + 0.5, y, z + 0.5]


    const sideX = world.findStandableSurface(
      current.x + dx, current.z, current.y - 0.6, current.y + 0.6
    )
    const sideZ = world.findStandableSurface(
      current.x, current.z + dz, current.y - 0.6, current.y + 0.6
    )
    if (sideX === null || sideX === undefined ||
        sideZ === null || sideZ === undefined ||
        Math.abs(sideX - current.y) > 0.600001 ||
        Math.abs(sideZ - current.y) > 0.600001) {
      continue
    }


    if (!segmentClear(world, entry, exit, 12)) continue
    storage.push(makeMove(
      "DIAGONAL_WALK",
      current,
      x,
      y,
      z,
      WALK_COST * Math.SQRT2
    ))
  }
}

function immediateShallowTraversalExists (world, current, dx, dz) {
  const surface = world.findStandableSurface(
    current.x + dx,
    current.z + dz,
    current.y - 3,
    current.y + 1.25
  )
  return surface !== null && surface !== undefined
}

function integerFeetY (current) {
  return Math.abs(current.y - Math.round(current.y)) <= 1e-7
}

function dryLaunchReady (world, current) {
  if (!integerFeetY(current)) return false
  const y = Math.round(current.y)
  const entry = vector(current)
  return world.isFullCube(current.x, y - 1, current.z) &&
    world.isAreaClear(entry[0], y, entry[2])
}

function fullCubeLanding (world, x, y, z) {
  return Number.isInteger(y) &&
    world.isFullCube(x, y - 1, z) &&
    world.isAreaClear(x + 0.5, y, z + 0.5)
}

function landingCandidates (world, current, x, z) {
  const baseY = Math.round(current.y)
  return [baseY, baseY + 1, baseY - 1]
    .filter((y) => fullCubeLanding(world, x, y, z))
}

function cardinalGapNeighbors (world, current, limits, storage, traversal) {
  const entry = vector(current)
  const extendedReady = traversal.options.allowParkour &&
    dryLaunchReady(world, current)
  const maxDistance = extendedReady && traversal.canSprint
    ? Math.min(5, limits.maxCardinalGap)
    : Math.min(2, limits.maxCardinalGap)

  for (const [dx, dz] of CARDINAL_DIRS) {
    if (immediateShallowTraversalExists(world, current, dx, dz)) continue

    for (let distance = 2; distance <= maxDistance; distance++) {
      const x = current.x + dx * distance
      const z = current.z + dz * distance
      let candidates
      if (distance === 2) {
        const feetY = world.findStandableSurface(
          x, z, current.y - 1.25, current.y + 1.0
        )
        candidates = feetY === null || feetY === undefined
          ? []
          : [quantizeY(feetY)]
      } else {
        candidates = landingCandidates(world, current, x, z)
      }
      for (const y of candidates) {
        const exit = [x + 0.5, y, z + 0.5]
        if (!jumpClear(world, entry, exit, Math.max(16, distance * 8))) continue
        storage.push(makeMove(
          "GAP_JUMP",
          current,
          x,
          y,
          z,
          5.2 + distanceXZ(entry, exit) * WALK_COST
        ))
      }
    }
  }
}

const DIAGONAL_PARKOUR_OFFSETS = Object.freeze([
  Object.freeze([1, 2]),
  Object.freeze([2, 1]),
  Object.freeze([2, 2]),
  Object.freeze([1, 3]),
  Object.freeze([3, 1]),
  Object.freeze([2, 3]),
  Object.freeze([3, 2]),
  Object.freeze([1, 4]),
  Object.freeze([4, 1]),
  Object.freeze([3, 3])
])

function diagonalParkourNeighbors (world, current, storage, traversal) {
  if (!traversal.options.allowParkour || !dryLaunchReady(world, current)) return
  const entry = vector(current)

  for (const [absoluteX, absoluteZ] of DIAGONAL_PARKOUR_OFFSETS) {
    const travel = Math.hypot(absoluteX, absoluteZ)
    if (travel > MAX_DIAGONAL_PARKOUR_TRAVEL) continue
    if (!traversal.canSprint && Math.max(absoluteX, absoluteZ) > 2) continue

    for (const signX of [-1, 1]) {
      for (const signZ of [-1, 1]) {
        const dx = absoluteX * signX
        const dz = absoluteZ * signZ
        const firstX = current.x + signX
        const firstZ = current.z + signZ
        const firstSurface = world.findStandableSurface(
          firstX,
          firstZ,
          current.y - 0.6,
          current.y + 0.6
        )
        if (firstSurface !== null && firstSurface !== undefined) continue

        const x = current.x + dx
        const z = current.z + dz
        for (const y of landingCandidates(world, current, x, z)) {
          const exit = [x + 0.5, y, z + 0.5]
          if (!jumpClear(world, entry, exit, Math.ceil(travel * 8))) continue
          storage.push(makeMove(
            "PARKOUR_DIAGONAL",
            current,
            x,
            y,
            z,
            5.2 + travel * WALK_COST
          ))
        }
      }
    }
  }
}

function neoAlignmentReady (world, current, directionX, directionZ, side) {
  const feetY = Math.round(current.y)
  const lateralX = side * directionZ
  const lateralZ = -side * directionX
  const centerX = current.x + 0.5 - directionX * 0.8 + lateralX * 0.70
  const centerZ = current.z + 0.5 - directionZ * 0.8 + lateralZ * 0.70
  if (!world.isAreaClear(centerX, feetY, centerZ)) return false


  const footprintEpsilon = 1e-7
  const minX = Math.floor(centerX - 0.3 + footprintEpsilon)
  const maxX = Math.floor(centerX + 0.3 - footprintEpsilon)
  const minZ = Math.floor(centerZ - 0.3 + footprintEpsilon)
  const maxZ = Math.floor(centerZ + 0.3 - footprintEpsilon)
  let hasSupport = false
  for (let x = minX; x <= maxX; x++) {
    for (let z = minZ; z <= maxZ; z++) {
      if (!world.isKnown(x, feetY - 1, z)) return false
      if (world.isFullCube(x, feetY - 1, z)) {
        hasSupport = true
      } else if (!world.isWalkthrough(x, feetY - 1, z)) {
        return false
      }
    }
  }
  return hasSupport
}

function neoNeighbors (world, current, storage, traversal) {
  if (!traversal.options.allowNeo || !dryLaunchReady(world, current)) return
  const y = Math.round(current.y)
  if (!world.isWalkthrough(current.x, y + 1, current.z) ||
      !world.isWalkthrough(current.x, y + 2, current.z)) {
    return
  }

  const maxDistance = traversal.canSprint ? 3 : 2
  for (const [dx, dz] of CARDINAL_DIRS) {
    for (let distance = 2; distance <= maxDistance; distance++) {
      const x = current.x + dx * distance
      const z = current.z + dz * distance
      if (!fullCubeLanding(world, x, y, z) ||
          !world.isWalkthrough(x, y, z) ||
          !world.isWalkthrough(x, y + 1, z) ||
          !world.isWalkthrough(x, y + 2, z)) {
        continue
      }

      const possibleSides = new Set([-1, 1])
      let obstacleSeen = false
      for (let step = 1; step < distance; step++) {
        const wallX = current.x + dx * step
        const wallZ = current.z + dz * step
        const wallColumn = world.isFullCube(wallX, y, wallZ) &&
          world.isFullCube(wallX, y + 1, wallZ)
        if (wallColumn) {
          obstacleSeen = true
        } else if (!world.isWalkthrough(wallX, y, wallZ) ||
            !world.isWalkthrough(wallX, y + 1, wallZ) ||
            !world.isWalkthrough(wallX, y + 2, wallZ)) {
          possibleSides.clear()
          break
        }

        for (const side of [...possibleSides]) {
          const sideX = side === -1 ? -dz : dz
          const sideZ = side === -1 ? dx : -dx
          if (!world.isWalkthrough(wallX + sideX, y, wallZ + sideZ) ||
              !world.isWalkthrough(wallX + sideX, y + 1, wallZ + sideZ) ||
              !world.isWalkthrough(wallX + sideX, y + 2, wallZ + sideZ)) {
            possibleSides.delete(side)
          }
        }
        if (possibleSides.size === 0) break
      }
      if (!obstacleSeen) continue

      for (const side of possibleSides) {
        if (!neoAlignmentReady(world, current, dx, dz, side)) continue
        storage.push(makeMove(
          "NEO",
          current,
          x,
          y,
          z,
          18 + distance * WALK_COST,
          side
        ))
      }
    }
  }
}

function swimmableSegmentClear (world, entry, exit) {
  const samples = Math.max(4, Math.ceil(Math.hypot(
    exit[0] - entry[0],
    exit[1] - entry[1],
    exit[2] - entry[2]
  ) * 8))
  for (let i = 1; i <= samples; i++) {
    const t = i / samples
    if (!world.isSwimmableAt(
      entry[0] + (exit[0] - entry[0]) * t,
      entry[1] + (exit[1] - entry[1]) * t,
      entry[2] + (exit[2] - entry[2]) * t
    )) return false
  }
  return true
}

function swimNeighbors (world, current, storage, traversal) {
  if (!traversal.options.allowSwim) return
  const entry = vector(current)
  const swimming = world.isSwimmableAt(entry[0], entry[1], entry[2])

  if (!swimming) {
    if (!world.isStandableAt(entry[0], entry[1], entry[2])) return
    for (const [dx, dz] of CARDINAL_DIRS) {
      const x = current.x + dx
      const z = current.z + dz
      const exit = [x + 0.5, current.y, z + 0.5]
      if (world.isSwimmableAt(exit[0], exit[1], exit[2]) &&
          traversableSegmentClear(world, entry, exit, { allowWater: true })) {
        storage.push(makeMove("SWIM", current, x, current.y, z, SWIM_COST + 2))
      }
    }
    return
  }

  const directions = [...CARDINAL_DIRS.map(([dx, dz]) => [dx, 0, dz]), [0, 1, 0], [0, -1, 0]]
  for (const [dx, dy, dz] of directions) {
    const x = current.x + dx
    const y = quantizeY(current.y + dy)
    const z = current.z + dz
    const exit = [x + 0.5, y, z + 0.5]
    if (!world.isSwimmableAt(exit[0], exit[1], exit[2]) ||
        !swimmableSegmentClear(world, entry, exit)) {
      continue
    }
    storage.push(makeMove("SWIM", current, x, y, z, SWIM_COST))
  }

  for (const [dx, dz] of CARDINAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    const feetY = world.findStandableSurface(
      x, z, current.y - 0.6, current.y + 0.6
    )
    if (feetY === null || feetY === undefined) continue
    const y = quantizeY(feetY)
    const exit = [x + 0.5, y, z + 0.5]
    if (traversableSegmentClear(world, entry, exit, { allowWater: true })) {
      storage.push(makeMove("SWIM", current, x, y, z, SWIM_COST + 2))
    }
  }
}

function traversableSegmentClear (world, entry, exit, permissions) {
  const samples = Math.max(4, Math.ceil(Math.hypot(
    exit[0] - entry[0],
    exit[1] - entry[1],
    exit[2] - entry[2]
  ) * 8))
  for (let i = 0; i <= samples; i++) {
    const t = i / samples
    if (!world.isAreaTraversable(
      entry[0] + (exit[0] - entry[0]) * t,
      entry[1] + (exit[1] - entry[1]) * t,
      entry[2] + (exit[2] - entry[2]) * t,
      permissions
    )) return false
  }
  return true
}

function climbNeighbors (world, current, storage, traversal) {
  if (!traversal.options.allowClimb) return
  const entry = vector(current)
  const climbing = world.isClimbableAt(entry[0], entry[1], entry[2])

  if (!climbing) {
    if (!world.isStandableAt(entry[0], entry[1], entry[2])) return
    for (const [dx, dz] of CARDINAL_DIRS) {
      const x = current.x + dx
      const z = current.z + dz
      const exit = [x + 0.5, current.y, z + 0.5]
      if (world.isClimbableAt(exit[0], exit[1], exit[2]) &&
          traversableSegmentClear(
            world, entry, exit, { allowClimbable: true }
          )) {
        storage.push(makeMove(
          "WALK", current, x, current.y, z, WALK_COST + 2
        ))
      }
    }
    return
  }

  for (const dy of [-1, 1]) {
    const y = quantizeY(current.y + dy)
    const exit = [current.x + 0.5, y, current.z + 0.5]
    const nextClimbable = world.isClimbableAt(exit[0], exit[1], exit[2])
    const dryLandingBelow = dy < 0 &&
      world.isStandableAt(exit[0], exit[1], exit[2])
    if ((!nextClimbable && !dryLandingBelow) ||
        !traversableSegmentClear(
          world, entry, exit, { allowClimbable: true }
        )) {
      continue
    }
    storage.push(makeMove(
      "CLIMB",
      current,
      current.x,
      y,
      current.z,
      dy > 0 ? CLIMB_UP_COST : CLIMB_DOWN_COST
    ))
  }

  for (const [dx, dz] of CARDINAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    const feetY = world.findStandableSurface(
      x, z, current.y - 0.6, current.y + 1.0
    )
    if (feetY === null || feetY === undefined) continue
    const y = quantizeY(feetY)
    const deltaY = y - current.y
    if (deltaY > 0.600001 &&
        world.isClimbable(current.x, Math.floor(current.y) + 1, current.z)) {
      continue
    }
    const kind = deltaY > 0.600001 ? "ASCEND" : "WALK"
    const exit = [x + 0.5, y, z + 0.5]
    if (!traversableSegmentClear(
      world, entry, exit, { allowClimbable: true }
    )) {
      continue
    }
    storage.push(makeMove(
      kind,
      current,
      x,
      y,
      z,
      (kind === "ASCEND" ? CLIMB_UP_COST : WALK_COST) + 2
    ))
  }
}

function collectBreakActions (world, cells) {
  const actions = []
  const seen = new Set()
  for (const pos of cells) {
    const key = blockPositionKey(pos[0], pos[1], pos[2])
    if (seen.has(key)) continue
    seen.add(key)

    const stateId = world.getStateId(pos[0], pos[1], pos[2])
    if (stateId === null) return null
    const descriptor = descriptorForState(stateId)
    const clear = descriptor !== UNKNOWN &&
      !descriptor.hazard &&
      !descriptor.liquid &&
      !descriptor.climbable &&
      descriptor.shapes.length === 0
    if (clear) continue

    const blockId = stateId >> 4
    if (!fullCubeDescriptor(descriptor) ||
        EXCLUDED_BREAK_BLOCK_IDS.has(blockId)) {
      return null
    }
    const aboveStateId = world.getStateId(pos[0], pos[1] + 1, pos[2])
    if (aboveStateId === null ||
        FALLING_BLOCK_IDS.has(aboveStateId >> 4)) {
      return null
    }
    actions.push(action("BREAK", "BEFORE", pos, stateId, 0))
    if (actions.length > 2) return null
  }
  actions.sort((left, right) =>
    (right.pos[1] - left.pos[1]) ||
    (left.pos[0] - right.pos[0]) ||
    (left.pos[2] - right.pos[2])
  )
  return actions.length > 0 ? actions : null
}

function breakCardinalNeighbors (
  liveWorld,
  world,
  current,
  storage,
  traversal,
  currentVirtual
) {
  if (!traversal.options.allowBreak ||
      currentVirtual.mutationDepth >= MAX_MUTATION_DEPTH ||
      !integerFeetY(current)) {
    return
  }
  const entry = vector(current)
  if (!world.isStandableAt(entry[0], current.y, entry[2])) return
  const y = Math.round(current.y)

  for (const [dx, dz] of CARDINAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    if (!world.isFullCube(x, y - 1, z)) continue
    const actions = collectBreakActions(world, [
      [x, y, z],
      [x, y + 1, z]
    ])
    if (actions === null) continue

    const nextVirtual = applyVirtualChanges(
      liveWorld,
      currentVirtual,
      actions.map((entry) => ({ pos: entry.pos, stateId: 0 }))
    )
    if (nextVirtual === null) continue
    const nextWorld = virtualWorldView(liveWorld, nextVirtual.overlay)
    const exit = [x + 0.5, y, z + 0.5]
    if (!segmentClear(nextWorld, entry, exit)) continue

    const move = makeMove(
      "WALK",
      current,
      x,
      y,
      z,
      WALK_COST + actions.length * BREAK_BLOCK_COST
    )
    move.actions = actions
    storage.push(attachVirtualState(move, nextVirtual))
  }
}

function breakDiagonalNeighbors (
  liveWorld,
  world,
  current,
  storage,
  traversal,
  currentVirtual
) {
  if (!traversal.options.allowBreak ||
      currentVirtual.mutationDepth >= MAX_MUTATION_DEPTH ||
      !integerFeetY(current)) {
    return
  }
  const entry = vector(current)
  if (!world.isStandableAt(entry[0], current.y, entry[2])) return
  const y = Math.round(current.y)

  for (const [dx, dz] of DIAGONAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    if (!world.isFullCube(x, y - 1, z) ||
        !world.isFullCube(current.x + dx, y - 1, current.z) ||
        !world.isFullCube(current.x, y - 1, current.z + dz)) {
      continue
    }

    const columns = [
      [current.x + dx, current.z],
      [current.x, current.z + dz],
      [x, z]
    ]
    const cells = []
    for (const [cellX, cellZ] of columns) {
      cells.push([cellX, y, cellZ], [cellX, y + 1, cellZ])
    }
    const actions = collectBreakActions(world, cells)
    if (actions === null) continue

    const nextVirtual = applyVirtualChanges(
      liveWorld,
      currentVirtual,
      actions.map((entry) => ({ pos: entry.pos, stateId: 0 }))
    )
    if (nextVirtual === null) continue
    const nextWorld = virtualWorldView(liveWorld, nextVirtual.overlay)
    const exit = [x + 0.5, y, z + 0.5]
    if (!segmentClear(nextWorld, entry, exit, 12)) continue

    const move = makeMove(
      "DIAGONAL_WALK",
      current,
      x,
      y,
      z,
      WALK_COST * Math.SQRT2 + actions.length * BREAK_BLOCK_COST
    )
    move.actions = actions
    storage.push(attachVirtualState(move, nextVirtual))
  }
}

function safeSupportBlock (world, x, y, z) {
  const stateId = world.getStateId(x, y, z)
  return stateId !== null &&
    !UNSAFE_SUPPORT_BLOCK_IDS.has(stateId >> 4) &&
    fullCubeDescriptor(descriptorForState(stateId))
}

function straightDownNeighbor (
  liveWorld,
  world,
  current,
  storage,
  traversal,
  currentVirtual
) {
  if (!traversal.options.allowBreak ||
      currentVirtual.mutationDepth >= MAX_MUTATION_DEPTH ||
      !integerFeetY(current)) {
    return
  }
  const entry = vector(current)
  const y = Math.round(current.y)
  const support = [current.x, y - 1, current.z]
  const landingFloor = [current.x, y - 2, current.z]
  if (landingFloor[1] < 0 ||
      !world.isStandableAt(entry[0], y, entry[2]) ||
      !safeSupportBlock(
        world, landingFloor[0], landingFloor[1], landingFloor[2]
      )) {
    return
  }

  const actions = collectBreakActions(world, [support])
  if (actions === null || actions.length !== 1) return
  const nextVirtual = applyVirtualChanges(
    liveWorld,
    currentVirtual,
    [{ pos: support, stateId: 0 }]
  )
  if (nextVirtual === null) return
  const nextWorld = virtualWorldView(liveWorld, nextVirtual.overlay)
  const exitY = y - 1
  if (!nextWorld.isStandableAt(
    current.x + 0.5,
    exitY,
    current.z + 0.5
  )) {
    return
  }

  const move = makeMove(
    "STRAIGHT_DOWN",
    current,
    current.x,
    exitY,
    current.z,
    BREAK_BLOCK_COST + CLIMB_DOWN_COST
  )
  move.actions = actions
  storage.push(attachVirtualState(move, nextVirtual))
}

function bridgeNeighbors (
  liveWorld,
  world,
  current,
  storage,
  traversal,
  currentVirtual
) {
  if (!traversal.options.allowPlace ||
      !traversal.options.allowBridge ||
      !traversal.safeScaffold ||
      currentVirtual.scaffoldRemaining <= 0 ||
      currentVirtual.mutationDepth >= MAX_MUTATION_DEPTH ||
      !integerFeetY(current)) {
    return
  }
  const entry = vector(current)
  const y = Math.round(current.y)
  if (!world.isStandableAt(entry[0], y, entry[2]) ||
      !world.isFullCube(current.x, y - 1, current.z)) {
    return
  }

  for (const [dx, dz] of CARDINAL_DIRS) {
    const x = current.x + dx
    const z = current.z + dz
    const support = [x, y - 1, z]
    if (world.getStateId(support[0], support[1], support[2]) !== 0) continue
    const exit = [x + 0.5, y, z + 0.5]
    if (!segmentClear(world, entry, exit)) continue

    const place = action(
      "PLACE",
      "BEFORE",
      support,
      0,
      traversal.options.scaffoldStateId
    )
    const nextVirtual = applyVirtualChanges(
      liveWorld,
      currentVirtual,
      [{ pos: support, stateId: traversal.options.scaffoldStateId }],
      1
    )
    if (nextVirtual === null) continue
    const nextWorld = virtualWorldView(liveWorld, nextVirtual.overlay)
    if (!nextWorld.isStandableAt(exit[0], exit[1], exit[2])) continue

    const move = makeMove(
      "BRIDGE", current, x, y, z, BRIDGE_COST + WALK_COST
    )
    move.actions = [place]
    storage.push(attachVirtualState(move, nextVirtual))
  }
}

function towerNeighbor (
  liveWorld,
  world,
  current,
  storage,
  traversal,
  currentVirtual
) {
  if (!traversal.options.allowPlace ||
      !traversal.options.allowTower ||
      !traversal.safeScaffold ||
      currentVirtual.scaffoldRemaining <= 0 ||
      currentVirtual.mutationDepth >= MAX_MUTATION_DEPTH ||
      !integerFeetY(current)) {
    return
  }
  const entry = vector(current)
  const y = Math.round(current.y)
  const placePos = [current.x, y, current.z]
  if (!world.isStandableAt(entry[0], y, entry[2]) ||
      !world.isFullCube(current.x, y - 1, current.z) ||
      world.getStateId(placePos[0], placePos[1], placePos[2]) !== 0 ||
      !world.isAreaClear(current.x + 0.5, y + 1, current.z + 0.5)) {
    return
  }

  const place = action(
    "PLACE",
    "DURING",
    placePos,
    0,
    traversal.options.scaffoldStateId
  )
  const nextVirtual = applyVirtualChanges(
    liveWorld,
    currentVirtual,
    [{ pos: placePos, stateId: traversal.options.scaffoldStateId }],
    1
  )
  if (nextVirtual === null) return
  const nextWorld = virtualWorldView(liveWorld, nextVirtual.overlay)
  if (!nextWorld.isStandableAt(
    current.x + 0.5, y + 1, current.z + 0.5
  )) {
    return
  }

  const move = makeMove(
    "TOWER", current, current.x, y + 1, current.z, TOWER_COST
  )
  move.actions = [place]
  storage.push(attachVirtualState(move, nextVirtual))
}

function normalizeLimits (supplied) {
  const limits = Object.assign({}, DEFAULT_LIMITS)
  for (const name of ["timeoutMs", "maxNodes", "maxDrop", "yieldEvery"]) {
    if (supplied[name] === undefined) continue
    const value = supplied[name]
    if (!Number.isFinite(value) || value < 0) {
      throw new DinoPathError("INVALID_REQUEST", `${name} must be a nonnegative number`)
    }
    limits[name] = value
  }
  if (supplied.maxRadius !== undefined) {
    const value = supplied.maxRadius
    if (!Number.isFinite(value) || value < -1) {
      throw new DinoPathError(
        "INVALID_REQUEST",
        "maxRadius must be -1 or a nonnegative number"
      )
    }
    limits.maxRadius = value
  }
  limits.maxNodes = Math.floor(limits.maxNodes)
  limits.yieldEvery = Math.max(1, Math.floor(limits.yieldEvery))
  limits.maxCardinalGap = 5
  return limits
}

function getNeighbors (
  world,
  current,
  suppliedLimits = DEFAULT_LIMITS,
  traversal = traversalContext()
) {
  const limits = suppliedLimits === DEFAULT_LIMITS
    ? DEFAULT_LIMITS
    : normalizeLimits(suppliedLimits)
  const currentVirtual = virtualStateForNode(current, traversal)
  const worldForNode = virtualWorldView(world, currentVirtual.overlay)
  const moves = []
  if (Array.isArray(current.supportRecovery)) {
    supportRecoveryNeighbors(worldForNode, current, moves)
  } else {
    normalCardinalNeighbors(worldForNode, current, limits, moves, traversal)
    diagonalNeighbors(worldForNode, current, moves)
    cardinalGapNeighbors(worldForNode, current, limits, moves, traversal)
    diagonalParkourNeighbors(worldForNode, current, moves, traversal)
    neoNeighbors(worldForNode, current, moves, traversal)
    swimNeighbors(worldForNode, current, moves, traversal)
    climbNeighbors(worldForNode, current, moves, traversal)
    breakCardinalNeighbors(
      world, worldForNode, current, moves, traversal, currentVirtual
    )
    breakDiagonalNeighbors(
      world, worldForNode, current, moves, traversal, currentVirtual
    )
    straightDownNeighbor(
      world, worldForNode, current, moves, traversal, currentVirtual
    )
    bridgeNeighbors(
      world, worldForNode, current, moves, traversal, currentVirtual
    )
    towerNeighbor(
      world, worldForNode, current, moves, traversal, currentVirtual
    )
  }

  const cheapest = new Map()
  for (const move of moves) {
    inheritVirtualState(move, currentVirtual)
    if (!Number.isSafeInteger(move.nextFallDamage)) {
      move.nextFallDamage = Number.isSafeInteger(current.fallDamage)
        ? current.fallDamage : 0
    }
    if (isAvoided(move, traversal)) continue
    const key = nodeKey(
      Math.floor(move.exit[0]),
      move.exit[1],
      Math.floor(move.exit[2]),
      move.nextOverlaySignature,
      move.nextScaffoldRemaining,
      move.nextMutationDepth,
      move.nextFallDamage
    )
    const previous = cheapest.get(key)
    if (!previous || move.cost < previous.cost) cheapest.set(key, move)
  }
  return [...cheapest.values()]
}

function stringPull (world, moves) {
  if (!Array.isArray(moves) || moves.length <= 1) return moves

  const SIMPLIFIABLE = new Set(["WALK", "DIAGONAL_WALK", "DROP"])

  function canSimplifyRange (startIdx, endIdx) {
    let hasDrop = false
    for (let i = startIdx; i <= endIdx; i++) {
      const m = moves[i]
      if (!SIMPLIFIABLE.has(m.kind)) return false
      if (m.actions && m.actions.length > 0) return false
      if (m.kind === "DROP") hasDrop = true
    }
    const from = moves[startIdx]
    const to = moves[endIdx]
    const entry = from.exit
    const exit = to.exit
    const distance = Math.hypot(exit[0] - entry[0], exit[2] - entry[2])
    const vert = exit[1] - entry[1]
    const samples = Math.max(8, Math.ceil(distance * 4))
    // If the range contains drops but the OVERALL slope is shallow (net drop is
    // small relative to horizontal), validate as a walkable segment (segmentClear
    // samples a straight line at body height — handles slopes/steps). Only use
    // dropClear (fall-arc model) when the net descent is steep enough to be a
    // real fall (more vertical than horizontal, or nearly so). This lets
    // WALK+DROP+WALK over a gentle hill merge into one sprint-jump segment.
    if (hasDrop && vert < -0.6 && Math.abs(vert) > distance * 0.5) {
      return dropClear(world, entry, exit)
    }
    return segmentClear(world, entry, exit, samples)
  }

  function mergeSegment (startIdx, endIdx) {
    const first = moves[startIdx]
    const last = moves[endIdx]
    let cost = 0
    for (let i = startIdx + 1; i <= endIdx; i++) cost += moves[i].cost
    // Choose the merged kind by the OVERALL slope, not the first node's kind.
    // A shallow descent (|vert| <= horizontal) is walkable — classify as WALK or
    // DIAGONAL_WALK so the bot sprint-jumps down it and so it can merge with
    // adjacent walk segments. A steep descent (|vert| > horizontal) is a real
    // drop — classify as DROP for the live-steering executor.
    const entry = first.entry
    const exit = last.exit
    const horiz = Math.hypot(exit[0] - entry[0], exit[2] - entry[2])
    const vert = exit[1] - entry[1]
    let kind = first.kind
    if (vert < -0.6 && Math.abs(vert) > horiz) {
      kind = "DROP"
    } else if (vert >= -0.6) {
      // Shallow or flat: WALK if cardinal, DIAGONAL_WALK if both axes move.
      const dx = Math.abs(exit[0] - entry[0])
      const dz = Math.abs(exit[2] - entry[2])
      kind = (dx > 0.1 && dz > 0.1) ? "DIAGONAL_WALK" : "WALK"
    }
    return {
      kind,
      entry: first.entry.slice(),
      exit: last.exit.slice(),
      cost: Math.round(cost * 1000) / 1000,
      actions: []
    }
  }

  const result = []
  let i = 0
  while (i < moves.length) {
    let farthest = i
    for (let j = moves.length - 1; j > i; j--) {
      if (canSimplifyRange(i, j)) {
        farthest = j
        break
      }
    }
    if (farthest > i) {
      result.push(mergeSegment(i, farthest))
      i = farthest + 1
    } else {
      result.push(moves[i])
      i++
    }
  }
  return result
}

function reconstruct (node, world) {
  const path = []
  while (node.parent) {
    path.push(node.move)
    node = node.parent
  }
  path.reverse()

  // Geometric string-pull: merge consecutive WALK/DIAGONAL_WALK/DROP
  // into long straight segments before encoding
  const simplified = stringPull(world, path)

  return simplified.map((move, index) => {
    const encoded = {
      index,
      kind: move.kind,
      entry: move.entry,
      exit: move.exit,
      cost: Math.round(move.cost * 1000) / 1000,
      actions: move.actions.map((entry) => ({
        kind: entry.kind,
        phase: entry.phase,
        pos: entry.pos.slice(),
        expectedStateId: entry.expectedStateId,
        resultStateId: entry.resultStateId
      }))
    }
    if (move.kind === "NEO") encoded.side = move.side
    return encoded
  })
}

function validateStart (world, state, options) {
  for (const name of ["x", "y", "z"]) {
    if (!Number.isFinite(state[name])) {
      throw new DinoPathError("INVALID_START", `start ${name} must be finite`)
    }
  }
  if (state.inLava) {
    throw new DinoPathError(
      "INVALID_START",
      "lava starts are unsupported"
    )
  }
  if (state.inWater) {
    if (!options.allowSwim ||
        !world.isSwimmableAt(state.x, state.y, state.z)) {
      throw new DinoPathError(
        "INVALID_START",
        "water start requires enabled swimming in loaded water"
      )
    }
    return
  }
  if (state.onClimbable) {
    if (!options.allowClimb ||
        !world.isClimbableAt(state.x, state.y, state.z)) {
      throw new DinoPathError(
        "INVALID_START",
        "climbable start requires enabled climbing on a loaded climbable"
      )
    }
    return
  }
  const supportCells = world.playerSupportCellsAt(state.x, state.y, state.z)
  if (supportCells.length === 0) {
    throw new DinoPathError(
      "INVALID_START",
      "player start is blocked, unsupported, forbidden, or outside loaded chunks"
    )
  }
  return world.isStandableAt(state.x, state.y, state.z)
    ? null
    : supportCells
}

function validateGoal (world, goal, startTime, options) {
  const base = {
    status: "NO_PATH",
    moves: [],
    visitedNodes: 0,
    calcTimeMs: performance.now() - startTime
  }
  if (!world.hasChunk(goal[0] >> 4, goal[2] >> 4)) {
    return Object.assign(base, {
      reason: "GOAL_UNLOADED",
      detail: "goal chunk is not loaded"
    })
  }

  const centerX = goal[0] + 0.5
  const centerZ = goal[2] + 0.5
  const surface = world.findStandableSurface(
    goal[0],
    goal[2],
    goal[1],
    goal[1] + 0.999999
  )
  const swimmable = options.allowSwim &&
    world.isSwimmableAt(centerX, goal[1], centerZ)
  const climbable = options.allowClimb &&
    world.isClimbableAt(centerX, goal[1], centerZ)
  const mutationMayReachGoal = options.allowBreak ||
    (options.allowPlace &&
      (options.allowBridge || options.allowTower))
  if ((surface === null || surface === undefined) &&
      !swimmable &&
      !climbable &&
      !mutationMayReachGoal) {
    return Object.assign(base, {
      reason: "GOAL_UNSTANDABLE",
      detail: "goal has no clear standable surface"
    })
  }
  return null
}

async function findPath ({
  world,
  state,
  goal,
  signal,
  limits: suppliedLimits = {},
  options: suppliedOptions = {},
  avoid = []
}) {
  const limits = normalizeLimits(suppliedLimits)
  const traversal = traversalContext(state, suppliedOptions, avoid)
  const startRevision = world.revision
  const startTime = performance.now()
  const deadline = startTime + limits.timeoutMs
  const start = {
    x: Math.floor(state.x),
    y: quantizeY(state.y),
    z: Math.floor(state.z),
    g: 0,
    parent: null,
    move: null,
    exactEntry: [state.x, state.y, state.z],
    overlay: EMPTY_OVERLAY,
    overlaySignature: "-",
    scaffoldRemaining: traversal.options.scaffoldCount,
    mutationDepth: 0,
    fallDamage: 0
  }
  start.key = nodeKey(
    start.x,
    start.y,
    start.z,
    start.overlaySignature,
    start.scaffoldRemaining,
    start.mutationDepth,
    start.fallDamage
  )

  if (signal && signal.aborted) {
    throw new DinoPathError("CANCELED", "request canceled")
  }
  const supportRecovery = validateStart(world, state, traversal.options)
  if (supportRecovery) start.supportRecovery = supportRecovery

  if (!supportRecovery && atGoal(start, goal)) {
    return {
      status: "ARRIVED",
      detail: "already at goal",
      moves: [],
      visitedNodes: 0,
      calcTimeMs: 0
    }
  }

  const goalDistance = Math.hypot(goal[0] - start.x, goal[2] - start.z)
  if (limits.maxRadius >= 0 && goalDistance > limits.maxRadius) {
    return {
      status: "LIMIT",
      reason: "RADIUS_LIMIT",
      detail: `goal is beyond the ${limits.maxRadius}-block horizontal search radius`,
      moves: [],
      visitedNodes: 0,
      calcTimeMs: performance.now() - startTime
    }
  }

  const invalidGoal = validateGoal(world, goal, startTime, traversal.options)
  if (invalidGoal) return invalidGoal

  const open = new MinHeap()
  const bestCost = new Map([[start.key, 0]])
  const closed = new Set()
  open.push(start, heuristic(start.x, start.y, start.z, goal))
  let visitedNodes = 0

  while (open.size > 0) {
    if (signal && signal.aborted) throw new DinoPathError("CANCELED", "request canceled")
    if (world.revision !== startRevision) {
      throw new DinoPathError("STALE_WORLD", "world changed during path generation")
    }
    if (performance.now() > deadline) {
      return {
        status: "TIMEOUT",
        reason: "TIME_LIMIT",
        detail: `path generation exceeded ${limits.timeoutMs} ms`,
        moves: [],
        visitedNodes,
        calcTimeMs: performance.now() - startTime
      }
    }
    if (visitedNodes >= limits.maxNodes) {
      return {
        status: "LIMIT",
        reason: "NODE_LIMIT",
        detail: `path generation reached the ${limits.maxNodes}-node limit`,
        moves: [],
        visitedNodes,
        calcTimeMs: performance.now() - startTime
      }
    }

    const current = open.pop()
    if (closed.has(current.key)) continue
    if (current.g !== bestCost.get(current.key)) continue
    closed.add(current.key)
    visitedNodes++

    if (atGoal(current, goal)) {
      return {
        status: "SUCCESS",
        moves: reconstruct(current, world),
        visitedNodes,
        calcTimeMs: performance.now() - startTime
      }
    }

    const startDx = current.x - start.x
    const startDz = current.z - start.z
    if (limits.maxRadius < 0 ||
        Math.hypot(startDx, startDz) <= limits.maxRadius) {
      for (const move of getNeighbors(world, current, limits, traversal)) {
        const x = Math.floor(move.exit[0])
        const y = quantizeY(move.exit[1])
        const z = Math.floor(move.exit[2])
        const key = nodeKey(
          x,
          y,
          z,
          move.nextOverlaySignature,
          move.nextScaffoldRemaining,
          move.nextMutationDepth,
          move.nextFallDamage
        )
        if (closed.has(key)) continue
        const g = current.g + move.cost
        if (g >= (bestCost.get(key) ?? Infinity)) continue
        bestCost.set(key, g)
        const neighbor = {
          x,
          y,
          z,
          key,
          g,
          parent: current,
          move,
          overlay: move.nextOverlay,
          overlaySignature: move.nextOverlaySignature,
          scaffoldRemaining: move.nextScaffoldRemaining,
          mutationDepth: move.nextMutationDepth,
          fallDamage: move.nextFallDamage
        }
        open.push(neighbor, g + heuristic(x, y, z, goal))
      }
    }

    if (visitedNodes % limits.yieldEvery === 0) await yieldImmediate()
  }

  return {
    status: "NO_PATH",
    reason: "SEARCH_EXHAUSTED",
    detail: `no supported route connects start to goal after searching ${visitedNodes} nodes`,
    moves: [],
    visitedNodes,
    calcTimeMs: performance.now() - startTime
  }
}

module.exports = {
  DEFAULT_LIMITS,
  MAX_MUTATION_DEPTH,
  findPath,
  getNeighbors,
  nodeKey,
  overlaySignature,
  quantizeY
}
