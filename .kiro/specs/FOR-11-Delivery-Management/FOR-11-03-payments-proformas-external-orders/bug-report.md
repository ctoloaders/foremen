# Bug report: FOR-11-03-payments-proformas-external-orders

Screen URL: http://localhost:3000/deliveries/proformas, /projects/<id>/proformas

## Round 1 (2026-11-16)

Source: e2e run of `foremen-qa-auto/e2e/tests/for11/03-payments-proformas` (90 passed, 3 skipped as bugs,
3 environment skips: PDF storage token expired). Evidence: `tests/for11/03-payments-proformas/FINDINGS.md`.

Decision for BUG-2: R22.2 (menu/tab visibility) wins over the permission-driven menu; the FINANCIER keeps
the R1.2 READ grant on `CLIENT_PROFORMAS` (data access), but the staff proformas list is hidden by role.

- [x] 1. A CLIENT can open the staff list `/deliveries/proformas` and sees an error instead of the 403 page
  - Triage: observed: page "Wystąpił błąd" (the API correctly answers 403); expected: redirect to `/403`, like `/deliveries/external-orders`. Layer: frontend. Suspect: `foremen-frontend/src/config/route-permissions.ts` (route gated only by `CLIENT_PROFORMAS` READ, which CLIENT holds for its own endpoints).
  - _Requirements: R22.2, R22.4_
  - _Depends on: none_
- [x] 2. The FINANCIER sees "Proformy" in the menu and can open `/deliveries/proformas`
  - Triage: observed: menu lists "Proformy"; expected: FINANCIER sees only the external-orders entry. Layer: frontend. Suspect: `config/navigation.ts`, `route-permissions.ts`.
  - _Requirements: R22.2_
  - _Depends on: 1_ (same file)
- [x] 3. The manager's "Proforma opłacona" notification does not show the proforma
  - Triage: observed: the deep link opens the project proformas tab without selecting/highlighting the proforma; expected: the proforma is shown/highlighted. Layer: frontend. Suspect: `features/client-proformas/components/ClientProformasPanel.tsx` (staff branch ignores `?proforma`).
  - _Requirements: R22.3_
  - _Depends on: none_
- [x] V1. Validate Round 1
  - Rebuild, remove `.skip` from the BUG tests, run `npx e2e run tests/for11/03-payments-proformas`.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1, 3 — different files.
- **Wave 2:** 2 — depends on 1 (`route-permissions.ts`).
- **Wave 3:** V1

## Round 1 — fixes and validation results (2026-11-16)

| Bug | Fix | Files |
|-----|-----|-------|
| 1 | Route rules support excluded roles; `/deliveries/proformas[/:id]` exclude CLIENT and FINANCIER, so they get `/403`. | `config/route-permissions.ts` (`isRouteGranted`), `app/guards/PermissionGuard.tsx`, `features/client-proformas/lib/staffRoles.ts` |
| 2 | The "Proformy" section tab is hidden for CLIENT and FINANCIER (FINANCIER keeps the R1.2 grant). | `app/pages/DeliveriesSectionNav.tsx` |
| 3 | The staff branch of the project proformas panel reads `?proforma` and shows that proforma's card. | `features/client-proformas/components/ClientProformasPanel.tsx` |

Tests: vitest `route-granted.for11.test.ts`, `deliveries-routes.for1103.test`.
Validation: former BUG tests of `tests/for11/03-payments-proformas` unskipped and pass; TC-B6-01 now checks the
proforma screens as MANAGER and the order screens as FINANCIER (R22.2). Full `tests/for10 tests/for11` run green.
Open (not a bug of this round): dashboard links to `/deliveries/proformas` are not role-filtered by `link-resolver.ts`.

## Round 2 (2026-12-10)

Screen URL: `http://localhost:3000/deliveries/proformas?project=32` ("Wystaw proformę" dialog).

- [ ] 1. "Wystaw proformę" shows "Uzupełnij dane firmy (w tym rachunek bankowy)" although an executor and a bank account are selected
  - Triage: observed `POST /api/client-payments/2/issue` -> 409 `error.proforma.companyProfile.incomplete`; expected issue
    succeeds when the dialog's chosen executor and bank account are complete. Layer: backend (+ dialog payload). Suspect:
    `ProformaPdfService` (COMPANY_INCOMPLETE check reads the company profile / project bank account, not the executor and
    account chosen in `IssueProformaDialog`), see FOR-11-06b (project bank account from executor); the request body only
    carries `{language}` so the selection may never reach the server.
  - _Requirements: FOR-11-03 R4_
  - _Depends on: none_
