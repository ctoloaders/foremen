#!/usr/bin/env bash
# Start or restart Foremen DevTools and print its URL.
#
#   ./restart.sh            safe restart: refuses if Kiro is mid-turn or waiting for an approval
#   ./restart.sh --force    restart anyway (running turns are interrupted)
#   ./restart.sh --status   only report; change nothing
#
# Env: DEVTOOLS_PORT (default 4100), DEVTOOLS_LOCAL_URL, DEVTOOLS_DEV_URL.
# Exit codes: 0 ok, 2 prerequisites missing, 3 busy (use --force), 4 failed to start.
set -u

PORT="${DEVTOOLS_PORT:-4100}"
DIR="$(cd "$(dirname "$0")" && pwd)"
URL="http://localhost:${PORT}/__dt/"
API="http://127.0.0.1:${PORT}/__dt/api"
LOG="/tmp/foremen-devtools-${PORT}.log"
MODE="${1:-}"

json() { python3 -c "import sys,json
try:
    d=json.load(sys.stdin)
    $1
except Exception:
    print('')"; }

listener_pids() { lsof -tiTCP:"${PORT}" -sTCP:LISTEN 2>/dev/null; }

report() {
  local state
  state="$(curl -s -m 5 "${API}/state" || true)"
  if [ -z "$state" ]; then echo "STATUS=down"; return; fi
  echo "STATUS=up"
  echo "PID=$(listener_pids | head -1)"
  echo "ENVIRONMENT=$(echo "$state" | json "print(d.get('mode') or 'not chosen')")"
  echo "APPROVE_FOR_ME=$(echo "$state" | json "print('on' if d.get('autoApprove') else 'off')")"
  echo "PENDING_APPROVALS=$(echo "$state" | json "print(len(d.get('permissions', [])))")"
  echo "RUNNING_TURNS=$(curl -s -m 10 "${API}/sessions" | json "print(len([s for s in d.get('sessions', []) if s.get('running')]))")"
}

if [ "$MODE" = "--status" ]; then
  report
  echo "URL=${URL}"
  exit 0
fi

command -v node >/dev/null || { echo "ERROR: node is not installed"; exit 2; }
command -v kiro-cli >/dev/null || echo "WARNING: kiro-cli not found in PATH, the chat will not work"

# --- refuse to interrupt live work unless asked -----------------------------------------------
if [ -n "$(listener_pids)" ] && [ "$MODE" != "--force" ]; then
  RUNNING="$(curl -s -m 10 "${API}/sessions" | json "print(len([s for s in d.get('sessions', []) if s.get('running')]))")"
  PENDING="$(curl -s -m 5 "${API}/state" | json "print(len(d.get('permissions', [])))")"
  if [ "${RUNNING:-0}" != "0" ] || [ "${PENDING:-0}" != "0" ]; then
    echo "BUSY: ${RUNNING:-0} running Kiro turn(s), ${PENDING:-0} pending approval(s)."
    echo "Restarting would interrupt them. Answer the approvals / wait, or run: $0 --force"
    echo "URL=${URL}"
    exit 3
  fi
fi

# --- back up annotations before touching the process -------------------------------------------
if [ -f "${DIR}/.data/state.json" ]; then
  mkdir -p "${DIR}/.data/backups"
  cp -p "${DIR}/.data/state.json" "${DIR}/.data/backups/state-$(date +%Y%m%d-%H%M%S).json"
  ls -1t "${DIR}"/.data/backups/state-*.json 2>/dev/null | tail -n +11 | xargs -I{} rm -f {}
fi

# --- stop the old instance ---------------------------------------------------------------------
PIDS="$(listener_pids)"
if [ -n "$PIDS" ]; then
  # shellcheck disable=SC2086
  kill $PIDS 2>/dev/null
  for _ in 1 2 3 4 5 6 7 8 9 10; do [ -z "$(listener_pids)" ] && break; sleep 0.5; done
  if [ -n "$(listener_pids)" ]; then
    # shellcheck disable=SC2046
    kill -9 $(listener_pids) 2>/dev/null
    sleep 0.5
  fi
  # the `kiro-cli acp` child of the old server exits with its parent; make sure no orphan stays
  pkill -f "kiro-cli acp" -P "$(echo "$PIDS" | head -1)" 2>/dev/null || true
fi

# --- start -------------------------------------------------------------------------------------
cd "$DIR" || exit 4
DEVTOOLS_PORT="$PORT" nohup node server.mjs > "$LOG" 2>&1 &
NEWPID=$!
disown "$NEWPID" 2>/dev/null || true

for _ in $(seq 1 30); do
  if curl -s -m 2 -o /dev/null "${API}/state"; then
    report
    echo "URL=${URL}"
    echo "LOG=${LOG}"
    exit 0
  fi
  kill -0 "$NEWPID" 2>/dev/null || break
  sleep 0.5
done

echo "ERROR: DevTools did not come up on port ${PORT}. Last log lines:"
tail -n 15 "$LOG"
exit 4
