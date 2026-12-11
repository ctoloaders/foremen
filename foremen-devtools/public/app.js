// Foremen DevTools shell: iframe + Kiro chat + annotations + changes + review.
const $ = (s, r = document) => r.querySelector(s)
const $$ = (s, r = document) => [...r.querySelectorAll(s)]
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c])
const frame = $('#app')
const DRAFT = '__draft__'

const S = {
  mode: null,
  base: null,
  targets: {},
  sessions: [],
  sid: localStorage.getItem('dt-sid') || null,
  msgs: [],
  opening: false,
  running: new Set(),
  perms: new Map(),
  annotations: [],
  annotateOn: false,
  tab: 'chat',
  loc: '/',
  changes: null,
  jobs: { jobs: [], deploy: null },
  review: { i: 0, followup: false, history: false },
  pushFor: null,
  devtools: localStorage.getItem('dt-on') !== '0',
  root: '',
  viewport: localStorage.getItem('dt-vp') || 'desktop',
  hlId: null,
  modalId: null,
  autoApprove: false,
  repick: null,
  net: { calls: [], recording: true, selected: new Set() },
}

async function api(path, { method = 'GET', body } = {}) {
  const r = await fetch('/__dt/api' + path, {
    method,
    headers: body ? { 'content-type': 'application/json' } : undefined,
    body: body ? JSON.stringify(body) : undefined,
  })
  const data = await r.json().catch(() => ({}))
  if (!r.ok) throw new Error(data.error || r.statusText)
  return data
}

function toast(text, bad) {
  const el = document.createElement('div')
  el.textContent = text
  el.style.cssText = `position:fixed;bottom:16px;left:50%;transform:translateX(-50%);z-index:99;padding:8px 14px;border-radius:8px;color:#fff;background:${bad ? '#b91c1c' : '#334155'};box-shadow:0 4px 16px rgba(0,0,0,.4)`
  document.body.appendChild(el)
  setTimeout(() => el.remove(), 4000)
}

// ---------------------------------------------------------------------------------------------
// Markdown
const FILE_RE = /^[\w@.\-/]+\.[A-Za-z0-9]{1,8}(:\d+)?$/

function fileLink(raw) {
  const text = raw.replace(/&amp;/g, '&')
  if (!text.includes('/') || !FILE_RE.test(text) || !S.root) return null
  const [path, line] = text.split(':')
  const abs = path.startsWith('/') ? path : `${S.root}/${path}`
  return `<a class="filelink" href="kiro://file${abs}${line ? ':' + line : ''}" title="Open in Kiro">${raw}</a>`
}

function inline(escaped) {
  // Stash code spans first so emphasis can wrap them (e.g. **text `code`:**) without touching their content.
  const stash = []
  let t = escaped.replace(/`([^`\n]+)`/g, (_, code) => {
    stash.push(fileLink(code) || `<code>${code}</code>`)
    return `\u0000${stash.length - 1}\u0000`
  })
  t = t
    .replace(/\*\*([^*\n]+)\*\*/g, '<b>$1</b>')
    .replace(/(^|[^*\w])\*([^*\n]+)\*(?![*\w])/g, '$1<i>$2</i>')
    .replace(/\[([^\]]+)\]\((https?:[^)\s]+)\)/g, '<a href="$2" target="_blank" rel="noreferrer">$1</a>')
  return t.replace(/\u0000(\d+)\u0000/g, (_, i) => stash[Number(i)])
}

function codeBlock(lang, code) {
  return `<div class="codeblock"><div class="cb-h"><span>${esc(lang || 'text')}</span><button data-a="copy-code">Copy</button></div><pre><code>${esc(code)}</code></pre></div>`
}

const LIST_RE = /^(\s*)([-*+]|\d+[.)])\s+(.*)$/

function md(text) {
  try {
    return mdBlocks(text)
  } catch {
    return `<p>${esc(text)}</p>`
  }
}

function mdBlocks(text) {
  const lines = String(text).split('\n')
  const out = []
  let i = 0
  let last = -1
  while (i < lines.length) {
    if (i === last) {
      // A branch consumed nothing: emit the line as plain text and move on (guards against infinite loops).
      out.push(`<p>${inline(esc(lines[i]))}</p>`)
      i++
      continue
    }
    last = i
    const l = lines[i]
    let m
    if ((m = l.match(/^\s*```(\w*)/))) {
      const code = []
      i++
      while (i < lines.length && !/^\s*```/.test(lines[i])) code.push(lines[i++])
      i++
      out.push(codeBlock(m[1], code.join('\n')))
      continue
    }
    if (/^\s*$/.test(l)) {
      i++
      continue
    }
    if ((m = l.match(/^(#{1,4})\s+(.*)$/))) {
      out.push(`<h${m[1].length}>${inline(esc(m[2]))}</h${m[1].length}>`)
      i++
      continue
    }
    if (/^\s*([-*_])\1{2,}\s*$/.test(l)) {
      out.push('<hr>')
      i++
      continue
    }
    if (/^>\s?/.test(l)) {
      const q = []
      while (i < lines.length && /^>\s?/.test(lines[i])) q.push(lines[i++].replace(/^>\s?/, ''))
      out.push(`<blockquote>${md(q.join('\n'))}</blockquote>`)
      continue
    }
    if (/^\s*\|.*\|\s*$/.test(l) && i + 1 < lines.length && /^\s*\|?\s*:?-{2,}/.test(lines[i + 1])) {
      const cells = (row) => row.trim().replace(/^\||\|$/g, '').split('|').map((c) => inline(esc(c.trim())))
      const head = cells(l)
      i += 2
      const rows = []
      while (i < lines.length && /^\s*\|.*\|\s*$/.test(lines[i])) rows.push(cells(lines[i++]))
      out.push(
        `<table><thead><tr>${head.map((c) => `<th>${c}</th>`).join('')}</tr></thead><tbody>${rows
          .map((r) => `<tr>${r.map((c) => `<td>${c}</td>`).join('')}</tr>`)
          .join('')}</tbody></table>`,
      )
      continue
    }
    if (LIST_RE.test(l)) {
      const ordered = /^\s*\d/.test(l)
      const base = l.match(LIST_RE)[1].length
      const indentOf = (x) => x.match(/^\s*/)[0].length
      const items = []
      while (i < lines.length) {
        const lm = lines[i].match(LIST_RE)
        if (lm && lm[1].length < base + 2) {
          items.push({ text: lm[3], kids: [] })
          i++
        } else if (
          items.length &&
          (indentOf(lines[i]) >= base + 2 && lines[i].trim() ||
            (/^\s*$/.test(lines[i]) && lines[i + 1] && indentOf(lines[i + 1]) >= base + 2))
        ) {
          items[items.length - 1].kids.push(lines[i].slice(Math.min(base + 2, indentOf(lines[i]))))
          i++
        } else break
      }
      const tag = ordered ? 'ol' : 'ul'
      out.push(`<${tag}>${items.map((it) => `<li>${inline(esc(it.text))}${it.kids.length ? md(it.kids.join('\n')) : ''}</li>`).join('')}</${tag}>`)
      continue
    }
    const para = []
    while (i < lines.length && !/^\s*$/.test(lines[i]) && !/^\s*```/.test(lines[i]) && !/^(#{1,4}\s|>\s?)/.test(lines[i]) && !LIST_RE.test(lines[i])) {
      para.push(lines[i++])
    }
    if (!para.length) {
      para.push(lines[i++])
    }
    out.push(`<p>${inline(esc(para.join('\n'))).replace(/\n/g, '<br>')}</p>`)
  }
  return out.join('')
}

// ---------------------------------------------------------------------------------------------
// Chat transcript
function applyUpdate(msgs, u) {
  const kind = u.sessionUpdate
  const text = typeof u.content?.text === 'string' ? u.content.text : ''
  const last = msgs[msgs.length - 1]
  if (kind === 'user_message_chunk' || kind === 'agent_message_chunk' || kind === 'agent_thought_chunk') {
    const role = kind === 'user_message_chunk' ? 'user' : kind === 'agent_message_chunk' ? 'agent' : 'thought'
    if (last && last.role === role && !u._dtStart) last.text += text
    else msgs.push({ role, text })
  } else if (kind === 'tool_call') {
    msgs.push({ role: 'tool', id: u.toolCallId, title: u.title || 'tool', status: u.status || 'pending', locations: u.locations || [], input: u.rawInput })
  } else if (kind === 'tool_call_update') {
    const m = [...msgs].reverse().find((x) => x.role === 'tool' && x.id === u.toolCallId)
    if (m) {
      if (u.title) m.title = u.title
      if (u.status) m.status = u.status
    }
  }
}

