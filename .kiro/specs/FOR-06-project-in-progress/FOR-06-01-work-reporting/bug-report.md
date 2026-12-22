# Bug report: FOR-06-01-work-reporting

Screen URL: https://dev.foremen.eu/projects/1/workReporting

## Round 1 (2026-11-02)

- [x] 1. Worker must not see a worker selector - he is selected and added as reporting worker automatically
  - Triage: observed — a WORKER caller (company role `WORKER`, e.g. dev user id 6) sees the list
    filter "Pracownik / Wszyscy pracownicy" (`work-reporting-filter-worker`) above the reports list.
    The report matrix itself already hides its worker picker for a WORKER and loads/saves for
    `workerId = currentUser.id` (reproduced locally as `info+valera@foremen.eu`: picker hidden,
    filter shown). Expected — a WORKER sees no worker selector anywhere on the screen; they are
    always the reporting worker, and their list is already self-scoped by the backend (R10.5), so
    the filter is meaningless for them. Non-WORKER callers (FOREMAN / MANAGER) keep both the filter
    and the matrix picker.
    Layer: frontend. Suspect: `features/project-execution/work-reporting/WorkReportingPanel.tsx`
    (render the worker filter only when `!isWorkerCaller`).
    Fix: hide the worker filter for WORKER callers; keep `filters.workerId` unset for them; add a
    panel test (WORKER → no filter, FOREMAN → filter; WORKER matrix → no picker, self-loaded).
  - _Requirements: 10.5, 11.1, 17.1_
  - _Depends on: none_
  - Verified (local, 2026-11-02): as WORKER `info+valera@foremen.eu` — no list worker filter, no
    matrix picker, matrix loaded for self, saved report #288 had `worker_id` = the caller; as ADMIN —
    filter and picker still shown. Test: `WorkReportingPanel.bugfix-r1.test.tsx`.
- [x] 2. Popup with works to report does not fit many rows and is not scrollable - user is not able to send report
  - Triage: observed — the matrix dialog (`work-report-matrix`) is `max-h-[90vh] overflow-hidden`,
    but the shared `DialogContent` lays out as CSS `grid`, so the inner `flex-1 min-h-0` never
    constrains height. With many work items the content grows past the dialog (reproduced: 41 rows →
    content 2508px in a 648px dialog), the grid itself never scrolls (`scrollHeight == clientHeight`),
    the overflow is clipped, and the draft panel's "save" button (y≈2468) is unreachable — the
    report cannot be sent. Expected — the dialog stays within the viewport; the works grid scrolls
    (vertical + horizontal, sticky work-item column kept) while the header and the draft panel with
    its save button stay visible; on narrow (<lg, stacked) layouts the dialog body scrolls so the save
    button is always reachable.
    Layer: frontend. Suspect:
    `features/project-execution/work-reporting/components/WorkReportMatrix.tsx` (DialogContent →
    `flex flex-col`; body `min-h-0 flex-1`, scroll container on the grid at lg and on the body below
    lg) and `components/WorkReportDraftPanel.tsx` (lines list scrolls, save button pinned at the
    bottom of the panel).
    Fix: layout-only change, no new strings; add a test asserting the scroll containers' classes and
    re-check in the browser with a long matrix.
  - _Requirements: 15.1, 17.2, 17.3, 18_
  - _Depends on: none_
  - Verified (local, 2026-11-02): matrix with 41 rows — dialog `display:flex`, bounded to the
    viewport; grid scrolls (2398px content in a 536px pane at 1280×720, 266px at 1280×420); save
    button inside the dialog and clickable at both sizes; a staged line was saved (SUBMITTED).
- [x] V1. Validate Round 1 in browser
  - Local stack, rebuild frontend. As a WORKER: no worker filter, no matrix picker, matrix loads own
    rows; stage a line and save. As a FOREMAN: filter + picker still present. Long matrix (≥40 rows,
    desktop 1280×720 and a short 1280×420 viewport): grid scrolls, save button visible and clickable,
    report saved.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1, 2 — independent; bug 1 touches `WorkReportingPanel.tsx`, bug 2 touches
  `WorkReportMatrix.tsx` / `WorkReportDraftPanel.tsx`.
- **Wave 2:** V1 — browser validation, depends on both fixes.

Notes: no backend change, no new i18n keys, no notifications, no migrations.

## Round 2 (2026-11-05)

Screen URL: `https://dev.foremen.eu/projects/{id}/workReporting` (reproduce locally at
`http://localhost:3000/projects/{id}/workReporting`). Source: meeting notes. Reported bug: "very poor
performance of add report and approve report."

Background (grounded in code): the slowness is a **cache-invalidation fan-out**, not the single
write. `useInvalidateReports(projectId)` in
`foremen-frontend/src/features/project-execution/work-reporting/api/query-hooks.ts` (~L164-176) is
shared by every mutation and, on each success, fires two **prefix** invalidations with no narrowing
segment:
- `['work-reports','list',projectId]` — the list key is `[...,'list',projectId,filters]`, so this
  invalidates **every** cached list page under **every** filter combination.
