# Bug report: FOR-06-07-client-payments

Screen URL: https://dev.foremen.eu/projects/5/clientPayments

## Round 1 (2026-11-29)

- [x] 1. A payment schedule can be formed while the estimate is not approved. Warn, and offer which offer variant to use as the total
  - Triage: observed — the schedule basis is the approved offer total. With no approved offer the generator has nothing to split. Expected — the generator still opens. It warns that the estimate is not approved, lists the offer variants, and the chosen variant's total is the `basisGross` for this draft. The offer is not accepted by this step. Layer: both. Suspect: payment-schedule create, the client-payments generator dialog.
  - This widens R1, which seeds `basisGross` only from the project's `APPROVED` offer.
  - _Requirements: FOR-06-07 R1, R2, R12_
  - _Depends on: none_
- [x] 2. After an explicit confirmation of that offer, accept it and calculate the schedule on the total work amount
  - Triage: observed — choosing a variant in leaf 1 does not change the offer's status. Expected — a separate confirm makes that offer the accepted one and rebuilds the schedule on its total (the total work amount of that offer). Layer: both. Suspect: the same dialog, then the existing offer-approval transition rather than a second status field.
  - Open decision: today an offer becomes approved through the offer-approval flow (FOR-05-07), which is not a button on this tab. This leaf is a manager confirmation on the payments screen that runs that acceptance and then generates the tranches. It does not skip a client signature if the product still requires one — confirm that this button is enough.
  - _Requirements: FOR-06-07 R1, R2; offer acceptance is FOR-05-07_
  - _Depends on: 1_
- [x] V1. Validate Round 1 in the browser
  - On a project whose estimate is not approved: generating a schedule shows the warning and the offer variants. Picking one builds a draft from that total and leaves the offer unaccepted. The explicit confirm then marks that offer accepted and the schedule total matches it.
  - _Depends on: 1, 2_
  - Checked locally on project 8916: the empty schedule warns and lists the offer. Creating from that offer made a draft with basis 644.76 and left the offer as it was. Confirming a draft offer set it to APPROVED and created the same draft basis. The project stayed ACTIVE.

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — draft schedule from a chosen unaccepted offer, with the warning.
- **Wave 2:** 2 — explicit confirm accepts the offer and regenerates the schedule. Same dialog as 1.
- **Wave 3:** V1 — browser validation, depends on 1 and 2.

## Round 2 (2026-11-30)

Screen: client payments (`/projects/{id}/clientPayments`). Source: the client call.

- [ ] 1. Signing the contract creates the client payment schedule from that contract's tranches
  - Triage: feature-sized. The call rejected typing the schedule by hand. Expected: when the contract is signed, the schedule is created from the offer total and the tranche pattern of that contract. A package contract and a works-only contract use different patterns. The percentages are already enterable; the missing part is the pattern per contract type. Do not implement until those patterns are written down — the call explicitly left them for a separate meeting.
  - _Requirements: the schedule is the contract's payment plan, based on the offer total_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - Sign a contract of each type and confirm the published schedule matches that type's tranches and the offer total, without using the manual generator.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — only after the tranche patterns are provided.
- **Wave 2:** V2 — browser validation.

## Round 3 (2026-12-23)
Screen: client payments schedule form (`/projects/3/clientPayments`, generator and manual schedule). Reported from the client call. This supplies the contract patterns that Round 2 #1 was waiting for (10/40/45/5 from the contract templates).
- [x] 1. The schedule generator uses the standard contract percentages and the project duration
  - Triage: observed, `GeneratorForm` defaults to `EQUAL`, 3 tranches, `MONTHLY`, an empty start date, and `PaymentScheduleService.generate` never reads `ProjectEntity.startDate` / `endDate`. Expected, a contract strategy with the template split 10% within 3 days of signing, 40% within 5 days of work start, 45% within 3 days after works worth 50% of the contract, 5% within 3 days after acceptance and the final invoice (`160-seed-document-templates.xml`), dated from the project dates. Layer: both. Suspect: `GeneratorStrategy`, `GenerateRequest`, `PaymentScheduleService.generate` / `regenerateOpen`, `TrancheGenerator`, `GeneratorForm.tsx`.
  - Fix plan: `GeneratorStrategy.CONTRACT` and a pure `ContractScheduleTemplate` with shares `[10, 40, 45, 5]` and `dates(signedDate, startDate, endDate)`: signing + 3 days, start + 5 days, midpoint of start and end + 3 days, end + 3 days, forced non-decreasing. Signing date is the signed contract document's `signedAt`, else the request's `startDate`, else today. `generate` runs the existing `TrancheGenerator` with `PERCENT` and `CUSTOM_DATES`; paid tranches keep their amount and date. Missing project dates return 422 `error.payment.generator.projectDatesRequired` (PL and RU messages). Frontend: pass the project dates into `GeneratorForm`, offer `CONTRACT` first and preselect it when both dates exist. Existing `EQUAL`, `PERCENT`, `CUSTOM` unchanged.
  - Overlaps Round 2 #1 (schedule created at contract signing); this leaf delivers the strategy and defaults on the existing generate action only. Automatic creation at signing stays open there.
  - _Requirements: FOR-06-07 (schedule generation)_
  - _Depends on: none_