- [ ] V1. Validate Round 2 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1.
- **Wave 2:** V1.

## Round 2 — fixes (2026-12-10)

- #1: `ProformaPdfService.buildModel` required the company profile's name / address / NIP even when the project has a
  work executor with its bank account (FOR-11-06b). The seller block now comes from the project's work executor
  (legal name, address, NIP), the company profile fills only what the executor lacks; the payee account is the
  project's account as before. `ProformaPdfTest`, `ProformaBankAccountTest` green. Not browser-checked yet.

## Round 3 (2026-12-15)

Screen URL: https://dev.foremen.eu/projects/32/positionApprovals?payment=8 (item 7) and https://dev.foremen.eu/deliveries/board (item 8).

- [x] 1. "Do proformy" offers to add to an existing proforma draft or create a new one (item 7)
  - Triage: observed, the row action `row-action-42` ("Do proformy", `RowActionButton` kind `addToProforma`) goes straight to one flow. Expected, a choice dialog: add to an existing draft proforma of the project (list of drafts) or create a new one; with no draft, only "create new". Layer: both if the backend lacks "add positions to a draft proforma" (check `ClientPaymentController`), otherwise frontend. Suspect: `delivery-chain/components/RowActionButton.tsx`, `CardActions.tsx`, `PurchasesTab.tsx` (`dialog type 'proforma'`). PL + RU keys.
  - _Requirements: FOR-11-03 R4_
  - _Depends on: none_
- [x] 2. "Pay supply" shows the remaining unpaid amount, and several payment documents can be selected (item 8)
  - Triage: observed, `pay-supply-summary` shows `payableGross` (13 898,29) although two bank lines are already linked; the line picker (`pay-supply-lines`) is a single-choice radio list. Expected, the amount is the payable gross minus already linked payments; the lines are checkboxes, several can be linked in one action, with a running total and a warning when it exceeds the remainder. Layer: both: the order needs an "already paid" figure and a multi-link endpoint (or repeated link calls). Suspect: `external-orders/components/dialogs/PaySupplyDialog.tsx`, the external order DTO, the bank-ledger link service (FOR-07-04). The two recorded API calls (`POST /api/client-payments/7/issue` -> 401, `POST /api/bank/transactions/cash` -> 400 `accountRequired`) belong to other screens and are not part of this item; see the note below.
  - _Requirements: FOR-11-03 (external orders payment)_
  - _Depends on: none_
- [x] V2. Validate Round 3 in the browser
  - _Depends on: 1, 2_

## Parallel execution plan (waves) - Round 3

- **Wave 1 (parallel):** 1, 2 - different files.
- **Wave 2:** V2.

Note: the recorded `401` on `client-payments/7/issue` (expired token) and the `400` on cash income without an account (the form sent `accountId: null`) look like session expiry and a missing "choose cash register" validation in the cash dialog. They were not reported as bugs; tell me if you want them added.

## Round 3 - fixes (2026-12-15)

- #1: `ProformaCreateDialog` lists the project's DRAFT proformas; choosing one sends `PUT /api/client-payments/{id}` with the draft's current positions plus the new ones. New proforma stays the default. Vitest covers both paths. Not browser-checked: the local project has no draft proforma.
- #2: `PaySupplyDialog` shows the remaining amount (payable gross minus `ledgerPaidGross`) and, when something is paid, "paid / total"; the bank lines are checkboxes, linked one after another; selected total is shown. Vitest green. Not browser-checked (no supply awaiting payment locally).
- V2 stays open.

Browser follow-up for #1 (local, project 1096): the "Do proformy" dialog offered "Dodaj do wersji roboczej #1387". It exposed a defect in my first version: the by-id payment read had no position ids, so adding to a draft replaced its lines. The staff proforma block now carries `positionIds` (`ClientPaymentDto.ProformaBlock`; the client view is unchanged) and the dialog sends the draft's positions plus the new ones. After the fix the draft held [900001, 900002] and no second proforma was created.
#2 and V2 stay open: no supply awaiting payment or unlinked outgoing bank line exists locally.

## Round 4 (2026-12-16)