let renderQueued = false
function scheduleChat() {
  if (renderQueued) return
  renderQueued = true
  requestAnimationFrame(() => {
    renderQueued = false
    renderChat()
  })
}

function renderChat() {
  const box = $('#messages')
  const nearBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 80
  let html = ''
  S.chips = []
  S.msgs.forEach((m, idx) => {
    const sig = `${idx}|${m.text?.length ?? 0}|${m.status || ''}|${m.title || ''}`
    if (m._sig === sig) {
      html += m._html
      return
    }
    const before = html
    html = ''
    if (m.role === 'tool') {
      const links = (m.locations || [])
        .filter((l) => l.path)
        .map((l) => `<a href="kiro://file${esc(l.path)}${l.line ? ':' + l.line : ''}" title="Open in Kiro">${esc(l.path.split('/').slice(-2).join('/'))}</a>`)
        .join(' ')
      const detail = m.input ? `<details><summary>${esc(m.title)} ${links}</summary><pre>${esc(JSON.stringify(m.input, null, 2).slice(0, 2500))}</pre></details>` : `<span>${esc(m.title)} ${links}</span>`
      html += `<div class="msg tool"><span class="st ${esc(m.status)}">${esc(m.status)}</span>${detail}</div>`
    } else if (m.role === 'user' && m.text.length > 400) {
      html += `<div class="msg user" data-i="${idx}"><details class="long"><summary>${esc(m.text.slice(0, 120))}…</summary><div class="md">${md(m.text)}</div></details><div class="actions"><button data-a="copy">Copy</button></div></div>`
    } else if (m.role === 'note') {
      html += `<div class="msg note">${esc(m.text)}</div>`
    } else if (m.role === 'thought') {
      html += `<div class="msg thought">${esc(m.text.slice(0, 600))}</div>`
    } else {
      html += `<div class="msg ${m.role}" data-i="${idx}"><div class="md">${md(m.text)}</div><div class="actions"><button data-a="copy">Copy</button>${m.role === 'agent' ? '<button data-a="quote">Reply…</button>' : ''}</div></div>`
    }
    m._sig = sig
    m._html = html
    html = before + html
  })
  const lastAgent = [...S.msgs].reverse().find((m) => m.role === 'agent')
  const isRunning = S.sid && S.running.has(S.sid)
  if (lastAgent && !isRunning && S.msgs[S.msgs.length - 1]?.role !== 'user') {
    const t = lastAgent.text
    const chips = []
    if (/approv|approval|подтверд|одобр|go ahead|proceed|confirm/i.test(t)) {
      chips.push({ label: '✓ Approve all', send: 'Approved. Proceed with all items.' })
      chips.push({ label: 'Approve selected…', fill: 'Approve only these items: ' })
      chips.push({ label: '✎ Request changes', fill: 'Please change: ' })
    }
    chips.push({ label: 'Continue', send: 'Continue.' })
    chips.push({ label: 'Explain', send: 'Explain what you did and why, briefly.' })
    S.chips = chips
    html += `<div class="chips">${chips.map((c, ci) => `<button data-a="chip" data-ci="${ci}">${esc(c.label)}</button>`).join('')}</div>`
  }
  for (const p of S.perms.values()) {
    if (p.sessionId !== S.sid) continue
    html += `<div class="perm ${p.needsManual ? 'manual' : ''}"><b>${p.needsManual ? 'Needs your approval (looks dangerous):' : 'Permission requested:'}</b> ${esc(p.toolCall?.title || 'tool call')}${p.toolCall?.rawInput ? `<details><summary>details</summary><pre style="white-space:pre-wrap">${esc(JSON.stringify(p.toolCall.rawInput, null, 2).slice(0, 2000))}</pre></details>` : ''}<div class="opts">${p.options
      .map((o) => `<button data-perm="${esc(p.id)}" data-opt="${esc(o.optionId)}" class="${/allow/.test(o.kind) ? 'ok' : 'danger'}">${esc(o.name)}</button>`)
      .join('')}</div></div>`
  }
  if (!html) html = '<div class="muted">No messages yet. Write to Kiro or add annotations.</div>'
  box.innerHTML = html
  if (nearBottom) box.scrollTop = box.scrollHeight
  renderPermBanner()
  const running = S.sid && S.running.has(S.sid)
  $('#run-state').textContent = [...S.perms.values()].some((p) => p.sessionId === S.sid) ? '⏸ waiting for approval' : running ? '● working…' : ''
  $('#stop').hidden = !running
  $('#send').hidden = !!running
}


function setAutoUi(on) {
  S.autoApprove = on
  $('#auto-approve').checked = on
  $('#auto-wrap').classList.toggle('on', on)
  document.body.classList.toggle('auto-on', on)
}
$('#auto-approve').addEventListener('change', async (e) => {
  const on = e.target.checked
  if (on && !confirm('Kiro will run its tool requests (edits, commands) without asking you, in every session. Dangerous commands (rm -rf, force-push, DROP…) still ask. Turn on “Approve for me”?')) {
    e.target.checked = false
    return
  }
  try {
    await api('/auto-approve', { method: 'POST', body: { on } })
  } catch (err) {
    e.target.checked = !on
    toast(err.message, true)
  }
})

// Approvals requested by sessions other than the open one (the agent blocks until answered).
function renderPermBanner() {
  const el = $('#perm-banner')
  const others = [...S.perms.values()].filter((p) => p.sessionId !== S.sid)
  if (!others.length) {
    el.hidden = true
    return
  }
  const bySession = new Map()
  others.forEach((p) => bySession.set(p.sessionId, (bySession.get(p.sessionId) || 0) + 1))
  el.hidden = false
  el.innerHTML = `<b>⏸ Kiro is waiting for your approval in other sessions</b>${[...bySession].map(([sid, n]) => {
    const t = S.sessions.find((x) => x.sessionId === sid)?.title || sid
    return `<div class="row"><span>${esc(t)} (${n})</span><button data-open-session="${esc(sid)}">Open</button></div>`
  }).join('')}`
}
$('#perm-banner').addEventListener('click', (e) => {
  const b = e.target.closest('[data-open-session]')
  if (!b) return
  $('#session-select').value = b.dataset.openSession
  selectSession(b.dataset.openSession)
})

$('#messages').addEventListener('click', async (e) => {
  const perm = e.target.closest('button[data-perm]')
  if (perm) {
    S.perms.delete(perm.dataset.perm)
    renderChat()
    await api('/permission', { method: 'POST', body: { id: perm.dataset.perm, optionId: perm.dataset.opt } })
    return
  }
  const b = e.target.closest('button[data-a]')
  if (!b) return
  const copy = async (text) => {
    await navigator.clipboard.writeText(text)
    toast('Copied')
  }
  if (b.dataset.a === 'copy-code') return copy(b.closest('.codeblock').querySelector('code').textContent)
  if (b.dataset.a === 'copy') return copy(S.msgs[Number(b.closest('.msg').dataset.i)].text)
  if (b.dataset.a === 'quote') {
    const t = S.msgs[Number(b.closest('.msg').dataset.i)].text.split('\n').slice(0, 6).map((l) => '> ' + l).join('\n')
    $('#input').value = t + '\n\n'
    $('#input').focus()
    return
  }
  if (b.dataset.a === 'chip') {
    const c = S.chips[Number(b.dataset.ci)]
    if (c.fill) {
      $('#input').value = c.fill
      $('#input').focus()
    } else {
      sendMessage(c.send).catch((err) => toast(err.message, true))
    }
  }
})

// ---------------------------------------------------------------------------------------------
// Sessions
const annKey = () => S.sid || DRAFT

