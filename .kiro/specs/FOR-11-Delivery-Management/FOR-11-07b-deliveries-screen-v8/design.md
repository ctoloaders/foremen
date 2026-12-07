# Design Document: FOR-11-07b — Deliveries screens rebuild (v8, board v7)

## Overview

A frontend rebuild with a small additive backend. The screens take **composition and behaviour** from
`docs/mockups/deliveries-mockup-v8-full-flow.html` (tabs, drawers, dialogs, builder, material card) and
`docs/mockups/deliveries-mockup-v7-extras.html` (board), and **styling** from the project (Tailwind tokens,
`components/ui`, `components/data-table`, `lucide-react`). The FOR-11-07 logic layer (`features/delivery-chain`) is
reused; the old planner UI is deleted.

### Mockup-to-project mapping (styling rule)

| Mockup element | Project primitive |
|----------------|-------------------|
| `.tabs` segmented control | `Tabs` / `TabsList` / `TabsTrigger` (existing style of `DeliveriesSectionNav`) |
| `.stage` chips | `QuickSets` (Button `variant="outline"` / `default`, existing) |
| `.chip` colours `info/warn/ok/bad/dark/out/req` | `Badge` variants plus the existing status-colour map (`ChainStatusChip`) |
| `.btn`, `.btn.pri`, `.btn.ghost`, `.btn.sm` | `Button` `outline` / `default` / `ghost`, `size="sm"` |
| table `.tb`, header sort/funnel, `.summary`, `.pager`, `.cards` | `DataTable`, `DataTableHeader`, `DataTableToolbar`, `DataTablePagination`, `DataTableCards` |
| `.dr` drawer | `Sheet side="right"` (full screen below `md`) |
| `.modal`, `.modal.wide` | `Dialog` (wide = `max-w-6xl`, full screen below `md`) |
| confirmation | `AlertDialog` |
| `.kv` key-value block, `.lt` line table | `dl` grid and `Table` from `components/ui/table` |
| `.step` stepper | new `DocumentStepper` built from `Badge` and border tokens |
| `.kpi` tiles | new `KpiStrip` (`Card`-like `div` with `border`, `rounded-lg`, `text-muted-foreground` title) |
| emoji icons 🏠 🔔 📎 🚚 ✈ ⚙ ⟲ ⬇ | lucide `Home`, `Bell`, `Paperclip`, `Truck`, `Plane`, `SlidersHorizontal`, `RotateCcw`, `Download` |
| `.selbar` | existing `PositionSelectionBar` restyled to one line |
| `.toast` | `sonner` |

## Architecture

```mermaid
flowchart TB
  subgraph Shell
    NAV[Sidebar / Drawer / BottomNav: Deliveries, Delivery board]
    TOP[DeliveriesTopBar: ProjectSelector, NotificationBell]
  end
  subgraph Tabs["/deliveries* (v8)"]
    SEC[DeliveriesSectionNav] --> PUR[PurchasesTab]
    SEC --> PRO[ProformasTab]
    SEC --> REQ[RequestsTab]
    SEC --> SUP[SuppliesTab]
    SEC --> DEL[DeliveriesTab]
    PUR --> KPI[KpiStrip] & QS[QuickSets] & DT[DataTable] & SEL[SelectionBar]
  end
  subgraph Docs
    DD[DocumentDrawerHost ?proforma ?request ?order ?shipment]
    MC[MaterialCardHost ?position]
    DLG[ProformaCreateDialog, ProformaPaymentDialog, SupplyBuilderDialog, InvoiceDialog, PaySupplyDialog, ReturnDialog, NewDeliveryDialog, ConfirmRemoveDialog]
  end
  subgraph Board["/deliveries/board (v7)"]
    BP[DeliveryBoardPage] --> BC[BoardColumns: ToPurchaseGroups, SupplyGroups]
  end
  PUR & PRO & REQ & SUP & DEL & BC --> DD
  PUR & BC --> MC
  DD --> DLG
  DT -. fetchFn .-> API[(existing list endpoints + summaries)]
```

