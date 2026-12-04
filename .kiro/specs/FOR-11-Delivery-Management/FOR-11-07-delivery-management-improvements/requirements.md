# Requirements Document

## Introduction

FOR-11-07 is a **UX consolidation** of the delivery chain built by FOR-11-00 to FOR-11-06. It changes no product
principle (the proforma gate, the three sourcing paths, item-by-item receipt, the financier hand-off all stay)
and touches the backend **only where the UX cannot work without it** (Requirement 13). It was designed through
five clickable mockups (`docs/mockups/deliveries-mockup-v1..v8`); v8 is the reference for this spec.

The spec reorganises the screens around one **main entity: the material to purchase** (the existing
`PurchasePosition`; it may also be an **empty slot** of an approved estimate, for example the work "install a
bathtub" that needs a "bathtub" with no model chosen yet). The material moves through the stages
**requirement -> client approval -> proforma -> purchase -> delivery -> receipt**, and every screen shows its
current stage and the **next contextual action** for the user's role.

### Vocabulary (user wording -> existing FOR-11 entity)

| Word on screen (RU / PL) | Existing entity | Notes |
|--------------------------|-----------------|-------|
| Закупка / Zakup (material to purchase) | `PurchasePosition` | main entity; also the estimate slot with no material |
| Проформа / Proforma | `ClientPayment` kind `MATERIALS` (`ClientProforma`) | FOR-11-03 and FOR-11-06 R1 |
| Заявка / Zlecenie | `PurchaseRequest` | released to the buyer when the proforma is paid (FOR-11-00, FOR-11-03) |
| Поставка / Dostawa towaru (supply) | `ExternalOrder` | purchase from one supplier; `DRAFT -> SENT_FOR_PAYMENT -> PAID` |
| Доставка / Dostawa (delivery) | `Shipment` | transport of a paid supply; FOR-11-04 |
| Доска доставщика / Tablica dostawcy | buyer board | the former **"Buyer board" tab** of the planner, now a menu item |

### What changes (summary)

1. **Navigation.** The buyer-board tab leaves `/deliveries` and becomes the menu item **"Delivery board"**
   (`/deliveries/board`). The section tabs become **Purchases / Proformas / Requests / Supplies / Deliveries**.
2. **Purchases tab (the planner)** becomes the main table: each row shows a **chain status** and one
   **contextual action** derived from the linked proforma, request, supply and delivery.
3. **Mobile first** everywhere. Quick sets (stage chips) over one table; filters and sorting per column; one
   "Filters" button only on mobile; the table state is remembered.
4. **Proformas:** a **delivery charge** can be added to a proforma; payment is marked by **linking a bank
   transaction or as cash**; the PDF can be downloaded from the list.
5. **Requests tab** (new list over `PurchaseRequest`): positions, purchase and sale prices, VAT.
6. **Supply builder** (new dialog over `ExternalOrder`): the buyer builds a purchase from one supplier out of
   **any positions of the requests of one project**, adds the supplier's **delivery cost** (it flows into the
   positions' cost) and **extra purchases** (they produce a new proforma to the client), attaches the
   supplier invoice and sends the supply for payment.
7. **Delivery from a paid supply:** a paid supply appears as "waiting for a carrier"; one confirmation
   creates the delivery with carrier and tracking.
8. **Material card** (Requirement 16): clicking the name or the row of a material opens one card with the
   picture, name, manufacturer, every price (plus margin for staff), the approval history, the analog-search
   history and the possible actions. The row's action button keeps working on its own.

### Out of scope

- A new supply/delivery state machine, a new notification type, a new ABAC resource, a new dictionary.
- Distributing the delivery cost "equally per line" (only the existing proportional-to-purchase rule stays).
- Automatic creation of a `Shipment` when a supply is paid (the buyer confirms a pre-filled form).
- Multi-currency, e-mail/SMS sending of proformas, carrier adapters (FOR-11-04 stays as is).
- Mockups' demo role switcher and the "client paid" simulation button (demo only).
- A new client-facing material card or endpoint (the CLIENT keeps the FOR-11-02 approval surface).

## Glossary

- **Position**: `PurchasePosition`. **Slot**: a position (or estimate line) with no material chosen yet
  (FOR-11-06 R5, nullable material).
- **Chain**: the set of documents linked to one position: proforma, request, supply, delivery.
- **Chain status**: the single stage label computed by `deriveChainStatus` (Requirement 2).
- **Contextual action**: the one primary button of a row, computed by `deriveRowAction(position, chain, role)`.
- **Quick set**: a stage chip over the Purchases table that applies a preset filter on the chain status.
- **Supply builder**: the dialog that creates one `DRAFT` external order out of positions.
- **Extra purchase**: a **buyer-added position** (FOR-11-06 R10) attached to the supply being built.
- **Delivery cost**: `deliveryCostNet` of the external order; its per-line share is `deliveryCostShare`
  (FOR-11-03, proportional to purchase net).
- **Waiting for carrier**: an external order in `PAID` whose positions have no live shipment line.

## Requirements

### Requirement 1: Navigation and routes

**User Story:** As a buyer or manager, I want the board in the menu and the document lists as tabs, so that I
reach each entity in one click.

#### Acceptance Criteria

1. The menu SHALL get an item **"Delivery board"** (`nav.deliveryBoard`) at `/deliveries/board`, visible to
   roles with `PURCHASE_POSITIONS` READ **and** one of MANAGER, ADMIN, BUYER. FINANCIER does not see it (it holds
   no grant on positions, FOR-11-03 R22) and keeps reaching supplies through the **Supplies** tab.
2. The `/deliveries` section nav SHALL show the tabs **Purchases** (`/deliveries`), **Proformas**
   (`/deliveries/proformas`), **Requests** (`/deliveries/requests`, new), **Supplies**
   (`/deliveries/external-orders`) and **Deliveries** (`/deliveries/shipments`). Each tab keeps its existing
   READ guard; a tab is hidden when the user lacks it and the bar is hidden below two visible tabs. Paths of
   existing tabs SHALL NOT change; only labels change.
3. The planner's inner `board` tab SHALL be removed. `/deliveries?tab=board` SHALL redirect to
   `/deliveries/board` (preserving `project` and `request`), so stored notification links keep working.
4. The existing board component SHALL be **moved, not rewritten**: same columns source, filters, search,
   hide-delivered switch and quick-purchase selection, now mounted at `/deliveries/board`.
5. `route-permissions.ts` SHALL declare `/deliveries/board` (`PURCHASE_POSITIONS` READ) and
   `/deliveries/requests` (`PURCHASE_REQUESTS` READ). Mobile bottom bar and drawer SHALL expose the board for
   BUYER in place of the former tab entry.

### Requirement 2: Purchases tab — chain status and contextual action

**User Story:** As a manager or buyer, I want every material row to tell me where it is and what to do next, so
that I do not search through five screens.

#### Acceptance Criteria

1. Each row SHALL show a **chain status chip** and, when the role has an action, **one primary button**; both
   come from pure functions `deriveChainStatus(row)` and `deriveRowAction(row, role)` in
   `features/delivery-chain/lib` (no network, unit and property tested).
2. The mapping SHALL be exactly (the extra-purchase row takes precedence over the stage row for MANAGER while the position has no proforma):

| Condition (position status, chain) | Chip | Action (role) |
|------------------------------------|------|---------------|
| No material (slot) | Requirement | Choose material (MANAGER) |
| `PLANNED` | Planned | Send for approval (MANAGER) |
| `PROPOSED`, open approval round | Waiting for client | Remind / accept on behalf (MANAGER) |
| `PROPOSED`, round kind `ANALOG` | Analog waiting for client | Remind / accept on behalf (MANAGER) |
| `ACCEPTED` | Accepted | Add to proforma (MANAGER, selectable) |
| `IN_PROFORMA`, proforma `ISSUED` or `PARTIALLY_PAID` | Waiting for payment | Mark payment (MANAGER, FINANCIER) |
| `CLIENT_PAID` or `WITH_BUYER`, no external order | At buyer: to purchase | Add to supply (BUYER, selectable) |
| `WITH_BUYER`, external order `DRAFT` | Supply being formed | Open supply (BUYER) |
| `ORDERED` | Waiting for supplier payment | Open supply (BUYER); Pay (FINANCIER, in Supplies) |
| `SUPPLIER_PAID`, no live shipment | Waiting for carrier | Create delivery (BUYER) |
| `IN_DELIVERY` | Shipment status (in transit / delayed) | Open delivery; Contact (delayed) |
| `WITH_BUYER` to `RECEIVED`, `client_unpaid`, no proforma (an **extra purchase**) | The chain chip of its stage plus badge "Not paid by client" | Add to proforma (MANAGER); the creation dialog shows the buyer's proposed sale price as an editable field |
| `RECEIVED` and `client_unpaid` | Delivered, unpaid | Add to proforma (MANAGER) |
| `PARTIALLY_RECEIVED` | Partly received | Accept (FOREMAN, MANAGER) |
| `RECEIVED` | Received | none |

3. A row action SHALL only **navigate or open an existing dialog/endpoint**; it SHALL NOT add a new write path
   (the targets are the existing approval, proforma, quick-purchase, shipment and receipt calls).
4. A chip value SHALL link to its document where one exists (proforma number, request number, supply number,
   shipment number) using the existing detail routes.
5. **Quick sets** SHALL be chips with counters: All, Requirement, Approval, Proforma, Purchase, Delivery,
   Receipt, mapped to chain status groups (Approval = Planned + Waiting for client + Analog; Purchase = at
   buyer, supply forming, waiting for supplier payment, waiting for carrier). The counters SHALL come from the
   existing slice counters plus the chain fields of Requirement 13.4; the set is a URL parameter `stage`.
6. **Analog replacement.** "Propose analog" SHALL stay in the existing variant expander (FOR-11-00/02); after
   the proposal the row SHALL show **Analog waiting for client** until the client accepts item and price
   (FOR-11-02), then return to its normal stage. No new approval code is added.
7. A slot row SHALL render with a dashed outline and the label "no material chosen"; its action opens the
   existing material picker (FOR-11-06 R5).
8. Purchase-side figures SHALL stay hidden from CLIENT (the planner is staff-only; unchanged).

### Requirement 3: Tables — per-column filters, sorting, remembered state, mobile

**User Story:** As a user, I want every delivery table to behave like the other tables of the app.

#### Acceptance Criteria

1. All five tabs and the board SHALL use the existing `DataTable`: sorting by header click, a funnel filter per
   column (string, number, date, enum, reference), the "N filters, M sorts, clear all" summary.
2. There SHALL be **no separate global "Filters" button on desktop**. On mobile (existing breakpoint) the table
   SHALL render as cards (`DataTableCards`) with the one **"Filters"** button that opens the per-column
   disclosure panel (existing behaviour).
3. The state (search, filters, sorts, page size) SHALL be remembered per table in `localStorage` under
   `foremen:table:{entityKey}` using the existing persistence hook. Entity keys: `delivery-items`,
   `delivery-proformas`, `delivery-requests`, `delivery-supplies`, `delivery-shipments`, `delivery-board`.
   The quick set and project are URL parameters (`stage`, `project`) and are also remembered per user.
4. A **"Reset view"** control SHALL clear the remembered state of the current table.
5. Row selection checkboxes SHALL appear only where a bulk action exists (Requirement 5 and 6), and only rows of
   **one project** and one action kind SHALL be selectable together (the server rule of FOR-11-06 R8, R11).

### Requirement 4: Proformas tab — create with delivery charge, download, mark payment

**User Story:** As a manager, I want to create a proforma with a delivery charge, download it and record how
the client paid, so that the gate to the buyer opens correctly.

#### Acceptance Criteria

1. The list SHALL show number, project, basis, goods total, **delivery**, total gross, status, payment kind
   and due date, with a **Download PDF** action per row (existing `GET /api/client-payments/{id}/pdf`).
2. The creation dialog (opened by "Add to proforma" for ticked `ACCEPTED` or `client_unpaid` positions) SHALL
   offer an optional **delivery charge** (net + VAT rate). It SHALL be saved on the draft proforma, included in
   the totals, frozen at issue and printed as its own PDF line (Requirement 13.1).
3. **Mark payment** on an issued proforma SHALL offer two ways: (a) **link a bank transaction** (the existing
   `PROFORMA_PAYMENT` link, with the suggested transactions list), or (b) **paid in cash** (amount, date,
   received by, optional note), Requirement 13.2. Both SHALL change the paid amount and the status through the
   same recompute (`PARTIALLY_PAID` / `PAID`); a fully paid proforma releases its positions exactly as today.
4. A cash payment SHALL NOT exceed the remaining amount and SHALL NOT be added to a `DRAFT` or `CANCELLED`
   proforma. A MANAGER or ADMIN SHALL be able to void a cash payment with a reason while the proforma is not
   cancelled; voiding recomputes the status (a released proforma is **not** un-released).
5. The proforma detail SHALL list its payments (bank links and cash) in one table with the source kind.

### Requirement 5: Requests tab

**User Story:** As a buyer or manager, I want to see the requests the manager handed to the buyer and what is
left to purchase in each.

#### Acceptance Criteria

1. `/deliveries/requests` SHALL list `PurchaseRequest` rows (existing `GET /api/purchase-requests`): number,
   project, proforma(s), manager, positions, **to purchase** (positions without a live supply), status, and
   for money-privileged roles the **sale limit**, **planned purchase** and **VAT purchase / sale**.
2. The status chips SHALL reuse the derived request status (new, partly purchased, in purchase, closed).
3. The row action for BUYER SHALL be **"Create supply"**, opening the supply builder with the request's unbought
   positions pre-selected. A request detail drawer SHALL list its positions with their supply and shipment.
4. Money columns follow `isMoneyPrivileged` (ADMIN, MANAGER, BUYER); other roles see no purchase price.

### Requirement 6: Supply builder (external order from positions of one project)

**User Story:** As a buyer, I want to assemble a purchase from one supplier out of any positions of the
project's requests, so that I buy efficiently without building orders line by line.

#### Acceptance Criteria

1. Entry points: the **"＋ Supply"** button of the board and the Supplies tab; the **"Supply"** button on a
   supplier group of the "To purchase" column; the selection bar of ticked cards (`WITH_BUYER`); and **"Create
   supply"** on a request. Selecting positions of different projects SHALL be blocked in the UI and refused by
   the server (`error.quickPurchase.mixedProjects`).
2. The dialog SHALL have two panes. **Left:** the project's `WITH_BUYER` positions not on a live order, grouped
   "this supplier" and "other suppliers", filterable by request and by text, with "select all of this
   supplier". **Right:** the lines of the supply with, per line, **quantity** (partial allowed, the remainder
   stays `WITH_BUYER`), **purchase net** and a ceiling indicator (within / over the sale price; over the
   ceiling requires the existing acknowledge).
