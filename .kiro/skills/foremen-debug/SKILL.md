---
name: foremen-debug
description: >-
  Start or restart the Foremen DevTools debugger session (local server on port 4100 that renders
  Foremen on localhost or dev, with the Kiro chat panel, UI annotations, API recording and the fix
  review loop) and return its link. Use when the user asks to start, restart, relaunch, or open the
  Foremen debugger / devtools / debug session, or asks for the devtools link or whether it is
  running.
---

# Foremen debug (start / restart the DevTools session)

The debugger is the `foremen-devtools/` app (zero dependencies, Node 20+). This skill starts or
restarts it on **port 4100** and gives the user the link. Everything is done by one script:
`foremen-devtools/restart.sh`.

## Steps

1. Run the script from the workspace root and read its output:

   ```
   foremen-devtools/restart.sh
   ```

   - Use `foremen-devtools/restart.sh --status` when the user only asks whether it is running.
   - Do not start `node server.mjs` by hand or on another port unless the user names a port; if
     they do, run `DEVTOOLS_PORT=<port> foremen-devtools/restart.sh`.

2. Handle the exit code:

   | Exit | Meaning | What to do |
   | --- | --- | --- |
   | 0 | Started / restarted | Reply with the link (below). |
   | 3 | **Busy**: Kiro turns are running or approvals are pending | Do NOT force. Tell the user what is running (the script prints counts) and that a restart interrupts it. Re-run with `--force` only if they confirm. |
   | 2 | node missing | Say so; nothing else to do. |
   | 4 | Did not start | Show the last log lines the script printed; check whether the port is held by something else (`lsof -iTCP:4100 -sTCP:LISTEN`). |

3. Reply with the link and a one-line status. Keep it short:

   ```
   DevTools: http://localhost:4100/__dt/
   Environment: localhost · Approve for me: off · PID 12345
   ```

   Add a warning line only when the output has one (for example `kiro-cli` missing).

## What the script guarantees

- **Annotations are never lost.** Before restarting it copies `.data/state.json` to
  `.data/backups/state-<timestamp>.json` (last 10 kept). Annotations, selected environment and
  "Approve for me" live in that file, so they come back after the restart.
- **No silent interruption.** If a Kiro turn is running or an approval is pending it refuses
  (exit 3) unless `--force` is given.
- It stops the old process on the port (TERM, then KILL), starts a fresh one detached
  (`nohup`, log in `/tmp/foremen-devtools-<port>.log`), and waits until the API answers before
  printing the URL.

## Notes for the answer

- The page has to be refreshed in the browser after a restart; the user stays logged in to
  Foremen only if the browser keeps the same origin (`localhost:4100`).
- The app under test is chosen inside DevTools (Localhost `http://localhost:3000` or Dev
  `https://dev.foremen.eu`); the local docker frontend must be up for Localhost
  (`docker compose up -d frontend backend`). Mention it only if the user reports a blank page.
- Never print secrets or the contents of `.data/state.json`.
