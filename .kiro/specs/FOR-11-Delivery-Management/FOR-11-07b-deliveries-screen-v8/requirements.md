# Requirements Document

## Introduction

FOR-11-07 (`../FOR-11-07-delivery-management-improvements`) built the derivation layer
(`features/delivery-chain`), several components (`QuickSets`, `ChainCell`, `RowActionButton`, `ResetViewButton`,
`ResponsiveFilters`, `SupplyBuilder/*`, `MaterialCard/*`) and the backend pieces (chain read model, proforma
delivery charge, cash payments, quick-purchase maps). It **never replaced the screens**: `/deliveries` still
renders the old `PlannerTab` with `SliceBar`, grouped `PlannerTable` and `PlannerToolbar`; `QuickSets` is mounted
nowhere; the Proformas, Requests, Supplies and Deliveries tabs are hand-rolled tables; the board still looks like
the old buyer kanban.

**FOR-11-07b is a screen rebuild.** It replaces the `/deliveries*` screens and the delivery board with the
composition and behaviour of the agreed mockups, and adds the requirements the product owner gave in the design
session that the mockups do not show.

### Design reference and precedence (binding for every requirement)

| Screen | Composition and behaviour source |
|--------|----------------------------------|
| `/deliveries` and its tabs (Purchases, Proformas, Requests, Supplies, Deliveries), document drawers, material card, proforma and payment dialogs, supply builder | `docs/mockups/deliveries-mockup-v8-full-flow.html` (**v8**) |
| `/deliveries/board` (Delivery board) | `docs/mockups/deliveries-mockup-v7-extras.html` (**v7**), plus the material card of v8 on card click |
| Additions the mockups do not show | the "Session requirements" list below, pinned in Requirements 4, 5, 8, 9, 16, 17 |

1. **Composition and function come from the mockup.** The order and grouping of bars, tabs, chips, tables,
   columns, drawers, dialogs, buttons, their labels, the visibility rules per role and status, and what each
   click does SHALL reproduce the mockup. An implementation that keeps an old element on a rebuilt screen, or puts
   a new element beside an old one instead of replacing it, does not satisfy this spec.
2. **Styling stays the project's.** Colours, typography, spacing, radii, shadows, icons, focus rings, breakpoints
   and component primitives SHALL be the existing ones: Tailwind tokens of `src/index.css`, the shadcn/radix
   components in `src/components/ui` (`Button`, `Badge`, `Tabs`, `Sheet`, `Dialog`, `AlertDialog`, `Select`,
   `Popover`, `Input`, `Table`, `Skeleton`, `Tooltip`), `components/data-table`, and `lucide-react` icons. The
   mockup's own CSS, inline styles, emoji icons, the demo role switcher, the Desktop/Mobile toggle, the "reset
   demo" button and the demo-data simulation buttons SHALL NOT be copied.
3. **Where the mockup and a requirement below disagree, the requirement wins** (it records a later product
   decision). Where the mockup is silent, the existing project behaviour stays.

### Session requirements not shown in the mockups (product owner, design session)

1. Mobile first; no extra page headings; all selectors and filters grouped.
2. The main entity is the **material to purchase** (a position, including an empty estimate slot) that moves
   through requirement, approval, proforma, purchase, delivery and receipt.
3. Each tab shows its entity with **grouped indicators** (a KPI strip, Requirement 4).
4. The table **elements change per quick set** (a column set per stage, Requirement 5.3).
5. Requests show the **purchase and sale prices and the purchase and sale VAT** (Requirement 8).
6. Supplies show the **seller, purchase price, delivery and sale price** (Requirement 9).
7. Every document (proforma, request, supply, delivery) has a **delete** action (or a cancel where a record must
   stay), Requirement 16.
8. Every document offers **create-next / create-again** actions that build a new entity from it, Requirement 17.
9. The Delivery board contains **everything of the v7 mockup** (Requirement 14).

### i18n and notifications (confirmed in the session)

- **Backend i18n:** no entity field needs `nameRu`/`namePl` variants; no dictionary, status table or role is
  added. New backend validation messages go to `messages.properties` and `messages_ru.properties`.
- **Frontend i18n:** every visible text (tab and column titles, chip labels, KPI titles, button labels, dialog
  titles and fields, placeholders, empty states, confirmations, error messages, toasts, menu items) uses keys with
  **PL and RU parity** (Requirement 19).
- **Notifications:** **no new notification type.** The spec only consumes existing notifications from the generic
  in-app service and fixes their deep links to the rebuilt screens (Requirement 18).

### Vocabulary

| Screen word (RU / PL) | Entity |
|-----------------------|--------|
| Закупка / Zakup (material to purchase) | `PurchasePosition`, including an estimate slot with no material |
| Проформа / Proforma | `ClientPayment` of kind `MATERIALS` (`ClientProforma`) |
| Заявка / Zlecenie | `PurchaseRequest`, released to the buyer when the proforma is paid |
| Поставка / Dostawa towaru | `ExternalOrder`, a purchase from one supplier (`DRAFT -> SENT_FOR_PAYMENT -> PAID`) |
| Доставка / Dostawa | `Shipment`, the transport of a paid supply |
| Доска доставщика / Tablica dostawcy | the delivery board at `/deliveries/board` |

### Out of scope

- A new state machine, notification type, ABAC resource or dictionary.
- Changing route paths.
- CLIENT screens (the CLIENT keeps the FOR-11-02 approval surface).
- Rewriting `DataTable` itself; this spec adopts and, where noted, extends it.

## Glossary