3. Including a position of another supplier SHALL **reassign** it to the chosen supplier (the existing
   `sellerByPosition` of `from-positions`) and show a "supplier changed" marker; the position's material keeps
   its own seller in the dictionary (unchanged).
4. **Delivery cost.** An input for the supplier's delivery cost (net, VAT rate) SHALL be sent as the existing
   `deliveryCostNet`/`deliveryVatRateId` of the header. The dialog SHALL **preview** each line's cost with its
   `deliveryCostShare` (proportional to purchase net, the same `DeliveryCostAllocator` rule) and the supply
   margin after delivery. The server stays the source of truth; the preview is advisory and labelled so.
5. **Extra purchases.** The buyer MAY add rows "extra purchase" (name or material, quantity, purchase net,
   proposed sale price, kind goods/service). On confirmation each row SHALL be created through the existing
   `POST /api/purchase-positions/buyer-added` with the new draft order id (`externalOrderId`); the proposed sale
   price goes into the existing `salePrice`. The dialog SHALL warn that extras **create a new proforma
   draft for the client**.
6. **Atomicity.** The dialog SHALL call `from-positions` first (one transaction, orders per supplier) and then the
   extras; when an extra fails, the UI SHALL show which row failed, keep the created draft order and let the
   buyer retry only the failed rows (no silent rollback). Creating the order is never repeated.