- [x] 2. The user can enter the whole schedule by hand as shares, and the system picks the number of tranches from the project start to its planned end
  - Triage: observed, only per-tranche manual entry exists (`ManualSchedulerPanel`) and the user types the tranche count. Expected, a form where the count follows from the project start and planned end and the periodicity, each tranche is a share of the total, the running total must equal 100%. Layer: both. Suspect: new `ShareScheduleForm.tsx`, new `lib/trancheCount.ts`, `GeneratorForm.tsx`, `types.ts`.
  - Fix plan: `trancheCount(start, end, periodicity)` (monthly: whole months from start to end, rounded up, minimum 1; weekly and biweekly likewise). The form prefills equal shares and dates, lets the user edit each share and date, shows a running total, previews amounts as `TrancheGenerator.percentAmounts` does, and disables submit unless the total is 100. It posts `strategy = PERCENT` with `periodicity = CUSTOM_DATES`; the server already rejects a sum other than 100 with `error.payment.generator.percentSum` and gives the remainder to the last tranche. No new endpoint. PL and RU keys.
  - _Requirements: FOR-06-07 (schedule generation, manual entry)_
  - _Depends on: 1 (same form and locale files)_
- [x] V3. Validate Round 3 in the browser
  - On a project with start and end dates: the form opens on the contract strategy and creates 4 tranches 10/40/45/5 with dates tied to signing, start, midpoint and end; a project without dates shows the error. The share form shows the count (for example 3 for a three-month project), accepts edited shares, blocks submit at 99.5 and creates the schedule at 100. Paid tranches survive regeneration; the old strategies still work.
  - _Depends on: 1, 2_
## Parallel execution plan (waves) - Round 3
- **Wave 1:** 1 - backend strategy and form defaults.
- **Wave 2:** 2 - edits the same form and locale files as 1.
- **Wave 3:** V3.
## Round 3 - validation results (2026-12-24)
- 1: PASS. Without an end date the contract strategy shows the project-dates error. With start 26.10.2026 and end 26.02.2027 the "Według umowy (10/40/45/5)" strategy is preselected and creates 4 tranches 6 994,45 / 27 977,80 / 31 475,03 / 3 497,23 PLN dated 17.10.2026, 31.10.2026, 29.12.2026, 01.03.2027. The first date comes from the request start date, because the project has no signed contract.
- 2: PASS. "Udziały ręcznie" shows 4 tranches for that period, blocks submit at 99.5% ("Procenty muszą sumować się do 100") and creates the schedule at 100%.

## Round 4 (2026-12-24)
Screen: client payments tab (`/projects/36/clientPayments`). Reported from the DevTools browser on dev.
- [x] 7. The "Transakcje" block starts collapsed, shows the number of transactions, and expands on click
  - Triage: observed, `TransactionsList` (`[data-testid="payments-transactions"]`) always renders the record-manual form and the full list under the `h3`. Expected, a collapsed header "Transakcje (N)" by default; a click expands the form and the list. Layer: frontend. Suspect: `features/client-payments/schedule/components/TransactionsList.tsx`, `payments.transactions.title` keys in `pl.json` / `ru.json`. The count comes from `useScheduleTransactions` (`transactions.length`), so the list query must run while collapsed.
  - _Requirements: FOR-06-07 R5.7, R8.4_
  - _Depends on: none_
- [x] 8. A draft proforma row gets "Delete" and "Issue proforma" buttons
  - Triage: observed, the actions cell of `ClientPaymentsTable` (9th column, `div.flex.justify-end`) shows PDF, Mark payment and Open only. A draft has no way to be deleted or issued from this table; delete and issue exist only in the Proformas tab (`ProformaRowActions`) and through `useProformaFlow`. Expected, on a row with `kind = MATERIALS` and `storedStatus = DRAFT`: a Delete button (confirm dialog) and an Issue button (issue dialog), shown by the same role rules as `canIssueProforma` and the delete rule of `DocumentActions`. Layer: frontend, plus a readable error. Suspect: `ClientPaymentsTable.tsx`, `ClientPaymentsTab.tsx` (mount `useProformaFlow` dialogs), `lib/proformasTab.ts`.
  - Recorded call: `POST /api/client-payments/24/issue` returned 409 `error.proforma.companyProfile.incomplete` ("Uzupełnij dane firmy (w tym rachunek bankowy)"). That is a missing company profile (bank account) on dev, not a defect of the endpoint. The issue action must show this message as a clear error with a link to the company settings, not as a generic toast. Check that the key is mapped in `resolvePaymentsError` / `IssueProformaDialog`.
  - _Requirements: FOR-06-07 (proforma list), FOR-11-07b R7.2, R16_
  - _Depends on: none_
