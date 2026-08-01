"use strict"

const { descriptorForState, isForbidden, MAX_STATE_ID } = require("./block-registry")
const { fail } = require("./faults")

const MIN_COORD = -30000000
const MAX_COORD = 30000000
const MIN_Y = 0
const MAX_Y = 255
const EPSILON = 1e-7

function chunkKey (cx, cz) {
  return `${cx},${cz}`
}

function localIndex (x, y, z) {
  return ((y & 255) << 8) | ((z & 15) << 4) | (x & 15)
}

function boxesOverlap (a, b) {
  return a.maxX > b.minX + EPSILON &&
    a.minX < b.maxX - EPSILON &&
    a.maxY > b.minY + EPSILON &&
    a.minY < b.maxY - EPSILON &&
    a.maxZ > b.minZ + EPSILON &&
    a.minZ < b.maxZ - EPSILON
}

function isStandableShape (shape) {


  const overlapX = Math.min(0.8, shape[3]) - Math.max(0.2, shape[0])
  const overlapZ = Math.min(0.8, shape[5]) - Math.max(0.2, shape[2])
  return overlapX >= 0.3 - EPSILON &&
    overlapZ >= 0.3 - EPSILON &&
    shape[4] <= 1 + EPSILON &&
    shape[4] - shape[1] > EPSILON
}

class WorldStore {
  constructor () {
    this.epoch = null
    this.revision = -1
    this.dimension = 0
    this.chunks = new Map()
  }

  reset ({ epoch, revision, dimension }) {
    if (revision !== 0) fail("REVISION_ERROR", "world_reset revision must be 0")
    if (this.epoch !== null && epoch <= this.epoch) {
      fail("EPOCH_ERROR", `world_reset epoch ${epoch} is not newer than ${this.epoch}`)
    }
    this.epoch = epoch
    this.revision = 0
    this.dimension = dimension
    this.chunks.clear()
  }

  requireEpoch (epoch) {
    if (this.epoch === null) fail("WORLD_NOT_READY", "world_reset is required first")
    if (epoch !== this.epoch) {
      fail("STALE_WORLD", `message epoch ${epoch} does not match ${this.epoch}`)
    }
  }

  assertNextRevision (epoch, revision) {
    this.requireEpoch(epoch)
    const expected = this.revision + 1
    if (revision !== expected) {
      fail("REVISION_ERROR", `expected revision ${expected}, received ${revision}`)
    }
  }

  replaceChunk ({ epoch, revision, cx, cz, blocks }) {
    this.assertNextRevision(epoch, revision)
    const states = new Map()
    for (const [x, y, z, stateId] of blocks) {
      if ((x >> 4) !== cx || (z >> 4) !== cz) {
        fail("CHUNK_COORDINATE_ERROR", `block ${x},${y},${z} is outside chunk ${cx},${cz}`)
      }
      if (stateId !== 0) states.set(localIndex(x, y, z), stateId)
    }
    this.chunks.set(chunkKey(cx, cz), states)
    this.revision = revision
  }

  applyBlockDelta ({ epoch, revision, x, y, z, stateId }) {
    this.assertNextRevision(epoch, revision)
    const states = this.chunks.get(chunkKey(x >> 4, z >> 4))
    if (!states) {
      fail("CHUNK_NOT_LOADED", `block delta targets unloaded chunk ${x >> 4},${z >> 4}`)
    }
    const index = localIndex(x, y, z)
    if (stateId === 0) states.delete(index)
    else states.set(index, stateId)
    this.revision = revision
  }

  unloadChunk ({ epoch, revision, cx, cz }) {
    this.assertNextRevision(epoch, revision)
    this.chunks.delete(chunkKey(cx, cz))
    this.revision = revision
  }

  hasChunk (cx, cz) {
    return this.chunks.has(chunkKey(cx, cz))
  }

  getStateId (x, y, z) {
    if (y < MIN_Y || y > MAX_Y) return null
    const states = this.chunks.get(chunkKey(x >> 4, z >> 4))
    if (!states) return null
    return states.get(localIndex(x, y, z)) || 0
  }

  getDescriptor (x, y, z) {
    const stateId = this.getStateId(x, y, z)
    return stateId === null ? null : descriptorForState(stateId)
  }

  isKnown (x, y, z) {
    return this.getStateId(x, y, z) !== null
  }

  isFullCube (x, y, z) {
    const descriptor = this.getDescriptor(x, y, z)
    if (descriptor === null ||
        descriptor.hazard ||
        descriptor.liquid ||
        descriptor.climbable) {
      return false
    }
    return descriptor.shapes.some((shape) =>
      shape[0] === 0 &&
      shape[1] === 0 &&
      shape[2] === 0 &&
      shape[3] === 1 &&
      shape[4] === 1 &&
      shape[5] === 1
    )
  }

