# Design Document: FOR-11-07 — Delivery management improvements

## Overview

FOR-11-07 is a **frontend-led** change. The server already owns every state transition of the chain
(position machine, proforma, external order, shipment, receipt). The design therefore adds:

1. a **pure derivation layer** on the client (`deriveChainStatus`, `deriveRowAction`, `boardColumnOf`) fed by one
   additive read object `chain` (Requirement 13.4);
2. a **supply builder** and a **proforma payment dialog** that call **existing endpoints** (plus two additive
   request maps and one new cash-payment endpoint pair);
3. navigation changes (board becomes a menu item; section tabs relabelled; a Requests tab);
4. two small backend extensions: **proforma delivery charge** and **proforma cash payment**.

Reference mockup: `docs/mockups/deliveries-mockup-v8-full-flow.html` (fully clickable, both screens).

```mermaid
flowchart TD
    subgraph Manager screen: Purchases tab
      P[Row: chain status + one action] -->|Choose material / analog| AP[existing approval rounds FOR-11-02]
      P -->|Add to proforma| PF[Proforma dialog + delivery charge]
      PF --> PAY[Payment dialog: bank link or cash]
    end
    PAY -->|proforma PAID| REL[ProformaReleaseService CLIENT_PAID to WITH_BUYER]
    REL --> RQ[PurchaseRequest released to buyer]
    subgraph Buyer screen: Delivery board
      RQ --> CARD[Cards in To purchase, grouped by project and supplier]
      CARD --> SB[Supply builder]
      SB -->|from-positions + header delivery cost| EO[ExternalOrder DRAFT]
      SB -->|buyer-added with externalOrderId| EX[Extra positions client_unpaid]
      EO --> INV[Invoice or reference, Send for payment]
    end
    EX -.manager prices.-> PF
    INV --> FIN[Financier: Supplies tab, Pay: ledger or by hand]
    FIN -->|PAID: SUPPLIER_PAID| WC[Waiting for carrier]
    WC --> SH[Shipment form pre-filled: carrier + tracking]
    SH --> IT[IN_DELIVERY then receipt FOR-11-05]
```

## Architecture

### Reuse map

| Need | Reused as is | Extended |
|------|--------------|----------|
| Tables, per-column filters, persistence, mobile cards | `components/data-table` (`useLocalStoragePersistence`) | none |
| Board, planner, selection, quick purchase | `features/purchase-planner`, `QuickPurchaseDialog`, `PositionSelectionBar` | board mounted at a new route; chain column |
| Approval rounds, analog | FOR-11-02 | none |
| Proforma create / issue / pdf / bank link | `ClientProformaService`, `ProformaIssueService`, `ProformaPdfService`, `BankLinkService` | delivery charge, cash payments |
| External order create/send/pay | `QuickPurchaseService`, `ExternalOrderLifecycleService`, `DeliveryCostAllocator` | two optional maps |
| Extras | `BuyerAddedPositionService` (`externalOrderId`, `salePrice`) | none |
| Shipment form with `?new=1&order=` | FOR-11-06 R11.3 | quick set |
| Notifications | `ProformaOrderNotificationEmitter`, `GoodsReceiptNotificationEmitter` pattern | deep links only |

### Frontend module `features/delivery-chain`

```
features/delivery-chain/
  lib/chainStatus.ts        deriveChainStatus(row)         -> ChainStatus
  lib/rowAction.ts          deriveRowAction(row, roleCode) -> RowAction | null
  lib/boardColumn.ts        boardColumnOf(card)            -> BoardColumnId
  lib/costPreview.ts        previewCost(lines, deliveryNet) (mirrors DeliveryCostAllocator, advisory)
  lib/stageSets.ts          stage chips -> chain status groups, counters
  components/ChainStatusChip.tsx, RowActionButton.tsx, QuickSets.tsx
  components/SupplyBuilder/ (SupplyBuilderDialog, PositionPicker, LinesPane, DeliveryCostBlock, ExtrasBlock)
  components/MaterialCard/ (MaterialCardDrawer, CardHeader, PriceTable, ApprovalHistory, AnalogHistory, CardActions)
  components/ProformaPaymentDialog.tsx, ProformaDeliveryField.tsx
  pages/RequestsPage.tsx
  api/ (queryKeys, hooks: useCreateSupply, useAddExtras, useProformaCashPayment, useRequests, useMaterialCard)
```

