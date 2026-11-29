# Bug report: FOR-11-06-delivery-ux-refinements

Screen URL: http://localhost:3000/deliveries/proformas?payment={id}

## Round 1 (2026-11-29)

Reached from http://localhost:3000/deliveries after a proforma is created. The planner navigates to `proformaPaymentPath(draft.id)`.

- [x] 1. After a proforma is issued, `/deliveries/proformas?payment={id}` is a dead end. An element covers the whole page, especially on a phone. Add a way to close it, and a way to open the project's payments page
  - Triage: observed — `?payment={id}` opens `ProformaEditorSheet` over the list. Closing the sheet calls `setEditorId(null)`, then the effect sees the query param and opens it again, so the sheet stays on top of the page. Expected — the sheet can be closed (and the query param cleared so it stays closed), and the sheet offers a link to that project's payments (`/projects/{projectId}/clientPayments`). Layer: frontend. Suspect: `pages/ProformaListPage.tsx` (the effect reopens the editor), `proforma/components/ProformaEditorSheet.tsx` (`w-full` sheet, no project-payments link).
  - _Requirements: R2, R13, R15_
  - _Depends on: none_
- [x] V1. Validate Round 1 in the browser
  - Create or open `/deliveries/proformas?payment={id}` on a phone-width viewport. Close the covering sheet and stay on the list. Open the project's payments page from the sheet.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — close the sheet for good, and link to the project payments page.
- **Wave 2:** V1 — browser validation, depends on 1.

## Round 1 — validation results

Opened `http://localhost:3000/deliveries/proformas?payment=1377` (project 2, issued). The sheet covers the viewport and shows "Zamknij" and "Płatności projektu".

- Close removes `?payment=1377` and leaves the proforma list.
- "Płatności projektu" opens `http://localhost:3000/projects/2/clientPayments`. The sheet is gone there.
