"use strict"

const net = require("net")
const createSession = require("./lib/session")

const DEFAULT_PORT = 25570
const VERSION = "1.8.9"

function startServer (port = DEFAULT_PORT) {
  let activeSession = null
  const server = net.createServer((socket) => {
    if (activeSession) activeSession.close(true)
    activeSession = createSession({ socket })
    socket.once("close", () => {
      if (activeSession && activeSession.socket === socket) activeSession = null
    })
  })
  server.listen(port, "127.0.0.1")
  return server
}

module.exports = { startServer, VERSION }

if (require.main === module) {
  const port = process.argv[2] === undefined ? DEFAULT_PORT : Number(process.argv[2])
  if (!Number.isInteger(port) || port < 0 || port > 65535) {
    process.stderr.write("[planner] port must be an integer from 0 through 65535\n")
    process.exitCode = 1
  } else {
    const server = startServer(port)
    server.once("listening", () => {
      process.stdout.write(`[planner] ready on 127.0.0.1:${server.address().port}\n`)
    })
  }
}
