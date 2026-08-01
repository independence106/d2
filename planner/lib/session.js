"use strict"

const { WorldStore } = require("./world-store")
const { findPath } = require("./path-planner")
const {
  PROTOCOL_VERSION,
  MAX_LINE_BYTES,
  assertLineLength,
  validateInbound
} = require("./protocol")
const { DinoPathError } = require("./faults")

const PUBLIC_ERROR_CODES = new Set([
  "CANCELED",
  "STALE_WORLD",
  "STALE_STATE",
  "INVALID_REQUEST",
  "INVALID_START",
  "PROTOCOL_ERROR"
])

const SYNC_MESSAGE_TYPES = new Set([
  "world_reset",
  "chunk_replace",
  "block_delta",
  "chunk_unload"
])

function publicErrorCode (error) {
  if (!error || typeof error !== "object") return "ERROR"
  if (error.code === "INVALID_START") return "INVALID_REQUEST"
  if (PUBLIC_ERROR_CODES.has(error.code)) return error.code
  if ([
    "REVISION_ERROR",
    "EPOCH_ERROR",
    "WORLD_NOT_READY",
    "CHUNK_COORDINATE_ERROR",
    "CHUNK_NOT_LOADED"
  ].includes(error.code)) {
    return "PROTOCOL_ERROR"
  }
  return "ERROR"
}

class PlannerSession {
  constructor ({ socket, planner = findPath, limits = {} }) {
    this.socket = socket
    this.planner = planner
    this.limits = Object.assign({}, limits)
    this.world = new WorldStore()
    this.latestState = null
    this.lastRequestId = -1
    this.active = null
    this.handshakeComplete = false
    this.closed = false
    this.buffer = Buffer.alloc(0)

    this.onDataBound = (data) => this.onData(data)
    this.onCloseBound = () => this.close()
    socket.on("data", this.onDataBound)
    socket.once("close", this.onCloseBound)
    socket.once("error", this.onCloseBound)
  }

  send (message) {
    if (this.closed || this.socket.destroyed) return
    try {
      this.socket.write(`${JSON.stringify(message)}\n`)
    } catch (error) {
      this.close()
    }
  }

  sendStatus (requestId, status, detail, reason = status) {
    const message = {
      type: "status",
      protocol: PROTOCOL_VERSION,
      requestId: requestId ?? null,
      status,
      reason,
      detail: detail || ""
    }
    if (this.world.epoch !== null) {
      message.epoch = this.world.epoch
      message.worldRevision = this.world.revision
    }
    this.send(message)
  }

  failLine (requestId, error) {
    const status = publicErrorCode(error)
    const detail = error && error.message ? error.message : String(error)
    const reason = error && typeof error.code === "string"
      ? error.code
      : status
    this.sendStatus(requestId, status, detail, reason)
  }

  abortActive (status, detail) {
    const active = this.active
    if (!active) return false
    this.active = null
    active.controller.abort()
    this.sendStatus(active.requestId, status, detail)
    return true
  }

  requireCurrentWorld (epoch, revision) {
    this.world.requireEpoch(epoch)
    if (revision !== this.world.revision) {
      throw new DinoPathError(
        "STALE_WORLD",
        `world revision ${revision} does not match ${this.world.revision}`
      )
    }
  }

  acceptState (message) {
    this.requireCurrentWorld(message.epoch, message.worldRevision)
    if (this.latestState && message.sequence <= this.latestState.sequence) {
      throw new DinoPathError(
        "STALE_STATE",
        `state sequence ${message.sequence} is not newer than ${this.latestState.sequence}`
      )
    }
    this.latestState = message
  }

  startGoto (message) {
    this.requireCurrentWorld(message.epoch, message.worldRevision)
    const state = this.latestState
    if (!state) {
      throw new DinoPathError("STALE_STATE", "goto requires a current state snapshot")
    }
    if (state.epoch !== message.epoch ||
        state.worldRevision !== message.worldRevision ||
        state.sequence !== message.stateSequence) {
      throw new DinoPathError(
        "STALE_STATE",
        "goto does not reference the latest state snapshot"
      )
    }

    if (message.requestId <= this.lastRequestId) {
      throw new DinoPathError(
        "INVALID_REQUEST",
        `requestId ${message.requestId} is not newer than ${this.lastRequestId}`
      )
    }
    this.lastRequestId = message.requestId
    this.abortActive("CANCELED", "superseded by a newer goto request")
    const active = {
      requestId: message.requestId,
      epoch: message.epoch,
      worldRevision: message.worldRevision,
      stateSequence: message.stateSequence,
      state: Object.assign({}, state),
      goal: message.goal.slice(),
      options: Object.assign({}, message.options),
      avoid: message.avoid.map((edge) => Object.assign({}, edge)),
      controller: new AbortController()
    }
    this.active = active
    void this.runGoto(active)
  }

