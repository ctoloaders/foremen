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

## Round 3 (2026-12-06)

Screen URL: `/projects/2/clientPayments` (client payments tab, works schedule toolbar).

- [x] 1. The tranche generator is always open on a DRAFT schedule that already has tranches, and it cannot be closed; collapse it by default and leave a button
  - Triage: observed `ScheduleToolbar` renders `GeneratorForm` unconditionally while the schedule is `DRAFT` (project 2: schedule 222, 5 tranches). Expected: a "Generate tranches" button; the form opens on click, has a "Collapse" button, and collapses after a successful generation. Layer: frontend. Suspect: `ScheduleToolbar.tsx`, `GeneratorForm.tsx`, locales.
  - _Requirements: FOR-11-06 R2.4; FOR-06-07 R2_
  - _Depends on: none_
- [x] 2. When the tranches already cover the full estimate amount, warn before generating
  - Triage: the generator replaces every existing (unpaid) tranche (FOR-06-07 R2.6) without telling the user. Expected: whe  - Triage: the generator replaces every existing (unpaid) tranche (FOR-06-07 R2.6) without telling nt   - Triage: the generahes  - Triage: the generator replaces every existing (unpaid) tranche (FOR-06-07 R2.6) wi Su  - Triage: the generator replaces every existing (unpaid) tranche (FOR-06-07 R2.6) without telling the user. Expected: whe  - Triage: the generator replac_

## Parallel execution plan (waves) - Round 3
- **Wave 1:** 1.
- **Wave 2:** 2 (same form).
- **Wave 3:** V3.

### Round 3 - user decisions (2026-12-06)
- Confirmation is asked whenever generating would replace existing tranches (full or partial coverage).
- The generator splits the estimate amount minus what was paid on the old schedule; material proformas are not
  counted (they are separate client payments, not part of the works schedule).

### Round 3 - fixes
- `ScheduleToolbar`: on a DRAFT schedule the generator is collapsed behind "Wygeneruj transze"; the form has
  "Zwiń" and collapses after a successful generation.
- `GeneratorForm`: amber warning when tranches exist (full coverage: "Płatności na pełną kwotę kosztorysu są już
  utworzone: N tr., X. Generowanie je zastąpi."; partial: "zastąpi istniejące transze: N"); the paid part is
  mentioned; "Do podziału" line shows the basis (estimate − paid); submit opens a confirmation dialog; the CUSTOM
  sum target is the basis. Locales PL + RU.
- Backend `PaymentScheduleService.generate`: tranches with a payment are kept (a partly paid one is cut to its paid
  part), only `basisGross − Σ paidGross` is generated, kept tranches come first (seq 1..k), new ones follow; nothing
  left to split → 422 `error.payment.schedule.nothingToGenerate` (PL + RU).

### Round 3 - validation results (2026-12-06, local stack rebuilt)
- ADMIN, `/projects/2/clientPayments` (DRAFT schedule 222, 5 tranches = 69 944,51, nothing paid): the form is
  collapsed, only "Wygeneruj transze" shows; opened: full-coverage warning and "Do podziału: 69,944.51 PLN";
  submit → dialog "Zastąpić transze? … Nowe transze podzielą 69,944.51 PLN." with Anuluj / Zastąp; Anuluj closes the
  dialog and keeps the form; "Zwiń" collapses it. Generation itself was not run on project 2 (it would replace the
  real draft tranches).
- Tests: `PaymentScheduleServiceTest` (13, incl. kept paid / partly paid tranches and the 422), client-payments
  vitest 99 green (incl. the `ScheduleToolbar` tests that failed before for a missing QueryClient), `tsc` clean.
- Note: MANAGER `qa+for1107b-mgr` has no PAYMENTS UPDATE grant, so the authoring controls are hidden for that user.