Screen URLs: https://dev.foremen.eu/deliveries/board (items 8, 13), `/deliveries/external-orders/{id}` (items 10, 12), `/deliveries/external-orders?order=2` (item 11).

- [x] 8. The board shows paid / total (and the unpaid amount) on supply cards, not only inside the payment dialog (item 8, round 2)
  - Triage: observed, the "Czeka na płatność" card shows only the total; "Opłacono / razem" appears only in `PaySupplyDialog`. Expected, the same figure on the board card: paid / total, with the remaining amount, when something is already linked. Layer: both. `ledgerPaidGross` exists only on the by-id read (`ExternalOrderServiceExtendedModel`); the list read must carry it (batch query over the page, as for totals). Suspect: `ExternalOrderServiceMapper.toServiceModels`, `ExternalOrderServiceModel`, supply card in `delivery-chain` / `purchase-planner/BoardTab.tsx`, `SupplyDrawer.tsx`. Note: dev logs a 409 `error.externalOrder.link.notLinkable` when a line is linked to an order that is not SENT_FOR_PAYMENT; the dialog should not offer linking for such an order (check with the reporter which order and status).
  - _Requirements: FOR-11-03 (external orders payment)_
  - _Depends on: none_
- [x] 10. "← Wstecz" in the external order editor returns to the page the order was created from (the buyer board) (item 10)
  - Triage: observed, the link goes to a fixed list. Expected, back goes to the origin: the buyer board (`/deliveries/board`, with its project filter) when the order was created there. Layer: frontend. Suspect: `ExternalOrderEditorPage.tsx`, `ExternalOrderEditor.tsx`; pass the origin in router state or a `from` query when the board opens the editor, fall back to the board.
  - _Requirements: FOR-11-03 (buyer screens)_
  - _Depends on: none_
- [x] 11. Delivery dates in the supply drawer (item 11)
  - Triage: observed, `supply-drawer` shows project, seller and totals but no delivery dates. Expected, a block with the planned shipment date, expected delivery date and, when a shipment exists, its ETA and status. Layer: frontend (+ backend if the supply read lacks the shipment ETA; `shipmentId` is already on the read model). Suspect: `delivery-chain/components/drawers/SupplyDrawer.tsx`.
  - _Requirements: FOR-11-03 (supply drawer), FOR-11-04 R19_
  - _Depends on: none_
- [x] 12. Edit the delivery data and the carrier on the external order; a shipment without dates must not disappear from planned deliveries (item 12)
  - Triage: observed, the header shows "Planowana wysyłka —" read-only and no carrier. Expected, the planned shipment date, expected delivery date and carrier are editable in the header. Also reported, a shipment without dates is not listed in the planned deliveries; expected, it is listed (in an "undated" group) so it is not lost. Layer: both. Suspect: `ExternalOrderEditor.tsx` header, the external order update endpoint/DTO (carrier field may be missing), the upcoming-deliveries query (FOR-11-04 R19) filtering on a null date. Feature-sized in part (carrier on the order); the split with FOR-11-04 for the "undated shipment" part is up to you.
  - _Requirements: FOR-11-03 (external order edit), FOR-11-04 R19_
  - _Depends on: 11_
- [~] 13. "Planowana data dostawy" is required in the new delivery dialog (item 13)
  - Triage: observed, `new-delivery-dialog` accepts an empty planned delivery date. Expected, the field is required: marked, the submit stays disabled and a message names the field; the server rejects a missing date for a manual delivery with 400. Layer: both. Suspect: `shipments/components/NewDeliveryDialog.tsx`, shipment create validation (`ShipmentService.validateRequest`). Check that the automatic re-delivery and other creators stay valid.
  - _Requirements: FOR-11-04 (shipment create)_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - _Depends on: 8, 10, 11, 12, 13_

## Parallel execution plan (waves) - Round 4

- **Wave 1 (parallel):** 8, 10, 11, 13 - different files.
- **Wave 2:** 12 - uses the drawer block of 11 and the same editor as 10.
- **Wave 3:** V4.

Note: the recorded gdrive-import 404s (`/api/projects/32/import/gdrive/current`) are the normal "no import" answer; the 401s are expired tokens. Not bugs of this round.

## Round 4 - fixes and validation (2026-12-16)

