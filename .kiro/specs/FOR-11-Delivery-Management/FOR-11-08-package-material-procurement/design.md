# Design Document: FOR-11-08 — Procurement of package materials

## Overview

Package materials become their own purchase positions (`PACKAGE`), approved by the client, then
funded by the manager from the works money the client already paid, under a 50% cap of the
unallocated amount. Over-package quantity stays on the standard `AGREED` path. Paths are relative
to `foremen-backend/src/main/java/com/foremen` (BE) and `foremen-frontend/src` (FE).

## Data model

Next free changeset numbers at edit time, registered last in `changelog.xml`.

`package_material_fundings` (new table, owned by the position, not a managed CRUD entity):

| Column | Type | Notes |
|---|---|---|
| `id` | BIGSERIAL PK | |
| `project_id` | BIGINT FK `projects` | lock scope for the cap |
| `position_id` | BIGINT FK `purchase_positions`, unique where `reversed_at IS NULL` | one active funding per position |
| `amount_gross` | NUMERIC(14,2) | updated when the actual purchase price is known |
| `created_by_id`, `created_date` | audit | |
| `reversed_at`, `reversed_by_id` | nullable | set on cancellation |

The table is read only through the position APIs, so no ABAC resource is added. It is excluded from
the dashboard datasets (`DatasetCoverage` exclusion: "money link of a position, shown through
procurement datasets").

`message_templates`: `notification.position.packageFunded`.

## Backend

### Split sync (`EstimateSyncService`, `MaterialsListAssembler`)

- `MaterialKey` gets a `pkg` component taken from `appliedFromPackage`; `foldConcreteLines` and
  `foldCell` fold package and non-package rows separately.
- `MaterialRowDto.sourceKey()` returns `M:<id>:PKG` for package rows.
- `EstimateSyncService.create()` sets `SourcingPath.PACKAGE` for `:PKG` rows of a Package_Project,
  `AGREED` otherwise. Existing positions are matched by source key, so old single positions keep
  their key and only the new package part is created on the next sync.

### Transitions (`PositionTransitionPolicy`)

- Remove `manual(PACKAGE, PLANNED, WITH_BUYER)` and the `SEND_TO_BUYER` action for Package_Projects
  (`PlannerQueryService.allowedActions`).
- Add `system(PACKAGE, ACCEPTED, WITH_BUYER)`, used only by the funding service.
- New planner action `FUND_FROM_WORKS` for MANAGER/ADMIN, `PACKAGE` + `ACCEPTED`.

### Budget (`PackageFundingBudgetService`)

```
paidWorks      = clientPaymentDao.sumPaidGross(projectId, WORKS)           // new query
approvedNet    = planActualService.confirmedValueNet(projectId)            // new method, no money-viewer gate
approvedGross  = approvedNet × (1 + project.vatRate)
unallocated    = max(0, paidWorks − approvedGross)
cap            = round2(0.5 × unallocated)
funded         = fundingDao.sumActiveAmount(projectId)
remaining      = cap − funded
```

`confirmedValueNet` extracts the existing confirmed-value loop of `PlanActualService.getPlanActual`
into a method that skips the money-viewer check; `getPlanActual` calls it.

### Funding (`PackageFundingService`)

`fund(positionId, actor)`:

1. Load the position; require `PACKAGE`, `ACCEPTED`, project `packageApplied`, no active funding,
   no active proforma line. Otherwise 409 `error.packageFunding.notEligible`.
2. `SELECT … FOR UPDATE` on the project's funding rows (or the project row) to serialize.
3. `amount = gross(plannedPurchasePrice ?? catalogNet) × quantity`.
4. `funded + amount > cap` → 409 `error.packageFunding.capExceeded`.
5. Insert the funding, move the position with the system edge, publish `PackageFundedEvent`.

Listeners:

- On `actualPurchasePrice` set (external order), update `amount_gross` to the actual total.
- On `CANCELLED` before `ORDERED`, set `reversed_at`.

Endpoints (`PackageFundingController`, `@RequiresPermission("PURCHASE_POSITIONS", "UPDATE")`):

- `GET /api/projects/{projectId}/package-funding/budget` → the budget figures.
- `POST /api/purchase-positions/{id}/fund-from-works` → the funding.

`ProformaIssueService` rejects `PACKAGE` positions (Requirement 3.9).

### Buyer view

- `PlannerRowDto` and `BoardService.Card`: add `pkg: boolean` and, in `Money`, `catalogUnitPrice`
  and `catalogTotal` (from `plannedMaterial.retailGross`) for `PACKAGE` positions.
- `PositionPriceVisibility`: the new fields are kept for `STAFF_FULL` and nulled for `SITE` and
  `CLIENT`. `PACKAGE` already gives the client `PositionMoney.NONE`.

### Notification

`PackageFundingNotificationEmitter` (AFTER_COMMIT): buyers via `userDao.findByRoleCode("BUYER")` and
active project managers via `projectMemberDao`; `NotificationService.create(userId, type, params,
null, "/procurement/board?position={id}")`.

## Frontend

| Area | Component | Change |
|---|---|---|
| Badge | `features/delivery-chain/components/MaterialCard/CardHeader.tsx`, board `ChainCell.tsx`, planner row | "Package" badge when `pkg` |
| Prices | `MaterialCard/PriceTable.tsx` | Catalog price row and difference for `pkg` |
| Action | `features/delivery-chain/lib/createFromRules.ts`, `CardActions.tsx`, planner actions | "Fund from paid works" for `FUND_FROM_WORKS` |
| Dialog | new `PackageFundingDialog.tsx` | Budget figures, amount, remaining; error on cap |
| Proforma | `ProformaCreateDialog.tsx` | Package positions are not selectable |

## Error handling

| Case | HTTP | Key |
|---|---|---|
| Position not `PACKAGE`/`ACCEPTED`, already funded, or in a proforma | 409 | `error.packageFunding.notEligible` |
| Over the cap | 409 | `error.packageFunding.capExceeded` |

## Testing

- Unit: `PackageFundingBudgetServiceTest` (paid 100 000, approved 40 000 → cap 30 000; approved
  above paid → cap 0), `PositionTransitionPolicy` edges.
- Integration: split sync (20 + 10 m² → two positions with their keys, re-sync idempotent); fund
  within cap → `WITH_BUYER` + funding row + notification; over cap → 409 and no change; two
  parallel fundings never exceed the cap; cancel reverses; actual price updates the amount;
  `PACKAGE` rejected by the proforma; client view has no money.
- Frontend: Vitest for the badge, the price table rows and the funding dialog.

## Implementation notes

Choices made where the design left room, and deviations from it.

- **Changesets.** `428-create-package-material-fundings.xml` and `429-seed-package-funded-message-template.xml`
  (numbers reserved for this spec). The partial unique index `uq_pmf_active_position` is created with raw SQL.
- **Dataset coverage (task 1.3).** No `DatasetCoverage` exclusion is added. `DatasetCoverageTest` requires every
  exclusion to be a seeded `resources` code, and the funding table has no resource. The pattern of the Drive import
  tables applies instead: `PackageFundingNoResourceSeedTest` asserts that changeset 428 seeds no resource.
- **Source keys.** `MaterialRowDto` got a `pkg` component (the old 14-argument constructor stays and means `pkg=false`).
  `MaterialsListAssembler` keys its accumulators by `(branch, materialId, pkg)`. The BoM row of an `M:<id>:PKG`
  position is looked up by the bare `M:<id>`.
- **Transitions.** `PACKAGE` gets the system edges `PLANNED <-> ACCEPTED` (the approval / estimate sync of FOR-05-15 sets
  `ACCEPTED`) and `ACCEPTED -> WITH_BUYER` (funding only). The manual `PLANNED -> WITH_BUYER` edge and the
  `SEND_TO_BUYER` action are removed for every project, not only package projects: `PACKAGE` positions exist only in
  package projects.
- **Confirmed value.** `PlanActualService.confirmedValueNet(projectId)` is a separate method with the same formula as the
  money roll-up in `getPlanActual` (unit price x APPROVED quantity per plan cell). `getPlanActual` itself is left
  unchanged to keep its behavior byte-identical. The method does no access check; the funding controller does it.
- **VAT.** Project VAT rate is `projects.vat_rate_id`, default 8 % when missing. Purchase VAT of a position defaults to
  23 % when the position has none.
- **Amount.** `plannedPurchasePrice x (1 + purchase VAT) x quantity`, else the catalog `retailGross x quantity` (or
  `retailNet x 1.23`). With neither price the action answers `notEligible`.
- **Catalog price.** `Money.catalogUnitPrice` / `catalogTotal` are `retailGross` of the planned material (gross), shown
  next to purchase prices that are net. The difference row in the price table is `catalog - purchase` per unit and in
  total, as the requirement asks; it mixes gross and net on purpose.
- **Locking.** `fund` locks the project row (`PESSIMISTIC_WRITE`), then refreshes the position, so a second request waits and
  re-checks eligibility and the cap against committed data.
- **Listener.** `PackageFundingListener` handles `PositionStatusChangedEvent` synchronously (same transaction): `ORDERED` /
  `SUPPLIER_PAID` re-price the funding to `actualPurchasePrice x (1 + VAT) x orderedQuantity`; `CANCELLED` from a stage before
  `ORDERED` reverses it.
- **Deep link.** `/deliveries/board?project={projectId}&position={id}` (the real board route), not the
  `/procurement/board` path of the design sketch.
- **Endpoints.** `GET /api/projects/{projectId}/package-funding/budget[?positionId=]` (the optional `positionId` adds
  `positionAmount` for the dialog) and `POST /api/purchase-positions/{id}/fund-from-works`, both `PURCHASE_POSITIONS` UPDATE
  plus MANAGER / ADMIN.
- **Proforma (R3.9).** `ClientProformaService` already rejects every non-`AGREED` position (`position.notAgreed`); no
  backend change. The frontend hides `PACKAGE` rows in `ProformaCreateDialog` and offers no "add to proforma" for them.
- **Frontend action.** "Fund from paid works" is the Purchases-tab / material-card primary action `fundFromWorks`
  (`derivePurchasesAction`) for an `ACCEPTED` `PACKAGE` row whose `allowedActions` has `FUND_FROM_WORKS`. The planned
  `createFromRules.ts` change was not needed: those rules are document-based.
- **Not covered by an automated test.** A true two-thread race on the cap: the integration tests run in a rolled-back
  transaction, so the race is covered by the project row lock and by TC-05 against the Docker stack.

### Bugfix round 1 (e2e 2026-12-21)

- **D2.** `MaterialsListAssembler.placeholders` folded placeholder lines by type only, so a package project with no chosen
  products produced only `T:<typeId>` rows and the sync created only `AGREED` positions. Placeholders are now keyed by
  (type, `appliedFromPackage`); `PlaceholderRowDto` has a `pkg` flag and the key `T:<typeId>:PKG` for the package part.
  `EstimateSyncService` sets `PACKAGE` from the suffix as for `M:` rows and finds the BoM row by the bare key. Tests:
  `EstimateSyncPackageSplitTest.placeholderRowsWithoutAProductAreSplitIntoPackageAndAgreed`,
  `MaterialsListAssemblerPackageSplitTest.placeholderPackageAndOverPackageRowsAreSeparate`.
- **D3 (inherited).** `PACKAGE` 20 + `AGREED` 32 came from the FOR-05-15 split bug (fixed there). Package rows of the
  materials list are now priced 0, so a new `PACKAGE` position gets `salePrice` 0; funding still uses the planned purchase
  price or the catalog price (R2.2).
### Bugfix round 2 (e2e run 2)
- **N2 / N3 / N4 (positions).** See FOR-05-15 round 2. `PACKAGE: PLANNED -> ACCEPTED` (system edge of this spec) is now used by the
  estimate sync for a client-approved row, by the choice at `ACTIVE` (`ClientMaterialChoiceService`) and by the accepted
  `PACKAGE_CHOICE` round (`PositionApprovalService.accept`). The choice resolves the position by the exact key with the `:PKG`
  suffix, so a package row never changes the `AGREED` position of the same type.
- **N9.** `ApprovalQueryService` listed only positions with a round. The client list and summary now also include positions
  decided without a round: origin `CLIENT_AI`, and estimate-derived positions (`estimateSourceKey` set, not buyer-added) past
  `PLANNED` / `PROPOSED` (not `CANCELLED`). Unsent and buyer-added positions stay hidden; package positions show without money
  (`PositionPriceVisibility`). The single-position read still answers 404 for a position without a round. Test:
  `ApprovalQueryServiceIntegrationTest.positionsDecidedWithoutARoundAreVisible`.
- **N10 (environment, no code change).** `POST /api/client-payments/{id}/issue` -> 502 `error.proforma.pdf.failed`. The backend log
  shows the PDF is rendered (openhtmltopdf) and then `ProformaPdfService: PDF failed: StorageException ... HttpResponseException:
  400 Bad Request` from `com.google.cloud.storage`: the upload to Google Cloud Storage is rejected with the local docker
  credentials / bucket. It is not a regression of FOR-05-15 / FOR-11-08 (neither touches `ProformaPdfService` or storage). Local
  fix: valid GCS service-account credentials and bucket for the `docker` profile (or a local storage implementation).
