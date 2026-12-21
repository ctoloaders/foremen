# Design Document: FOR-05-15 — Package estimate pricing and client approval

## Overview

The change reuses the package pipeline of FOR-05-04/FOR-05-05 and the approval flows of FOR-05-07
and FOR-11-02. It adds:

- a line origin (`PACKAGE` / `MANUAL`) so hand-added lines are always over-package;
- per-line client prices with 0 for package lines, next to the existing lump-sum line;
- `maxQty` as the package quantity in `mergePosition`;
- a `pkg` flag on matrix DTOs for the "Package" label, and a staff-only price range;
- a wider approval window (`DRAFT` … `ACTIVE`) on the offer page and the approvals page;
- a `MaterialType` on AI-imported materials and two follow-up actions after an unbound AI pick;
- two notification types.

Paths are relative to `foremen-backend/src/main/java/com/foremen` (BE) and `foremen-frontend/src`
(FE).

## Data model

Changesets take the next free numbers at edit time and are registered last in `changelog.xml`.

| Change | Table / column | Notes |
|---|---|---|
| Line origin (works) | `estimate_lines.origin VARCHAR(16) NOT NULL DEFAULT 'MANUAL'` | Back-fill `PACKAGE` for lines of package projects whose work is a package member |
| Line origin (materials) | `estimate_line_room_materials.origin VARCHAR(16) NOT NULL DEFAULT 'MANUAL'` | Back-fill `PACKAGE` where `applied_from_package = true` or the row was seeded from work norms |
| Client approval mark | `estimate_line_room_materials.client_approved BOOLEAN NOT NULL DEFAULT false` | Set by the offer-page choice |
| Position origin | `purchase_positions.origin VARCHAR(16) NOT NULL DEFAULT 'ESTIMATE'` | `ESTIMATE`, `BUYER`, `CLIENT_AI`; `addedByBuyer` stays for compatibility |
| Notification templates | `message_templates` rows | `notification.position.clientAdded`, `notification.position.clientReplaced` |

No new managed entity, so no ABAC resource and no dataset are needed.

## Backend

### Line origin

- `EstimateLineEntity.origin` and `EstimateLineRoomMaterialEntity.origin` (enum `LineOrigin`).
- `EstimateAssignmentService`: lines and material rows created while applying a package
  (`mergePackageMaterials`, `addPackageLine`, the package work seeding) get `PACKAGE`. Every other
  create path (staged edits from the matrix, AI estimate, manual add) gets `MANUAL`.
- Re-applying a package keeps `MANUAL` lines untouched.

### Pricing (`EstimatePackagePricingService`)

`clientPricesOf(estimate)` today returns extras plus the synthetic `PACKAGE_PRICE_KEY` subtotal. It
changes to:

```
for each work line L:
    inPackage(L) = project.packageApplied && memberWorkIds.contains(L.workItem) && L.origin == PACKAGE
    price[L]     = inPackage(L) ? 0 : L.effectiveValueNet()
for each finishing material row M:
    price[M]     = M.appliedFromPackage ? 0 : M.concreteNet × qty   (unchanged for non-package)
price[PACKAGE_PRICE_KEY] = round2(zlM2 × apartmentArea)           (unchanged)
```

`EstimatePackagePricing.compute` keeps `lumpSum + Σ extras`, with extras now = every line with a
non-zero price, so the total is unchanged for existing projects where all package lines are members
with origin `PACKAGE`. Consumers (`OfferService.estimateClientPrices`, `OfferSnapshotBuilder`,
`OfferSnapshotTotals`) read the per-line map and store it in the snapshot. Margins
(`FOR-05-06`) keep using catalog values.

### Package quantity (`mergePosition`)

`mergePosition` water-fills `group.getReferenceQty()` today. It switches to
`packageQty = priceRow(position, appliedPackage).maxQty ?? group.referenceQty`. The split into an
`appliedFromPackage` row and an extra row (`splitRoomLines`, `addPackageLine`) stays as is.