  isWalkthrough (x, y, z) {
    const descriptor = this.getDescriptor(x, y, z)
    return descriptor !== null &&
      !descriptor.hazard &&
      !descriptor.liquid &&
      !descriptor.climbable &&
      descriptor.shapes.length === 0
  }

  isLiquid (x, y, z) {
    const descriptor = this.getDescriptor(x, y, z)
    return descriptor !== null && descriptor.liquid
  }

  isWater (x, y, z) {
    const stateId = this.getStateId(x, y, z)
    if (stateId === null) return false
    const blockId = stateId >> 4
    const descriptor = descriptorForState(stateId)
    return (blockId === 8 || blockId === 9) &&
      descriptor.liquid &&
      !descriptor.hazard
  }

  isClimbable (x, y, z) {
    const descriptor = this.getDescriptor(x, y, z)
    return descriptor !== null &&
      descriptor.climbable &&
      !descriptor.hazard &&
      !descriptor.liquid
  }

  isAreaTraversable (
    centerX,
    feetY,
    centerZ,
    { allowWater = false, allowClimbable = false } = {},
    width = 0.6,
    height = 1.8
  ) {
    const half = width / 2
    const player = {
      minX: centerX - half,
      maxX: centerX + half,
      minY: feetY,
      maxY: feetY + height,
      minZ: centerZ - half,
      maxZ: centerZ + half
    }


    const fromY = Math.max(MIN_Y, Math.floor(player.minY) - 1)
    for (let y = fromY; y <= Math.floor(player.maxY - EPSILON); y++) {
      for (let z = Math.floor(player.minZ); z <= Math.floor(player.maxZ - EPSILON); z++) {
        for (let x = Math.floor(player.minX); x <= Math.floor(player.maxX - EPSILON); x++) {
          const descriptor = this.getDescriptor(x, y, z)
          if (descriptor === null || descriptor.hazard) return false
          if (descriptor.liquid && (!allowWater || !this.isWater(x, y, z))) {
            return false
          }
          if (descriptor.climbable && !allowClimbable) return false

          for (const shape of descriptor.shapes) {
            const blockBox = {
              minX: x + shape[0],
              minY: y + shape[1],
              minZ: z + shape[2],
              maxX: x + shape[3],
              maxY: y + shape[4],
              maxZ: z + shape[5]
            }
            if (boxesOverlap(player, blockBox)) return false
          }
        }
      }
    }
    return true
  }

  isSwimmableAt (centerX, feetY, centerZ) {
    const x = Math.floor(centerX)
    const y = Math.floor(feetY)
    const z = Math.floor(centerZ)
    return this.isWater(x, y, z) &&
      this.isAreaTraversable(centerX, feetY, centerZ, { allowWater: true })
  }

  isClimbableAt (centerX, feetY, centerZ) {
    const x = Math.floor(centerX)
    const y = Math.floor(feetY)
    const z = Math.floor(centerZ)
    return this.isClimbable(x, y, z) &&
      this.isAreaTraversable(centerX, feetY, centerZ, { allowClimbable: true })
  }

  isAreaClear (centerX, feetY, centerZ, width = 0.6, height = 1.8) {
    const half = width / 2
    const player = {
      minX: centerX - half,
      maxX: centerX + half,
      minY: feetY,
      maxY: feetY + height,
      minZ: centerZ - half,
      maxZ: centerZ + half
    }


    const fromY = Math.max(MIN_Y, Math.floor(player.minY) - 1)
    for (let y = fromY; y <= Math.floor(player.maxY - EPSILON); y++) {
      for (let z = Math.floor(player.minZ); z <= Math.floor(player.maxZ - EPSILON); z++) {
        for (let x = Math.floor(player.minX); x <= Math.floor(player.maxX - EPSILON); x++) {
          const descriptor = this.getDescriptor(x, y, z)
          if (descriptor === null) return false
          if (isForbidden(descriptor)) {
            const cell = {
              minX: x,
              maxX: x + 1,
              minY: y,
              maxY: y + 1,
              minZ: z,
              maxZ: z + 1
            }
            if (boxesOverlap(player, cell)) return false
          }
          for (const shape of descriptor.shapes) {
            const blockBox = {
              minX: x + shape[0],
              minY: y + shape[1],
              minZ: z + shape[2],
              maxX: x + shape[3],
              maxY: y + shape[4],
              maxZ: z + shape[5]
            }
            if (boxesOverlap(player, blockBox)) return false
          }
        }
      }
    }
    return true
  }

  surfacesAt (cellX, cellZ, minY, maxY) {
    const surfaces = []
    const fromY = Math.max(MIN_Y, Math.floor(minY) - 1)
    const toY = Math.min(MAX_Y, Math.floor(maxY))

    for (let y = fromY; y <= toY; y++) {
      const descriptor = this.getDescriptor(cellX, y, cellZ)
      if (descriptor === null) return null
      if (isForbidden(descriptor)) continue
      for (const shape of descriptor.shapes) {


        if (!isStandableShape(shape)) continue
        const top = y + shape[4]
        if (top + EPSILON < minY || top - EPSILON > maxY) continue
        surfaces.push(top)
      }
    }
    surfaces.sort((a, b) => b - a)
    return surfaces
  }