7. Two confirm buttons: **Create supply** (opens the editor) and **Create and attach invoice** (opens the
   invoice step of Requirement 7).
8. The builder SHALL work on mobile as a single-column wizard: project and supplier, positions, lines and
   costs, extras.

### Requirement 7: Invoice, sending for payment and the financier

**User Story:** As a buyer, I attach the supplier's invoice and send the supply for payment; as a financier, I
get it and pay it.

#### Acceptance Criteria

1. The supply editor SHALL have a step **"Invoice"**: upload/choose a supplier document (existing document
   upload and `PUT /api/external-orders/{id}/documents`) **or** enter a reference number, plus the optional
   payment link (FOR-11-06 R9). The button **"Send for payment"** SHALL be enabled under exactly the server's
   rule (a linked document or a non-blank reference, positive payable, ceiling rule satisfied) and call the
   existing `POST /{id}/send`.
2. After sending the supply SHALL read **Waiting for payment** and be read-only except for return/cancel.
3. The financier's **Supplies** tab SHALL default to the quick set "Waiting for payment" (`SENT_FOR_PAYMENT`,
   company-wide) and offer **Pay** per row.
4. **Pay** SHALL offer two ways using the existing mechanisms: (a) **link an outgoing bank transaction**
   (ledger wins, `paidSource = LEDGER`), or (b) **paid in cash / by hand** (`POST /{id}/mark-paid` with
   `paidDate` and note, `paidSource = FINANCIER`). No new endpoint is introduced for supplies.