### Matrix DTOs

- `CellDto.pkg: boolean` = the cell's line is In_Package_Work.
- `MaterialLineDto.appliedFromPackage` exists; add `priceRange: MoneyRange | null` for staff, filled
  for Over_Package finishing placeholders from the min/max `retailNet` of active catalog materials of
  the row's material type. Package rows get `null`.
- The client read model (`ClientOfferReadModelAssembler`) exposes `pkg` and drops `priceRange`.

### Approval window

- `ProjectStatus.APPROVAL_WINDOW = PRE_ACTIVATION_STATUSES + ACTIVE`.
- `OfferService.chooseFinishingConcrete`: replace `assertNegotiable` with
  `assertNonTerminal` + `assertApprovalWindow(project)`. The estimate lock (`DraftGateGuard`) is
  bypassed for this one operation, because it only changes the chosen concrete material of a
  finishing row and revalues the offer (new revision).
- When the project is `ACTIVE`, `chooseFinishingConcrete` resolves the purchase position by
  `estimateSourceKey` and delegates to `PositionApprovalService` (suggest + accept as client), so
  the estimate stays frozen.
- Package rows: the choice calls the existing package choice logic. A material outside the package
  assortment of that position switches the row to `appliedFromPackage = false`, `origin = MANUAL`,
  and prices it at `retailNet`; the UI asks for confirmation with the surcharge first
  (`GET .../finishing/{lineId}/quote?materialId=` returns the price delta).
- `PositionApprovalService` (`declareClientOwn`, `assertStage`, `isEligible`) and
  `ApprovalStageGuard`: `status == ACTIVE` becomes `APPROVAL_WINDOW.contains(status)`.
- `EstimateSyncService.create`: a row with `client_approved = true` creates the position in
  `ACCEPTED` with `plannedMaterial` = the chosen material. Positions with `origin = CLIENT_AI` are not
  touched by the sync (they have no `estimateSourceKey`).

### AI search

- `ProjectMaterialAiService.createMaterial` sets `MaterialType` from the AI extraction result: the
  model returns a type name, matched against `MaterialTypeEntity` names (RU/PL, case-insensitive).
  No match leaves the type null (Requirement 6.7).
- New endpoint `GET /api/project-materials/{materialId}/replace-candidates`: finishing lines (before
  `ACTIVE`) or positions (`ACTIVE`) of the project with the same type that are not yet ordered.
- New endpoint `POST /api/project-materials/{materialId}/apply` with body
  `{mode: REPLACE | ADD, targetId?}`. Permission: `POSITION_APPROVALS` / `APPROVE` (as the import).
  - `REPLACE` on a position: `PositionVariantService.replace(..., VariantReason.CLIENT_CHOICE)` then
    status `ACCEPTED`. On an estimate line: the Requirement 4 choice path.
  - `ADD`: a new `PurchasePositionEntity` (`AGREED`, `ACCEPTED`, `origin = CLIENT_AI`,
    `plannedMaterial`, `quantity` from the request, default 1, `salePrice` = material price).
    Position creation is allowed in the whole Approval_Window.
- Events `ClientMaterialAddedEvent` / `ClientMaterialReplacedEvent` are published in the same
  transaction.

### Notifications

`ClientMaterialNotificationEmitter` (`@TransactionalEventListener(AFTER_COMMIT)`) resolves the active
project managers (`projectMemberDao`) and calls `NotificationService.create(userId, type, params,
null, deepLink)`. Deep links: `/projects/{id}/procurement?position={positionId}` for positions,
`/projects/{id}/estimate?line={lineId}` for estimate lines.

## Frontend

