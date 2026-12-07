# Implementation Plan: FOR-11-07b — Deliveries screens rebuild (v8, board v7)

## Overview

Rebuilds `/deliveries*` on `docs/mockups/deliveries-mockup-v8-full-flow.html` and `/deliveries/board` on
`docs/mockups/deliveries-mockup-v7-extras.html`. **Composition and behaviour from the mockups, styling from the
project** (Tailwind tokens, `components/ui`, `components/data-table`, `lucide-react`); never copy mockup CSS,
emoji icons or demo controls. Adds the session requirements (KPI strips, column set per quick set, request and
supply money, delete/cancel, create-from) and a small additive backend.

- **Before writing UI code for a task, open the mockup section the task cites and keep it beside the code.** A
  task is done only when its screen matches that section (composition, labels, actions, visibility) in the
  project style.
- **Two git repos:** frontend from `foremen-frontend/` (tool `cwd`), backend/spec from the root. Stage specific
  files, never force-push, commit only when asked; check `git status` in both repos at the end.
- **Migrations:** changesets **399** (delivery distribution mode) and **400** (shipment DELETE grant, only if
  missing), registered last in `changelog.xml` after 398.
- **Tests:** backend only affected classes with `--tests`, output to `/tmp/for-11-07b-test.log`, read the JUnit XML;
  frontend `vitest --run` on affected files. Never the full suite unless asked.
- **Single-writer files:** `changelog.xml` (1.3), `messages*.properties` (2.8), `pl.json`/`ru.json` (6.1),
  `router.tsx` / `route-permissions.ts` / `navigation.ts` / `BottomNav.tsx` / `Drawer.tsx` (3.1),
  `PurchasePlannerPage.tsx` (4.1), `DataTableToolbar.tsx` (3.4), `SupplyBuilderDialog.tsx` (5.4),
  `ExternalOrderServiceModel` assembler (2.2), request list assembler (2.1, then 2.6), `PositionChainAssembler`
  (2.3), `DeliveryCostAllocator` (2.5), `ShipmentController` (2.4, then 2.7).
- **No new ABAC resource, notification type, dictionary or position state.**

## Tasks

- [ ] 1. Database
  - [x] 1.1 Changeset `399-external-order-delivery-allocation.xml`
    - `external_orders.delivery_allocation VARCHAR(16) NOT NULL DEFAULT 'PROPORTIONAL'` with CHECK
      (`PROPORTIONAL`, `EQUAL`); `external_order_lines.delivery_share_excluded BOOLEAN NOT NULL DEFAULT FALSE`;
      `columnExists` preconditions with `MARK_RAN`.
    - _Requirements: 21.5_
  - [x] 1.2 Changeset `400-grant-shipments-delete.xml`
    - Verify the `SHIPMENTS` grants; if DELETE is missing for BUYER and MANAGER, seed it with `MARK_RAN` guards.
    - _Requirements: 21.7_
  - [x] 1.3 Register 399 and 400 in `changelog.xml` and validate on a clean database
    - _Requirements: 21.5, 21.7_

