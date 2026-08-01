"use strict"

const { fail } = require("./faults")
const {
  MIN_COORD,
  MAX_COORD,
  validateWorldCoordinate,
  validateY,
  validateStateId
} = require("./world-store")

const PROTOCOL_VERSION = 2
const MAX_LINE_BYTES = 16 * 1024 * 1024
const MAX_CHUNK_BLOCKS = 16 * 16 * 256
const MAX_AVOID_EDGES = 64
const MIN_CHUNK = Math.floor(MIN_COORD / 16)
const MAX_CHUNK = Math.floor(MAX_COORD / 16)
const OPTION_FIELDS = Object.freeze([
  "allowParkour",
  "allowNeo",
  "allowSwim",
  "allowClimb",
  "allowBreak",
  "allowPlace",
  "allowBridge",
  "allowTower",
  "allowSprintJump",
  "scaffoldCount",
  "scaffoldStateId"
])
const AVOID_FIELDS = Object.freeze(["kind", "entry", "exit", "side"])
const MOVEMENT_KINDS = new Set([
  "WALK",
  "DIAGONAL_WALK",
  "ASCEND",
  "DROP",
  "GAP_JUMP",
  "PARKOUR_DIAGONAL",
  "NEO",
  "SWIM",
  "CLIMB",
  "STRAIGHT_DOWN",
  "BRIDGE",
  "TOWER"
])

const FIELDS = Object.freeze({
  hello: ["type", "protocol", "minecraft"],
  world_reset: ["type", "epoch", "revision", "dimension"],
  chunk_replace: ["type", "epoch", "revision", "cx", "cz", "blocks"],
  block_delta: ["type", "epoch", "revision", "x", "y", "z", "stateId"],
  chunk_unload: ["type", "epoch", "revision", "cx", "cz"],
  state: [
    "type", "epoch", "worldRevision", "sequence",
    "x", "y", "z", "vx", "vy", "vz",
    "yaw", "pitch", "onGround", "inWater",
    "foodLevel", "health", "air", "inLava", "onClimbable"
  ],
  goto: [
    "type", "requestId", "epoch", "worldRevision", "stateSequence", "goal",
    "options", "avoid"
  ],
  cancel: ["type", "requestId"]
})

function safeInteger (value, name) {
  if (!Number.isSafeInteger(value) || value < 0) {
    fail("PROTOCOL_ERROR", `${name} must be a nonnegative safe integer`)
  }
  return value
}

function finiteNumber (value, name) {
  if (!Number.isFinite(value)) fail("PROTOCOL_ERROR", `${name} must be finite`)
  return value
}

function booleanValue (value, name) {
  if (typeof value !== "boolean") fail("PROTOCOL_ERROR", `${name} must be boolean`)
  return value
}

function integer (value, name) {
  if (!Number.isSafeInteger(value)) fail("PROTOCOL_ERROR", `${name} must be an integer`)
  return value
}

function boundedNumber (value, name, minimum, maximum) {
  finiteNumber(value, name)
  if (value < minimum || value > maximum) {
    fail(
      "PROTOCOL_ERROR",
      `${name} must be from ${minimum} through ${maximum}`
    )
  }
  return value
}

function boundedInteger (value, name, minimum, maximum) {
  integer(value, name)
  if (value < minimum || value > maximum) {
    fail(
      "PROTOCOL_ERROR",
      `${name} must be an integer from ${minimum} through ${maximum}`
    )
  }
  return value
}

function chunkCoordinate (value, name) {
  integer(value, name)
  if (value < MIN_CHUNK || value > MAX_CHUNK) {
    fail("PROTOCOL_ERROR", `${name} is outside Minecraft's chunk range`)
  }
  return value
}

function objectValue (value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    fail("PROTOCOL_ERROR", "message must be a JSON object")
  }
  if (typeof value.type !== "string") fail("PROTOCOL_ERROR", "message has no string type")
  return value
}

function exactFields (message) {
  const allowed = FIELDS[message.type]
  if (!allowed) fail("PROTOCOL_ERROR", `unknown message type: ${message.type}`)
  const allowedSet = new Set(allowed)
  for (const key of Object.keys(message)) {
    if (!allowedSet.has(key)) {
      fail("PROTOCOL_ERROR", `${message.type} contains unknown field: ${key}`)
    }
  }
  for (const key of allowed) {
    if (!Object.prototype.hasOwnProperty.call(message, key)) {
      fail("PROTOCOL_ERROR", `${message.type} is missing field: ${key}`)
    }
  }
}

