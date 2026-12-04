# Implementation Plan: FOR-11-07 — Delivery management improvements

## Overview

Implements the UX consolidation of the delivery chain: the delivery board as a menu item, the material card, the five section tabs
(Purchases, Proformas, Requests, Supplies, Deliveries), chain status and contextual action per material, the
supply builder (delivery cost into cost, extra purchases into a new client proforma), the proforma delivery
charge and cash payment, and the remembered table state. Backend changes are minimal (changesets 397 and 398,
two additive request maps, one additive read object). Implementation language: Java (Spring Boot) and
TypeScript / React, as in the design. Reference mockup: `docs/mockups/deliveries-mockup-v8-full-flow.html`.

- **Reuse:** `ClientProformaService`, `ProformaIssueService`, `ProformaPdfService`, `BankLinkService`,
  `QuickPurchaseService`, `ExternalOrderLifecycleService`, `DeliveryCostAllocator`, `BuyerAddedPositionService`,
  `BoardService`, `ProformaOrderNotificationEmitter`, `DataTable` and its persistence hook, `BoardTab`,
  `QuickPurchaseDialog`, `PositionSelectionBar`.
- **Spans two git repos:** backend, specs, docs and infrastructure commit from the workspace root; all
  `foremen-frontend/` changes commit from inside `foremen-frontend/` (set the tool `cwd`; the root repo ignores
  that directory). Stage specific files, never force-push, commit only when asked. Before reporting a feature
  done, check `git status` in both repos.
- **Migrations:** changesets **397** and **398**, registered last in `changelog.xml` after 396 (task 1.3).
  Never edit an applied changeset.
- **Test-run policy (workspace rule):** run only the affected test classes with `--tests`, redirect output to a
  temp log and read the JUnit XML; never run the full suite unless the user asks (about 20 minutes). Example:
  `./gradlew test --tests "com.foremen.service.clientpayment.ProformaCashPaymentServiceTest" > /tmp/for-11-07-test.log 2>&1; echo "EXIT=$?"`,
  then read `/tmp/for-11-07-test.log` or `foremen-backend/build/test-results/test/TEST-<fqcn>.xml`. Compile-only:
  `./gradlew compileJava compileTestJava`. Frontend: `vitest --run` on the affected files only. Known failing
  test unrelated to this spec:
  `ProjectServiceProjectionTest.createProject assigns an admin-staff member and processes no client block when none is supplied`.
- **Single-writer files (for the waves):** `changelog.xml` (1.3), `messages.properties` /
  `messages_ru.properties` (2.9), `pl.json` / `ru.json` (4.12), `router.tsx`, `route-permissions.ts`,
  `navigation.ts`, `BottomNav.tsx`, `Drawer.tsx`, `DeliveriesSectionNav.tsx` (4.1), `ClientPaymentController`
  (2.3 only; 2.1 edits services, not the controller, and the request records live in new files),
  `ProformaOrderNotificationEmitter` (2.9 only), `BoardTab.tsx` (4.7 only), `PlannerDataRow.tsx` / `BoardCard.tsx` (4.4 / 4.3, then 4.13), `PurchasePlannerPage.tsx`,
  `usePlannerUrlState.ts`, `lib/tabs.ts` (4.2 only).
- **No new resource, role grant, notification type, dictionary or state-machine edge** (Requirement 13.5).

## Tasks

- [ ] 1. Database changesets
  - [x] 1.1 Create `397-add-proforma-delivery-charge.xml`
    - Add `client_proformas.delivery_net` (NUMERIC(14,2), nullable, CHECK >= 0) and `delivery_vat_rate_id`
      (FK to the VAT dictionary); preconditions `columnExists` with `MARK_RAN`; verify the real table and key names.
    - _Requirements: 13.1, 13.6_
  - [x] 1.2 Create `398-create-client-proforma-cash-payments.xml`
    - Table `client_proforma_cash_payments` per the design (amount > 0, paid_on, received_by, note, void columns,
      audit, index on proforma id); verify the FK target of `client_proformas`.
    - _Requirements: 13.2, 13.6_
  - [x] 1.3 Register 397 and 398 last in `changelog.xml`
    - Add the two includes after 396 and run the Liquibase validation (Docker `liquibase` service or
      `./gradlew` task used by the project) against a clean database.
    - _Requirements: 13.6_

