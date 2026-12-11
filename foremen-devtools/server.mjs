#!/usr/bin/env node
// Foremen DevTools: local server that renders Foremen (localhost or dev) through a reverse proxy,
// adds an element/area annotation overlay and a Kiro chat panel backed by real Kiro CLI sessions.
import http from 'node:http'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { createProxy } from './lib/proxy.mjs'
import { SessionHub } from './lib/sessions.mjs'
import { createStore } from './lib/store.mjs'
import { collectChanges, heads } from './lib/changes.mjs'
import { Jobs } from './lib/jobs.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(here, '..')
const PORT = Number(process.env.DEVTOOLS_PORT || 4100)
const PUBLIC = path.join(here, 'public')

const TARGETS = {
  localhost: { label: 'Localhost', base: process.env.DEVTOOLS_LOCAL_URL || 'http://localhost:3000' },
  dev: { label: 'Dev', base: process.env.DEVTOOLS_DEV_URL || 'https://dev.foremen.eu' },
}

const store = createStore(path.join(here, '.data'))
const hub = new SessionHub({ cwd: ROOT })
const jobs = new Jobs({ root: ROOT })
hub.autoApprove = !!store.get().autoApprove

const targetUrl = () => {
  const mode = store.get().target
  return mode && TARGETS[mode] ? new URL(TARGETS[mode].base) : null
}
// Recent API calls seen by the proxy (for "attach a reproduction to an annotation").
const net = { recording: true, calls: [] }
const proxy = createProxy({
  getTarget: targetUrl,
  isRecording: () => net.recording,
  onCall: (call) => {
    net.calls.push(call)
    if (net.calls.length > 200) net.calls.shift()
    broadcast({ type: 'net', call })
  },
})

// ---- SSE -------------------------------------------------------------------------------------
const clients = new Set()
const broadcast = (event) => {
  const data = `data: ${JSON.stringify(event)}\n\n`
  for (const c of clients) c.write(data)
}
hub.on('event', broadcast)
jobs.on('event', broadcast)
setInterval(() => {
  for (const c of clients) c.write(': ka\n\n')
}, 20000)

// ---- helpers ---------------------------------------------------------------------------------
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
}

const json = (res, code, body) => {
  res.writeHead(code, { 'content-type': 'application/json', 'cache-control': 'no-store' })
  res.end(JSON.stringify(body))
}

const readBody = (req) =>
  new Promise((resolve, reject) => {
    const chunks = []
    req.on('data', (c) => chunks.push(c))
    req.on('end', () => {
      try {
        resolve(chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {})
      } catch (e) {
        reject(e)
      }
    })
    req.on('error', reject)
  })

function serveStatic(res, rel) {
  const file = path.normalize(path.join(PUBLIC, rel === '' || rel === '/' ? 'index.html' : rel))
  if (!file.startsWith(PUBLIC) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    res.writeHead(404)
    return res.end('Not found')
  }
  res.writeHead(200, { 'content-type': MIME[path.extname(file)] || 'application/octet-stream', 'cache-control': 'no-store' })
  fs.createReadStream(file).pipe(res)
}