async function loadSessions() {
  try {
    S.sessions = (await api('/sessions')).sessions
  } catch (e) {
    toast('Kiro sessions: ' + e.message, true)
  }
  const sel = $('#session-select')
  sel.innerHTML =
    `<option value="">— new (no session yet) —</option>` +
    S.sessions
      .map((s) => `<option value="${esc(s.sessionId)}" ${s.sessionId === S.sid ? 'selected' : ''}>${[...S.perms.values()].some((p) => p.sessionId === s.sessionId) ? '⏸ ' : S.running.has(s.sessionId) ? '● ' : ''}${esc(s.title)} · ${esc(String(s.updatedAt || '').slice(5, 16).replace('T', ' '))}</option>`)
      .join('')
  if (S.sid && !S.sessions.some((s) => s.sessionId === S.sid)) sel.value = ''
}

async function selectSession(sid) {
  S.sid = sid || null
  if (sid) localStorage.setItem('dt-sid', sid)
  else localStorage.removeItem('dt-sid')
  S.msgs = []
  S.changes = null
  S.review.i = 0
  clearHighlight()
  S.opening = !!sid
  renderChat()
  if (sid) {
    try {
      const { updates, running } = await api(`/sessions/${sid}/open`, { method: 'POST' })
      const msgs = []
      for (const u of updates) applyUpdate(msgs, u)
      S.msgs = msgs
      if (running) S.running.add(sid)
    } catch (e) {
      toast('Could not open session: ' + e.message, true)
    }
  }
  S.opening = false
  await loadAnnotations()
  renderAll()
}

async function ensureSession() {
  if (S.sid) return S.sid
  const { sessionId } = await api('/sessions', { method: 'POST' })
  const draft = S.annotations
  S.sid = sessionId
  localStorage.setItem('dt-sid', sessionId)
  if (draft.length) {
    await api('/annotations-adopt', { method: 'POST', body: { from: DRAFT, to: sessionId } })
  }
  await loadSessions()
  return sessionId
}

$('#session-select').addEventListener('change', (e) => selectSession(e.target.value))
$('#session-new').addEventListener('click', async () => {
  const hadDraft = !S.sid && S.annotations.length
  const { sessionId } = await api('/sessions', { method: 'POST' })
  if (hadDraft) await api('/annotations-adopt', { method: 'POST', body: { from: DRAFT, to: sessionId } })
  await loadSessions()
  await selectSession(sessionId)
  $('#session-select').value = sessionId
})

async function sendMessage(text) {
  const sid = await ensureSession()
  S.tab = 'chat'
  await api(`/sessions/${sid}/prompt`, { method: 'POST', body: { text } })
}

$('#composer').addEventListener('submit', async (e) => {
  e.preventDefault()
  const t = $('#input').value.trim()
  if (!t) return
  $('#input').value = ''
  try {
    await sendMessage(t)
  } catch (err) {
    toast(err.message, true)
  }
})
$('#input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    $('#composer').requestSubmit()
  }
})
$('#stop').addEventListener('click', () => S.sid && api(`/sessions/${S.sid}/cancel`, { method: 'POST' }))

// ---------------------------------------------------------------------------------------------
// Annotations
let saveTimer = null
function saveAnnotations() {
  clearTimeout(saveTimer)
  saveTimer = setTimeout(() => api(`/annotations/${annKey()}`, { method: 'PUT', body: { annotations: S.annotations } }).catch(() => {}), 250)
}
async function loadAnnotations() {
  S.annotations = (await api(`/annotations/${annKey()}`)).annotations
}

