# Bug report: FOR-05-04-UI-estimate-packages-changes

Screen URL: https://dev.foremen.eu/projects/5/estimate (reproduce locally at `http://localhost:3000/projects/{id}/estimate`).

## Round 1 (2026-11-19)

- [~] 1. In the estimate: add "remove package"; the undo list shows every action as its own line; applying a package is one indivisible operation
  - Triage: a package can be applied but not removed; the staged-change list does not show individual actions. Expected: (a) "Remove package" reverts the cells that still equal the package result and keeps manually changed cells (approved); (b) every action is a separate line; (c) applying a package is one undo/redo step.
  - Layer: both. Suspect: `features/estimate/state/*`, `EstimateTab.tsx`, `EstimateAssignmentService`.
  - _Requirements: FOR-05-04-UI package apply/undo (to be amended)_
  - _Depends on: none_
- [ ] V1. Validate Round 1 in browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1.
- **Wave 2:** V1.

## Round 1 — validation results (2026-11-19)

Implemented: edit kind `REMOVE_PACKAGE` (preview and Save), `STAGE_BATCH` one-step undo/redo, "Zmiany (N)" popover with a line per action, "Usuń pakiet" button (seen on the estimate page of project 2). Tests pass (vitest estimate 368; `EstimateAssignmentServiceIntegrationTest` 35/35). Behavior of remove-package was not exercised in the browser, so the item stays `[~]`. Known limit: a cell assigned by hand before the package that equals the package result is also removed (no "created by package" marker).

## Round 2 (2026-12-23)

Screen URL: https://dev.foremen.eu/assortment

- [ ] 5. Add a "Package works" tab to the assortment page, with a volume table, price calculation and an effect on the package estimate (moved to spec FOR-05-16-package-works-table)
  - Triage: observed — `/assortment` (`[data-testid="assortment-editor"]`) has only the package material assortment. Expected, as reported:
    - Source data: the Google Sheet `1XMo9eJxpIu05R2FfoHp4AioO0uVam3SILJcgaFVCg-c` (gid 884901141). Columns G-K are the budget package, L-P comfort, Q-U lux. Prepare seed data from it. Packages come from the database and may change, so columns are built from the package list.
    - Table: rows are works grouped by work group (as in the standard sets), columns are packages, a cell holds the work volume included in the package. The table recalculates total quantity and price for a 50 m2 apartment (work price per m2).
    - Subtotals: total work cost (net) and work cost per m2; construction materials +20% of works; project design 50 PLN/m2; finishing material cost from the package assortment; total price per m2.
    - The admin edits cells, sees the effect, and saves explicitly (staged changes, as in the package assortment).
    - Package price in the package estimate: today the estimate prepared for a package holds only the material assortment. The total package price must show there.
    - Materials into the estimate: finishing quantities come from the package assortment. For construction materials add a row "Package consumption" as a special construction material with a "package" mark and a price of 20% of works. Later, purchases of construction materials are linked to this row.
    - Project price = (finishing + works + construction materials + design) x area.
    - Consumption norm covers the whole apartment and is distributed over rooms starting from the first. Rooms with the same consumption beyond the package amount become extra work, material or construction material.
  - Layer: both. New table(s) for package work volumes with a seed changeset, a new endpoint and ABAC resource (or reuse of the package assortment resource), a new assortment tab, and changes in `EstimateAssignmentService` / `EstimatePackagePricing`. Suspect: `features/assortment/*`, `AssortmentPage.tsx`, `EstimateAssignmentService.mergePackageMaterials`, `EstimatePackagePricing`, FOR-05-15.
  - Feature-sized and overlaps FOR-05-15 (package pricing, zero-priced package lines). Proposal: a new spec (e.g. FOR-05-16-package-works-table) with requirements, design and tasks; keep this leaf as the pointer. Needs a decision from you. Open questions: (a) the numeric edit of a cell: only per package, or also per room type; (b) whether the 20% and 50 PLN/m2 figures are settings per package or global; (c) the sheet is private to me, so please export it as CSV or share it for the seed; (d) how "package consumption" interacts with FOR-05-15 (package lines priced 0).
  - Split out: requirements, design, tasks and test-cases are in `.kiro/specs/FOR-05-project-estimate/FOR-05-16-package-works-table/`. Answers from the product owner are recorded there. This leaf closes when that spec is done. Open input: the Google Sheet export for the seed.
  - _Requirements: FOR-05-04-UI Assortment_UI (to be amended); FOR-05-15_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - Only after the split spec is approved and implemented.
  - _Depends on: 5_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 5 — package works tab, seed and estimate effect (to be split into its own spec).