5. "Return" (with reason) SHALL stay available to the financier; a returned supply goes back to `DRAFT` with the
   reason shown to the buyer.

### Requirement 8: Delivery from a paid supply

**User Story:** As a buyer, I want a paid supply to turn into a delivery with minimal typing.

#### Acceptance Criteria

1. A `PAID` external order whose lines have a remaining quantity SHALL appear as **Waiting for carrier** on the
   board (column) and in the Purchases tab chip, and in the Deliveries tab under the quick set "Waiting for
   carrier".
2. The action **"Enter carrier"** SHALL open the existing shipment form (`/deliveries/shipments?new=1&order={id}`)
   pre-filled with the order and **every line with a remaining quantity ticked** (FOR-11-06 R11.3); the buyer
   enters carrier, tracking number (the link-out/adapters of FOR-11-04 apply), planned date and window, and
   optional driver contact, then confirms once.
3. Creating the shipment moves the positions `SUPPLIER_PAID -> IN_DELIVERY` through the existing path; the
   board and the Purchases chip update on the next refetch.
4. Delivery drawer SHALL show: shipment, **source supply**, supplier, carrier and driver data, planned
   date/time, status and its positions (existing data; no new fields).

### Requirement 9: Delivery board (moved) — columns follow the supply path

**User Story:** As a buyer, I want the board columns to follow my work.