- **v8 / v7**: the mockups named above; their JavaScript names (`TABS`, `rowAction`, `docsCell`, `openDoc`,
  `openMat`, `openBuilder`, `renderBoard`, `supAction`, `mPayPf`, `mToPf`, `mInvoice`, `mPaySup`, `mCarrier`) are
  cited to pin behaviour.
- **Old element**: a component rendered today that this spec requires to be removed from the route.
- **Chain status**: the label from `deriveChainStatus` (FOR-11-07).
- **Quick set**: a stage chip (All, Requirement, Approval, Proforma, Purchase, Delivery, Receipt).
- **KPI strip**: the row of indicator tiles at the top of a tab.
- **Document drawer**: the right-hand `Sheet` that shows one proforma, request, supply or delivery.
- **Money-privileged role**: ADMIN, MANAGER, BUYER (`isMoneyPrivileged`).

## Requirements

### Requirement 1: Mockup composition, project styling

**User Story:** As the product owner, I want the rebuilt screens to look and work like the mockups in our design
language, so that the agreed UX ships without a second visual style.

#### Acceptance Criteria

1. EVERY screen of this spec SHALL reproduce the composition and behaviour of its mockup as defined in
   "Design reference and precedence".
2. EVERY screen SHALL use only the project's tokens, `components/ui` primitives, `components/data-table` and
   `lucide-react` icons; no mockup CSS, inline style, emoji icon or demo control SHALL be copied.
3. THE final verification (Requirement 23) SHALL compare each screen with its mockup element by element and list
   any deviation with its reason (a requirement of this spec, or a project primitive that renders differently).

### Requirement 2: Routes, menu, header

**User Story:** As a user, I want the same links to keep working and the top of the screen to carry only what the
mockup shows.

#### Acceptance Criteria

1. THE routes `/deliveries`, `/deliveries/proformas[/:id]`, `/deliveries/requests`,
   `/deliveries/external-orders[/:id]`, `/deliveries/shipments[/:id]` and `/deliveries/board` SHALL keep their
   paths; `?tab=board` SHALL keep redirecting to `/deliveries/board`; `?project=`, `?request=`, `?position=`,
   `?stage=`, `?proforma=`, `?order=`, `?shipment=` SHALL resolve (Requirement 18.3).
2. THE side menu, the drawer menu and the mobile bottom bar SHALL show **Deliveries** and **Delivery board** as two
   items (v8 `renderShell`). Delivery board is visible to MANAGER, ADMIN, BUYER and FINANCIER (Requirement 14.9).
3. THE page SHALL have **no page heading** (the current `h1` of `PurchasePlannerPage` and any per-tab title are
   removed). The top bar SHALL hold, left to right: the **project selector** ("All projects" plus the projects the
   user can reach, remembered per user) and, at the right, the notification bell (v8 top `.bar`).
4. THE section tabs **Purchases / Proformas / Requests / Supplies / Deliveries** SHALL be one segmented control
   (existing `Tabs` style) filtered by role: MANAGER and BUYER see all five; FINANCIER sees Proformas and Supplies
   (v8 `TABS.*.roles`).
5. THE project selector SHALL filter every tab and the board; `?project=` pre-selects it.

### Requirement 3: Shared table behaviour

**User Story:** As a user, I want every delivery table to behave like the other tables of the app.

#### Acceptance Criteria

1. EVERY tab table SHALL be a `DataTable` with per-column sort on header click, a per-column funnel filter (string,
   number range, date range, enum, reference), and the summary row "N filters · M sorts · Clear all" (v8
   `popup`, `.summary`).
2. THERE SHALL be no separate desktop "Filters" button. Below the mobile breakpoint each table SHALL render as cards
   (`DataTableCards`, v8 `.cards`) with one **"Filters (n)"** button that opens the per-column disclosure panel with
   filter and sort per column (v8 `mobileFilters`).
3. THE state (search, filters, sorts, page size) SHALL persist per table at `foremen:table:{entityKey}` with keys
   `delivery-items`, `delivery-proformas`, `delivery-requests`, `delivery-supplies`, `delivery-shipments`,
   `delivery-board`; the quick set and project SHALL persist per user.
4. EACH tab SHALL have a **"Reset view"** button that clears only its own key (and the quick set on Purchases).
5. THE pager SHALL show "Shown X of Y" and the page-size control.
6. THE number-range and date-range filters SHALL apply (the mockup's placeholder text "range not applied" is a
   mockup limitation, not a requirement).

### Requirement 4: KPI strip on every tab (session requirement)

**User Story:** As a manager, buyer or financier, I want each tab to show grouped indicators of its entity, so
that I see the state of the work before reading rows.

#### Acceptance Criteria

1. EACH tab SHALL show a KPI strip of four tiles between the search bar and the table (desktop: one row; mobile:
   a 2x2 grid). Each tile has a title, a value and an optional sub-line. Values are computed over the **current
   filter of the tab (project, quick set, column filters, search), not the current page**. On the Purchases tab the
   quick set does not narrow the tiles or the quick-set counters: they describe the whole selection (project,
   column filters, search) — bug-report Round 2 #14.
2. Purchases: positions; waiting for my action (rows whose `deriveRowAction` returns an action for the caller);
   ready for a proforma (accepted, no proforma); delayed deliveries (danger style).
3. Proformas: issued (total gross, count); paid (total, count); to be paid (total, count); delivery charged to
   clients (total).
4. Requests: planned purchase net; sale net; margin %; positions without a supply (danger style).
5. Supplies: purchase net; supplier delivery; sale net; paid without a delivery (danger style).
6. Deliveries: in transit; delayed (danger style); delivered and waiting for acceptance; total.
7. Money tiles SHALL be shown only to money-privileged roles and, on Proformas and Supplies, to FINANCIER;
   other roles see count tiles only.