### Shared pieces (new, `features/delivery-chain`)

| Piece | Purpose |
|-------|---------|
| `components/DeliveriesLayout.tsx` | top bar (project selector, bell), section tabs, outlet; no heading |
| `components/KpiStrip.tsx` | four tiles from a summary query; tile click applies a filter |
| `components/DocumentDrawerHost.tsx` | reads `?proforma/?request/?order/?shipment`, renders `ProformaDrawer`, `RequestDrawer`, `SupplyDrawer`, `DeliveryDrawer` |
| `components/DocumentStepper.tsx` | supply path, five steps |
| `components/DocumentActions.tsx` | footer and overflow menu: role action, delete/cancel, create-from |
| `lib/removeRules.ts` | pure `removeActionOf(entity, state, role)` per Requirement 16 |
| `lib/createFromRules.ts` | pure `createFromActionsOf(entity, state, role)` per Requirement 17 |
| `lib/stageColumns.ts` | column ids per quick set (Requirement 5.3) |
| `hooks/useDeliveryProject.ts` | project selector state (URL + remembered per user) |
| `api/summaries.ts` | the four summary queries + the extended client-payments summary |

`removeRules` and `createFromRules` are finite tables; they are unit-tested exhaustively over every
(entity, state, role) tuple, which is cheaper and stronger than a property test here.

## Screens

### Purchases tab

- `PurchasesTab.tsx` replaces `PlannerTab`. `DataTable<PlannerRow>` with `entityKey 'delivery-items'`; columns are
  built from `stageColumns[stage]` over one column catalogue (`purchasesColumns.tsx`: material, work, room, qty,
  needBy, responsible, supplier, salePrice, approvalDecision, approvalSentAt, proforma, paymentStatus, dueDate,
  purchaseNet, request, supply, chain, carrier, window, shipmentStatus, deliveredAt, receivedBy, project).
- The `DataTable` column list changes with the stage; persisted filters are keyed by field, so a hidden column's
  filter stays in `state.filters` and is listed by the summary row (small extension of `DataTableToolbar`: show
  chips for filters whose column is not visible).
- `fetchFn` = existing `fetchPlannerRows` with `toPlannerFilter` plus `stage` (statuses from `STAGE_STATUSES`, slot
  via `materialMissing=true`) and the project. Counters and KPIs from `GET /planner/summary` with the same filter.
- Actions: `usePlannerRowActions` (extracted from `PlannerTab`) maps `deriveRowAction` kinds to dialogs; the
  "Analog" ghost button opens the existing variant/analog dialog (FOR-11-02).
- Selection: wrapper-owned `Map<number, PlannerRow>`, a synthetic first column, rule one project + one kind.

### Proformas, Requests, Supplies, Deliveries tabs

Each is `DataTable` + `KpiStrip` + `DocumentDrawerHost`, with a `fetchFn` adapter over the existing hook
(`useClientPayments`, `usePurchaseRequests`, `useExternalOrders`, `useShipments`). Columns per Requirements 7-10;
money columns behind `isMoneyPrivileged` (FINANCIER for supplies money). The row overflow menu (`DropdownMenu`)
holds delete/cancel and create-from; the primary action is a visible button.

### Drawers

| Drawer | Data | Content (v8 `openDoc`) |
|--------|------|-------------------------|
| `ProformaDrawer` | `useClientPayment(id)` (payments list from FOR-11-07) | header chip, kv, lines + delivery line, payments table, actions |
| `RequestDrawer` | request + `fetchPlannerRows({requestId})` | kv, positions with supply link and money columns, totals |
| `SupplyDrawer` | `useExternalOrder(id)` | kv incl. delivery "into cost" and extras proforma link, `DocumentStepper`, lines with cost and sale, actions |
| `DeliveryDrawer` | `useShipment(id)` | kv, positions, accept / remove / create-from |

### Board