#### Acceptance Criteria

1. The board SHALL show the columns **To purchase**, **Supply forming**, **Waiting for payment**, **Waiting for
   carrier**, **In delivery**, **Partly received**, **Received**, derived from the existing position status
   and the order status (Requirement 13.4): `WITH_BUYER` without a draft order; `WITH_BUYER` with a `DRAFT`
   order; `ORDERED`; `SUPPLIER_PAID`; `IN_DELIVERY`; `PARTIALLY_RECEIVED`; `RECEIVED` (hides only complete
   positions under "hide delivered", FOR-11-06 R10.4).
2. In **To purchase** the cards SHALL be grouped by **project and supplier**; every other column groups cards by
   **supply** with a header that carries the supply number, supplier, sum, invoice number and the role's
   action (Attach invoice, Send for payment, Enter carrier, Open).
3. Cards show the request badge, the "supplier changed" and "extra purchase" markers, the existing late and
   unpaid badges; **no purchase price** for roles other than the money-privileged ones.
4. The board SHALL keep refetching on focus and every 60 s (existing) and keep the buyer filter
   (All / Mine / Unassigned).

### Requirement 10: Role visibility

#### Acceptance Criteria

1. MANAGER: Purchases, Proformas, Requests (read), Supplies (read), Deliveries (read), Board (read). BUYER: all
   five tabs and the board with write actions on supplies and deliveries. FINANCIER: Proformas (existing),
   Supplies, notifications; no Purchases/Board. FOREMAN and WORKER: unchanged (upcoming deliveries, receipt).
   CLIENT: unchanged (no delivery-chain screens).