8. Clicking a tile that maps to a filter (for example "delayed") SHALL apply that filter.

### Requirement 5: Purchases tab (`/deliveries`)

**User Story:** As a manager or buyer, I want one flat table of materials with their chain status and the next
action, exactly as the v8 "Purchases" tab, and the columns that matter at each stage.

#### Acceptance Criteria

1. THE tab SHALL replace `PlannerTab`, `SliceBar`, `PlannerToolbar`, `PlannerTable` and `PlannerGroupRow` with one
   flat `DataTable` (`delivery-items`); old `slice` and `groupBy` URL or stored parameters SHALL be ignored.
2. THE first bar SHALL show the tabs, then at the right "＋ Supply" (BUYER) and "Reset view"; the second bar SHALL
   show the search input, on mobile "Filters (n)", and the **quick sets** with counters (All, Requirement,
   Approval, Proforma, Purchase, Delivery, Receipt) bound to `?stage=` (v8 `renderTabs`). Counters come from the
   server over the current filter (Requirement 21.4).
3. **Column set per quick set (session requirement):**

| Quick set | Columns (before "Action") |
|-----------|---------------------------|
| All | Material, Work, Qty, Supplier, Client price, Status and documents (v8 `TABS.items`) |
| Requirement | Material (slot), Work, Room, Qty, Needed by, Responsible |
| Approval | Material, Work, Qty, Supplier, Client price, Client decision (chip), Sent on |
| Proforma | Material, Qty, Supplier, Client price, Proforma (link), Payment status, Due date |
| Purchase | Material, Qty, Supplier, Client price, Purchase net (money roles), Request (link), Supply (link), Status |
| Delivery | Material, Qty, Supplier, Carrier, Delivery window, Delivery status |
| Receipt | Material, Qty, Supplier, Delivered on, Received by |

   A filter on a column that the current set hides SHALL stay active and stay listed in the summary with its clear
   button. "Project" is a column in every set when the project selector is "All projects".
4. "Material" SHALL show the material name in bold, or for a slot "{slot name} · material not chosen" in italic
   with a dashed left marker on the row (v8 `name`, `tr.slot`).
5. "Status and documents" SHALL render `ChainCell`: the chain chip, the badges "Extra purchase" and "Not paid by
   client", and links to the proforma, request, supply and delivery numbers, each opening its document drawer
   (v8 `docsCell`).
6. THE "Action" column SHALL show the primary action of `deriveRowAction` and, for MANAGER on planned, proposed
   and accepted rows with a material and no proforma, the secondary ghost button **"Analog"** (v8
   `actionsHtml('items')`). The action set SHALL be exactly v8 `rowAction`:

| Role | Chain status | Action |
|------|--------------|--------|
| MANAGER | extra purchase, unpaid, no proforma | Add to proforma |
| MANAGER | Requirement (slot) | Choose material |
| MANAGER | Planned | Send for approval |
| MANAGER | Waiting for client / Analog waiting for client | Accept on behalf of client |
| MANAGER | Accepted with a draft proforma | Issue proforma |
| MANAGER | Accepted | Add to proforma |
| MANAGER | Waiting for payment | Mark payment |
| MANAGER | At buyer / Supply forming / Waiting for supplier payment / Waiting for carrier | Open on board |
| MANAGER | In transit | Open delivery |
| MANAGER | Delayed | Contact |
| BUYER | At buyer | Add to supply |
| BUYER | Supply forming / Waiting for supplier payment | Open supply |
| BUYER | Waiting for carrier | Enter carrier |
| BUYER | In transit / Delayed | Open delivery |

7. Row checkboxes SHALL appear for MANAGER and BUYER; a row is selectable only when its action is "Add to proforma"
   or "Add to supply"; a selection holds **one project and one action kind**; other rows show a disabled box with
   a tooltip "Another project or action" (v8 `cb`).
8. WITHOUT a selection and with a selectable row on screen, a hint line SHALL read "Tick accepted positions to
   create a proforma." (MANAGER) or "Tick positions 'At buyer' to build a supply (one project)." (BUYER).
9. WITH a selection a sticky bar SHALL show "Selected N · {project} · {sum} · Clear selection ·
   [Create proforma | Build supply]" (v8 `.selbar`).
10. Clicking a row or a mobile card outside its interactive elements (button, checkbox, link, input) SHALL open the
    material card (Requirement 15).

### Requirement 6: Proforma creation dialog

**User Story:** As a manager, I want to create a proforma from the ticked positions with the client's delivery
charge and either keep it as a draft or issue it.

#### Acceptance Criteria

1. "Add to proforma" (row) and "Create proforma" (selection bar, material card) SHALL open one dialog "New client
   proforma" (v8 `mToPf`) with: the project; a line table (position, qty, client price); for an extra purchase the
   client price as an **editable field** with the hint "proposed by the buyer"; "Client delivery, net" and
   "Delivery VAT" (the project VAT rates, default 8%); the live total with the delivery part.
2. THE footer SHALL offer **"Save draft"** (create) and **"Create and issue"** (create, then issue).
3. THE dialog SHALL call the existing create (`POST /api/client-payments/materials` with `deliveryNet`,
   `deliveryVatRateId`) and issue endpoints; edited extra prices SHALL be saved on the positions through the
   existing position update before the create call.
4. A negative delivery or an empty selection SHALL disable both buttons.

### Requirement 7: Proformas tab (`/deliveries/proformas`)

**User Story:** As a manager or financier, I want the proformas list, drawer and payment dialog of v8.

#### Acceptance Criteria