- [ ] 2. Backend
  - [x] 2.1 Proforma delivery charge
    - Entity fields, `CreateMaterialsRequest` / draft update (`deliveryNet`, `deliveryVatRateId`), totals
      calculator, issue snapshot freeze, PDF line; client revenue only (no position or margin change).
    - _Requirements: 4.2, 13.1_
  - [x] 2.2 Tests for the delivery charge
    - `ProformaTotalsCalculatorTest` (property: totals include the charge), `ProformaDeliveryChargePdfIT`
      (line present, frozen at issue, negative rejected).
    - _Requirements: 4.2, 13.1, 15.1_
  - [x] 2.3 Cash payments for proformas
    - New entity/DAO, `ProformaCashPaymentService` (add, void), shared `ProformaPaymentRecompute`
      (`SUM(links)+SUM(non-void cash)`, status derivation, `ProformaPaidEvent` once on `PAID`), extracted from
      `BankLinkService.onLinkChanged`; endpoints `POST /api/client-payments/{id}/cash-payments` and
      `.../{cashId}/void` in `ClientPaymentController` (`CLIENT_PAYMENTS` UPDATE, MATERIALS only; roles MANAGER,
      ADMIN, FINANCIER); audit.
    - _Requirements: 4.3, 4.4, 4.5, 11.3, 13.2_
  - [x] 2.4 Tests for cash payments
    - `ProformaCashPaymentServiceTest`, `ProformaPaymentRecomputePropertyTest` (bank + cash, partial, paid,
      void, no un-release), `ClientPaymentCashPaymentIT` (roles, errors, event fired once).
    - _Requirements: 4.3, 4.4, 13.2, 15.1_
  - [x] 2.5 Quick-purchase maps
    - Add optional `quantityByPosition` and `purchaseNetByPosition` to `FromPositionsRequest` and
      `QuickPurchaseService`; refuse quantity above remaining (`error.quickPurchase.quantityExceeds`); default
      behaviour unchanged.
    - _Requirements: 6.2, 13.3_
  - [x] 2.6 Tests for the maps
    - `QuickPurchaseServiceTest` additions, `FromPositionsMapsIT`, a pin test that omitting the maps yields the
      same orders as before.
    - _Requirements: 13.3, 15.3_
  - [x] 2.7 Chain read model
    - `PositionChainDto`, `PositionChainAssembler` (one query per relation per page, latest live document),
      attach nullable `chain` to `PlannerRowDto` and `BoardCardDto`; absent from CLIENT DTOs.
    - _Requirements: 2.1, 9.1, 13.4_
  - [x] 2.8 Tests for the chain read model
    - `PositionChainAssemblerIT` (statement count does not grow with the page size), `ChainLeakGuardTest`
      (no money field, not referenced from CLIENT DTOs), board contract compatibility test.
    - _Requirements: 13.4, 15.2_
  - [x] 2.9 Notification links and messages
    - Change the `releasedToBuyer` link to `/deliveries/board?project=&request=`; keep other types and
      recipients; add the validation messages of Requirement 13 to `messages.properties` and
      `messages_ru.properties`; emitter test for the link.
    - _Requirements: 11.2, 11.4, 12.4, 13.2, 13.3_

- [ ] 3. Frontend foundation (`foremen-frontend`)
  - [x] 3.1 Pure derivation layer
    - `features/delivery-chain/lib`: `chainStatus.ts`, `rowAction.ts`, `boardColumn.ts`, `stageSets.ts` and the
      shared types; unit tests and fast-check properties (totality, uniqueness, role guard).
    - _Requirements: 2.1, 2.2, 2.5, 9.1_
  - [x] 3.2 Cost preview
    - `costPreview.ts` mirroring `DeliveryCostAllocator` (proportional, remainder on the last line) and a parity
      test against fixtures from the backend allocator.
    - _Requirements: 6.4_
  - [x] 3.3 API types and hooks
    - Add `chain` to the planner row and board card types, delivery fields to the proforma types, the
      `cash-payments` calls, the `from-positions` maps, the requests list hook, query keys and invalidation.
    - _Requirements: 2.1, 4.2, 4.3, 5.1, 6.2_

