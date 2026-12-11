// Minimal Agent Client Protocol (JSON-RPC over stdio) client for `kiro-cli acp`.
import { spawn } from 'node:child_process'
import { EventEmitter } from 'node:events'
import readline from 'node:readline'

export class AcpClient extends EventEmitter {
  constructor({ cwd, bin = 'kiro-cli', args = ['acp'] }) {
    super()
    this.cwd = cwd
    this.bin = bin
    this.args = args
    this.nextId = 1
    this.pending = new Map()
    this.proc = null
    this.ready = null
  }

  start() {
    if (this.ready) return this.ready
    this.proc = spawn(this.bin, this.args, { cwd: this.cwd, stdio: ['pipe', 'pipe', 'pipe'] })
    readline.createInterface({ input: this.proc.stdout }).on('line', (l) => this.#onLine(l))
    this.proc.stderr.on('data', (d) => this.emit('stderr', String(d)))
    this.proc.on('error', (e) => this.#onExit(e.message))
    this.proc.on('exit', (code) => this.#onExit(`kiro-cli acp exited (${code})`))
    this.ready = this.request('initialize', {
      protocolVersion: 1,
      clientCapabilities: { fs: { readTextFile: false, writeTextFile: false }, terminal: false },
      clientInfo: { name: 'foremen-devtools', version: '0.1.0' },
    })
    return this.ready
  }

  #onExit(reason) {
    for (const { reject } of this.pending.values()) reject(new Error(reason))
    this.pending.clear()
    this.proc = null
    this.ready = null
    this.emit('exit', reason)
  }

  #write(obj) {
    if (!this.proc) throw new Error('kiro-cli acp is not running')
    this.proc.stdin.write(JSON.stringify(obj) + '\n')
  }

  request(method, params) {
    const id = this.nextId++
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject })
      try {
        this.#write({ jsonrpc: '2.0', id, method, params })
      } catch (e) {
        this.pending.delete(id)
        reject(e)
      }
    })
  }

  notify(method, params) {
    this.#write({ jsonrpc: '2.0', method, params })
  }

  respond(id, result) {
    this.#write({ jsonrpc: '2.0', id, result })
  }

  respondError(id, code, message) {
    this.#write({ jsonrpc: '2.0', id, error: { code, message } })
  }

  #onLine(line) {
    let msg
    try {
      msg = JSON.parse(line)
    } catch {
      return
    }
    if (msg.method && msg.id !== undefined) return this.emit('agent-request', msg)
    if (msg.method) return this.emit('notification', msg)
    const p = this.pending.get(msg.id)
    if (!p) return
    this.pending.delete(msg.id)
    if (msg.error) p.reject(new Error(msg.error.message || 'ACP error'))
    else p.resolve(msg.result)
  }

  stop() {
    this.proc?.kill()
  }
}