1. Columns: Proforma (link), Project, Positions, Goods, Client delivery, Total, Status, Payment (kinds) (v8
   `TABS.pf`), replacing `ClientPaymentsTable`.
2. Row actions: "PDF" always; "Issue" on a draft (MANAGER); "Mark payment" on issued or partly paid (MANAGER,
   FINANCIER); plus the delete/cancel action (Requirement 16) and the create-from actions (Requirement 17).
3. THE proforma drawer (v8 `openDoc` PF) SHALL show: status chip; project, issued on, paid / total; lines
   (position with "extra" badge, qty, client price) and the "Client delivery" line; a payments table (kind, amount,
   date, reference); footer "Download PDF", "Mark payment", "Issue to client", delete/cancel and create-from.
4. "Mark payment" SHALL open the payment dialog (v8 `mPayPf`): remainder and total/paid; option **Bank
   transaction** with the list of unlinked incoming transactions and the amount-match badge; option **Paid in cash**
   with amount, date and "received by". It reuses `ProformaPaymentDialog` and the existing link and cash endpoints;
   a full payment shows the toast "Proforma {n} paid. Positions handed to the buyer".

### Requirement 8: Requests tab (`/deliveries/requests`)

**User Story:** As a buyer or manager, I want to see what is in each request, with purchase and sale prices and
VAT, and build a supply from it.

#### Acceptance Criteria

1. Columns: Request (link), Project, Proforma (link), Manager, Positions, To purchase, Sale limit, Status (v8
   `TABS.req`), and **for money-privileged roles** Planned purchase net, Sale net, Purchase VAT, Sale VAT (session
   requirement).
2. Row actions: BUYER with unbought positions "Build supply"; otherwise "Open"; plus delete (Requirement 16) and
   create-from (Requirement 17).
3. THE request drawer (v8 `openDoc` BR) SHALL show status chip; project, proforma (link, "paid"), manager, created
   on; a positions table with position, qty, supplier, supply (link or "To purchase" chip) and, for
   money-privileged roles, purchase net, purchase VAT, sale net, sale VAT, sale gross; a totals row "purchase net /
   VAT / gross" and "sale net / VAT / gross"; footer "Build supply" (BUYER), delete and create-from.
4. Status chips: New, Partly purchased, In purchase, Closed (v8 `reqSt`).

### Requirement 9: Supplies tab (`/deliveries/external-orders`)

**User Story:** As a buyer or financier, I want the supplies list with seller, purchase, delivery and sale price,
and the role action per status.

#### Acceptance Criteria

1. Columns: Supply (link), Project, Supplier, Requests (links), Positions, Purchase net, Delivery, Extras (count),
   **Sale net** (session requirement), Invoice, Status, Payment, Delivery (link or "Waiting for carrier" chip)
   (v7 Supplies table, v8 `TABS.sup`), replacing `ExternalOrderList`.
2. Row action (v8 `supAction`): BUYER on a draft without invoice or reference "Attach invoice"; BUYER on a draft
   with one "Send for payment"; FINANCIER on "Waiting for payment" "Pay"; BUYER on paid without a delivery "Enter
   carrier"; otherwise "Open"; plus delete/cancel and create-from.
3. THE supply drawer (v8 `openDoc` SP, v7 `openDoc`) SHALL show: status chip; project, supplier, amount to pay
   (net, with delivery), supplier delivery ("into cost"), extras ("into client proforma {n}" with link), invoice
   (file, number, due date), payment (kind, reference), return reason, delivery (link or "waiting for carrier");
   the **path stepper** Formed -> Waiting for payment -> Paid, delivery {n} created -> In delivery -> Received;
   lines (position with "extra" and "supplier changed" badges, request link, qty, purchase, cost, **sale**);
   footer: the role action, "Invoice / number" (BUYER on draft), "Return" (FINANCIER on waiting for payment),
   "Unmark paid" (FINANCIER on a hand-marked paid supply, existing endpoint), delete/cancel, create-from.
4. "＋ Supply" stays in the tab header for BUYER.

### Requirement 10: Deliveries tab (`/deliveries/shipments`)

#### Acceptance Criteria

1. Columns: Delivery (link), From supply (link), Supplier, Carrier, Tracking, Planned, Driver, Status (v8
   `TABS.dl`), replacing `ShipmentTable`; the carrier tracking link-out and the manual refresh stay as row actions.
2. Row actions: "Open"; "Accept" (MANAGER, BUYER) while not accepted, primary when delivered; plus
   cancel/delete and create-from.
3. A quick set **"Waiting for carrier"** lists paid supplies without a live delivery with the action "Enter
   carrier" (replaces the standalone `WaitingForCarrier` banner).
4. THE delivery drawer (v8 `openDoc` DL) SHALL show: status chip; from supply (link, supplier), carrier, tracking
   (link-out), planned date and window, driver; positions (name, qty); footer "Accept", cancel/delete, create-from.

### Requirement 11: Supply builder

**User Story:** As a buyer, I want to assemble a purchase from one supplier out of any positions of the requests of
one project, with supplier delivery and extra purchases.

#### Acceptance Criteria

1. Entry points: "＋ Supply" (Purchases for BUYER, Supplies, board); "Add to supply" (row); "Build supply"
   (selection bar, request row and drawer); the board group button "Supply" (pre-selects the group) (v8
   `openBuilder`, v7 `data-build`).
