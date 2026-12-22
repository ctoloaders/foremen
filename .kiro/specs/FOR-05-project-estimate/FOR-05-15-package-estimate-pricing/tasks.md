# Implementation Plan

- [x] 1. Backend: schema
- [x] 1.1 Add line origin, client approval mark and position origin (one changeset, next free number)
  - `estimate_lines.origin`, `estimate_line_room_materials.origin` and `client_approved`,
    `purchase_positions.origin`; idempotent (`columnExists` / `MARK_RAN`); back-fill `PACKAGE` per the
    design; register last in `changelog.xml`. Map the columns on the entities (`LineOrigin`,
    `PositionOrigin` enums).
  - _Requirements: 1.5, 4.7, 6.5_
- [x] 1.2 Seed the two notification templates (separate changeset)
  - `notification.position.clientAdded`, `notification.position.clientReplaced` in
    `message_templates` with RU/PL texts and allowed params; idempotent.
  - _Requirements: 7.3, 8.1_

- [x] 2. Backend: package pricing
- [x] 2.1 Set the line origin on every create path in `EstimateAssignmentService`
  - `PACKAGE` for package application paths, `MANUAL` for everything else; re-apply keeps `MANUAL`.
  - _Requirements: 1.5_
- [x] 2.2 Per-line client prices with 0 for package lines in `EstimatePackagePricingService`
  - In_Package_Work and In_Package_Material → 0, the rest at `effectiveValueNet()`, lump sum
    unchanged; the offer snapshot stores the map; margins untouched.
  - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.6, 1.7, 1.8_
- [x] 2.3 Use `maxQty` as the package quantity in `mergePosition`
  - Fallback to `referenceQty` when null; keep the package/extra split.
  - _Requirements: 2.1, 2.2_
- [x] 2.4 Tests for pricing and `maxQty`
  - `EstimatePackagePricingServiceTest`, a `mergePosition` test (20 + 10 m² case), offer snapshot
    integration test.
  - _Requirements: 1.1-1.7, 2.1, 2.2_

- [x] 3. Backend: matrix DTOs
- [x] 3.1 Add `CellDto.pkg` and `MaterialLineDto.priceRange`; expose `pkg` in the client read model
  - Range from active catalog materials of the type, staff only, `null` for package rows.
  - _Requirements: 2.3, 3.1, 3.2, 3.4, 3.5_

- [x] 4. Backend: approval window
- [x] 4.1 Add `ProjectStatus.APPROVAL_WINDOW` and widen the position approval guards
  - `PositionApprovalService` (`declareClientOwn`, `assertStage`, `isEligible`), `ApprovalStageGuard`.
  - _Requirements: 5.1, 5.3_
- [x] 4.2 Relax the offer-page finishing choice and add the package branch
  - `chooseFinishingConcrete`: Approval_Window + non-terminal offer; package rows through the package
    choice; outside-assortment pick → over-package row; `quote` endpoint for the surcharge;
    `ACTIVE` delegates to the position approval flow; mark `client_approved`.
  - _Requirements: 4.1-4.8_
- [x] 4.3 Create `ACCEPTED` positions for client-approved lines in `EstimateSyncService`
  - Keep `CLIENT_AI` positions untouched by the sync.
  - _Requirements: 5.4, 6.6_
- [x] 4.4 Tests for the approval window
  - Offer-page choice in `DRAFT`, `APPROVED`, `ACTIVE`; rejection in `COMPLETED`; sync to `ACCEPTED`.
  - _Requirements: 4.5, 4.6, 5.1-5.4_

- [x] 5. Backend: AI search follow-up
- [x] 5.1 Store `MaterialType` on AI import
  - Match the model's type name against `MaterialTypeEntity` (RU/PL, case-insensitive).
  - _Requirements: 6.1, 6.7_
- [x] 5.2 Replace candidates and apply endpoints
  - `GET .../replace-candidates`, `POST .../apply` (`REPLACE` / `ADD`), events published.
  - _Requirements: 6.2-6.6_
- [x] 5.3 Notification emitter for client add / replace
  - AFTER_COMMIT, active project managers, deep links.
  - _Requirements: 7.1, 7.2, 7.3_
- [x] 5.4 Tests for the AI follow-up
  - Type stored; replace keeps a variant row and sets `ACCEPTED`; add creates a `CLIENT_AI`
    position; type mismatch 422; notifications created.
  - _Requirements: 6.1-6.7, 7.1, 7.2_

- [x] 6. Frontend
- [x] 6.1 "Package" label in the estimate matrix and materials list; staff price range
  - `CellPackageMarker` next to `CellAiMarker`; i18n keys PL/RU.
  - _Requirements: 3.1, 3.3, 3.4, 8.1_
- [x] 6.2 Client offer view: lump-sum line, 0 price and label on package lines
  - _Requirements: 1.4, 3.2, 3.5_
- [x] 6.3 Offer-page choice: package choice without prices and surcharge confirmation
  - _Requirements: 4.1-4.4, 8.1_
- [x] 6.4 Client approvals page before `ACTIVE` and the AI follow-up sheet
  - Estimate finishing lines before `ACTIVE`; "Replace" / "Add as approved"; candidate picker.
  - _Requirements: 5.1, 5.2, 6.2, 6.3, 6.7, 8.1_
- [x] 6.5 Frontend tests (Vitest)
  - Marker, surcharge dialog, AI follow-up sheet; `tsc -b` clean.
  - _Requirements: 3.1, 4.3, 6.2_

- [x] 7. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report template). UI spec: browser-engine scenarios plus API checks. Result artifacts are MD reports with tables.
  - _Requirements: 1-8_

- [x] 8. Checkpoint: run the affected test classes, build the local stack, run test-cases.md
  - Done 2026-12-21: 3 browser runs, report `docs/e2e-reports/2026-12-21-package-specs/report.md` (run 3: 12/12 cases pass, TC-05 step 1 and TC-10 step 2 have no UI path).

- [x] 9. Amendment 2026-12-22: material images on the client choice screen
- [x] 9.1 Backend: `photoUrl` on the client catalog options
  - `ClientFinishingCatalogService.Option.photoUrl` via `ImageStorage.toCdnUrl`; `ClientFinishingCatalogServiceTest`.
  - _Requirements: 9.2_
- [x] 9.2 Frontend: row thumbnail with full-image dialog, picker thumbnails, package choice round preview
  - `MaterialImageThumb`, `AsyncEntitySelect.imageField` (+ `useReferenceOptions.imageField`),
    `OfferFinishingChoice`, `PackageChoiceList`; PL/RU keys; `MaterialImageThumb.test.tsx`.
  - _Requirements: 9.1, 9.3, 9.4, 9.5_
- [x] 9.3 Browser check of TC-11 on the local stack
  - Runs 6-7 (report section "Картинки материалов на экране выбора"); N14 fixed: offer images use signed URLs.
  - _Requirements: 9.1-9.4_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2", "2.1", "4.1", "5.1"] },
    { "id": 2, "tasks": ["2.2", "4.3", "5.2"] },
    { "id": 3, "tasks": ["2.3", "5.3"] },
    { "id": 4, "tasks": ["3.1", "5.4"] },
    { "id": 5, "tasks": ["2.4", "4.2"] },
    { "id": 6, "tasks": ["4.4", "6.1", "6.2", "6.4"] },
    { "id": 7, "tasks": ["6.3"] },
    { "id": 8, "tasks": ["6.5", "7"] },
    { "id": 9, "tasks": ["8", "9.1"] },
    { "id": 10, "tasks": ["9.2"] },
    { "id": 11, "tasks": ["9.3"] }
  ]
}
```