- #8: `ledgerPaidGross` moved to the base external order model and filled on list reads (one grouped query, `BankTransactionLinkDao.sumAmountByExternalOrderIds`). The board supply header shows "opłacono X z Y" and "do zapłaty Z"; the supply drawer shows the same next to the amount. Browser (local, order #720 sent for payment with one 50,00 line linked): board header "opłacono 50,00 z 326,10 · do zapłaty 276,10"; the pay dialog showed "Do zapłaty 276,10", "Opłacono / razem 50,00 / 326,10", two bank lines as checkboxes, "Wybrano: 2, suma 276,10"; submit linked both and the order became PAID (LEDGER). This also closes Round 3 #2 / V2.
  - Note: the board header total is net (lines + delivery net) while paid / total is gross, as in the dialog.
- #10: "← Wstecz" goes to the page the editor was opened from (router state `from`, set by the supply builder and the supply drawer link); with no origin it steps back in history, and on a direct URL it goes to `/deliveries/board`. Browser: board -> drawer -> editor -> back = `/deliveries/board?project=2&order=721`; direct URL -> href `/deliveries/board`.
- #11: the supply drawer lists "Planowana wysyłka", "Planowana dostawa" and "ETA dostawy" (shipment ETA and status). Browser: order #721 shows "16.12.2026 · Utworzona".
- #12: new `PUT /api/external-orders/{id}/delivery-dates` (any status but CANCELLED; ship after delivery -> 400 `error.externalOrder.deliveryDates.order`; PL + RU messages; ABAC test updated). A "Dostawa" panel on sent orders edits the dates and shows the delivery's carrier, tracking and ETA with "Zmień przewoźnika i ETA" (shipment update). Upcoming deliveries now include positions on a shipment without any date (undated group). Browser: dates saved and shown 17.12 / 19.12; carrier UPS -> DPD saved; position 5233 (PARTIALLY_RECEIVED, no date) is now in `/api/purchase-positions/upcoming`.
- #13: "Planowana data dostawy" is required (marked "*", "Pole wymagane", no request) in the new-delivery dialog and the shipment form. Browser: submit without a date showed the field error. Left `[~]`: the server does not reject a missing date yet; every integration test and the shipment API create shipments without one, so the server rule needs your decision.
- Tests: external-order, ABAC, upcoming and mapper backend tests green; frontend vitest green (shipments tests now fill the date).

## Round 5 (2026-12-17)

Screen URLs: https://dev.foremen.eu/deliveries/external-orders/2 (item 12), https://dev.foremen.eu/deliveries/board?order=4 (item 17).

- [x] 12. The tracking number is a link to the carrier's tracking page, opened in a new tab, when the carrier and the number are known (item 12, round 2)
  - Triage: observed, the Round 4 "Dostawa" panel and the supply drawer show the tracking number as plain text. Expected, when the shipment has a carrier and a tracking number, the number is an `<a target="_blank" rel="noopener noreferrer">` to the carrier's tracking page. The backend already builds that URL (`UpcomingDeliveriesService.trackingPageUrl`, `CarrierTrackingRegistry`; `OTHER` uses the shipment's own `trackingUrl`). Layer: both: expose the tracking page URL on `ShipmentDto` (if it is not there yet) and render it in `OrderDeliveryPanel.tsx`, `SupplyDrawer.tsx` (shipment row), `DeliveryDrawer.tsx`. Without a known URL the number stays text.
  - _Requirements: FOR-11-04 R12 (tracking), FOR-11-03 (external order)_
  - _Depends on: none_