2. Header: title, **project** select, **supplier** select, the note "One project, one supplier", close.
3. Left pane "Positions of the project's requests" with count, search and a request filter (segmented "All
   requests" + one button per request); group "At {supplier} (n)" with "Select all"; group "At other suppliers (n),
   the supplier will change"; each row: checkbox, name, qty, "limit {sale}", "per estimate: {seller}" for other
   suppliers, request chip.
4. Right pane "Supply contents" with count: per line name, request chip, limit, "supplier: X -> Y" badge when
   reassigned, "remove"; inputs **quantity** ("of N unit", partial allowed, remainder stays to purchase) and
   **purchase net, total**; chip "within limit" / "over limit" (over requires the existing acknowledge); "Cost
   {total} (+{delivery share})".
5. Block **"Supplier delivery — goes into the goods' cost"**: delivery net, delivery VAT, **distribution: in
   proportion to purchase / equally per line** (v7 `dmo`), and the note "{amount} is distributed over N lines …
   Services get no share".
6. Block **"＋ Extra purchases — new client proforma"**: rows with name, kind (goods / service), purchase net,
   proposed client price, "remove"; "＋ Extra purchase"; the callout "Extras for {sum} join the supply; the manager
   gets a notification and creates a new client proforma".
7. Footer totals: Purchase net, Delivery, Cost, To pay gross, Sale limit, Margin, Extras purchase -> client; buttons
   Cancel, **Create supply**, **Create and attach invoice** (disabled without a line).
8. Confirmation calls `from-positions` once (with `quantityByPosition`, `purchaseNetByPosition`, `sellerByPosition`,
   header delivery and the distribution mode), then the extras through `buyer-added` with the new order id;
   failed extras stay listed with "Retry failed" (FOR-11-07 R6.6).
9. Mobile: one column in the order project/supplier, chosen lines, "Add more positions of the project (n) ›",
   delivery block, extras block, footer with cost and the two buttons (v7 mobile builder).

### Requirement 12: Invoice, payment and return dialogs

#### Acceptance Criteria

1. **Supplier invoice** (v8 `mInvoice`): file drop zone ("PDF up to 10 MB, or enter a number without a file"),
   invoice number, amount to pay, pay by, optional payment link; the callout "A document or a number is required
   to send for payment. The financier gets a notification"; buttons "Save invoice" and "Save and send for payment".
2. **Supply payment** (v8 `mPaySup`, FINANCIER): supplier, invoice, amount; option **Outgoing bank transaction** with
   the match badge; option **Paid by hand (cash)** with date and note; buttons "Return to buyer" and "Mark paid".
3. **Return** (v8 `mReturn`): reason (required); the supply returns to draft and the buyer sees the reason.
4. All three use the existing endpoints (`documents`, `payment-link`, `send`, ledger link, `mark-paid`, `return`).

### Requirement 13: New delivery dialog

#### Acceptance Criteria

1. "Enter carrier" SHALL open "New delivery · {supply}" (v8 `mCarrier`): supplier and paid date, "all lines with a
   remainder are ticked", the line table with ticks, carrier, tracking number, planned date and window, driver
   (optional); button "Create delivery"; it uses the existing shipment create with the order pre-selected.

### Requirement 14: Delivery board (`/deliveries/board`) — everything of v7

**User Story:** As a buyer or financier, I want the delivery board of the v7 mockup.

#### Acceptance Criteria

1. Toolbar: search "Search the board", buyer filter All / Mine / Unassigned (existing), "Hide received" (existing),
   "＋ Supply" (BUYER), "Reset view".
2. Columns: **To purchase, Supply forming, Waiting for payment, Waiting for carrier, In delivery, Partly received,
   Received** with counters (v7 `COLS`).
3. **To purchase**: groups by project and supplier with the supplier name, "{n} pos.", the project; cards with
   checkbox; group buttons **"Select all"** and **"Supply"** (BUYER).
4. **Other columns**: groups by supply; header: supply number, total, supplier · project, "📎 invoice number" or
   "no invoice", delivery cost, tracking prefix; header click opens the supply drawer; footer of the group: the
   role action — BUYER "Attach invoice" / "Send for payment" (draft), FINANCIER **"Pay"** (waiting for payment),
   BUYER "Enter carrier" (waiting for carrier) — or the waiting hint "Invoice needed", "Invoice attached",
   "Waiting for the financier", "Waiting for carrier data" (v7 `supAction`, `waitHint`).
5. Cards: name, qty (with "(remainder)"), sale price in To purchase; badges request number, "Extra purchase",
   "Supplier changed", "Overdue", "New". Card click opens the material card (Requirement 15).
6. Selection (To purchase only, one project): sticky bar "Selected N · {project} · requests: N · supplier: {list} ·
   Clear selection · Build supply" (v7 `selwrap`).
7. Request drawer from a request chip (v7 `openDoc` BR) with "Build supply"; delivery drawer from the tracking
   link.
8. Mobile: column pills with counters replacing the column `Select`; "To purchase" groups by supplier with "Select
   all" and "Supply (n)"; the bottom action bar "Selected N · {supplier} · from N requests · Build supply" (v7
   mobile).
9. FINANCIER sees the board columns from **Waiting for payment** to **Received**, built from external orders (it
   holds `EXTERNAL_ORDERS` READ, not `PURCHASE_POSITIONS`), with "Pay" and "Return"; "To purchase" and "Supply
   forming" are not shown to FINANCIER. The route guard of `/deliveries/board` accepts `PURCHASE_POSITIONS` READ
   **or** `EXTERNAL_ORDERS` READ.
10. Refetch on focus and every 60 s stays.

### Requirement 15: Material card

#### Acceptance Criteria

1. THE card (v8 `openMat`) SHALL open from a Purchases row or card and a board card, and from `?position=`.
2. Header: **picture** (material photo, placeholder, or a dashed "Material not chosen" tile), **name**,
   **manufacturer**, supplier, chain chip and badges, project · work · room · qty.