`DeliveryBoardPage` keeps `useBoard` (positions) and adds `useExternalOrders` for group headers. Columns come from
`boardColumnOf`. `ToPurchaseGroups` groups by `(projectId, sellerId)`; `SupplyGroups` groups by `externalOrderId`,
header data from the order (number, total, seller, project, invoice, delivery, shipment tracking), action from
`supAction(order, role)` or the wait hint. FINANCIER: the page skips `useBoard` and builds the payment and later
columns from `useExternalOrders` lines (no position grant). Mobile: column pills (`ToggleGroup`-like Buttons) and a
bottom action bar.

### Dialogs

`ProformaCreateDialog` (new, wraps `ProformaDeliveryField`), `ProformaPaymentDialog` (reused), `SupplyBuilderDialog`
(reused; adds the distribution `Select`, the per-extra kind, footer totals per Requirement 11.7, the mobile single
column), `InvoiceDialog` (wraps `InvoiceStep`), `PaySupplyDialog` (wraps `PayOrderDialog`, adds "Return to buyer"),
`ReturnDialog`, `NewDeliveryDialog` (wraps the shipment form with `?order=` pre-fill), `ConfirmRemoveDialog`
(`AlertDialog`, optional reason).

### Create purchase dialog (Requirement 25)
- `CreatePurchaseDialog` (`features/purchase-planner/components/`), opened by `CreatePurchaseButton` in the
  Purchases toolbar actions (first bar on `/deliveries`, toolbar row on the project tab). Visible with
  `PURCHASE_POSITIONS` CREATE. Props: `defaultProjectId`, `lockProject`.
- Layout, mobile first, one column: project select; group list (collapsible, code order) → works → room chips
  (`work × room` cell); the chosen cell shows radio rows of its finishing consumption plus "From catalog" with the
  `MaterialPicker`; quantity (`NumberInput`, prefilled), unit label, need date (`<input type=date>`, prefilled from the
  group), submit "Create purchase".
- Data: `GET /api/purchase-positions/source-tree?projectId=` → `{ projectId, groups: [{ workCategoryId, name,
  needByDate, works: [{ workItemId, code, name, unitName, rooms: [{ roomId, name, volume, materials: [{
  estimateReferenceId, typeId, typeName, materialId, materialName, quantity, unitId, unitName }] }] }] }] }`.
  Built by `PurchaseSourceTreeService` from `EstimateMatrixAssembler` (same order and quantities as the estimate)
  and `ScheduledCategoryService` (need date). Read only.
- Submit: `POST /api/purchase-positions` with `kind=FINISHING`, `sourcingPath=AGREED`, `quantity`, `unitId`,
  `needByDate`, `workCategoryId`, and either `estimateReferenceId` (+ `plannedMaterialId` when the row has a concrete
  material) or `plannedMaterialId` from the catalog with `notes = "<work> · <room>"`.
- Backend change to create: `plannedMaterialId` is no longer `@NotNull`; `validateCreate` accepts it empty only with
  a finishing estimate row of the same project that has a finishing type (slot, as the FOR-11-06 sync creates).
  `PurchasePositionService.create` sets `estimateSourceKey = C:<estimateRowId>:<8 random chars>` on such a slot
  (unique per position, so duplicates are allowed); `EstimateSyncService` skips `C:` keys.

### Model choice round (Requirement 26)
- Backend:
  - `ApprovalRoundKind.MODEL_CHOICE`; `ApprovalRoundStatusMachine` exits `SUPERSEDED`, `WITHDRAWN`.
  - `PositionApprovalService.send`: a position without a planned material gets a `MODEL_CHOICE` round (no option,
    no price check) and moves to PROPOSED; others keep the PROPOSAL path.
  - `ApprovalActionRules`: `MODEL_CHOICE` is an open staff round (withdraw, deadline) but not a client decision
    round (no accept / reject); new `ClientAction.PICK_CATALOG` while a `MODEL_CHOICE` round is open.
  - Client item gets `typeId` / `typeName` (estimate row finishing type) in `ClientItemDto`.
  - `GET /api/position-approvals/client/positions/{id}/catalog?q=` → `[{ materialId, model, sku, producerName,
    photo, link, money }]` (8 % VAT money from the shop price; `null` money when the material has no price).
  - `POST /api/position-approvals/client/positions/{id}/suggest-material { materialId, comment }` → a
    `CLIENT_SUGGESTION` round with one option (material, indicative net); same stage and member checks as
    `suggest`; emits the existing `PositionSuggestionEvent`.
  - Staff approval DTO gets `materialTypeId` so the staff picker can filter by `type.id`.
  - The send dialog treats a position without a material as eligible without a price.