const pathOf = (u) => String(u).split('#')[0].split('?')[0]
const norm = (s) => String(s || '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim()

// An annotation keeps one identity across fix rounds: `comment` is the original request, each rejected
// review appends a follow-up (round 2, 3, ...) to the SAME annotation instead of opening a new one.
const roundOf = (a) => a.round || 1
const textOf = (a) => (a.followups?.length ? a.followups[a.followups.length - 1].text : a.comment)
const roundsOf = (a) => [{ round: 1, text: a.comment }, ...(a.followups || [])]

function matchReport(a) {
  if (!S.changes) return null
  // Match the CURRENT round's wording, so an older fixed item does not mark a re-opened annotation as fixed.
  const c = norm(textOf(a))
  if (!c) return null
  const words = new Set(c.split(' ').filter((w) => w.length > 2))
  let best = null
  for (const r of S.changes.bugReports) {
    for (const it of r.items) {
      const t = norm(it.title)
      let score = t.includes(c) || c.includes(t) ? 1 : 0
      if (!score && words.size) {
        const tw = new Set(t.split(' '))
        score = [...words].filter((w) => tw.has(w)).length / words.size
      }
      if (score >= 0.6 && (!best || score > best.score)) best = { ...it, spec: r.spec, round: r.round, score }
    }
  }
  return best
}

function effectiveStatus(a) {
  if (a.status === 'verified') return 'verified'
  if (a.status === 'reopened') return 'reopened'
  if (a.status === 'pending') return 'pending'
  const m = matchReport(a)
  if (m?.state === 'done') return 'fixed'
  if (m?.state === 'partial') return 'partial'
  return 'sent'
}

function addAnnotation(raw) {
  const n = Math.max(0, ...S.annotations.map((a) => a.n)) + 1
  S.annotations.push({
    id: crypto.randomUUID(),
    n,
    url: raw.url,
    target: raw.target,
    identifier: raw.identifier,
    comment: raw.comment,
    viewport: raw.viewport || curViewport(),
    allSizes: !!raw.allSizes,
    requests: raw.requests || [],
    status: 'pending',
    followupOf: raw.followupOf || null,
    createdAt: new Date().toISOString(),
  })
  saveAnnotations()
  renderAll()
}

function realUrl(path) {
  return (S.base || '') + path
}

const clip = (t, n) => (String(t || '').length > n ? String(t).slice(0, n) + ' …' : String(t || ''))

function curl(c) {
  const q = (x) => `'${String(x).replace(/'/g, `'\\''`)}'`
  let out = `curl -X ${c.method} ${q(c.url)}`
  for (const [k, v] of Object.entries(c.requestHeaders || {})) out += ` -H ${q(`${k}: ${v}`)}`
  if (c.requestBody && !/^\[/.test(c.requestBody)) out += ` --data-raw ${q(c.requestBody)}`
  return out
}

function callBlock(c) {
  const lines = [`   - ${c.method} ${c.url} -> ${c.status || 'no response'} (${c.ms} ms)`]
  if (c.requestBody) lines.push(`     request body: ${clip(c.requestBody, 1500)}`)
  if (c.responseBody) lines.push(`     response body: ${clip(c.responseBody, 1500)}`)
  lines.push(`     curl: ${clip(curl(c), 1800)}`)
  return lines.join('\n')
}

function vpLabel(a) {
  if (a.allSizes) return 'applies to all screen sizes'
  const v = a.viewport
  return v ? `viewport: ${v.label} ${v.w}x${v.h}` : 'viewport: Desktop'
}

function buildPrompt(list) {
  const lines = list.map((a) => {
    const r = roundOf(a)
    let line = `${a.n}. ${realUrl(a.url)} — ${a.identifier} — ${textOf(a)} [${vpLabel(a)}]`
    if (r > 1) {
      const earlier = roundsOf(a)
        .slice(0, -1)
        .map((x) => `round ${x.round}: "${x.text}"`)
        .join(' | ')
      line += `\n   FOLLOW-UP, round ${r} of item ${a.n}: an earlier fix was reviewed in the browser and rejected. Earlier requests: ${earlier}. Continue this same item in a new bug-report round; do not treat it as a new bug.`
    }
    if (a.requests?.length) {
      line += `\n   API calls recorded while reproducing this (tokens and passwords redacted):\n${a.requests.map(callBlock).join('\n')}`
    }
    return line
  })
  return [
    'Use the foremen-bugfix skill.',
    '',
    `Environment under test: ${S.mode} (${S.base}). The items below were reported from the Foremen DevTools browser.`,
    'One item per line, in the form: N. URL — element — what to do [screen size]. Item numbers stay stable across rounds.',
    'Elements are given as CSS selector, visible text and the React component chain; areas as a rectangle plus the elements inside.',
    'Screen size is the viewport the item was reported at (Desktop / Tablet 820x1180 / Mobile 390x844) or "all screen sizes".',
    'Where API calls are attached, they are the exact requests recorded in the browser, with responses, for reproduction.',
    '',
    ...lines,
  ].join('\n')
}

async function sendInWork() {
  const list = S.annotations.filter((a) => a.status === 'pending')
  if (!list.length) return
  try {
    await ensureSession()
    const text = buildPrompt(list)
    list.forEach((a) => {
      a.status = 'sent'
      a.sentAt = new Date().toISOString()
    })
    saveAnnotations()
    setAnnotate(false)
    S.tab = 'chat'
    renderAll()
    await sendMessage(text)
  } catch (e) {
    toast(e.message, true)
  }
}
$('#ann-send').addEventListener('click', sendInWork)

function setAnnotate(on, repick = false) {
  S.annotateOn = on && S.devtools
  if (!S.annotateOn) S.repick = null
  frame.contentWindow?.postMessage({ dt: true, type: 'annotate', on: S.annotateOn, repick }, '*')
  $('#ann-toggle').textContent = S.annotateOn ? '■ Stop annotating (Esc / Alt+A)' : '＋ Add annotation (Alt+A)'
}
$('#ann-toggle').addEventListener('click', () => {
  S.repick = null
  setAnnotate(!S.annotateOn)
})
// Alt+A toggles annotate mode (from the shell; the iframe reports the same hotkey via postMessage).
function hotkeyToggle() {
  if (!S.devtools) {
    S.devtools = true
    $('#dt-toggle').checked = true
    applyDevtools()
  }
  setAnnotate(!S.annotateOn)
}
addEventListener('keydown', (e) => {
  if (e.altKey && e.code === 'KeyA' && !e.metaKey && !e.ctrlKey) {
    e.preventDefault()
    hotkeyToggle()
  }
})

function pushMarkers() {
  const here = pathOf(S.loc)
  const items = S.devtools
    ? S.annotations
        .filter((a) => pathOf(a.url) === here && (a.allSizes || (a.viewport?.name || 'desktop') === S.viewport) && (a.status !== 'verified' || S.review.history))
        .map((a) => {
          const st = effectiveStatus(a)
          return { id: a.id, n: a.n, target: a.target, status: st === 'fixed' || st === 'verified' ? 'done' : st === 'pending' ? '' : 'sent' }
        })
    : []
  frame.contentWindow?.postMessage({ dt: true, type: 'markers', items }, '*')
}

function renderTray() {
  const pending = S.annotations.filter((a) => a.status === 'pending')
  $('#tray-list').innerHTML = pending.length
    ? pending.map((a) => `<div class="tray-item click" data-id="${a.id}" title="Click for details"><span class="n">${a.n}</span><span>${roundOf(a) > 1 ? `↻${roundOf(a)} ` : ''}${esc(textOf(a))}</span></div>`).join('')
    : '<div class="muted">Annotations you add are collected here until you press “In work”.</div>'
  $('#ann-send').textContent = `In work (${pending.length})`
  $('#ann-send').disabled = !pending.length
  $('#ann-count').textContent = S.annotations.length
}

function renderAnnotationsTab() {
  const el = $('#tab-annotations')
  if (!S.annotations.length) {
    el.innerHTML = '<div class="muted">No annotations in this session yet.</div>'
    return
  }
  el.innerHTML = S.annotations
    .map((a) => {
      const st = effectiveStatus(a)
      const m = a.status !== 'pending' ? matchReport(a) : null
      const pend = a.status === 'pending'
      const v = a.viewport
      return `<div class="card ann" data-id="${a.id}">
        <div class="row"><span class="n">${a.n}</span><span class="badge ${st}">${st}${roundOf(a) > 1 ? ` · round ${roundOf(a)}` : ''}</span>
          <span class="badge">${a.allSizes ? 'all sizes' : `${esc(v?.label || 'Desktop')} ${v?.w || ''}×${v?.h || ''}`}</span>
          <span class="muted mono" style="flex:1;overflow:hidden;text-overflow:ellipsis">${esc(a.url)}</span>
          <button data-act="open">Details</button><button data-act="locate">Locate</button><button data-act="del" class="danger">✕</button></div>
        <div class="id mono">${esc(a.identifier)}</div>
        ${roundOf(a) > 1 ? `<div class="muted" style="margin-bottom:4px">${roundsOf(a).slice(0, -1).map((x) => `Round ${x.round}: ${esc(x.text)}`).join('<br>')}</div>` : ''}
        <textarea rows="2" data-act="edit" ${pend ? '' : 'disabled'}>${esc(textOf(a))}</textarea>
        ${pend ? `<label class="row" style="margin-top:4px"><input type="checkbox" data-act="allsizes" ${a.allSizes ? 'checked' : ''}/> Applies to all screen sizes</label>` : ''}
        <div>${(a.requests || []).map((c, ci) => `<span class="call-chip"><span class="badge s${String(c.status)[0]}">${c.status || 'ERR'}</span>${esc(c.method)} ${esc(c.path.split('?')[0])}${pend ? ` <a href="#" data-act="rmcall" data-ci="${ci}">×</a>` : ''}</span>`).join('')}
          ${pend && S.net.selected.size ? `<button data-act="attach" style="margin-top:4px">Attach ${S.net.selected.size} selected API call(s)</button>` : ''}</div>
        ${m ? `<div class="muted" style="margin-top:4px">Bug report <b>${esc(m.spec)}</b> · ${esc(m.round)}: ${esc(m.title)}</div>` : ''}
      </div>`
    })
    .join('')
}

function clearHighlight() {
  hlTimers.forEach(clearTimeout)
  hlTimers = []
  S.hlId = null
  frame.contentWindow?.postMessage({ dt: true, type: 'highlight', item: null }, '*')
}

$('#tab-annotations').addEventListener('click', (e) => {
  const b = e.target.closest('[data-act]')
  if (!b || b.tagName === 'TEXTAREA' || b.type === 'checkbox') return
  e.preventDefault()
  const a = S.annotations.find((x) => x.id === b.closest('.ann').dataset.id)
  if (b.dataset.act === 'del') {
    if (S.hlId === a.id) clearHighlight()
    S.annotations = S.annotations.filter((x) => x !== a)
    saveAnnotations()
    renderAll()
  }
  if (b.dataset.act === 'locate') gotoAnnotation(a)
  if (b.dataset.act === 'open') openAnnModal(a.id)
  if (b.dataset.act === 'attach') {
    attachSelected(a)
    renderAll()
  }
  if (b.dataset.act === 'rmcall') {
    a.requests.splice(Number(b.dataset.ci), 1)
    saveAnnotations()
    renderAll()
  }
})
$('#tab-annotations').addEventListener('change', (e) => {
  if (e.target.dataset.act !== 'allsizes') return
  const a = S.annotations.find((x) => x.id === e.target.closest('.ann').dataset.id)
  a.allSizes = e.target.checked
  saveAnnotations()
  renderAll()
})
$('#tab-annotations').addEventListener('input', (e) => {
  if (e.target.dataset.act !== 'edit') return
  const a = S.annotations.find((x) => x.id === e.target.closest('.ann').dataset.id)
  if (a.followups?.length) a.followups[a.followups.length - 1].text = e.target.value
  else a.comment = e.target.value
  saveAnnotations()
  renderTray()
})

function selectedCalls() {
  return S.net.calls.filter((c) => S.net.selected.has(c.id)).map((c) => ({ ...c }))
}
function attachSelected(a) {
  const have = new Set((a.requests || []).map((c) => c.id))
  a.requests = [...(a.requests || []), ...selectedCalls().filter((c) => !have.has(c.id))]
  saveAnnotations()
}

// ---------------------------------------------------------------------------------------------
// Iframe navigation and messages
function navigate(path) {
  const w = frame.contentWindow
  try {
    if (pathOf(w.location.pathname) === pathOf(path) && w.location.search === (path.includes('?') ? '?' + path.split('?')[1].split('#')[0] : '')) return
    w.history.pushState({}, '', path)
    w.dispatchEvent(new PopStateEvent('popstate', { state: {} }))
  } catch {
    frame.src = path
  }
}

let hlTimers = []
function gotoAnnotation(a) {
  if (!a) return
  const needVp = !a.allSizes && a.viewport?.name && a.viewport.name !== S.viewport
  if (needVp) setViewport(a.viewport.name)
  S.hlId = a.id
  hlTimers.forEach(clearTimeout)
  const base = needVp ? 600 : 0
  hlTimers = [0, 300, 900, 1800, 3000].map((ms) =>
    setTimeout(() => {
      if (ms === 0) navigate(a.url)
      else frame.contentWindow?.postMessage({ dt: true, type: 'highlight', item: { id: a.id, target: a.target } }, '*')
    }, base + ms),
  )
}

addEventListener('message', (e) => {
  const m = e.data
  if (!m?.dt || e.source !== frame.contentWindow) return
  if (m.type === 'location') {
    S.loc = m.href
    if (document.activeElement !== $('#url')) $('#url').value = m.href
    const u = new URL(location.href)
    u.searchParams.delete('open')
    pushMarkers()
  }
  if (m.type === 'hotkey') hotkeyToggle()
  if (m.type === 'annotation') {
    const raw = m.annotation
    if (raw.repick && S.repick) {
      const a = S.annotations.find((x) => x.id === S.repick)
      if (a) {
        a.url = raw.url
        a.target = raw.target
        a.identifier = raw.identifier
        if (!a.allSizes) a.viewport = raw.viewport
        if (raw.comment) {
          if (a.followups?.length) a.followups[a.followups.length - 1].text = raw.comment
          else a.comment = raw.comment
        }
        saveAnnotations()
      }
      const id = S.repick
      setAnnotate(false)
      renderAll()
      openAnnModal(id)
      toast('Element updated')
      return
    }
    raw.requests = raw.attachCalls ? selectedCalls() : []
    addAnnotation(raw)
    if (S.tab !== 'chat') toast('Annotation added')
  }
  if (m.type === 'mode') {
    S.annotateOn = false
    S.repick = null
    $('#ann-toggle').textContent = '＋ Add annotation (Alt+A)'
  }
  if (m.type === 'ready') {
    frame.contentWindow.postMessage({ dt: true, type: 'annotate', on: S.annotateOn, repick: !!S.repick }, '*')
    sendViewport()
    sendNetInfo()
    pushMarkers()
  }
  if (m.type === 'highlight-miss') toast('Element not found on this page (it may have changed)', true)
})

$('#url').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') navigate($('#url').value.startsWith('/') ? $('#url').value : '/' + $('#url').value)
})
$('#nav-back').onclick = () => frame.contentWindow.history.back()
$('#nav-fwd').onclick = () => frame.contentWindow.history.forward()
$('#nav-reload').onclick = () => frame.contentWindow.location.reload()
$('#open-real').onclick = () => window.open(realUrl(S.loc), '_blank')

// ---------------------------------------------------------------------------------------------
// Annotation details
const modal = $('#ann-modal')

function openAnnModal(id) {
  S.modalId = id
  renderAnnModal()
}
function closeAnnModal() {
  S.modalId = null
  modal.hidden = true
  modal.innerHTML = ''
}

function renderAnnModal() {
  const a = S.annotations.find((x) => x.id === S.modalId)
  if (!a) return closeAnnModal()
  const ed = a.status === 'pending'
  const dis = ed ? '' : 'disabled'
  const v = a.viewport || { name: 'desktop', label: 'Desktop' }
  const attached = new Set((a.requests || []).map((c) => c.id))
  const avail = [...S.net.calls].reverse().filter((c) => !attached.has(c.id))
  const callRow = (c, removable) => `<details class="net-row ${c.failed ? 'failed' : ''}"><summary style="display:flex;gap:6px;align-items:center;padding:4px 8px;cursor:pointer">
      <span class="badge s${String(c.status)[0]}">${c.status || 'ERR'}</span><b>${esc(c.method)}</b><span class="p mono">${esc(c.path)}</span>
      ${removable ? `<button data-m="rmcall" data-cid="${esc(c.id)}">Remove</button>` : ''}</summary>
      <div class="body"><div class="muted">request</div><pre>${esc(c.requestBody || '(no body)')}</pre><div class="muted">response</div><pre>${esc(c.responseBody || '(empty)')}</pre></div></details>`
  modal.hidden = false
  modal.innerHTML = `<div class="modal-card" data-id="${a.id}">
    <h3><span class="n" style="background:var(--warn);color:#000;border-radius:999px;padding:0 8px">${a.n}</span>
      Annotation <span class="badge ${effectiveStatus(a)}">${effectiveStatus(a)}${roundOf(a) > 1 ? ` · round ${roundOf(a)}` : ''}</span>
      <span style="flex:1"></span><button data-m="close">Close</button></h3>
    ${ed ? '' : '<div class="muted">Already sent to Kiro: fields are read-only. Use Review → “Needs more…” to amend it, or cancel it here.</div>'}

    <label class="f">Page link</label>
    <div class="row"><input type="text" id="m-url" value="${esc(a.url)}" ${dis} style="flex:1"/><button data-m="goto">Open</button></div>
    <div class="muted mono" style="margin-top:2px">${esc(realUrl(a.url))}</div>

    <label class="f">Element</label>
    <div class="id mono" style="color:#a5b4fc;word-break:break-all">${esc(a.identifier)}</div>
    <div class="row" style="margin-top:4px"><button data-m="locate">Show on page</button><button data-m="repick" ${dis}>Pick a different element…</button></div>

    <label class="f">${roundOf(a) > 1 ? `Request (round ${roundOf(a)})` : 'Request'}</label>
    ${roundOf(a) > 1 ? `<div class="muted">${roundsOf(a).slice(0, -1).map((x) => `Round ${x.round}: ${esc(x.text)}`).join('<br>')}</div>` : ''}
    <textarea id="m-text" rows="4" ${dis}>${esc(textOf(a))}</textarea>

    <label class="f">Screen size</label>
    <div class="row">
      ${['desktop', 'tablet', 'mobile'].map((k) => `<label class="row"><input type="radio" name="m-vp" value="${k}" ${v.name === k ? 'checked' : ''} ${dis}/> ${VPS[k].label}${VPS[k].w ? ` ${VPS[k].w}×${VPS[k].h}` : ''}</label>`).join('')}
      <label class="row" style="margin-left:auto"><input type="checkbox" id="m-all" ${a.allSizes ? 'checked' : ''} ${dis}/> Applies to all sizes</label>
    </div>
    <div class="muted">Recorded at: ${esc(v.label || 'Desktop')} ${v.w || ''}×${v.h || ''}</div>

    <label class="f">API calls (${(a.requests || []).length})</label>
    ${(a.requests || []).map((c) => callRow(c, ed)).join('') || '<div class="muted">None attached.</div>'}
    ${ed ? `<details class="card" style="margin-top:6px"><summary style="cursor:pointer">Attach another recorded call (${avail.length} available)</summary>
      <div class="picker">${avail.map((c) => `<label class="row" style="padding:2px 0"><input type="checkbox" data-pick="${esc(c.id)}"/>
        <span class="badge s${String(c.status)[0]}">${c.status || 'ERR'}</span><b>${esc(c.method)}</b><span class="mono" style="overflow:hidden;text-overflow:ellipsis">${esc(c.path)}</span><span class="muted">${new Date(c.at).toLocaleTimeString()}</span></label>`).join('') || '<div class="muted">No recorded calls. Reproduce the problem with recording on (API tab).</div>'}</div>
      ${avail.length ? '<button data-m="attach" class="primary" style="margin-top:6px">Attach selected</button>' : ''}</details>` : ''}

    <div class="row" style="margin-top:14px;justify-content:space-between">
      <button data-m="cancel" class="danger">Cancel annotation</button><button data-m="close" class="primary">Done</button>
    </div>
  </div>`
}

modal.addEventListener('click', (e) => {
  if (e.target === modal) return closeAnnModal()
  const b = e.target.closest('[data-m]')
  const a = S.annotations.find((x) => x.id === S.modalId)
  if (!b || !a) return
  const act = b.dataset.m
  if (act === 'close') closeAnnModal()
  if (act === 'goto') {
    closeAnnModal()
    gotoAnnotation(a)
  }
  if (act === 'locate') {
    closeAnnModal()
    gotoAnnotation(a)
  }
  if (act === 'repick') {
    S.repick = a.id
    closeAnnModal()
    navigate(a.url)
    S.tab = 'chat'
    setAnnotate(true, true)
    S.repick = a.id
    toast('Pick the new element on the page (Esc to cancel)')
  }
  if (act === 'rmcall') {
    a.requests = a.requests.filter((c) => c.id !== b.dataset.cid)
    saveAnnotations()
    renderAnnModal()
    renderAll()
  }
  if (act === 'attach') {
    const ids = $$('[data-pick]:checked', modal).map((i) => i.dataset.pick)
    const picked = S.net.calls.filter((c) => ids.includes(c.id)).map((c) => ({ ...c }))
    a.requests = [...(a.requests || []), ...picked]
    saveAnnotations()
    renderAnnModal()
    renderAll()
  }
  if (act === 'cancel') {
    if (!confirm(`Cancel annotation #${a.n}? It will be removed.`)) return
    if (S.hlId === a.id) clearHighlight()
    S.annotations = S.annotations.filter((x) => x !== a)
    saveAnnotations()
    closeAnnModal()
    renderAll()
  }
})
modal.addEventListener('input', (e) => {
  const a = S.annotations.find((x) => x.id === S.modalId)
  if (!a) return
  if (e.target.id === 'm-text') {
    if (a.followups?.length) a.followups[a.followups.length - 1].text = e.target.value
    else a.comment = e.target.value
    saveAnnotations()
    renderTray()
  }
  if (e.target.id === 'm-url') {
    a.url = e.target.value.startsWith('/') ? e.target.value : '/' + e.target.value
    saveAnnotations()
    pushMarkers()
  }
})
modal.addEventListener('change', (e) => {
  const a = S.annotations.find((x) => x.id === S.modalId)
  if (!a) return
  if (e.target.name === 'm-vp') {
    const k = e.target.value
    a.viewport = k === 'desktop' ? { name: 'desktop', label: 'Desktop', w: a.viewport?.name === 'desktop' ? a.viewport.w : 1440, h: a.viewport?.name === 'desktop' ? a.viewport.h : 900 } : { name: k, label: VPS[k].label, w: VPS[k].w, h: VPS[k].h }
    saveAnnotations()
    renderAnnModal()
    pushMarkers()
  }
  if (e.target.id === 'm-all') {
    a.allSizes = e.target.checked
    saveAnnotations()
    pushMarkers()
  }
})
addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && S.modalId) closeAnnModal()
})
$('#tray-list').addEventListener('click', (e) => {
  const item = e.target.closest('.tray-item[data-id]')
  if (item) openAnnModal(item.dataset.id)
})

