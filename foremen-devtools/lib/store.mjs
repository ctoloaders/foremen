// Tiny JSON persistence for devtools state (target, annotations per session, baselines).
import fs from 'node:fs'
import path from 'node:path'

export function createStore(dir) {
  const file = path.join(dir, 'state.json')
  let state = { target: null, annotations: {}, baselines: {}, pushed: {} }
  try {
    state = { ...state, ...JSON.parse(fs.readFileSync(file, 'utf8')) }
  } catch {
    /* first run */
  }
  let timer = null
  const flush = () => {
    fs.mkdirSync(dir, { recursive: true })
    fs.writeFileSync(file, JSON.stringify(state, null, 2))
  }
  return {
    get: () => state,
    save() {
      clearTimeout(timer)
      timer = setTimeout(flush, 150)
    },
  }
}