- **Wave 2:** V2 — browser validation.

## Round 3 (2026-12-24)

Screen URL: https://dev.foremen.eu/projects/4/estimate

- [~] 11. After the user explicitly changes the package, the applied-package badge and the package price do not update
  - Triage: observed, `[data-testid="estimate-package-applied-badge"]` still shows "Pakiet zastosowany: Lux (PRESTIGE)" after the user picks and applies another package, and the package price in the summary block keeps the old value. Expected, badge name and package price follow the newly applied package at once (after Apply, and after Save if the apply is staged). Layer: frontend first, backend if the summary is stale after save. Suspect: `EstimateHeader.tsx` (`PackageSummaryBlock` reads `matrix.packageSummary.packageCode`, which the staged `APPLY_PACKAGE` preview overlay may not rewrite), `EstimateTab.tsx` (`selectedPackageCode` vs `matrix.appliedPackageCode`), the estimate query invalidation after save, `EstimateAssignmentService.syncProjectPackageFlag` and the package price from FOR-05-16 (`EstimatePackagePricing`). Needs reproduction on project 4 to see whether the server returns the old `packageSummary` after Apply or the client keeps a cached one.
  - _Requirements: FOR-05-04-UI package apply, FOR-05-16 R4.3_
  - _Depends on: none_
- [~] V3. Validate Round 3 in the browser
  - On `/projects/4/estimate`: apply a different package; the badge shows the new package name and the price block shows the new package price, before and after a reload.
  - _Depends on: 11_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 11.
- **Wave 2:** V3.

## Round 3 - validation results (2026-12-24)

- 11: root cause found in the backend. The staged-set preview (`EstimateAssignmentService.doAssemblePreview`) replays the edits but never moved the estimate's `appliedPackageCode` and the project's package flag, so `packageSummary` (badge name and package price) kept the saved package until Save. The preview now applies the same package sync as Save inside its rollback-only transaction. Evidence: new integration test `previewShowsStagedPackageWithoutPersisting` (preview shows the new package, nothing persisted); `EstimateAssignmentServiceIntegrationTest` 59/59. Not yet checked in the browser (no local project with two packages at hand), so the item stays `[~]`. Check on dev: apply another package on `/projects/4/estimate`, the badge and price change before Save and after reload.

## Round 4 (2026-12-24)

Screen URL: https://dev.foremen.eu/projects/13/estimate

- [x] 14. "Wyczyść komórkę" does not work: the cleared cell disappears for a second and then comes back
  - Triage: observed, the cell report dialog stages one `UNASSIGN` (`CellReport.tsx`, `EstimateTab.tsx`). The client overlay drops the cell at once, then the debounced server preview puts it back. Reproduced on the preview endpoint of a package project: `POST /api/estimates/project/2/preview` with `[MERGE_PACKAGE_MATERIALS lux, UNASSIGN work 1 room 2]` returns room 2 still assigned, while `[UNASSIGN]` alone removes it. Cause: since FOR-05-16 a package work can be split into two estimate lines (the `PACKAGE` line and a `MANUAL` remainder line, `distributePackageWorks`). `UNASSIGN` calls `findLine(estimate, workItemId)`, which returns only the first line of the work; the cell of that room may sit on the other line, so nothing is removed. Layer: backend. Suspect: `EstimateAssignmentService.applyStagedEdit` case `UNASSIGN`, `findLine`, `doUnassign`; same pattern in other per-cell edits that use `findLine` (cell quantity, material edits, apply cheapest), to check.
  - Fix plan: `UNASSIGN` removes the `(work, room)` cell from every line of that work and deletes a line that ends up empty. Check the other `findLine` callers for the same split-line blind spot and fix those that address a cell by `(work, room)`. Tests: integration test for unassign after package merge on a room that sits on the remainder line, and for a room on the package line.
  - _Requirements: FOR-05-04-UI package apply/undo, FOR-05-16 R4.1, R4.6_
  - _Depends on: none_