// ---------------------------------------------------------------------------------------------
// Screen size
const VPS = {
  desktop: { name: 'desktop', label: 'Desktop' },
  tablet: { name: 'tablet', label: 'Tablet', w: 820, h: 1180 },
  mobile: { name: 'mobile', label: 'Mobile', w: 390, h: 844 },
}
const stage = $('#stage')

function curViewport() {
  const v = VPS[S.viewport] || VPS.desktop
  if (v.name === 'desktop') return { name: 'desktop', label: 'Desktop', w: Math.round(frame.clientWidth), h: Math.round(frame.clientHeight) }
  return { name: v.name, label: v.label, w: v.w, h: v.h }
}

function sendViewport() {
  frame.contentWindow?.postMessage({ dt: true, type: 'viewport', viewport: curViewport() }, '*')
}

function applyViewport() {
  const v = VPS[S.viewport] || VPS.desktop
  stage.classList.toggle('device', v.name !== 'desktop')
  if (v.name === 'desktop') {
    frame.style.cssText = ''
  } else {
    const k = Math.min(1, (stage.clientWidth - 24) / v.w, (stage.clientHeight - 24) / v.h)
    frame.style.width = v.w + 'px'
    frame.style.height = v.h + 'px'
    frame.style.transform = k < 1 ? `scale(${k})` : ''
    frame.style.marginBottom = k < 1 ? `${-(v.h * (1 - k))}px` : ''
  }
  $$('#viewports button').forEach((b) => b.classList.toggle('active', b.dataset.vp === S.viewport))
  setTimeout(() => {
    sendViewport()
    pushMarkers()
  }, 80)
}