2. All checks reuse existing ABAC resources (`PURCHASE_POSITIONS`, `PURCHASE_REQUESTS`, `CLIENT_PAYMENTS`,
   `EXTERNAL_ORDERS`, `SHIPMENTS`); no new resource, operation or role grant is added.

### Requirement 11: Notifications

**User Story:** As a user, I want the existing notifications to open the right place on the new screens.

#### Acceptance Criteria

1. This spec SHALL **emit no new notification type**. It only **emits through the existing generic
   notification service** (in-app); it does not implement delivery channels.
2. The existing types SHALL keep recipients and triggers; only deep links change where a route moved:

| Type | Recipient | Trigger | Deep link after FOR-11-07 |
|------|-----------|---------|---------------------------|
| `notification.order.releasedToBuyer` | BUYER | proforma fully paid | `/deliveries/board?project={projectId}&request={requestId}` |
| `notification.proforma.paid` | MANAGER | proforma covered by bank or cash payment | `/projects/{projectId}/clientPayments?payment={id}` |
| `notification.externalOrder.sentForPayment` | FINANCIER | buyer sends a supply for payment | `/deliveries/external-orders/{id}` |
| `notification.externalOrder.paid` | BUYER | financier marks / ledger pays the supply | `/deliveries/shipments?new=1&order={id}` |
| `notification.position.addedByBuyer` | project CLIENT and MANAGER members | buyer adds an extra purchase | CLIENT: `/projects/{projectId}/positionApprovals?position={id}`; MANAGER: `/deliveries?project={projectId}&position={id}` |

3. A **cash** proforma payment SHALL publish the same `ProformaPaidEvent` as a bank link (so `proforma.paid`
   and `order.releasedToBuyer` fire once, when the proforma becomes `PAID`).
4. Messages SHALL keep their PL and RU texts; the board link of `releasedToBuyer` SHALL be added to the
   frontend deep-link resolver, and the old `/deliveries?tab=board` links SHALL still resolve (Requirement 1.3).

### Requirement 12: Frontend structure, i18n and mobile

#### Acceptance Criteria

1. **Mobile first.** Every new screen SHALL be usable at 360 px: stage chips scroll horizontally; tables render
   as cards; the supply builder is a wizard; row actions are full-width buttons; the selection bar is sticky at
   the bottom.
2. **Structure:** a new feature folder `features/delivery-chain` (`lib` pure functions, `components`
   `ChainStatusChip`, `RowActionButton`, `QuickSets`, `SupplyBuilder`, `ProformaPaymentDialog`,
   `RequestsPage`); existing features are edited minimally: `purchase-planner` (board tab removal, chain
   column), `client-payments` (delivery line, payment dialog), `external-orders` (builder entry, pay dialog),
   `shipments` (waiting-for-carrier quick set), `app/layout` (menu), `app/pages/DeliveriesSectionNav`.
3. **i18n.** All user-facing text SHALL use keys with **PL and RU parity** in `pl.json` and `ru.json`. Key groups
   (new): `deliveryChain.*` (chain status, actions, quick sets), `supplyBuilder.*`, `proformaPayment.*`
   (delivery line, bank/cash dialog), `deliveryBoard.*` (column titles, group headers), `deliveries.sections.*`
   (tab labels), `nav.deliveryBoard`. Required translations are listed in the design (i18n table).