Minimal edits elsewhere: `PurchasePlannerPage` (remove inner `board` tab, keep the component), a new
`DeliveryBoardPage` that mounts the existing `BoardTab`, `DeliveriesSectionNav` (labels, Requests tab),
`navigation.ts` / `BottomNav` / `Drawer`, `route-permissions.ts`, `router.tsx`, `PlannerDataRow` (chain cell +
action button), `BoardCard`/`BoardColumn` (supply grouping), `ShipmentsPage` (quick set).

### Chain status (pure)

`deriveChainStatus(row)` inspects `row.status` (position status), `row.chain` and the `slot` flag:

```ts
type ChainStatus =
  | 'REQUIREMENT' | 'PLANNED' | 'WAITING_CLIENT' | 'ANALOG_WAITING_CLIENT' | 'ACCEPTED'
  | 'WAITING_PAYMENT' | 'AT_BUYER' | 'SUPPLY_FORMING' | 'WAITING_SUPPLIER_PAYMENT'
  | 'WAITING_CARRIER' | 'IN_TRANSIT' | 'DELAYED' | 'DELIVERED_UNPAID' | 'PARTLY_RECEIVED' | 'RECEIVED'
```

Decision order (first match wins): slot -> REQUIREMENT; `RECEIVED` and `clientUnpaid` -> DELIVERED_UNPAID;
`RECEIVED` -> RECEIVED; `PARTIALLY_RECEIVED` -> PARTLY_RECEIVED (or DELIVERED_UNPAID); `IN_DELIVERY` ->
DELAYED if `chain.shipmentStatus = EXCEPTION` or late, else IN_TRANSIT; `SUPPLIER_PAID` -> WAITING_CARRIER;
`ORDERED` -> WAITING_SUPPLIER_PAYMENT; `WITH_BUYER`/`CLIENT_PAID` with `chain.externalOrderStatus = DRAFT` ->
SUPPLY_FORMING, else AT_BUYER; `IN_PROFORMA` -> WAITING_PAYMENT; `PROPOSED` -> ANALOG_WAITING_CLIENT when
`chain.approvalRoundKind = ANALOG`, else WAITING_CLIENT; `ACCEPTED` -> ACCEPTED; `PLANNED` -> PLANNED.

`deriveRowAction(row, role)` is a table lookup over `(ChainStatus, role)` returning `{ kind, target }` where
`kind` is one of `chooseMaterial | sendApproval | remind | addToProforma | markPayment | addToSupply |
openSupply | createDelivery | openDelivery | contact | accept | none`. It never calls the network.
**Property tests:** (a) every `(position status, chain)` combination in the cross product maps to exactly one
ChainStatus; (b) an action is never returned for a role lacking the target's ABAC resource; (c) status order
is monotone along the happy path.

### Board column mapping

`boardColumnOf(card)`: `WITH_BUYER` + no draft order -> `TO_PURCHASE`; `WITH_BUYER` + `DRAFT` -> `SUPPLY_FORMING`;
`ORDERED` -> `WAITING_PAYMENT`; `SUPPLIER_PAID` -> `WAITING_CARRIER`; `IN_DELIVERY` -> `IN_DELIVERY`;
`PARTIALLY_RECEIVED` -> `PARTLY_RECEIVED`; `RECEIVED` -> `RECEIVED`. The server still returns six status columns
(`BoardService` unchanged); the client **splits `WITH_BUYER` in two** using `chain.externalOrderStatus`, so the
server contract stays compatible. Column counts and "load more" for the split column use the loaded page and
the server count of `WITH_BUYER`; the split column shows the count of its loaded cards plus a "more" button
that continues the `WITH_BUYER` paging (documented limitation, covered by a test).

### Material card