function setViewport(name) {
  S.viewport = VPS[name] ? name : 'desktop'
  localStorage.setItem('dt-vp', S.viewport)
  applyViewport()
}
$$('#viewports button').forEach((b) => (b.onclick = () => setViewport(b.dataset.vp)))
new ResizeObserver(() => applyViewport()).observe(stage)

// ---------------------------------------------------------------------------------------------
// API calls (recorded by the proxy)
const sendNetInfo = () => frame.contentWindow?.postMessage({ dt: true, type: 'net-info', selected: S.net.selected.size }, '*')

async function loadNet() {
  const d = await api('/net')
  S.net.recording = d.recording
  S.net.calls = d.calls
  S.net.selected = new Set(d.calls.filter((c) => c.failed).map((c) => c.id))
  renderNet()
}

function renderNet() {
  $('#net-count').textContent = S.net.calls.length
  sendNetInfo()
  if (S.tab === 'network') renderNetworkTab()
  if (S.tab === 'annotations') renderAnnotationsTab()
  if (S.modalId && !modal.querySelector('[data-pick]:checked')) renderAnnModal()
}

function renderNetworkTab() {
  const el = $('#tab-network')
  const failedOnly = el.dataset.failedOnly === '1'
  const list = [...S.net.calls].reverse().filter((c) => !failedOnly || c.failed)
  el.innerHTML = `
    <div class="row" style="margin-bottom:8px">
      <button id="net-rec" class="${S.net.recording ? 'danger' : ''}">${S.net.recording ? '● Recording — pause' : '▶ Start recording'}</button>
      <button id="net-clear">Clear</button>
      <button id="net-failed">Select failed</button>
      <label class="row"><input type="checkbox" id="net-fo" ${failedOnly ? 'checked' : ''}/> Failed only</label>
    </div>
    <div class="muted" style="margin-bottom:8px">Reproduce the problem in the app, then tick the calls that matter (failed ones are ticked automatically).
      ${S.net.selected.size} selected: they are offered as “Attach API calls” in the annotation popup and on pending annotations. Tokens and passwords are redacted.</div>
    ${list.map((c) => `<div class="net-row ${c.failed ? 'failed' : ''}" data-id="${esc(c.id)}"><div class="row" style="padding:4px 8px;flex-wrap:nowrap">
        <input type="checkbox" data-sel="${esc(c.id)}" ${S.net.selected.has(c.id) ? 'checked' : ''}/>
        <details style="flex:1;min-width:0"><summary style="display:flex;gap:6px;align-items:center;cursor:pointer">
          <span class="badge s${String(c.status)[0]}">${c.status || 'ERR'}</span><b>${esc(c.method)}</b>
          <span class="p mono">${esc(c.path)}</span><span class="muted">${c.ms}ms</span></summary>
          <div class="body">
            <div class="muted">request headers</div><pre>${esc(JSON.stringify(c.requestHeaders))}</pre>
            ${c.requestBody ? `<div class="muted">request body</div><pre>${esc(c.requestBody)}</pre>` : ''}
            <div class="muted">response body</div><pre>${esc(c.responseBody || '(empty)')}</pre>
            <button data-copycurl="${esc(c.id)}">Copy curl</button>
          </div></details></div></div>`).join('') || '<div class="muted">No API calls recorded yet.</div>'}`
  $('#net-rec').onclick = async () => api('/net/record', { method: 'POST', body: { on: !S.net.recording } })
  $('#net-clear').onclick = () => api('/net', { method: 'DELETE' })
  $('#net-failed').onclick = () => {
    S.net.selected = new Set(S.net.calls.filter((c) => c.failed).map((c) => c.id))
    renderNet()
  }
  $('#net-fo').onchange = (e) => {
    el.dataset.failedOnly = e.target.checked ? '1' : '0'
    renderNetworkTab()
  }
}
$('#tab-network').addEventListener('change', (e) => {
  const id = e.target.dataset.sel
  if (!id) return
  e.target.checked ? S.net.selected.add(id) : S.net.selected.delete(id)
  renderNet()
})
$('#tab-network').addEventListener('click', (e) => {
  const b = e.target.closest('[data-copycurl]')
  if (!b) return
  const c = S.net.calls.find((x) => x.id === b.dataset.copycurl)
  navigator.clipboard.writeText(curl(c)).then(() => toast('curl copied'))
})

// ---------------------------------------------------------------------------------------------
// Changes
async function refreshChanges() {
  if (!S.sid) return
  try {
    S.changes = await api(`/changes/${S.sid}`)
  } catch {
    /* not critical */
  }
  renderChangesTab()
  renderAnnotationsIfActive()
  pushMarkers()
}
const renderAnnotationsIfActive = () => S.tab === 'annotations' && renderAnnotationsTab()