| Area | Component | Change |
|---|---|---|
| Estimate matrix | `features/estimate/components/MatrixCell.tsx` | New `CellPackageMarker` next to `CellAiMarker`, shown when `cell.pkg`; visible to every role |
| Estimate materials | materials list row | "Package" label on `appliedFromPackage` rows; staff price range on placeholders |
| Offer (client) | `features/project-offer/components/OfferSnapshotMatrix.tsx`, `OfferTab.tsx` | Lump-sum line, 0 price + label on package lines, no range |
| Offer choice | existing finishing choice dialog | Package rows open the price-less package choice; surcharge confirm dialog |
| Approvals page | `features/position-approval/components/ClientApprovalsView.tsx` | Before `ACTIVE`: list estimate finishing lines; after: positions (as today) |
| AI search | `MaterialAiSearch.tsx` | After an unbound pick: "Replace" / "Add as approved" sheet; candidate picker when several |

Route guard: the client approvals route accepts the whole Approval_Window (`route-permissions.ts`
unchanged; the page decides by project status).

## Error handling

| Case | HTTP | Key |
|---|---|---|
| Choice or apply outside the Approval_Window | 409 | `error.approval.outsideWindow` |
| Replace target of another `MaterialType` | 422 | `error.approval.typeMismatch` |
| Replace target already ordered | 409 | existing `error.position.illegal.transition` |

## Testing

- Unit: `EstimatePackagePricingServiceTest` (0 for package lines, `MANUAL` member line priced, totals
  unchanged for a pure package project), `mergePosition` with `maxQty` and fallback.
- Integration (Testcontainers): offer snapshot stores per-line values; offer-page choice in `DRAFT`,
  `APPROVED` and `ACTIVE` (delegation to positions); estimate sync creates `ACCEPTED` positions;
  AI apply `REPLACE` keeps a variant row; `ADD` creates a `CLIENT_AI` position; notifications emitted.
- Frontend: Vitest for `CellPackageMarker`, the surcharge dialog and the AI follow-up sheet.

## Implementation notes

Choices made where the design left room:

- **Changesets.** `426-package-estimate-origin.xml` (origin on `estimate_lines` and `estimate_line_room_materials`,
  `client_approved`, `purchase_positions.origin`; back-fills as designed, `purchase_positions.origin = BUYER` where
  `added_by_buyer`) and `427-seed-client-material-notification-templates.xml`. Template params use the `{{param}}`
  syntax of the existing seeds. `MessageTemplateSeedCompletenessTest` lists the 427 file.
- **Line origin on create.** `EstimateAssignmentService.createLine` sets `PACKAGE` only when the replayed batch carries an
  `APPLY_PACKAGE` / `MERGE_PACKAGE_MATERIALS` edit and the work is a member of that package (`ReplayCache.packageBatchMembers`).
  An AI replay and every other batch create `MANUAL`. `addPackageLine` creates `PACKAGE` rows, the over-package remainder of
  `splitRoomLines` is `MANUAL`. `EstimateReplaceHelper` (snapshot restore) maps `packageCovered` / `appliedFromPackage` back to the origin.
- **Per-line price.** `clientPricesOf` now holds `0` for In_Package_Work lines (member work AND origin `PACKAGE`), so the sum
  still equals lump sum + extras. The snapshot row `packageCovered` is true when the price is absent or `0` and the line origin
  is `PACKAGE`. Material rows are not part of the offer totals map (the totals are per work line), so the per-material 0 is
  shown through the client read model: package finishing rows carry no price range and `chosenOfferPrice = 0`.
- **`maxQty`.** `EstimateAssignmentService.packageQtyOf(price, referenceQty)` feeds `mergePosition`; the water-fill is unchanged.
- **Matrix DTOs.** `CellDto.pkg` is `EstimatePackagePricingService.isInPackage(line, members)`. `MaterialLineDto.priceRange` is
  `min/max retailNet` of the active catalog products of the type times the line quantity, only for over-package finishing
  placeholders. The client snapshot view (`OfferSnapshotViews.RowView`) carries `packageCovered` and the `SnapshotView` the
  `packageSubtotal`; for a client the covered rows are priced `0`.
- **Approval window.** `ProjectStatus.APPROVAL_WINDOW` / `isInApprovalWindow()`. `ApprovalStageGuard` has no project-status
  check (it is a position-stage matrix), so only `PositionApprovalService` changed.