`MaterialCardDrawer` is mounted once per page (planner, board, requests drawer) and driven by the URL parameter
`position`. Row opening uses a single delegated rule: the row/card root has `role="button"`, `tabIndex=0`, an
`onClick` that ignores events whose target is inside `button, a, input, select, label, [data-no-card]`
(`isInteractiveTarget(e.target)` in `lib/cardClick.ts`, unit tested) and an `onKeyDown` for Enter. The existing
row action button, checkbox and links therefore need no change except the `data-no-card` marker on custom
controls.

`useMaterialCard(positionId)` composes four independent queries (each with its own query key and error state):

| Section | Source (verified in task 4.13) |
|---------|--------------------------------|
| Header, picture, manufacturer, seller | position detail with its material (`material.photo`, `producerName`, seller) |
| Prices and margin | the position `money` fields (sale, planned and actual purchase, `deliveryCostShare`) and the FOR-11-01 margin helper already used by the planner row |
| Approval history | FOR-11-02 approval rounds of the position (staff view) |
| Analog-search history | FOR-11-00 position variants history (suggestions and replaced variants) |

`PriceTable` derives per-unit values as `total / quantity` and the cost/margin flags
("by plan" / "forecast") from `actualPurchasePrice == null`. The "As client" switch is a local state that skips
rendering of purchase-side sections; it is **not** an access rule and is covered by a test asserting that the
CLIENT role never reaches the component (route and ABAC guard) and that no CLIENT DTO contains the money fields.
`CardActions` reuses `deriveRowAction` and the same dialog openers as the row, plus the secondary actions
(analog dialog, material picker, open supply, open delivery) so no new write path exists. The drawer is
`Sheet` based, full-screen below the mobile breakpoint.

### Supply builder

State machine of the dialog (client only): `SELECT -> LINES -> EXTRAS -> INVOICE -> DONE`.

1. **SELECT/LINES:** candidates are `WITH_BUYER` positions of the project not on a live order (existing
   `GET` planner/board query with `project` and `status`); `request` filter uses `chain.requestId`.
2. **Create:** `POST /api/external-orders/from-positions` with `positionIds`, `sellerId` (the chosen seller),
   `sellerByPosition` for reassigned ones, `quantityByPosition`, `purchaseNetByPosition`,
   `acknowledgedPositionIds`, and `header { deliveryCostNet, deliveryVatRateId, referenceNumber?, dates }`.
3. **Extras:** for each extra row `POST /api/purchase-positions/buyer-added { externalOrderId, plannedMaterialId,
   quantity, plannedPurchasePrice, salePrice }`. A service-kind extra uses a material of kind "service/other"
   from the project materials dictionary (quick-create inline, FOR-11-06 R5); no new kind is added.
4. **Invoice:** `PUT /api/external-orders/{id}/documents` (after the existing upload) or `PUT /{id}` with the
   reference number, optional `PUT /{id}/payment-link`; then `POST /{id}/send`.

Failure handling: the orchestrator is a small state object `useSupplyBuilder` with per-step status
(`idle | pending | ok | error`); a failed extra is kept in the list with its message and a **Retry failed**
button. The created order id is stored, so retries never call `from-positions` again.

**Cost preview** (`previewCost`): `share_i = deliveryNet * purchaseNet_i / sum(purchaseNet)` with the same
rounding as `DeliveryCostAllocator` (last line absorbs the remainder). A parity test compares it with fixtures
generated from the backend allocator.

### Proforma payment dialog

`ProformaPaymentDialog` reads `GET /api/client-payments/{id}` (payments list) and offers tab "Bank" (existing
suggested-transactions list and `POST` link, `PROFORMA_PAYMENT`) and tab "Cash" (`POST
/api/client-payments/{id}/cash-payments`). After success the proforma query and the planner/board queries
are invalidated; the chain statuses update through the existing refetch.

### Navigation and redirects

`router.tsx`: `/deliveries/board` -> `DeliveryBoardPage`; `/deliveries/requests` -> `RequestsPage`. A
`LegacyBoardRedirect` handles `/deliveries?tab=board&project=&request=`. `usePlannerUrlState` stops accepting
`tab=board` (resolves to `planner`) so the planner never mounts the board twice.