function exactNestedFields (value, fields, name) {
  if (!value || typeof value !== "object" || Array.isArray(value)) {
    fail("PROTOCOL_ERROR", `${name} must be an object`)
  }
  const allowed = new Set(fields)
  for (const key of Object.keys(value)) {
    if (!allowed.has(key)) {
      fail("PROTOCOL_ERROR", `${name} contains unknown field: ${key}`)
    }
  }
  for (const key of fields) {
    if (!Object.prototype.hasOwnProperty.call(value, key)) {
      fail("PROTOCOL_ERROR", `${name} is missing field: ${key}`)
    }
  }
  return value
}

function goalVector (value) {
  if (!Array.isArray(value) || value.length !== 3) {
    fail("PROTOCOL_ERROR", "goal must be [x,y,z]")
  }
  return [
    validateWorldCoordinate(value[0], "goal[0]"),
    validateY(value[1], "goal[1]"),
    validateWorldCoordinate(value[2], "goal[2]")
  ]
}

function movementEndpoint (value, name) {
  if (!Array.isArray(value) || value.length !== 3) {
    fail("PROTOCOL_ERROR", `${name} must be a three-component foot position`)
  }
  const x = finiteNumber(value[0], `${name}[0]`)
  const y = finiteNumber(value[1], `${name}[1]`)
  const z = finiteNumber(value[2], `${name}[2]`)
  if (!Number.isInteger(x - 0.5) || !Number.isInteger(z - 0.5)) {
    fail("PROTOCOL_ERROR", `${name} x/z must be block-center coordinates`)
  }
  validateWorldCoordinate(Math.floor(x), `${name}[0]`)
  validateWorldCoordinate(Math.floor(z), `${name}[2]`)
  if (y < 0 || y > 255 || !Number.isInteger(y * 16)) {
    fail("PROTOCOL_ERROR", `${name}[1] must be a 1/16-quantized foot coordinate`)
  }
  return [x, y, z]
}

function traversalOptions (value) {
  const options = exactNestedFields(value, OPTION_FIELDS, "options")
  const validated = {}
  for (const name of OPTION_FIELDS.slice(0, 9)) {
    validated[name] = booleanValue(options[name], `options.${name}`)
  }
  validated.scaffoldCount = safeInteger(
    options.scaffoldCount,
    "options.scaffoldCount"
  )
  validated.scaffoldStateId = validateStateId(options.scaffoldStateId)
  return validated
}

function avoidedEdges (value) {
  if (!Array.isArray(value) || value.length > MAX_AVOID_EDGES) {
    fail(
      "PROTOCOL_ERROR",
      `avoid must be an array of at most ${MAX_AVOID_EDGES} entries`
    )
  }
  return value.map((raw, index) => {
    const name = `avoid[${index}]`
    const edge = exactNestedFields(raw, AVOID_FIELDS, name)
    if (typeof edge.kind !== "string" || !MOVEMENT_KINDS.has(edge.kind)) {
      fail("PROTOCOL_ERROR", `${name}.kind is not a supported movement kind`)
    }
    const side = edge.side
    if (side !== null && side !== -1 && side !== 1) {
      fail("PROTOCOL_ERROR", `${name}.side must be null, -1, or 1`)
    }
    if (edge.kind === "NEO" && side === null) {
      fail("PROTOCOL_ERROR", `${name}.side is required for NEO`)
    }
    if (edge.kind !== "NEO" && side !== null) {
      fail("PROTOCOL_ERROR", `${name}.side must be null for non-NEO moves`)
    }
    return {
      kind: edge.kind,
      entry: movementEndpoint(edge.entry, `${name}.entry`),
      exit: movementEndpoint(edge.exit, `${name}.exit`),
      side
    }
  })
}

function validateBlockTuple (tuple, index) {
  if (!Array.isArray(tuple) || tuple.length !== 4) {
    fail("PROTOCOL_ERROR", `blocks[${index}] must be [x,y,z,stateId]`)
  }
  return [
    validateWorldCoordinate(tuple[0], `blocks[${index}][0]`),
    validateY(tuple[1], `blocks[${index}][1]`),
    validateWorldCoordinate(tuple[2], `blocks[${index}][2]`),
    validateStateId(tuple[3])
  ]
}