3. **Prices** for money-privileged roles: total and per unit of client price (purchase limit), planned purchase,
   actual purchase, supplier delivery share, cost ("by plan" without a supply), margin amount and % ("forecast"
   without a supply, danger colour when negative). For other staff: client price only.
4. The view is resolved from the user's token (role); there is **no Staff / As client switch** and no "this is how
   the client sees it" note (product owner decision). Roles without purchase money see the client price and the
   proforma link only. The analog dialog shows no client preview block either.
5. Sections: chain documents (links), **approval history** (kind, item, price, sent, decision, decided, by whom),
   **analog-search history** (date, analog, supplier, price, result) for staff.
6. Footer: the row's primary action, "Find / propose analog" (MANAGER, planned/proposed/accepted, no proforma),
   create-from actions; "No actions for your role" otherwise.
7. The decision-on-behalf dialog offers **Accepted by client**, **Rejected by client** and **Client buys himself**
   whenever a decision can be recorded: with an open round directly; for a planned AGREED position with a material
   and a sale price the dialog first sends it for the client's decision (existing send endpoint) and records the
   decision on the new round. Other positions without an open round offer only "Client buys himself".

### Requirement 16: Delete and cancel actions (session requirement)

**User Story:** As a user, I want to remove a document created by mistake from the list, drawer or board.

#### Acceptance Criteria

1. EVERY document row (overflow menu), document drawer footer and board group header menu SHALL offer the action
   below when the rule allows it; otherwise the action is hidden (not disabled), and the drawer shows one line on
   why it cannot be removed.

| Entity | State | Action | Roles | Endpoint | Effect shown in the confirmation |
|--------|-------|--------|-------|----------|-----------------------------------|
| Proforma | `DRAFT` | **Delete** | MANAGER, ADMIN | `DELETE /api/client-payments/{id}` | positions stay "Accepted" |
| Proforma | `ISSUED` / `PARTIALLY_PAID` without payments | **Cancel** (reason) | MANAGER, ADMIN | `POST /api/client-payments/{id}/cancel` | positions return to "Accepted" |
| Proforma | with payments or `PAID` | none | | | "Unlink or void the payments first" |
| Request | no position on a live supply | **Delete** | MANAGER, ADMIN | `DELETE /api/purchase-requests/{id}` (guard, R21.6) | positions stay with the buyer without a request |
| Supply | `DRAFT` | **Delete** | BUYER, ADMIN | `DELETE /api/external-orders/{id}` | positions return to "To purchase"; extras stay unattached |
| Supply | `SENT_FOR_PAYMENT` (unpaid) | **Cancel** | BUYER, ADMIN | `POST /api/external-orders/{id}/cancel` | positions return to "To purchase" |
| Supply | `PAID` | none (FINANCIER "Unmark paid" if hand-marked) | | | |
| Delivery | created, no receipt event, no carrier event | **Delete** | BUYER, MANAGER, ADMIN | `DELETE /api/shipments/{id}` (new, R21.7) | positions return to "Waiting for carrier" |
| Delivery | not delivered, no receipt rows | **Cancel** | BUYER, MANAGER, ADMIN | `POST /api/shipments/{id}/cancel` | positions return to "Waiting for carrier" |

2. EVERY delete or cancel SHALL ask for confirmation in an `AlertDialog` that names the document, states the effect
   and, for cancel, requires a reason where the endpoint needs one.
3. After success the list, the board and the Purchases chain refetch; a toast names the removed document.

### Requirement 17: Create-from actions (session requirement)

**User Story:** As a user, I want to start the next document, or rebuild a cancelled one, from the document I am
looking at.

#### Acceptance Criteria

1. THE drawer footer and the row overflow menu SHALL offer:

| From | Condition | Action | Opens |
|------|-----------|--------|-------|
| Positions (selection) | accepted / extra unpaid | Create proforma | proforma dialog (R6) |
| Positions (selection) | at buyer | Build supply | supply builder (R11) |
| Proforma | paid, request exists | Open request | request drawer |
| Proforma | paid, released positions without a request | Create request | `POST /api/purchase-requests/from-positions` with those positions |
| Proforma | cancelled | New proforma from these positions | proforma dialog pre-filled |
| Request | unbought positions | Build supply | builder pre-filled with them |
| Supply | has unpaid extras without a proforma (MANAGER) | Create proforma for extras | proforma dialog pre-filled with the extras |
| Supply | paid, lines with a remainder | Create delivery | new delivery dialog (R13) |
| Supply | cancelled or deleted lines back to purchase | New supply from these positions | builder pre-filled |
| Delivery | missing or returned units outstanding | New delivery for the remainder | new delivery dialog with the outstanding quantities |
| Delivery | cancelled | New delivery | new delivery dialog pre-filled |

2. Every action only pre-fills an existing dialog and uses existing endpoints; nothing is created without the
   user's confirmation in that dialog.

### Requirement 18: Notifications

#### Acceptance Criteria

1. No new notification type; the spec only emits through the existing generic in-app service.
2. Existing types used and their deep links after this spec:

| Type | Recipient | Trigger | Deep link |
|------|-----------|---------|-----------|
| `notification.order.releasedToBuyer` | BUYER | proforma fully paid (bank or cash) | `/deliveries/board?project={p}&request={id}` |
| `notification.proforma.paid` | MANAGER | proforma fully paid | `/deliveries/proformas?proforma={id}` |
| `notification.externalOrder.sentForPayment` | FINANCIER | supply sent for payment | `/deliveries/board?order={id}` |
| `notification.externalOrder.paid` | BUYER | supply paid | `/deliveries/shipments?new=1&order={id}` |
| `notification.position.addedByBuyer` | project MANAGER and CLIENT | extra purchase added | MANAGER `/deliveries?position={id}`; CLIENT unchanged |