- [x] 9. The payment note links to the matching bank transactions
  - Triage: observed, the drawer shows the note as plain text (`[data-testid="client-payment-note"]`, for example "ZAL2026/05/12 | ZAL2026/05/8 KRG2026/05/1 do zero") and the ledger payments table lists date, amount and title with no navigation. Expected, from the note and from each ledger payment row the user can jump to the bank ledger entry that produced it. Layer: both. The `ClientPaymentLedgerPayment` DTO has `linkId`, `bookingDate`, `amount`, `title` and no bank transaction id, so the backend must add the transaction id (and for a cash payment the cash entry id). Frontend: a link to `/company/bank-transactions` with the transaction highlighted (query parameter, same pattern as the `?payment=` deep link). Suspect: `ClientPaymentDto.PaymentSummary`, its mapper, `ClientPaymentDrawer.tsx`, `BankTransactionsPage` deep-link support. The meaning of the note text (which proforma numbers it lists) needs confirming with the user before the note itself becomes a link.
  - _Requirements: FOR-06-07 (payment drawer), FOR-07-04 (ledger)_
  - _Depends on: none_
- [x] 10. Add a "Download proforma" button on an issued proforma, for staff and for the client
  - Triage: observed, the drawer opens the PDF in a new tab through `ClientPaymentPdfButton` (inline, no file name, bottom of the drawer). The report points at the top right of the drawer (`#radix-«rbu»`, 44x27), where there is no download control. Expected, a clearly placed "Download" button on an issued proforma that saves the file with the proforma number as the name, for admin staff in the drawer and for the client on the client payments view. Layer: both. The staff endpoint `GET /api/client-payments/{id}/pdf` returns `Content-Disposition: inline`; a download needs the blob saved from the frontend (or an `attachment` variant). Check that the client projection exposes the PDF (`ClientPaymentClientDto`) and whether the client may call the endpoint under `CLIENT_PAYMENTS` READ; if not, add a client-scoped endpoint. Suspect: `ClientPaymentDrawer.tsx`, `ClientPaymentPdfButton.tsx`, `ClientPaymentCards.tsx`, `ClientPaymentController.pdf`, the client payment controller.
  - Confirm with the user whether "download" means saving the file, or the existing open-in-tab button moved to the header.
  - _Requirements: FOR-06-07 (proforma PDF), FOR-11-06 R2.3_
  - _Depends on: none_
- [~] V4. Validate Round 4 in the browser
  - On `/projects/36/clientPayments`: the Transakcje block is collapsed with a count and opens on click; a draft row has Delete and Issue; an issue with an incomplete company profile shows the readable message; the note and ledger rows open the bank ledger; an issued proforma downloads as a file for staff and for the client.
  - _Depends on: 7, 8, 9, 10_
## Parallel execution plan (waves) - Round 4
- **Wave 1:** 7, 9, 10 - different files (7: `TransactionsList`; 9 and 10: drawer plus backend DTOs and controller). 9 and 10 both edit `ClientPaymentDrawer.tsx`, so run them one after the other.
- **Wave 2:** 8 - edits `ClientPaymentsTable.tsx` and `ClientPaymentsTab.tsx`, independent of 7, 9, 10, but kept after them to avoid locale-file conflicts.
- **Wave 3:** V4.

## Round 4 - validation results (2026-12-24)

Checked in the browser on the local stack, project 2.
- 7: PASS. "Transakcje (0)" is collapsed; a click shows the record form (and the list when there are transactions).
- 8: PASS for the buttons. The draft proforma row 1395 shows "Wystaw proformę" and a delete button; delete opens the confirm dialog; the issued row 1394 shows neither. Issue succeeded locally because the local company profile is complete (draft 1395 is now issued in the local DB). The incomplete-profile message is now kept inside the issue dialog (`issue-proforma-error`); that path was not triggered locally and has no test, so it stays to check on dev.
- 9: PASS. The ledger payments table of proforma 1377 links each bank payment to `/company/bank-transactions?transactionId=956` (one link per payment, `PaymentSummary.transactionId` added). The note stays plain text, as agreed. Opening the ledger page from the link was not exercised.
- 10: PASS. The existing PDF button moved to the drawer header (`client-payment-header-pdf`). The client view already has its own PDF button (`ClientPaymentCards`), unchanged.
- V4 stays `[~]`: dev check of the incomplete-company-profile error and the client view are open.
