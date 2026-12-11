// Reverse proxy for the app under test. The browser only ever talks to the devtools origin, so the
// shell can reach into the app iframe (same origin) to pick elements. Works for both targets.
import http from 'node:http'
import https from 'node:https'
import net from 'node:net'
import tls from 'node:tls'

const STRIP_RESPONSE_HEADERS = [
  'content-security-policy',
  'content-security-policy-report-only',
  'x-frame-options',
  'strict-transport-security',
]

const INJECT_TAG = '<script src="/__dt/inject.js"></script>'

function rewriteCookie(cookie) {
  return cookie
    .split(';')
    .map((p) => p.trim())
    .filter((p) => !/^(domain|secure)\b/i.test(p))
    .map((p) => (/^samesite=none$/i.test(p) ? 'SameSite=Lax' : p))
    .join('; ')
}

const SENSITIVE_KEY = /pass|token|secret|authorization|cookie|api[-_]?key|iban|account/i
const KEEP_HEADERS = ['content-type', 'accept', 'accept-language', 'x-requested-with']
const BODY_CAP = 8192

function redactJson(text) {
  try {
    const walk = (v) => {
      if (Array.isArray(v)) return v.map(walk)
      if (v && typeof v === 'object') {
        return Object.fromEntries(
          Object.entries(v).map(([k, x]) => [k, SENSITIVE_KEY.test(k) && typeof x !== 'object' ? '<redacted>' : walk(x)]),
        )
      }
      return v
    }
    return JSON.stringify(walk(JSON.parse(text)))
  } catch {
    return text
  }
}

function bodyText(buf, type, total) {
  if (!buf.length) return ''
  if (!/json|text|xml|x-www-form-urlencoded/i.test(type || '')) return `[${type || 'binary'} ${total} bytes]`
  let t = buf.toString('utf8')
  if (/json/i.test(type || '') && total <= BODY_CAP) t = redactJson(t)
  return total > BODY_CAP ? t + ` ...[truncated, ${total} bytes]` : t
}

export function createProxy({ getTarget, onCall, isRecording = () => false }) {
  function forwardHeaders(req, target) {
    const h = { ...req.headers }
    h.host = target.host
    if (h.origin) h.origin = target.origin
    if (h.referer) {
      try {
        const r = new URL(h.referer)
        h.referer = target.origin + r.pathname + r.search
      } catch {
        delete h.referer
      }
    }
    h['accept-encoding'] = 'identity'
    delete h['x-forwarded-for']
    const dest = req.headers['sec-fetch-dest']
    if (dest === 'iframe' || dest === 'document') {
      delete h['if-none-match']
      delete h['if-modified-since']
    }
    return h
  }

  function handle(req, res) {
    const target = getTarget()
    if (!target) {
      res.writeHead(503, { 'content-type': 'text/plain' })
      res.end('No target selected. Open /__dt/ and pick Localhost or Dev.')
      return
    }
    const lib = target.protocol === 'https:' ? https : http
    const capture = isRecording() && req.url.startsWith('/api/') && !req.url.startsWith('/api/ws')
    const started = Date.now()
    const reqChunks = []
    let reqSize = 0
    if (capture) {
      req.on('data', (c) => {
        reqSize += c.length
        if (reqSize <= BODY_CAP) reqChunks.push(c)
      })
    }
    let reported = false
    const finish = (status, resHeaders, resChunks, resSize, error) => {
      if (!capture || reported) return
      reported = true
      const headers = {}
      for (const k of KEEP_HEADERS) if (req.headers[k]) headers[k] = req.headers[k]
      if (req.headers.authorization) headers.authorization = 'Bearer <TOKEN>'
      onCall?.({
        id: `${started}-${Math.random().toString(36).slice(2, 7)}`,
        at: new Date(started).toISOString(),
        ms: Date.now() - started,
        method: req.method,
        path: req.url,
        url: target.origin + req.url,
        requestHeaders: headers,
        requestBody: bodyText(Buffer.concat(reqChunks), req.headers['content-type'], reqSize),
        status: status || 0,
        responseBody: error ? error : bodyText(Buffer.concat(resChunks), resHeaders?.['content-type'], resSize),
        failed: !status || status >= 400,
      })
    }
    const upstream = lib.request(
      {
        hostname: target.hostname,
        port: target.port || (target.protocol === 'https:' ? 443 : 80),
        path: req.url,
        method: req.method,
        headers: forwardHeaders(req, target),
      },
      (ures) => {
        const resChunks = []
        let resSize = 0
        if (capture) {
          ures.on('data', (c) => {
            resSize += c.length
            if (resSize <= BODY_CAP) resChunks.push(c)
          })
          ures.on('end', () => finish(ures.statusCode, ures.headers, resChunks, resSize))
        }
        const headers = { ...ures.headers }
        for (const k of STRIP_RESPONSE_HEADERS) delete headers[k]
        if (headers.location) {
          headers.location = String(headers.location).replace(target.origin, '')
        }
        if (headers['set-cookie']) {
          headers['set-cookie'] = [].concat(headers['set-cookie']).map(rewriteCookie)
        }
        const type = String(headers['content-type'] || '')
        if (type.includes('text/html')) {
          const chunks = []
          ures.on('data', (c) => chunks.push(c))
          ures.on('end', () => {
            let body = Buffer.concat(chunks).toString('utf8')
            body = /<\/head>/i.test(body)
              ? body.replace(/<\/head>/i, `${INJECT_TAG}</head>`)
              : INJECT_TAG + body
            delete headers.etag
            delete headers['last-modified']
            headers['content-length'] = Buffer.byteLength(body)
            headers['cache-control'] = 'no-store'
            res.writeHead(ures.statusCode, headers)
            res.end(body)
          })
        } else {
          res.writeHead(ures.statusCode, headers)
          ures.pipe(res)
        }
      },
    )
    upstream.on('error', (err) => {
      finish(0, {}, [], 0, `Upstream error: ${err.message}`)
      if (!res.headersSent) res.writeHead(502, { 'content-type': 'text/plain' })
      res.end(`Upstream error (${target.origin}): ${err.message}`)
    })
    req.pipe(upstream)
  }

  // WebSocket (STOMP collab at /api/ws): tunnel the upgrade request byte for byte.
  function handleUpgrade(req, socket, head) {
    const target = getTarget()
    if (!target) return socket.destroy()
    const secure = target.protocol === 'https:'
    const port = Number(target.port || (secure ? 443 : 80))
    const upstream = secure
      ? tls.connect({ host: target.hostname, port, servername: target.hostname })
      : net.connect({ host: target.hostname, port })
    upstream.on(secure ? 'secureConnect' : 'connect', () => {
      const h = forwardHeaders(req, target)
      delete h['accept-encoding']
      let raw = `${req.method} ${req.url} HTTP/1.1\r\n`
      for (const [k, v] of Object.entries(h)) raw += `${k}: ${v}\r\n`
      upstream.write(raw + '\r\n')
      if (head?.length) upstream.write(head)
      socket.pipe(upstream)
      upstream.pipe(socket)
    })
    upstream.on('error', () => socket.destroy())
    socket.on('error', () => upstream.destroy())
  }

  return { handle, handleUpgrade }
}
