// What changed during a session: files in both git repos + bug-report.md item states.
import { execFile } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'

function git(cwd, args) {
  return new Promise((resolve) => {
    execFile('git', args, { cwd, maxBuffer: 20 * 1024 * 1024 }, (err, stdout) => resolve(err ? '' : stdout))
  })
}

export function repos(root) {
  return [
    { name: 'root', cwd: root },
    { name: 'frontend', cwd: path.join(root, 'foremen-frontend') },
  ]
}

export async function heads(root) {
  const out = {}
  for (const r of repos(root)) out[r.name] = (await git(r.cwd, ['rev-parse', 'HEAD'])).trim()
  return out
}

export async function originHeads(root) {
  const out = {}
  for (const r of repos(root)) {
    await git(r.cwd, ['fetch', '--quiet', 'origin', 'main'])
    out[r.name] = (await git(r.cwd, ['rev-parse', 'origin/main'])).trim()
  }
  return out
}

function parseBugReport(text) {
  const lines = text.split('\n')
  let start = -1
  let round = ''
  lines.forEach((l, i) => {
    if (/^##\s+Round\s+\d+/i.test(l)) {
      start = i
      round = l.replace(/^##\s+/, '').trim()
    }
  })
  if (start < 0) return { round: '', items: [] }
  const items = []
  for (let i = start + 1; i < lines.length; i++) {
    if (/^##\s/.test(lines[i])) break
    const m = lines[i].match(/^- \[( |x|~)\]\s+(.*)$/i)
    if (m) {
      items.push({
        state: m[1].toLowerCase() === 'x' ? 'done' : m[1] === '~' ? 'partial' : 'open',
        title: m[2].replace(/^\w*\d+\.\s*/, '').trim(),
      })
    }
  }
  return { round, items }
}

/** baseline: { root: sha, frontend: sha } captured when the session started. */
export async function collectChanges(root, baseline = {}) {
  const result = { repos: [], bugReports: [] }
  const reportPaths = new Set()
  for (const r of repos(root)) {
    const base = baseline[r.name]
    const files = new Map()
    if (base) {
      const numstat = await git(r.cwd, ['diff', '--numstat', base])
      for (const line of numstat.split('\n').filter(Boolean)) {
        const [add, del, ...rest] = line.split('\t')
        files.set(rest.join('\t'), { path: rest.join('\t'), added: Number(add) || 0, deleted: Number(del) || 0, state: 'changed' })
      }
    }
    const status = await git(r.cwd, ['status', '--porcelain=v1', '-unormal'])
    for (const line of status.split('\n').filter(Boolean)) {
      const code = line.slice(0, 2)
      const p = line.slice(3).replace(/^"|"$/g, '')
      if (!files.has(p)) files.set(p, { path: p, added: 0, deleted: 0, state: code.trim() === '??' ? 'new' : 'changed' })
      files.get(p).uncommitted = true
    }
    const list = [...files.values()].filter((f) => !f.path.startsWith('foremen-devtools/'))
    const committed = base ? (await git(r.cwd, ['rev-list', '--count', `${base}..HEAD`])).trim() : '0'
    const ahead = (await git(r.cwd, ['rev-list', '--count', 'origin/main..HEAD'])).trim()
    result.repos.push({ name: r.name, files: list, commitsSinceBaseline: Number(committed) || 0, unpushed: Number(ahead) || 0 })
    if (r.name === 'root') {
      for (const f of list) if (f.path.endsWith('bug-report.md')) reportPaths.add(f.path)
    }
  }
  for (const rel of reportPaths) {
    try {
      const text = fs.readFileSync(path.join(root, rel), 'utf8')
      const spec = rel.split('/').slice(-2, -1)[0] || rel
      result.bugReports.push({ path: rel, spec, ...parseBugReport(text) })
    } catch {
      /* deleted */
    }
  }
  return result
}
