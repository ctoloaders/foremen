# Implementation Plan

- [x] 1. Backend: schema
- [x] 1.1 Add proforma type, draft settings (mode, markup >= 0, VAT), purchase-line proforma mark, draft sources, day overrides, row-to-source links and nullable position
  - One changeset per concern, idempotent, registered last in `changelog.xml`. Map `ProformaType`, `kind`, the new columns and the child entities.
  - _Requirements: 3.2, 3.4, 3.7, 3.8, 5.2_

- [x] 2. Backend: logic
- [x] 2.1 `PurchaseLineSelectability` and the extended `PurchaseLineDto` (proforma id, number, status, purchase day)
  - Pure function plus DTO fields and mapper. Package mark read from the construction material of FOR-05-16.
  - _Requirements: 1.2, 1.3, 1.7, 3.9_
- [x] 2.2 Default VAT resolver
  - Project VAT or 8%.
  - _Requirements: 2.4_
- [x] 2.3 `ProformaPurchaseRowsBuilder`: rows by mode with markup and overrides, totals from gross
  - Pure; shared test vectors with the frontend helper.
  - _Requirements: 2.2, 2.3, 2.5, 2.8, 3.4, 3.7, 3.13_
- [x] 2.4 `ProformaFromPurchasesService`: create a new draft or add to an existing Materials_Draft; day reset with `resetDays`; `materials-drafts` list endpoint
  - Lock, project/stage/selectability/target checks, markup validation, no delivery charge, audit, errors.
  - _Requirements: 3.1, 3.2, 3.3, 3.8, 3.9, 3.10, 4.1, 4.2, 4.3_
- [x] 2.5 Draft editor endpoint (`PUT …/purchases-draft`): mode, VAT, markup, prices, remove lines
  - Removed lines lose the mark; markup change keeps overrides.
  - _Requirements: 2.10, 3.5, 4.3_
- [x] 2.6 Type purity, issue freeze, mark clearing on cancel and delete, PDF lines for `PURCHASE` / `PURCHASE_DAY`
  - FOR-11-03 positions service rejects `CONSTRUCTION_MATERIALS`; the positions dialog lists only `POSITIONS` drafts.
  - _Requirements: 3.6, 3.9, 3.11, 3.12_
- [x] 2.7 Backend tests
  - Selectability and rows-builder unit tests; integration tests for new draft in both modes, add to draft, day reset, editor PUT, negative markup, wrong target type, double invoicing, issue freeze, cancel and delete.
  - _Requirements: 2.8, 3.1-3.13_

- [x] 3. Frontend
- [x] 3.1 Selection column, selection bar, marks (issued, in draft, package) on the purchases list
  - _Requirements: 1.1-1.7_
- [x] 3.2 Create-proforma dialog: target picker, mode, Markup, VAT, rows, totals, "Save draft" / "Create and issue", reset toast
  - _Requirements: 2.1-2.9, 3.1-3.3, 3.6_
- [x] 3.3 Draft editor from the payments tab and the type column / detail view for the new line kinds
  - _Requirements: 2.10, 3.5, 3.11_
- [x] 3.4 i18n keys (PL, RU) and frontend tests
  - _Requirements: 5.1, 5.4_

- [x] 4. Author test-cases.md
  - Update `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (UI scenarios via the browser engine, API checks, repeatability, regression group, MD report template).
  - _Requirements: 1-6_

- [x] 5. Checkpoint: affected backend tests and frontend tests pass; browser check on the local stack
  - _Requirements: 1-6_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["2.1", "2.2", "2.3"] },
    { "id": 2, "tasks": ["2.4", "3.1"] },
    { "id": 3, "tasks": ["2.5", "3.2"] },
    { "id": 4, "tasks": ["2.6", "3.3"] },
    { "id": 5, "tasks": ["2.7", "3.4"] },
    { "id": 6, "tasks": ["4"] },
    { "id": 7, "tasks": ["5"] }
  ]
}
```