- [ ] 2. Backend (additive)
  - [x] 2.1 Request list fields
    - `proformaId`, `proformaNumber`, `managerName`, `toPurchaseCount`, and money-gated `saleLimitNet`,
      `plannedPurchaseNet`, `purchaseVat`, `saleNet`, `saleVat` on the request DTOs; one batched query per page;
      tests (fixtures, privileged vs not, compatibility).
    - _Requirements: 8.1, 21.1, 21.9_
  - [x] 2.2 External-order fields
    - `shipmentId`, `shipmentNumber`, `hasSellerChange`, `requestIds`, `requestNumbers`, `extrasCount`, `saleNet`
      (money-privileged and FINANCIER), `extrasProformaId`; tests.
    - _Requirements: 9.1, 9.3, 14.4, 21.2, 21.9_
  - [x] 2.3 Chain and planner-row fields
    - `PositionChainDto`: `approvalSentAt`, `proformaDueDate`, `shipmentCarrier`, `shipmentWindow`,
      `deliveredAt`, `receivedByName`; `PlannerRowDto`: `roomName`, `responsibleName` if absent; leak-guard test
      stays green; statement-count test.
    - _Requirements: 5.3, 21.3, 21.9_
  - [x] 2.4 Summary endpoints
    - `GET /api/purchase-positions/planner/summary` (stage counts + Purchases KPIs), `/api/purchase-requests/summary`,
      `/api/external-orders/summary`, `/api/shipments/summary`; extend `/api/client-payments/summary` with the
      Proformas KPIs if missing; same filters and ABAC as the lists; money `null` without visibility; tests.
    - _Requirements: 4.1 to 4.7, 5.2, 21.4_
  - [x] 2.5 Delivery distribution mode
    - `DeliveryCostAllocator` with `PROPORTIONAL` / `EQUAL` and excluded lines; `from-positions` and draft update
      accept `deliveryAllocation` and per-line `deliveryShareExcluded`; property test (shares sum to total, excluded
      get zero, EQUAL differs by at most one cent); pin test that omitted values keep today's result.
    - _Requirements: 11.5, 21.5_
  - [x] 2.6 Request delete guard
    - `DELETE /api/purchase-requests/{id}` refuses with 409 `error.purchaseRequest.hasLiveSupply`; otherwise
      unlinks positions without a status change; tests.
    - _Requirements: 16.1, 21.6_
  - [x] 2.7 Shipment delete
    - `DELETE /api/shipments/{id}` for `CREATED` without receipt rows and carrier events; 409
      `error.shipment.notDeletable` otherwise; positions back to `SUPPLIER_PAID`; tests.
    - _Requirements: 16.1, 21.7_
  - [x] 2.8 Messages and notification deep links
    - Add the three error keys to both properties files; update the deep links of Requirement 18.2 in the
      emitters; emitter tests.
    - _Requirements: 18.2, 21.6, 21.7_

- [ ] 3. Frontend foundation
  - [x] 3.1 Shell: layout, menu, routes
    - `DeliveriesLayout` (project selector, bell, section tabs, no heading); menu items Deliveries and Delivery
      board for MANAGER, ADMIN, BUYER, FINANCIER; board route guard accepts `PURCHASE_POSITIONS` READ or
      `EXTERNAL_ORDERS` READ; FINANCIER tabs Proformas and Supplies; nav tests. Mockup: v8 `renderShell`, top `.bar`.
    - _Requirements: 2.1 to 2.5, 14.9_
  - [x] 3.2 Pure rules and types
    - `removeRules.ts`, `createFromRules.ts`, `stageColumns.ts`; TS fields of tasks 2.1 to 2.5; exhaustive tests.
    - _Requirements: 5.3, 16.1, 17.1_
  - [x] 3.3 Shared components
    - `KpiStrip`, `DocumentStepper`, `DocumentActions` (primary + overflow menu), `ConfirmRemoveDialog`,
      `DocumentDrawerHost` with the URL parameters; tests. Mockup: v8 `.kpi` (v3), `steps`, `openDoc` footers.
    - _Requirements: 4.1, 4.8, 9.3, 16.2, 16.3, 17.2, 18.3_
  - [x] 3.4 `DataTable` extension for hidden-column filters
    - Summary row lists filters whose column is hidden by the current set, each with its clear button; tests.
    - _Requirements: 3.1, 5.3_