- **Offer-page choice.** `EstimateAssignmentService.chooseConcreteAsClient` bypasses `DraftGateGuard` for the one row, applies the
  type check (`error.approval.typeMismatch`, 422), turns a package row into an over-package row (`appliedFromPackage=false`,
  `origin=MANUAL`) when the product is not in the applied package, and sets `client_approved`. `GET /api/offers/{id}/finishing/{lineId}/quote?materialId=`
  returns `{overPackage, surcharge}` (retailNet times the row quantity). A chosen non-package row is still rejected as "not a placeholder".
- **ACTIVE.** `ClientMaterialChoiceService.chooseOnPosition` finds the position of the row by its `T:` / `M:` source key
  (also the `:PKG` variants), calls `PositionVariantService.replace(..., CLIENT_CHOICE)` and sets the position `ACCEPTED` directly
  (no suggest/accept round: the client decides and the position is `AGREED`). `VariantReason.CLIENT_CHOICE` was added.
- **Sync.** `EstimateSyncService.create` starts a position in `ACCEPTED` when its BoM row is `client_approved` and the path is `AGREED`.
  `CLIENT_AI` positions have no source key, so the sync never loads them.
- **AI follow-up.** `ClientMaterialChoiceController` (`GET .../{materialId}/replace-candidates`, `POST .../{materialId}/apply`,
  permission `POSITION_APPROVALS / APPROVE`). The project of the material gives the scope and the window check. At ACTIVE the
  targets are `AGREED` positions in `PLANNED / PROPOSED / ACCEPTED`; before ACTIVE they are finishing rows of the estimate.
  Events `ClientMaterialAddedEvent` / `ClientMaterialReplacedEvent` feed `ClientMaterialNotificationEmitter` (AFTER_COMMIT).
- **AI import type.** The extraction prompt now lists the active `MaterialType` PL names and asks for `type`; the answer is matched
  by RU/PL name, case-insensitively. No match leaves the type null.
- **Frontend.** The offer card renders `OfferFinishingChoice` for every non-terminal offer (package rows without prices, surcharge
  dialog from the `quote` call). The client approvals page shows the same list before ACTIVE (`ClientEstimateFinishingList`)
  and opens `AiFollowUpSheet` after an AI import. `offer.package.lumpSumTotal` (name only) is used for the lump-sum line because the
  snapshot stores the subtotal, not rate and area.

### Bugfix round 1 (e2e 2026-12-21)

- **D1.** `OfferFinishingChoice` (also used by `ClientEstimateFinishingList`) passed no `sort`, so `AsyncEntitySelect` sent its
  default `name,asc` and `/api/finishing-materials` returned 500 (finishing materials have no `name`). The picker now sends
  `sort="model,asc"`, the same as the estimate finishing pickers. Test: `OfferFinishingChoice.test.tsx`.
- **D3.** `splitRoomLines` summed the need of every line of the type in the room (all works of the room), put the whole room
  remainder on the first line and deleted the others. A 30 m² cell next to another work's line of the same type showed 20 + 32.
  The room share is now spread over the room's lines, largest need first; each line keeps only its own remainder (`splitLine`)
  and gets its package line in the same cell; a line with no share stays untouched, so no cell grows. `MaterialsListAssembler`
  prices package rows at 0 (unit price, cells, row total, R1.2); the margins tab keeps the catalog price (R1.8). Tests:
  `EstimateAssignmentServiceIntegrationTest.packageMaxQtySplitKeepsEachCellsOwnRemainder`,
  `MaterialsListAssemblerPackageSplitTest.packageRowIsPricedZero`.
- **D5.** `OfferFinishingChoice` takes `packagePriced` (the offer card passes it from the applied package name; otherwise it is
  true when some row comes from the package). Without a package it shows no "Poza pakietem" label and the picker placeholder is
  `offer.package.choiceTitleNoPackage` ("Wybierz materiał").
