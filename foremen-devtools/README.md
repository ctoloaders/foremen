# Foremen DevTools

Local tool that speeds up the "see a problem → get it fixed → check it" loop.

```
cd foremen-devtools
npm start            # http://localhost:4100/__dt/
```

Zero dependencies (Node 20+). Needs `kiro-cli` logged in (`kiro-cli whoami`), and `gcloud` only for the dev redeploy watcher.

## How it works

- **Environment picker.** On start you choose **Localhost** (`http://localhost:3000`, the docker frontend) or **Dev** (`https://dev.foremen.eu`). Override with `DEVTOOLS_LOCAL_URL` / `DEVTOOLS_DEV_URL`. Port: `DEVTOOLS_PORT` (default 4100).
- **Reverse proxy.** Foremen is rendered in an iframe served through the devtools origin (`/api`, assets and the collab WebSocket are proxied). The app behaves as usual; because everything is same-origin the shell can pick elements inside it. CSP / frame headers are stripped and cookies rewritten for the proxy. Log in once per environment (localStorage is per origin).
- **DevTools switch** (top right) shows the right-hand panel.

## Panel

| Tab | What it does |
| --- | --- |
| Chat | A real Kiro session of this project through `kiro-cli acp` (same sessions as the IDE/CLI: pick one from the list or start a new one). Permission requests appear inline. |
| Annotations | Everything collected in the session: `browser URL — element id — what to do`. Edit, delete, locate. |
| Changes | Files changed in both git repos since the session started, `bug-report.md` item states (☐ / ~ / ✓), and the finish actions. |
| Review | Walks through every reported item: opens its URL, highlights the element, then **Looks good** or **Needs more…** (creates a follow-up annotation). |

### Annotating
**＋ Add annotation** switches the page into pick mode: hover highlights an element, click selects it, drag selects an area. A small popup asks for the comment (Ctrl/Cmd+Enter to add, Esc to cancel). Markers with numbers stay on the page (amber = pending, blue = sent, green = fixed/verified).

### In work
**In work (N)** sends all pending annotations to the session as a prompt that starts with `Use the foremen-bugfix skill.` followed by one line per item: `URL — element — comment`. The skill's approval gate, follow-up questions and rounds all happen in the chat.

### Finishing
- **Restart localhost** rebuilds only the touched services (`docker compose up -d --build backend|frontend`).
- **Push to main & wait for dev redeploy** asks Kiro to commit (one commit per repo, only its own files) and push to `main`, then polls Cloud Build for the pushed SHAs. Switch to **Dev** afterwards and use **Review**.

State (selected environment, annotations per session, git baselines) is kept in `foremen-devtools/.data/` (git-ignored).

## Notes
- Annotations made before a session exists live in a draft and move into the session when you first send something.
- Selectors prefer `data-testid` / `id`, then a short class/`nth-of-type` path. Review falls back to matching by text if the DOM changed.
- The localhost and dev environments share the `localhost` cookie jar; if you switch environments and get logged out, sign in again.
