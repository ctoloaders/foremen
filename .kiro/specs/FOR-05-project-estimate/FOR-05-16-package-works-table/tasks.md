# Implementation Plan

- [x] 1. Backend: schema and seed
- [x] 1.1 Add `package_work_volumes`, package overrides, global defaults and the package mark columns
  - Idempotent changesets registered last in `changelog.xml`; map entities. Seed the generic "package consumption" construction material type and material.
  - _Requirements: 2.3, 3.4, 4.5, 5.1_
- [x] 1.2 Extract the sheet and map rows to work items
  - Done 2026-12-23: `seed/package-works-seed.csv` (77 works, matched by normalized name on localhost, dev and prod; `13.01` skipped). See design "Seed procedure".
  - _Requirements: 3.1, 3.2, 3.5_
- [x] 1.3 Seed changeset for volumes
  - Copy the CSV to `database_files/data/`; resolve work items by normalized name and abort on 0 or several matches; insert 162 rows (47/57/58) for `budget`/`norm`/`lux`, volumes rounded to 3 decimals; `MARK_RAN` when rows exist.
  - _Requirements: 3.1-3.4_

- [x] 2. Backend: package works API and calculator
- [x] 2.1 `PackagePriceCalculator` with shared test vectors (catalog price × volume, empty cells excluded)
  - _Requirements: 2.1, 2.2, 2.3_
- [x] 2.2 `GET` and `PUT /api/assortment/package-works`, `PackageWorksService`, audit, `zlM2` update
  - _Requirements: 1.5, 2.5, 2.6, 6.2, 6.3_
- [x] 2.3 Tests for 2.1 and 2.2
  - _Requirements: 2.1-2.6_

- [x] 3. Backend: estimate
- [x] 3.1 Apply a package from `package_work_volumes`: distribute each work's volume over its room types (all rooms when none) with the FOR-05-15 water-fill; `PACKAGE` allocations at price 0, remainders as `MANUAL` lines at the catalog price
  - Extract the FOR-05-15 water-fill into a shared helper used by works and finishing materials.
  - _Requirements: 4.1, 4.2, 4.6, 4.9_
- [x] 3.2 Construction materials: no norm materials on `PACKAGE` lines, norm materials on `MANUAL` lines; `PackageConsumptionService` adds the package consumption row at the percent of the package works cost
  - _Requirements: 4.3, 4.4_
- [x] 3.3 Finishing excess as "additional" lines and the two estimate prices (package price, over-package price) in `EstimatePackagePricing`, with the estimate summary figures
  - _Requirements: 4.5, 4.7, 4.8_
- [x] 3.4 Expose `packageConsumption` on construction material and planned-material DTOs
  - _Requirements: 5.1, 5.2, 5.3_
- [x] 3.5 Estimate tests
  - Distribution 10 over needs 6/4/3, room-type filter, norm materials only on `MANUAL` lines, consumption row at 20%, finishing excess, two prices, re-apply keeps hand-added `MANUAL` lines.
  - _Requirements: 4.1-4.9_

- [x] 4. Frontend
- [x] 4.1 Staging reducer and local price computation
  - _Requirements: 1.4, 1.5, 2.4_
- [x] 4.2 `PackageWorksTab` table with a unit column, subtotals, defaults and override panel, Save/Cancel
  - _Requirements: 1.1-1.6, 2.1-2.5_
- [x] 4.4 Estimate: show the package price and the over-package price separately, with the package summary figures
  - _Requirements: 4.7, 4.8_
- [x] 4.3 i18n keys (PL, RU) and frontend tests
  - _Requirements: 6.1_

- [x] 5. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (UI scenarios via the browser engine, API checks, repeatability, regression group, MD report template).
  - _Requirements: 1-6_

- [x] 6. Checkpoint: affected backend tests and frontend tests pass; browser check on the local stack
  - _Requirements: 1-6_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2"] },
    { "id": 1, "tasks": ["1.3", "2.1", "4.1"] },
    { "id": 2, "tasks": ["2.2", "3.1"] },
    { "id": 3, "tasks": ["2.3", "3.2", "4.2"] },
    { "id": 4, "tasks": ["3.3", "3.4", "4.3"] },
    { "id": 5, "tasks": ["3.5", "4.4"] },
    { "id": 6, "tasks": ["5"] },
    { "id": 7, "tasks": ["6"] }
  ]
}
```