function renderChangesTab() {
  if (S.tab !== 'changes') return
  const el = $('#tab-changes')
  const c = S.changes
  if (!S.sid) {
    el.innerHTML = '<div class="muted">Start a session to track its changes.</div>'
    return
  }
  if (!c) {
    el.innerHTML = '<div class="muted">Loading…</div>'
    return
  }
  const services = new Set()
  for (const r of c.repos) {
    if (r.name === 'frontend' && r.files.length) services.add('frontend')
    if (r.name === 'root' && r.files.some((f) => f.path.startsWith('foremen-backend/'))) services.add('backend')
  }
  const counts = { sent: 0, fixed: 0, partial: 0, verified: 0, reopened: 0, pending: 0 }
  S.annotations.forEach((a) => counts[effectiveStatus(a)]++)
  const d = S.jobs.deploy
  el.innerHTML = `
    <div class="card"><h4>Annotation status</h4><div class="row">
      ${Object.entries(counts).filter(([, n]) => n).map(([k, n]) => `<span class="badge ${k}">${k}: ${n}</span>`).join('') || '<span class="muted">none</span>'}
    </div></div>
    ${c.bugReports.map((r) => `<div class="card"><h4>${esc(r.spec)} · ${esc(r.round)}</h4>${r.items
      .map((i) => `<div class="row"><span class="badge ${i.state}">${i.state === 'done' ? '✓' : i.state === 'partial' ? '~' : '○'}</span><span>${esc(i.title)}</span></div>`)
      .join('')}</div>`).join('') || '<div class="card muted">No bug-report.md changes yet.</div>'}
    ${c.repos.map((r) => `<div class="card"><h4>${esc(r.name)} repo · ${r.files.length} files${r.unpushed ? ` · ${r.unpushed} unpushed commit(s)` : ''}</h4>
      <div class="files mono">${r.files.map((f) => `<div>${f.state === 'new' ? '＋' : '✎'} ${esc(f.path)} <span class="muted">${f.added || f.deleted ? `+${f.added} −${f.deleted}` : ''}${f.uncommitted ? ' · uncommitted' : ''}</span></div>`).join('') || '<span class="muted">no changes</span>'}</div></div>`).join('')}
    <div class="card"><h4>Finish</h4>
      <div class="row">
        <button id="act-restart" ${services.size ? '' : 'disabled'}>Restart localhost (${[...services].join(', ') || 'nothing to rebuild'})</button>
        <button id="act-push" class="primary">Push to main &amp; wait for dev redeploy</button>
        <button id="act-watch">Watch deploy</button>
        <button id="act-refresh">Refresh</button>
      </div>
      ${d ? `<div style="margin-top:8px"><b>Dev deploy:</b> <span class="badge ${d.state === 'success' ? 'done' : d.state === 'failed' ? 'reopened' : 'sent'}">${esc(d.state)}</span>
        ${d.targets.map((t) => `<div class="mono">${esc(t.repo)} ${esc(t.sha.slice(0, 8))} — ${esc(t.build)}${t.pushed ? '' : ' (not pushed yet!)'}</div>`).join('')}
        ${d.note ? `<div class="muted">${esc(d.note)}</div>` : ''}</div>` : ''}
      ${S.jobs.jobs.slice(-1).map((j) => `<div style="margin-top:8px"><b>${esc(j.title)}</b> <span class="badge ${j.state === 'done' ? 'done' : j.state === 'failed' ? 'reopened' : 'sent'}">${esc(j.state)}</span><div class="log mono">${esc(j.log.slice(-15).join('\n'))}</div></div>`).join('')}
    </div>`
  $('#act-refresh').onclick = refreshChanges
  $('#act-watch').onclick = () => api('/jobs/watch-deploy', { method: 'POST' })
  $('#act-restart').onclick = async () => {
    if (!confirm(`Rebuild and restart local: ${[...services].join(', ')}?`)) return
    await api('/jobs/restart-local', { method: 'POST', body: { services: [...services] } })
    toast('Restart started. After it finishes, reload the app.')
  }
  $('#act-push').onclick = async () => {
    if (!confirm('Ask Kiro to commit this session’s changes and push to main in both repos? Dev redeploys automatically after the push.')) return
    S.pushFor = S.sid
    S.tab = 'chat'
    renderAll()
    await sendMessage(
      [
        'Commit and push the changes made in this session to main.',
        'Two separate git repos: foremen-frontend/ (inner repo) and the workspace root (specs, backend, infra). One commit per repo, only the files you touched in this session, staged by explicit path.',
        'Use conventional commit messages that name the spec ids. Push to origin main in both repos. Never force-push or change git config.',
        'When done, reply with both commit SHAs.',
      ].join('\n'),
    )
  }
}

// ---------------------------------------------------------------------------------------------
// Review
// Verified items leave the review queue; they stay reachable through "Show history".
function reviewList() {
  return S.annotations.filter((a) => a.status !== 'pending' && (S.review.history || a.status !== 'verified'))
}

function renderReviewTab() {
  const el = $('#tab-review')
  const tracked = S.annotations.filter((a) => a.status !== 'pending' || roundOf(a) > 1)
  if (!tracked.length) {
    el.innerHTML = '<div class="muted">Nothing to review yet. Annotations show up here after you send them “In work”.</div>'
    return
  }
  const verifiedN = tracked.filter((a) => a.status === 'verified').length
  const list = reviewList()
  const header = `<div class="card"><div class="row"><b>Verified ${verifiedN} / ${tracked.length}</b>
      <span class="muted">· ${esc(S.mode)}</span>
      <label class="row" style="margin-left:auto"><input type="checkbox" id="rv-hist" ${S.review.history ? 'checked' : ''}/> Show history</label></div>
      <div class="progress"><i style="width:${(verifiedN / tracked.length) * 100}%"></i></div></div>`
  const wireHeader = () => {
    $('#rv-hist').onchange = (e) => {
      S.review.history = e.target.checked
      S.review.i = 0
      renderAll()
    }
    $('#rv-newsession')?.addEventListener('click', () => $('#session-new').click())
  }
  if (!list.length) {
    el.innerHTML = `${header}<div class="card"><b>Nothing left to review.</b> Every reported item is verified. Start a new session or keep annotating.
      <div class="row" style="margin-top:8px"><button id="rv-newsession">Start new session</button></div></div>`
    wireHeader()
    return
  }
  S.review.i = Math.min(S.review.i, list.length - 1)
  const a = list[S.review.i]
  const st = effectiveStatus(a)
  const m = matchReport(a)
  const rounds = roundsOf(a)
  el.innerHTML = `${header}
    <div class="card ann"><div class="row"><span class="n">${a.n}</span><span class="badge ${st}">${st}${roundOf(a) > 1 ? ` · round ${roundOf(a)}` : ''}</span>
      <span class="badge">${a.allSizes ? 'all sizes' : `${esc(a.viewport?.label || 'Desktop')} ${a.viewport?.w || ''}×${a.viewport?.h || ''}`}</span>
      <span class="muted">${S.review.i + 1} of ${list.length}</span></div>
      <div class="muted mono" style="margin-top:4px">${esc(a.url)}</div>
      <div class="id mono">${esc(a.identifier)}</div>
      ${rounds.slice(0, -1).map((x) => `<div class="muted">Round ${x.round} (rejected): ${esc(x.text)}</div>`).join('')}
      <div>${rounds.length > 1 ? `<b>Round ${rounds[rounds.length - 1].round}:</b> ` : ''}${esc(textOf(a))}</div>
      ${m ? `<div class="muted" style="margin-top:4px">Fix status in bug report: ${esc(m.state)} — ${esc(m.title)}</div>` : ''}
      <div class="row" style="margin-top:8px">
        <button id="rv-show">Show on page</button>
        ${a.status === 'verified' ? '<span class="badge verified">verified</span><button id="rv-unverify">Undo</button>' : '<button id="rv-ok" class="ok">✓ Looks good</button><button id="rv-more" class="danger">Needs more…</button>'}
      </div>
      ${S.review.followup ? `<div style="margin-top:8px"><textarea id="rv-text" rows="3" placeholder="What is still wrong or missing? This amends the same annotation (new round)."></textarea>
        <div class="row" style="margin-top:6px"><button id="rv-add" class="primary">Amend &amp; queue</button><button id="rv-cancel">Cancel</button></div></div>` : ''}
    </div>
    <div class="row"><button id="rv-prev">◀ Prev</button><button id="rv-next">Next ▶</button></div>`
  wireHeader()
  const show = () => gotoAnnotation(reviewList()[Math.min(S.review.i, reviewList().length - 1)])
  $('#rv-show').onclick = () => gotoAnnotation(a)
  $('#rv-ok')?.addEventListener('click', () => {
    a.status = 'verified'
    S.review.followup = false
    saveAnnotations()
    renderAll()
    show()
  })
  $('#rv-unverify')?.addEventListener('click', () => {
    a.status = 'sent'
    saveAnnotations()
    renderAll()
  })
  $('#rv-more')?.addEventListener('click', () => {
    S.review.followup = true
    renderReviewTab()
  })
  $('#rv-cancel')?.addEventListener('click', () => {
    S.review.followup = false
    renderReviewTab()
  })
  $('#rv-add')?.addEventListener('click', () => {
    const text = $('#rv-text').value.trim()
    if (!text) return
    const round = roundOf(a) + 1
    a.followups = [...(a.followups || []), { round, text, at: new Date().toISOString() }]
    a.round = round
    a.status = 'pending'
    delete a.sentAt
    S.review.followup = false
    saveAnnotations()
    renderAll()
    toast(`Item ${a.n} amended (round ${round}). Press “In work” in the Chat tab to send it.`)
    show()
  })
  $('#rv-prev').onclick = () => {
    S.review.i = Math.max(0, S.review.i - 1)
    renderReviewTab()
    show()
  }
  $('#rv-next').onclick = () => {
    S.review.i = Math.min(list.length - 1, S.review.i + 1)
    renderReviewTab()
    show()
  }
}

