"use strict"

const { descriptors, runs } = require("./state-data")

const MAX_STATE_ID = 65535
const VANILLA_TABLE_SIZE = 4096
const SLIME_BLOCK_ID = 165
const UNKNOWN = Object.freeze({
  shapes: Object.freeze([[0, 0, 0, 1, 1, 1]]),
  liquid: false,
  climbable: false,
  hazard: true
})

const normalizedDescriptors = descriptors.map((descriptor) => Object.freeze({
  shapes: Object.freeze(descriptor.s.map((shape) => Object.freeze(shape.slice()))),
  liquid: descriptor.l === 1,
  climbable: descriptor.c === 1,
  hazard: descriptor.h === 1
}))

const stateTable = new Array(VANILLA_TABLE_SIZE)
for (const [start, end, descriptorIndex] of runs) {
  for (let stateId = start; stateId <= end; stateId++) {
    const descriptor = normalizedDescriptors[descriptorIndex]


    stateTable[stateId] = (stateId >> 4) === SLIME_BLOCK_ID
      ? Object.freeze({
          shapes: descriptor.shapes,
          liquid: descriptor.liquid,
          climbable: descriptor.climbable,
          hazard: true
        })
      : descriptor
  }
}

function descriptorForState (stateId) {
  if (!Number.isInteger(stateId) || stateId < 0 || stateId > MAX_STATE_ID) {
    return UNKNOWN
  }
  return stateTable[stateId] || UNKNOWN
}

function isForbidden (descriptor) {
  return descriptor.liquid || descriptor.climbable || descriptor.hazard
}

module.exports = {
  MAX_STATE_ID,
  UNKNOWN,
  descriptorForState,
  isForbidden
}