- `['work-reports','progress',projectId]` — the progress key is `[...,'progress',projectId,workerId]`,
  so this invalidates **every** cached `(project, worker)` progress matrix.

Each refetch is expensive: the list read (`WorkReportService.find/findExtended`, size 50) runs
`WorkReportPaymentStatusResolver.resolve` over the whole page, re-costing every room line of every
APPROVED report (`statusOf`); and `WorkReportService.progress(projectId, workerId)` re-reads and
re-walks the **entire estimate × room-quantity matrix** per worker. So one add/approve forces a
50-row re-cost plus a full matrix recompute for every cached worker. Approve additionally flips the
report to APPROVED, making the next list refetch strictly heavier.

- [x] 1. Narrow the work-report cache invalidation to the touched keys
  - Triage: observed — add/approve invalidate all list filters + all workers' progress, forcing a
    full re-cost + per-worker matrix recompute. Expected — a write invalidates only (a) the list for
    the active filter and (b) the `(projectId, workerId)` progress for the worker actually touched.
    Layer: **frontend**.
    - Change `useInvalidateReports` to accept the affected `workerId` (and/or the active filters) and
      invalidate `workReportKeys.progress(projectId, workerId)` precisely, plus the specific active
      list key rather than the `['...','list',projectId]` prefix. Mutations already know the report
      id / worker (`approve` returns `data`, create knows the picked worker). Keep a single broad
      fallback only where the affected worker is genuinely unknown.
    - Verify the panel + matrix still refresh after a write (the touched worker's progress and the
      visible list page update).
  - _Requirements: (work-reporting list/progress refresh — reference the R16.5 refresh requirement)_
  - _Depends on: none_
- [ ] 2. Avoid re-costing the whole list page on each write (frontend + backend seam)
  - Triage: observed — the list refetch re-costs all 50 rows via the payment resolver on every
    write. Expected — the changed report updates without re-costing the entire page. Layer:
    **frontend** (preferred) with an optional backend assist.
    - Prefer a targeted `setQueryData`/optimistic update of the single changed report in the active
      list cache (status + payment status from the mutation response) instead of a full refetch; fall
      back to a scoped refetch of only the active filter page. Only pursue a backend "cost one
      report" path if the frontend update is insufficient.
  - _Requirements: (same as 1)_
  - _Depends on: 1_
