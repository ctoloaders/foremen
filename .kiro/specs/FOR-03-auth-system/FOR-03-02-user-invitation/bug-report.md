# Bug report: FOR-03-02-user-invitation

Screen URL: login and client invitation flow (no URL given)

## Round 1 (2026-12-01)

Screen URL: login and client invitation flow (no URL given)

- [ ] 1. Login and client invitation nuances: fix the emails
  - Triage: observed: invitation/login emails wrong or not delivered (details not given); expected: correct emails. Layer: backend. Suspect: invitation mail templates and mail sender config. Needs concrete symptoms from the user.
  - _Depends on: none_
- [ ] V1. Validate Round 1 in browser
  - Bring up the local stack, reproduce each fixed bug at the URL, confirm fixed.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1
- **Wave 2:** V1