- [ ] 4. Tabs
  - [x] 4.1 Purchases tab
    - Delete the mount of `PlannerTab`/`SliceBar`/`PlannerToolbar`/`PlannerTable`/`PlannerGroupRow` from
      `PurchasePlannerPage`; mount `PurchasesTab` with the two bars, quick sets from `planner/summary`, KPI strip,
      column set per stage, `ChainCell`, the action table of R5.6 incl. "Analog", selection with hint and bar,
      row click to the material card, "＋ Supply" for BUYER; extract `usePlannerRowActions` first. Mockup: v8
      `renderTabs`, `TABS.items`, `rowAction`, `actionsHtml('items')`, `.selbar`.
    - _Requirements: 3.1 to 3.6, 4.2, 5.1 to 5.10_
  - [x] 4.2 Proforma creation dialog
    - `ProformaCreateDialog` with lines, editable extras price, delivery net and VAT, total, "Save draft" /
      "Create and issue". Mockup: v8 `mToPf`.
    - _Requirements: 6.1 to 6.4_
  - [x] 4.3 Proformas tab and drawer
    - `DataTable` (`delivery-proformas`), KPI strip, row actions, `ProformaDrawer`, payment dialog bank/cash,
      delete/cancel and create-from. Mockup: v8 `TABS.pf`, `openDoc` PF, `mPayPf`.
    - _Requirements: 4.3, 7.1 to 7.4, 16, 17_
  - [x] 4.4 Requests tab and drawer
    - `DataTable` (`delivery-requests`) with money columns, KPI strip, "Build supply", `RequestDrawer` with prices
      and VAT, delete and create-from. Mockup: v8 `TABS.req`, `openDoc` BR, v3 request drawer.
    - _Requirements: 4.4, 8.1 to 8.4, 16, 17_
  - [x] 4.5 Supplies tab and drawer
    - `DataTable` (`delivery-supplies`) with sale net, KPI strip, role actions, `SupplyDrawer` with stepper, cost and
      sale per line, Return, Unmark paid, delete/cancel and create-from. Mockup: v8 `TABS.sup`, `openDoc` SP,
      `supAction`, v7 Supplies table.
    - _Requirements: 4.5, 9.1 to 9.4, 16, 17_
  - [x] 4.6 Deliveries tab and drawer
    - `DataTable` (`delivery-shipments`), KPI strip, "Waiting for carrier" quick set, Accept, `DeliveryDrawer`,
      delete/cancel and create-from (remainder). Mockup: v8 `TABS.dl`, `openDoc` DL.
    - _Requirements: 4.6, 10.1 to 10.4, 16, 17_
  - [x] 4.7 Mobile rendering of all tabs
    - Cards, "Filters (n)" panel, KPI 2x2, horizontal quick sets, sticky selection bar, full-screen sheets. Mockup:
      v8 Mobile mode.
    - _Requirements: 3.2, 4.1, 5.2_

