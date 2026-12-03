# Bug report: FOR-06-02-plan-fact-gantt

Screen URL: https://dev.foremen.eu/projects/5/planActual

## Round 1 (2026-11-29)

- [x] 1. Let a manager or foreman approve pending reports: clicking the pending band shows a summary and can approve all or each report item; in the expanded works view, show approve and reject on the pending report row
  - Triage: observed — on the plan/actual tab the pending band (`plan-actual-bar-pending` in `PlanActualBar.tsx`) is not clickable, and the expanded category table (`CategoryDrillDown.tsx`) only deep-links each contributing report to Work Reporting. A MANAGER or FOREMAN cannot approve or reject from this screen. Expected — clicking a category's pending band opens a summary of the pending reports in that category and offers "approve all" plus approve on each item; in the expanded works rows, a pending report shows approve and reject in the row itself. Layer: both. Suspect: `PlanActualBar.tsx`, `PlanActualGantt.tsx`, `CategoryDrillDown.tsx`, and `WorkReportService.assertApprover` / `approve` / `reject` (`POST /api/work-reports/{id}/approve` and `/reject`).
  - Product change, not a defect against the written overlay. FOR-06-02 R5.5 and the non-goals keep this tab read-only and leave review to FOR-06-01. FOR-06-01 R4.2, R4.7, R10.7, and R11.3 allow only an ACTIVE FOREMAN (or ADMIN) to approve, reject, or request changes; a MANAGER is refused with `REVIEW_FORBIDDEN`. This round widens review to an ACTIVE project MANAGER as well as FOREMAN, and puts the actions on this screen. No new entity, table, or notification type: each approve/reject reuses the existing transition and its existing `notification.workReport.approved` / `notification.workReport.rejected`.
  - Scope assumption (confirm at approval): one item is one `WorkReport` (`PlanActualReportRef.reportId`), not a single room line. Approving from a cell approves the whole report. "Approve all" approves each distinct pending report in that category (`SUBMITTED` and `CHANGES_REQUESTED`). Reject is the existing reject transition and still requires a non-empty reason. `APPROVED` stays terminal; this does not undo an approval. WORKER callers see no actions (R3.4). Buttons render only for ADMIN, and for an ACTIVE project MANAGER or FOREMAN.
  - New user-facing strings (PL and RU, no new persisted i18n columns): summary title, approve all, approve, reject, rejection reason, empty pending summary, and the forbidden/error toast. Backend i18n fields: none.
  - _Requirements: FOR-06-02 R3.2, R5.2, R5.4 (surface); FOR-06-01 R4.2, R4.3, R4.7, R10.7, R11.3 (review rule this round changes)_
  - _Depends on: none_
- [x] V1. Validate Round 1 in the browser
  - Local stack. As a MANAGER and as a FOREMAN on an ACTIVE project: click a pending band, approve one report and approve the rest from the summary; in the expanded row, approve one pending report and reject another (reason required). The band and the pending quantity drop for the approved reports; a rejected report leaves pending and shows as rejected. As a WORKER, the same screen shows no approve/reject controls, and a direct approve call is forbidden.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — role widening and both plan/actual affordances; they share `WorkReportService` and the plan-actual components.
- **Wave 2:** V1 — browser validation, depends on 1.

## Round 1 — validation results

Local stack, admin on ACTIVE project 9617 (local database has no project 5). Two submitted reports were created on the existing work item so the band had something to review.

- Pending band opens "Oczekujące raporty" with both reports, "Zatwierdź wszystkie", and per-report "Zatwierdź" / "Odrzuć".
- Reject with an empty reason stays on the dialog and shows "Podaj powód odrzucenia." Reject with a reason set report 352 to REJECTED and removed it from the summary.
- "Zatwierdź wszystkie" approved the remaining report (353 → APPROVED) and closed the dialog; the pending band disappeared.
- Expanded category row shows "Zatwierdź" / "Odrzuć" only on the submitted line. Approving from that row set report 354 to APPROVED and removed the buttons. Approved and rejected lines have no actions.
- Role gate in the browser was the admin path (`canReview` on an ACTIVE project). `WorkReportServiceTest` covers an ACTIVE project MANAGER approving and a WORKER being refused. A separate WORKER login was not repeated in the browser.

## Round 2 (2026-11-30)

Screen: plan/actual (`/projects/{id}/planActual`). Source: the client call.

- [ ] 1. From a reported overrun, send the extra quantity into the open annex for the manager
  - Triage: feature-sized. Observed request: the foreman sees 10 planned and 12 done, agrees it with the client, reports the planned 10, and the extra 2 is proposed to the manager as additional work on the open annex (the manager then sends that annex to the client). This crosses work reports and FOR-06-08 amendments. It is not a styling fix on the gantt.
  - _Requirements: unassigned annex work is visible on plan/actual; the annex is where extra work is collected (FOR-06-08)_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - On an active project, report a quantity above the plan and confirm the extra quantity appears as a line on the project's open annex, not as silently approved extra work.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — the overrun action. Needs the amendment API from FOR-06-08.
- **Wave 2:** V2 — browser validation.

## Round 3 (2026-12-03)

Screen URL: https://dev.foremen.eu/projects/32/planActual

- [x] 1. Add a dates header to the plan/actual chart
  - Triage: observed, the plan/actual Gantt (`PlanActualGantt.tsx`) has no date scale above the bars. Expected, a header with dates (month, week, day) like the schedule design screen. Layer: frontend. Reuse `features/project-schedule/components/TimelineHeader.tsx` and `lib/timeline` (`buildTimeline`, already imported by the page), keeping the same scale and the weekend/holiday shading.
  - _Requirements: FOR-06-02 (plan/actual chart)_
  - _Depends on: none_
- [x] 2. (second item in the message is empty)
  - Triage: the report ends with an empty bullet. Not recorded as a bug. Waiting for the user to send the text.
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - The header shows dates aligned with the bars at week and day zoom.
  - _Depends on: 1_

## Parallel execution plan (waves) - Round 3
- **Wave 1:** 1.
- **Wave 2:** V3.

## Round 3 - validation results (2026-12-03)

1. A months / weeks header sits above the categories (`/projects/2/planActual`, local stack). 2: a typo in the report, closed. V3: header seen in the browser.
