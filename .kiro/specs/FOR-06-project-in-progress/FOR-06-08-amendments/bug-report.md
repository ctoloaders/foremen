# Bug report: FOR-06-08-amendments

Screen URL: `https://dev.foremen.eu/projects/5/amendments` (`AmendmentsPanel.tsx`, `CreateAmendmentWizard.tsx`,
`AdditionalWorkForm.tsx`; backend `AmendmentService`).

## Round 1 (2026-11-28)

- [x] 1. When a new work is added, its price must be pulled from the base catalog
  - Triage: observed the extra-work form has a manual unit price (`extraUnitPrice`, default 0,
    `AdditionalWorkForm.tsx` ~54/166-182) that is sent as typed; `AmendmentService` (~416-431) copies it and
    `requireCostFields` (~448-466) rejects a missing or zero price. Expected the price of the chosen work item from
    the base catalog (`work_prices.net_price`, unique per work item, `WorkPriceDao.findByWorkItemId`), the same
    source `EstimateLineService.copySingleWorkPrice` uses. Layer: both.
  - User decision: the price stays editable, and a "surcharge / discount, %" column is added as in the estimate.
  - Fix: changeset `280-add-amendment-line-price-adjustment.xml` adds `amendment_lines.base_unit_price` and
    `price_adjustment_pct`. `AmendmentService.applyPricing` takes the base from the catalog
    (`WorkPriceDao`): a typed `extraUnitPrice` wins and the % is derived from it; otherwise the signed % is applied
    to the base; otherwise the base is used. A work without a catalog price and without a typed price is refused
    with `error.amendment.priceInvalid`. `AddLineRequest` gets `priceAdjustmentPct`; `AmendmentLineDto` gets
    `baseUnitPrice` and `priceAdjustmentPct`. The form loads the catalog price after the work is picked
    (`fetchCatalogPrice`), shows it read-only, and recalculates the unit price from the %. The line list shows
    "price: X (catalog: Y, ±Z%)". New PL/RU keys `amendments.form.{catalogPrice,noCatalogPrice,priceAdjustment,
    priceAdjustmentPlaceholder}`, `amendments.detail.linePriceAdjustment`.
  - _Requirements: FOR-06-08 additional-work line_
  - _Depends on: none_
- [x] 2. Extra works with a volume must be bound to specific rooms (one line per work / room / volume / cost)
  - Triage: the model already supports it — `AmendmentLineEntity` has `room_id`, `roomId` is mandatory, and the
    merge key `(changeType, category, workItem, room)` keeps the same work in different rooms as separate lines.
    The gap is the entry UI: the wizard adds one room + one volume per submit, so "floor screed" for rooms A, B, C
    with different volumes needs three passes; and the annex document has no per-room rows (Round 1 of
    FOR-06-09 #1). Layer: frontend (+ the document).
  - Fix: `AdditionalWorkForm` has a rows editor (room + volume per row, cost per row, total; a duplicate room is
    refused with `amendments.form.error.roomDuplicate`). One row keeps the single-line endpoint and its 409 merge
    chooser; several rows go to the new `POST /api/amendments/{id}/lines/batch?projectId=` (`AmendmentService.addLines`,
    one transaction, a failing row adds nothing). New PL/RU keys `amendments.form.{addRoom,removeRoom,rowCost,total}`.
  - Out of scope here: applying approved lines to the plan and reporting — moved to FOR-05-10c.
  - _Requirements: FOR-06-08 additional-work line, line list_
  - _Depends on: 1_
- [x] V1. Validate Round 1 in browser
  - Local stack, project 9617 (ACTIVE, SIGNED estimate), admin. Changeset 280 EXECUTED.
  - Results:
    | # | Check | Result |
    |---|---|---|
    | 1 | Pick "Rozbiórki ściany murowanej" | Catalog price 164,00 shown, unit price prefilled 164 ✅ |
    | 2 | Enter −5 % | Unit price 155.8 ✅ |
    | 3 | Pick "Drzwi ukryte – malowanie skrzydła", +20 %, Salon 10 + Sypialnia 5 | Price 330 (275 + 20 %), row costs 3300,00 / 1650,00, total 4950,00 ✅ |
    | 4 | Save | Two lines Salon / Sypialnia "cena: 330 (katalog: 275, +20%)", toast shown ✅ |
    | 5 | API batch: a typed price 100 on a 86.9 work | Line price 100, % derived 15.07 ✅ |
    | 6 | API batch with an invalid room in the 2nd row | 409, line count unchanged (3) — nothing added ✅ |
  - Tests: backend amendment / signing / merge suites 133 tests green; frontend `project-amendments`,
    `document-signing`, locale parity 163 tests green; `tsc -b` and eslint clean.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — price resolution (backend + form).
- **Wave 2:** 2 — rows editor in the same form, builds on 1.
- **Wave 3:** V1.

## Round 2 (2026-11-30)

Screen: the open-annex wizard on a project (`/projects/{id}/amendments`), shown on the client call. Source: the call, not a pasted URL.

- [x] 1. A volume change must price itself and only offer works that are already in the estimate
  - Triage: observed while adding a volume change — the unit price stays empty ("надо тоже цену подставить"), and the work list is not limited to works that are actually on the estimate. Expected: the picker lists only works that already have an estimate line; the catalog unit price fills in the same way an additional work does; the line stores that price with the quantity delta. Layer: both. Suspect: `VolumeChangeForm.tsx`, `AmendmentService` volume-change path.
  - _Requirements: 3 (VOLUME_CHANGE), the Round 1 catalog-price rule_
  - _Depends on: none_
- [x] 2. A volume change shows the planned quantity, the new quantity, and whether it grows or shrinks
  - Triage: observed the form asks only for a delta, so the author has to look the planned quantity up elsewhere. Expected: the form shows the current estimate quantity for the chosen work and room, the quantity being set, and the signed difference (increase or decrease). Layer: both. Suspect: `VolumeChangeForm.tsx`; the read model must return the current room quantity.
  - _Requirements: 3 (VOLUME_CHANGE stores a delta against the existing line)_
  - _Depends on: 1_
- [x] V2. Validate Round 2 in the browser
  - On an open annex, change the volume of a work that is on the estimate: the price is filled, a work that is not on the estimate cannot be picked, and the planned quantity, the new quantity, and the sign of the change are visible before save.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — estimate-only works and the filled price.
- **Wave 2:** 2 — planned versus new quantity, same form as 1.
- **Wave 3:** V2 — browser validation.

### Round 2 — validation results

Local project 2, `http://localhost:3000/projects/2/amendments`, change type "Zmiana ilości". The work list is the estimate (77 works, codes such as `1.01`), not the catalog. Choosing `1.01` filled the unit price `9.95` and limited rooms to those that have the work. Room "Rodziców" showed planned quantity 27; a delta of −2 showed the new quantity 25 and "Zmniejszenie". The line was not saved. `AmendmentServiceTest` passed, including the rejection when the work is not on the estimate.