- [ ] 5. Dialogs, material card, board
  - [x] 5.1 Invoice, supply payment, return dialogs
    - Mockup: v8 `mInvoice`, `mPaySup`, `mReturn`.
    - _Requirements: 12.1 to 12.4_
  - [x] 5.2 New delivery dialog
    - Mockup: v8 `mCarrier`; pre-ticked remainder lines; also used by "New delivery for the remainder".
    - _Requirements: 13.1, 17.1_
  - [x] 5.3 Material card completion
    - Header with picture and manufacturer, price table with margin (view by the token's role, no switch), documents, both
      histories, footer actions incl. analog and create-from; open from rows, cards and `?position=`. Mockup: v8
      `openMat`.
    - _Requirements: 15.1 to 15.6_
  - [x] 5.4 Supply builder completion
    - Project and supplier selects, request filter, "At {supplier}" / "other suppliers" groups, select all, lines
      with qty, purchase, limit chip, cost with share, delivery block with distribution mode, extras with kind,
      footer totals, two buttons, retry of failed extras, mobile single column. Mockup: v8 `drawBuilder`, v7
      builder.
    - _Requirements: 11.1 to 11.9_
  - [x] 5.5 Delivery board (v7)
    - Toolbar, seven columns, To purchase groups with "Select all" / "Supply", supply groups with header data,
      role action and wait hints, card badges and material card, selection bar, request and delivery drawers,
      group menu delete/cancel, FINANCIER columns from external orders with Pay/Return, mobile pills and bottom
      bar. Mockup: v7 `renderBoard`, `COLS`, `supAction`, `waitHint`, `selwrap`, Mobile section.
    - _Requirements: 14.1 to 14.10, 16.1_

- [ ] 6. i18n and cleanup
  - [x] 6.1 i18n keys
    - All keys of the design table plus every new text found in the components, PL and RU; parity test.
    - _Requirements: 19.1_
  - [x] 6.2 Delete old components
    - Delete `PlannerTab`, `PlannerTable`, `PlannerToolbar`, `SliceBar`, `PlannerGroupRow`; remove the old table
      markup of `ClientPaymentsTable`, `RequestsPage`, `ExternalOrderList`, `ShipmentTable`, the `WaitingForCarrier`
      banner and the old board layout; move surviving tests; grep check; remove orphan i18n keys.
    - _Requirements: 19.2, 20.1 to 20.3_

- [ ] 7. Regression
  - [x] 7.1 Frontend regression
    - `delivery-chain`, `purchase-planner`, `client-payments`, `external-orders`, `shipments`, `app/layout`,
      `app/__tests__/deliveries-routes`, `components/data-table`, i18n parity.
    - _Requirements: 24.1, 24.2_
  - [x] 7.2 Backend regression
    - New tests of tasks 2.x plus existing classes covering `DeliveryCostAllocator`, `QuickPurchaseService`,
      `ExternalOrderLifecycleService`, `ShipmentService`, the request service, `PositionChainAssemblerIT`.
    - _Requirements: 24.1_

- [ ] 8. Author test-cases.md
  - [x] 8.1 Author test-cases.md
    - Update `test-cases.md` per `.kiro/steering/test-cases.md`: browser scenarios per tab, role and width, API
      scenarios for Requirement 21, repeatability, regression group, report template, mockup checklist.
    - _Requirements: 22.1_

- [ ] 9. Final visual verification
  - [x] 9.1 Browser comparison with the mockups
    - Docker stack up; MANAGER, BUYER, FINANCIER at desktop and 360 px; every tab, drawer, dialog and the board
      against v8 / v7; fix every mismatch; record the checklist and the grep output.
    - _Requirements: 1.3, 23.1 to 23.3_

- [ ] 10. Create purchase dialog
  - [x] 10.1 Backend: source tree and slot create
    - `PurchaseSourceTreeService` + `GET /api/purchase-positions/source-tree` (CREATE grant, project scope);
      `plannedMaterialId` optional on create only with a finishing estimate row of the project; unit and
      integration tests.
    - _Requirements: 25.5, 25.6, 25.10_
  - [x] 10.2 Frontend: dialog and button
    - `CreatePurchaseDialog`, `CreatePurchaseButton`, API + hook, wiring in `PurchasesTab` (locked project on the
      project tab, filter project on `/deliveries`), PL/RU keys, component tests.
    - _Requirements: 25.1 to 25.4, 25.7 to 25.9, 25.11_
  - [x] 10.3 Test cases
    - Add the "Create purchase" group and API rows to `test-cases.md`.
    - _Requirements: 25.1 to 25.11_
  - [x] 10.4 Browser check
    - Rebuild and restart the stack; as MANAGER create a slot from consumption and a position from the catalog on
      `/deliveries` and `/projects/2/positionApprovals`; check PLANNED, need date and the approval actions.
    - _Requirements: 25.1 to 25.10_
- [ ] 11. Model choice approval
  - [x] 11.1 Backend: model choice round, client catalog and catalog suggestion
    - `MODEL_CHOICE` kind, send without material, action rules, client item type, catalog and suggest-material
      endpoints; unit and integration tests.
    - _Requirements: 26.1 to 26.5, 26.7, 26.10_
  - [x] 11.2 Frontend: client card, catalog dialog, staff dialogs
    - Client card and `ClientCatalogDialog`; inbox and analog prefill; choose-material with type filter and sale
      price; on-behalf for `MODEL_CHOICE`; PL/RU keys; component tests.
    - _Requirements: 26.3, 26.4, 26.6 to 26.9, 26.11_
  - [x] 11.3 Test cases
    - Add the model choice group and API rows to `test-cases.md`.
    - _Requirements: 26.1 to 26.11_
  - [x] 11.4 Browser check
    - Rebuild; MANAGER sends a slot, CLIENT picks from the catalog and suggests a link, MANAGER proposes from the
      suggestion, CLIENT accepts; MANAGER chooses a material with a price before sending.
    - _Requirements: 26.1 to 26.9_
## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "2.1", "2.2", "2.3", "3.2"] },
    { "id": 1, "tasks": ["1.3", "2.4", "2.5", "2.6", "3.1", "3.3", "3.4", "4.2"] },
    { "id": 2, "tasks": ["2.7", "4.1", "5.1", "5.2", "5.3", "5.4"] },
    { "id": 3, "tasks": ["2.8", "4.3", "4.4", "4.5", "4.6", "5.5"] },
    { "id": 4, "tasks": ["4.7"] },
    { "id": 5, "tasks": ["6.1"] },
    { "id": 6, "tasks": ["6.2"] },
    { "id": 7, "tasks": ["7.1", "7.2", "8.1"] },
    { "id": 8, "tasks": ["9.1"] },
    { "id": 9, "tasks": ["10.1"] },
    { "id": 10, "tasks": ["10.2", "10.3"] },
    { "id": 11, "tasks": ["10.4"] },
    { "id": 12, "tasks": ["11.1"] },
    { "id": 13, "tasks": ["11.2", "11.3"] },
    { "id": 14, "tasks": ["11.4"] }
  ]
}
```