4. **Backend i18n.** No entity field needs i18n variants (no dictionary, status table or role is added; the
   only enum values are internal). New backend validation messages (Requirement 13) SHALL be added to
   `messages.properties` and `messages_ru.properties`.

### Requirement 13: Minimal backend changes

**User Story:** As the maintainer, I want the backend touched only where the UX requires it.

#### Acceptance Criteria

1. **Proforma delivery charge.** Changeset **397** SHALL add to the materials-proforma detail (`client_proformas`)
   nullable `delivery_net NUMERIC(14,2)` (>= 0) and `delivery_vat_rate_id` (FK to the VAT dictionary).
   `CreateMaterialsRequest` and the draft `PUT` SHALL accept `deliveryNet` and `deliveryVatRateId`; totals
   (`total_net`, `total_vat`), the frozen issue snapshot and the PDF SHALL include it as a separate line. A
   delivery charge SHALL NOT change any position or its margin (it is client revenue only).
2. **Proforma cash payment.** Changeset **398** SHALL create `client_proforma_cash_payments` (id, proforma id,
   amount `> 0`, paid on, received by user, note, void flag/reason/by/at, audit columns).
   `POST /api/client-payments/{id}/cash-payments` and `POST .../cash-payments/{cashId}/void {reason}` SHALL be
   guarded by `CLIENT_PAYMENTS` UPDATE and limited to the roles that may link bank payments (MANAGER, ADMIN,
   FINANCIER). The paid amount SHALL be `SUM(bank links) + SUM(non-void cash)`; the status recompute
   (`onLinkChanged`) SHALL be reused through one `recompute(proformaId)` entry. Violations return
   `error.proforma.cash.exceedsRemaining`, `error.proforma.cash.notIssued`, `error.proforma.cash.voidReason`.
3. **Quick purchase refinements (additive).** `POST /api/external-orders/from-positions` SHALL accept optional
   `quantityByPosition` and `purchaseNetByPosition` maps (default: the position's remaining quantity and
   planned price); a quantity above the remaining one SHALL be refused (`error.quickPurchase.quantityExceeds`).
   Omitting the maps keeps today's behaviour byte for byte.
4. **Chain read model (additive, no money).** The planner row and the board card DTOs SHALL gain a nullable
   `chain` object: `proformaId`, `proformaNumber`, `proformaStatus`, `requestId`, `requestNumber`,
   `externalOrderId`, `externalOrderNumber`, `externalOrderStatus`, `shipmentId`, `shipmentNumber`,
   `shipmentStatus`, `approvalRoundKind` (open round only). It SHALL be filled by one batched query per page
   (no N+1) and SHALL be absent from every CLIENT surface (reflection leak guard test).
5. **No other change:** no new resource, role grant, notification type, dictionary, status or state-machine
   edge. The managed-entity checklist is **not triggered** (the cash payment table is a child record of the
   proforma, not a CRUD resource; `DatasetCoverageTest` is unaffected).
6. Changesets 397 and 398 SHALL be registered last in `changelog.xml` (after 396), guarded to be re-runnable.

### Requirement 14: Test cases document

#### Acceptance Criteria

1. The spec folder SHALL contain `test-cases.md` in Russian following `.kiro/steering/test-cases.md`: UI cases
   run by a browser engine and API cases against the Dockerised stack, each with a repeatability strategy,
   a regression group and an MD report template.

### Requirement 15: Non-regression

#### Acceptance Criteria

1. All FOR-11-00 to FOR-11-06 backend tests SHALL stay green; the changes are additive (new columns nullable,
   new optional request fields, new endpoints).
2. The existing board, planner, proforma, external-order and shipment routes SHALL keep working; the board's
   server contract (`GET /api/purchase-positions/board`) SHALL remain compatible (additive `chain` only).
3. The quick purchase without the new maps SHALL produce the same orders as before (pinned by a test).

### Requirement 16: Material card

**User Story:** As a manager or buyer, I want to open one card of a material that shows everything about it,
so that I do not collect price, approval and analog information from several screens.