### Table state

Each page passes `entityKey` to `DataTable`/`useDataTable` (persisted at `foremen:table:{entityKey}`).
Stage chips write the URL param `stage` and mirror it into the per-user remembered state
(`foremen:ui:delivery-stage`). "Reset view" dispatches `CLEAR_ALL` and removes the key.

## Backend design

### Changeset 397 — proforma delivery charge

```sql
ALTER TABLE client_proformas ADD COLUMN delivery_net NUMERIC(14,2);
ALTER TABLE client_proformas ADD COLUMN delivery_vat_rate_id BIGINT REFERENCES vat_rates(id);
ALTER TABLE client_proformas ADD CONSTRAINT chk_client_proformas_delivery_net CHECK (delivery_net IS NULL OR delivery_net >= 0);
```

Guarded with `onFail="MARK_RAN"` column-exists preconditions. `ClientProformaService.create/update` read
`deliveryNet`/`deliveryVatRateId`; `ProformaTotalsCalculator` adds the delivery net and VAT to the totals;
`ProformaIssueService` freezes them into a new line snapshot field of the issued document (a frozen
"delivery" line, no position link); `ProformaPdfService` prints it. `PositionPriceVisibility` is unaffected
(the charge is not a position field). CLIENT sees the line on the proforma card because it is client revenue.

### Changeset 398 — cash payments

```sql
CREATE TABLE client_proforma_cash_payments (
  id BIGSERIAL PRIMARY KEY,
  proforma_id BIGINT NOT NULL REFERENCES client_proformas(client_payment_id) ON DELETE RESTRICT,
  amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
  paid_on DATE NOT NULL,
  received_by_user_id BIGINT REFERENCES users(id),
  note VARCHAR(500),
  voided BOOLEAN NOT NULL DEFAULT FALSE,
  void_reason VARCHAR(500), voided_by BIGINT REFERENCES users(id), voided_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(), created_by BIGINT REFERENCES users(id)
);
CREATE INDEX idx_cash_payments_proforma ON client_proforma_cash_payments(proforma_id);
```

(The FK target column name follows the actual `client_proformas` key; verified in task 1.1.)

`ProformaCashPaymentService` (new): `add(proformaId, input)` validates status `ISSUED|PARTIALLY_PAID`, amount <=
remaining, `paidOn` not in the future; `void(cashId, reason)` validates reason, sets the void columns. Both
call `ProformaPaymentRecompute.recompute(proformaId)`, extracted from `BankLinkService.onLinkChanged` as a
shared entry point that locks the proforma row, computes `paid = SUM(link amounts) + SUM(non-void cash)`,
derives the status and fires `ProformaPaidEvent` on the transition to `PAID` (release as before).
Audit: `AuditService` records add/void. Controller methods are added to `ClientPaymentController`
(`CLIENT_PAYMENTS` UPDATE, kind MATERIALS only; WORKS returns the existing `requireMaterialsWrite` error).
No new resource and no dataset: the table is a child of the proforma (checklist not triggered).

### Quick-purchase maps

`FromPositionsRequest` gets `Map<Long,BigDecimal> quantityByPosition`, `Map<Long,BigDecimal>
purchaseNetByPosition` (both nullable). `QuickPurchaseService.createOrders` applies them when building lines;
validation `quantity <= remaining`; a position partly ordered stays `WITH_BUYER` (existing remaining logic).

### Chain read model

`PositionChainAssembler` (service, read-only) takes the page's position ids and resolves, with **one query per
relation** (proforma lines, request positions, external order lines, shipment lines, open approval rounds),
a `PositionChainDto` per position, choosing the **latest live** document of each type. It is attached to
`PlannerRowDto` and `BoardCardDto` as a nullable field. No money field; excluded from CLIENT DTOs. A reflection
guard test fails when the class gains a money field or when a CLIENT DTO references it.

## Data models (summary)