- Frontend:
  - `ClientPositionCard`: type name as title, model-choice hint, "Choose from our catalog" (`ClientCatalogDialog`),
    AI search prefilled with the type name, pending suggestions shown as "waiting for the manager".
  - `SuggestionsInbox`: shows the catalog material and the indicative price; "Propose from this" opens
    `ProposeAnalogDialog` with that material and net price.
  - `ChooseMaterialDialog`: picker filtered by the slot type, link import and AI search (existing
    `MaterialAiSearch`), net sale price; saves `plannedMaterialId` + `salePrice`.
  - `DecideOnBehalfDialog`: only "client buys it himself" on a `MODEL_CHOICE` round.

## Backend design

| Change | Where | Notes |
|--------|-------|-------|
| Request fields | request list assembler | one batched query per page: proforma via positions, manager name, `COUNT` without live line, money sums gated |
| Order fields | `ExternalOrderServiceModel` assembler | latest live shipment (reuse `PositionChainAssembler` query shape), `EXISTS` seller mismatch, request ids/numbers, extras count (`added_by_buyer`), sale net (sum of line positions' sale), extras proforma id |
| Chain fields | `PositionChainAssembler` | open round `sent_at`, proforma due date, shipment carrier code and ETA window, receipt date and author |
| Summaries | `PurchasePlannerController`, `PurchaseRequestController`, `ExternalOrderController`, `ShipmentController` | `GET .../summary` with the list filter parameters; same `@PermissionOperation(READ)`; aggregates in SQL |
| Changeset 399 | `external_orders.delivery_allocation`, `external_order_lines.delivery_share_excluded` | `DeliveryCostAllocator.allocate(total, lines, mode)`; EQUAL = total / eligible lines, last absorbs the remainder |
| Request delete guard | request service `delete` | 409 `error.purchaseRequest.hasLiveSupply`; unlink positions |
| Shipment delete | `ShipmentController` `DELETE /{id}`, changeset 400 (`SHIPMENTS` DELETE grant for BUYER, MANAGER; ADMIN bypasses) | allowed for `CREATED`, no receipts, no carrier events; positions back via the existing reversal |

All new DTO fields are nullable or default-valued and appended; no field is renamed.

## Error handling

| Case | Response | UI |
|------|----------|----|
| Request with live supply | 409 `error.purchaseRequest.hasLiveSupply` | toast, drawer keeps the request |
| Shipment not deletable | 409 `error.shipment.notDeletable` | toast suggests Cancel |
| Proforma cancel without reason | 400 existing | reason field required |
| Summary failure | 5xx | KPI strip shows "—" with a retry, the table still loads |

## i18n (PL / RU, main keys; the full list is produced in task 6.1)

| Key | RU | PL |
|-----|----|----|
| `nav.deliveryBoard` | Доска доставщика | Tablica dostawcy |
| `deliveryTable.projectAll` | Все проекты | Wszystkie projekty |
| `deliveryTable.resetView` | Сбросить вид | Resetuj widok |
| `deliveryTable.filters` | Фильтры | Filtry |
| `deliveryTable.col.material` | Материал | Materiał |
| `deliveryTable.col.work` | Работа | Praca |
| `deliveryTable.col.room` | Помещение | Pomieszczenie |
| `deliveryTable.col.qty` | Кол-во | Ilość |
| `deliveryTable.col.neededBy` | Нужно к | Potrzebne do |
| `deliveryTable.col.responsible` | Ответственный | Odpowiedzialny |
| `deliveryTable.col.supplier` | Поставщик | Dostawca |
| `deliveryTable.col.clientPrice` | Цена клиенту | Cena dla klienta |
| `deliveryTable.col.clientDecision` | Решение клиента | Decyzja klienta |
| `deliveryTable.col.sentOn` | Отправлено | Wysłano |
| `deliveryTable.col.dueDate` | Срок оплаты | Termin płatności |
| `deliveryTable.col.purchaseNet` | Закупка нетто | Zakup netto |
| `deliveryTable.col.saleNet` | Продажа нетто | Sprzedaż netto |
| `deliveryTable.col.purchaseVat` | НДС закупки | VAT zakupu |
| `deliveryTable.col.saleVat` | НДС продажи | VAT sprzedaży |
| `deliveryTable.col.saleLimit` | Лимит продажи | Limit sprzedaży |
| `deliveryTable.col.toPurchase` | К закупке | Do zakupu |
| `deliveryTable.col.extras` | Допы | Dodatki |
| `deliveryTable.col.statusDocs` | Статус и документы | Status i dokumenty |
| `deliveryTable.col.carrier` | Перевозчик | Przewoźnik |
| `deliveryTable.col.window` | Окно доставки | Okno dostawy |
| `deliveryTable.col.deliveredOn` | Доставлено | Dostarczono |
| `deliveryTable.col.receivedBy` | Принимающий | Odbierający |
| `deliveryTable.hint.proforma` | Отметьте утверждённые позиции, чтобы создать проформу. | Zaznacz zaakceptowane pozycje, aby utworzyć proformę. |
| `deliveryTable.hint.supply` | Отметьте позиции «У закупщика», чтобы собрать поставку (один проект). | Zaznacz pozycje „U kupca”, aby utworzyć dostawę towaru (jeden projekt). |
| `deliveryTable.selection` | Выбрано {{count}} | Wybrano {{count}} |
| `deliveryTable.clearSelection` | Снять выбор | Odznacz |
| `deliveryKpi.positions` | Позиций к закупке | Pozycji do zakupu |
| `deliveryKpi.waitingMyAction` | Ждут действия | Czekają na działanie |
| `deliveryKpi.readyForProforma` | К проформе | Do proformy |
| `deliveryKpi.delayed` | Задержка | Opóźnienie |
| `deliveryKpi.issued` | Выставлено | Wystawiono |
| `deliveryKpi.paid` | Оплачено | Opłacono |
| `deliveryKpi.toBePaid` | К оплате | Do zapłaty |
| `deliveryKpi.deliveryCharged` | Доставка в проформах | Dostawa w proformach |
| `deliveryKpi.margin` | Маржа | Marża |
| `deliveryKpi.withoutSupply` | Позиций без поставки | Pozycji bez dostawy |
| `deliveryKpi.paidWithoutDelivery` | Оплачено без доставки | Opłacone bez dostawy |
| `deliveryKpi.inTransit` | В пути | W drodze |
| `deliveryKpi.awaitingAcceptance` | Ждут приёмки | Czekają na odbiór |
| `deliveryDocs.delete` | Удалить | Usuń |
| `deliveryDocs.cancel` | Отменить | Anuluj |
| `deliveryDocs.confirmDelete` | Удалить {{doc}}? | Usunąć {{doc}}? |
| `deliveryDocs.effect.positionsAccepted` | Позиции останутся «Утверждено» | Pozycje pozostaną „Zaakceptowane” |
| `deliveryDocs.effect.positionsToPurchase` | Позиции вернутся в «К закупке» | Pozycje wrócą do „Do zakupu” |
| `deliveryDocs.effect.positionsWaitCarrier` | Позиции вернутся в «Ждёт перевозчика» | Pozycje wrócą do „Czeka na przewoźnika” |
| `deliveryDocs.notRemovable.payments` | Сначала отвяжите или аннулируйте платежи | Najpierw odepnij lub anuluj płatności |
| `deliveryDocs.createRequest` | Создать заявку | Utwórz zlecenie |
| `deliveryDocs.openRequest` | Открыть заявку | Otwórz zlecenie |
| `deliveryDocs.newProformaFrom` | Новая проформа из этих позиций | Nowa proforma z tych pozycji |
| `deliveryDocs.proformaForExtras` | Создать проформу на допы | Utwórz proformę na dodatki |
| `deliveryDocs.createDelivery` | Создать доставку | Utwórz dostawę |
| `deliveryDocs.newSupplyFrom` | Новая поставка из этих позиций | Nowa dostawa towaru z tych pozycji |
| `deliveryDocs.deliveryForRemainder` | Новая доставка на остаток | Nowa dostawa na resztę |
| `deliveryDocs.step.formed` | Формируется | W przygotowaniu |
| `deliveryDocs.step.waitingPayment` | Ожидает оплаты | Czeka na płatność |
| `deliveryDocs.step.paid` | Оплачена, создана доставка | Opłacona, utworzono dostawę |
| `deliveryDocs.step.inDelivery` | В доставке | W dostawie |
| `deliveryDocs.step.received` | Принята | Odebrana |
| `deliveryDocs.unmarkPaid` | Снять оплату | Cofnij płatność |
| `deliveryDocs.return` | Вернуть закупщику | Zwróć kupcowi |
| `deliveryBoard.column.TO_PURCHASE` | К закупке | Do zakupu |
| `deliveryBoard.column.SUPPLY_FORMING` | Поставка формируется | Dostawa w przygotowaniu |
| `deliveryBoard.column.WAITING_PAYMENT` | Ожидает оплаты | Czeka na płatność |
| `deliveryBoard.column.WAITING_CARRIER` | Ждёт перевозчика | Czeka na przewoźnika |
| `deliveryBoard.column.IN_DELIVERY` | В доставке | W dostawie |
| `deliveryBoard.column.PARTLY` | Частично принято | Częściowo odebrane |
| `deliveryBoard.column.RECEIVED` | Принято | Odebrane |
| `deliveryBoard.selectAll` | Выбрать всё | Zaznacz wszystko |
| `deliveryBoard.wait.invoiceNeeded` | Нужен счёт | Potrzebna faktura |
| `deliveryBoard.wait.invoiceAttached` | Счёт прикреплён | Faktura dołączona |
| `deliveryBoard.wait.financier` | Ждёт финансиста | Czeka na finansistę |
| `deliveryBoard.wait.carrier` | Ждёт данных перевозчика | Czeka na dane przewoźnika |
| `supplyBuilder.distribution.proportional` | пропорционально закупке | proporcjonalnie do zakupu |
| `supplyBuilder.distribution.equal` | поровну на позиции | po równo na pozycje |
| `supplyBuilder.kind.goods` | Товар | Towar |
| `supplyBuilder.kind.service` | Услуга | Usługa |
| `supplyBuilder.otherSuppliers` | У других поставщиков ({{count}}), поставщик изменится | U innych dostawców ({{count}}), dostawca zostanie zmieniony |

Backend messages (`messages.properties` / `messages_ru.properties`): `error.purchaseRequest.hasLiveSupply`,
`error.shipment.notDeletable`, `error.externalOrder.deliveryAllocation.invalid`.

## Testing strategy

| Layer | Tests |
|-------|-------|
| Pure frontend | `removeRules.test` and `createFromRules.test` (exhaustive tuples), `stageColumns.test`, `DocumentStepper.test` |
| Components | `PurchasesTab.test` (stage columns, hidden-column filter chips, actions per role, selection, hint, row click), tab tests per list, drawer content tests, `KpiStrip.test`, `ConfirmRemoveDialog.test`, board grouping and FINANCIER board tests, mobile card and filters tests |
| Backend | summaries (values per filter, money nulls), request/order/chain fields (fixtures, compatibility), `DeliveryCostAllocator` EQUAL and exclusion (property: shares sum to total, excluded lines get zero), request delete guard, shipment delete rules |
| i18n | parity test with the new groups |
| Manual | Requirement 23 browser comparison |