function validateInbound (raw) {
  const message = objectValue(raw)
  exactFields(message)
  switch (message.type) {
    case "hello":
      if (message.protocol !== PROTOCOL_VERSION) {
        fail("PROTOCOL_ERROR", `expected protocol ${PROTOCOL_VERSION}`)
      }
      if (message.minecraft !== "1.8.9") {
        fail("PROTOCOL_ERROR", "only Minecraft 1.8.9 is supported")
      }
      return { type: "hello", protocol: PROTOCOL_VERSION, minecraft: "1.8.9" }

    case "world_reset":
      return {
        type: message.type,
        epoch: safeInteger(message.epoch, "epoch"),
        revision: safeInteger(message.revision, "revision"),
        dimension: integer(message.dimension, "dimension")
      }

    case "chunk_replace": {
      const blocks = message.blocks
      if (!Array.isArray(blocks) || blocks.length > MAX_CHUNK_BLOCKS) {
        fail("PROTOCOL_ERROR", `blocks must be an array of at most ${MAX_CHUNK_BLOCKS} entries`)
      }
      return {
        type: message.type,
        epoch: safeInteger(message.epoch, "epoch"),
        revision: safeInteger(message.revision, "revision"),
        cx: chunkCoordinate(message.cx, "cx"),
        cz: chunkCoordinate(message.cz, "cz"),
        blocks: blocks.map(validateBlockTuple)
      }
    }

    case "block_delta":
      return {
        type: message.type,
        epoch: safeInteger(message.epoch, "epoch"),
        revision: safeInteger(message.revision, "revision"),
        x: validateWorldCoordinate(message.x, "x"),
        y: validateY(message.y),
        z: validateWorldCoordinate(message.z, "z"),
        stateId: validateStateId(message.stateId)
      }

    case "chunk_unload":
      return {
        type: message.type,
        epoch: safeInteger(message.epoch, "epoch"),
        revision: safeInteger(message.revision, "revision"),
        cx: chunkCoordinate(message.cx, "cx"),
        cz: chunkCoordinate(message.cz, "cz")
      }

    case "state":
      return {
        type: message.type,
        epoch: safeInteger(message.epoch, "epoch"),
        worldRevision: safeInteger(message.worldRevision, "worldRevision"),
        sequence: safeInteger(message.sequence, "sequence"),
        x: finiteNumber(message.x, "x"),
        y: finiteNumber(message.y, "y"),
        z: finiteNumber(message.z, "z"),
        vx: finiteNumber(message.vx, "vx"),
        vy: finiteNumber(message.vy, "vy"),
        vz: finiteNumber(message.vz, "vz"),
        yaw: finiteNumber(message.yaw, "yaw"),
        pitch: finiteNumber(message.pitch, "pitch"),
        onGround: booleanValue(message.onGround, "onGround"),
        inWater: booleanValue(message.inWater, "inWater"),
        foodLevel: boundedInteger(message.foodLevel, "foodLevel", 0, 20),
        health: boundedNumber(message.health, "health", 0, 2048),
        air: boundedInteger(message.air, "air", 0, 300),
        inLava: booleanValue(message.inLava, "inLava"),
        onClimbable: booleanValue(message.onClimbable, "onClimbable")
      }

    case "goto":
      return {
        type: message.type,
        requestId: safeInteger(message.requestId, "requestId"),
        epoch: safeInteger(message.epoch, "epoch"),
        worldRevision: safeInteger(message.worldRevision, "worldRevision"),
        stateSequence: safeInteger(message.stateSequence, "stateSequence"),
        goal: goalVector(message.goal),
        options: traversalOptions(message.options),
        avoid: avoidedEdges(message.avoid)
      }

    case "cancel":
      return {
        type: message.type,
        requestId: safeInteger(message.requestId, "requestId")
      }

    default:
      fail("PROTOCOL_ERROR", `unknown message type: ${message.type}`)
  }
}

function parseLine (line) {
  let value
  try {
    value = JSON.parse(line)
  } catch (error) {
    fail("PROTOCOL_ERROR", `invalid JSON: ${error.message}`)
  }
  return validateInbound(value)
}

function assertLineLength (byteLength) {
  if (byteLength > MAX_LINE_BYTES) {
    fail("PROTOCOL_ERROR", `message exceeds ${MAX_LINE_BYTES} bytes`)
  }
}

module.exports = {
  PROTOCOL_VERSION,
  MAX_LINE_BYTES,
  MAX_AVOID_EDGES,
  MOVEMENT_KINDS,
  MIN_COORD,
  MAX_COORD,
  assertLineLength,
  parseLine,
  validateInbound
}