### Bugfix round 2 (e2e run 2)
- **N1.** The offer picker called the admin list `/api/finishing-materials` (`MATERIALS_FINISHING`), closed to CLIENT. New
  `GET /api/offers/{offerId}/finishing/{lineId}/materials?query=&page=&size=` (`ClientOfferController.materials`,
  `OFFERS` READ, the grant the CLIENT already holds, so no changeset) served by `ClientFinishingCatalogService`: active
  global or project materials of the row's finishing type, same page shape as the shared option picker. A package row
  (`appliedFromPackage`) returns `retailNet = null` (R4.2); an over-package row returns `retailNet` (R4.4). A row of another
  estimate is 404, a construction row 400. `OfferFinishingChoice` (and so `ClientEstimateFinishingList`) uses this path.
  Tests: `ClientFinishingCatalogServiceTest`, `OfferControllersAbacTest.clientMaterialCatalogIsOffersRead`.
- **N2 / N3 / N6.** `ClientMaterialChoiceService.positionOfRow` matched by prefix and ignored the `:PKG` suffix; it now matches the
  exact key (`M:<id>` / `T:<typeId>`, plus `:PKG` when the row is `appliedFromPackage`). `replaceOnPosition` accepts `AGREED` and
  `PACKAGE`; a `PACKAGE` position is replaced with sale price 0 and moved `PLANNED -> ACCEPTED` through
  `PositionLifecycleService` (system edge). The variant history is written as `Actor.SYSTEM`: the manual actor is refused from
  `ACCEPTED` on (`VariantStagePolicy`), which was the 409 `variant.stageNotAllowed` of the AI "Replace". `AiFollowUpSheet` shows
  the backend message inside the sheet. Tests: `ClientMaterialChoiceServiceTest`, `AiFollowUpSheet.test.tsx`.
- **N4.** Three paths end in `ACCEPTED` for `PACKAGE`: `EstimateSyncService.create` (the `AGREED` restriction on a client-approved
  row is gone), the choice at `ACTIVE` (above) and `PositionApprovalService.accept` of a `PACKAGE_CHOICE` round (SYSTEM
  `PLANNED -> ACCEPTED`). Tests: `EstimateSyncPackageSplitTest`, `PositionApprovalServiceDecisionTest`,
  `PositionApprovalServiceFlowsIntegrationTest` (the old assertion "stays PLANNED" was inverted).
- **N5.** `WorkspaceTab.clientInApprovalWindow`: `positionApprovals` stays an execution tab for staff and is also resolved for the
  CLIENT role for `DRAFT..ACTIVE` (`resolveWorkspaceTabs`). The backend client queries have no stage gate. Test:
  `resolveWorkspaceTabs.approvals.test.ts`.
- **N7.** `OfferFinishingChoice` shows `ApiError.message` (the localized `error.approval.*` / `error.position.*` text); the new
  `offer.choiceError` is the fallback for a non-API failure. Test: `OfferFinishingChoice.test.tsx`.
- **N8 (decision).** Offer totals are per work line, so a material was never part of them. In a package project the value of
  every client-approved, non-package finishing row with a chosen material (`concreteNet` or `retailNet` times the row quantity)
  is now the `materialSurcharge`: a synthetic entry (`EstimatePackagePricingService.MATERIAL_SURCHARGE_KEY`) of
  `clientPricesOf`, a nullable `OfferSnapshot.materialSurcharge`, and a term of `OfferSnapshotTotals`. `OfferService.chooseFinishingConcrete`
  writes it into the snapshot (the only writer of a sent offer's snapshot besides refresh), recomputes the totals, syncs the
  totals stored in the snapshot and bumps the revision. Total = lump sum + over-package works + material surcharge. Not covered:
  the AI "Replace" before `ACTIVE` changes the row but does not touch an offer snapshot until the next choice or refresh.
  Tests: `EstimatePackagePricingServiceTest`, `OfferSnapshotTotalsTest`.
- **N9.** See FOR-11-08 round 2 (`ApprovalQueryService`).
