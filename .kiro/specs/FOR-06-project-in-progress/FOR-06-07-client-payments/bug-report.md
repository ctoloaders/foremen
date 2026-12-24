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
