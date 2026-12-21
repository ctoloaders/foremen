# Implementation Plan

Depends on FOR-05-15 tasks 1.1 (origin columns) and 2.3 (`maxQty` package rows).

- [x] 1. Backend: schema
- [x] 1.1 Create `package_material_fundings` (changeset, next free number)
  - Columns per the design, partial unique index on active `position_id`, FKs, audit columns;
    idempotent; registered last. Entity `PackageMaterialFundingEntity` + DAO
    (`sumActiveAmount(projectId)`, `findActiveByPositionId`).
  - _Requirements: 3.4, 3.7, 3.8_
- [x] 1.2 Seed `notification.position.packageFunded` in `message_templates` (separate changeset)
  - _Requirements: 7.2, 8.1_
- [x] 1.3 Add the dataset coverage exclusion for the funding table
  - _Requirements: 3.4_

- [x] 2. Backend: split sync
- [x] 2.1 Fold package and non-package rows separately and key them `M:<id>:PKG` / `M:<id>`
  - `MaterialsListAssembler`, `MaterialRowDto.sourceKey()`, `EstimateSyncService.create()` sets
    `PACKAGE` for `:PKG` rows of a package project.
  - _Requirements: 1.1-1.4_
- [x] 2.2 Split sync integration test (20 + 10 m², re-sync idempotent, non-package unchanged)
  - _Requirements: 1.1-1.4_

- [ ] 3. Backend: transitions and funding
- [x] 3.1 Replace the manual `PACKAGE` edge with the system edge and the `FUND_FROM_WORKS` action
  - `PositionTransitionPolicy`, `PlannerQueryService.allowedActions`, `PlannerRowDto.Action`.
  - _Requirements: 2.1, 2.2, 3.1, 4.1_
- [x] 3.2 Budget service
  - `clientPaymentDao.sumPaidGross(projectId, WORKS)`, `PlanActualService.confirmedValueNet`,
    VAT to gross, cap, funded, remaining; `GET .../package-funding/budget`.
  - _Requirements: 3.5_
- [x] 3.3 Funding service and endpoint
  - Eligibility, project lock, amount, cap check, insert, system transition, event;
    `POST /api/purchase-positions/{id}/fund-from-works`; proforma rejects `PACKAGE`.
  - _Requirements: 3.1-3.4, 3.8, 3.9_
- [x] 3.4 Funding listeners: actual price update and reversal on cancel
  - _Requirements: 3.6, 3.7_
- [x] 3.5 Notification emitter
  - _Requirements: 7.1, 7.2_
- [~] 3.6 Tests for budget, funding, cap, concurrency, reversal, notification
  - Remaining: a two-thread race test (the integration tests roll back, so the race is checked by TC-05 on the Docker stack).
  - _Requirements: 3.1-3.9, 7.1_

- [x] 4. Backend: buyer and client views
- [x] 4.1 `pkg` and catalog price on planner rows and board cards; visibility for `STAFF_FULL` only
  - `PlannerRowDto`, `BoardService.Card`, `PositionPriceVisibility`.
  - _Requirements: 5.1-5.3, 6.1, 6.2_
- [x] 4.2 View tests (staff sees catalog price, site and client do not; client sees no package money)
  - _Requirements: 5.3, 6.1, 6.2_

- [x] 5. Frontend
- [x] 5.1 "Package" badge and catalog price rows in the board, planner and material card
  - `CardHeader.tsx`, `ChainCell.tsx`, `PriceTable.tsx`; i18n PL/RU.
  - _Requirements: 5.1, 5.2, 8.1_
- [x] 5.2 "Fund from paid works" action and `PackageFundingDialog`; package positions hidden in the
  proforma dialog
  - `createFromRules.ts`, `CardActions.tsx`, `ProformaCreateDialog.tsx`; i18n PL/RU.
  - _Requirements: 3.1, 3.3, 3.5, 3.9, 8.1_
- [x] 5.3 Frontend tests (Vitest) and `tsc -b`
  - _Requirements: 3.5, 5.1, 5.2_

- [x] 6. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report template). UI spec: browser-engine scenarios plus API checks. Result artifacts are MD reports with tables.
  - _Requirements: 1-8_

- [~] 7. Checkpoint: run the affected test classes, build the local stack, run test-cases.md
  - Run 2026-12-21 (report `docs/e2e-reports/2026-12-21-package-specs/report.md`): 7/10 pass; remains TC-05/TC-06 (no UI path), TC-07 step 2 blocked by local GCS upload (N10).

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "2.1", "3.1"] },
    { "id": 2, "tasks": ["1.3", "2.2", "3.2"] },
    { "id": 3, "tasks": ["3.3"] },
    { "id": 4, "tasks": ["3.4", "4.1"] },
    { "id": 5, "tasks": ["3.5", "4.2", "5.1"] },
    { "id": 6, "tasks": ["3.6", "5.2"] },
    { "id": 7, "tasks": ["5.3", "6"] },
    { "id": 8, "tasks": ["7"] }
  ]
}
```