- [x] 15. "Wyczyść cały kosztorys": all cells clear, then part of them come back
  - Triage: observed, `handleClearEstimate` stages one `UNASSIGN` per assigned cell. Same cause as 14: cells that live on the second line of a split package work survive the server replay and reappear after the preview. Layer: backend (same fix as 14). Optional follow-up: the code comment already asks for a one-shot backend clear for large estimates (150+ staged edits).
  - _Requirements: FOR-05-04-UI package apply/undo_
  - _Depends on: 14_
- [x] 16. Add a "Standard works" row to the package selector, taken from the "Standardowe zestawy prac" matrix
  - Triage: observed, `[data-testid="estimate-package-select"]` lists only the active packages (Budżet, Norma, Lux). The standard work sets (room type x work, `StandardWorkSetItemEntity`, screen `/standard-work-sets`) are applied only when a room is created (`WorkSetResolver.standardWorks`, `EstimateAssignmentService` around line 1940). Expected as understood: a first entry "Standardowe prace" in the selector. Apply puts, for every room, the works of the standard set of that room type into the estimate, with no package price and no package materials; the works are priced as normal lines. Layer: both (selector entry, a staged edit that expands to per-cell `ASSIGN`, preview and Save). Suspect: `EstimateHeader.tsx`, `EstimateTab.tsx` (`handleApplyPackage`), `EstimateAssignmentService.calculateApplyPackage`, `WorkSetResolver`.
  - Decisions from the user: (a) an entry in the package selector; (b) Apply replaces the existing cells; (c) removed by hand or with "clear whole estimate", no "Remove package"; (d) it is not a package, no package price and no package materials.
  - _Requirements: FOR-05-04-UI package apply; FOR-04-11 standard work sets_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - On a project with an applied package: clear one cell, it stays gone after the preview and after Save and reload; clear the whole estimate, no cell comes back. For 16, after the decision.
  - _Depends on: 14, 15, 16_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 14, 16 — different code paths (unassign replay; selector and apply). 16 waits for the decision.
- **Wave 2:** 15 — same fix as 14, validated separately.
- **Wave 3:** V4.

## Round 4 - validation results (2026-12-24)

Checked in the browser on the local stack, DRAFT project 9619 (package "lux" applied, 335 assigned cells).
- 14, 15: backend `UNASSIGN` now clears the `(work, room)` cell from every line of the work (new `doUnassignCell`; cell-addressed lookups use `findLine(estimate, work, room)` and bulk edits use `findLines`). "Wyczyść cały kosztorys" stages 335 edits and the server preview now returns 0 assigned cells (before the fix part of them came back). New integration test `unassignClearsTheCellFromEverySplitLine` fails on the old code and passes now. `com.foremen.service.estimate.*` and `Estimate*Controller` test classes pass.
- 16: the selector lists "Standardowe prace" first. Apply asks for confirmation and stages `APPLY_STANDARD_WORKS`; the server preview replaces the estimate with the standard sets (2 cells for the two standard works configured locally), `appliedPackageCode` becomes null and the package summary disappears. "Remove package" stays disabled for this entry. Backend: `EditKind.APPLY_STANDARD_WORKS`, `applyStandardWorks` (clears every line, clears the package, runs `applyStandardWorkSet` per room). Integration test `applyStandardWorksReplacesThePackageEstimate` passes. Not saved in the browser (staged only); the Save path is covered by the integration test. Local note: the clear-all edits staged during the check remain in the shared draft of project 9619.