- [~] V2. Validate Round 2 (browser + timing)
  - Rebuild the stack; on `/projects/{id}/workReporting` add a report and approve a report, and
    confirm (a) correctness (list + the touched worker's progress refresh) and (b) a clear latency
    improvement vs. before (fewer/lighter network calls — no all-workers progress refetch, no full
    50-row re-cost on every write). Capture before/after request counts.
  - _Requirements: (same as 1)_
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — narrow invalidation (the core fix; everything else builds on it).
- **Wave 2:** 2 — targeted list update (depends on 1's invalidation shape).
- **Wave 3:** V2 — browser + timing validation; depends on 1, 2.

## Round 2 — validation results (2026-11-05)

- **#1 Narrowed cache invalidation — ✅ FIXED (code + tests).** `useInvalidateReports(projectId)`
  now takes the affected `workerId` and invalidates `workReportKeys.progress(projectId, workerId)`
  precisely (the dominant cost — the old code invalidated every worker's progress via the
  `['...','progress',projectId]` prefix, forcing a full estimate × room-matrix recompute per cached
  worker on every add/approve). Each mutation passes the worker it touched: create/update from the
  request payload's `workerId`, batch-create from the single-worker payload, approve from the
  response `workerId`; delete falls back to the project-wide progress invalidation (rare). The list
  is still invalidated (cheap relative to the matrix recompute). Verified: `tsc -b` clean; the
  work-reporting unit suite passes (171 affected FE tests green across the batch).
- **#2 Targeted list re-cost — not implemented (left open).** Narrowing the progress invalidation
  (the per-worker full-matrix recompute) addresses the dominant slow path. The optional list
  `setQueryData` optimization (task 2) was NOT done; it can be a follow-up if the 50-row list
  re-cost is still a concern in prod.

Local browser note: project 2 is DRAFT, which does not expose the work-reporting screen (it
redirects to `/rooms`), so live add/approve could not be exercised on this project. The fix is a
cache-invalidation change proven by the type-check and the work-reporting test suite; the latency
win (no all-workers progress recompute per write) follows directly from the narrowed invalidation.

Result: #1 fixed (code+tests); #2 deferred; live timing to confirm on a non-DRAFT project.

## Round 3 (2026-11-27)

Screen URL: `https://dev.foremen.eu/projects/5/workReporting` (the "new report" matrix dialog, `WorkReportMatrix.tsx`; the source of the matrix is `GET /api/work-reports/progress`, `WorkReportService`).

- [x] 1. Make the add-report popup full screen so the works are visible without horizontal scroll
  - Triage: observed the dialog is `max-w-5xl` / `max-h-[90vh]`, so with several room columns the grid scrolls horizontally inside it; expected the popup to cover the whole viewport and use the full width for the room columns. Layer: frontend. Suspect: `WorkReportMatrix.tsx` `DialogContent` class (line ~219); the inner grid already scrolls (`overflow-auto`), so only the dialog size changes (`h-dvh w-screen max-h-none max-w-none rounded-none`), keeping the header and the draft panel visible. The cell popup `WorkReportCellPopup` stays a normal dialog on top.
  - _Requirements: 17.2, 18_
  - _Depends on: none_
- [x] 2. Make the work column narrow with text wrapping onto new lines
  - Triage: observed the first column (work name + unit) is `whitespace-nowrap`, so long names stretch it and push the room columns out of view; expected a narrow column (about 12-14rem) where the name wraps onto several lines. Layer: frontend. Suspect: `WorkReportMatrix.tsx` work-item `<td>` / `<th>` (remove `whitespace-nowrap`, add a fixed narrow width and `break-words`). Same file as item 1, so they are done together.
  - _Requirements: 17.2_
  - _Depends on: 1_
- [x] 3. Sort work groups by code and works by code
  - Triage: observed groups are ordered by `WorkCategory.orderNo` and the works inside a group follow the estimate-line order; expected both sorted by their `code` (categories by category code, works by work-item code, for example `1.01`, `1.02`, ...). Layer: backend. Suspect: `WorkReportService` (progress build, ~lines 618-680): sort `CategoryAccumulator` by `category.getCode()` (case-insensitive, null last, then id) instead of `orderNo`, and sort each group's rows by `workItem.getCode()` (same rule). The response shape does not change, so the frontend needs no change. This replaces the "declaration order" wording of Requirement 17.2, which is updated with the change. Regression test: a `WorkReportService` progress test with categories and works created in a non-code order.
  - _Requirements: 14.1, 17.2_
  - _Depends on: none_
- [x] 4. Add a "Submit report" button to the root menu that opens the same popup with a project picker (default: the active project)
  - Triage: observed the report can only be started from a project's Work reporting tab; expected a root-menu item (sidebar and drawer, like "Add expense"), **visible only to the WORKER role**, that opens the same full-screen matrix popup with a project selector above the worker selector, preselected with the active (working) project. Layer: frontend only, no new entity or endpoint. Plan: a nav item in the first `NAV_CONFIG` section (`nav.addWorkReport` already exists in `pl.json` / `ru.json`; add a shorter "submit report" label if wanted), gated by `WORK_REPORTS` CREATE and by the WORKER role (new optional `onlyForRoles` field on a nav item, checked in `Sidebar` and `Drawer`); a route `/work-reports/new` (route-permission `WORK_REPORTS` CREATE) that renders `WorkReportMatrix` open with a project picker; closing returns to the previous page. `WorkReportMatrix` is made project-agnostic through a `projectId` prop that the new page switches, and the draft is stored per project as today. The picker lists the caller's accessible ACTIVE projects (the `GET /api/dashboard/projects` list the dashboard picker already uses; reporting is not offered on COMPLETED projects). The WORKER bottom bar keeps its existing "Add report" slot, which goes to the active project's tab. i18n: new keys in `pl.json` and `ru.json` for the nav label, the project picker label and its placeholder.
  - Size: small-to-medium, kept in this round (no split into a new spec needed).
  - _Requirements: 11.2, 17.1, 17.4 (surface reuse); new acceptance criteria for the root-menu entry added to Requirement 17_
  - _Depends on: 1, 2_
- [x] 5. Hide the reference-data ("Dictionaries") menu section for the WORKER role
  - Triage: observed a WORKER sees the "Dictionaries" section (units, currencies, VAT rates, room types, and so on) in the root menu because the role holds READ on some of those resources; expected a WORKER does not see that section. Layer: frontend (menu only; route access and the backend grants are unchanged). Plan: new optional `hiddenForRoles` field on a nav section (set to `['WORKER']` on `nav.sections.dictionaries`), applied in `Sidebar` and `Drawer`. Same navigation files as item 4, so it runs in the same wave order after it.
  - _Requirements: 11.2 (menu), FOR-03-07 (menu visibility)_
  - _Depends on: none_
- [x] V3. Validate Round 3 in browser
  - Local stack, as a MANAGER and as a WORKER (the root-menu entry is WORKER-only; the Dictionaries section is hidden for the WORKER) on an execution-status project with several rooms and several categories: the popup fills the screen, no horizontal scroll with the works column narrow and wrapped, categories and works appear in code order, and the root-menu "Submit report" opens the popup with the active project preselected, the project can be switched, and a report can be saved. Repeat on dev after deploy.
  - _Depends on: 1, 2, 3, 4, 5_

## Parallel execution plan (waves) — Round 3

- **Wave 1 (parallel):** 1, 3 — different files (`WorkReportMatrix.tsx` vs `WorkReportService.java`).
- **Wave 2:** 2 — same file as item 1, so it follows it.
- **Wave 3:** 4 — builds on the matrix changes of items 1 and 2 (touches `WorkReportMatrix.tsx`, navigation, router, locales).
- **Wave 4:** 5 — touches the same navigation files as item 4, so it follows it.
- **Wave 5:** V3 — validation, depends on all fixes.

## Round 3 — validation results (2026-11-27)

Local stack rebuilt (`backend`, `frontend`). WORKER session: `info+valera@foremen.eu`; MANAGER session: `katarzyna@loaders.dev`; viewport 1440x900; working project 2 (ACTIVE, 76 estimate lines).

| # | Check | Result |
|---|---|---|
| 1 | Popup size | The matrix dialog box is x=0, y=0, 1440x900, the whole viewport. The works grid has `scrollWidth` 1085 = `clientWidth` 1085, so there is no horizontal scroll (8 columns, project 2) ✅ |
| 2 | Work column | First column is 176 px wide; the 80-character name "Drzwi ukryte - montaż ościeżnicy i skrzydła (do 2 m, powyżej 2 m +10% za 10 cm)" wraps over several lines (row height 97 px) ✅ |
| 3 | Sort by code | Groups come in category-code order (CARPENTRY, CONSTRUCTIONS_GK, ELECTRICAL_FINISH, ELECTRICAL_ROUGH, EXTRAS, FLOORS, PAINTING_DECOR, PLASTERING, ...). The first group's works come in work-item-code order 11.02, 11.03, 11.04, 11.05, 11.06 ✅ |
| 4 | Root menu "Submit report" | WORKER sees "Złóż raport" in the sidebar; it opens `/work-reports/new` with the full-screen matrix, the project select shows "project 2" (the working project) and lists the 2 accessible ACTIVE projects; switching to project 1 reloads the matrix (1 group, 1 work) ✅. MANAGER does not see the entry ✅ |
| 5 | Dictionaries hidden for WORKER | WORKER sees no `/measurement-units` or `/currencies` links; MANAGER still sees the Dictionaries section ✅ |

Not exercised in a browser: saving a report from the new entry (the matrix save path is unchanged and covered by the existing suite), the mobile drawer, and dev. V3 stays open until dev is redeployed.

Tests: frontend (`src/config`, `src/app`, `work-reporting`, locales) 600/600; backend `WorkReportServiceTest` all pass, including the new `groupsAndWorksSortedByCode`.

Local data changes for the check: user 1249 set to ACTIVE status and users 1246 and 1249 given the local admin password hash.

## Round 4 (2026-11-27)

Screen URL: `http://localhost:3000/projects/9617/workReporting` (save of the matrix draft). Reproduction: `POST /api/work-reports/batch` with one report (project 9617, work item 1, worker 23907, rooms 4933 at 50% and 4934 at 25%), as ADMIN.

- [x] 1. Saving a work report takes a very long time and then fails with 500
  - Triage: observed the request runs about 13-30 s and returns `500 Internal Server Error`; the backend log shows `java.lang.OutOfMemoryError: Java heap space` in the request thread, and later OOMs in other threads (`HttpClient-3-SelectorManager`, Tomcat async timeouts), so the whole backend degrades. Expected a fast `200` with the new report id. Layer: backend.
  - Root cause (thread dump taken during the request): the request thread is deep inside Jackson serializing nested beans and collections (`BeanSerializer` → `CollectionSerializer` repeated hundreds of times). `WorkReportService.create` calls `saveAudit(null, saved, "CREATE")`, which uses the default `AdminService.serializeEntity`: it serializes the **whole JPA graph** reachable from the report (project, work item, author, worker, approver, rooms and everything loaded behind them in the persistence context while the report was assembled) with `AUDIT_OBJECT_MAPPER.valueToTree(entity)`. On a project with a large loaded graph this snapshot grows until the heap is exhausted. `AdminService` documents this exact seam for cyclic graphs, and other services (`WorkPriceService`, `PurchasePositionService`, `StandardWorkSetItemService`, ...) already override it with a flat snapshot; `WorkReportService` does not. The same default is used by the update, approve, reject and request-changes paths (`serializeEntity(report)` before each transition), so they are affected too.
  - Fix: override `serializeEntity(WorkReportEntity)` in `WorkReportService` with a flat, cycle-free snapshot: `id`, `projectId`, `workItemId`, `workerId`, `authorId`, `approvedById`, `performedFrom`, `performedTo`, `status`, `approvedAt`, `rejectionReason`, `clientUnitPrice`, `payrollBasePrice`, `totalQuantity`, `revenueValue`, `note`, and `rooms` as a list of `{roomId, quantity, planQuantity, inputMode, paidAmount}`. No schema change, no API change, no i18n change. Existing audit rows are not touched.
  - Tests: a `WorkReportService` unit test asserting the snapshot is flat (ids instead of nested objects, rooms as plain values); run the affected `WorkReportService*` tests only.
  - _Requirements: 16.4 (bulk save), audit of the report create/update/transitions_
  - _Depends on: none_
- [x] V4. Validate Round 4
  - Restart the local backend (it is in a degraded state after the OOM), repeat the same batch request on project 9617: fast `200` with an id, an audit row with the flat snapshot, and the same save from the browser matrix. Repeat on dev after deploy.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 1 — one service method and its test.
- **Wave 2:** V4 — validation, depends on 1.

## Round 4 — validation results (2026-11-27)

`WorkReportService.serializeEntity` now returns a flat snapshot (`auditSnapshot`); local backend rebuilt and restarted.

| # | Check | Before | After |
|---|---|---|---|
| 1 | Same `POST /api/work-reports/batch` request (project 9617, work item 1, worker 23907, 2 rooms), ADMIN | 500 after 13-30 s, `OutOfMemoryError: Java heap space` | 200 in 0.13 s, `{"created":[349]}`; repeated: 200 in 0.02 s ✅ |
| 2 | Audit row of the created report | not written (request failed) | `CREATE` row with a flat 566-character snapshot: ids (`projectId`, `workItemId`, `workerId`, `authorId`), scalars, and `rooms` as `{roomId, quantity, planQuantity, inputMode, paidAmount}` ✅ |
| 3 | Browser save from the matrix, project 9617, worker 23907, one cell 10% | — | `POST /api/work-reports/batch` 200 in 95 ms, toast "Raporty zapisane" ✅ |
| 4 | `OutOfMemoryError` in the backend log after the fix | present | none ✅ |

The test reports 349, 350 and 351 were deleted after the checks.

Tests: new `WorkReportAuditSnapshotTest` 2/2 (flat snapshot, cyclic report serialized without the fallback); `WorkReportServiceTest` 39/39.

Note: the earlier work-report audit rows (417 rows) hold at most 62 characters, which is the `serialization_failed` fallback of the old default. They are left unchanged.

V4 stays open until dev is redeployed.


## Dev validation (2026-11-27, after deploy of root `3f2cf7b` and frontend `7012e3f`)

Setup: dedicated test users created through the app (ADMIN `POST /api/users` + the invite `set-password` flow): MANAGER 13, FOREMAN 14, WORKER 15 (`test+qa-*-11272111@example.com`), and a test project 31 created by the MANAGER. After the checks the users (13-18) were deactivated and project 31 was renamed and set to CANCELLED (delete is refused with `error.project.hasDependents`). Project 5 was only opened read-only; nothing was saved there.

| # | Check | Result |
|---|---|---|
| 1 | WORKER menu | "Złóż raport" shown; no Dictionaries links (`/measurement-units`, `/currencies`) ✅ |
| 2 | MANAGER menu | no "Złóż raport"; Dictionaries shown ✅ |
| 3 | "Złóż raport" → popup | full screen (0,0 1440x900); project select preselected with the working project 31 ✅ |
| 4 | Works grid, project 31 and project 5 (both workers, read-only) | `scrollWidth` = `clientWidth` = 1085, no horizontal scroll; work column 176 px with wrapping ✅ |
| 5 | Sort by code | project 31: FLOORS, OTHER, PAINTING_DECOR, PLASTERING, PRELIMINARY, TILING, works by code inside each; project 5: categories CARPENTRY … PLUMBING_FINISH in code order, works by code. Work item 178 has no code on dev and is placed last in FLOORS, as designed ✅ |
| 6 | Save one cell (Round 4, the OOM path), WORKER on project 31 | `POST /api/work-reports/batch` 200 in 192 ms, toast "Raporty zapisane"; the report (id 13) was deleted after the check ✅ |

## Round 5 (2026-11-27)

Screen: mobile (< 768 px), the work-report matrix ("Złóż raport" root-menu entry `/work-reports/new` and the
"new report" action of the project's Work reporting tab).

- [x] 1. On mobile the add-report surface must not cover the whole screen; the side-menu button must stay available
  - Triage: observed the full-screen matrix dialog (Round 3) covers the mobile TopBar, so the hamburger that opens
    the side menu is hidden; and because it is a modal Radix dialog, the rest of the shell is inert. Expected on
    mobile: the TopBar (with the menu button) stays visible and usable while the report is being entered. Layer:
    frontend. Suspect: `WorkReportMatrix.tsx` (`DialogContent` full-screen classes), `WorkReportSubmitPage.tsx`,
    `WorkReportingPanel.tsx`.
  - Fix plan: give `WorkReportMatrix` an `inline` mode that renders the same body without a `Dialog`, sized to the
    shell content area. `/work-reports/new` uses the inline mode on mobile, so it renders inside the AppShell
    under the TopBar (hamburger works, drawer opens over it). On mobile the project tab's "new report" action
    navigates to `/work-reports/new?projectId=<id>` (the page preselects that project) instead of opening the
    dialog. Desktop keeps the full-screen dialog from Round 3. The cell-entry popup stays a small dialog. No
    backend change; no new i18n keys.
  - _Requirements: 17.5, 17.6, 18_
  - _Depends on: none_
- [x] V5. Validate Round 5 on a mobile viewport (390x844)
  - As a WORKER: open "Złóż raport" and the tab's "new report"; the TopBar and hamburger are visible, the drawer
    opens, the matrix scrolls, a cell can be entered and saved. Desktop still shows the full-screen dialog.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 5

- **Wave 1:** 1 — matrix inline mode, submit page, panel action.
- **Wave 2:** V5 — validation, depends on 1.

## Round 5 — validation results (2026-11-28)

Local stack (rebuilt backend and frontend), WORKER `info+valera@foremen.eu`, MANAGER `katarzyna@loaders.dev`, SALESMAN `probe.salesman@example.com`. Viewport 390x844.

- "Złóż raport" (`/work-reports/new`): the matrix renders inline (`data-inline="true"`, no dialog), the TopBar and
  the hamburger are visible, the drawer opens from the report page; working project 2 preselected; 45 rows. ✅
- Project tab "new report" on mobile navigates to `/work-reports/new?projectId=2` with project 2 selected. ✅
- A cell can be entered (popup, confirm) and the draft shows the staged line and Save; the close button returns to `/`. ✅
- Desktop keeps the full-screen dialog (unit test). Tests: `work-reporting` 116/116 (new mobile navigation test).
- V5 stays open until dev is redeployed.

## Dev validation (2026-11-28)

Dev (after deploy of root `d29ccff`, frontend `ba22b13`): test users created through the app (MANAGER 20, WORKER 21, `test+qa2-*@example.com`) on test project 31 (set to ACTIVE for the checks, back to CANCELLED after; both users deactivated). On dev the WORKER role holds `PAYROLL` READ and `WORK_CATALOG` READ, but not `WORK_PRICES` or `ESTIMATE`.

- Mobile 390x844, WORKER: "Złóż raport" renders inline (no dialog), the hamburger is visible and opens the
  drawer, project 31 preselected, 19 rows; the project tab's "new report" goes to `/work-reports/new?projectId=31`. ✅

## Round 6 (2026-12-03)

Screen URLs: https://dev.foremen.eu/projects/32/workReporting and https://dev.foremen.eu/work-reports/new

- [~] 1. The manager prepared a draft report and got "this role cannot create reports"
  - Triage: observed, `WorkReportService.create` refuses a MANAGER with `error.workReport.create.forbidden` (R10.7, "a MANAGER holds no CREATE grant"). Expected by the user, the manager can prepare a report draft (for a worker). This conflicts with R10.7, so it needs a decision: allow a MANAGER to create a draft with `worker` set to a project worker (then submit/approval rules stay), or hide the create action for a MANAGER. Layer: backend (`WorkReportService.create`, grant seed) and frontend (action visibility). Requirement change needed in R10.7.
  - _Requirements: FOR-06-01 R10.7 (to be amended)_
  - _Depends on: none_
- [~] 2. `/work-reports/new`: order the works the same way as in the catalog
  - Triage: observed, the work picker lists works in another order. Expected, same order as the work catalog (category order, then natural work code). Layer: frontend, maybe backend sort. Suspect: `WorkReportSubmitPage`, the work list query (reuse the catalog sort, `NaturalCodeComparator` logic).
  - _Requirements: FOR-06-01 (report form)_
  - _Depends on: none_
- [x] 3. `/work-reports/new` should be an embedded page, not full screen
  - Triage: observed, the page opens full screen outside the project workspace. Expected, rendered inside the app shell (with the side menu and top bar), like other pages; `routes/router.tsx` has it as a root route `work-reports/new`. Layer: frontend. Open question: embed it as a tab of the project workspace (project known) or keep the root-menu page inside the shell only.
  - _Requirements: FOR-06-01 (Round 3 root-menu "Submit report")_
  - _Depends on: none_
- [ ] V6. Validate Round 6 in the browser
  - Manager creates a draft (or sees no create action, per the decision); work order matches the catalog; page shows inside the shell.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) - Round 6
- **Wave 1 (parallel):** 1, 2, 3 - independent (backend permission, list order, page layout); 2 and 3 can touch the same page, so serialize them if they edit the same file.
- **Wave 2:** V6.

## Round 6 - implementation status (2026-12-03)

User decisions: a manager may create a report; the page is embedded in the shell.

- 1: a MANAGER may create a report for a covered worker (SUBMITTED, foremen notified); migration 393 grants CREATE on WORK_REPORTS; R10.7 amended in requirements.md; `WorkReportServiceTest` updated. Not run in the browser as a manager.
- 2: the matrix is ordered like the catalog: categories by `orderNo`, works by localized name. Unit tests pass; not compared on screen.
- 3: `/work-reports/new` renders inside the app shell at any width. Browser: side menu and top bar stay, "Złóż raport" with the project picker.
- V6 stays open.

## Round 7 (2026-12-22)

Screen URL: https://dev.foremen.eu/projects/35/workReporting, /projects/36/workReporting, /projects/36/planActual

- [~] 21. Pagination on the work reports list, remembered per user (item 21)
  - Reopened: rejected in the dev review, continued in Round 8.
  - Result: confirmed in the browser: pagination bar, page size 10 kept after reload (localStorage per user and project)
  - Triage: observed, `work-reporting-panel` loads the whole list (no page controls). Expected, the shared `DataTable` pagination (page size 10 / 25 / 50) with the page, page size, filters and sort kept in `localStorage` (the table state of FOR-02-06t R9), so a reload returns to the same view. Layer: frontend (check that `GET /api/work-reports` already takes `page`/`size`/`sort`). Suspect: `project-execution/work-reporting/WorkReportingPanel.tsx` (a hand-made list; move it onto `DataTable` or add `TablePagination` + the table-state hook).
  - _Requirements: FOR-06-01 (reports list), FOR-02-06t R9_
  - _Depends on: none_
- [~] 22. "Popraw" (Fix) button next to Approve / Reject of a pending report, for ADMIN, FOREMAN and MANAGER (item 22)
  - Reopened: rejected in the dev review, continued in Round 8.
  - Result: "Popraw" button and correction dialog covered by a unit test; not browser-checked, the local data has no pending plan/actual category. The PUT /api/work-reports/{id} path is unchanged
  - Triage: observed, a pending report in the plan / actual dialog (`plan-actual-pending-item` in `PendingReportsDialog.tsx`) has only "Zatwierdź" / "Odrzuć". Expected, a third button "Popraw" for ADMIN, FOREMAN and MANAGER (permission `WORK_REPORTS` UPDATE) that opens the same correction form as the report review (volumes per line, quantity or percent), saves the corrected volumes and keeps the report pending (approval stays a separate click). Layer: both: check that `PUT /api/work-reports/{id}` accepts a manager correction of a SUBMITTED report and records who corrected (audit). Suspect: `PendingReportsDialog.tsx`, `WorkReportReview.tsx` (reuse its edit form), `WorkReportService.update`.
  - _Requirements: FOR-06-01 (review and correction)_
  - _Depends on: none_
- [x] 23. Column "% done" in the report lines table, computed in both directions (item 23)
  - Result: confirmed in the browser: "% wykonania" column (25 %, 60 %)
  - Triage: observed, the lines table of a report shows "Tryb" (mode) and the entered value only. Expected, one more column "% wykonania" next to the quantity: a line entered as percent shows the percent and the computed quantity; a line entered as quantity shows the quantity and the computed percent (quantity / planned quantity of the work item in that room). Layer: frontend (the planned quantity is on the line or the plan-actual read; add it to the report DTO if missing). Suspect: the lines table next to the "Tryb" header in `WorkReportReview.tsx` / `WorkReportForm`.
  - _Requirements: FOR-06-01 (report lines)_
  - _Depends on: none_
- [~] 24. "Payout to the worker" price in the review (calculated by the worker type), with hover info (item 24)
  - Reopened: rejected in the dev review, continued in Round 8.
  - Result: confirmed in the browser: "Do wypłaty" 328.00 with hover (worker, type, rate, seniority); API endpoint limited to ADMIN/MANAGER/FINANCIER
  - Triage: observed, `work-report-review-body` shows client unit price ("Cena jedn. klienta") only. Expected, a field "Do wypłaty" with the amount the worker earns for the line, calculated from his worker type rate (FOR-06-10 worker cost rates: piece rate / hourly / percent of the client price) and the approved quantity; hovering shows the worker type, the rate and the formula. Visible only to roles that may see worker costs (ADMIN, MANAGER, FINANCIER). The request text ends after "…o typie robotnika i": please confirm what the hover should also show (my default: worker name, worker type, rate, and the seniority supplement). Layer: both: a read-model field `workerPayout` computed server-side (never in the client view).
  - _Requirements: FOR-06-01 (review), FOR-06-10 (worker cost rates)_
  - _Depends on: none_
- [ ] V7. Validate Round 7 in the browser
  - _Depends on: 21, 22, 23, 24_

## Parallel execution plan (waves) - Round 7

- **Wave 1 (parallel):** 21, 22, 23 - different components (22 reuses the review form of 23's file: do 23 first if both are in `WorkReportReview.tsx`).
- **Wave 2:** 24 (adds a field to the same review body and the DTO).
- **Wave 3:** V7.

Note: the recorded 401s are an expired session and the gdrive 404s are the normal "no import" answer; they are not part of these items.

## Round 8 (2026-12-22)

Screen URLs: https://dev.foremen.eu/projects/35/workReporting, /projects/36/planActual, /projects/36/workReporting

- [~] 21. No pagination (item 21, round 2)
  - Result: no code change: the dev bundle has the pagination; waiting for the user to re-check after a reload.
  - Triage: the deployed dev bundle has the pagination (`WorkReportingPanel-CABvGqjl.js` contains `work-reporting-pagination`, index.html last modified 2026-12-22 13:19 UTC). The item 24 report of this batch points at `dl.grid.grid-cols-3`, a class the new build no longer has, so the page was still running the previous build (a tab opened before the deploy keeps its old JS until a reload). Expected: after a reload the list shows the page bar (10 / 25 / 50) and keeps the chosen size and page. Planned change: none, unless the check after a hard reload fails; then I reproduce on project 35 with your account. To stop stale tabs in future, the app can show a "new version, reload" banner when index.html changes (optional, ask).
  - _Requirements: FOR-06-01 (reports list), FOR-02-06t R9_
  - _Depends on: none_
- [~] 22. No "Popraw" button (item 22, round 2)
  - Result: no code change: the dev bundle has the "Popraw" button; waiting for the user to re-check after a reload.
  - Triage: same as 21: the deployed `PlanActualPanel-D57JfpBB.js` renders `plan-actual-correct-one` next to Approve, under the same `canReview` flag as Approve and Reject, so a caller who sees Approve sees Popraw in the new build. Expected after a reload: "Popraw" opens the correction dialog (volume per room, quantity or percent), save keeps the report pending. Planned change: none, unless the re-check fails.
  - _Requirements: FOR-06-01 (review and correction)_
  - _Depends on: none_
- [x] 24. Show the computed unit price payable to the worker, by his worker type: the type set on the project first, then the type in the users directory, then the base type (item 24, round 2)
  - Result: one payroll rule (WorkerCostService, payroll read model, payout suggestions, payment status): rate = the work price on the project (estimate line + effective annex deltas, frozen on the report; the catalog internal price still overrides when set, FOR-04-11), base share, plus the type uplift and seniority. Type = project membership type, else the user type, else base. Review shows "Cena jedn. dla pracownika" and "Do wypłaty"; hover names the type and its source. Checked locally on report 358 (project 2): type "Pracownik najemny bez narzędzi (z projektu)", 223.85 per unit, 1790.80 total; API typeSource=PROJECT. Tests: workercost and payroll packages green, new WorkerProfileProjectTypeTest.
  - Triage: observed (old build) only "Cena jedn. klienta". The new build adds "Do wypłaty" (total), but its worker type comes only from the user record (FOR-07-06 `WorkerProfile`), and the unit payout is only in the hover. Expected: next to "Cena jedn. klienta" a field "Cena jedn. dla pracownika" (unit pay) and "Do wypłaty" (unit pay x quantity), with the hover naming the type and where it came from (project / user / base), rate, seniority. Type resolution: `project_members.worker_type_id` of this worker on this project, else `users.worker_type_id`, else the base type. Layer: backend + frontend. Suspect: `WorkerCostService` (`workerProfilesById` and `lineForReport`), `WorkerProfile`, `WorkReportReview.tsx`. Impact: `WorkerCostService` is the single cost formula, so the same resolution also changes the project worker-cost read model, payroll and the margin matrix wherever a project type differs from the user type. My default is to apply it everywhere (one formula); say if payroll must keep the user type.
  - _Requirements: FOR-06-01 (review), FOR-06-10 (worker cost rates), FOR-07-06 R2_
  - _Depends on: none_
- [~] V8. Validate Round 8 in the browser (after a hard reload on dev; locally for 24 with a project-level type that differs from the user type)
  - Result: 24 confirmed locally; 21 and 22 wait for the user re-check.
  - _Depends on: 21, 22, 24_

## Parallel execution plan (waves) - Round 8

- **Wave 1 (parallel):** 21, 22 (re-check only), 24 (backend cost + review field).
- **Wave 2:** V8.

Note: the recorded 401s are an expired DevTools session and the gdrive 404s are the normal "no import" answer; they are not part of these items.

## Round 9 (2026-12-22)

Screen URL: https://dev.foremen.eu/projects/36/workReporting (report review dialog)

- [x] 24. Align the summary: all headings on one row, all figures on the second row, on one line (item 24, round 3)
  - Result: checked locally on report 358 at 2115x1202: all five headings end on one line (bottom 661 px), all figures on one line (top 665 px) even with two wrapped headings; at 390x844 two columns, each pair of headings and figures on one line.
  - Triage: observed, in `work-report-review-body` the summary `dl` is a grid of separate `div`s, each with its own `dt` + `dd`. The headings have different lengths ("Ilość" vs "Cena jedn. dla pracownika"), so a long heading wraps to two lines and pushes its figure lower than the figures next to it. (The reported selector `dl.grid.grid-cols-3` is the build before the 17:07 UTC deploy; the new build has five columns and the same problem.) Expected: row 1 holds every heading, row 2 every figure, with the figures on one baseline even when a heading wraps. Fix: make the item wrappers `display: contents` and lay the `dl` out as a two-row grid flowing by column (`grid-flow-col grid-rows-[auto_auto]`), headings aligned to the bottom of row 1, figures in row 2; on mobile keep two columns per row pair. Layer: frontend. Suspect: `WorkReportReview.tsx` (summary `dl`).
  - _Requirements: FOR-06-01 (review)_
  - _Depends on: none_
- [x] V9. Validate Round 9 in the browser (desktop, with and without the payout fields; mobile)
  - Result: see item 24 (desktop and mobile measured in the browser).
  - _Depends on: 24_

## Parallel execution plan (waves) - Round 9

- **Wave 1:** 24.
- **Wave 2:** V9.