// ---- API -------------------------------------------------------------------------------------
async function api(req, res, url) {
  const p = url.pathname.replace('/__dt/api', '')
  const method = req.method

  if (p === '/events' && method === 'GET') {
    res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-store', connection: 'keep-alive' })
    res.write(': hello\n\n')
    clients.add(res)
    req.on('close', () => clients.delete(res))
    return
  }

  if (p === '/state' && method === 'GET') {
    const mode = store.get().target
    return json(res, 200, {
      root: ROOT,
      mode,
      targets: TARGETS,
      base: mode ? TARGETS[mode].base : null,
      jobs: jobs.snapshot(),
      permissions: hub.pendingPermissions(),
      autoApprove: hub.autoApprove,
    })
  }

  if (p === '/net' && method === 'GET') return json(res, 200, { recording: net.recording, calls: net.calls })
  if (p === '/net' && method === 'DELETE') {
    net.calls = []
    broadcast({ type: 'net-cleared' })
    return json(res, 200, { ok: true })
  }
  if (p === '/net/record' && method === 'POST') {
    net.recording = !!(await readBody(req)).on
    broadcast({ type: 'net-recording', on: net.recording })
    return json(res, 200, { recording: net.recording })
  }

  if (p === '/target' && method === 'POST') {
    const { mode } = await readBody(req)
    if (!TARGETS[mode]) return json(res, 400, { error: 'unknown target' })
    store.get().target = mode
    store.save()
    return json(res, 200, { mode, base: TARGETS[mode].base })
  }

  if (p === '/sessions' && method === 'GET') {
    try {
      return json(res, 200, { sessions: await hub.list() })
    } catch (e) {
      return json(res, 502, { error: e.message })
    }
  }

  if (p === '/sessions' && method === 'POST') {
    const id = await hub.create()
    store.get().baselines[id] = await heads(ROOT)
    store.save()
    return json(res, 200, { sessionId: id })
  }

  let m = p.match(/^\/sessions\/([^/]+)\/(open|prompt|cancel)$/)
  if (m) {
    const [, id, action] = m
    if (action === 'open' && method === 'POST') {
      const updates = await hub.open(id)
      const s = store.get()
      if (!s.baselines[id]) {
        s.baselines[id] = await heads(ROOT)
        store.save()
      }
      return json(res, 200, { updates, running: hub.running.has(id) })
    }
    if (action === 'prompt' && method === 'POST') {
      const { text } = await readBody(req)
      if (!text?.trim()) return json(res, 400, { error: 'empty prompt' })
      await hub.prompt(id, text)
      return json(res, 200, { ok: true })
    }
    if (action === 'cancel' && method === 'POST') {
      hub.cancel(id)
      return json(res, 200, { ok: true })
    }
  }

  if (p === '/auto-approve' && method === 'POST') {
    const { on } = await readBody(req)
    hub.setAutoApprove(on)
    store.get().autoApprove = hub.autoApprove
    store.save()
    return json(res, 200, { on: hub.autoApprove })
  }

  if (p === '/permission' && method === 'POST') {
    const { id, optionId } = await readBody(req)
    return json(res, 200, { ok: hub.resolvePermission(String(id), optionId) })
  }

  // Annotations are owned by the browser; the server only persists them per session.
  m = p.match(/^\/annotations\/([^/]+)$/)
  if (m) {
    const s = store.get()
    if (method === 'GET') return json(res, 200, { annotations: s.annotations[m[1]] || [] })
    if (method === 'PUT') {
      const { annotations } = await readBody(req)
      s.annotations[m[1]] = Array.isArray(annotations) ? annotations : []
      store.save()
      return json(res, 200, { ok: true })
    }
  }

  // Move draft annotations (made before a session existed) into the new session.
  if (p === '/annotations-adopt' && method === 'POST') {
    const { from, to } = await readBody(req)
    const s = store.get()
    s.annotations[to] = [...(s.annotations[to] || []), ...(s.annotations[from] || [])]
    delete s.annotations[from]
    store.save()
    return json(res, 200, { annotations: s.annotations[to] })
  }

  m = p.match(/^\/changes\/([^/]+)$/)
  if (m && method === 'GET') {
    const baseline = store.get().baselines[m[1]] || {}
    return json(res, 200, { baseline, ...(await collectChanges(ROOT, baseline)) })
  }

  m = p.match(/^\/baseline\/([^/]+)$/)
  if (m && method === 'POST') {
    store.get().baselines[m[1]] = await heads(ROOT)
    store.save()
    return json(res, 200, { ok: true })
  }

  if (p === '/jobs/restart-local' && method === 'POST') {
    const { services } = await readBody(req)
    const ok = ['backend', 'frontend']
    const list = (services || []).filter((s) => ok.includes(s))
    if (!list.length) return json(res, 400, { error: 'no services to restart' })
    return json(res, 200, { id: await jobs.restartLocal(list) })
  }

  if (p === '/jobs/watch-deploy' && method === 'POST') {
    await jobs.watchDeploy()
    return json(res, 200, { ok: true })
  }
  if (p === '/jobs/watch-deploy' && method === 'DELETE') {
    jobs.stopWatch()
    return json(res, 200, { ok: true })
  }

  return json(res, 404, { error: 'not found' })
}

// ---- server ----------------------------------------------------------------------------------
const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host}`)
  try {
    if (url.pathname.startsWith('/__dt/api/')) return await api(req, res, url)
    if (url.pathname === '/__dt' || url.pathname.startsWith('/__dt/')) {
      return serveStatic(res, url.pathname.replace(/^\/__dt\/?/, ''))
    }
    // A top-level navigation to the app (deep link, OAuth return) opens inside the shell.
    if (req.method === 'GET' && req.headers['sec-fetch-dest'] === 'document') {
      res.writeHead(302, { location: `/__dt/?open=${encodeURIComponent(req.url)}` })
      return res.end()
    }
    return proxy.handle(req, res)
  } catch (e) {
    if (!res.headersSent) json(res, 500, { error: e.message })
    else res.end()
  }
})
server.on('upgrade', (req, socket, head) => proxy.handleUpgrade(req, socket, head))

server.listen(PORT, '127.0.0.1', () => {
  console.log(`Foremen DevTools: http://localhost:${PORT}/__dt/`)
  console.log(`  repo: ${ROOT}`)
  console.log(`  targets: localhost=${TARGETS.localhost.base}  dev=${TARGETS.dev.base}`)
})
process.on('SIGINT', () => {
  hub.stop()
  process.exit(0)
})
