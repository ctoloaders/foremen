# Bug report: FOR-11-03-payments-proformas-external-orders

Screen URL: http://localhost:3000/deliveries/proformas, /projects/<id>/proformas

## Round 1 (2026-11-16)

Source: e2e run of `foremen-qa-auto/e2e/tests/for11/03-payments-proformas` (90 passed, 3 skipped as bugs,
3 environment skips: PDF storage token expired). Evidence: `tests/for11/03-payments-proformas/FINDINGS.md`.

Decision for BUG-2: R22.2 (menu/tab visibility) wins over the permission-driven menu; the FINANCIER keeps
the R1.2 READ grant on `CLIENT_PROFORMAS` (data access), but the staff proformas list is hidden by role.

- [x] 1. A CLIENT can open the staff list `/deliveries/proformas` and sees an error instead of the 403 page
  - Triage: observed: page "Wystąpił błąd" (the API correctly answers 403); expected: redirect to `/403`, like `/deliveries/external-orders`. Layer: frontend. Suspect: `foremen-frontend/src/config/route-permissions.ts` (route gated only by `CLIENT_PROFORMAS` READ, which CLIENT holds for its own endpoints).
  - _Requirements: R22.2, R22.4_
  - _Depends on: none_
- [x] 2. The FINANCIER sees "Proformy" in the menu and can open `/deliveries/proformas`
  - Triage: observed: menu lists "Proformy"; expected: FINANCIER sees only the external-orders entry. Layer: frontend. Suspect: `config/navigation.ts`, `route-permissions.ts`.
  - _Requirements: R22.2_
  - _Depends on: 1_ (same file)
- [x] 3. The manager's "Proforma opłacona" notification does not show the proforma
  - Triage: observed: the deep link opens the project proformas tab without selecting/highlighting the proforma; expected: the proforma is shown/highlighted. Layer: frontend. Suspect: `features/client-proformas/components/ClientProformasPanel.tsx` (staff branch ignores `?proforma`).
  - _Requirements: R22.3_
  - _Depends on: none_
- [x] V1. Validate Round 1
  - Rebuild, remove `.skip` from the BUG tests, run `npx e2e run tests/for11/03-payments-proformas`.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1, 3 — different files.
- **Wave 2:** 2 — depends on 1 (`route-permissions.ts`).
- **Wave 3:** V1

## Round 1 — fixes and validation results (2026-11-16)

| Bug | Fix | Files |
|-----|-----|-------|
| 1 | Route rules support excluded roles; `/deliveries/proformas[/:id]` exclude CLIENT and FINANCIER, so they get `/403`. | `config/route-permissions.ts` (`isRouteGranted`), `app/guards/PermissionGuard.tsx`, `features/client-proformas/lib/staffRoles.ts` |
| 2 | The "Proformy" section tab is hidden for CLIENT and FINANCIER (FINANCIER keeps the R1.2 grant). | `app/pages/DeliveriesSectionNav.tsx` |
| 3 | The staff branch of the project proformas panel reads `?proforma` and shows that proforma's card. | `features/client-proformas/components/ClientProformasPanel.tsx` |

Tests: vitest `route-granted.for11.test.ts`, `deliveries-routes.for1103.test`.
Validation: former BUG tests of `tests/for11/03-payments-proformas` unskipped and pass; TC-B6-01 now checks the
proforma screens as MANAGER and the order screens as FINANCIER (R22.2). Full `tests/for10 tests/for11` run green.
Open (not a bug of this round): dashboard links to `/deliveries/proformas` are not role-filtered by `link-resolver.ts`.

## Round 2 (2026-12-10)

Screen URL: `http://localhost:3000/deliveries/proformas?project=32` ("Wystaw proformę" dialog).

- [ ] 1. "Wystaw proformę" shows "Uzupełnij dane firmy (w tym rachunek bankowy)" although an executor and a bank account are selected
  - Triage: observed `POST /api/client-payments/2/issue` -> 409 `error.proforma.companyProfile.incomplete`; expected issue
    succeeds when the dialog's chosen executor and bank account are complete. Layer: backend (+ dialog payload). Suspect:
    `ProformaPdfService` (COMPANY_INCOMPLETE check reads the company profile / project bank account, not the executor and
    account chosen in `IssueProformaDialog`), see FOR-11-06b (project bank account from executor); the request body only
    carries `{language}` so the selection may never reach the server.
  - _Requirements: FOR-11-03 R4_
  - _Depends on: none_
