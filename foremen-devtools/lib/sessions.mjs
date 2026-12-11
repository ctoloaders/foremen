// Bridges the browser to real Kiro sessions of this project through `kiro-cli acp`.
import { EventEmitter } from 'node:events'
import { AcpClient } from './acp.mjs'

const MAX_TRANSCRIPT = 20000

// Even in "approve for me" mode these still go to a human (irreversible or outside the usual workflow).
const DANGEROUS = new RegExp(
  [
    String.raw`\brm\s+-[a-z]*[rf]`,
    String.raw`\bsudo\b`,
    String.raw`git\s+push\b.*(--force|--force-with-lease|\s-f\b)`,
    String.raw`git\s+reset\s+--hard`,
    String.raw`git\s+clean\b`,
    String.raw`git\s+(checkout|restore)\s+(--\s+)?\.`,
    String.raw`--no-verify`,
    String.raw`drop\s+(table|database|schema)`,
    String.raw`truncate\s+table`,
    String.raw`delete\s+from\b(?!.*where)`,
    String.raw`docker\s+(system|volume|network)\s+(prune|rm)`,
    String.raw`terraform\s+(destroy|apply)`,
    String.raw`gcloud\b.*\b(delete|destroy)\b`,
    String.raw`\bmkfs\b|\bdd\s+if=`,
    String.raw`curl\b.*\|\s*(sh|bash)`,
  ].join('|'),
  'i',
)

export class SessionHub extends EventEmitter {
  constructor({ cwd }) {
    super()
    this.cwd = cwd
    this.acp = new AcpClient({ cwd })
    this.transcripts = new Map() // sessionId -> raw session/update payloads
    this.loaded = new Set()
    this.running = new Set()
    this.permissions = new Map() // requestId -> { rpcId, sessionId, ... }
    this.permSeq = 1
    this.autoApprove = false

    this.acp.on('notification', (m) => {
      if (m.method !== 'session/update') return
      const { sessionId, update } = m.params || {}
      if (!sessionId || !update) return
      this.#push(sessionId, update)
    })
    this.acp.on('agent-request', (m) => this.#onAgentRequest(m))
    this.acp.on('exit', (reason) => {
      this.loaded.clear()
      this.running.clear()
      this.emit('event', { type: 'agent-exit', reason })
    })
    this.acp.on('stderr', () => {})
  }

  #push(sessionId, update) {
    let t = this.transcripts.get(sessionId)
    if (!t) this.transcripts.set(sessionId, (t = []))
    t.push(update)
    if (t.length > MAX_TRANSCRIPT) t.splice(0, t.length - MAX_TRANSCRIPT)
    this.emit('event', { type: 'update', sessionId, update })
  }

  #onAgentRequest(m) {
    if (m.method === 'session/request_permission') {
      const id = String(this.permSeq++)
      const p = m.params || {}
      const event = { type: 'permission', id, sessionId: p.sessionId, toolCall: p.toolCall, options: p.options || [] }
      this.permissions.set(id, { rpcId: m.id, sessionId: p.sessionId, event })
      if (this.autoApprove && this.#tryAutoApprove(id, event)) return
      this.emit('event', event)
      return
    }
    this.acp.respondError(m.id, -32601, `Method not supported by devtools: ${m.method}`)
  }

  /** Picks the one-time "allow" option unless the call looks dangerous. Returns true when it answered. */
  #tryAutoApprove(id, event) {
    const text = JSON.stringify(event.toolCall || {})
    if (DANGEROUS.test(text)) {
      event.needsManual = true
      return false
    }
    const opt = event.options.find((o) => o.kind === 'allow_once') || event.options.find((o) => /^allow/.test(o.kind || ''))
    if (!opt) return false
    this.resolvePermission(id, opt.optionId)
    this.emit('event', { type: 'auto-approved', sessionId: event.sessionId, title: event.toolCall?.title || 'tool call' })
    return true
  }

  setAutoApprove(on) {
    this.autoApprove = !!on
    if (this.autoApprove) {
      for (const [id, p] of [...this.permissions]) this.#tryAutoApprove(id, p.event)
    }
    this.emit('event', { type: 'auto-approve', on: this.autoApprove })
  }

  resolvePermission(id, optionId) {
    const p = this.permissions.get(id)
    if (!p) return false
    this.permissions.delete(id)
    this.acp.respond(p.rpcId, {
      outcome: optionId ? { outcome: 'selected', optionId } : { outcome: 'cancelled' },
    })
    this.emit('event', { type: 'permission-resolved', id, sessionId: p.sessionId })
    return true
  }

  pendingPermissions() {
    return [...this.permissions.values()].map((p) => p.event)
  }

  async #ensure() {
    await this.acp.start()
  }

  async list() {
    await this.#ensure()
    const out = []
    let cursor
    do {
      const r = await this.acp.request('session/list', { cwd: this.cwd, ...(cursor ? { cursor } : {}) })
      for (const s of r.sessions || []) {
        if (s.cwd === this.cwd) {
          out.push({
            sessionId: s.sessionId,
            title: s.title || 'Untitled',
            updatedAt: s.updatedAt,
            status: s._meta?.kiro?.status,
            running: this.running.has(s.sessionId),
          })
        }
      }
      cursor = r.nextCursor
    } while (cursor)
    out.sort((a, b) => String(b.updatedAt).localeCompare(String(a.updatedAt)))
    return out
  }

  async create() {
    await this.#ensure()
    const r = await this.acp.request('session/new', { cwd: this.cwd, mcpServers: [] })
    this.loaded.add(r.sessionId)
    this.transcripts.set(r.sessionId, [])
    return r.sessionId
  }

  /** Loads (replays) a saved session once per process and returns its transcript. */
  async open(sessionId) {
    await this.#ensure()
    if (!this.loaded.has(sessionId)) {
      this.transcripts.set(sessionId, [])
      this.loaded.add(sessionId)
      try {
        await this.acp.request('session/load', { sessionId, cwd: this.cwd, mcpServers: [] })
      } catch (e) {
        this.loaded.delete(sessionId)
        throw e
      }
    }
    return this.transcripts.get(sessionId) || []
  }

  async prompt(sessionId, text) {
    await this.#ensure()
    if (!this.loaded.has(sessionId)) await this.open(sessionId)
    // The agent does not echo live user prompts, so record them for the transcript.
    this.#push(sessionId, {
      sessionUpdate: 'user_message_chunk',
      content: { type: 'text', text },
      _dtStart: true,
    })
    this.running.add(sessionId)
    this.emit('event', { type: 'turn', sessionId, state: 'running' })
    this.acp
      .request('session/prompt', { sessionId, prompt: [{ type: 'text', text }] })
      .then((r) => this.#endTurn(sessionId, r?.stopReason))
      .catch((e) => this.#endTurn(sessionId, 'error', e.message))
  }

  #endTurn(sessionId, stopReason, error) {
    this.running.delete(sessionId)
    this.emit('event', { type: 'turn', sessionId, state: 'done', stopReason, error })
  }

  cancel(sessionId) {
    try {
      this.acp.notify('session/cancel', { sessionId })
    } catch {
      /* agent not running */
    }
  }

  stop() {
    this.acp.stop()
  }
}
