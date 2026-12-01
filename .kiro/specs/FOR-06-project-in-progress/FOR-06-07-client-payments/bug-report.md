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