- [ ] V1. Validate Round 2 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1.
- **Wave 2:** V1.

## Round 2 — fixes (2026-12-10)

- #1: `ProformaPdfService.buildModel` required the company profile's name / address / NIP even when the project has a
  work executor with its bank account (FOR-11-06b). The seller block now comes from the project's work executor
  (legal name, address, NIP), the company profile fills only what the executor lacks; the payee account is the
  project's account as before. `ProformaPdfTest`, `ProformaBankAccountTest` green. Not browser-checked yet.

## Round 3 (2026-12-15)

Screen URL: https://dev.foremen.eu/projects/32/positionApprovals?payment=8 (item 7) and https://dev.foremen.eu/deliveries/board (item 8).

- [x] 1. "Do proformy" offers to add to an existing proforma draft or create a new one (item 7)
  - Triage: observed, the row action `row-action-42` ("Do proformy", `RowActionButton` kind `addToProforma`) goes straight to one flow. Expected, a choice dialog: add to an existing draft proforma of the project (list of drafts) or create a new one; with no draft, only "create new". Layer: both if the backend lacks "add positions to a draft proforma" (check `ClientPaymentController`), otherwise frontend. Suspect: `delivery-chain/components/RowActionButton.tsx`, `CardActions.tsx`, `PurchasesTab.tsx` (`dialog type 'proforma'`). PL + RU keys.
  - _Requirements: FOR-11-03 R4_
  - _Depends on: none_
- [~] 2. "Pay supply" shows the remaining unpaid amount, and several payment documents can be selected (item 8)
  - Triage: observed, `pay-supply-summary` shows `payableGross` (13 898,29) although two bank lines are already linked; the line picker (`pay-supply-lines`) is a single-choice radio list. Expected, the amount is the payable gross minus already linked payments; the lines are checkboxes, several can be linked in one action, with a running total and a warning when it exceeds the remainder. Layer: both: the order needs an "already paid" figure and a multi-link endpoint (or repeated link calls). Suspect: `external-orders/components/dialogs/PaySupplyDialog.tsx`, the external order DTO, the bank-ledger link service (FOR-07-04). The two recorded API calls (`POST /api/client-payments/7/issue` -> 401, `POST /api/bank/transactions/cash` -> 400 `accountRequired`) belong to other screens and are not part of this item; see the note below.
  - _Requirements: FOR-11-03 (external orders payment)_
  - _Depends on: none_
- [ ] V2. Validate Round 3 in the browser
  - _Depends on: 1, 2_

## Parallel execution plan (waves) - Round 3

- **Wave 1 (parallel):** 1, 2 - different files.
- **Wave 2:** V2.

Note: the recorded `401` on `client-payments/7/issue` (expired token) and the `400` on cash income without an account (the form sent `accountId: null`) look like session expiry and a missing "choose cash register" validation in the cash dialog. They were not reported as bugs; tell me if you want them added.

## Round 3 - fixes (2026-12-15)

- #1: `ProformaCreateDialog` lists the project's DRAFT proformas; choosing one sends `PUT /api/client-payments/{id}` with the draft's current positions plus the new ones. New proforma stays the default. Vitest covers both paths. Not browser-checked: the local project has no draft proforma.
- #2: `PaySupplyDialog` shows the remaining amount (payable gross minus `ledgerPaidGross`) and, when something is paid, "paid / total"; the bank lines are checkboxes, linked one after another; selected total is shown. Vitest green. Not browser-checked (no supply awaiting payment locally).
- V2 stays open.

Browser follow-up for #1 (local, project 1096): the "Do proformy" dialog offered "Dodaj do wersji roboczej #1387". It exposed a defect in my first version: the by-id payment read had no position ids, so adding to a draft replaced its lines. The staff proforma block now carries `positionIds` (`ClientPaymentDto.ProformaBlock`; the client view is unchanged) and the dialog sends the draft's positions plus the new ones. After the fix the draft held [900001, 900002] and no second proforma was created.
#2 and V2 stay open: no supply awaiting payment or unlinked outgoing bank line exists locally.