  async runGoto (active) {
    try {
      const state = active.state
      const options = active.options
      if (state.inLava) {
        throw new DinoPathError(
          "INVALID_REQUEST",
          "lava starts are unsupported"
        )
      }
      if (state.inWater && !options.allowSwim) {
        throw new DinoPathError(
          "INVALID_REQUEST",
          "water start requires allowSwim"
        )
      }
      if (state.onClimbable && !options.allowClimb) {
        throw new DinoPathError(
          "INVALID_REQUEST",
          "climbable start requires allowClimb"
        )
      }
      if (!state.onGround &&
          !(state.inWater && options.allowSwim) &&
          !(state.onClimbable && options.allowClimb)) {
        throw new DinoPathError(
          "INVALID_REQUEST",
          "airborne starts are unsupported"
        )
      }

      const result = await this.planner({
        world: this.world,
        state: active.state,
        goal: active.goal,
        signal: active.controller.signal,
        limits: this.limits,
        options: active.options,
        avoid: active.avoid
      })
      if (this.closed || this.active !== active) return
      this.active = null

      if (result.status === "SUCCESS") {
        this.send({
          type: "path",
          protocol: PROTOCOL_VERSION,
          requestId: active.requestId,
          epoch: active.epoch,
          worldRevision: active.worldRevision,
          stateSequence: active.stateSequence,
          status: "SUCCESS",
          start: [active.state.x, active.state.y, active.state.z],
          goal: active.goal,
          moves: result.moves
        })
        return
      }

      if (["ARRIVED", "NO_PATH", "TIMEOUT", "LIMIT"].includes(result.status)) {
        const details = {
          ARRIVED: "already at goal",
          NO_PATH: "no supported path in loaded chunks",
          TIMEOUT: "path generation timed out",
          LIMIT: "path generation reached its search bound"
        }
        this.sendStatus(
          active.requestId,
          result.status,
          typeof result.detail === "string"
            ? result.detail
            : details[result.status],
          typeof result.reason === "string" ? result.reason : result.status
        )
        return
      }
      throw new DinoPathError("ERROR", `planner returned invalid status: ${result.status}`)
    } catch (error) {
      if (this.closed || this.active !== active) return
      this.active = null
      this.failLine(active.requestId, error)
    }
  }

  handleMessage (message) {
    if (!this.handshakeComplete) {
      if (message.type !== "hello") {
        throw new DinoPathError("PROTOCOL_ERROR", "hello must be the first message")
      }
      this.handshakeComplete = true
      this.send({
        type: "ready",
        protocol: PROTOCOL_VERSION,
        minecraft: "1.8.9"
      })
      return
    }

    if (message.type === "hello") {
      throw new DinoPathError("PROTOCOL_ERROR", "hello was already accepted")
    }

    switch (message.type) {
      case "world_reset":
        this.world.reset(message)
        this.latestState = null
        this.abortActive("STALE_WORLD", "world reset invalidated the request")
        return

      case "chunk_replace":
        this.world.replaceChunk(message)
        this.abortActive("STALE_WORLD", "chunk replacement invalidated the request")
        return

      case "block_delta":
        this.world.applyBlockDelta(message)
        this.abortActive("STALE_WORLD", "block update invalidated the request")
        return

      case "chunk_unload":
        this.world.unloadChunk(message)
        this.abortActive("STALE_WORLD", "chunk unload invalidated the request")
        return

      case "state":
        this.acceptState(message)
        return

      case "goto":
        this.startGoto(message)
        return

      case "cancel":
        if (!this.active || this.active.requestId !== message.requestId) {
          throw new DinoPathError(
            "INVALID_REQUEST",
            `no active request ${message.requestId} to cancel`
          )
        }
        this.abortActive("CANCELED", "request canceled")
        return

      default:
        throw new DinoPathError("PROTOCOL_ERROR", `unknown message type: ${message.type}`)
    }
  }

  handleLine (line) {
    let message
    let inboundType
    try {
      if (line.length === 0) {
        throw new DinoPathError("PROTOCOL_ERROR", "empty protocol line")
      }
      const text = line.toString("utf8")
      let raw
      try {
        raw = JSON.parse(text)
      } catch (error) {
        throw new DinoPathError("PROTOCOL_ERROR", `invalid JSON: ${error.message}`)
      }
      inboundType = raw && raw.type
      message = validateInbound(raw)
      inboundType = message.type
      this.handleMessage(message)
    } catch (error) {
      this.failLine(message && message.requestId, error)
      if (this.handshakeComplete && SYNC_MESSAGE_TYPES.has(inboundType)) {


        this.endForOversize()
      }
    }
  }

  onData (data) {
    if (this.closed) return
    const chunk = Buffer.isBuffer(data) ? data : Buffer.from(data)
    this.buffer = this.buffer.length === 0
      ? chunk
      : Buffer.concat([this.buffer, chunk])

    let newline
    while ((newline = this.buffer.indexOf(0x0A)) !== -1) {
      const line = this.buffer.subarray(0, newline)
      this.buffer = this.buffer.subarray(newline + 1)
      try {
        assertLineLength(line.length)
      } catch (error) {
        this.failLine(null, error)
        this.endForOversize()
        return
      }
      this.handleLine(line)
      if (this.closed) return
    }

    if (this.buffer.length > MAX_LINE_BYTES) {
      this.failLine(
        null,
        new DinoPathError(
          "PROTOCOL_ERROR",
          `message exceeds ${MAX_LINE_BYTES} bytes`
        )
      )
      this.endForOversize()
    }
  }

  endForOversize () {
    this.close()
    if (!this.socket.destroyed) {
      if (typeof this.socket.end === "function") this.socket.end()
      else if (typeof this.socket.destroy === "function") this.socket.destroy()
    }
  }

  close (destroySocket = false) {
    if (this.closed) return
    this.closed = true
    if (this.active) {
      const active = this.active
      this.active = null
      active.controller.abort()
    }
    this.buffer = Buffer.alloc(0)
    if (destroySocket && !this.socket.destroyed && typeof this.socket.destroy === "function") {
      this.socket.destroy()
    }
  }
}

function createSession (options) {
  return new PlannerSession(options)
}

module.exports = createSession
module.exports.PlannerSession = PlannerSession
module.exports.publicErrorCode = publicErrorCode