- [ ] 4. Frontend screens
  - [x] 4.1 Navigation, routes and redirects
    - Menu item `nav.deliveryBoard` (sidebar, bottom bar, drawer), `route-permissions.ts` entries,
      `router.tsx` routes `/deliveries/board` and `/deliveries/requests`, `LegacyBoardRedirect`,
      `DeliveriesSectionNav` relabelled with the Requests tab; role tests (`Sidebar`, `BottomNav`, `Drawer`).
    - _Requirements: 1.1, 1.2, 1.3, 1.5, 10.1_
  - [x] 4.2 Delivery board page and removal of the inner tab
    - New `DeliveryBoardPage` mounting the existing `BoardTab` with the project selector and hide-delivered
      switch; remove the `board` tab from `PurchasePlannerPage`, `tabs.ts` and `usePlannerUrlState`.
    - _Requirements: 1.3, 1.4_
  - [x] 4.3 Board columns and supply grouping
    - Split `WITH_BUYER` into "To purchase" and "Supply forming" through `boardColumnOf`; group "To purchase" by
      project and supplier and the other columns by supply with the header action; markers for "supplier
      changed" and "extra purchase"; money hidden for non-privileged roles.
    - _Requirements: 9.1, 9.2, 9.3, 9.4_
  - [x] 4.4 Purchases tab: chain status, action, quick sets
    - Chain cell and one action in `PlannerDataRow` / mobile card, `QuickSets` chips with counters bound to the
      `stage` URL parameter, slot rows with dashed outline and "Choose material", analog chip.
    - _Requirements: 2.1 to 2.8, 3.3_
  - [x] 4.5 Requests tab
    - `RequestsPage` over `GET /api/purchase-requests` with the columns of Requirement 5, detail drawer and the
      "Create supply" action (opens the builder, entry in 4.7).
    - _Requirements: 5.1 to 5.4_
  - [x] 4.6 Supply builder
    - `SupplyBuilderDialog` with `PositionPicker`, `LinesPane`, `DeliveryCostBlock`, `ExtrasBlock`, the
      `useSupplyBuilder` orchestrator (create order once, extras with retry), cost preview, ceiling
      acknowledge, mobile wizard layout; component tests.
    - _Requirements: 6.1 to 6.8_
  - [x] 4.7 Builder entry points
    - "＋ Supply" on the board and Supplies tab, the group button, the selection bar (`BoardTab`), the request
      action; same-project guard; keep the existing `QuickPurchaseDialog` reachable until parity is confirmed.
    - _Requirements: 6.1_
  - [x] 4.8 Invoice step and financier payment
    - Invoice step in the external-order editor (document or reference, payment link, "Send for payment" under
      the server rule); Supplies tab quick set "Waiting for payment" for the financier; Pay dialog with the
      ledger link or mark-paid by hand; return with reason.
    - _Requirements: 7.1 to 7.5_
  - [x] 4.9 Proforma payment dialog and delivery charge
    - `ProformaPaymentDialog` (bank tab, cash tab, payments table), `ProformaDeliveryField` in the proforma
      creation/edit dialog, "Download PDF" in the list; invalidate planner and board queries.
    - _Requirements: 4.1 to 4.5_
  - [x] 4.10 Waiting for carrier and delivery drawer
    - Quick set "Waiting for carrier" in the Deliveries tab, "Enter carrier" action opening
      `/deliveries/shipments?new=1&order={id}` with lines pre-ticked (verify the FOR-11-06 behaviour), drawer
      shows the source supply, carrier, driver, window.
    - _Requirements: 8.1 to 8.4_
  - [x] 4.11 Remembered state and reset
    - Entity keys per table, `stage` and `project` parameters remembered per user, "Reset view" control, mobile
      "Filters" button only below the breakpoint; tests for persistence keys.
    - _Requirements: 3.1 to 3.5_
  - [x] 4.12 i18n keys and deep links
    - Add all keys of the design table (including `materialCard.*`) plus the keys found in the components to `pl.json` and `ru.json` with
      PL/RU parity; extend the i18n parity test; add the board route to the notification deep-link resolver.
    - _Requirements: 11.4, 12.3_

  - [x] 4.13 Material card
    - `MaterialCardDrawer` with header (picture, name, manufacturer), price table with margin, approval
      history, analog-search history, documents and actions; `useMaterialCard`; row/card/board-card click wiring
      with `isInteractiveTarget`, Enter key and the `?position=` deep link; "As client" preview; mobile
      full-screen sheet. First verify the exact endpoints and the presence of photo and manufacturer in the
      position detail (add one additive field only if missing); component tests listed in the design.
    - _Requirements: 16.1 to 16.12_

- [ ] 5. Regression and verification
  - [x] 5.1 Frontend regression
    - Run the affected vitest files only: delivery-chain (including `MaterialCard`), purchase-planner, client-payments, external-orders,
      shipments, `app/layout`, `app/__tests__/deliveries-routes`, i18n parity.
    - _Requirements: 15.1, 15.2_
  - [x] 5.2 Backend regression
    - Run only: `ProformaTotalsCalculatorTest`, `ProformaCashPaymentServiceTest`,
      `ProformaPaymentRecomputePropertyTest`, `QuickPurchaseServiceTest`, `PositionChainAssemblerIT`,
      `ChainLeakGuardTest`, plus the existing FOR-11-03/04/05/06 classes touching `BankLinkService`,
      `ClientProformaService`, `QuickPurchaseService` and `BoardService`.
    - _Requirements: 15.1, 15.2, 15.3_

- [ ] 6. Author test-cases.md
  - [x] 6.1 Author test-cases.md
    - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature
      grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report
      template). API scenarios run against the Dockerised app; UI scenarios by a browser engine. Result
      artifacts are MD reports with tables.
    - _Requirements: 1 to 11, 14.1_

- [ ] 7. Checkpoint
  - [x] 7.1 Final checkpoint
    - All tests of 5.1 and 5.2 are green, `git status` is clean of strays in both repos, the mockup flow
      matches the screens, and the open items of the OVERVIEW row are closed.
    - _Requirements: 15.1 to 15.3_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "2.5", "2.7", "3.1", "3.2"] },
    { "id": 1, "tasks": ["1.3", "2.6", "2.8", "3.3"] },
    { "id": 2, "tasks": ["2.1", "2.3", "4.2", "4.3", "4.4", "4.5", "4.6", "4.8", "4.9", "4.10"] },
    { "id": 3, "tasks": ["2.2", "2.4", "2.9", "4.1", "4.7", "4.11", "4.13"] },
    { "id": 4, "tasks": ["4.12", "5.2"] },
    { "id": 5, "tasks": ["5.1", "6.1"] },
    { "id": 6, "tasks": ["7.1"] }
  ]
}
```