```java
record PositionChainDto(Long proformaId, String proformaNumber, String proformaStatus,
  Long requestId, String requestNumber, Long externalOrderId, String externalOrderNumber,
  String externalOrderStatus, Long shipmentId, String shipmentNumber, String shipmentStatus,
  String approvalRoundKind) {}
record ProformaCashPaymentRequest(BigDecimal amount, LocalDate paidOn, Long receivedByUserId, String note) {}
record VoidCashPaymentRequest(@NotBlank @Size(max=500) String reason) {}
```

## Error handling

| Case | Response / message key |
|------|------------------------|
| Cash above remaining | 409 `error.proforma.cash.exceedsRemaining` |
| Cash on a non-issued proforma | 409 `error.proforma.cash.notIssued` |
| Void without reason | 400 `error.proforma.cash.voidReason` |
| Quantity above remaining in `from-positions` | 409 `error.quickPurchase.quantityExceeds` |
| Negative delivery charge | 400 (bean validation) `error.proforma.deliveryNegative` |
| Failed extra after the order exists | UI keeps the order, shows the failed row, retry |

Messages are added to `messages.properties` and `messages_ru.properties`; the frontend maps keys through the
existing error resolver.

## Notifications

No new type. Deep links changed as in Requirement 11.2: `ProformaOrderNotificationEmitter` changes the
`releasedToBuyer` link (and keeps the others), `ExternalOrder*` links already follow FOR-11-06. The frontend
deep-link resolver gets the `/deliveries/board` route.

## Frontend i18n (PL / RU parity; keys added to `pl.json` and `ru.json`)

| Key | PL | RU |
|-----|----|----|
| `nav.deliveryBoard` | Tablica dostawcy | Доска доставщика |
| `deliveries.sections.purchases` | Zakupy | Закупки |
| `deliveries.sections.proformas` | Proformy | Проформы |
| `deliveries.sections.requests` | Zlecenia | Заявки |
| `deliveries.sections.supplies` | Dostawy towaru | Поставки |
| `deliveries.sections.deliveries` | Dostawy | Доставки |
| `deliveryChain.status.REQUIREMENT` | Wymaganie | Требование |
| `deliveryChain.status.WAITING_CLIENT` | Czeka na klienta | Ждёт клиента |
| `deliveryChain.status.ANALOG_WAITING_CLIENT` | Zamiennik czeka na klienta | Аналог ждёт клиента |
| `deliveryChain.status.ACCEPTED` | Zaakceptowano | Утверждено |
| `deliveryChain.status.WAITING_PAYMENT` | Czeka na płatność | Ждёт оплаты |
| `deliveryChain.status.AT_BUYER` | U kupca: do zakupu | У закупщика: к закупке |
| `deliveryChain.status.SUPPLY_FORMING` | Dostawa w przygotowaniu | Поставка формируется |
| `deliveryChain.status.WAITING_SUPPLIER_PAYMENT` | Czeka na płatność dostawcy | Ждёт оплаты поставщику |
| `deliveryChain.status.WAITING_CARRIER` | Czeka na przewoźnika | Ждёт перевозчика |
| `deliveryChain.status.IN_TRANSIT` | W drodze | В пути |
| `deliveryChain.status.DELAYED` | Opóźnienie | Задержка |
| `deliveryChain.status.DELIVERED_UNPAID` | Dostarczono, nieopłacone | Доставлено, не оплачено |
| `deliveryChain.action.chooseMaterial` | Wybierz materiał | Выбрать материал |
| `deliveryChain.action.addToProforma` | Do proformy | В проформу |
| `deliveryChain.action.markPayment` | Zaznacz płatność | Отметить оплату |
| `deliveryChain.action.addToSupply` | Do dostawy | В поставку |
| `deliveryChain.action.createDelivery` | Wprowadź przewoźnika | Внести перевозчика |
| `supplyBuilder.title` | Nowa dostawa towaru | Новая поставка |
| `supplyBuilder.deliveryCost` | Koszt dostawy (do kosztu własnego) | Стоимость доставки (в себестоимость) |
| `supplyBuilder.extras` | Dodatkowe zakupy (nowa proforma dla klienta) | Доп. закупки (новая проформа клиенту) |
| `supplyBuilder.supplierChanged` | Zmieniono dostawcę | Поставщик изменён |
| `supplyBuilder.createAndInvoice` | Utwórz i dodaj fakturę | Создать и прикрепить счёт |
| `proformaPayment.cash` | Gotówka | Наличные |
| `proformaPayment.bank` | Przelew bankowy | Банковская проводка |
| `proformaPayment.deliveryCharge` | Koszt dostawy dla klienta | Стоимость доставки клиенту |
| `deliveryBoard.column.TO_PURCHASE` | Do zakupu | К закупке |
| `deliveryBoard.column.SUPPLY_FORMING` | Dostawa w przygotowaniu | Поставка формируется |
| `deliveryBoard.column.WAITING_PAYMENT` | Czeka na płatność | Ожидает оплаты |
| `deliveryBoard.column.WAITING_CARRIER` | Czeka na przewoźnika | Ждёт перевозчика |
| `materialCard.title` | Karta materiału | Карточка материала |
| `materialCard.manufacturer` | Producent | Производитель |
| `materialCard.noMaterial` | Materiał nie wybrany | Материал не выбран |
| `materialCard.prices` | Ceny | Цены |
| `materialCard.price.client` | Cena dla klienta | Цена клиенту |
| `materialCard.price.planned` | Zakup planowany | Закупка плановая |
| `materialCard.price.actual` | Zakup faktyczny | Закупка фактическая |
| `materialCard.price.delivery` | Udział dostawy | Доля доставки |
| `materialCard.price.cost` | Koszt własny | Себестоимость |
| `materialCard.price.margin` | Marża | Маржа |
| `materialCard.byPlan` / `materialCard.forecast` | wg planu / prognoza | по плану / прогноз |
| `materialCard.viewAsClient` | Jako klient | Как клиент |
| `materialCard.approvals` | Historia uzgodnień | История согласований |
| `materialCard.analogs` | Historia wyszukiwania zamienników | История поиска аналогов |
| `materialCard.empty.approvals` | Brak uzgodnień | Согласований ещё не было |
| `materialCard.empty.analogs` | Nie szukano zamienników | Поиск аналогов не проводился |
| `materialCard.noActions` | Brak akcji dla Twojej roli | Для вашей роли действий нет |

