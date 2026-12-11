// Long-running helpers: restart the local docker stack, watch the dev redeploy (Cloud Build).
import { spawn, execFile } from 'node:child_process'
import { EventEmitter } from 'node:events'
import { heads, originHeads, repos } from './changes.mjs'

export class Jobs extends EventEmitter {
  constructor({ root }) {
    super()
    this.root = root
    this.seq = 1
    this.jobs = new Map()
    this.watch = null
  }

  snapshot() {
    return {
      jobs: [...this.jobs.values()].map((j) => ({ ...j, log: j.log.slice(-60) })),
      deploy: this.watch,
    }
  }

  #emit() {
    this.emit('event', { type: 'jobs', ...this.snapshot() })
  }

  /** `docker compose up -d --build <services>` for the services whose sources changed. */
  async restartLocal(services) {
    const job = { id: this.seq++, kind: 'restart-local', title: `docker compose up -d --build ${services.join(' ')}`, state: 'running', log: [] }
    this.jobs.set(job.id, job)
    const p = spawn('docker', ['compose', 'up', '-d', '--build', ...services], { cwd: this.root })
    const onData = (d) => {
      job.log.push(...String(d).split('\n').filter(Boolean))
      if (job.log.length > 400) job.log.splice(0, job.log.length - 400)
      this.#emit()
    }
    p.stdout.on('data', onData)
    p.stderr.on('data', onData)
    p.on('error', (e) => {
      job.state = 'failed'
      job.log.push(e.message)
      this.#emit()
    })
    p.on('exit', (code) => {
      job.state = code === 0 ? 'done' : 'failed'
      this.#emit()
    })
    this.#emit()
    return job.id
  }

  /** Polls Cloud Build until the builds of the pushed commits finish. */
  async watchDeploy() {
    const origin = await originHeads(this.root)
    const local = await heads(this.root)
    const targets = repos(this.root)
      .map((r) => ({ repo: r.name, sha: origin[r.name], pushed: origin[r.name] === local[r.name] }))
      .filter((t) => t.sha)
    this.watch = { state: 'watching', startedAt: Date.now(), targets: targets.map((t) => ({ ...t, build: 'waiting' })) }
    this.#emit()
    const tick = async () => {
      if (!this.watch || this.watch.state !== 'watching') return
      let builds = []
      try {
        builds = await new Promise((resolve, reject) =>
          execFile(
            'gcloud',
            ['builds', 'list', '--limit=25', '--format=json'],
            { maxBuffer: 20 * 1024 * 1024, timeout: 60000 },
            (err, out) => (err ? reject(err) : resolve(JSON.parse(out || '[]'))),
          ),
        )
      } catch (e) {
        const text = `${e.stderr || ''} ${e.message || ''}`
        this.watch.note = /reauthent|auth login|credentials/i.test(text)
          ? 'gcloud session expired: run `gcloud auth login`, then press Watch deploy again'
          : `gcloud: ${text.split('\n').find((l) => l.trim()) || 'failed'}`
      }
      for (const t of this.watch.targets) {
        const b = builds.find((x) => (x.substitutions?.COMMIT_SHA || x.sourceProvenance?.resolvedRepoSource?.commitSha) === t.sha)
        if (b) t.build = b.status
      }
      const all = this.watch.targets
      if (all.length && all.every((t) => t.build === 'SUCCESS')) this.watch.state = 'success'
      else if (all.some((t) => ['FAILURE', 'INTERNAL_ERROR', 'TIMEOUT', 'CANCELLED'].includes(t.build))) this.watch.state = 'failed'
      else if (Date.now() - this.watch.startedAt > 25 * 60 * 1000) this.watch.state = 'timeout'
      this.#emit()
      if (this.watch.state === 'watching') setTimeout(tick, 15000)
    }
    tick()
  }

  stopWatch() {
    this.watch = null
    this.#emit()
  }
}