  findStandableSurface (cellX, cellZ, minY, maxY) {
    const surfaces = this.surfacesAt(cellX, cellZ, minY, maxY)
    if (surfaces === null) return null
    for (const feetY of surfaces) {
      if (this.isAreaClear(cellX + 0.5, feetY, cellZ + 0.5)) return feetY
    }
    return undefined
  }


  playerSupportCellsAt (
    centerX,
    feetY,
    centerZ,
    tolerance = 0.0626,
    width = 0.6,
    height = 1.8
  ) {
    if (!this.isAreaClear(centerX, feetY, centerZ, width, height)) return []

    const half = width / 2
    const footprint = {
      minX: centerX - half,
      maxX: centerX + half,
      minZ: centerZ - half,
      maxZ: centerZ + half
    }
    const minX = Math.floor(footprint.minX + EPSILON)
    const maxX = Math.floor(footprint.maxX - EPSILON)
    const minZ = Math.floor(footprint.minZ + EPSILON)
    const maxZ = Math.floor(footprint.maxZ - EPSILON)
    const fromY = Math.max(MIN_Y, Math.floor(feetY - tolerance) - 1)
    const toY = Math.min(MAX_Y, Math.floor(feetY + tolerance))
    const supportCells = []
    const seen = new Set()

    for (let y = fromY; y <= toY; y++) {
      for (let z = minZ; z <= maxZ; z++) {
        for (let x = minX; x <= maxX; x++) {
          const descriptor = this.getDescriptor(x, y, z)
          if (descriptor === null) return []
          for (const shape of descriptor.shapes) {
            const top = y + shape[4]
            if (Math.abs(top - feetY) > tolerance + EPSILON) continue
            const overlapX = Math.min(footprint.maxX, x + shape[3]) -
              Math.max(footprint.minX, x + shape[0])
            const overlapZ = Math.min(footprint.maxZ, z + shape[5]) -
              Math.max(footprint.minZ, z + shape[2])
            if (overlapX <= EPSILON || overlapZ <= EPSILON) continue


            if (isForbidden(descriptor) || !isStandableShape(shape)) return []
            const key = `${x},${top},${z}`
            if (!seen.has(key)) {
              seen.add(key)
              supportCells.push([x, top, z])
            }
          }
        }
      }
    }
    return supportCells
  }

  isPlayerSupportedAt (
    centerX,
    feetY,
    centerZ,
    tolerance = 0.0626,
    width = 0.6,
    height = 1.8
  ) {
    return this.playerSupportCellsAt(
      centerX, feetY, centerZ, tolerance, width, height
    ).length > 0
  }

  isStandableAt (centerX, feetY, centerZ, tolerance = 0.0626) {
    const surface = this.findStandableSurface(
      Math.floor(centerX),
      Math.floor(centerZ),
      feetY - tolerance,
      feetY + tolerance
    )
    return surface !== null &&
      surface !== undefined &&
      Math.abs(surface - feetY) <= tolerance &&
      this.isAreaClear(centerX, feetY, centerZ)
  }

  isArcClear (entry, exit, samples = 16) {
    const deltaY = exit[1] - entry[1]
    const peak = 1.25
    for (let i = 1; i < samples; i++) {
      const t = i / samples
      const x = entry[0] + (exit[0] - entry[0]) * t
      const z = entry[2] + (exit[2] - entry[2]) * t
      const y = entry[1] + deltaY * t + 4 * peak * t * (1 - t)
      if (!this.isAreaClear(x, y, z)) return false
    }
    return true
  }
}

function validateWorldCoordinate (value, name) {
  if (!Number.isInteger(value) || value < MIN_COORD || value > MAX_COORD) {
    fail("PROTOCOL_ERROR", `${name} must be an integer in Minecraft's coordinate range`)
  }
  return value
}

function validateY (value, name = "y") {
  if (!Number.isInteger(value) || value < MIN_Y || value > MAX_Y) {
    fail("PROTOCOL_ERROR", `${name} must be an integer from ${MIN_Y} through ${MAX_Y}`)
  }
  return value
}

function validateStateId (value) {
  if (!Number.isInteger(value) || value < 0 || value > MAX_STATE_ID) {
    fail("PROTOCOL_ERROR", `stateId must be an integer from 0 through ${MAX_STATE_ID}`)
  }
  return value
}

module.exports = {
  WorldStore,
  MIN_COORD,
  MAX_COORD,
  MIN_Y,
  MAX_Y,
  chunkKey,
  localIndex,
  validateWorldCoordinate,
  validateY,
  validateStateId
}