3. `?proforma=`, `?order=`, `?shipment=` and `?request=` SHALL open the matching document drawer; `?position=` the
   material card.

### Requirement 19: i18n

#### Acceptance Criteria

1. Every text of Requirements 2 to 17 SHALL use keys under `deliveryTable.*`, `deliveryKpi.*`, `deliveryChain.*`,
   `deliveryBoard.*`, `deliveryDocs.*` (drawers, delete/cancel, create-from), `supplyBuilder.*`,
   `proformaPayment.*`, `materialCard.*`, `nav.*`, present in `pl.json` and `ru.json` with the same key set; the
   existing parity test covers them. The design lists the Russian source texts and the Polish translations.
2. Keys used only by removed components SHALL be removed when the parity test flags them as unused.

### Requirement 20: Old components are removed

#### Acceptance Criteria

1. `PlannerTab`, `PlannerTable`, `PlannerToolbar`, `SliceBar`, `PlannerGroupRow` SHALL be deleted; logic still
   needed SHALL first move to hooks or `lib`.
2. The hand-rolled table markup of `ClientPaymentsTable`, `RequestsPage`, `ExternalOrderList`, `ShipmentTable`, the
   standalone `WaitingForCarrier` banner and the old board column layout SHALL be removed from the routes.
3. A grep for those component names SHALL find no import from a mounted route component.

### Requirement 21: Backend changes (additive)

#### Acceptance Criteria

1. **Request list fields** (`PurchaseRequestDtoModel` / `...ExtendedModel`, nullable): `proformaId`,
   `proformaNumber`, `managerName`, `toPurchaseCount`, and for money-privileged callers `saleLimitNet`,
   `plannedPurchaseNet`, `purchaseVat`, `saleNet`, `saleVat`; one batched query per page.
2. **External order fields** (`ExternalOrderServiceModel`): `shipmentId`, `shipmentNumber`, `hasSellerChange`,
   `requestIds`, `requestNumbers`, `extrasCount`, `saleNet` (money-privileged and FINANCIER), `extrasProformaId`.
3. **Chain fields** (`PositionChainDto`, nullable, no money): `approvalSentAt` (creation time of the open round),
   `proformaDueDate`, `shipmentCarrier`, `shipmentEtaDate`, `shipmentEtaFrom`, `shipmentEtaTo`, `deliveredAt`,
   `receivedByName`; `PlannerRowDto` gains `roomName`. The "Responsible" column uses the existing
   `assignedBuyerName` (the project has no manager field).
4. **Summaries** (read, same filters and ABAC as the list): `GET /api/purchase-positions/planner/summary`
   (stage counts and the Purchases KPIs), `GET /api/purchase-requests/summary`, `GET /api/external-orders/summary`,
   `GET /api/shipments/summary`; `GET /api/client-payments/summary` is extended with the Proformas KPIs if fields
   are missing. Money values are `null` for callers without money visibility.
5. **Delivery distribution mode** (changeset **399**): `external_orders.delivery_allocation VARCHAR(16) NOT NULL
   DEFAULT 'PROPORTIONAL'` (`PROPORTIONAL`, `EQUAL`) and `external_order_lines.delivery_share_excluded BOOLEAN NOT
   NULL DEFAULT FALSE` (service extras); `DeliveryCostAllocator` honours both; `from-positions` and the draft
   update accept `deliveryAllocation` and per-line exclusion; omitted values keep today's behaviour.
6. **Request delete guard**: `DELETE /api/purchase-requests/{id}` SHALL refuse with 409
   `error.purchaseRequest.hasLiveSupply` when a position of the request has a live external-order line, and SHALL
   otherwise unlink the positions without changing their status.
7. **Shipment delete**: `DELETE /api/shipments/{id}` (`SHIPMENTS` DELETE, grant seeded for BUYER, MANAGER, ADMIN in
   changeset **400** if missing) allowed only for a created shipment without receipt rows and without carrier
   events; otherwise 409 `error.shipment.notDeletable`; positions return to `SUPPLIER_PAID` through the existing
   edge.
8. No new ABAC resource, notification type, dictionary or position state.
9. Each addition has a compatibility test (old fields unchanged) and a value test with fixtures.

### Requirement 22: Test cases

#### Acceptance Criteria

1. `test-cases.md` in Russian per `.kiro/steering/test-cases.md`: browser scenarios per tab, role (MANAGER, BUYER,
   FINANCIER, FOREMAN where relevant), desktop and 360 px; API scenarios for Requirement 21; repeatability strategy
   per group; regression group; MD report template; the mockup comparison checklist.

### Requirement 23: Visual verification against the mockups

#### Acceptance Criteria

1. AFTER implementation the Docker stack SHALL be started and every tab, drawer, dialog and the board SHALL be
   opened in a real browser for MANAGER, BUYER and FINANCIER at desktop width and at 360 px.
2. A checklist SHALL compare each screen with v8 (and the board with v7): bars, tabs, KPI strip, quick sets, column
   set per quick set, actions per role, selection bar, drawers, dialogs, builder blocks, delete/cancel and
   create-from actions, board grouping and mobile layout; every mismatch is fixed or justified by Requirement 1.3.
3. THE grep of Requirement 20.3 is re-run and its output recorded.

### Requirement 24: Non-regression

#### Acceptance Criteria

