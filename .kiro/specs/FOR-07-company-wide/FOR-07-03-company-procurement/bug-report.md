# Bug report: FOR-07-03-company-procurement

## Round 1 (2026-11-27)

Screen: mobile, "Dodaj wydatek" (`/expenses/new`, `ExpenseUploadPage`, R8.4).

- [x] 1. Adding a new expense must preselect the active project
  - Triage: observed the project select of the expense form starts empty ("no project") on `/expenses/new`;
    expected it preselected with the working (active) project when that project is in the form's project list.
    Layer: frontend. Cause: `ExpenseUploadForm` already takes `defaultProjectId`, but `ExpenseUploadPage` renders
    it without one. The project list arrives asynchronously (`fetchExpenseOptions`), so the default must be applied
    when the options load, and only if the working project is in `options.projects` (otherwise stay on "no
    project"). Files: `ExpenseUploadPage.tsx` (pass `getWorkingProjectId()`), `ExpenseUploadForm.tsx` (apply the
    default once the options are loaded and the user has not picked a value yet). No backend change, no i18n.
  - _Requirements: 8.4_
  - _Depends on: none_
- [x] V1. Validate Round 1 on a mobile viewport
  - With a working project set, open "Dodaj wydatek" from the drawer and from the bottom bar: the project select
    shows the working project; with no working project (or one not in the list) it shows "no project".
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1.
- **Wave 2:** V1.

## Round 1 — validation results (2026-11-28)

Local stack (rebuilt backend and frontend), WORKER `info+valera@foremen.eu`, MANAGER `katarzyna@loaders.dev`, SALESMAN `probe.salesman@example.com`.

- Mobile, working project 2, drawer → "Dodaj wydatek": the project select shows project 2. ✅
- Unit tests: preselected when selectable; "no project" when the working project is not in the list or not set.
  `expense-upload` tests pass. V1 stays open until dev is redeployed.

## Dev validation (2026-11-28)

Dev (after deploy of root `d29ccff`, frontend `ba22b13`): test users created through the app (MANAGER 20, WORKER 21, `test+qa2-*@example.com`) on test project 31 (set to ACTIVE for the checks, back to CANCELLED after; both users deactivated). On dev the WORKER role holds `PAYROLL` READ and `WORK_CATALOG` READ, but not `WORK_PRICES` or `ESTIMATE`.

- Mobile, WORKER, working project 31: drawer → "Dodaj wydatek" shows project 31 in the project select. ✅

## Round 2 (2026-12-01)

Screen URL: https://dev.foremen.eu/company/procurement

- [~] 1. "Open in project" always lands in the active project on the last remembered tab, whatever project the row belongs to
  - Triage: observed: the link target is correct, but the navigation is overridden by the active-project behavior (working project and tab memory); expected: user goes to the row's own project (and the intended tab) WITHOUT changing the active project. Layer: frontend. Suspect: `features/company-procurement` link, `features/project-workspace/state/workingProject.ts`, `projectTabMemory.ts`, `ProjectWorkspacePage.tsx`.
  - Remaining: code done, awaiting browser validation (project hydrated from the URL; company links pass state keepWorkingProject so the active project is untouched).
  - _Depends on: none_
- [ ] 2. Allow matching directly on this screen (load either a material from the purchase plan or a work/work group)
  - Triage: observed: matching requires leaving the screen; expected: inline matching of a procurement position to a purchase-plan material or to a work/work group. Layer: both. Feature-sized: moved to a separate spec, not part of this round.
  - _Depends on: none_
- [ ] V2. Validate Round 2 in browser
  - Bring up the local stack, reproduce each fixed bug at the URL, confirm fixed.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 2

- **Wave 1 (parallel):** 1, 2
- **Wave 2:** V2
