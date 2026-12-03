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

## Round 2 (2026-12-03)

Screen URL: https://dev.foremen.eu/projects (project edit sheet)

- [ ] 1. The bank account reaches the project through the work executor: remove it from the project root entity; take it only from the executor; in project edit show it read-only, or let the user pick an executor if none is chosen
  - Triage: feature-sized (data model change). Observed, `projects.bank_account` (`ProjectEntity.bankAccount`, set through `ProjectBankAccountService` and `ProjectController`) is edited on the project form (`ProjectFormSheet.tsx`, `iban.ts`). Expected, the project has a work executor (`work_executor_id`, FOR-05-14) and the account comes from the executor's bank accounts (`WorkExecutorBankAccountEntity`, default account). In the project edit sheet: the account is read-only; when no executor is chosen, an executor picker is shown. Work to do: a migration that copies existing project accounts into executors where possible (or reports the rows that cannot be mapped), drop the column after a release, update every reader (client payments, proformas, document print mapping, bank ledger), remove the endpoint `PUT /api/projects/{id}/bank-account` and `error.project.bankAccount.forbidden`. Open questions: which executor account when it has several (default flag), and what happens to payments already booked against the old project account.
  - Recommended: write a small spec (requirements and design) before coding; keep this entry as the pointer.
  - _Requirements: FOR-11-06 (project bank account); FOR-05-14 R1 (executor accounts)_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - Project edit shows the executor's account read-only; with no executor the picker appears; documents and payments use the executor account.
  - _Depends on: 1_

## Parallel execution plan (waves) - Round 2
- **Wave 1:** 1 (after the spec is agreed).
- **Wave 2:** V2.

## Round 2 - status (2026-12-03)

Deferred by the user: a spec comes first (project bank account taken only from the work executor). Nothing implemented. Open points for that spec: migration of existing project accounts, default executor account, historical payments, removal of the project bank-account endpoint.

Update (2026-12-03): the decisions were given and the work moved to the mini-spec `FOR-11-06b-project-bank-account-from-executor` (tasks only): the account stays in the project profile, is chosen from the executor's accounts, needs the executor first, requires an explicit choice when there are several, and only an ADMIN may change the executor or the account.