// ---------------------------------------------------------------------------------------------
// Tabs and layout
function setTab(tab) {
  S.tab = tab
  $$('#tabs button').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab))
  $$('.tab').forEach((t) => t.classList.toggle('active', t.id === 'tab-' + tab))
  if (tab === 'annotations') renderAnnotationsTab()
  if (tab === 'network') renderNetworkTab()
  if (tab === 'changes') {
    renderChangesTab()
    refreshChanges()
  }
  if (tab === 'review') {
    refreshChanges()
    renderReviewTab()
    const a = reviewList()[S.review.i]
    if (a) gotoAnnotation(a)
  }
}
$$('#tabs button').forEach((b) => (b.onclick = () => setTab(b.dataset.tab)))

function renderAll() {
  renderChat()
  renderTray()
  if (S.tab === 'annotations') renderAnnotationsTab()
  if (S.tab === 'changes') renderChangesTab()
  if (S.tab === 'review') renderReviewTab()
  pushMarkers()
}

$('#dt-toggle').checked = S.devtools
function applyDevtools() {
  document.body.classList.toggle('no-devtools', !S.devtools)
  localStorage.setItem('dt-on', S.devtools ? '1' : '0')
  if (!S.devtools) setAnnotate(false)
  pushMarkers()
}
$('#dt-toggle').onchange = (e) => {
  S.devtools = e.target.checked
  applyDevtools()
}

const savedW = Number(localStorage.getItem('dt-w'))
if (savedW) $('#panel').style.width = savedW + 'px'
$('#resizer').addEventListener('mousedown', (e) => {
  e.preventDefault()
  frame.style.pointerEvents = 'none'
  const move = (ev) => {
    const w = Math.min(Math.max(300, innerWidth - ev.clientX), innerWidth - 300)
    $('#panel').style.width = w + 'px'
    localStorage.setItem('dt-w', w)
  }
  const up = () => {
    frame.style.pointerEvents = ''
    removeEventListener('mousemove', move)
    removeEventListener('mouseup', up)
  }
  addEventListener('mousemove', move)
  addEventListener('mouseup', up)
})

// ---------------------------------------------------------------------------------------------
// Target selection and boot
function showTarget() {
  const pill = $('#target-pill')
  pill.textContent = `${S.targets[S.mode]?.label} · ${S.base}`
  pill.className = 'pill ' + S.mode
}

async function chooseTarget(mode) {
  await api('/target', { method: 'POST', body: { mode } })
  const st = await api('/state')
  S.mode = st.mode
  S.base = st.base
  $('#launcher').hidden = true
  showTarget()
  const open = new URLSearchParams(location.search).get('open')
  frame.src = open || S.loc || '/'
  history.replaceState({}, '', '/__dt/')
}

$$('#launcher button[data-mode]').forEach((b) => (b.onclick = () => chooseTarget(b.dataset.mode)))
$('#launcher').addEventListener('click', (e) => {
  if (e.target.id === 'launcher' && S.mode) $('#launcher').hidden = true
})
addEventListener('keydown', (e) => {
  if (e.key === 'Escape' && S.mode) $('#launcher').hidden = true
})
$('#target-pill').onclick = () => {
  $('#launcher').hidden = false
}

function connectEvents() {
  const es = new EventSource('/__dt/api/events')
  es.onopen = async () => {
    // Events missed while disconnected: pull the pending approvals again.
    try {
      const st = await api('/state')
      S.perms = new Map((st.permissions || []).map((p) => [p.id, p]))
      renderChat()
      loadSessions()
    } catch {
      /* retry on next reconnect */
    }
  }
  es.onmessage = (m) => {
    const ev = JSON.parse(m.data)
    if (ev.type === 'update' && ev.sessionId === S.sid && !S.opening) {
      applyUpdate(S.msgs, ev.update)
      scheduleChat()
    } else if (ev.type === 'turn') {
      if (ev.state === 'running') S.running.add(ev.sessionId)
      else {
        S.running.delete(ev.sessionId)
        if (ev.error) toast('Kiro: ' + ev.error, true)
        loadSessions()
        if (ev.sessionId === S.sid) refreshChanges()
        if (S.pushFor === ev.sessionId) {
          S.pushFor = null
          api('/jobs/watch-deploy', { method: 'POST' }).then(() => toast('Watching the dev redeploy (Changes tab)'))
        }
      }
      renderChat()
    } else if (ev.type === 'auto-approve') {
      setAutoUi(ev.on)
      toast(ev.on ? 'Approve for me: ON' : 'Approve for me: OFF')
      renderChat()
    } else if (ev.type === 'auto-approved') {
      if (ev.sessionId === S.sid) {
        S.msgs.push({ role: 'note', text: `✓ auto-approved: ${ev.title}` })
        scheduleChat()
      }
    } else if (ev.type === 'permission') {
      S.perms.set(ev.id, ev)
      renderChat()
      loadSessions()
      toast('Kiro is waiting for your approval')
    } else if (ev.type === 'permission-resolved') {
      S.perms.delete(ev.id)
      renderChat()
    } else if (ev.type === 'jobs') {
      S.jobs = ev
      renderChangesTab()
      if (ev.deploy?.state === 'success') toast('Dev redeploy finished. Switch to Dev and open the Review tab.')
    } else if (ev.type === 'net') {
      S.net.calls.push(ev.call)
      if (S.net.calls.length > 200) S.net.calls.shift()
      if (ev.call.failed) S.net.selected.add(ev.call.id)
      renderNet()
    } else if (ev.type === 'net-cleared') {
      S.net.calls = []
      S.net.selected.clear()
      renderNet()
    } else if (ev.type === 'net-recording') {
      S.net.recording = ev.on
      renderNet()
    } else if (ev.type === 'agent-exit') {
      toast('kiro-cli stopped: ' + ev.reason, true)
    }
  }
}

async function boot() {
  const st = await api('/state')
  S.targets = st.targets
  S.root = st.root
  S.mode = st.mode
  S.base = st.base
  S.jobs = st.jobs
  for (const p of st.permissions || []) S.perms.set(p.id, p)
  setAutoUi(!!st.autoApprove)
  $('#l-local').textContent = st.targets.localhost.base
  $('#l-dev').textContent = st.targets.dev.base
  applyDevtools()
  applyViewport()
  loadNet().catch(() => {})
  connectEvents()
  if (!st.mode) {
    $('#launcher').hidden = false
  } else {
    showTarget()
    const open = new URLSearchParams(location.search).get('open')
    frame.src = open || '/'
    history.replaceState({}, '', '/__dt/')
  }
  await loadSessions()
  if (S.sid) await selectSession(S.sid)
  else {
    await loadAnnotations()
    renderAll()
  }
}
boot().catch((e) => toast(e.message, true))