1. Existing backend tests of FOR-11-00 to FOR-11-07 stay green; all backend changes are additive.
2. The approval, proforma, cash, supply, shipment and receipt flows keep their server rules; the UI only calls
   existing endpoints plus those of Requirement 21.
### Requirement 25: Create purchase dialog
**User Story:** As a manager, I want to create a purchase from the estimate works and their consumption, so that a
missing item enters the standard approval flow without editing the estimate.
#### Acceptance Criteria
1. THE Purchases table (`/deliveries` and `/projects/{id}/positionApprovals`) SHALL show a "Create purchase" button
   to callers with `PURCHASE_POSITIONS` CREATE (MANAGER, ADMIN by default). The buyer keeps the existing
   "Add position" (buyer-added) flow.
2. On the project tab the project SHALL be preselected and locked. On `/deliveries` it SHALL be preselected from the
   project filter (or empty) and changeable.
3. THE dialog SHALL list the project's work groups in code order (the estimate matrix order). Expanding a group
   SHALL list its estimate works with the rooms each work is assigned to; works without an assigned room are hidden.
4. Clicking a work × room cell SHALL list the finishing consumption rows of that cell (construction rows are not
   listed). A row with a concrete estimate material shows that material; a type-only row shows the finishing type.
5. THE list SHALL be read from a read-only endpoint `GET /api/purchase-positions/source-tree?projectId=` guarded by
   `PURCHASE_POSITIONS` CREATE and the usual project scope (404 outside it). No data is stored by this endpoint and
   no DB column is added.
6. Choosing a type-only consumption row SHALL create a slot position: `plannedMaterialId` empty, `estimateReferenceId`
   = the consumption row, type shown from that row; the concrete model is chosen later in approval. Choosing a row
   with a concrete material SHALL create the position with that material. The create endpoint accepts an empty
   `plannedMaterialId` only together with a finishing `estimateReferenceId` of the same project that names a type;
   otherwise 404. Such a slot gets an existing-column source key `C:<estimateRowId>:<random>` (the DB check
   `ck_position_material_pending` needs a key on a material-less position); the estimate sync ignores `C:` keys, so
   it neither updates nor flags manual slots.
7. THE dialog SHALL offer "From catalog, without consumption" inside the chosen work × room cell: the user picks a
   material from the catalog (global and project materials); the position is bound to the work category and the
   work × room is written to the notes. A type without a consumption row cannot be stored without a new field and is
   not offered.
8. THE quantity SHALL default to the consumption quantity (norm × volume) and stay editable; the unit follows the
   consumption row or the material.
9. THE need date SHALL default to the scheduled start of the work category (the planner suggestion) and stay
   editable; empty when the category is not scheduled.
10. THE position SHALL be created in PLANNED, kind FINISHING, sourcing AGREED, with `workCategoryId` of the group;
    the standard approval actions then apply. Duplicates of an existing position are allowed.
11. No new notification type, ABAC resource or DB field. All texts in PL and RU with parity.
### Requirement 26: Approval of a position without a concrete model
**User Story:** As a manager, I want to send a slot (a finishing type without a concrete model) to the client, so that
the client can pick the model by a link, from our catalog or with the AI search, and I confirm the price.
#### Acceptance Criteria
1. MANAGER / ADMIN SHALL be able to send an AGREED position in PLANNED without a planned material for the client's
   decision (row action, bulk send, approvals list). The sale price is not required for it.
2. Such a send SHALL open a round of the new kind `MODEL_CHOICE` (enum value, stored by name in the existing
   `kind` column; no new column): no option, no price, the usual decision deadline and manager note. The position
   moves PLANNED → PROPOSED; the DB check `ck_position_material_pending` is widened (changeset 401) to allow a
   material-less position in PROPOSED. A position with a material keeps the existing PROPOSAL send.
3. An open `MODEL_CHOICE` round SHALL offer the client: "Paste a link" (existing suggestion), "Search with AI"
   (existing analog search with a free-text query for wishes or a producer, prefilled with the type name),
   "Choose from our catalog" (new) and "I buy it myself". It has no accept or reject.
4. "Choose from our catalog" SHALL list only active catalog and project materials of the slot's finishing type
   (from the estimate row), searchable by model or producer, each with the final client price: unit gross and line
   gross at 8 % VAT, derived from the shop gross by the existing rule (net = shop gross / 1.23). A note SHALL say the
   price is indicative and is confirmed when the manager chooses the seller.
5. Every client choice (link, AI hit, catalog material) SHALL create an open client suggestion (existing
   `CLIENT_SUGGESTION` round); a catalog choice carries the material and its indicative net price as the round's
   option. The `MODEL_CHOICE` round stays open.
6. THE manager SHALL see the suggestion in the existing inbox, including the chosen catalog material and the
   indicative price, and SHALL resolve it with the existing "Propose from this" (analog round with the material and
   a sale price set by the manager; the analog dialog is prefilled from a catalog suggestion) or decline it. The
   client then accepts or rejects the analog as today.
7. Staff on an open `MODEL_CHOICE` round SHALL have withdraw, change deadline, propose analog and decide on behalf
   with "client buys it himself" only.
8. Before sending, MANAGER / ADMIN SHALL have the same three ways in "Choose material": catalog (filtered to the
   slot's type), link import and AI search, plus a net sale price field; saving sets the planned material and the
   sale price, after which the usual PROPOSAL send applies.
9. The client card of a slot SHALL show the finishing type name instead of the model.
10. Notifications: no new type. The existing "sent for decision" notification goes to the client, the existing
    "client suggestion" notification goes to the manager, with their existing deep links.
11. No new entity field with translations; all new UI texts in PL and RU with parity.

