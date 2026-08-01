"use strict"

class DinoPathError extends Error {
  constructor (code, message) {
    super(message)
    this.name = "DinoPathError"
    this.code = code
  }
}

function fail (code, message) {
  throw new DinoPathError(code, message)
}

module.exports = { DinoPathError, fail }