- [x] 17. The supply amount is the invoice amount: the buyer's line totals plus the delivery cost, with no rounding artifacts and no VAT added on top (item 17)
  - Triage: observed on order #4: the buyer typed 1000 for the first line and 1500 for the second plus 100 delivery; the drawer shows "2599,99 · opłacono 2543,13 z 3197,99". Cause, two things: (a) the supply builder takes the typed amount as the line total and sends `unitPurchaseNet = total / quantity` rounded to 2 places, so a line of e.g. 3 units becomes 333,33 x 3 = 999,99; (b) the typed amounts are treated as net and 23 % VAT is added on top (lines 2499,99 x 1,23 + delivery 100 x 1,23 = 3197,99), so "do zapłaty" is far above the invoice. Expected: the amounts the buyer types are what the supplier invoice says (gross, VAT included); the supply's amount to pay = Σ typed line amounts + delivery = the invoice total; the line total is kept exactly (no unit rounding drift).
  - Open questions (need your answer before coding): (1) you expect 2700, but 1000 + 1500 + 100 = 2600: is there a third amount (another line, extra, or delivery 200), or should it read 2600? (2) confirm the typed amounts are gross (as on the invoice); the net for margins is then gross / (1 + VAT of the line). (3) existing orders: recompute stored lines, or apply only to new / edited ones (default: new and edited).
  - Layer: both. Backend: store the line total (or a unit price with 4+ decimals) and treat the purchase amounts as gross; `ExternalOrderMath` payable = Σ line gross + delivery gross; the ledger "paid" check (R16) compares against that; positions' purchase price derived net. Frontend: `delivery-chain/lib/supplyBuilder.ts` (no total / qty rounding), the supply drawer / board / pay dialog labels ("netto" -> amount to pay). Feature-sized: it changes the money model of external orders (FOR-11-03 R11.5) and the proforma / margin numbers that read the purchase price; say if you want it as its own spec.
  - _Requirements: FOR-11-03 R11.5 (order totals), R16 (paid)_
  - _Depends on: none_
  - Decisions (2026-12-17, reporter): (1) the expected total is 2600 (1000 + 1500 + 100). (2) The buyer enters NET amounts; the input must say so explicitly. The purchase VAT is usually 8 %, the default of a supply line becomes 8 % (changeable per line). The ceiling is: purchase net + delivery net must not exceed the proforma total, which is gross (material VAT + delivery VAT); per unit: purchase net <= sale net x (1 + sale VAT). Everywhere an amount is shown, show net, VAT % and gross. (3) No recalculation of existing orders.
  - Plan: unit purchase price stored with 6 decimals (`external_order_lines.unit_purchase_net` NUMERIC(14,2) -> NUMERIC(18,6), schema only) so a typed line total survives exactly; `from-positions` takes `purchaseVatRateByPosition`; the builder sends the 8 % rate by default; `CeilingCheck` compares with the sale gross; builder, supply drawer, board header and pay dialog show net / VAT / gross.
- [x] V5. Validate Round 5 in the browser
  - _Depends on: 12, 17_

## Parallel execution plan (waves) - Round 5

- **Wave 1 (parallel):** 12, 17 - different files (17 touches the money model; 12 only the shipment links).
- **Wave 2:** V5.

Note: the recorded 409 (link to order #2 not linkable in its status), the gdrive 404s and the 401s (expired session) are not part of these items.

## Round 5 - fixes and validation (2026-12-17)

- #12: the tracking number on the order page ("Dostawa" panel) is a link to the carrier's tracking page (`ShipmentDto.trackingPageUrl`, or the shipment's own URL for "other"), `target="_blank"`; the supply drawer adds "śledź u przewoźnika ↗" next to the shipment. The delivery document already linked it. Browser (local, order #721, DPD 34353453): link present on both, opens tracktrace.dpd.com.pl in a new tab.
- #17:
  - Unit purchase price stored with 6 decimals (changeset 425, `NUMERIC(18,6)`, schema only); the builder sends total / quantity unrounded, so a typed line total stays exact.
  - Supply lines take 8 % purchase VAT by default and the buyer can change it per line (`from-positions` accepts `purchaseVatRateByPosition`). The input is labelled "Kwota zakupu netto (cała pozycja)" and each line shows VAT and gross.
  - The ceiling / limit is the client's gross (sale net x (1 + sale VAT)): `CeilingCheck` server side, the builder, the picker and the draft grid ("Limit: cena dla klienta netto + VAT = brutto", shown as net + VAT % = gross). The builder margin is that gross minus purchase net and delivery net.
  - Supply drawer, board card and pay dialog show "netto · VAT % (dostawa %) · brutto".
  - Browser (local, project 2): two lines typed 1000 (3 units) and 1500 plus 100 delivery -> builder "Koszt własny 2600,00", "Do zapłaty brutto 2823,00"; the stored order #724 has lines net 2500,00 (1000,00 exactly, unit 333,333333), VAT 8 %, lines gross 2700,00, delivery 100 net / 123 gross, payable 2823,00; the drawer shows "netto 2600,00 · VAT 8% (dostawa 23%) · brutto 2823,00". Test order deleted afterwards.
- Tests: external-order backend tests (ceiling with sale VAT, 6-decimal unit) and the frontend delivery-chain / external-orders / purchase-planner / shipments suites green.