#### Acceptance Criteria

1. **Opening.** Clicking the **material name or anywhere on the row/card** SHALL open the card: a table row of
   the Purchases tab, a card of the mobile list and a board card. A click on an interactive element inside the
   row (the row action button, a checkbox, a link such as a document number, an input) SHALL **not** open the
   card and SHALL keep its own behaviour. The row SHALL be keyboard reachable (Enter opens the card) and
   marked as a button for assistive technology. The card SHALL also open from the deep link
   `?position={id}` (existing notification links) and closing it SHALL remove the parameter.
2. **Header.** The card SHALL show the **picture** (the material photo; a neutral placeholder when there is
   none; a dashed "material not chosen" tile for a slot), the **name** (for a slot: the estimate line name
   with "material not chosen"), the **manufacturer**, the seller, the project, work, room, quantity with unit,
   the chain status chip (Requirement 2) and the markers "extra purchase", "not paid by client" and "supplier
   changed" where they apply.
3. **Prices.** For staff (ADMIN, MANAGER, BUYER, the roles with `isMoneyPrivileged`) the card SHALL show a table
   with **total and per-unit** values of: client sale price (the purchase ceiling), planned purchase price,
   actual purchase price (from the supply), delivery cost share, **cost** (actual or planned, flagged "by plan"
   when no supply exists) and **margin** (amount and percent, flagged "forecast" when no supply exists). Margin
   is computed from the existing position money fields and the existing margin rules (FOR-11-01); the card
   SHALL NOT introduce another formula. A negative margin SHALL be shown in the danger colour.
4. **Client view preview.** A switch "As client" SHALL hide, in the browser only, every purchase-side block
   (planned/actual purchase, delivery share, cost, margin, analog-search history) and leave the client price
   and the approval history. The switch is a **preview, not a security control**: the real CLIENT never
   receives purchase data (FOR-11-02 `PositionPriceVisibility` and the client DTOs stay unchanged), and this
   spec adds no CLIENT endpoint or screen.
5. **Approval history.** A reverse-chronological list of the approval rounds of the position (FOR-11-02):
   round kind (proposal, analog, package choice, client suggestion, client own), the item and the price offered,
   the date sent, the decision (waiting, accepted, rejected), the date decided and **who** decided (the client,
   or the manager on behalf of the client). An empty state reads "no approvals yet".
6. **Analog-search history.** For staff, a reverse-chronological table from the position variant history
   (FOR-11-00 variants): date, analog name, seller, price and the difference to the current item, and the
   result: found and not offered, offered to the client, accepted, rejected by the client, found and not
   chosen. An empty state reads "no analog search yet".
7. **Documents.** The card SHALL list the chain documents of Requirement 2.4 (proforma, request, supply,
   delivery) as links.
8. **Possible actions.** The footer SHALL show the **primary contextual action** of the row
   (`deriveRowAction`, Requirement 2.2) and the **secondary actions** available to the role: find or propose an
   analog (planned, proposed and accepted positions without a proforma), choose a material (slot), open the
   supply, open the delivery. Every action SHALL call the same dialog or endpoint as the row button; the card
   SHALL add no write path. A role without an action sees "no actions for your role".
9. **Data and loading.** The card SHALL be composed on the client from existing endpoints (position detail with
   its material, planner money fields, approval rounds, variant history) through one hook
   `useMaterialCard(positionId)`. Sections load independently, show skeletons, and a failed section SHALL show
   its own retry without blocking the others. **No backend change** is required; task 4.13 verifies the exact
   endpoints and adds an additive field only if the photo or manufacturer is missing from the position
   detail.
10. **Layout.** Desktop: a right-hand drawer (Requirement 12 patterns); mobile: a full-screen sheet with the
    footer actions pinned at the bottom. Opening the card SHALL NOT clear the table selection or the
    remembered table state.
11. **i18n.** Keys `materialCard.*` with PL and RU parity (design i18n table); no backend field needs i18n.
12. **Notifications.** None emitted. The card only links to existing documents.