The full key list is generated during task 12.1 from the components; parity is enforced by the existing i18n
parity test (extended with the new groups).

## Testing strategy

| Layer | Tests |
|-------|-------|
| Pure frontend | `chainStatus.test`, `rowAction.test`, `boardColumn.test`, `costPreview.parity.test`, property tests (fast-check) over the status cross product |
| Frontend components | `MaterialCard.test` (open by name/row/Enter, button/checkbox/link do not open, sections fail independently, client preview hides purchase data, deep link), `SupplyBuilder.test` (select, reassign, partial, extras failure retry), `ProformaPaymentDialog.test`, `DeliveryBoardPage.test`, nav and redirect tests, `RequestsPage.test` |
| Backend unit | `ProformaTotalsCalculatorTest` (delivery), `ProformaCashPaymentServiceTest`, `ProformaPaymentRecomputePropertyTest` (bank + cash sum, status), `QuickPurchaseServiceTest` (maps) |
| Backend integration | `ClientPaymentCashPaymentIT`, `ProformaDeliveryChargePdfIT`, `FromPositionsMapsIT`, `PositionChainAssemblerIT` (no N+1 statement count), `ChainLeakGuardTest` |
| Regression | existing FOR-11-03/04/05/06 test classes listed in the tasks |
| E2E | `test-cases.md` (Russian) scenarios against the Docker stack |

## Correctness properties

1. **Totals:** `total_net = sum(line nets) + delivery_net`; VAT similarly (property over random lines and rates).
2. **Paid sum:** `paid = bank + cash(non-void)`; status is `PAID` iff `paid >= total_gross`; voiding never
   un-releases positions.
3. **Cost share:** `sum(deliveryCostShare over lines) = deliveryCostNet` (existing property, now exercised through
   the new maps).
4. **Chain status totality and uniqueness** (frontend property).
5. **No money in CLIENT:** the chain object and the new proforma delivery field never appear in a CLIENT DTO
   except the delivery line of the client's own proforma.
